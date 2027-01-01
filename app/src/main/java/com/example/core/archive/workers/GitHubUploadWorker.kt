package com.example.core.archive.workers

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.core.archive.ArchiveBackendClient
import com.example.core.archive.ArchiveBackendResult
import com.example.core.archive.ArchiveState
import com.example.core.archive.AudioArchiveSettingsStore
import com.example.core.archive.YouTubeMetadataHelper
import com.example.data.local.MediaXDatabase
import java.io.File

/**
 * Step 4 of the MediaX Audio Archive pipeline:
 * Uploads encoded audio (audio/<videoId>.m4a) and optional thumbnail (thumbnails/<videoId>.jpg)
 * independently so retries only re-upload whichever asset failed.
 */
class GitHubUploadWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val videoId = inputData.getString(AudioExtractionWorker.KEY_VIDEO_ID) ?: return Result.failure()
        val dao = MediaXDatabase.getInstance(applicationContext).archiveDao()
        var job = dao.getJob(videoId) ?: return Result.failure()
        val settings = AudioArchiveSettingsStore(applicationContext).read()
        val repoName = job.repositoryName ?: return Result.failure()

        if (!settings.hasConfiguredBackend) {
            dao.upsertJob(
                job.copy(
                    state = ArchiveState.WAITING_FOR_NETWORK.name,
                    lastError = "Backend HTTPS URL is not configured.",
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            return Result.failure()
        }

        val safeId = YouTubeMetadataHelper.sanitizeRelativePathSegment(videoId)
        val client = ArchiveBackendClient()

        // 1. Upload audio if not yet uploaded
        if (!job.audioUploaded || job.audioUrl.isNullOrBlank()) {
            val audioFile = job.localAudioPath?.let { File(it) }
            if (audioFile == null || !audioFile.exists()) {
                dao.upsertJob(
                    job.copy(
                        state = ArchiveState.FAILED.name,
                        lastError = "Encoded local audio file missing before upload.",
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
                return Result.failure()
            }

            dao.upsertJob(job.copy(state = ArchiveState.UPLOADING_AUDIO.name, lastError = null, updatedAt = System.currentTimeMillis()))
            val relAudioPath = "audio/$safeId.m4a"
            when (
                val res = client.uploadAssetFile(
                    baseUrl = settings.backendBaseUrl,
                    repositoryName = repoName,
                    relativePath = relAudioPath,
                    file = audioFile,
                    contentType = "audio/mp4",
                    commitMessage = "Add archived audio $safeId",
                    userAuthorizedPublic = job.userAuthorizedPublic,
                )
            ) {
                is ArchiveBackendResult.Success -> {
                    job = job.copy(
                        audioUploaded = true,
                        audioUrl = res.data.rawUrl,
                        state = ArchiveState.UPLOADING_THUMBNAIL.name,
                        lastError = null,
                        updatedAt = System.currentTimeMillis(),
                    )
                    dao.upsertJob(job)
                }
                is ArchiveBackendResult.RateLimited -> {
                    dao.upsertJob(job.copy(state = ArchiveState.WAITING_FOR_NETWORK.name, retryCount = job.retryCount + 1, lastError = res.message, updatedAt = System.currentTimeMillis()))
                    return if (runAttemptCount < 4) Result.retry() else Result.failure()
                }
                is ArchiveBackendResult.Conflict -> {
                    dao.upsertJob(job.copy(state = ArchiveState.FAILED.name, retryCount = job.retryCount + 1, lastError = res.message, updatedAt = System.currentTimeMillis()))
                    return if (runAttemptCount < 3) Result.retry() else Result.failure()
                }
                is ArchiveBackendResult.Error -> {
                    dao.upsertJob(job.copy(state = if (res.retryable) ArchiveState.WAITING_FOR_NETWORK.name else ArchiveState.FAILED.name, retryCount = job.retryCount + 1, lastError = res.message, updatedAt = System.currentTimeMillis()))
                    return if (res.retryable && runAttemptCount < 4) Result.retry() else Result.failure()
                }
            }
        }

        // 2. Upload thumbnail if enabled and not yet uploaded
        val thumbFile = job.localThumbnailPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
        if (settings.autoThumbnailUpload && thumbFile != null && !job.thumbnailUploaded) {
            dao.upsertJob(job.copy(state = ArchiveState.UPLOADING_THUMBNAIL.name, updatedAt = System.currentTimeMillis()))
            val relThumbPath = "thumbnails/$safeId.jpg"
            when (
                val res = client.uploadAssetFile(
                    baseUrl = settings.backendBaseUrl,
                    repositoryName = repoName,
                    relativePath = relThumbPath,
                    file = thumbFile,
                    contentType = "image/jpeg",
                    commitMessage = "Add thumbnail $safeId",
                    userAuthorizedPublic = job.userAuthorizedPublic,
                )
            ) {
                is ArchiveBackendResult.Success -> {
                    job = job.copy(
                        thumbnailUploaded = true,
                        thumbnailUrl = res.data.rawUrl,
                        state = ArchiveState.UPLOADING_METADATA.name,
                        lastError = null,
                        updatedAt = System.currentTimeMillis(),
                    )
                    dao.upsertJob(job)
                }
                is ArchiveBackendResult.RateLimited, is ArchiveBackendResult.Conflict -> {
                    dao.upsertJob(job.copy(state = ArchiveState.WAITING_FOR_NETWORK.name, retryCount = job.retryCount + 1, lastError = "Thumbnail upload delayed; audio is already uploaded.", updatedAt = System.currentTimeMillis()))
                    return if (runAttemptCount < 3) Result.retry() else Result.failure()
                }
                is ArchiveBackendResult.Error -> {
                    dao.upsertJob(job.copy(state = if (res.retryable) ArchiveState.WAITING_FOR_NETWORK.name else ArchiveState.FAILED.name, retryCount = job.retryCount + 1, lastError = "Thumbnail upload failed: ${res.message}", updatedAt = System.currentTimeMillis()))
                    return if (res.retryable && runAttemptCount < 3) Result.retry() else Result.failure()
                }
            }
        } else if (!job.thumbnailUploaded && (!settings.autoThumbnailUpload || thumbFile == null)) {
            job = job.copy(thumbnailUploaded = true, updatedAt = System.currentTimeMillis())
            dao.upsertJob(job)
        }

        return Result.success(workDataOf(AudioExtractionWorker.KEY_VIDEO_ID to videoId))
    }
}
