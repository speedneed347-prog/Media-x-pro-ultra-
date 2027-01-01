package com.example.core.archive.workers

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.core.archive.ArchiveFirestoreRepository
import com.example.data.local.ArchiveSyncEntity
import com.example.data.local.MediaXDatabase
import com.google.firebase.Firebase
import com.google.firebase.auth.auth

/**
 * Incrementally synchronizes public archived channel and track metadata from Firestore
 * into the local Room cache without downloading audio files automatically.
 */
class LibrarySyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (Firebase.auth.currentUser == null) {
            return Result.success()
        }
        val dao = MediaXDatabase.getInstance(applicationContext).archiveDao()
        val repo = ArchiveFirestoreRepository(applicationContext)
        val prevSync = dao.getSyncState()
        val updatedAfterMs = if (inputData.getBoolean(KEY_FORCE_FULL_SYNC, false)) {
            0L
        } else {
            prevSync?.lastSyncedAt ?: 0L
        }

        val channelsRes = repo.fetchChannelsPage(pageSize = 50L)
        val tracksRes = repo.fetchCompletedTracksPage(updatedAfterMs = updatedAfterMs, pageSize = 100L)

        if (channelsRes.isFailure && tracksRes.isFailure) {
            val err = tracksRes.exceptionOrNull()?.message
                ?: channelsRes.exceptionOrNull()?.message
                ?: "Library sync failed."
            dao.upsertSyncState(
                (prevSync ?: ArchiveSyncEntity()).copy(lastError = err),
            )
            return if (runAttemptCount < 3) Result.retry() else Result.failure()
        }

        val channels = channelsRes.getOrDefault(emptyList())
        val tracks = tracksRes.getOrDefault(emptyList())
        if (channels.isNotEmpty()) dao.upsertChannels(channels)
        if (tracks.isNotEmpty()) dao.upsertTracks(tracks)

        val now = System.currentTimeMillis()
        dao.upsertSyncState(
            ArchiveSyncEntity(
                id = "global",
                lastSyncedAt = now,
                lastSyncCursor = tracks.lastOrNull()?.videoId,
                lastError = null,
                syncedTrackCount = tracks.size,
                syncedChannelCount = channels.size,
            ),
        )
        return Result.success()
    }

    companion object {
        const val KEY_FORCE_FULL_SYNC = "force_full_sync"
    }
}
