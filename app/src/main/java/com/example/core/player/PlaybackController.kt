package com.example.core.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import android.content.ComponentName
import androidx.core.app.NotificationManagerCompat
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.example.core.service.AudioPlaybackService
import com.example.data.local.MediaXDatabase
import com.example.data.repository.PlayerSettingsRepository
import com.example.data.repository.PlaylistRepository
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Single process-wide owner of MediaX's shared ExoPlayer instance.
 *
 * Guarantees seamless Video <-> Audio switching on the exact same player with
 * zero duplicate sessions, strict audio-only MediaSessionService notification gating,
 * audio focus handling, headphone-unplug pausing, and real hardware AudioEffect binding.
 */
@OptIn(UnstableApi::class)
class PlaybackController private constructor(private val appContext: Context) {

    val settingsRepo = PlayerSettingsRepository(appContext)
    val effectManager = AudioEffectManager()
    private val metadataRepo = VideoMetadataRepository(appContext)
    private val playlistRepo by lazy { PlaylistRepository(MediaXDatabase.getInstance(appContext).playerDao()) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val exoPlayer: ExoPlayer = ExoPlayer.Builder(appContext)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            /* handleAudioFocus = */ true,
        )
        .setSeekBackIncrementMs(10_000L)
        .setSeekForwardIncrementMs(10_000L)
        .build()

    private val _uiState = MutableStateFlow(
        PlaybackUiState(
            playbackSpeed = settingsRepo.settings.value.defaultSpeed,
            subtitleStyle = SubtitleStyleConfig(
                fontSizeSp = settingsRepo.settings.value.defaultSubtitleSizeSp,
                bottomPaddingDp = settingsRepo.settings.value.defaultSubtitleBottomDp,
                textColorArgb = settingsRepo.settings.value.defaultSubtitleTextColor,
                bgColorArgb = settingsRepo.settings.value.defaultSubtitleBgColor,
            ),
        ),
    )
    val uiState: StateFlow<PlaybackUiState> = _uiState.asStateFlow()

    private val _activeCues = MutableStateFlow<CueGroup>(CueGroup.EMPTY_TIME_ZERO)
    val activeCues: StateFlow<CueGroup> = _activeCues.asStateFlow()

