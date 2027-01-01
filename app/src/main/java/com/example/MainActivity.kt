package com.example

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.core.player.PlaybackController
import com.example.core.player.PlayerMediaRequest
import com.example.core.player.PlayerMode
import com.example.core.service.AudioPlaybackService
import com.example.ui.components.ArchivePublicConsentDialog
import com.example.ui.components.AudioArchiveSettingsCard
import com.example.ui.components.RepairConfirmationSheet
import com.example.ui.components.RepairProgressSheet
import com.example.ui.components.SetupConsentDialog
import com.example.ui.screens.AudioArchiveLibraryScreen
import com.example.ui.screens.DeviceValidationScreen
import com.example.ui.screens.EngineDetailScreen
import com.example.ui.screens.EqualizerBottomSheet
import com.example.ui.screens.ExpandedAudioPlayerScreen
import com.example.ui.screens.ExtractScreen
import com.example.ui.screens.MediaPlayerScreen
import com.example.ui.screens.MiniAudioPlayerBar
import com.example.ui.screens.PlayerSettingsScreen
import com.example.ui.screens.RepairCenterScreen
import com.example.ui.theme.MediaXTheme
import com.example.ui.viewmodel.AudioArchiveViewModel
import com.example.ui.viewmodel.MediaXViewModel
import com.example.ui.viewmodel.PlayerViewModel
import java.io.File

class MainActivity : ComponentActivity() {

    private var isInPipModeState = mutableStateOf(false)

    private val pipActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == ACTION_PIP_PLAY_PAUSE) {
                PlaybackController.getInstance(context).playPause()
                updatePipParamsIfActive()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.registerReceiver(
                this,
                pipActionReceiver,
                IntentFilter(ACTION_PIP_PLAY_PAUSE),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }

        handleAudioPlayerIntent(intent)

        setContent {
            val isInPipMode by isInPipModeState
            MediaXRoot(
                isInPipMode = isInPipMode,
                onEnterPip = ::enterVideoPip,
                onSyncPipParams = ::updatePipParamsIfActive,
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAudioPlayerIntent(intent)
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipModeState.value = isInPictureInPictureMode
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                unregisterReceiver(pipActionReceiver)
            } catch (_: IllegalArgumentException) {
            }
        }
        super.onDestroy()
    }

    private fun handleAudioPlayerIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(AudioPlaybackService.EXTRA_OPEN_AUDIO_PLAYER, false) == true) {
            PlaybackController.getInstance(this).expandAudioPlayer()
        }
    }

    private fun buildPipParams(): PictureInPictureParams? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        val state = PlaybackController.getInstance(this).uiState.value
        val ratio = if (state.videoWidth > 0 && state.videoHeight > 0) {
            val raw = state.videoWidth.toFloat() / state.videoHeight.toFloat()
            val clamped = raw.coerceIn(0.42f, 2.39f)
            Rational((clamped * 100).toInt(), 100)
        } else {
            Rational(16, 9)
        }

        val toggleIntent = Intent(ACTION_PIP_PLAY_PAUSE).setPackage(packageName)
        val pendingIntent = PendingIntent.getBroadcast(
            this,
            101,
            toggleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val iconRes = if (state.isPlaying) {
            android.R.drawable.ic_media_pause
        } else {
            android.R.drawable.ic_media_play
        }
        val title = if (state.isPlaying) "Pause" else "Play"
        val action = RemoteAction(
            Icon.createWithResource(this, iconRes),
            title,
            title,
            pendingIntent,
        )

        return PictureInPictureParams.Builder()
            .setAspectRatio(ratio)
            .setActions(listOf(action))
            .build()
    }

    private fun enterVideoPip() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            PlaybackController.getInstance(this).postBanner("Picture-in-Picture requires Android 8.0+")
            return
        }
        val params = buildPipParams() ?: return
        try {
            enterPictureInPictureMode(params)
        } catch (_: IllegalStateException) {
            PlaybackController.getInstance(this).postBanner("PiP unavailable on this device")
        }
    }

    private fun updatePipParamsIfActive() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode) {
            buildPipParams()?.let {
                try {
                    setPictureInPictureParams(it)
                } catch (_: Exception) {
                }
            }
        }
    }

    companion object {
        private const val ACTION_PIP_PLAY_PAUSE = "com.example.ACTION_PIP_PLAY_PAUSE"
    }
}

