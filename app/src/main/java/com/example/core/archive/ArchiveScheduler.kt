package com.example.core.archive

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.example.core.archive.workers.AudioEncodingWorker
import com.example.core.archive.workers.AudioExtractionWorker
import com.example.core.archive.workers.GitHubRepositoryWorker
import com.example.core.archive.workers.GitHubUploadWorker
import com.example.core.archive.workers.LibrarySyncWorker
import com.example.core.archive.workers.MetadataUploadWorker
import com.example.core.archive.workers.OfflineAudioDownloadWorker
import com.example.data.local.ArchiveJobEntity
import com.example.data.local.MediaXDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Coordinates persistent, duplicate-safe WorkManager pipelines for Audio Archive
 * processing, uploads, library synchronization, and offline downloads.
 */
object ArchiveScheduler {

    private const val UNIQUE_SYNC_PERIODIC = "mediax_archive_periodic_sync"
    private const val UNIQUE_SYNC_NOW = "mediax_archive_sync_now"

    suspend fun enqueueAutoArchiveIfEligible(
        context: Context,
        sourceUrl: String,
        title: String,
        sourceVideoPath: String,
        thumbnailUrl: String?,
        durationMs: Long?,
        extractedChannelId: String?,
        extractedChannelName: String?,
        extractedVideoId: String?,
    ): Boolean = withContext(Dispatchers.IO) {
        val settings = AudioArchiveSettingsStore(context).read()
        if (!settings.enabled || !settings.autoArchiveOnYouTubeDownload || !settings.publicConsentAccepted) {
            return@withContext false
        }
        if (!YouTubeMetadataHelper.isYouTubeUrl(sourceUrl)) {
            return@withContext false
        }
        val videoId = extractedVideoId?.takeIf { it.isNotBlank() }
            ?: YouTubeMetadataHelper.extractYouTubeVideoId(sourceUrl)
            ?: return@withContext false

        val dao = MediaXDatabase.getInstance(context).archiveDao()
        val existingTrack = dao.getTrack(videoId)
        val existingJob = dao.getJob(videoId)
        if (existingTrack != null && existingTrack.archiveStatus == "completed") {
            return@withContext false
        }
        if (existingJob != null && existingJob.state == ArchiveState.COMPLETED.name) {
            return@withContext false
        }

        val safeChannelName = extractedChannelName?.takeIf { it.isNotBlank() } ?: "YouTube Channel"
        val safeChannelId = YouTubeMetadataHelper.sanitizeId(
            extractedChannelId?.takeIf { it.isNotBlank() } ?: safeChannelName,
            fallback = "youtube_channel",
        )
        val now = System.currentTimeMillis()
        val job = ArchiveJobEntity(
            videoId = videoId,
            channelId = safeChannelId,
            channelName = safeChannelName,
            title = title.ifBlank { videoId },
            originalUrl = sourceUrl,
            sourceVideoPath = sourceVideoPath,
            thumbnailSourceUrl = thumbnailUrl,
            durationSec = ((durationMs ?: 0L) / 1000L).coerceAtLeast(0L),
            qualityPreset = settings.qualityPreset.id,
            state = ArchiveState.PENDING.name,
            userAuthorizedPublic = settings.publicConsentAccepted,
            createdAt = existingJob?.createdAt ?: now,
            updatedAt = now,
        )
        dao.upsertJob(job)
        enqueueArchiveChain(context, videoId, settings.wifiOnlyUpload)
        true
    }

    fun enqueueArchiveChain(context: Context, videoId: String, wifiOnly: Boolean) {
        val wm = WorkManager.getInstance(context.applicationContext)
        val data = workDataOf(AudioExtractionWorker.KEY_VIDEO_ID to videoId)

        val localConstraints = Constraints.Builder()
            .setRequiresBatteryNotLow(true)
            .build()

        val uploadNetworkType = if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
        val networkConstraints = Constraints.Builder()
            .setRequiredNetworkType(uploadNetworkType)
            .setRequiresBatteryNotLow(true)
            .build()

        val extract = OneTimeWorkRequestBuilder<AudioExtractionWorker>()
            .setInputData(data)
            .setConstraints(localConstraints)
            .build()
        val encode = OneTimeWorkRequestBuilder<AudioEncodingWorker>()
            .setInputData(data)
            .setConstraints(localConstraints)
            .build()
        val createRepo = OneTimeWorkRequestBuilder<GitHubRepositoryWorker>()
            .setInputData(data)
            .setConstraints(networkConstraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        val uploadAssets = OneTimeWorkRequestBuilder<GitHubUploadWorker>()
            .setInputData(data)
            .setConstraints(networkConstraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        val finalizeMeta = OneTimeWorkRequestBuilder<MetadataUploadWorker>()
            .setInputData(data)
            .setConstraints(networkConstraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()

        wm.beginUniqueWork(
            "mediax_archive_$videoId",
            ExistingWorkPolicy.KEEP,
            extract,
        )
            .then(encode)
            .then(createRepo)
            .then(uploadAssets)
            .then(finalizeMeta)
            .enqueue()
    }

    fun retryJob(context: Context, videoId: String) {
        val settings = AudioArchiveSettingsStore(context).read()
        val wm = WorkManager.getInstance(context.applicationContext)
        wm.cancelUniqueWork("mediax_archive_$videoId")
        enqueueArchiveChain(context, videoId, settings.wifiOnlyUpload)
    }

    suspend fun retryAllFailedJobs(context: Context): Int = withContext(Dispatchers.IO) {
        val dao = MediaXDatabase.getInstance(context).archiveDao()
        val retryable = dao.getRetryableJobs()
        val settings = AudioArchiveSettingsStore(context).read()
        retryable.forEach { job ->
            dao.upsertJob(job.copy(state = ArchiveState.PENDING.name, lastError = null, updatedAt = System.currentTimeMillis()))
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork("mediax_archive_${job.videoId}")
            enqueueArchiveChain(context, job.videoId, settings.wifiOnlyUpload)
        }
        retryable.size
    }

    fun cancelArchiveJob(context: Context, videoId: String) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork("mediax_archive_$videoId")
    }

    fun schedulePeriodicLibrarySync(context: Context, enabled: Boolean) {
        val wm = WorkManager.getInstance(context.applicationContext)
        if (!enabled) {
            wm.cancelUniqueWork(UNIQUE_SYNC_PERIODIC)
            return
        }
        val req = PeriodicWorkRequestBuilder<LibrarySyncWorker>(6, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .setRequiresBatteryNotLow(true)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .build()
        wm.enqueueUniquePeriodicWork(UNIQUE_SYNC_PERIODIC, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    fun triggerImmediateLibrarySync(context: Context, forceFull: Boolean = false) {
        val req = OneTimeWorkRequestBuilder<LibrarySyncWorker>()
            .setInputData(workDataOf(LibrarySyncWorker.KEY_FORCE_FULL_SYNC to forceFull))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(UNIQUE_SYNC_NOW, ExistingWorkPolicy.REPLACE, req)
    }

    fun enqueueOfflineDownload(context: Context, videoId: String, wifiOnly: Boolean) {
        val networkType = if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
        val req = OneTimeWorkRequestBuilder<OfflineAudioDownloadWorker>()
            .setInputData(workDataOf(OfflineAudioDownloadWorker.KEY_VIDEO_ID to videoId))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(networkType)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 20, TimeUnit.SECONDS)
            .addTag("offline_audio_dl")
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork("mediax_offline_$videoId", ExistingWorkPolicy.KEEP, req)
    }
}
