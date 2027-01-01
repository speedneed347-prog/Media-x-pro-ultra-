package com.example.core.archive.workers

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.core.archive.OfflineAudioDownloader
import com.example.data.local.MediaXDatabase
import com.example.data.local.OfflineTrackEntity

/**
 * Downloads an archived cloud audio track into private app storage for offline playback
 * with Range resume, SHA-256 integrity verification, and Room persistence.
 */
class OfflineAudioDownloadWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val videoId = inputData.getString(KEY_VIDEO_ID) ?: return Result.failure()
        val dao = MediaXDatabase.getInstance(applicationContext).archiveDao()
        val track = dao.getTrack(videoId) ?: return Result.failure()

        val downloader = OfflineAudioDownloader(applicationContext)
        val result = downloader.download(
            channelId = track.channelId,
            videoId = track.videoId,
            audioUrl = track.audioUrl,
            expectedSizeBytes = track.fileSizeBytes,
            expectedSha256 = track.sha256Hash.takeIf { it.isNotBlank() },
            ext = track.format.ifBlank { "m4a" },
            onProgress = { downloaded, total ->
                val pct = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else -1
                setProgressAsync(
                    workDataOf(
                        KEY_VIDEO_ID to videoId,
                        KEY_PROGRESS_PERCENT to pct,
                        KEY_BYTES_DOWNLOADED to downloaded,
                        KEY_BYTES_TOTAL to total,
                    ),
                )
            },
        )

        return result.fold(
            onSuccess = { out ->
                dao.upsertOfflineTrack(
                    OfflineTrackEntity(
                        videoId = track.videoId,
                        channelId = track.channelId,
                        localFilePath = out.file.absolutePath,
                        sizeBytes = out.sizeBytes,
                        sha256Hash = out.sha256Hex,
                        downloadedAt = System.currentTimeMillis(),
                        verified = true,
                    ),
                )
                Result.success(workDataOf(KEY_VIDEO_ID to videoId))
            },
            onFailure = {
                if (runAttemptCount < 3) Result.retry() else Result.failure()
            },
        )
    }

    companion object {
        const val KEY_VIDEO_ID = "video_id"
        const val KEY_PROGRESS_PERCENT = "progress_percent"
        const val KEY_BYTES_DOWNLOADED = "bytes_downloaded"
        const val KEY_BYTES_TOTAL = "bytes_total"
    }
}
