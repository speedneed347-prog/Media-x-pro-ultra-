package com.example.core.archive.workers

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.core.archive.ArchiveAudioProcessor
import com.example.core.archive.ArchiveBackendClient
import com.example.core.archive.ArchiveBackendResult
import com.example.core.archive.ArchiveFirestoreRepository
import com.example.core.archive.ArchiveQualityPreset
import com.example.core.archive.ArchiveState
import com.example.core.archive.AudioArchiveSettingsStore
import com.example.core.archive.YouTubeMetadataHelper
import com.example.data.local.ArchivedChannelEntity
import com.example.data.local.ArchivedTrackEntity
import com.example.data.local.MediaXDatabase
import com.example.util.Formatters
import java.time.Instant

/**
 * Step 5 of the MediaX Audio Archive pipeline:
 * Uploads metadata/<videoId>.md, atomically updates index/library.json & README.md,
 * registers the track in the central Firestore catalogue (via backend Admin SDK),
 * caches it immediately into local Room, and cleans up staging files (preserving original video).
 */
class MetadataUploadWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val videoId = inputData.getString(AudioExtractionWorker.KEY_VIDEO_ID) ?: return Result.failure()
        val dao = MediaXDatabase.getInstance(applicationContext).archiveDao()
        var job = dao.getJob(videoId) ?: return Result.failure()
        val settings = AudioArchiveSettingsStore(applicationContext).read()
        val repoName = job.repositoryName ?: return Result.failure()
        val repoUrl = job.repositoryUrl ?: return Result.failure()
        val audioUrl = job.audioUrl ?: return Result.failure()

        if (!settings.hasConfiguredBackend) {
            return Result.failure()
        }

        val safeId = YouTubeMetadataHelper.sanitizeRelativePathSegment(videoId)
        val relAudio = "audio/$safeId.m4a"
        val relThumb = if (!job.thumbnailUrl.isNullOrBlank()) "thumbnails/$safeId.jpg" else null
        val relMeta = "metadata/$safeId.md"
        val preset = ArchiveQualityPreset.fromId(job.qualityPreset)
        val client = ArchiveBackendClient()

        // 1. Upload Markdown metadata file if not yet uploaded
        if (!job.metadataUploaded || job.metadataUrl.isNullOrBlank()) {
            dao.upsertJob(job.copy(state = ArchiveState.UPLOADING_METADATA.name, updatedAt = System.currentTimeMillis()))
            val md = YouTubeMetadataHelper.buildTrackMarkdown(
                title = job.title,
                channelName = job.channelName,
                channelId = job.channelId,
                videoId = videoId,
                originalUrl = job.originalUrl,
                durationSec = job.durationSec,
                format = "M4A",
                codec = preset.codecLabel,
                bitrateKbps = preset.bitrateKbps,
                fileSizeLabel = Formatters.bytes(job.localAudioSizeBytes),
                thumbnailRelPath = relThumb,
                audioRelPath = relAudio,
                archiveDateIso = Instant.now().toString(),
            )
            when (
                val res = client.uploadTextAsset(
                    baseUrl = settings.backendBaseUrl,
                    repositoryName = repoName,
                    relativePath = relMeta,
                    textContent = md,
                    contentType = "text/markdown",
                    commitMessage = "Add metadata for $safeId",
                    userAuthorizedPublic = job.userAuthorizedPublic,
                )
            ) {
                is ArchiveBackendResult.Success -> {
                    job = job.copy(
                        metadataUploaded = true,
                        metadataUrl = res.data.rawUrl,
                        lastError = null,
                        updatedAt = System.currentTimeMillis(),
                    )
                    dao.upsertJob(job)
                }
                is ArchiveBackendResult.RateLimited, is ArchiveBackendResult.Conflict -> {
                    dao.upsertJob(job.copy(state = ArchiveState.WAITING_FOR_NETWORK.name, retryCount = job.retryCount + 1, lastError = "Metadata upload delayed; retrying.", updatedAt = System.currentTimeMillis()))
                    return if (runAttemptCount < 3) Result.retry() else Result.failure()
                }
                is ArchiveBackendResult.Error -> {
                    dao.upsertJob(job.copy(state = if (res.retryable) ArchiveState.WAITING_FOR_NETWORK.name else ArchiveState.FAILED.name, retryCount = job.retryCount + 1, lastError = res.message, updatedAt = System.currentTimeMillis()))
                    return if (res.retryable && runAttemptCount < 3) Result.retry() else Result.failure()
                }
            }
        }

        // 2. Atomically merge index/library.json, update README.md & register in Firestore catalogue via backend
        if (!job.indexUpdated || !job.firebaseSynced) {
            dao.upsertJob(job.copy(state = ArchiveState.SYNCING_LIBRARY.name, updatedAt = System.currentTimeMillis()))
            when (
                val res = client.finalizeTrackAndIndex(
                    baseUrl = settings.backendBaseUrl,
                    repositoryName = repoName,
                    repositoryUrl = repoUrl,
                    channelId = job.channelId,
                    channelName = job.channelName,
                    videoId = videoId,
                    title = job.title,
                    originalUrl = job.originalUrl,
                    audioRelPath = relAudio,
                    audioUrl = audioUrl,
                    thumbnailRelPath = relThumb,
                    thumbnailUrl = job.thumbnailUrl,
                    metadataRelPath = relMeta,
                    metadataUrl = job.metadataUrl.orEmpty(),
                    durationSec = job.durationSec,
                    fileSizeBytes = job.localAudioSizeBytes,
                    format = "m4a",
                    codec = preset.codecLabel,
                    bitrateKbps = preset.bitrateKbps,
                    sha256Hash = job.localAudioSha256.orEmpty(),
                    userAuthorizedPublic = job.userAuthorizedPublic,
                )
            ) {
                is ArchiveBackendResult.Success -> {
                    val now = System.currentTimeMillis()
                    job = job.copy(
                        indexUpdated = true,
                        firebaseSynced = true,
                        state = ArchiveState.COMPLETED.name,
                        lastError = null,
                        updatedAt = now,
                    )
                    dao.upsertJob(job)

                    // Synchronize immediately into local Room library cache
                    dao.upsertChannel(
                        ArchivedChannelEntity(
                            channelId = job.channelId,
                            channelName = job.channelName,
                            repositoryName = repoName,
                            repositoryUrl = repoUrl,
                            trackCount = res.data.trackCount,
                            lastSyncedAt = now,
                            updatedAt = now,
                        ),
                    )
                    dao.upsertTrack(
                        ArchivedTrackEntity(
                            videoId = videoId,
                            channelId = job.channelId,
                            channelName = job.channelName,
                            title = job.title,
                            originalUrl = job.originalUrl,
                            audioUrl = audioUrl,
                            thumbnailUrl = job.thumbnailUrl,
                            metadataUrl = job.metadataUrl,
                            durationSec = job.durationSec,
                            fileSizeBytes = job.localAudioSizeBytes,
                            format = "m4a",
                            codec = preset.codecLabel,
                            bitrateKbps = preset.bitrateKbps,
                            sha256Hash = job.localAudioSha256.orEmpty(),
                            archiveStatus = "completed",
                            isOnlineAvailable = true,
                            createdAt = job.createdAt,
                            updatedAt = now,
                        ),
                    )

                    // Mirror status to user-owned Firestore job doc (best-effort)
                    runCatching {
                        ArchiveFirestoreRepository(applicationContext).upsertUserArchiveJob(job)
                    }

                    // Clean up staging temp files (original downloaded video is untouched)
                    ArchiveAudioProcessor(applicationContext).cleanupTempFilesFor(videoId)
                }
                is ArchiveBackendResult.RateLimited, is ArchiveBackendResult.Conflict -> {
                    dao.upsertJob(job.copy(state = ArchiveState.WAITING_FOR_NETWORK.name, retryCount = job.retryCount + 1, lastError = "Index update conflict/rate limit; retrying.", updatedAt = System.currentTimeMillis()))
                    return if (runAttemptCount < 4) Result.retry() else Result.failure()
                }
                is ArchiveBackendResult.Error -> {
                    dao.upsertJob(job.copy(state = if (res.retryable) ArchiveState.WAITING_FOR_NETWORK.name else ArchiveState.FAILED.name, retryCount = job.retryCount + 1, lastError = res.message, updatedAt = System.currentTimeMillis()))
                    return if (res.retryable && runAttemptCount < 4) Result.retry() else Result.failure()
                }
            }
        }

        return Result.success(workDataOf(AudioExtractionWorker.KEY_VIDEO_ID to videoId))
    }
}
