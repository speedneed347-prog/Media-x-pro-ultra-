package com.example.data.repository

import android.content.Context
import android.net.Uri
import com.example.core.player.AspectResizeMode
import com.example.core.player.EqPresetData
import com.example.core.player.PlayerMediaRequest
import com.example.core.player.PlayerOrientationPref
import com.example.core.player.PlayerSettings
import com.example.data.local.EqCustomPresetEntity
import com.example.data.local.FavoriteTrackEntity
import com.example.data.local.MediaBookmarkEntity
import com.example.data.local.PlaybackHistoryEntity
import com.example.data.local.PlayerDao
import com.example.data.local.PlaylistEntity
import com.example.data.local.PlaylistItemEntity
import com.example.data.local.SavedQueueItemEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

class PlaylistRepository(private val dao: PlayerDao) {
    val playlists: Flow<List<PlaylistEntity>> = dao.observePlaylists()
    val favorites: Flow<List<FavoriteTrackEntity>> = dao.observeFavorites()
    val history: Flow<List<PlaybackHistoryEntity>> = dao.observeHistory(100)
    val savedQueue: Flow<List<SavedQueueItemEntity>> = dao.observeSavedQueue()
    val customEqPresets: Flow<List<EqCustomPresetEntity>> = dao.observeCustomEqPresets()

    fun observePlaylistItems(playlistId: String): Flow<List<PlaylistItemEntity>> =
        dao.observePlaylistItems(playlistId)

    fun observeIsFavorite(mediaId: String): Flow<Boolean> = dao.observeIsFavorite(mediaId)

    suspend fun createPlaylist(name: String, mediaKind: String, initialItems: List<PlayerMediaRequest> = emptyList()): PlaylistEntity {
        val now = System.currentTimeMillis()
        val entity = PlaylistEntity(
            id = UUID.randomUUID().toString(),
            name = name.trim().ifBlank { "Untitled Playlist" },
            mediaKind = mediaKind,
            createdAt = now,
            updatedAt = now,
        )
        dao.upsertPlaylist(entity)
        if (initialItems.isNotEmpty()) {
            val rows = initialItems.mapIndexed { idx, req ->
                PlaylistItemEntity(
                    playlistId = entity.id,
                    mediaId = req.id,
                    title = req.title,
                    uriString = req.uri.toString(),
                    subtitle = req.subtitle,
                    artworkUrl = req.artworkUrl,
                    isLocalFile = req.isLocalFile,
                    durationMs = 0L,
                    sortOrder = idx,
                    addedAt = now,
                )
            }
            dao.insertPlaylistItems(rows)
        }
        return entity
    }

    suspend fun renamePlaylist(playlistId: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        dao.renamePlaylist(playlistId, clean, System.currentTimeMillis())
    }

    suspend fun deletePlaylist(playlistId: String) {
        dao.deletePlaylist(playlistId)
    }

    suspend fun addItemToPlaylist(playlistId: String, item: PlayerMediaRequest, durationMs: Long = 0L) {
        val existing = dao.getPlaylistItems(playlistId)
        val nextOrder = (existing.maxOfOrNull { it.sortOrder } ?: -1) + 1
        dao.insertPlaylistItems(
            listOf(
                PlaylistItemEntity(
                    playlistId = playlistId,
                    mediaId = item.id,
                    title = item.title,
                    uriString = item.uri.toString(),
                    subtitle = item.subtitle,
                    artworkUrl = item.artworkUrl,
                    isLocalFile = item.isLocalFile,
                    durationMs = durationMs,
                    sortOrder = nextOrder,
                    addedAt = System.currentTimeMillis(),
                ),
            ),
        )
    }

    suspend fun removePlaylistItem(rowId: Long) {
        dao.deletePlaylistItem(rowId)
    }

    suspend fun reorderPlaylistItems(playlistId: String, items: List<PlaylistItemEntity>) {
        dao.replacePlaylistItems(
            playlistId,
            items.mapIndexed { idx, item -> item.copy(sortOrder = idx) },
        )
    }

    suspend fun getPlaylistRequests(playlistId: String): List<PlayerMediaRequest> =
        dao.getPlaylistItems(playlistId).map {
            PlayerMediaRequest(
                id = it.mediaId,
                title = it.title,
                uri = Uri.parse(it.uriString),
                subtitle = it.subtitle,
                artworkUrl = it.artworkUrl,
                isLocalFile = it.isLocalFile,
            )
        }

