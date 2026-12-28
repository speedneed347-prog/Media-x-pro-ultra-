package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey val id: String,
    val name: String,
    val mediaKind: String, // "VIDEO" or "AUDIO"
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "playlist_items",
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["id"],
            childColumns = ["playlistId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("playlistId")],
)
data class PlaylistItemEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val playlistId: String,
    val mediaId: String,
    val title: String,
    val uriString: String,
    val subtitle: String?,
    val artworkUrl: String?,
    val isLocalFile: Boolean,
    val durationMs: Long,
    val sortOrder: Int,
    val addedAt: Long,
)

@Entity(
    tableName = "media_bookmarks",
    indices = [Index("mediaId")],
)
data class MediaBookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val mediaId: String,
    val label: String,
    val positionMs: Long,
    val createdAt: Long,
)

@Entity(tableName = "playback_history")
data class PlaybackHistoryEntity(
    @PrimaryKey val mediaId: String,
    val title: String,
    val uriString: String,
    val subtitle: String?,
    val artworkUrl: String?,
    val isLocalFile: Boolean,
    val mediaKind: String, // "VIDEO" or "AUDIO"
    val lastPositionMs: Long,
    val durationMs: Long,
    val playCount: Int,
    val lastPlayedAt: Long,
)

@Entity(tableName = "favorite_tracks")
data class FavoriteTrackEntity(
    @PrimaryKey val mediaId: String,
    val title: String,
    val uriString: String,
    val subtitle: String?,
    val artworkUrl: String?,
    val isLocalFile: Boolean,
    val mediaKind: String,
    val durationMs: Long,
    val addedAt: Long,
)

@Entity(tableName = "saved_queue_items")
data class SavedQueueItemEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val mediaId: String,
    val title: String,
    val uriString: String,
    val subtitle: String?,
    val artworkUrl: String?,
    val isLocalFile: Boolean,
    val mediaKind: String,
    val durationMs: Long,
    val sortOrder: Int,
)

@Entity(tableName = "eq_custom_presets")
data class EqCustomPresetEntity(
    @PrimaryKey val id: String,
    val name: String,
    val bandLevelsCsv: String, // 10 comma-separated integer values in millibels
    val preampMb: Int,
    val bassBoostStrength: Int, // 0..1000
    val virtualizerStrength: Int, // 0..1000
    val createdAt: Long,
)
