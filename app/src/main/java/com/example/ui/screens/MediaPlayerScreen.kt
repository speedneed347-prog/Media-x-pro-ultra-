package com.example.ui.screens

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.BrightnessHigh
import androidx.compose.material.icons.outlined.ClosedCaption
import androidx.compose.material.icons.outlined.Forward10
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Replay10
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.example.core.player.AspectResizeMode
import com.example.core.player.PlayerMode
import com.example.core.player.PlayerOrientationPref
import com.example.core.player.SubtitleStyleConfig
import com.example.ui.theme.TabularNumberStyle
import com.example.ui.theme.VlcAccent
import com.example.ui.viewmodel.PlayerViewModel
import com.example.util.Formatters
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class DragMode { NONE, BRIGHTNESS, VOLUME, SEEK }

@OptIn(UnstableApi::class)
@Composable
fun MediaPlayerScreen(
    viewModel: PlayerViewModel,
    isInPipMode: Boolean,
    onEnterPip: () -> Unit,
    onOpenPlayerSettings: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onExitToApp: () -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val view = LocalView.current
    val viewConfig = LocalViewConfiguration.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }

    val state by viewModel.playbackState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val cues by viewModel.activeCues.collectAsStateWithLifecycle()
    val bookmarks by viewModel.activeBookmarks.collectAsStateWithLifecycle()
    val exoPlayer = viewModel.controller.exoPlayer

    val currentMedia = state.currentMedia ?: return

    var controlsVisible by remember { mutableStateOf(true) }
    var isLocked by remember { mutableStateOf(false) }
    var isLandscape by remember(settings.defaultOrientation) {
        mutableStateOf(settings.defaultOrientation == PlayerOrientationPref.LANDSCAPE)
    }
    var resizeMode by remember(settings.defaultAspectRatio) {
        mutableStateOf(settings.defaultAspectRatio)
    }

    // Pinch-to-zoom state
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }

    // Scrubbing state
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPosMs by remember { mutableLongStateOf(0L) }

    // Sheet/Dialog visibility flags
    var showThreeDotMenu by remember { mutableStateOf(false) }
    var showTracksSheet by remember { mutableStateOf(false) }
    var showSleepTimerSheet by remember { mutableStateOf(false) }
    var showSpeedSheet by remember { mutableStateOf(false) }
    var showJumpDialog by remember { mutableStateOf(false) }
    var showVideoInfoSheet by remember { mutableStateOf(false) }
    var showBookmarksSheet by remember { mutableStateOf(false) }
    var showSavePlaylistDialog by remember { mutableStateOf(false) }
    var showTipsDialog by remember { mutableStateOf(false) }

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
            viewModel.loadExternalSubtitle(subUri)
        }
    }

    // Forward controller banners into OSD toast
    LaunchedEffect(state.bannerMessage) {
        val msg = state.bannerMessage
        if (msg != null) {
            overlayBadgeText = msg
            viewModel.clearBanner()
        }
    }

    // Restore zoom whenever media changes or mode switches away from ZOOM
    LaunchedEffect(currentMedia.id) {
        zoomScale = 1f
        panX = 0f
        panY = 0f
    }

    BackHandler(enabled = !isInPipMode) {
        if (isLocked) {
            overlayBadgeText = "Tap unlock icon first"
        } else {
            viewModel.closePlayer()
            onExitToApp()
        }
    }

    // Immersive fullscreen bars, orientation, and brightness restoration
    DisposableEffect(activity, view) {
        val window = activity?.window
        val insetsController = if (window != null) WindowCompat.getInsetsController(window, view) else null
        insetsController?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insetsController?.hide(WindowInsetsCompat.Type.systemBars())

        when (settings.defaultOrientation) {
            PlayerOrientationPref.LANDSCAPE -> activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            PlayerOrientationPref.PORTRAIT -> activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            PlayerOrientationPref.AUTO -> activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }

        onDispose {
            insetsController?.show(WindowInsetsCompat.Type.systemBars())
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            window?.attributes = window?.attributes?.apply { screenBrightness = -1f }
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Keep screen awake dynamically based on setting & playback state
    DisposableEffect(activity, settings.keepScreenOn, state.isPlaying) {
        val window = activity?.window
        if (settings.keepScreenOn && state.isPlaying) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Pause on background ONLY in normal Video mode when NOT entering PiP
    DisposableEffect(lifecycleOwner, isInPipMode, state.mode) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE && !isInPipMode && state.mode == PlayerMode.VIDEO) {
                viewModel.controller.saveCurrentResumePosition()
                if (exoPlayer.isPlaying) exoPlayer.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Auto-hide controls after user-configured timeout
    val anySheetOpen = showThreeDotMenu || showTracksSheet || showSleepTimerSheet ||
        showSpeedSheet || showJumpDialog || showVideoInfoSheet || showBookmarksSheet ||
        showSavePlaylistDialog || showTipsDialog

    LaunchedEffect(controlsVisible, state.isPlaying, isScrubbing, anySheetOpen, settings.controlTimeoutSeconds, isInPipMode) {
        if (controlsVisible && state.isPlaying && !isScrubbing && !anySheetOpen && !isInPipMode) {
            delay(settings.controlTimeoutSeconds.coerceIn(2, 15) * 1000L)
            controlsVisible = false
        }
    }

    // Auto-clear OSD badges
    LaunchedEffect(overlayBadgeText) {
        if (overlayBadgeText != null) {
            delay(1500L)
            overlayBadgeText = null
        }
    }
    LaunchedEffect(doubleTapText) {
        if (doubleTapText != null) {
            delay(750L)
            doubleTapText = null
        }
    }

    val repeatLabel = when (state.repeatMode) {
        Player.REPEAT_MODE_ONE -> "Repeat One"
        Player.REPEAT_MODE_ALL -> "Repeat All"
        else -> "Off"
    }
    val abSummary = when {
        state.abStartMs != null && state.abEndMs != null ->
            "${Formatters.duration(state.abStartMs)} → ${Formatters.duration(state.abEndMs)}"
        state.abStartMs != null ->
            "A: ${Formatters.duration(state.abStartMs)} (tap to set B)"
        else -> null
    }
    val speedLabel = String.format(Locale.US, "%.2fx", state.playbackSpeed)
    val seekDeltaMs = settings.doubleTapSeekSeconds.coerceIn(5, 60) * 1000L

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("video_player_screen"),
    ) {
        val widthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val heightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)

        // Shared ExoPlayer Video Surface
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = exoPlayer
                    useController = false
                    subtitleView?.visibility = View.GONE
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                }
            },
            update = { pv ->
                if (pv.player !== exoPlayer) pv.player = exoPlayer
                pv.subtitleView?.visibility = View.GONE
                pv.resizeMode = when (resizeMode) {
                    AspectResizeMode.ORIGINAL -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                    AspectResizeMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                    AspectResizeMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                    AspectResizeMode.CROP -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    AspectResizeMode.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                }
            },
            onRelease = { pv ->
                // Safely detach the shared ExoPlayer from the destroyed SurfaceView
                // to prevent surface conflicts/crashes when switching Audio -> Video.
                pv.player = null
            },
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = zoomScale
                    scaleY = zoomScale
                    translationX = panX
                    translationY = panY
                },
        )

        // Custom Styled Subtitle Overlay (hidden in PiP or when disabled)
        if (!isInPipMode && !state.subtitlesDisabled && cues.cues.isNotEmpty()) {
            SubtitleOverlay(
                cueGroup = cues,
                style = state.subtitleStyle,
                controlsVisible = controlsVisible && !isLocked,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding(),
            )
        }

        // Unified Gesture Surface (disabled in PiP)
        if (!isInPipMode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(isLocked, widthPx, seekDeltaMs, state.durationMs) {
                        detectTapGestures(
                            onTap = { controlsVisible = !controlsVisible },
                            onDoubleTap = { offset ->
                                if (isLocked) return@detectTapGestures
                                if (offset.x < widthPx / 2f) {
                                    viewModel.seekBy(-seekDeltaMs)
                                    doubleTapText = "−${settings.doubleTapSeekSeconds}s"
                                } else {
                                    viewModel.seekBy(seekDeltaMs)
                                    doubleTapText = "+${settings.doubleTapSeekSeconds}s"
                                }
                            },
                        )
                    }
                    .pointerInput(
                        isLocked,
                        widthPx,
                        heightPx,
                        state.durationMs,
                        settings.brightnessGestureEnabled,
                        settings.volumeGestureEnabled,
                        settings.seekGestureEnabled,
                        settings.pinchZoomEnabled,
                    ) {
                        if (isLocked) return@pointerInput
                        val touchSlop = viewConfig.touchSlop
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val startX = down.position.x
                            val startY = down.position.y
                            var dragMode = DragMode.NONE
                            var isPinching = false
                            var accumSeekMs = state.currentPosMs

                            do {
                                val event = awaitPointerEvent()
                                val pressedCount = event.changes.count { it.pressed }

                                if (pressedCount >= 2 && settings.pinchZoomEnabled) {
                                    // Pinch-to-zoom & pan takes priority over single-finger drag
                                    isPinching = true
                                    if (dragMode == DragMode.SEEK) {
                                        seekPreviewMs = null
                                        isScrubbing = false
                                    }
                                    dragMode = DragMode.NONE
                                    brightnessPercent = null
                                    volumePercent = null

                                    val zoomChange = event.calculateZoom()
                                    val panChange = event.calculatePan()
                                    if (zoomChange != 1f || panChange != androidx.compose.ui.geometry.Offset.Zero) {
                                        val nextScale = (zoomScale * zoomChange).coerceIn(1f, 3.5f)
                                        zoomScale = nextScale
                                        if (nextScale > 1.02f) {
                                            val maxPanX = (widthPx * (nextScale - 1f)) / 2f
                                            val maxPanY = (heightPx * (nextScale - 1f)) / 2f
                                            panX = (panX + panChange.x).coerceIn(-maxPanX, maxPanX)
                                            panY = (panY + panChange.y).coerceIn(-maxPanY, maxPanY)
                                        } else {
                                            panX = 0f
                                            panY = 0f
                                        }
                                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                                    }
                                    continue
                                }

                                if (isPinching) continue

                                val change = event.changes.firstOrNull { it.id == down.id } ?: continue
                                if (!change.pressed) continue

                                val dx = change.position.x - startX
                                val dy = change.position.y - startY

                                if (dragMode == DragMode.NONE) {
                                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                                        dragMode = if (abs(dx) > abs(dy)) {
                                            if (settings.seekGestureEnabled && state.durationMs > 0L) {
                                                accumSeekMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                                                seekPreviewMs = accumSeekMs
                                                isScrubbing = true
                                                DragMode.SEEK
                                            } else DragMode.NONE
                                        } else {
                                            if (startX < widthPx / 2f && settings.brightnessGestureEnabled) {
                                                DragMode.BRIGHTNESS
                                            } else if (startX >= widthPx / 2f && settings.volumeGestureEnabled) {
                                                DragMode.VOLUME
                                            } else DragMode.NONE
                                        }
                                    }
                                }

                                if (dragMode != DragMode.NONE && change.positionChanged()) {
                                    val stepX = change.position.x - change.previousPosition.x
                                    val stepY = change.position.y - change.previousPosition.y
                                    when (dragMode) {
                                        DragMode.BRIGHTNESS -> {
                                            val deltaRatio = -stepY / (heightPx * 0.7f)
                                            val next = (currentBrightness + deltaRatio).coerceIn(0.05f, 1.0f)
                                            currentBrightness = next
                                            activity?.window?.let { w ->
                                                val lp = w.attributes
                                                lp.screenBrightness = next
                                                w.attributes = lp
                                            }
                                            brightnessPercent = (next * 100f).roundToInt()
                                        }

                                        DragMode.VOLUME -> {
                                            val deltaRatio = -stepY / (heightPx * 0.7f)
                                            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                            val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                                            val curPct = (curVol.toFloat() / maxVol.toFloat()) * 100f
                                            val nextPct = (curPct + deltaRatio * 140f).coerceIn(0f, 100f)
                                            val targetVol = ((nextPct / 100f) * maxVol).roundToInt().coerceIn(0, maxVol)
                                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                                            exoPlayer.volume = if (targetVol == 0) 0f else 1f
                                            volumePercent = nextPct.roundToInt()
                                        }

                                        DragMode.SEEK -> {
                                            val deltaMs = ((stepX / widthPx) * 90_000f).toLong()
                                            accumSeekMs = (accumSeekMs + deltaMs).coerceIn(0L, state.durationMs.coerceAtLeast(1L))
                                            seekPreviewMs = accumSeekMs
                                            scrubPosMs = accumSeekMs
                                        }

                                        DragMode.NONE -> Unit
                                    }
                                    change.consume()
                                }
                            } while (event.changes.any { it.pressed })

                            // End of gesture cleanup
                            if (dragMode == DragMode.SEEK) {
                                seekPreviewMs?.let { viewModel.seekTo(it) }
                                seekPreviewMs = null
                                isScrubbing = false
                            }
                            brightnessPercent = null
                            volumePercent = null
                            if (isPinching && zoomScale > 1.02f) {
                                overlayBadgeText = String.format(Locale.US, "Zoom %.1fx", zoomScale)
                            }
                        }
                    },
            )
        }

        // Buffering Indicator
        if (!isInPipMode && state.isBuffering && state.errorMessage == null) {
            CircularProgressIndicator(
                color = VlcAccent,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        // Calm Error Overlay with Retry & Close
        val errorMessage = state.errorMessage
        if (!isInPipMode && errorMessage != null) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xEE181A1F),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Unable to play media", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text(
                        errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFBDC1C6),
                        textAlign = TextAlign.Center,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = {
                                viewModel.closePlayer()
                                onExitToApp()
                            },
                            modifier = Modifier.height(48.dp),
                        ) {
                            Text("Close", color = Color.White)
                        }
                        Button(
                            onClick = {
                                viewModel.openMedia(currentMedia, state.queue.ifEmpty { listOf(currentMedia) }, openAsAudio = false)
                            },
                            modifier = Modifier.height(48.dp),
                        ) {
                            Text("Retry")
                        }
                    }
                }
            }
        }

        // OSD Pills (hidden in PiP)
        if (!isInPipMode) {
            if (brightnessPercent != null) {
                GestureOsdPill(
                    icon = Icons.Outlined.BrightnessHigh,
                    label = "${brightnessPercent}%",
                    progress = (brightnessPercent ?: 0) / 100f,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            if (volumePercent != null) {
                GestureOsdPill(
                    icon = if (volumePercent == 0) Icons.AutoMirrored.Outlined.VolumeMute else Icons.AutoMirrored.Outlined.VolumeUp,
                    label = "${volumePercent}%",
                    progress = (volumePercent ?: 0) / 100f,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            if (seekPreviewMs != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xD8141518),
                    modifier = Modifier.align(Alignment.Center),
                ) {
                    Text(
                        text = "${Formatters.duration(seekPreviewMs)} / ${Formatters.duration(state.durationMs)}",
                        style = TabularNumberStyle.copy(color = VlcAccent, fontSize = 15.sp),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
            }
            val tapText = doubleTapText
            if (tapText != null) {
                Surface(
                    shape = CircleShape,
                    color = Color(0xCC141518),
                    modifier = Modifier.align(Alignment.Center),
                ) {
                    Text(
                        text = tapText,
                        style = MaterialTheme.typography.titleLarge,
                        color = VlcAccent,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                    )
                }
            }
            val badgeText = overlayBadgeText
            if (badgeText != null) {
                Surface(
                    shape = CircleShape,
                    color = Color(0xDD141518),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .displayCutoutPadding()
                        .padding(top = 72.dp),
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
        }

        // Touch Lock floating unlock button
        if (!isInPipMode && isLocked) {
            AnimatedVisibility(
                visible = controlsVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .displayCutoutPadding()
                    .padding(20.dp),
            ) {
                Surface(shape = CircleShape, color = Color(0xD8181A1F)) {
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

        // Main Overlay Chrome
        if (!isInPipMode) {
            AnimatedVisibility(
                visible = controlsVisible && !isLocked,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    // Top bar scrim
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .background(Brush.verticalGradient(listOf(Color(0xD8000000), Color.Transparent)))
                            .displayCutoutPadding()
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = {
                                viewModel.closePlayer()
                                onExitToApp()
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("player_back_button"),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Close player", tint = Color.White)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = currentMedia.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val subtitleParts = buildList {
                                currentMedia.subtitle?.takeIf { it.isNotBlank() }?.let { add(it) }
                                if (state.sleepTimerRemainingMs != null) {
                                    add("Sleep ${Formatters.duration(state.sleepTimerRemainingMs)}")
                                }
                                if (abSummary != null) {
                                    add("A–B")
                                }
                            }
                            if (subtitleParts.isNotEmpty()) {
                                Text(
                                    text = subtitleParts.joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFD0D4DA),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (zoomScale > 1.05f) {
                            TextButton(
                                onClick = {
                                    zoomScale = 1f
                                    panX = 0f
                                    panY = 0f
                                },
                                modifier = Modifier.height(48.dp),
                            ) {
                                Text(String.format(Locale.US, "%.1fx", zoomScale), color = VlcAccent, style = TabularNumberStyle)
                            }
                        }
                        IconButton(
                            onClick = { viewModel.toggleMute() },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = if (state.isMuted) Icons.AutoMirrored.Outlined.VolumeMute else Icons.AutoMirrored.Outlined.VolumeUp,
                                contentDescription = if (state.isMuted) "Unmute" else "Mute",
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
                            Icon(Icons.Outlined.ScreenRotation, contentDescription = "Toggle orientation", tint = Color.White)
                        }
                    }

                    // Bottom bar scrim
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000))))
                            .displayCutoutPadding()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        // Timeline slider with tabular timestamps
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = Formatters.duration(if (isScrubbing) scrubPosMs else state.currentPosMs),
                                style = TabularNumberStyle.copy(color = Color.White),
                            )
                            Slider(
                                value = (if (isScrubbing) scrubPosMs else state.currentPosMs).toFloat(),
                                onValueChange = {
                                    isScrubbing = true
                                    scrubPosMs = it.toLong()
                                },
                                onValueChangeFinished = {
                                    viewModel.seekTo(scrubPosMs)
                                    isScrubbing = false
                                },
                                valueRange = 0f..state.durationMs.coerceAtLeast(1L).toFloat(),
                                colors = SliderDefaults.colors(
                                    thumbColor = VlcAccent,
                                    activeTrackColor = VlcAccent,
                                    inactiveTrackColor = Color(0x66FFFFFF),
                                ),
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = Formatters.duration(state.durationMs),
                                style = TabularNumberStyle.copy(color = Color(0xFFD0D4DA)),
                            )
                        }

                        // Action toolbar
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
                                if (state.queue.size > 1) {
                                    IconButton(
                                        onClick = { viewModel.previous() },
                                        modifier = Modifier.size(48.dp),
                                    ) {
                                        Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous", tint = Color.White)
                                    }
                                }
                                IconButton(
                                    onClick = { viewModel.seekBy(-10_000L) },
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
                                        onClick = { viewModel.playPause() },
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .testTag("player_play_pause_button"),
                                    ) {
                                        Icon(
                                            imageVector = if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                            contentDescription = if (state.isPlaying) "Pause" else "Play",
                                            tint = Color.Black,
                                            modifier = Modifier.size(30.dp),
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { viewModel.seekBy(10_000L) },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(Icons.Outlined.Forward10, contentDescription = "Forward 10 seconds", tint = Color.White)
                                }
                                if (state.queue.size > 1) {
                                    IconButton(
                                        onClick = { viewModel.next() },
                                        modifier = Modifier.size(48.dp),
                                    ) {
                                        Icon(Icons.Filled.SkipNext, contentDescription = "Next", tint = Color.White)
                                    }
                                }
                            }

                            IconButton(
                                onClick = {
                                    val all = AspectResizeMode.entries
                                    val next = all[(all.indexOf(resizeMode) + 1) % all.size]
                                    resizeMode = next
                                    zoomScale = 1f
                                    panX = 0f
                                    panY = 0f
                                    overlayBadgeText = next.label
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("player_aspect_button"),
                            ) {
                                Icon(Icons.Outlined.AspectRatio, contentDescription = "Cycle aspect ratio", tint = Color.White)
                            }

                            IconButton(
                                onClick = { showThreeDotMenu = true },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("player_options_button"),
                            ) {
                                Icon(Icons.Outlined.MoreVert, contentDescription = "More options", tint = Color.White)
                            }
                        }
                    }
                }
            }
        }
        // 14-item Translucent Right-Side Floating Menu (matches VLC screenshot)
        AnimatedVisibility(
            visible = showThreeDotMenu && !isInPipMode,
            enter = fadeIn() + slideInHorizontally { it / 2 },
            exit = fadeOut() + slideOutHorizontally { it / 2 },
            modifier = Modifier.fillMaxSize(),
        ) {
            VideoThreeDotMenuSheet(
                speedLabel = speedLabel,
                repeatLabel = repeatLabel,
                sleepLabel = state.sleepTimerRemainingMs?.let { Formatters.duration(it) },
                abSummary = abSummary,
                onLock = {
                    showThreeDotMenu = false
                    isLocked = true
                    controlsVisible = true
                    overlayBadgeText = "Screen locked"
                },
                onSleepTimer = {
                    showThreeDotMenu = false
                    showSleepTimerSheet = true
                },
                onSpeed = {
                    showThreeDotMenu = false
                    showSpeedSheet = true
                },
                onJumpToTime = {
                    showThreeDotMenu = false
                    showJumpDialog = true
                },
                onEqualizer = {
                    showThreeDotMenu = false
                    onOpenEqualizer()
                },
                onPlayAsAudio = {
                    showThreeDotMenu = false
                    viewModel.switchToAudioMode(expanded = true)
                },
                onPictureInPicture = {
                    showThreeDotMenu = false
                    onEnterPip()
                },
                onRepeatMode = {
                    viewModel.cycleRepeatMode()
                },
                onVideoInfo = {
                    showThreeDotMenu = false
                    viewModel.refreshFfprobeInfo()
                    showVideoInfoSheet = true
                },
                onBookmarks = {
                    showThreeDotMenu = false
                    showBookmarksSheet = true
                },
                onAbRepeat = {
                    showThreeDotMenu = false
                    viewModel.toggleAbPoint()
                },
                onSavePlaylist = {
                    showThreeDotMenu = false
                    showSavePlaylistDialog = true
                },
                onControlSettings = {
                    showThreeDotMenu = false
                    onOpenPlayerSettings()
                },
                onTips = {
                    showThreeDotMenu = false
                    showTipsDialog = true
                },
                onDismiss = { showThreeDotMenu = false },
            )
        }
    }

    if (showTracksSheet && !isInPipMode) {
        TracksAndSubtitleSheet(
            audioTracks = state.audioTracks,
            subtitleTracks = state.subtitleTracks,
            subtitlesDisabled = state.subtitlesDisabled,
            subtitleStyle = state.subtitleStyle,
            hasExternalSubtitle = state.activeExternalSubtitleUri != null,
            onSelectAudio = {
                viewModel.selectAudioTrack(it)
                showTracksSheet = false
            },
            onSelectSubtitle = {
                viewModel.selectSubtitleTrack(it)
                showTracksSheet = false
            },
            onDisableSubtitles = {
                viewModel.disableSubtitles()
                showTracksSheet = false
            },
            onLoadExternalSubtitle = {
                showTracksSheet = false
                subtitlePicker.launch(arrayOf("text/vtt", "application/x-subrip", "text/plain", "application/octet-stream", "*/*"))
            },
            onUpdateSubtitleStyle = { transform -> viewModel.updateSubtitleStyle(transform) },
            onDismiss = { showTracksSheet = false },
        )
    }

    if (showSleepTimerSheet && !isInPipMode) {
        SleepTimerSheet(
            activeRemainingMs = state.sleepTimerRemainingMs,
            onSelectMinutes = { viewModel.setSleepTimerMinutes(it) },
            onDismiss = { showSleepTimerSheet = false },
        )
    }

    if (showSpeedSheet && !isInPipMode) {
        PlaybackSpeedSheet(
            currentSpeed = state.playbackSpeed,
            onSelectSpeed = { viewModel.setSpeed(it) },
            onDismiss = { showSpeedSheet = false },
        )
    }

    if (showJumpDialog && !isInPipMode) {
        JumpToTimeDialog(
            durationMs = state.durationMs,
            onJump = { target -> viewModel.seekTo(target) },
            onDismiss = { showJumpDialog = false },
        )
    }

    if (showVideoInfoSheet && !isInPipMode) {
        VideoInfoSheet(
            details = state.mediaDetails,
            isProbing = state.isProbingFfprobe,
            onDismiss = { showVideoInfoSheet = false },
        )
    }

    if (showBookmarksSheet && !isInPipMode) {
        BookmarksBottomSheet(
            bookmarks = bookmarks,
            currentPosMs = state.currentPosMs,
            onAddBookmark = { label -> viewModel.addBookmarkAtCurrentPosition(label) },
            onRenameBookmark = { id, label -> viewModel.renameBookmark(id, label) },
            onDeleteBookmark = { id -> viewModel.deleteBookmark(id) },
            onJumpToBookmark = { pos -> viewModel.seekTo(pos) },
            onDismiss = { showBookmarksSheet = false },
        )
    }

    if (showSavePlaylistDialog && !isInPipMode) {
        SavePlaylistDialog(
            onSave = { name -> viewModel.saveCurrentAsPlaylist(name) },
            onDismiss = { showSavePlaylistDialog = false },
        )
    }

    if (showTipsDialog && !isInPipMode) {
        VideoPlayerTipsDialog(onDismiss = { showTipsDialog = false })
    }
}

@Composable
private fun SubtitleOverlay(
    cueGroup: CueGroup,
    style: SubtitleStyleConfig,
    controlsVisible: Boolean,
    modifier: Modifier = Modifier,
) {
    val combined = remember(cueGroup) {
        cueGroup.cues.mapNotNull { it.text?.toString()?.trim()?.takeIf(String::isNotEmpty) }.joinToString("\n")
    }
    if (combined.isEmpty()) return

    val bottomOffset = (style.bottomPaddingDp + if (controlsVisible) 88f else 0f).dp
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .padding(bottom = bottomOffset),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = combined,
            color = Color(style.textColorArgb),
            fontSize = style.fontSizeSp.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            lineHeight = (style.fontSizeSp * 1.28f).sp,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(Color(style.bgColorArgb))
                .padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun GestureOsdPill(
    icon: ImageVector,
    label: String,
    progress: Float,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color(0xD8141518),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .width(124.dp)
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