    suspend fun toggleFavorite(item: PlayerMediaRequest, isCurrentlyFavorite: Boolean, mediaKind: String, durationMs: Long) {
        if (isCurrentlyFavorite) {
            dao.removeFavorite(item.id)
        } else {
            dao.upsertFavorite(
                FavoriteTrackEntity(
                    mediaId = item.id,
                    title = item.title,
                    uriString = item.uri.toString(),
                    subtitle = item.subtitle,
                    artworkUrl = item.artworkUrl,
                    isLocalFile = item.isLocalFile,
                    mediaKind = mediaKind,
                    durationMs = durationMs,
                    addedAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    suspend fun recordHistory(item: PlayerMediaRequest, mediaKind: String, positionMs: Long, durationMs: Long) {
        val prev = dao.getHistoryEntry(item.id)
        dao.upsertHistory(
            PlaybackHistoryEntity(
                mediaId = item.id,
                title = item.title,
                uriString = item.uri.toString(),
                subtitle = item.subtitle,
                artworkUrl = item.artworkUrl,
                isLocalFile = item.isLocalFile,
                mediaKind = mediaKind,
                lastPositionMs = positionMs.coerceAtLeast(0L),
                durationMs = durationMs.coerceAtLeast(0L),
                playCount = (prev?.playCount ?: 0) + 1,
                lastPlayedAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun clearHistory() = dao.clearHistory()

    suspend fun saveQueue(queue: List<PlayerMediaRequest>, mediaKind: String) {
        val rows = queue.mapIndexed { idx, req ->
            SavedQueueItemEntity(
                mediaId = req.id,
                title = req.title,
                uriString = req.uri.toString(),
                subtitle = req.subtitle,
                artworkUrl = req.artworkUrl,
                isLocalFile = req.isLocalFile,
                mediaKind = mediaKind,
                durationMs = 0L,
                sortOrder = idx,
            )
        }
        dao.replaceSavedQueue(rows)
    }

    suspend fun restoreQueue(): List<PlayerMediaRequest> =
        dao.getSavedQueue().map {
            PlayerMediaRequest(
                id = it.mediaId,
                title = it.title,
                uri = Uri.parse(it.uriString),
                subtitle = it.subtitle,
                artworkUrl = it.artworkUrl,
                isLocalFile = it.isLocalFile,
            )
        }

    suspend fun saveCustomEqPreset(name: String, bands: List<Int>, preampMb: Int, bass: Int, virt: Int): EqPresetData {
        val id = "custom_${UUID.randomUUID()}"
        val padded = List(10) { idx -> bands.getOrElse(idx) { 0 } }
        dao.upsertCustomEqPreset(
            EqCustomPresetEntity(
                id = id,
                name = name.trim().ifBlank { "Custom Preset" },
                bandLevelsCsv = padded.joinToString(","),
                preampMb = preampMb,
                bassBoostStrength = bass,
                virtualizerStrength = virt,
                createdAt = System.currentTimeMillis(),
            ),
        )
        return EqPresetData(
            id = id,
            name = name.trim().ifBlank { "Custom Preset" },
            bandLevelsMb = padded,
            preampMb = preampMb,
            bassBoostStrength = bass,
            virtualizerStrength = virt,
            isBuiltIn = false,
        )
    }

    suspend fun renameCustomEqPreset(id: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        dao.renameCustomEqPreset(id, clean)
    }

    suspend fun deleteCustomEqPreset(id: String) = dao.deleteCustomEqPreset(id)
}

class BookmarkRepository(private val dao: PlayerDao) {
    fun observeForMedia(mediaId: String): Flow<List<MediaBookmarkEntity>> =
        dao.observeBookmarksForMedia(mediaId)

    suspend fun addBookmark(mediaId: String, label: String, positionMs: Long): Long =
        dao.insertBookmark(
            MediaBookmarkEntity(
                mediaId = mediaId,
                label = label.trim().ifBlank { "Bookmark" },
                positionMs = positionMs.coerceAtLeast(0L),
                createdAt = System.currentTimeMillis(),
            ),
        )

    suspend fun renameBookmark(id: Long, label: String) {
        val clean = label.trim()
        if (clean.isEmpty()) return
        dao.renameBookmark(id, clean)
    }

    suspend fun deleteBookmark(id: Long) = dao.deleteBookmark(id)
}

class PlayerSettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<PlayerSettings> = _settings.asStateFlow()

    private fun load(): PlayerSettings {
        val orientName = prefs.getString("default_orientation", PlayerOrientationPref.AUTO.name)
        val aspectName = prefs.getString("default_aspect", AspectResizeMode.FIT.name)
        return PlayerSettings(
            defaultSpeed = prefs.getFloat("default_speed", 1.0f).coerceIn(0.25f, 3.0f),
            doubleTapSeekSeconds = prefs.getInt("double_tap_seek_sec", 10).coerceIn(5, 60),
            controlTimeoutSeconds = prefs.getInt("control_timeout_sec", 4).coerceIn(2, 15),
            defaultOrientation = runCatching { PlayerOrientationPref.valueOf(orientName ?: "AUTO") }
                .getOrDefault(PlayerOrientationPref.AUTO),
            defaultAspectRatio = runCatching { AspectResizeMode.valueOf(aspectName ?: "FIT") }
                .getOrDefault(AspectResizeMode.FIT),
            brightnessGestureEnabled = prefs.getBoolean("gesture_brightness", true),
            volumeGestureEnabled = prefs.getBoolean("gesture_volume", true),
            seekGestureEnabled = prefs.getBoolean("gesture_seek", true),
            pinchZoomEnabled = prefs.getBoolean("gesture_pinch_zoom", true),
            resumeVideoPlayback = prefs.getBoolean("resume_video", true),
            keepScreenOn = prefs.getBoolean("keep_screen_on", true),
            defaultSubtitleSizeSp = prefs.getFloat("subtitle_size_sp", 17f).coerceIn(12f, 30f),
            defaultSubtitleBottomDp = prefs.getFloat("subtitle_bottom_dp", 28f).coerceIn(8f, 120f),
            defaultSubtitleTextColor = prefs.getLong("subtitle_text_color", 0xFFFFFFFFL),
            defaultSubtitleBgColor = prefs.getLong("subtitle_bg_color", 0x99000000L),
            defaultEqPresetName = prefs.getString("default_eq_preset", "Flat") ?: "Flat",
            defaultBassBoost = prefs.getInt("default_bass_boost", 0).coerceIn(0, 1000),
            defaultVirtualizer = prefs.getInt("default_virtualizer", 0).coerceIn(0, 1000),
            resumeAudioPlayback = prefs.getBoolean("resume_audio", true),
            audioNotificationEnabled = prefs.getBoolean("audio_notification", true),
            pauseOnHeadphoneUnplug = prefs.getBoolean("pause_headphone_unplug", true),
        )
    }

    fun update(transform: (PlayerSettings) -> PlayerSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        prefs.edit()
            .putFloat("default_speed", next.defaultSpeed)
            .putInt("double_tap_seek_sec", next.doubleTapSeekSeconds)
            .putInt("control_timeout_sec", next.controlTimeoutSeconds)
            .putString("default_orientation", next.defaultOrientation.name)
            .putString("default_aspect", next.defaultAspectRatio.name)
            .putBoolean("gesture_brightness", next.brightnessGestureEnabled)
            .putBoolean("gesture_volume", next.volumeGestureEnabled)
            .putBoolean("gesture_seek", next.seekGestureEnabled)
            .putBoolean("gesture_pinch_zoom", next.pinchZoomEnabled)
            .putBoolean("resume_video", next.resumeVideoPlayback)
            .putBoolean("keep_screen_on", next.keepScreenOn)
            .putFloat("subtitle_size_sp", next.defaultSubtitleSizeSp)
            .putFloat("subtitle_bottom_dp", next.defaultSubtitleBottomDp)
            .putLong("subtitle_text_color", next.defaultSubtitleTextColor)
            .putLong("subtitle_bg_color", next.defaultSubtitleBgColor)
            .putString("default_eq_preset", next.defaultEqPresetName)
            .putInt("default_bass_boost", next.defaultBassBoost)
            .putInt("default_virtualizer", next.defaultVirtualizer)
            .putBoolean("resume_audio", next.resumeAudioPlayback)
            .putBoolean("audio_notification", next.audioNotificationEnabled)
            .putBoolean("pause_headphone_unplug", next.pauseOnHeadphoneUnplug)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "mediax_player_settings"
    }
}
