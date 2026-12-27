package com.example

import android.os.Bundle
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.components.RepairConfirmationSheet
import com.example.ui.components.RepairProgressSheet
import com.example.ui.components.SetupConsentDialog
import com.example.ui.screens.DeviceValidationScreen
import com.example.ui.screens.EngineDetailScreen
import com.example.ui.screens.ExtractScreen
import com.example.ui.screens.MediaPlayerScreen
import com.example.ui.screens.RepairCenterScreen
import com.example.ui.theme.MediaXTheme
import com.example.ui.viewmodel.MediaXViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MediaXRoot()
        }
    }
}

@Composable
private fun MediaXRoot(viewModel: MediaXViewModel = viewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val reports by viewModel.diagnosticReports.collectAsStateWithLifecycle()
    val history by viewModel.repairHistory.collectAsStateWithLifecycle()
    val downloadedMedia by viewModel.downloadedMedia.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.lastBannerMessage) {
        val msg = uiState.lastBannerMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearBanner()
        }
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
                    else -> "home"
                }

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
                        )
                    }
                }

                // Snackbar positioned safely above gesture bar
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(bottom = 12.dp),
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
            if (uiState.isRepairRunning && uiState.activeRepairTitle != null) {
                RepairProgressSheet(
                    title = uiState.activeRepairTitle!!,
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

            // Fullscreen Built-in VLC-Style Media Player Overlay
            val playerRequest = uiState.activePlayerRequest
            if (playerRequest != null) {
                MediaPlayerScreen(
                    request = playerRequest,
                    onClose = viewModel::closePlayer,
                )
            }
        }
    }
}
