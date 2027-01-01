package com.example.core.archive.workers

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.core.archive.ArchiveAudioProcessor
import com.example.core.archive.ArchiveQualityPreset
import com.example.core.archive.ArchiveState
import com.example.core.archive.AudioArchiveSettingsStore
import com.example.data.local.MediaXDatabase
import java.io.File

/**
 * Step 2 of the MediaX Audio Archive pipeline:
 * Reuses existing FFmpeg/FFprobe binaries to extract/encode audio into M4A (AAC-LC)
 * without re-encoding already suitable audio or modifying the original video.
 */
class AudioEncodingWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val videoId = inputData.getString(AudioExtractionWorker.KEY_VIDEO_ID) ?: return Result.failure()
        val dao = MediaXDatabase.getInstance(applicationContext).archiveDao()
        val job = dao.getJob(videoId) ?: return Result.failure()

        // Idempotent resume: reuse already encoded and verified audio file.
        val existingPath = job.localAudioPath
        if (existingPath != null && File(existingPath).exists() && !job.localAudioSha256.isNullOrBlank()) {
            return Result.success(workDataOf(AudioExtractionWorker.KEY_VIDEO_ID to videoId))
        }

        val sourceFile = File(job.sourceVideoPath)
        if (!sourceFile.exists() || sourceFile.length() <= 0L) {
            dao.upsertJob(
                job.copy(
                    state = ArchiveState.FAILED.name,
                    lastError = "Source video file no longer exists on device.",
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            return Result.failure()
        }

        dao.upsertJob(
            job.copy(
                state = ArchiveState.ENCODING.name,
                lastError = null,
                updatedAt = System.currentTimeMillis(),
            ),
        )

        val settings = AudioArchiveSettingsStore(applicationContext).read()
        val preset = ArchiveQualityPreset.fromId(job.qualityPreset)
        val processor = ArchiveAudioProcessor(applicationContext)
        val outcome = processor.extractAndEncode(
            videoId = videoId,
            sourceVideoFile = sourceFile,
            preset = preset,
        )

        return outcome.fold(
            onSuccess = { encoded ->
                val nextState = if (settings.isReadyForPublicUploads) {
                    ArchiveState.CREATING_REPOSITORY
                } else {
                    ArchiveState.WAITING_FOR_NETWORK
                }
                val note = if (settings.hasConfiguredBackend) {
                    null
                } else {
                    "Audio encoded locally (${encoded.bitrateKbps} kbps M4A). Configure your HTTPS backend URL in Audio Archive Settings to upload."
                }
                dao.upsertJob(
                    job.copy(
                        state = nextState.name,
                        localAudioPath = encoded.outputFile.absolutePath,
                        localAudioSizeBytes = encoded.sizeBytes,
                        localAudioSha256 = encoded.sha256Hex,
                        durationSec = encoded.durationSec.takeIf { it > 0L } ?: job.durationSec,
                        lastError = note,
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
                Result.success(workDataOf(AudioExtractionWorker.KEY_VIDEO_ID to videoId))
            },
            onFailure = { err ->
                dao.upsertJob(
                    job.copy(
                        state = ArchiveState.FAILED.name,
                        retryCount = job.retryCount + 1,
                        lastError = err.message ?: "FFmpeg audio encoding failed.",
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
                Result.failure()
            },
        )
    }
}
