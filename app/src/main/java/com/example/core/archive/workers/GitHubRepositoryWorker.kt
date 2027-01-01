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

/**
 * Step 3 of the MediaX Audio Archive pipeline:
 * Ensures the corresponding public channel-based GitHub repository exists via the
 * authenticated server-side backend API.
 */
class GitHubRepositoryWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val videoId = inputData.getString(AudioExtractionWorker.KEY_VIDEO_ID) ?: return Result.failure()
        val dao = MediaXDatabase.getInstance(applicationContext).archiveDao()
        val job = dao.getJob(videoId) ?: return Result.failure()

        // Idempotent resume if repository was already created/resolved.
        if (!job.repositoryName.isNullOrBlank() && !job.repositoryUrl.isNullOrBlank()) {
            return Result.success(workDataOf(AudioExtractionWorker.KEY_VIDEO_ID to videoId))
        }

        val settings = AudioArchiveSettingsStore(applicationContext).read()
        if (!settings.hasConfiguredBackend) {
            dao.upsertJob(
                job.copy(
                    state = ArchiveState.WAITING_FOR_NETWORK.name,
                    lastError = "Configure your deployed HTTPS backend URL in Audio Archive Settings to create GitHub repositories.",
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            return Result.failure()
        }

        dao.upsertJob(
            job.copy(
                state = ArchiveState.CREATING_REPOSITORY.name,
                lastError = null,
                updatedAt = System.currentTimeMillis(),
            ),
        )

        val suggestedRepo = YouTubeMetadataHelper.buildRepositoryName(job.channelName, job.channelId)
        val client = ArchiveBackendClient()
        return when (
            val res = client.ensureRepository(
                baseUrl = settings.backendBaseUrl,
                channelId = job.channelId,
                channelName = job.channelName,
                suggestedRepoName = suggestedRepo,
                userAuthorizedPublic = job.userAuthorizedPublic,
            )
        ) {
            is ArchiveBackendResult.Success -> {
                dao.upsertJob(
                    job.copy(
                        state = ArchiveState.UPLOADING_AUDIO.name,
                        repositoryName = res.data.repositoryName,
                        repositoryUrl = res.data.repositoryUrl,
                        lastError = null,
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
                Result.success(workDataOf(AudioExtractionWorker.KEY_VIDEO_ID to videoId))
            }
            is ArchiveBackendResult.RateLimited -> {
                dao.upsertJob(
                    job.copy(
                        state = ArchiveState.WAITING_FOR_NETWORK.name,
                        retryCount = job.retryCount + 1,
                        lastError = "GitHub rate limit reached. Retrying shortly.",
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
                if (runAttemptCount < 4) Result.retry() else Result.failure()
            }
            is ArchiveBackendResult.Conflict -> {
                dao.upsertJob(
                    job.copy(
                        state = ArchiveState.FAILED.name,
                        retryCount = job.retryCount + 1,
                        lastError = res.message,
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
                if (runAttemptCount < 3) Result.retry() else Result.failure()
            }
            is ArchiveBackendResult.Error -> {
                dao.upsertJob(
                    job.copy(
                        state = if (res.retryable) ArchiveState.WAITING_FOR_NETWORK.name else ArchiveState.FAILED.name,
                        retryCount = job.retryCount + 1,
                        lastError = res.message,
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
                if (res.retryable && runAttemptCount < 4) Result.retry() else Result.failure()
            }
        }
    }
}