    private val mainHandler = Handler(Looper.getMainLooper())
    private var tickerJob: Job? = null
    private var sleepJob: Job? = null
    private var ffprobeJob: Job? = null
    private var lastLoadedSubtitleUri: Uri? = null
    private var lastLoadedSubtitleMediaId: String? = null
    private var noisyReceiverRegistered = false
    private var mediaControllerFuture: ListenableFuture<MediaController>? = null

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                if (settingsRepo.settings.value.pauseOnHeadphoneUnplug && exoPlayer.isPlaying) {
                    exoPlayer.pause()
                    postBanner("Paused because headphones disconnected")
                }
            }
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _uiState.update { it.copy(isPlaying = isPlaying) }
            if (isPlaying) {
                startTicker()
            } else {
                saveCurrentResumePosition()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val buffering = playbackState == Player.STATE_BUFFERING
            _uiState.update {
                it.copy(
                    isBuffering = buffering,
                    durationMs = exoPlayer.duration.takeIf { d -> d > 0L } ?: it.durationMs,
                )
            }
            if (playbackState == Player.STATE_READY) {
                effectManager.attach(exoPlayer.audioSessionId)
                _uiState.update { it.copy(audioSessionId = exoPlayer.audioSessionId) }
                refreshMediaDetailsWithFfprobe()
            }
            if (playbackState == Player.STATE_ENDED) {
                saveCurrentResumePosition()
            }
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            effectManager.attach(audioSessionId)
            _uiState.update { it.copy(audioSessionId = audioSessionId) }
        }

        override fun onTracksChanged(tracks: Tracks) {
            val (audio, subs) = TrackInspector.extractTracks(tracks)
            val fallbackDetails = TrackInspector.extractMediaDetails(tracks)
            _uiState.update { cur ->
                val mergedDetails = if (cur.mediaDetails.source == "FFprobe") {
                    cur.mediaDetails
                } else {
                    fallbackDetails.copy(
                        fileName = cur.currentMedia?.title ?: fallbackDetails.fileName,
                        filePath = cur.currentMedia?.uri?.toString() ?: fallbackDetails.filePath,
                        subtitleCount = subs.size,
                    )
                }
                cur.copy(
                    audioTracks = audio,
                    subtitleTracks = subs,
                    mediaDetails = mergedDetails,
                )
            }
        }

        override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
            _uiState.update {
                it.copy(videoWidth = videoSize.width, videoHeight = videoSize.height)
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val idx = exoPlayer.currentMediaItemIndex
            val q = _uiState.value.queue
            val current = q.getOrNull(idx)
            if (current != null) {
                _uiState.update {
                    it.copy(
                        currentMedia = current,
                        currentIndex = idx,
                        durationMs = exoPlayer.duration.coerceAtLeast(0L),
                        abStartMs = null,
                        abEndMs = null,
                        errorMessage = null,
                        mediaDetails = PlayerMediaDetails(fileName = current.title, filePath = current.uri.toString()),
                    )
                }
                recordHistoryFor(current, exoPlayer.currentPosition, exoPlayer.duration.coerceAtLeast(0L))
                refreshMediaDetailsWithFfprobe()
            }
        }

        override fun onCues(cueGroup: CueGroup) {
            val delayMs = _uiState.value.subtitleStyle.delayMs
            val hasExternalShifted = _uiState.value.activeExternalSubtitleUri != null
            if (delayMs > 0L && !hasExternalShifted) {
                // Positive delay for embedded text tracks without modifying the stream.
                mainHandler.postDelayed({ _activeCues.value = cueGroup }, delayMs.coerceAtMost(10_000L))
            } else {
                _activeCues.value = cueGroup
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val friendly = when (error.errorCode) {
                PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
                    "Media file could not be found on disk."
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
                -> "Network connection lost while streaming."
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                -> "This media codec is not supported by this device."
                PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
                PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
                -> "This media container appears corrupted or unsupported."
                else -> error.localizedMessage ?: "Playback failed (${error.errorCodeName})."
            }
            _uiState.update { it.copy(isBuffering = false, errorMessage = friendly) }
        }
    }

    init {
        exoPlayer.addListener(playerListener)
        registerNoisyReceiver()
        applyInitialEffectSettings()
    }

    private fun applyInitialEffectSettings() {
        val s = settingsRepo.settings.value
        val preset = EqPresetData.BUILT_IN.firstOrNull { it.name == s.defaultEqPresetName }
        if (preset != null && preset.id != "builtin_flat") {
            effectManager.applyPreset(preset, autoEnable = true)
        }
        if (s.defaultBassBoost > 0) effectManager.setBassBoost(s.defaultBassBoost)
        if (s.defaultVirtualizer > 0) effectManager.setVirtualizer(s.defaultVirtualizer)
    }

    private fun registerNoisyReceiver() {
        if (noisyReceiverRegistered) return
        runCatching {
            ContextCompat.registerReceiver(
                appContext,
                noisyReceiver,
                IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            noisyReceiverRegistered = true
        }
    }

    private fun buildMediaItem(req: PlayerMediaRequest, subConfig: MediaItem.SubtitleConfiguration? = null): MediaItem {
        val artwork = req.artworkUrl?.takeIf { it.isNotBlank() }?.let { runCatching { Uri.parse(it) }.getOrNull() }
            ?: if (req.isLocalFile) req.uri else null
        val metadata = MediaMetadata.Builder()
            .setTitle(req.title)
            .setDisplayTitle(req.title)
            .setArtist(req.subtitle)
            .setSubtitle(req.subtitle)
            .setArtworkUri(artwork)
            .build()
        val builder = MediaItem.Builder()
            .setMediaId(req.id)
            .setUri(req.uri)
            .setMediaMetadata(metadata)
        if (subConfig != null) {
            builder.setSubtitleConfigurations(listOf(subConfig))
        }
        return builder.build()
    }

    fun openMedia(
        request: PlayerMediaRequest,
        queue: List<PlayerMediaRequest> = listOf(request),
        startIndex: Int = queue.indexOfFirst { it.id == request.id }.coerceAtLeast(0),
        openAsAudio: Boolean = request.isAudioOnlySource,
    ) {
        val safeQueue = if (queue.isEmpty()) listOf(request) else queue
        val idx = startIndex.coerceIn(0, safeQueue.lastIndex)
        val active = safeQueue[idx]
        val settings = settingsRepo.settings.value

        lastLoadedSubtitleUri = null
        lastLoadedSubtitleMediaId = null
        _activeCues.value = CueGroup.EMPTY_TIME_ZERO

        val items = safeQueue.map { buildMediaItem(it) }
        val shouldResume = if (openAsAudio) settings.resumeAudioPlayback else settings.resumeVideoPlayback
        val savedPos = if (shouldResume) ResumePositionStore.get(appContext, active.id) else 0L

        exoPlayer.setMediaItems(items, idx, savedPos)
        exoPlayer.playbackParameters = PlaybackParameters(settings.defaultSpeed)
        exoPlayer.playWhenReady = true
        exoPlayer.prepare()

        val nextMode = if (openAsAudio) PlayerMode.AUDIO_EXPANDED else PlayerMode.VIDEO
        _uiState.update {
            it.copy(
                mode = nextMode,
                currentMedia = active,
                queue = safeQueue,
                currentIndex = idx,
                playbackSpeed = settings.defaultSpeed,
                isBuffering = true,
                errorMessage = null,
                abStartMs = null,
                abEndMs = null,
                activeExternalSubtitleUri = null,
                subtitlesDisabled = false,
                subtitleStyle = it.subtitleStyle.copy(delayMs = 0L),
                mediaDetails = PlayerMediaDetails(fileName = active.title, filePath = active.uri.toString()),
            )
        }

        // Strict notification rule: foreground MediaSessionService ONLY in Audio Mode!
        if (openAsAudio) {
            startAudioServiceIfAllowed()
        } else {
            stopAudioService()
        }

        recordHistoryFor(active, savedPos, 0L)
        startTicker()
    }

    /**
     * Seamlessly switches the active video into Audio Mode on the exact same ExoPlayer
     * instance, keeping playback position uninterrupted and starting MediaSessionService.
     */
    fun switchToAudioMode(expanded: Boolean = true) {
        if (_uiState.value.currentMedia == null) return
        _uiState.update {
            it.copy(mode = if (expanded) PlayerMode.AUDIO_EXPANDED else PlayerMode.AUDIO_MINI)
        }
        startAudioServiceIfAllowed()
        postBanner("Switched to Audio Mode")
    }

    /**
     * Returns seamlessly to Video Mode on the same ExoPlayer instance and stops the
     * audio-only foreground service so the media notification disappears cleanly.
     */
    fun switchToVideoMode() {
        if (_uiState.value.currentMedia == null) return
        stopAudioService()
        _uiState.update { it.copy(mode = PlayerMode.VIDEO) }
    }

    fun minimizeAudioPlayer() {
        if (_uiState.value.mode == PlayerMode.AUDIO_EXPANDED) {
            _uiState.update { it.copy(mode = PlayerMode.AUDIO_MINI) }
        }
    }

    fun expandAudioPlayer() {
        if (_uiState.value.currentMedia != null) {
            _uiState.update { it.copy(mode = PlayerMode.AUDIO_EXPANDED) }
            startAudioServiceIfAllowed()
        }
    }

    fun closePlayer() {
        saveCurrentResumePosition()
        stopAudioService()
        exoPlayer.pause()
        exoPlayer.clearMediaItems()
        cancelSleepTimer()
        _activeCues.value = CueGroup.EMPTY_TIME_ZERO
        _uiState.update {
            it.copy(
                mode = PlayerMode.NONE,
                currentMedia = null,
                isPlaying = false,
                isBuffering = false,
                errorMessage = null,
                abStartMs = null,
                abEndMs = null,
            )
        }
    }

    fun playPause() {
        if (exoPlayer.isPlaying) {
            exoPlayer.pause()
        } else {
            if (exoPlayer.playbackState == Player.STATE_ENDED) {
                exoPlayer.seekTo(0L)
            }
            exoPlayer.play()
        }
    }

    fun seekTo(positionMs: Long) {
        val dur = exoPlayer.duration.takeIf { it > 0L } ?: _uiState.value.durationMs
        val target = if (dur > 0L) positionMs.coerceIn(0L, dur) else positionMs.coerceAtLeast(0L)
        exoPlayer.seekTo(target)
        _uiState.update { it.copy(currentPosMs = target) }
    }

    fun seekBy(deltaMs: Long) {
        seekTo(exoPlayer.currentPosition + deltaMs)
    }

    fun next() {
        if (exoPlayer.hasNextMediaItem()) {
            exoPlayer.seekToNextMediaItem()
        } else if (_uiState.value.queue.size > 1 && exoPlayer.repeatMode == Player.REPEAT_MODE_ALL) {
            exoPlayer.seekTo(0, 0L)
        } else {
            postBanner("End of queue")
        }
    }

    fun previous() {
        if (exoPlayer.currentPosition > 3_500L) {
            seekTo(0L)
        } else if (exoPlayer.hasPreviousMediaItem()) {
            exoPlayer.seekToPreviousMediaItem()
        } else {
            seekTo(0L)
        }
    }

    fun setSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.25f, 3.0f)
        exoPlayer.playbackParameters = PlaybackParameters(clamped)
        _uiState.update { it.copy(playbackSpeed = clamped) }
    }

    fun toggleMute() {
        val nextMuted = !_uiState.value.isMuted
        exoPlayer.volume = if (nextMuted) 0f else 1f
        _uiState.update { it.copy(isMuted = nextMuted) }
    }

    fun cycleRepeatMode() {
        val next = when (exoPlayer.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ONE
            Player.REPEAT_MODE_ONE -> Player.REPEAT_MODE_ALL
            else -> Player.REPEAT_MODE_OFF
        }
        exoPlayer.repeatMode = next
        _uiState.update { it.copy(repeatMode = next) }
    }

    fun toggleShuffle() {
        val next = !exoPlayer.shuffleModeEnabled
        exoPlayer.shuffleModeEnabled = next
        _uiState.update { it.copy(shuffleEnabled = next) }
    }

    // --- Queue operations ---
    fun addToQueue(item: PlayerMediaRequest) {
        val cur = _uiState.value.queue
        if (cur.any { it.id == item.id }) {
            postBanner("Already in queue")
            return
        }
        exoPlayer.addMediaItem(buildMediaItem(item))
        _uiState.update { it.copy(queue = cur + item) }
        postBanner("Added to queue")
    }

    fun playQueueIndex(index: Int) {
        val q = _uiState.value.queue
        if (index !in q.indices) return
        exoPlayer.seekTo(index, 0L)
        exoPlayer.play()
        _uiState.update { it.copy(currentIndex = index, currentMedia = q[index]) }
    }

    fun removeQueueIndex(index: Int) {
        val q = _uiState.value.queue.toMutableList()
        if (index !in q.indices || q.size <= 1) return
        exoPlayer.removeMediaItem(index)
        q.removeAt(index)
        val newIdx = exoPlayer.currentMediaItemIndex.coerceIn(0, q.lastIndex)
        _uiState.update { it.copy(queue = q, currentIndex = newIdx, currentMedia = q[newIdx]) }
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        val q = _uiState.value.queue.toMutableList()
        if (fromIndex !in q.indices || toIndex !in q.indices || fromIndex == toIndex) return
        exoPlayer.moveMediaItem(fromIndex, toIndex)
        val item = q.removeAt(fromIndex)
        q.add(toIndex, item)
        val newIdx = exoPlayer.currentMediaItemIndex.coerceIn(0, q.lastIndex)
        _uiState.update { it.copy(queue = q, currentIndex = newIdx) }
    }

    // --- A-B Repeat ---
    fun toggleAbPoint() {
        val now = exoPlayer.currentPosition.coerceAtLeast(0L)
        val a = _uiState.value.abStartMs
        val b = _uiState.value.abEndMs
        when {
            a == null -> {
                _uiState.update { it.copy(abStartMs = now, abEndMs = null) }
                postBanner("Point A set")
            }
            b == null && now > a + 300L -> {
                _uiState.update { it.copy(abEndMs = now) }
                postBanner("A–B repeat active")
            }
            b == null -> {
                postBanner("Point B must be after Point A")
            }
            else -> clearAbLoop()
        }
    }

    fun clearAbLoop() {
        _uiState.update { it.copy(abStartMs = null, abEndMs = null) }
        postBanner("A–B repeat cleared")
    }

    // --- Sleep Timer ---
    fun setSleepTimerMinutes(minutes: Int?) {
        cancelSleepTimer()
        if (minutes == null || minutes <= 0) {
            _uiState.update { it.copy(sleepTimerRemainingMs = null, sleepTimerLabel = null) }
            postBanner("Sleep timer off")
            return
        }
        val endTimeMs = System.currentTimeMillis() + minutes * 60_000L
        _uiState.update { it.copy(sleepTimerRemainingMs = minutes * 60_000L, sleepTimerLabel = "${minutes}m") }
        postBanner("Sleep timer set for ${minutes} min")
        sleepJob = scope.launch {
            while (true) {
                val rem = (endTimeMs - System.currentTimeMillis()).coerceAtLeast(0L)
                _uiState.update { it.copy(sleepTimerRemainingMs = rem) }
                if (rem <= 0L) {
                    exoPlayer.pause()
                    _uiState.update { it.copy(sleepTimerRemainingMs = null, sleepTimerLabel = null) }
                    postBanner("Sleep timer paused playback")
                    break
                }
                delay(1_000L)
            }
        }
    }

    private fun cancelSleepTimer() {
        sleepJob?.cancel()
        sleepJob = null
    }

    // --- Tracks & Subtitle Studio ---
    fun selectAudioTrack(track: MediaTrackInfo) {
        val group = exoPlayer.currentTracks.groups.getOrNull(track.groupIndex) ?: return
        runCatching {
            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                .buildUpon()
                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, track.trackIndex))
                .build()
        }.onFailure {
            postBanner("Unable to switch to this audio track")
        }
    }

    fun selectSubtitleTrack(track: MediaTrackInfo) {
        val group = exoPlayer.currentTracks.groups.getOrNull(track.groupIndex) ?: return
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, track.trackIndex))
            .build()
        _uiState.update { it.copy(subtitlesDisabled = false) }
    }

    fun disableSubtitles() {
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        _activeCues.value = CueGroup.EMPTY_TIME_ZERO
        _uiState.update { it.copy(subtitlesDisabled = true) }
    }

    fun loadExternalSubtitle(subUri: Uri, delayMs: Long = _uiState.value.subtitleStyle.delayMs) {
        val cur = _uiState.value.currentMedia ?: return
        runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            appContext.contentResolver.takePersistableUriPermission(subUri, flags)
        }
        scope.launch {
            applySubtitleWithDelay(cur, subUri, delayMs)
        }
    }

    fun updateSubtitleStyle(transform: (SubtitleStyleConfig) -> SubtitleStyleConfig) {
        val prevDelay = _uiState.value.subtitleStyle.delayMs
        val next = transform(_uiState.value.subtitleStyle)
        _uiState.update { it.copy(subtitleStyle = next) }
        val cur = _uiState.value.currentMedia
        val extUri = _uiState.value.activeExternalSubtitleUri
        if (next.delayMs != prevDelay && cur != null && extUri != null) {
            scope.launch {
                applySubtitleWithDelay(cur, extUri, next.delayMs)
            }
        }
    }

    private suspend fun applySubtitleWithDelay(cur: PlayerMediaRequest, subUri: Uri, delayMs: Long) {
        val effectiveUri: Uri
        val mime: String
        if (delayMs != 0L) {
            val shifted = SubtitleOffsetHelper.buildShiftedSubtitleFile(appContext, subUri, delayMs, cur.id)
            if (shifted.isSuccess) {
                effectiveUri = Uri.fromFile(shifted.getOrThrow())
                mime = SubtitleOffsetHelper.mimeTypeForUri(effectiveUri)
            } else {
                effectiveUri = subUri
                mime = SubtitleOffsetHelper.mimeTypeForUri(subUri)
                postBanner("Sync shift failed; loaded original timing")
            }
        } else {
            effectiveUri = subUri
            mime = SubtitleOffsetHelper.mimeTypeForUri(subUri)
        }

        val subConfig = MediaItem.SubtitleConfiguration.Builder(effectiveUri)
            .setMimeType(mime)
            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
            .setLabel("External Subtitle")
            .build()

        val pos = exoPlayer.currentPosition
        val idx = exoPlayer.currentMediaItemIndex
        val updated = buildMediaItem(cur, subConfig)
        exoPlayer.replaceMediaItem(idx, updated)
        exoPlayer.seekTo(idx, pos)
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .build()
        lastLoadedSubtitleUri = subUri
        lastLoadedSubtitleMediaId = cur.id
        _uiState.update { it.copy(activeExternalSubtitleUri = subUri, subtitlesDisabled = false) }
        postBanner(if (delayMs == 0L) "Subtitle loaded" else "Subtitle offset: ${delayMs}ms")
    }

    // --- FFprobe Metadata ---
    fun refreshMediaDetailsWithFfprobe() {
        val cur = _uiState.value.currentMedia ?: return
        ffprobeJob?.cancel()
        ffprobeJob = scope.launch {
            _uiState.update { it.copy(isProbingFfprobe = true) }
            val fallback = _uiState.value.mediaDetails
            val result = metadataRepo.inspectWithFfprobe(cur, fallback)
            if (_uiState.value.currentMedia?.id == cur.id) {
                _uiState.update { it.copy(mediaDetails = result, isProbingFfprobe = false) }
            }
        }
    }

    // --- Foreground MediaSessionService gating ---
    private fun startAudioServiceIfAllowed() {
        if (!settingsRepo.settings.value.audioNotificationEnabled) {
            _uiState.update { it.copy(audioServiceActive = false) }
            return
        }
        if (mediaControllerFuture != null) {
            _uiState.update { it.copy(audioServiceActive = true) }
            return
        }
        runCatching {
            val token = SessionToken(appContext, ComponentName(appContext, AudioPlaybackService::class.java))
            val future = MediaController.Builder(appContext, token).buildAsync()
            mediaControllerFuture = future
            future.addListener(
                {
                    if (mediaControllerFuture === future) {
                        val connected = runCatching { future.get().isConnected }.getOrDefault(false)
                        _uiState.update { it.copy(audioServiceActive = connected) }
                    }
                },
                ContextCompat.getMainExecutor(appContext),
            )
            // Start service normally (non-foreground) so Android never enforces a 5s crash timer
            // before MediaSessionService promotes itself once playback is active.
            runCatching {
                appContext.startService(Intent(appContext, AudioPlaybackService::class.java))
            }
            _uiState.update { it.copy(audioServiceActive = true) }
        }.onFailure {
            mediaControllerFuture = null
            _uiState.update { it.copy(audioServiceActive = false) }
            postBanner("Background audio notification unavailable")
        }
    }

    fun stopAudioService() {
        mediaControllerFuture?.let { future ->
            runCatching { MediaController.releaseFuture(future) }
            mediaControllerFuture = null
        }
        runCatching {
            NotificationManagerCompat.from(appContext).cancel(AudioPlaybackService.NOTIFICATION_ID)
        }
        runCatching {
            appContext.stopService(Intent(appContext, AudioPlaybackService::class.java))
        }
        _uiState.update { it.copy(audioServiceActive = false) }
    }

    fun saveCurrentResumePosition() {
        val cur = _uiState.value.currentMedia ?: return
        val pos = exoPlayer.currentPosition
        val dur = exoPlayer.duration
        ResumePositionStore.save(appContext, cur.id, pos, dur)
    }

    private fun recordHistoryFor(req: PlayerMediaRequest, posMs: Long, durMs: Long) {
        val kind = if (_uiState.value.mode == PlayerMode.VIDEO) "VIDEO" else "AUDIO"
        scope.launch(Dispatchers.IO) {
            runCatching { playlistRepo.recordHistory(req, kind, posMs, durMs) }
        }
    }

    private fun startTicker() {
        if (tickerJob?.isActive == true) return
        tickerJob = scope.launch {
            while (true) {
                val cur = _uiState.value.currentMedia
                if (cur != null) {
                    val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
                    val dur = exoPlayer.duration.takeIf { it > 0L } ?: _uiState.value.durationMs
                    _uiState.update { it.copy(currentPosMs = pos, durationMs = dur) }
                    val a = _uiState.value.abStartMs
                    val b = _uiState.value.abEndMs
                    if (a != null && b != null && b > a && pos >= b) {
                        exoPlayer.seekTo(a)
                    }
                }
                delay(250L)
            }
        }
    }

    fun postBanner(msg: String) {
        _uiState.update { it.copy(bannerMessage = msg) }
    }

    fun clearBanner() {
        _uiState.update { it.copy(bannerMessage = null) }
    }

    fun release() {
        saveCurrentResumePosition()
        stopAudioService()
        tickerJob?.cancel()
        sleepJob?.cancel()
        ffprobeJob?.cancel()
        if (noisyReceiverRegistered) {
            runCatching { appContext.unregisterReceiver(noisyReceiver) }
            noisyReceiverRegistered = false
        }
        exoPlayer.removeListener(playerListener)
        effectManager.release()
        exoPlayer.release()
    }

    companion object {
        @Volatile
        private var instance: PlaybackController? = null

        fun getInstance(context: Context): PlaybackController =
            instance ?: synchronized(this) {
                instance ?: PlaybackController(context.applicationContext).also { instance = it }
            }
    }
}
