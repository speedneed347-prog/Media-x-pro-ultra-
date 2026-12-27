package com.example.ui.screens

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.VolumeMute
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.BrightnessHigh
import androidx.compose.material.icons.outlined.ClosedCaption
import androidx.compose.material.icons.outlined.Forward10
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Replay10
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.example.core.player.AspectResizeMode
import com.example.core.player.AudioBoostController
import com.example.core.player.MediaTrackInfo
import com.example.core.player.PlayerMediaDetails
import com.example.core.player.PlayerMediaRequest
import com.example.core.player.ResumePositionStore
import com.example.core.player.TrackInspector
import com.example.ui.theme.TabularNumberStyle
import com.example.ui.theme.VlcAccent
import com.example.util.Formatters
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
@Composable
fun MediaPlayerScreen(
    request: PlayerMediaRequest,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val boostController = remember { AudioBoostController() }

    // ExoPlayer instance bound to this media request
    val exoPlayer = remember(request.id, request.uri) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(request.uri))
            val savedPos = ResumePositionStore.get(context, request.id)
            if (savedPos > 0L) seekTo(savedPos)
            playWhenReady = true
            prepare()
        }
    }

    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var currentPosMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPosMs by remember { mutableLongStateOf(0L) }

    var controlsVisible by remember { mutableStateOf(true) }
    var isLocked by remember { mutableStateOf(false) }
    var isLandscape by remember { mutableStateOf(false) }
    var resizeMode by remember { mutableStateOf(AspectResizeMode.FIT) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var audioBoostPercent by remember { mutableIntStateOf(100) }
    var isMuted by remember { mutableStateOf(false) }
    var repeatMode by remember { mutableIntStateOf(Player.REPEAT_MODE_OFF) }

    // A-B Repeat
    var abStartMs by remember { mutableStateOf<Long?>(null) }
    var abEndMs by remember { mutableStateOf<Long?>(null) }

    // Sleep timer
    var sleepTimerMinutes by remember { mutableStateOf<Int?>(null) }

    // Tracks & sheets
    var audioTracks by remember { mutableStateOf<List<MediaTrackInfo>>(emptyList()) }
    var subtitleTracks by remember { mutableStateOf<List<MediaTrackInfo>>(emptyList()) }
    var mediaDetails by remember { mutableStateOf(PlayerMediaDetails()) }
    var subtitlesDisabled by remember { mutableStateOf(false) }
    var showTracksSheet by remember { mutableStateOf(false) }
    var showOptionsSheet by remember { mutableStateOf(false) }

    // Gesture OSD feedback
    var overlayBadgeText by remember { mutableStateOf<String?>(null) }
    var brightnessPercent by remember { mutableStateOf<Int?>(null) }
    var volumePercent by remember { mutableStateOf<Int?>(null) }
    var seekPreviewMs by remember { mutableStateOf<Long?>(null) }
    var doubleTapText by remember { mutableStateOf<String?>(null) }

    var currentBrightness by remember {
        val attr = activity?.window?.attributes?.screenBrightness ?: -1f
        mutableFloatStateOf(if (attr in 0f..1f) attr else 0.65f)
    }

    val subtitlePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { subUri: Uri? ->
        if (subUri != null) {
            val subMime = when {
                subUri.toString().endsWith(".vtt", ignoreCase = true) -> "text/vtt"
                else -> "application/x-subrip"
            }
            val subConfig = MediaItem.SubtitleConfiguration.Builder(subUri)
                .setMimeType(subMime)
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .setLabel("External Subtitle")
                .build()
            val pos = exoPlayer.currentPosition
            val item = MediaItem.Builder()
                .setUri(request.uri)
                .setSubtitleConfigurations(listOf(subConfig))
                .build()
            exoPlayer.setMediaItem(item, pos)
            exoPlayer.prepare()
            subtitlesDisabled = false
            overlayBadgeText = "Subtitle loaded"
        }
    }

    fun exitPlayer() {
        ResumePositionStore.save(context, request.id, exoPlayer.currentPosition, exoPlayer.duration)
        onClose()
    }

    BackHandler(enabled = true) {
        if (isLocked) {
            overlayBadgeText = "Tap unlock icon first"
        } else {
            exitPlayer()
        }
    }

    // Immersive fullscreen bars & orientation cleanup
    DisposableEffect(activity, view) {
        val window = activity?.window
        val controller = if (window != null) WindowCompat.getInsetsController(window, view) else null
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())

        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            window?.attributes = window?.attributes?.apply { screenBrightness = -1f }
        }
    }

    // Player listener & lifecycle
    DisposableEffect(exoPlayer, lifecycleOwner) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(state: Int) {
                isBuffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) {
                    durationMs = exoPlayer.duration.coerceAtLeast(0L)
                    boostController.attach(exoPlayer.audioSessionId)
                    boostController.applyBoostPercent(audioBoostPercent)
                }
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                boostController.attach(audioSessionId)
                boostController.applyBoostPercent(audioBoostPercent)
            }

            override fun onTracksChanged(tracks: Tracks) {
                val (a, s) = TrackInspector.extractTracks(tracks)
                audioTracks = a
                subtitleTracks = s
                mediaDetails = TrackInspector.extractMediaDetails(tracks)
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                errorMessage = error.localizedMessage ?: "Playback failed (${error.errorCodeName})"
            }
        }
        exoPlayer.addListener(listener)

        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                ResumePositionStore.save(context, request.id, exoPlayer.currentPosition, exoPlayer.duration)
                exoPlayer.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            ResumePositionStore.save(context, request.id, exoPlayer.currentPosition, exoPlayer.duration)
            exoPlayer.removeListener(listener)
            boostController.release()
            exoPlayer.release()
        }
    }

    // Position ticker + A-B Loop enforcement
    LaunchedEffect(exoPlayer) {
        while (true) {
            if (!isScrubbing) {
                val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
                currentPosMs = pos
                val dur = exoPlayer.duration
                if (dur > 0L) durationMs = dur
                val a = abStartMs
                val b = abEndMs
                if (a != null && b != null && b > a && pos >= b) {
                    exoPlayer.seekTo(a)
                }
            }
            delay(250L)
        }
    }

    // Auto-hide controls after 4 seconds while playing
    LaunchedEffect(controlsVisible, isPlaying, isScrubbing, showTracksSheet, showOptionsSheet) {
        if (controlsVisible && isPlaying && !isScrubbing && !showTracksSheet && !showOptionsSheet) {
            delay(4000L)
            controlsVisible = false
        }
    }

    // Auto-clear OSD badges
    LaunchedEffect(overlayBadgeText) {
        if (overlayBadgeText != null) {
            delay(1400L)
            overlayBadgeText = null
        }
    }
    LaunchedEffect(doubleTapText) {
        if (doubleTapText != null) {
            delay(750L)
            doubleTapText = null
        }
    }

    // Sleep timer countdown
    LaunchedEffect(sleepTimerMinutes) {
        val mins = sleepTimerMinutes ?: return@LaunchedEffect
        delay(mins * 60_000L)
        exoPlayer.pause()
        sleepTimerMinutes = null
        overlayBadgeText = "Sleep timer paused playback"
    }

    val repeatLabel = when (repeatMode) {
        Player.REPEAT_MODE_ONE -> "One"
        Player.REPEAT_MODE_ALL -> "All"
        else -> "Off"
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("vlc_style_player_screen"),
    ) {
        val widthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val heightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)

        // Video Surface
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = exoPlayer
                    useController = false
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                }
            },
            update = { pv ->
                pv.resizeMode = when (resizeMode) {
                    AspectResizeMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                    AspectResizeMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                    AspectResizeMode.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    AspectResizeMode.RATIO_16_9 -> AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH
                    AspectResizeMode.RATIO_4_3 -> AspectRatioFrameLayout.RESIZE_MODE_FIXED_HEIGHT
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        // Touch Gesture Layer (Tap, Double-Tap Seek, Left Brightness, Right Volume, Horizontal Scrub)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(isLocked, widthPx) {
                    detectTapGestures(
                        onTap = {
                            if (isLocked) {
                                controlsVisible = !controlsVisible
                            } else {
                                controlsVisible = !controlsVisible
                            }
                        },
                        onDoubleTap = { offset ->
                            if (isLocked) return@detectTapGestures
                            if (offset.x < widthPx / 2f) {
                                val target = (exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L)
                                exoPlayer.seekTo(target)
                                currentPosMs = target
                                doubleTapText = "−10s"
                            } else {
                                val max = durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
                                val target = (exoPlayer.currentPosition + 10_000L).coerceAtMost(max)
                                exoPlayer.seekTo(target)
                                currentPosMs = target
                                doubleTapText = "+10s"
                            }
                        },
                    )
                }
                .pointerInput(isLocked, widthPx, heightPx) {
                    if (isLocked) return@pointerInput
                    var startX = 0f
                    detectVerticalDragGestures(
                        onDragStart = { startX = it.x },
                        onDragEnd = {
                            brightnessPercent = null
                            volumePercent = null
                        },
                        onDragCancel = {
                            brightnessPercent = null
                            volumePercent = null
                        },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            val deltaRatio = -dragAmount / (heightPx * 0.7f)
                            if (startX < widthPx / 2f) {
                                val next = (currentBrightness + deltaRatio).coerceIn(0.05f, 1.0f)
                                currentBrightness = next
                                activity?.window?.let { w ->
                                    val lp = w.attributes
                                    lp.screenBrightness = next
                                    w.attributes = lp
                                }
                                brightnessPercent = (next * 100f).roundToInt()
                            } else {
                                val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                                val curPct = (curVol.toFloat() / maxVol.toFloat()) * 100f
                                val nextPct = (curPct + deltaRatio * 140f).coerceIn(0f, 100f)
                                val targetVol = ((nextPct / 100f) * maxVol).roundToInt().coerceIn(0, maxVol)
                                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                                isMuted = targetVol == 0
                                exoPlayer.volume = if (isMuted) 0f else 1f
                                volumePercent = nextPct.roundToInt()
                            }
                        },
                    )
                }
                .pointerInput(isLocked, widthPx, durationMs) {
                    if (isLocked || durationMs <= 0L) return@pointerInput
                    var accumMs = 0L
                    detectHorizontalDragGestures(
                        onDragStart = {
                            accumMs = exoPlayer.currentPosition
                            seekPreviewMs = accumMs
                            isScrubbing = true
                        },
                        onDragEnd = {
                            seekPreviewMs?.let { exoPlayer.seekTo(it) }
                            currentPosMs = seekPreviewMs ?: currentPosMs
                            seekPreviewMs = null
                            isScrubbing = false
                        },
                        onDragCancel = {
                            seekPreviewMs = null
                            isScrubbing = false
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            val deltaMs = ((dragAmount / widthPx) * 90_000f).toLong()
                            accumMs = (accumMs + deltaMs).coerceIn(0L, durationMs)
                            seekPreviewMs = accumMs
                            scrubPosMs = accumMs
                        },
                    )
                },
        )

        // Buffering Spinner / Error Notice
        if (isBuffering && errorMessage == null) {
            CircularProgressIndicator(
                color = VlcAccent,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        if (errorMessage != null) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xDD1C1C1E),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Cannot play media", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text(errorMessage!!, style = MaterialTheme.typography.bodySmall, color = Color(0xFFCCCCCC))
                }
            }
        }

        // Brightness OSD Pill
        if (brightnessPercent != null) {
            GestureOsdPill(
                icon = Icons.Outlined.BrightnessHigh,
                label = "${brightnessPercent}%",
                progress = (brightnessPercent ?: 0) / 100f,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        // Volume OSD Pill
        if (volumePercent != null) {
            GestureOsdPill(
                icon = if (volumePercent == 0) Icons.AutoMirrored.Outlined.VolumeMute else Icons.AutoMirrored.Outlined.VolumeUp,
                label = "${volumePercent}%",
                progress = (volumePercent ?: 0) / 100f,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        // Horizontal Scrub Preview Pill
        if (seekPreviewMs != null) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(0xCC141414),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Text(
                    text = "${Formatters.duration(seekPreviewMs)} / ${Formatters.duration(durationMs)}",
                    style = TabularNumberStyle.copy(color = VlcAccent),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }

        // Double-Tap Skip Badge
        if (doubleTapText != null) {
            Surface(
                shape = CircleShape,
                color = Color(0xBB141414),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Text(
                    text = doubleTapText!!,
                    style = MaterialTheme.typography.titleLarge,
                    color = VlcAccent,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                )
            }
        }

        // Short OSD feedback toast (aspect mode / subtitle / timer)
        if (overlayBadgeText != null) {
            Surface(
                shape = CircleShape,
                color = Color(0xCC141414),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 72.dp),
            ) {
                Text(
                    text = overlayBadgeText!!,
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }

        // Lock-only floating unlock button
        if (isLocked) {
            AnimatedVisibility(
                visible = controlsVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(24.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color(0xCC1C1C1E),
                ) {
                    IconButton(
                        onClick = {
                            isLocked = false
                            overlayBadgeText = "Controls unlocked"
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("player_unlock_button"),
                    ) {
                        Icon(Icons.Outlined.Lock, contentDescription = "Unlock screen", tint = VlcAccent)
                    }
                }
            }
        }

        // Full VLC-Style Overlay Controls
        AnimatedVisibility(
            visible = controlsVisible && !isLocked,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Top scrim bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color(0xCC000000), Color.Transparent),
                            ),
                        )
                        .padding(horizontal = 12.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = { exitPlayer() },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("player_back_button"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Close player", tint = Color.White)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = request.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!request.subtitle.isNullOrBlank()) {
                            Text(
                                text = request.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFD0D0D0),
                                maxLines = 1,
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            isMuted = !isMuted
                            exoPlayer.volume = if (isMuted) 0f else 1f
                        },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = if (isMuted) Icons.AutoMirrored.Outlined.VolumeMute else Icons.AutoMirrored.Outlined.VolumeUp,
                            contentDescription = if (isMuted) "Unmute" else "Mute",
                            tint = Color.White,
                        )
                    }
                    IconButton(
                        onClick = {
                            isLandscape = !isLandscape
                            activity?.requestedOrientation = if (isLandscape) {
                                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                            } else {
                                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                            }
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("player_rotate_button"),
                    ) {
                        Icon(Icons.Outlined.ScreenRotation, contentDescription = "Toggle fullscreen rotation", tint = Color.White)
                    }
                }

                // Bottom scrim controls (Scrubber + VLC action bar)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color(0xDD000000)),
                            ),
                        )
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    // Time & Orange Scrubber
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = Formatters.duration(if (isScrubbing) scrubPosMs else currentPosMs),
                            style = TabularNumberStyle.copy(color = Color.White),
                        )
                        Slider(
                            value = (if (isScrubbing) scrubPosMs else currentPosMs).toFloat(),
                            onValueChange = {
                                isScrubbing = true
                                scrubPosMs = it.toLong()
                            },
                            onValueChangeFinished = {
                                exoPlayer.seekTo(scrubPosMs)
                                currentPosMs = scrubPosMs
                                isScrubbing = false
                            },
                            valueRange = 0f..durationMs.coerceAtLeast(1L).toFloat(),
                            colors = SliderDefaults.colors(
                                thumbColor = VlcAccent,
                                activeTrackColor = VlcAccent,
                                inactiveTrackColor = Color(0x66FFFFFF),
                            ),
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = Formatters.duration(durationMs),
                            style = TabularNumberStyle.copy(color = Color(0xFFD0D0D0)),
                        )
                    }

                    // VLC signature bottom control row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = {
                                isLocked = true
                                controlsVisible = true
                                overlayBadgeText = "Screen locked"
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("player_lock_button"),
                        ) {
                            Icon(Icons.Outlined.LockOpen, contentDescription = "Lock screen", tint = Color.White)
                        }

                        IconButton(
                            onClick = { showTracksSheet = true },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("player_tracks_button"),
                        ) {
                            Icon(Icons.Outlined.ClosedCaption, contentDescription = "Audio and subtitles", tint = Color.White)
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = {
                                    val t = (exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L)
                                    exoPlayer.seekTo(t)
                                    currentPosMs = t
                                },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(Icons.Outlined.Replay10, contentDescription = "Back 10 seconds", tint = Color.White)
                            }
                            Surface(
                                shape = CircleShape,
                                color = VlcAccent,
                                modifier = Modifier.size(52.dp),
                            ) {
                                IconButton(
                                    onClick = {
                                        if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                                    },
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .testTag("player_play_pause_button"),
                                ) {
                                    Icon(
                                        imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                        contentDescription = if (isPlaying) "Pause" else "Play",
                                        tint = Color.Black,
                                        modifier = Modifier.size(30.dp),
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    val max = durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
                                    val t = (exoPlayer.currentPosition + 10_000L).coerceAtMost(max)
                                    exoPlayer.seekTo(t)
                                    currentPosMs = t
                                },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(Icons.Outlined.Forward10, contentDescription = "Forward 10 seconds", tint = Color.White)
                            }
                        }

                        IconButton(
                            onClick = {
                                val all = AspectResizeMode.entries
                                val next = all[(all.indexOf(resizeMode) + 1) % all.size]
                                resizeMode = next
                                overlayBadgeText = next.label
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("player_aspect_button"),
                        ) {
                            Icon(Icons.Outlined.AspectRatio, contentDescription = "Cycle aspect ratio", tint = Color.White)
                        }

                        IconButton(
                            onClick = { showOptionsSheet = true },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("player_options_button"),
                        ) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = "Playback options", tint = Color.White)
                        }
                    }
                }
            }
        }
    }

    if (showTracksSheet) {
        TracksBottomSheet(
            audioTracks = audioTracks,
            subtitleTracks = subtitleTracks,
            subtitlesDisabled = subtitlesDisabled,
            onSelectAudio = { track ->
                val group = exoPlayer.currentTracks.groups.getOrNull(track.groupIndex)
                if (group != null) {
                    exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                        .buildUpon()
                        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, track.trackIndex))
                        .build()
                }
                showTracksSheet = false
            },
            onSelectSubtitle = { track ->
                val group = exoPlayer.currentTracks.groups.getOrNull(track.groupIndex)
                if (group != null) {
                    exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                        .buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, track.trackIndex))
                        .build()
                    subtitlesDisabled = false
                }
                showTracksSheet = false
            },
            onDisableSubtitles = {
                exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                    .buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
                subtitlesDisabled = true
                showTracksSheet = false
            },
            onLoadExternalSubtitle = {
                showTracksSheet = false
                subtitlePicker.launch(arrayOf("text/vtt", "application/x-subrip", "application/octet-stream", "*/*"))
            },
            onDismiss = { showTracksSheet = false },
        )
    }

    if (showOptionsSheet) {
        PlayerOptionsBottomSheet(
            playbackSpeed = playbackSpeed,
            audioBoostPercent = audioBoostPercent,
            repeatModeLabel = repeatLabel,
            abStartMs = abStartMs,
            abEndMs = abEndMs,
            sleepTimerMinutes = sleepTimerMinutes,
            mediaDetails = mediaDetails,
            onSelectSpeed = { spd ->
                playbackSpeed = spd
                exoPlayer.playbackParameters = PlaybackParameters(spd)
            },
            onChangeAudioBoost = { pct ->
                audioBoostPercent = pct
                boostController.applyBoostPercent(pct)
            },
            onCycleRepeatMode = {
                repeatMode = when (repeatMode) {
                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ONE
                    Player.REPEAT_MODE_ONE -> Player.REPEAT_MODE_ALL
                    else -> Player.REPEAT_MODE_OFF
                }
                exoPlayer.repeatMode = repeatMode
            },
            onToggleAbPoint = {
                val nowPos = exoPlayer.currentPosition
                if (abStartMs == null) {
                    abStartMs = nowPos
                    overlayBadgeText = "A set at ${Formatters.duration(nowPos)}"
                } else if (abEndMs == null && nowPos > abStartMs!!) {
                    abEndMs = nowPos
                    overlayBadgeText = "A–B loop active"
                } else {
                    abStartMs = null
                    abEndMs = null
                }
            },
            onClearAbLoop = {
                abStartMs = null
                abEndMs = null
                overlayBadgeText = "A–B loop cleared"
            },
            onSelectSleepTimer = { mins ->
                sleepTimerMinutes = mins
                overlayBadgeText = if (mins != null) "Sleep timer: ${mins}m" else "Sleep timer off"
            },
            onDismiss = { showOptionsSheet = false },
        )
    }
}

@Composable
private fun GestureOsdPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    progress: Float,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color(0xCC141414),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .width(120.dp)
                .padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(icon, contentDescription = null, tint = VlcAccent, modifier = Modifier.size(26.dp))
            LinearProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                color = VlcAccent,
                trackColor = Color(0x55FFFFFF),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(CircleShape),
            )
            Text(label, style = TabularNumberStyle.copy(color = Color.White))
        }
    }
}
