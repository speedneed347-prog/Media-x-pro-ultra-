package com.example.core.archive.workers

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.core.archive.ArchiveAudioProcessor
import com.example.core.archive.ArchiveState
import com.example.data.local.MediaXDatabase
import java.io.File

/**
 * Step 1 of the MediaX Audio Archive pipeline:
 * Validates the original downloaded video, checks source eligibility & authorization,
 * fetches the thumbnail into staging, and prepares the job for AudioEncodingWorker.
 */
class AudioExtractionWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val videoId = inputData.getString(KEY_VIDEO_ID) ?: return Result.failure()
        val dao = MediaXDatabase.getInstance(applicationContext).archiveDao()
        val job = dao.getJob(videoId) ?: return Result.failure()

        if (!job.userAuthorizedPublic) {
            dao.upsertJob(
                job.copy(
                    state = ArchiveState.CANCELLED.name,
                    lastError = "Public archive consent is required before uploading.",
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            return Result.failure()
        }

        val sourceFile = File(job.sourceVideoPath)
        if (!sourceFile.exists() || sourceFile.length() <= 0L) {
            dao.upsertJob(
                job.copy(
                    state = ArchiveState.FAILED.name,
                    lastError = "Original downloaded video file is missing.",
                    retryCount = job.retryCount + 1,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            return Result.failure()
        }

        dao.upsertJob(
            job.copy(
                state = ArchiveState.EXTRACTING.name,
                lastError = null,
                updatedAt = System.currentTimeMillis(),
            ),
        )

        val processor = ArchiveAudioProcessor(applicationContext)
        val thumbFile = if (job.localThumbnailPath != null && File(job.localThumbnailPath).exists()) {
            File(job.localThumbnailPath)
        } else {
            processor.fetchThumbnailToStaging(videoId, job.thumbnailSourceUrl)
        }

        dao.upsertJob(
            job.copy(
                state = ArchiveState.ENCODING.name,
                localThumbnailPath = thumbFile?.absolutePath,
                updatedAt = System.currentTimeMillis(),
            ),
        )

        return Result.success(workDataOf(KEY_VIDEO_ID to videoId))
    }

    companion object {
        const val KEY_VIDEO_ID = "video_id"
    }
}
