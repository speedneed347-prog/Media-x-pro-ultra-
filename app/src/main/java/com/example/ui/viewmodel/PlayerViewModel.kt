package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.player.AudioEffectUiState
import com.example.core.player.EqPresetData
import com.example.core.player.MediaTrackInfo
import com.example.core.player.PlaybackController
import com.example.core.player.PlaybackUiState
import com.example.core.player.PlayerMediaRequest
import com.example.core.player.PlayerMode
import com.example.core.player.PlayerSettings
import com.example.core.player.SubtitleStyleConfig
import com.example.data.local.EqCustomPresetEntity
import com.example.data.local.FavoriteTrackEntity
import com.example.data.local.MediaBookmarkEntity
import com.example.data.local.MediaXDatabase
import com.example.data.local.PlaybackHistoryEntity
import com.example.data.local.PlaylistEntity
import com.example.data.local.PlaylistItemEntity
import com.example.data.local.SavedQueueItemEntity
import com.example.data.repository.BookmarkRepository
import com.example.data.repository.PlaylistRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerViewModel(app: Application) : AndroidViewModel(app) {

    val controller: PlaybackController = PlaybackController.getInstance(app)
    private val db = MediaXDatabase.getInstance(app)
    private val playlistRepo = PlaylistRepository(db.playerDao())
    private val bookmarkRepo = BookmarkRepository(db.playerDao())

    val playbackState: StateFlow<PlaybackUiState> = controller.uiState
    val activeCues = controller.activeCues
    val effectState: StateFlow<AudioEffectUiState> = controller.effectManager.state
    val settings: StateFlow<PlayerSettings> = controller.settingsRepo.settings

    val playlists: StateFlow<List<PlaylistEntity>> = playlistRepo.playlists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val favorites: StateFlow<List<FavoriteTrackEntity>> = playlistRepo.favorites
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val history: StateFlow<List<PlaybackHistoryEntity>> = playlistRepo.history
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val savedQueue: StateFlow<List<SavedQueueItemEntity>> = playlistRepo.savedQueue
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val customEqPresets: StateFlow<List<EqPresetData>> = playlistRepo.customEqPresets
        .map { rows ->
            rows.map { row ->
                EqPresetData(
                    id = row.id,
                    name = row.name,
                    bandLevelsMb = row.bandLevelsCsv.split(",").mapNotNull { it.trim().toIntOrNull() }.let { parsed ->
                        List(10) { idx -> parsed.getOrElse(idx) { 0 } }
                    },
                    preampMb = row.preampMb,
                    bassBoostStrength = row.bassBoostStrength,
                    virtualizerStrength = row.virtualizerStrength,
                    isBuiltIn = false,
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val activeBookmarks: StateFlow<List<MediaBookmarkEntity>> = playbackState
        .map { it.currentMedia?.id }
        .distinctUntilChanged()
        .flatMapLatest { id -> if (id != null) bookmarkRepo.observeForMedia(id) else flowOf(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val isCurrentFavorite: StateFlow<Boolean> = playbackState
        .map { it.currentMedia?.id }
        .distinctUntilChanged()
        .flatMapLatest { id -> if (id != null) playlistRepo.observeIsFavorite(id) else flowOf(false) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun observePlaylistItems(playlistId: String): Flow<List<PlaylistItemEntity>> =
        playlistRepo.observePlaylistItems(playlistId)

    // --- Playback Actions ---
    fun openMedia(
        request: PlayerMediaRequest,
        queue: List<PlayerMediaRequest> = listOf(request),
        openAsAudio: Boolean = request.isAudioOnlySource,
    ) = controller.openMedia(request, queue, openAsAudio = openAsAudio)

    fun playPause() = controller.playPause()
    fun seekTo(posMs: Long) = controller.seekTo(posMs)
    fun seekBy(deltaMs: Long) = controller.seekBy(deltaMs)
    fun next() = controller.next()
    fun previous() = controller.previous()
    fun setSpeed(speed: Float) = controller.setSpeed(speed)
    fun toggleMute() = controller.toggleMute()
    fun cycleRepeatMode() = controller.cycleRepeatMode()
    fun toggleShuffle() = controller.toggleShuffle()
    fun switchToAudioMode(expanded: Boolean = true) = controller.switchToAudioMode(expanded)
    fun switchToVideoMode() = controller.switchToVideoMode()
    fun minimizeAudio() = controller.minimizeAudioPlayer()
    fun expandAudio() = controller.expandAudioPlayer()
    fun closePlayer() = controller.closePlayer()
    fun toggleAbPoint() = controller.toggleAbPoint()
    fun clearAbLoop() = controller.clearAbLoop()
    fun setSleepTimerMinutes(minutes: Int?) = controller.setSleepTimerMinutes(minutes)
    fun selectAudioTrack(track: MediaTrackInfo) = controller.selectAudioTrack(track)
    fun selectSubtitleTrack(track: MediaTrackInfo) = controller.selectSubtitleTrack(track)
    fun disableSubtitles() = controller.disableSubtitles()
    fun loadExternalSubtitle(uri: Uri) = controller.loadExternalSubtitle(uri)
    fun updateSubtitleStyle(transform: (SubtitleStyleConfig) -> SubtitleStyleConfig) = controller.updateSubtitleStyle(transform)
    fun refreshFfprobeInfo() = controller.refreshMediaDetailsWithFfprobe()
    fun clearBanner() = controller.clearBanner()

    // --- Queue ---
    fun addToQueue(item: PlayerMediaRequest) = controller.addToQueue(item)
    fun playQueueIndex(index: Int) = controller.playQueueIndex(index)
    fun removeQueueIndex(index: Int) = controller.removeQueueItemSafe(index)
    fun moveQueueItem(from: Int, to: Int) = controller.moveQueueItem(from, to)

    private fun PlaybackController.removeQueueItemSafe(index: Int) = removeQueueIndex(index)

    fun saveCurrentQueue() {
        val state = playbackState.value
        val kind = if (state.mode == PlayerMode.VIDEO) "VIDEO" else "AUDIO"
        viewModelScope.launch {
            playlistRepo.saveQueue(state.queue, kind)
            controller.postBanner("Queue saved")
        }
    }

    fun restoreSavedQueue(openAsAudio: Boolean = true) {
        viewModelScope.launch {
            val items = playlistRepo.restoreQueue()
            if (items.isEmpty()) {
                controller.postBanner("No saved queue found")
            } else {
                controller.openMedia(items.first(), items, startIndex = 0, openAsAudio = openAsAudio)
                controller.postBanner("Restored ${items.size} items")
            }
        }
    }

    // --- Bookmarks ---
    fun addBookmarkAtCurrentPosition(label: String) {
        val mediaId = playbackState.value.currentMedia?.id ?: return
        val pos = playbackState.value.currentPosMs
        viewModelScope.launch {
            bookmarkRepo.addBookmark(mediaId, label, pos)
            controller.postBanner("Bookmark saved")
        }
    }

    fun renameBookmark(id: Long, label: String) {
        viewModelScope.launch { bookmarkRepo.renameBookmark(id, label) }
    }

    fun deleteBookmark(id: Long) {
        viewModelScope.launch { bookmarkRepo.deleteBookmark(id) }
    }

    // --- Favorites & History ---
    fun toggleFavorite() {
        val state = playbackState.value
        val cur = state.currentMedia ?: return
        val wasFav = isCurrentFavorite.value
        val kind = if (state.mode == PlayerMode.VIDEO) "VIDEO" else "AUDIO"
        viewModelScope.launch {
            playlistRepo.toggleFavorite(cur, wasFav, kind, state.durationMs)
            controller.postBanner(if (wasFav) "Removed from favorites" else "Added to favorites")
        }
    }

    fun clearPlaybackHistory() {
        viewModelScope.launch {
            playlistRepo.clearHistory()
            controller.postBanner("Playback history cleared")
        }
    }

    // --- Playlists ---
    fun saveCurrentAsPlaylist(name: String) {
        val state = playbackState.value
        val kind = if (state.mode == PlayerMode.VIDEO) "VIDEO" else "AUDIO"
        val items = state.queue.ifEmpty { listOfNotNull(state.currentMedia) }
        viewModelScope.launch {
            playlistRepo.createPlaylist(name, kind, items)
            controller.postBanner("Playlist saved")
        }
    }

    fun createEmptyPlaylist(name: String, mediaKind: String) {
        viewModelScope.launch {
            playlistRepo.createPlaylist(name, mediaKind)
            controller.postBanner("Playlist created")
        }
    }

    fun addCurrentToPlaylist(playlistId: String) {
        val state = playbackState.value
        val cur = state.currentMedia ?: return
        viewModelScope.launch {
            playlistRepo.addItemToPlaylist(playlistId, cur, state.durationMs)
            controller.postBanner("Added to playlist")
        }
    }

    fun renamePlaylist(playlistId: String, name: String) {
        viewModelScope.launch { playlistRepo.renamePlaylist(playlistId, name) }
    }

    fun deletePlaylist(playlistId: String) {
        viewModelScope.launch { playlistRepo.deletePlaylist(playlistId) }
    }

    fun playPlaylist(playlistId: String, openAsAudio: Boolean) {
        viewModelScope.launch {
            val items = playlistRepo.getPlaylistRequests(playlistId)
            if (items.isEmpty()) {
                controller.postBanner("Playlist is empty")
            } else {
                controller.openMedia(items.first(), items, startIndex = 0, openAsAudio = openAsAudio)
            }
        }
    }

    fun removePlaylistItem(rowId: Long) {
        viewModelScope.launch { playlistRepo.removePlaylistItem(rowId) }
    }

    // --- Equalizer ---
    fun setEqEnabled(enabled: Boolean) = controller.effectManager.setEnabled(enabled)
    fun setEqBand(index: Int, levelMb: Int) = controller.effectManager.setBandLevel(index, levelMb)
    fun setPreamp(mb: Int) = controller.effectManager.setPreamp(mb)
    fun setBassBoost(strength: Int) = controller.effectManager.setBassBoost(strength)
    fun setVirtualizer(strength: Int) = controller.effectManager.setVirtualizer(strength)
    fun applyEqPreset(preset: EqPresetData) = controller.effectManager.applyPreset(preset)
    fun resetEqDefaults() = controller.effectManager.resetToFlat()

    fun saveCustomEqPreset(name: String) {
        val s = effectState.value
        viewModelScope.launch {
            val saved = playlistRepo.saveCustomEqPreset(name, s.bandLevelsMb, s.preampMb, s.bassBoostStrength, s.virtualizerStrength)
            controller.effectManager.applyPreset(saved, autoEnable = true)
            controller.postBanner("Preset \"${saved.name}\" saved")
        }
    }

    fun renameCustomEqPreset(id: String, name: String) {
        viewModelScope.launch { playlistRepo.renameCustomEqPreset(id, name) }
    }

    fun deleteCustomEqPreset(id: String) {
        viewModelScope.launch { playlistRepo.deleteCustomEqPreset(id) }
    }

    // --- Player Settings ---
    fun updateSettings(transform: (PlayerSettings) -> PlayerSettings) {
        controller.settingsRepo.update(transform)
    }
}