@Composable
private fun MediaXRoot(
    isInPipMode: Boolean,
    onEnterPip: () -> Unit,
    onSyncPipParams: () -> Unit,
    viewModel: MediaXViewModel = viewModel(),
    playerViewModel: PlayerViewModel = viewModel(),
    archiveViewModel: AudioArchiveViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val reports by viewModel.diagnosticReports.collectAsStateWithLifecycle()
    val history by viewModel.repairHistory.collectAsStateWithLifecycle()
    val downloadedMedia by viewModel.downloadedMedia.collectAsStateWithLifecycle()

    val archiveUiState by archiveViewModel.uiState.collectAsStateWithLifecycle()
    val archiveTracks by archiveViewModel.libraryTracks.collectAsStateWithLifecycle()
    val archiveChannels by archiveViewModel.channels.collectAsStateWithLifecycle()
    val archiveJobs by archiveViewModel.jobs.collectAsStateWithLifecycle()
    val archiveSyncState by archiveViewModel.syncState.collectAsStateWithLifecycle()

    val playbackState by playerViewModel.playbackState.collectAsStateWithLifecycle()
    val effectState by playerViewModel.effectState.collectAsStateWithLifecycle()
    val playerSettings by playerViewModel.settings.collectAsStateWithLifecycle()
    val customEqPresets by playerViewModel.customEqPresets.collectAsStateWithLifecycle()
    val playlists by playerViewModel.playlists.collectAsStateWithLifecycle()
    val favorites by playerViewModel.favorites.collectAsStateWithLifecycle()
    val playbackHistory by playerViewModel.history.collectAsStateWithLifecycle()
    val isCurrentFavorite by playerViewModel.isCurrentFavorite.collectAsStateWithLifecycle()

    var showEqualizerSheet by remember { mutableStateOf(false) }
    var showPlayerSettings by remember { mutableStateOf(false) }
    var showArchiveLibrary by remember { mutableStateOf(false) }

    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.lastBannerMessage) {
        val msg = uiState.lastBannerMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearBanner()
        }
    }

    LaunchedEffect(archiveUiState.statusBanner) {
        val msg = archiveUiState.statusBanner
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            archiveViewModel.clearBanner()
        }
    }

    LaunchedEffect(isInPipMode, playbackState.isPlaying) {
        if (isInPipMode) onSyncPipParams()
    }

    // Show player banners in Snackbar when NOT in fullscreen video mode (which renders OSD pills)
    LaunchedEffect(playbackState.bannerMessage, playbackState.mode) {
        val msg = playbackState.bannerMessage
        if (msg != null && playbackState.mode != PlayerMode.VIDEO) {
            snackbarHostState.showSnackbar(msg)
            playerViewModel.clearBanner()
        }
    }

    // Bridge MediaXViewModel playback requests into the shared PlaybackController/PlayerViewModel
    LaunchedEffect(uiState.activePlayerRequest) {
        val req = uiState.activePlayerRequest ?: return@LaunchedEffect
        val queue = if (req.isLocalFile && downloadedMedia.isNotEmpty()) {
            val mapped = downloadedMedia.mapNotNull { item ->
                val f = File(item.filePath)
                if (!f.exists()) return@mapNotNull null
                val audioOnly = item.container.lowercase() in setOf("mp3", "m4a", "aac", "opus", "ogg", "flac", "wav")
                PlayerMediaRequest(
                    id = item.id,
                    title = item.title,
                    uri = Uri.fromFile(f),
                    subtitle = "${item.formatLabel} · ${item.resolution}",
                    artworkUrl = item.thumbnailUrl,
                    isLocalFile = true,
                    isAudioOnlySource = audioOnly,
                )
            }
            if (mapped.any { it.id == req.id }) mapped else listOf(req)
        } else {
            listOf(req)
        }
        playerViewModel.openMedia(req, queue = queue, openAsAudio = req.isAudioOnlySource)
        viewModel.closePlayer()
    }

    MediaXTheme(themeMode = uiState.themeMode) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            if (uiState.isInitializing) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
                return@Surface
            }

            Box(modifier = Modifier.fillMaxSize()) {
                val activeScreenKey = when {
                    uiState.selectedEngineId != null -> "detail"
                    uiState.showDeviceValidation -> "device_validation"
                    uiState.showRepairCenter -> "repair_center"
                    showArchiveLibrary -> "archive_library"
                    else -> "home"
                }

                val showMiniBar = playbackState.mode == PlayerMode.AUDIO_MINI &&
                    playbackState.currentMedia != null &&
                    !isInPipMode &&
                    !showPlayerSettings

                AnimatedContent(
                    targetState = activeScreenKey,
                    transitionSpec = {
                        if (targetState != "home" && initialState == "home") {
                            (slideInHorizontally { it / 5 } + fadeIn()) togetherWith fadeOut()
                        } else if (targetState == "home" && initialState != "home") {
                            fadeIn() togetherWith (slideOutHorizontally { it / 5 } + fadeOut())
                        } else {
                            fadeIn() togetherWith fadeOut()
                        }
                    },
                    label = "root_navigation",
                    modifier = Modifier.padding(bottom = if (showMiniBar) 66.dp else 0.dp),
                ) { key ->
                    when (key) {
                        "detail" -> {
                            val engine = uiState.engines.firstOrNull { it.id == uiState.selectedEngineId }
                            if (engine != null) {
                                EngineDetailScreen(
                                    engine = engine,
                                    onBack = viewModel::closeEngineDetail,
                                    onRepairOrUpdate = { viewModel.requestRepair(engine.id) },
                                    onRollback = { viewModel.requestRollback(engine.id) },
                                    onVerifyScan = { viewModel.scanSystem() },
                                )
                            }
                        }

                        "device_validation" -> DeviceValidationScreen(
                            uiState = uiState,
                            validationState = uiState.deviceValidation,
                            onBack = viewModel::closeDeviceValidation,
                            onRunFullValidation = viewModel::runFullDeviceValidation,
                            onRunManualUpdateCheck = viewModel::runManualEngineUpdateCheck,
                            onTestUrlChange = viewModel::updateValidationTestUrl,
                            onToggleUseForegroundService = viewModel::setValidationUseForegroundService,
                            onRunSafeDownloadTest = viewModel::runSafeTestDownloadAndMerge,
                            onRunSelfRepairTest = viewModel::runControlledSelfRepairValidation,
                            onExportSanitizedLogs = { viewModel.exportSanitizedDiagnosticLogs(context) },
                        )

                        "repair_center" -> RepairCenterScreen(
                            uiState = uiState,
                            reports = reports,
                            history = history,
                            onBack = viewModel::closeRepairCenter,
                            onToggleAutoRepair = viewModel::setAutoRepairEnabled,
                            onSelectThemeMode = viewModel::setThemeMode,
                            onScanNow = { viewModel.scanSystem() },
                            onRepairAll = viewModel::requestRepairAll,
                            onRepairComponent = viewModel::requestRepair,
                            onRollbackComponent = viewModel::requestRollback,
                            onOpenEngineDetail = viewModel::openEngineDetail,
                            onProbeNetwork = viewModel::runNetworkProbe,
                            onRunTamperedTest = viewModel::runTamperedSignatureSelfTest,
                            onInjectFault = viewModel::injectSandboxFault,
                            onClearHistory = viewModel::clearHistoryLog,
                            onOpenAppSettings = { viewModel.openAppSettings(context) },
                            onImportYouTubeCookies = viewModel::importYouTubeCookies,
                            onClearYouTubeCookies = viewModel::clearYouTubeCookies,
                            onSavePoTokenProvider = viewModel::savePoTokenProviderUrl,
                            onClearHttpDiagnostic = viewModel::clearHttpDiagnostic,
                            onReportCopied = viewModel::notifyReportCopied,
                            onRunRuntimeSelfTest = viewModel::runEmbeddedRuntimeSelfTest,
                            onOpenSetupConsent = viewModel::openSetupConsent,
                            onRetryCoreSetup = viewModel::runAutomaticCoreSetup,
                            onDismissSetupProgress = viewModel::dismissSetupProgress,
                            onInstallOptionalEngine = viewModel::installOptionalEngine,
                            onOpenDeviceValidation = viewModel::openDeviceValidation,
                            onUpdatePlaylistAudioSettings = viewModel::updatePlaylistAudioSettings,
                            archiveSettingsSection = {
                                AudioArchiveSettingsCard(
                                    uiState = archiveUiState,
                                    onRequestEnable = archiveViewModel::requestEnableArchive,
                                    onUpdateSettings = archiveViewModel::updateSettings,
                                    onCheckBackend = archiveViewModel::checkBackendHealth,
                                    onSignInWithGoogle = { archiveViewModel.signInWithGoogle(context) },
                                    onSignOut = { archiveViewModel.signOut(context) },
                                    onRetryFailedUploads = archiveViewModel::retryAllFailedJobs,
                                    onOpenArchiveLibrary = {
                                        viewModel.closeRepairCenter()
                                        showArchiveLibrary = true
                                    },
                                )
                            },
                        )

                        "archive_library" -> AudioArchiveLibraryScreen(
                            uiState = archiveUiState,
                            tracks = archiveTracks,
                            channels = archiveChannels,
                            jobs = archiveJobs,
                            syncState = archiveSyncState,
                            onBack = { showArchiveLibrary = false },
                            onOpenSettings = {
                                showArchiveLibrary = false
                                viewModel.openRepairCenter()
                            },
                            onSelectTab = archiveViewModel::selectTab,
                            onSelectChannel = archiveViewModel::selectChannel,
                            onSearchQueryChange = archiveViewModel::updateSearchQuery,
                            onRefresh = { archiveViewModel.syncLibraryNow(forceFull = false) },
                            onSignInWithGoogle = { archiveViewModel.signInWithGoogle(context) },
                            onPlayTrack = { track, queue ->
                                val req = archiveViewModel.buildPlayerRequest(track)
                                val mappedQueue = queue.map { archiveViewModel.buildPlayerRequest(it) }
                                playerViewModel.openMedia(req, queue = mappedQueue, openAsAudio = true)
                            },
                            onDownloadOffline = archiveViewModel::downloadTrackForOffline,
                            onDeleteOffline = archiveViewModel::deleteOfflineCopy,
                            onRetryJob = archiveViewModel::retryJob,
                            onCancelJob = archiveViewModel::cancelJob,
                            onLoadMore = archiveViewModel::loadMore,
                        )

                        else -> ExtractScreen(
                            uiState = uiState,
                            downloadedItems = downloadedMedia,
                            onUrlChange = viewModel::updateInputUrl,
                            onExtract = { viewModel.extractUrl() },
                            onSelectFormat = viewModel::selectFormat,
                            onDownloadSelected = viewModel::startDownloadSelected,
                            onPreviewFormat = viewModel::previewStreamInPlayer,
                            onOpenLocalMedia = viewModel::openLocalUriInPlayer,
                            onCancelDownload = viewModel::cancelActiveDownload,
                            onDismissDownload = viewModel::dismissActiveDownload,
                            onRepairAndRetry = viewModel::repairEngineAndRetryExtract,
                            onPlayMedia = viewModel::openDownloadedInPlayer,
                            onExportToPublic = viewModel::exportMediaToDeviceDownloads,
                            onDeleteItem = viewModel::deleteDownloadedItem,
                            onOpenRepairCenter = viewModel::openRepairCenter,
                            onRunHttp403Recovery = viewModel::runHttp403SelfRepair,
                            onDismissHttpDiagnostic = viewModel::clearHttpDiagnostic,
                            onReportCopied = viewModel::notifyReportCopied,
                            onDownloadPlaylistAudio = viewModel::startPlaylistAudioDownload,
                            onOpenArchiveLibrary = { showArchiveLibrary = true },
                            archiveEnabled = archiveUiState.settings.enabled,
                        )
                    }
                }

                // Compact docked Audio Player Mini Bar (only during minimized Audio Mode)
                if (showMiniBar) {
                    MiniAudioPlayerBar(
                        state = playbackState,
                        onExpand = playerViewModel::expandAudio,
                        onPlayPause = playerViewModel::playPause,
                        onNext = playerViewModel::next,
                        onSwitchToVideo = playerViewModel::switchToVideoMode,
                        onClose = playerViewModel::closePlayer,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }

                // Snackbar positioned safely above gesture bar and mini audio bar
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(bottom = if (showMiniBar) 78.dp else 12.dp),
                ) { data ->
                    Snackbar(snackbarData = data)
                }
            }

            // Repair Confirmation ModalBottomSheet (28dp top corners)
            val confirmation = uiState.pendingConfirmation
            if (confirmation != null) {
                RepairConfirmationSheet(
                    confirmation = confirmation,
                    onConfirm = viewModel::confirmPendingAction,
                    onDismiss = viewModel::dismissConfirmation,
                )
            }

            // Deterministic step-by-step live repair checklist sheet
            val activeRepairTitle = uiState.activeRepairTitle
            if (uiState.isRepairRunning && activeRepairTitle != null) {
                RepairProgressSheet(
                    title = activeRepairTitle,
                    steps = uiState.repairSteps,
                )
            }

            // One-time external engine download consent dialog (first launch)
            val setupPlan = uiState.setupPlan
            if (uiState.showSetupConsentDialog && setupPlan != null) {
                SetupConsentDialog(
                    plan = setupPlan,
                    onAllowAndContinue = viewModel::acceptSetupConsent,
                    onNotNow = viewModel::declineSetupConsent,
                )
            }

            // Explicit public-repository consent disclosure for Audio Archive
            if (archiveUiState.showPublicConsentDialog) {
                ArchivePublicConsentDialog(
                    onAccept = archiveViewModel::acceptPublicConsentAndEnable,
                    onDecline = archiveViewModel::dismissPublicConsentDialog,
                )
            }

            // Fullscreen Video Player Overlay (NO music notification!)
            if (playbackState.mode == PlayerMode.VIDEO && playbackState.currentMedia != null) {
                MediaPlayerScreen(
                    viewModel = playerViewModel,
                    isInPipMode = isInPipMode,
                    onEnterPip = onEnterPip,
                    onOpenPlayerSettings = { showPlayerSettings = true },
                    onOpenEqualizer = { showEqualizerSheet = true },
                    onExitToApp = {},
                )
            }

            // Expanded Audio Player Overlay (explicit Audio Mode with MediaSessionService)
            if (playbackState.mode == PlayerMode.AUDIO_EXPANDED && playbackState.currentMedia != null && !isInPipMode) {
                ExpandedAudioPlayerScreen(
                    state = playbackState,
                    isFavorite = isCurrentFavorite,
                    playlists = playlists,
                    favorites = favorites,
                    history = playbackHistory,
                    onMinimize = playerViewModel::minimizeAudio,
                    onSwitchToVideo = playerViewModel::switchToVideoMode,
                    onPlayPause = playerViewModel::playPause,
                    onSeekTo = playerViewModel::seekTo,
                    onSeekBy = playerViewModel::seekBy,
                    onPrevious = playerViewModel::previous,
                    onNext = playerViewModel::next,
                    onToggleShuffle = playerViewModel::toggleShuffle,
                    onCycleRepeat = playerViewModel::cycleRepeatMode,
                    onToggleFavorite = playerViewModel::toggleFavorite,
                    onOpenEqualizer = { showEqualizerSheet = true },
                    onOpenMediaItem = { item, queue ->
                        playerViewModel.openMedia(item, queue = queue, openAsAudio = true)
                    },
                    onPlayQueueIndex = playerViewModel::playQueueIndex,
                    onRemoveQueueIndex = playerViewModel::removeQueueIndex,
                    onMoveQueueItem = playerViewModel::moveQueueItem,
                    onSaveQueue = playerViewModel::saveCurrentQueue,
                    onRestoreQueue = { playerViewModel.restoreSavedQueue(openAsAudio = true) },
                    onCreatePlaylist = { name -> playerViewModel.createEmptyPlaylist(name, "AUDIO") },
                    onAddCurrentToPlaylist = playerViewModel::addCurrentToPlaylist,
                    onPlayPlaylist = { id -> playerViewModel.playPlaylist(id, openAsAudio = true) },
                    onDeletePlaylist = playerViewModel::deletePlaylist,
                    onClearHistory = playerViewModel::clearPlaybackHistory,
                    onClose = playerViewModel::closePlayer,
                )
            }

            // Player Settings Screen overlay
            if (showPlayerSettings && !isInPipMode) {
                PlayerSettingsScreen(
                    settings = playerSettings,
                    onUpdateSettings = playerViewModel::updateSettings,
                    onBack = { showPlayerSettings = false },
                )
            }

            // Shared 10-band Hardware Equalizer Bottom Sheet
            if (showEqualizerSheet && !isInPipMode) {
                EqualizerBottomSheet(
                    effectState = effectState,
                    customPresets = customEqPresets,
                    onToggleEnabled = playerViewModel::setEqEnabled,
                    onSelectPreset = playerViewModel::applyEqPreset,
                    onBandChange = playerViewModel::setEqBand,
                    onPreampChange = playerViewModel::setPreamp,
                    onBassBoostChange = playerViewModel::setBassBoost,
                    onVirtualizerChange = playerViewModel::setVirtualizer,
                    onSaveCustomPreset = playerViewModel::saveCustomEqPreset,
                    onRenameCustomPreset = playerViewModel::renameCustomEqPreset,
                    onDeleteCustomPreset = playerViewModel::deleteCustomEqPreset,
                    onResetDefaults = playerViewModel::resetEqDefaults,
                    onDismiss = { showEqualizerSheet = false },
                )
            }
        }
    }
}
