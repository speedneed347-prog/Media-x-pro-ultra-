package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "archived_channels")
data class ArchivedChannelEntity(
    @PrimaryKey val channelId: String,
    val channelName: String,
    val repositoryName: String,
    val repositoryUrl: String,
    val trackCount: Int,
    val lastSyncedAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "archived_tracks",
    indices = [
        Index(value = ["channelId"]),
        Index(value = ["archiveStatus"]),
    ],
)
data class ArchivedTrackEntity(
    @PrimaryKey val videoId: String,
    val channelId: String,
    val channelName: String,
    val title: String,
    val originalUrl: String,
    val audioUrl: String,
    val thumbnailUrl: String?,
    val metadataUrl: String?,
    val durationSec: Long,
    val fileSizeBytes: Long,
    val format: String,
    val codec: String,
    val bitrateKbps: Int,
    val sha256Hash: String,
    val archiveStatus: String,
    val isOnlineAvailable: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "archive_jobs",
    indices = [
        Index(value = ["state"]),
        Index(value = ["channelId"]),
    ],
)
data class ArchiveJobEntity(
    @PrimaryKey val videoId: String,
    val channelId: String,
    val channelName: String,
    val title: String,
    val originalUrl: String,
    val sourceVideoPath: String,
    val thumbnailSourceUrl: String?,
    val durationSec: Long,
    val qualityPreset: String,
    val state: String,
    val localAudioPath: String? = null,
    val localThumbnailPath: String? = null,
    val localMetadataPath: String? = null,
    val localAudioSizeBytes: Long = 0L,
    val localAudioSha256: String? = null,
    val repositoryName: String? = null,
    val repositoryUrl: String? = null,
    val audioUrl: String? = null,
    val thumbnailUrl: String? = null,
    val metadataUrl: String? = null,
    val audioUploaded: Boolean = false,
    val thumbnailUploaded: Boolean = false,
    val metadataUploaded: Boolean = false,
    val indexUpdated: Boolean = false,
    val firebaseSynced: Boolean = false,
    val retryCount: Int = 0,
    val lastError: String? = null,
    val userAuthorizedPublic: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "offline_tracks",
    indices = [Index(value = ["channelId"])],
)
data class OfflineTrackEntity(
    @PrimaryKey val videoId: String,
    val channelId: String,
    val localFilePath: String,
    val sizeBytes: Long,
    val sha256Hash: String,
    val downloadedAt: Long,
    val verified: Boolean,
)

@Entity(tableName = "archive_sync_state")
data class ArchiveSyncEntity(
    @PrimaryKey val id: String = "global",
    val lastSyncedAt: Long = 0L,
    val lastSyncCursor: String? = null,
    val lastError: String? = null,
    val syncedTrackCount: Int = 0,
    val syncedChannelCount: Int = 0,
)
