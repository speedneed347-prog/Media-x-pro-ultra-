package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ArchiveDao {
    // Channels
    @Query("SELECT * FROM archived_channels ORDER BY channelName COLLATE NOCASE ASC")
    fun observeChannels(): Flow<List<ArchivedChannelEntity>>

    @Query("SELECT * FROM archived_channels WHERE channelId = :channelId LIMIT 1")
    suspend fun getChannel(channelId: String): ArchivedChannelEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertChannels(channels: List<ArchivedChannelEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertChannel(channel: ArchivedChannelEntity)

    // Tracks
    @Query("SELECT * FROM archived_tracks ORDER BY updatedAt DESC")
    fun observeTracks(): Flow<List<ArchivedTrackEntity>>

    @Query("SELECT * FROM archived_tracks WHERE videoId = :videoId LIMIT 1")
    suspend fun getTrack(videoId: String): ArchivedTrackEntity?

    @Query("SELECT * FROM archived_tracks WHERE channelId = :channelId ORDER BY title COLLATE NOCASE ASC")
    fun observeTracksByChannel(channelId: String): Flow<List<ArchivedTrackEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrack(track: ArchivedTrackEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTracks(tracks: List<ArchivedTrackEntity>)

    @Query("DELETE FROM archived_tracks WHERE videoId = :videoId")
    suspend fun deleteTrack(videoId: String)

    // Jobs
    @Query("SELECT * FROM archive_jobs ORDER BY updatedAt DESC")
    fun observeJobs(): Flow<List<ArchiveJobEntity>>

    @Query("SELECT * FROM archive_jobs WHERE videoId = :videoId LIMIT 1")
    suspend fun getJob(videoId: String): ArchiveJobEntity?

    @Query("SELECT * FROM archive_jobs WHERE state IN ('FAILED', 'WAITING_FOR_NETWORK', 'PENDING')")
    suspend fun getRetryableJobs(): List<ArchiveJobEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertJob(job: ArchiveJobEntity)

    @Query("DELETE FROM archive_jobs WHERE videoId = :videoId")
    suspend fun deleteJob(videoId: String)

    // Offline Tracks
    @Query("SELECT * FROM offline_tracks ORDER BY downloadedAt DESC")
    fun observeOfflineTracks(): Flow<List<OfflineTrackEntity>>

    @Query("SELECT * FROM offline_tracks WHERE videoId = :videoId LIMIT 1")
    suspend fun getOfflineTrack(videoId: String): OfflineTrackEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertOfflineTrack(track: OfflineTrackEntity)

    @Query("DELETE FROM offline_tracks WHERE videoId = :videoId")
    suspend fun deleteOfflineTrack(videoId: String)

    // Sync state
    @Query("SELECT * FROM archive_sync_state WHERE id = 'global' LIMIT 1")
    fun observeSyncState(): Flow<ArchiveSyncEntity?>

    @Query("SELECT * FROM archive_sync_state WHERE id = 'global' LIMIT 1")
    suspend fun getSyncState(): ArchiveSyncEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSyncState(state: ArchiveSyncEntity)
}
