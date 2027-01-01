package com.example.ui.viewmodel

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.archive.ArchiveScheduler
import com.example.core.diagnostics.DeviceValidationRunner
import com.example.core.diagnostics.DeviceValidationState
import com.example.core.diagnostics.DiagnosticEngine
import com.example.core.diagnostics.DiagnosticLogSanitizer
import com.example.core.diagnostics.PlatformRuntimeDiagnostic
import com.example.core.diagnostics.RuntimeCapabilitySnapshot
import com.example.core.diagnostics.ValidationStatus
import com.example.core.engine.EngineBootstrapManager
import com.example.core.engine.EngineInstallOutcome
import com.example.core.engine.EngineInstallState
import com.example.core.engine.ExternalEngineRecord
import com.example.core.engine.SetupConsentState
import com.example.core.engine.SetupProgressState
import com.example.core.engine.SetupSummaryPlan
import com.example.core.extractor.ActiveDownloadState
import com.example.core.extractor.DownloadTaskStatus
import com.example.core.extractor.ExtractedMedia
import com.example.core.extractor.ExtractionState
import com.example.core.extractor.MediaDownloadManager
import com.example.core.extractor.MediaExtractorService
import com.example.core.extractor.MediaFormatOption
import com.example.core.extractor.PlaylistAudioSettings
import com.example.core.extractor.PlaylistAudioSettingsStore
import com.example.core.extractor.PlaylistDownloadBehavior
import com.example.core.extractor.PlaylistTrackItem
import com.example.core.manifest.ManifestRepository
import com.example.core.player.MediaMimeHelper
import com.example.core.player.PlayerMediaRequest
import com.example.core.recovery.FailureStage
import com.example.core.recovery.Http403DiagnosticReport
import com.example.core.recovery.RecoveryCorrection
import com.example.core.recovery.YouTube403SelfRepair
import com.example.core.recovery.YouTubeAuthConfig
import com.example.core.recovery.YouTubeAuthConfigStore
import com.example.core.repair.SelfHealingOrchestrator
import com.example.core.runtime.EmbeddedPythonBridge
import com.example.core.runtime.EmbeddedRuntimeProbeResult
import com.example.core.security.CryptoVerifier
import com.example.core.security.TrustedKeyPin
import com.example.core.service.MediaDownloadForegroundService
import com.example.core.storage.EngineFileStore
import com.example.core.worker.EngineBootstrapWorker
import com.example.core.worker.EngineHealthWorker
import com.example.data.local.DiagnosticReportEntity
import com.example.data.local.DownloadJobEntity
import com.example.data.local.DownloadedMediaEntity
import com.example.data.local.MediaXDatabase
import com.example.data.local.RepairHistoryEntity
import com.example.data.model.EngineStatus
import com.example.data.model.HealthStatus
import com.example.data.model.NetworkTelemetry
import com.example.data.model.PendingConfirmation
import com.example.data.model.RepairOutcome
import com.example.data.model.RepairStageStep
import com.example.data.model.Repairability
import com.example.data.model.RuntimeHealthLevel
import com.example.data.model.SignedManifest
import com.example.data.model.StorageTelemetry
import com.example.data.model.SystemHealthSummary
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class MediaXUiState(
    val isInitializing: Boolean = true,
    val isScanning: Boolean = false,
    val isProbingNetwork: Boolean = false,
    val isRepairRunning: Boolean = false,
    val isAutoHealing: Boolean = false,
    val autoRepairEnabled: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val showRepairCenter: Boolean = false,
    val selectedEngineId: String? = null,
    val manifest: SignedManifest? = null,
    val engines: List<EngineStatus> = emptyList(),
    val storage: StorageTelemetry? = null,
    val network: NetworkTelemetry? = null,
    val summary: SystemHealthSummary = SystemHealthSummary(
        overallScore = 100,
        overallStatus = HealthStatus.UNKNOWN,
        runtimeStatus = HealthStatus.UNKNOWN,
        engineStatus = HealthStatus.UNKNOWN,
        dependencyStatus = HealthStatus.UNKNOWN,
        storageStatus = HealthStatus.UNKNOWN,
        networkStatus = HealthStatus.UNKNOWN,
        autoRepairableCount = 0,
        manualActionCount = 0,
        updatesAvailableCount = 0,
        lastScanEpochMs = 0L,
    ),
    val pendingConfirmation: PendingConfirmation? = null,
    val activeRepairTitle: String? = null,
    val repairSteps: List<RepairStageStep> = emptyList(),
    val lastBannerMessage: String? = null,
    val lastBannerIsError: Boolean = false,
    val expectedVaultChecksum: String = "",
    // Extractor & Downloader state
    val inputUrl: String = "",
    val extractionState: ExtractionState = ExtractionState.Idle,
    val selectedFormatId: String? = null,
    val activeDownload: ActiveDownloadState? = null,
    val pendingRetryExtractUrl: String? = null,
    val activePlayerRequest: PlayerMediaRequest? = null,
    // YouTube Playlist Audio Batch Download settings (configured inside Settings)
    val playlistAudioSettings: PlaylistAudioSettings = PlaylistAudioSettings(),
    // YouTube HTTP 403 / 429 Self-Repair state
    val youtubeAuthConfig: YouTubeAuthConfig = YouTubeAuthConfig(),
    val lastHttpDiagnostic: Http403DiagnosticReport? = null,
    val isRecoveringHttp403: Boolean = false,
    // Actual Embedded Runtime Capability Audit & Live CPython Probe
    val runtimeCapabilities: RuntimeCapabilitySnapshot? = null,
    val runtimeProbe: EmbeddedRuntimeProbeResult? = null,
    val isProbingRuntime: Boolean = false,
    // Persistent diagnostic & update timestamps
    val lastUpdateCheckMs: Long = 0L,
    val lastSuccessfulHealthCheckMs: Long = 0L,
    // External Engine Bootstrap & On-Demand Management
    val consentState: SetupConsentState = SetupConsentState.NOT_ASKED,
    val showSetupConsentDialog: Boolean = false,
    val setupPlan: SetupSummaryPlan? = null,
    val setupProgress: SetupProgressState? = null,
    val externalEngines: List<ExternalEngineRecord> = emptyList(),
    val externalStorageBytes: Long = 0L,
    val installingOptionalEngineId: String? = null,
    // Physical Device Validation Suite
    val showDeviceValidation: Boolean = false,
    val deviceValidation: DeviceValidationState = DeviceValidationState(),
)

class MediaXViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences("mediax_prefs", Context.MODE_PRIVATE)
    private val db = MediaXDatabase.getInstance(application)
    private val dao = db.mediaXDao()
    private val verifier = CryptoVerifier()
    private val fileStore = EngineFileStore(application, verifier)
    private val authStore = YouTubeAuthConfigStore(application)
    private val playlistAudioStore = PlaylistAudioSettingsStore(application)
    private val http403Repair = YouTube403SelfRepair(fileStore, authStore)
    private val manifestRepo = ManifestRepository(application, fileStore, verifier)
    private val diagnosticEngine = DiagnosticEngine(fileStore, verifier, dao)
    private val platformDiagnostic = PlatformRuntimeDiagnostic(application, fileStore)
    private val pythonBridge = EmbeddedPythonBridge.getInstance(application)
    private val orchestrator = SelfHealingOrchestrator(fileStore, verifier, diagnosticEngine, dao)
    private val extractorService = MediaExtractorService(fileStore, http403Repair, authStore, platformDiagnostic, pythonBridge)
    private val downloadManager = MediaDownloadManager(application, fileStore, verifier, http403Repair, authStore, pythonBridge)
    private val bootstrapManager = EngineBootstrapManager(application, fileStore, verifier, pythonBridge = pythonBridge)
    private val validationRunner = DeviceValidationRunner(application, fileStore, verifier, pythonBridge, bootstrapManager)

    private var downloadJob: Job? = null
    private val cancelDownloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == MediaDownloadForegroundService.BROADCAST_CANCEL_DOWNLOAD) {
                cancelActiveDownload()
            }
        }
    }

    private val _uiState = MutableStateFlow(
        MediaXUiState(
            autoRepairEnabled = prefs.getBoolean("auto_repair_enabled", true),
            themeMode = runCatching {
                ThemeMode.valueOf(prefs.getString("theme_mode", ThemeMode.SYSTEM.name) ?: ThemeMode.SYSTEM.name)
            }.getOrDefault(ThemeMode.SYSTEM),
            youtubeAuthConfig = authStore.readConfig(),
            playlistAudioSettings = playlistAudioStore.read(),
            lastUpdateCheckMs = prefs.getLong("last_update_check_ms", 0L),
            lastSuccessfulHealthCheckMs = prefs.getLong("last_successful_health_check_ms", 0L),
            consentState = bootstrapManager.readConsentState(),
            externalStorageBytes = fileStore.externalStorageUsageBytes(),
        ),
    )
    val uiState: StateFlow<MediaXUiState> = _uiState.asStateFlow()

    val diagnosticReports: StateFlow<List<DiagnosticReportEntity>> = dao.observeDiagnosticReports()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val repairHistory: StateFlow<List<RepairHistoryEntity>> = dao.observeRepairHistory()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val downloadJobs: StateFlow<List<DownloadJobEntity>> = dao.observeDownloadJobs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val downloadedMedia: StateFlow<List<DownloadedMediaEntity>> = dao.observeDownloadedMedia()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        ContextCompat.registerReceiver(
            application,
            cancelDownloadReceiver,
            IntentFilter(MediaDownloadForegroundService.BROADCAST_CANCEL_DOWNLOAD),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        initializeAndAutoHeal()
    }

    override fun onCleared() {
        runCatching { getApplication<Application>().unregisterReceiver(cancelDownloadReceiver) }
        super.onCleared()
    }

    private fun recordUpdateCheckTimestamp(timestampMs: Long) {
        prefs.edit().putLong("last_update_check_ms", timestampMs).apply()
        _uiState.update { it.copy(lastUpdateCheckMs = timestampMs) }
    }

    private fun recordSuccessfulHealthCheckIfReady(probe: EmbeddedRuntimeProbeResult) {
        if (probe.isFullEngineReady) {
            prefs.edit().putLong("last_successful_health_check_ms", probe.probedAtMs).apply()
            _uiState.update { it.copy(lastSuccessfulHealthCheckMs = probe.probedAtMs) }
        }
    }

    private fun initializeAndAutoHeal() {
        viewModelScope.launch {
            val manifest = manifestRepo.loadVerifiedOfflineManifest()
            val vaultHash = diagnosticEngine.bootstrapIfNeeded(manifest)
            val net = manifestRepo.probeNetwork(TrustedKeyPin.MANIFEST_ENDPOINT_HTTPS)
            val initialSnapshot = diagnosticEngine.runFullScan(
                manifest = manifest,
                networkTelemetry = net,
                expectedVaultChecksum = vaultHash,
                runtimeProbe = null,
            )

            val consent = bootstrapManager.readConsentState()
            val setupPlan = bootstrapManager.buildSetupPlan(null)
            _uiState.update {
                it.copy(
                    isInitializing = false,
                    manifest = manifest,
                    engines = initialSnapshot.engines,
                    storage = initialSnapshot.storage,
                    network = net,
                    summary = initialSnapshot.summary,
                    expectedVaultChecksum = vaultHash,
                    runtimeCapabilities = platformDiagnostic.inspectCapabilities(),
                    consentState = consent,
                    setupPlan = setupPlan,
                    showSetupConsentDialog = consent == SetupConsentState.NOT_ASKED,
                    externalEngines = bootstrapManager.listEngineRecords(null),
                    externalStorageBytes = fileStore.externalStorageUsageBytes(),
                )
            }

            EngineHealthWorker.schedulePeriodic(getApplication())
            if (consent == SetupConsentState.ACCEPTED) {
                EngineBootstrapWorker.schedulePeriodicUpdateCheck(getApplication())
            }

            viewModelScope.launch {
                val probe = withContext(Dispatchers.IO) { pythonBridge.probeRuntime() }
                withContext(Dispatchers.IO) { bootstrapManager.verifyPendingRestarts(probe) }
                recordSuccessfulHealthCheckIfReady(probe)
                val updatedSnapshot = diagnosticEngine.runFullScan(
                    manifest = manifest,
                    networkTelemetry = _uiState.value.network ?: net,
                    expectedVaultChecksum = vaultHash,
                    runtimeProbe = probe,
                    isRepairing = _uiState.value.isAutoHealing || _uiState.value.isRepairRunning,
                    isInstalling = _uiState.value.setupProgress?.isRunning == true,
                    consentPending = _uiState.value.consentState == SetupConsentState.NOT_ASKED,
                )
                _uiState.update {
                    it.copy(
                        runtimeProbe = probe,
                        runtimeCapabilities = platformDiagnostic.inspectCapabilities(probe),
                        engines = updatedSnapshot.engines,
                        storage = updatedSnapshot.storage,
                        summary = updatedSnapshot.summary,
                        setupPlan = bootstrapManager.buildSetupPlan(probe),
                        externalEngines = bootstrapManager.listEngineRecords(probe),
                        externalStorageBytes = fileStore.externalStorageUsageBytes(),
                    )
                }

                // Trigger official PyPI update check on app open if consented and >= 6 hours since last check.
                if (bootstrapManager.shouldRunStartupUpdateCheck()) {
                    runAutomaticCoreSetup()
                }
            }

            // Autonomous self-healing: automatically fix broken/outdated engines silently!
            if (_uiState.value.autoRepairEnabled) {
                runSilentAutoHealIfNeeded(manifest, vaultHash)
            }
        }
    }

    // ---- One-Time Consent, Automatic External Setup & On-Demand Engines ----

    fun acceptSetupConsent() {
        bootstrapManager.setConsentAccepted()
        _uiState.update {
            it.copy(
                consentState = SetupConsentState.ACCEPTED,
                showSetupConsentDialog = false,
            )
        }
        EngineBootstrapWorker.schedulePeriodicUpdateCheck(getApplication())
        runAutomaticCoreSetup()
    }

    fun declineSetupConsent() {
        bootstrapManager.setConsentDeclined()
        _uiState.update {
            it.copy(
                consentState = SetupConsentState.DECLINED,
                showSetupConsentDialog = false,
                lastBannerMessage = "Setup skipped for now. You can run it anytime from Settings → Repair Center.",
                lastBannerIsError = false,
            )
        }
    }

    fun openSetupConsent() {
        _uiState.update {
            it.copy(
                setupPlan = bootstrapManager.buildSetupPlan(it.runtimeProbe),
                showSetupConsentDialog = true,
            )
        }
    }

    fun dismissSetupProgress() {
        _uiState.update { it.copy(setupProgress = null) }
    }

    fun runAutomaticCoreSetup() {
        if (_uiState.value.setupProgress?.isRunning == true) return
        viewModelScope.launch {
            val res = bootstrapManager.runCoreSetup { progress ->
                _uiState.update { it.copy(setupProgress = progress) }
            }
            res.onSuccess { probe ->
                recordSuccessfulHealthCheckIfReady(probe)
                val state = _uiState.value
                val manifest = state.manifest
                val net = state.network
                val refreshed = if (manifest != null && net != null) {
                    diagnosticEngine.runFullScan(
                        manifest = manifest,
                        networkTelemetry = net,
                        expectedVaultChecksum = state.expectedVaultChecksum,
                        runtimeProbe = probe,
                    )
                } else {
                    null
                }
                val updatedRecords = bootstrapManager.listEngineRecords(probe)
                val hasPendingRestart = updatedRecords.any { it.state == EngineInstallState.PENDING_RESTART }
                val latestCheckMs = bootstrapManager.readLastUpdateCheckMs()
                _uiState.update {
                    it.copy(
                        runtimeProbe = probe,
                        runtimeCapabilities = platformDiagnostic.inspectCapabilities(probe),
                        engines = refreshed?.engines ?: it.engines,
                        storage = refreshed?.storage ?: it.storage,
                        summary = refreshed?.summary ?: it.summary,
                        externalEngines = updatedRecords,
                        externalStorageBytes = fileStore.externalStorageUsageBytes(),
                        lastUpdateCheckMs = latestCheckMs,
                        lastBannerMessage = when {
                            hasPendingRestart -> "Engine update downloaded — restart MediaX to activate & verify."
                            probe.isFullEngineReady -> "MediaX setup & update check complete."
                            else -> "Setup finished with warnings — check Diagnostics."
                        },
                        lastBannerIsError = !probe.isFullEngineReady && !hasPendingRestart,
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        setupProgress = SetupProgressState(
                            isRunning = false,
                            isComplete = false,
                            phaseLabel = "Setup failed",
                            verificationStatus = "Failed",
                            installStatus = "Aborted",
                            errorDetail = err.message ?: "Unknown setup error",
                        ),
                        lastBannerMessage = err.message ?: "Automatic setup failed.",
                        lastBannerIsError = true,
                    )
                }
            }
        }
    }

    fun installOptionalEngine(engineId: String) {
        if (_uiState.value.installingOptionalEngineId != null) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    installingOptionalEngineId = engineId,
                    setupProgress = SetupProgressState(
                        isRunning = true,
                        phaseLabel = "Preparing optional engine…",
                        currentComponentName = engineId,
                        progressFraction = 0.05f,
                        verificationStatus = "Pending",
                        installStatus = "Downloading",
                    ),
                )
            }
            val outcome = bootstrapManager.installOptionalEngine(engineId) { dl ->
                val frac = if (dl.totalBytes > 0L) dl.downloadedBytes.toFloat() / dl.totalBytes.toFloat() else 0.5f
                _uiState.update {
                    it.copy(
                        setupProgress = SetupProgressState(
                            isRunning = true,
                            phaseLabel = dl.stage,
                            currentComponentName = engineId,
                            progressFraction = frac.coerceIn(0.05f, 0.98f),
                            speedBytesPerSec = dl.speedBytesPerSec,
                            downloadedBytes = dl.downloadedBytes,
                            totalBytes = dl.totalBytes,
                            verificationStatus = if (dl.stage.contains("Verify", true)) "Verifying SHA-256" else "Pending",
                            installStatus = if (dl.stage.contains("Extract", true)) "Installing" else "Downloading",
                        ),
                    )
                }
            }
            val probe = withContext(Dispatchers.IO) { pythonBridge.probeRuntime() }
            _uiState.update {
                when (outcome) {
                    is EngineInstallOutcome.Installed -> it.copy(
                        installingOptionalEngineId = null,
                        runtimeProbe = probe,
                        runtimeCapabilities = platformDiagnostic.inspectCapabilities(probe),
                        externalEngines = bootstrapManager.listEngineRecords(probe),
                        externalStorageBytes = fileStore.externalStorageUsageBytes(),
                        setupProgress = SetupProgressState(
                            isRunning = false,
                            isComplete = true,
                            phaseLabel = "Installed ${outcome.engineId} ${outcome.version}",
                            progressFraction = 1f,
                            verificationStatus = "SHA-256 Verified",
                            installStatus = "Ready",
                        ),
                        lastBannerMessage = "Installed ${outcome.engineId} ${outcome.version} (SHA-256 verified).",
                        lastBannerIsError = false,
                    )
                    is EngineInstallOutcome.Failed -> it.copy(
                        installingOptionalEngineId = null,
                        runtimeProbe = probe,
                        externalEngines = bootstrapManager.listEngineRecords(probe),
                        setupProgress = SetupProgressState(
                            isRunning = false,
                            isComplete = false,
                            phaseLabel = "Install failed",
                            currentComponentName = engineId,
                            verificationStatus = "Rejected",
                            installStatus = if (outcome.rolledBack) "Rolled back" else "Unchanged",
                            errorDetail = outcome.reason,
                        ),
                        lastBannerMessage = outcome.reason,
                        lastBannerIsError = true,
                    )
                }
            }
        }
    }

    fun runEmbeddedRuntimeSelfTest() {
        if (_uiState.value.isProbingRuntime) return
        viewModelScope.launch {
            _uiState.update { it.copy(isProbingRuntime = true) }
            val probe = withContext(Dispatchers.IO) { pythonBridge.probeRuntime() }
            recordSuccessfulHealthCheckIfReady(probe)
            val state = _uiState.value
            val manifest = state.manifest
            val net = state.network
            val refreshed = if (manifest != null && net != null) {
                diagnosticEngine.runFullScan(
                    manifest = manifest,
                    networkTelemetry = net,
                    expectedVaultChecksum = state.expectedVaultChecksum,
                    runtimeProbe = probe,
                    isRepairing = state.isAutoHealing || state.isRepairRunning,
                )
            } else {
                null
            }
            val pkgOk = probe.packages.count { it.available }
            val pkgTotal = probe.packages.size
            val binOk = probe.binaries.count { it.available }
            val binTotal = probe.binaries.size
            val banner = when {
                !probe.pythonAvailable -> "Embedded Python unavailable: ${probe.initError ?: "init failed"}"
                probe.isFullEngineReady -> "Runtime self-test passed: Python ${probe.pythonVersion}, $pkgOk/$pkgTotal pkgs, $binOk/$binTotal binaries"
                else -> "Partial runtime: $pkgOk/$pkgTotal Python pkgs, $binOk/$binTotal native binaries ready"
            }
            _uiState.update {
                it.copy(
                    isProbingRuntime = false,
                    runtimeProbe = probe,
                    runtimeCapabilities = platformDiagnostic.inspectCapabilities(probe),
                    engines = refreshed?.engines ?: it.engines,
                    storage = refreshed?.storage ?: it.storage,
                    summary = refreshed?.summary ?: it.summary,
                    lastBannerMessage = banner,
                    lastBannerIsError = !probe.pythonAvailable || !probe.isFullEngineReady,
                )
            }
        }
    }

    private suspend fun runSilentAutoHealIfNeeded(manifest: SignedManifest, vaultHash: String) {
        val targets = _uiState.value.engines
            .filter { it.status == HealthStatus.CRITICAL || it.hasUpdate }
            .sortedBy { if (it.id == "python_runtime_pkgs") 0 else 1 }
        if (targets.isEmpty()) return

        _uiState.update { it.copy(isAutoHealing = true) }
        var fixedCount = 0
        targets.forEach { engine ->
            val outcome = orchestrator.repairComponent(
                manifest = manifest,
                componentId = engine.id,
                expectedVaultChecksum = vaultHash,
                simulateTamperedFailure = false,
                enforceLoopGuard = true,
            ) { /* silent autonomous background repair */ }
            if (outcome == RepairOutcome.SUCCESS) fixedCount++
        }

        val net = _uiState.value.network ?: manifestRepo.probeNetwork(TrustedKeyPin.MANIFEST_ENDPOINT_HTTPS)
        val refreshed = diagnosticEngine.runFullScan(
            manifest = manifest,
            networkTelemetry = net,
            expectedVaultChecksum = vaultHash,
            runtimeProbe = _uiState.value.runtimeProbe,
            isRepairing = false,
        )
        _uiState.update {
            it.copy(
                isAutoHealing = false,
                engines = refreshed.engines,
                storage = refreshed.storage,
                summary = refreshed.summary,
                lastBannerMessage = if (fixedCount > 0) {
                    "Auto-healed $fixedCount engine component(s) silently"
                } else {
                    it.lastBannerMessage
                },
                lastBannerIsError = false,
            )
        }
    }

    fun setAutoRepairEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("auto_repair_enabled", enabled).apply()
        _uiState.update { it.copy(autoRepairEnabled = enabled) }
        if (enabled) {
            val manifest = _uiState.value.manifest ?: return
            viewModelScope.launch {
                runSilentAutoHealIfNeeded(manifest, _uiState.value.expectedVaultChecksum)
            }
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString("theme_mode", mode.name).apply()
        _uiState.update { it.copy(themeMode = mode) }
    }

    fun updatePlaylistAudioSettings(transform: (PlaylistAudioSettings) -> PlaylistAudioSettings) {
        val updated = transform(_uiState.value.playlistAudioSettings)
        playlistAudioStore.write(updated)
        _uiState.update { it.copy(playlistAudioSettings = updated) }
    }

    fun openRepairCenter() {
        _uiState.update { it.copy(showRepairCenter = true, selectedEngineId = null) }
    }

    fun closeRepairCenter() {
        _uiState.update { it.copy(showRepairCenter = false, selectedEngineId = null) }
    }

    fun openEngineDetail(engineId: String) {
        _uiState.update { it.copy(selectedEngineId = engineId) }
    }

    fun closeEngineDetail() {
        _uiState.update { it.copy(selectedEngineId = null) }
    }

    fun clearBanner() {
        _uiState.update { it.copy(lastBannerMessage = null, lastBannerIsError = false) }
    }

    // ---- Built-in VLC-Style Player ----

    fun openDownloadedInPlayer(item: DownloadedMediaEntity) {
        val file = File(item.filePath)
        if (!file.exists()) {
            _uiState.update {
                it.copy(
                    lastBannerMessage = "File no longer exists in Vault.",
                    lastBannerIsError = true,
                )
            }
            return
        }
        _uiState.update {
            it.copy(
                activePlayerRequest = PlayerMediaRequest(
                    id = item.id,
                    title = item.title,
                    uri = Uri.fromFile(file),
                    subtitle = "${item.resolution} • ${item.container.uppercase()}",
                    isLocalFile = true,
                ),
            )
        }
    }

    fun previewStreamInPlayer(title: String, format: MediaFormatOption) {
        val url = format.downloadUrl.trim()
        if (url.isBlank()) {
            _uiState.update {
                it.copy(lastBannerMessage = "Stream URL unavailable for preview.", lastBannerIsError = true)
            }
            return
        }
        _uiState.update {
            it.copy(
                activePlayerRequest = PlayerMediaRequest(
                    id = "stream_${format.id}_${url.hashCode()}",
                    title = title,
                    uri = Uri.parse(url),
                    subtitle = "Preview • ${format.resolution} • ${format.container.uppercase()}",
                    isLocalFile = false,
                ),
            )
        }
    }

    fun openLocalUriInPlayer(uri: Uri, title: String) {
        _uiState.update {
            it.copy(
                activePlayerRequest = PlayerMediaRequest(
                    id = "local_${uri.hashCode()}",
                    title = title.ifBlank { "Local Media" },
                    uri = uri,
                    subtitle = "Local file",
                    isLocalFile = true,
                ),
            )
        }
    }

    fun closePlayer() {
        _uiState.update { it.copy(activePlayerRequest = null) }
    }

    // ---- Media Extraction & Resolution Download ----

    fun updateInputUrl(url: String) {
        _uiState.update { it.copy(inputUrl = url) }
    }

    fun extractUrl(overrideUrl: String? = null) {
        val target = (overrideUrl ?: _uiState.value.inputUrl).trim()
        if (target.isBlank()) {
            _uiState.update {
                it.copy(lastBannerMessage = "Paste a media link first.", lastBannerIsError = true)
            }
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    inputUrl = target,
                    selectedFormatId = null,
                    extractionState = ExtractionState.Extracting(
                        url = target,
                        stage = "Inspecting metadata and available resolutions…",
                    ),
                )
            }
            val plSettings = _uiState.value.playlistAudioSettings
            when (val res = extractorService.extract(target, playlistAudioSettings = plSettings)) {
                is MediaExtractorService.ExtractResult.Ok -> {
                    _uiState.update {
                        it.copy(
                            extractionState = ExtractionState.Success(res.media),
                            selectedFormatId = res.media.formats.firstOrNull()?.id,
                            pendingRetryExtractUrl = null,
                        )
                    }
                    if (plSettings.enabled &&
                        res.media.playlistEntries.isNotEmpty() &&
                        plSettings.behavior == PlaylistDownloadBehavior.AUTO_DOWNLOAD
                    ) {
                        startPlaylistAudioDownload(res.media, res.media.playlistEntries)
                    }
                }
                is MediaExtractorService.ExtractResult.EngineBroken -> {
                    // Autonomous self-healing retries transparently when auto-repair is ON!
                    val currentManifest = _uiState.value.manifest
                    if (_uiState.value.autoRepairEnabled && currentManifest != null) {
                        _uiState.update {
                            it.copy(
                                isAutoHealing = true,
                                extractionState = ExtractionState.Extracting(
                                    url = target,
                                    stage = "Auto-repairing ${res.engineId} and retrying…",
                                ),
                            )
                        }
                        val manifest = currentManifest
                        val outcome = orchestrator.repairComponent(
                            manifest = manifest,
                            componentId = res.engineId,
                            expectedVaultChecksum = _uiState.value.expectedVaultChecksum,
                            simulateTamperedFailure = false,
                            enforceLoopGuard = true,
                        ) {}
                        val net = _uiState.value.network ?: manifestRepo.probeNetwork(TrustedKeyPin.MANIFEST_ENDPOINT_HTTPS)
                        val snap = diagnosticEngine.runFullScan(
                            manifest = manifest,
                            networkTelemetry = net,
                            expectedVaultChecksum = _uiState.value.expectedVaultChecksum,
                            runtimeProbe = _uiState.value.runtimeProbe,
                            isRepairing = false,
                        )
                        _uiState.update {
                            it.copy(
                                isAutoHealing = false,
                                engines = snap.engines,
                                storage = snap.storage,
                                summary = snap.summary,
                            )
                        }
                        if (outcome == RepairOutcome.SUCCESS) {
                            when (val retryRes = extractorService.extract(target, playlistAudioSettings = plSettings)) {
                                is MediaExtractorService.ExtractResult.Ok -> {
                                    _uiState.update {
                                        it.copy(
                                            extractionState = ExtractionState.Success(retryRes.media),
                                            selectedFormatId = retryRes.media.formats.firstOrNull()?.id,
                                            lastBannerMessage = "Auto-repaired extractor and resumed extraction",
                                            lastBannerIsError = false,
                                        )
                                    }
                                    if (plSettings.enabled &&
                                        retryRes.media.playlistEntries.isNotEmpty() &&
                                        plSettings.behavior == PlaylistDownloadBehavior.AUTO_DOWNLOAD
                                    ) {
                                        startPlaylistAudioDownload(retryRes.media, retryRes.media.playlistEntries)
                                    }
                                    return@launch
                                }
                                is MediaExtractorService.ExtractResult.Failed -> {
                                    _uiState.update {
                                        it.copy(
                                            extractionState = ExtractionState.Error(
                                                url = target,
                                                title = retryRes.title,
                                                detail = retryRes.detail,
                                                isDrmOrUnsupported = retryRes.isDrmOrUnsupported,
                                                platformReport = retryRes.platformReport,
                                            ),
                                        )
                                    }
                                    return@launch
                                }
                                else -> Unit
                            }
                        }
                    }
                    _uiState.update {
                        it.copy(
                            extractionState = ExtractionState.EngineFault(
                                url = target,
                                engineId = res.engineId,
                                title = res.title,
                                detail = res.detail,
                            ),
                            pendingRetryExtractUrl = target,
                        )
                    }
                }
                is MediaExtractorService.ExtractResult.AccessRestricted -> {
                    val report = res.report
                    http403Repair.persistReportToRoom(dao, report)
                    _uiState.update {
                        it.copy(
                            lastHttpDiagnostic = report,
                            extractionState = ExtractionState.Error(
                                url = target,
                                title = report.restrictionType.label,
                                detail = report.rootCause,
                                isDrmOrUnsupported = false,
                                diagnosticReport = report,
                            ),
                            pendingRetryExtractUrl = target,
                        )
                    }
                }
                is MediaExtractorService.ExtractResult.Failed -> {
                    _uiState.update {
                        it.copy(
                            extractionState = ExtractionState.Error(
                                url = target,
                                title = res.title,
                                detail = res.detail,
                                isDrmOrUnsupported = res.isDrmOrUnsupported,
                                platformReport = res.platformReport,
                            ),
                        )
                    }
                }
            }
        }
    }

    // ---- YouTube HTTP 403 / 429 Self-Repair & Optional Authorized Config ----

    fun importYouTubeCookies(uri: Uri) {
        viewModelScope.launch {
            authStore.importCookiesFromUri(uri)
                .onSuccess { cfg ->
                    _uiState.update {
                        it.copy(
                            youtubeAuthConfig = cfg,
                            lastBannerMessage = "Imported authorized cookies for ${cfg.cookieDomainCount} domain(s) (values redacted).",
                            lastBannerIsError = false,
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            lastBannerMessage = err.message ?: "Could not import cookies file.",
                            lastBannerIsError = true,
                        )
                    }
                }
        }
    }

    fun clearYouTubeCookies() {
        val cfg = authStore.clearCookies()
        _uiState.update {
            it.copy(
                youtubeAuthConfig = cfg,
                lastBannerMessage = "Cleared saved YouTube cookies.",
                lastBannerIsError = false,
            )
        }
    }

    fun savePoTokenProviderUrl(url: String) {
        authStore.savePoTokenProviderUrl(url)
            .onSuccess { cfg ->
                _uiState.update {
                    it.copy(
                        youtubeAuthConfig = cfg,
                        lastBannerMessage = if (cfg.hasPoTokenProvider) {
                            "Saved HTTPS PO Token provider endpoint."
                        } else {
                            "Cleared PO Token provider."
                        },
                        lastBannerIsError = false,
                    )
                }
            }
            .onFailure { err ->
                _uiState.update {
                    it.copy(
                        lastBannerMessage = err.message ?: "Invalid PO Token provider URL.",
                        lastBannerIsError = true,
                    )
                }
            }
    }

    fun clearHttpDiagnostic() {
        _uiState.update { it.copy(lastHttpDiagnostic = null) }
    }

    fun notifyReportCopied() {
        _uiState.update {
            it.copy(lastBannerMessage = "Sanitized diagnostic report copied.", lastBannerIsError = false)
        }
    }

    /**
     * Executes genuine, bounded YouTube HTTP 403/429 self-repair:
     * 1) Updates outdated yt-dlp via the signed ECDSA P-256 + SHA-256 manifest pipeline.
     * 2) Normalizes client headers & applies optional authorized cookies over HTTPS.
     * 3) Refreshes metadata if URL expired or failure occurred during download.
     * 4) Applies exponential backoff (respecting Retry-After on HTTP 429).
     * 5) Never retries an unchanged rejected request.
     * 6) Never marks fixed until a real HTTPS verification probe returns HTTP 200/206.
     */
    fun runHttp403SelfRepair() {
        val state = _uiState.value
        val currentReport = state.lastHttpDiagnostic ?: return
        val manifest = state.manifest
        if (state.isRecoveringHttp403) return

        viewModelScope.launch {
            _uiState.update { it.copy(isRecoveringHttp403 = true) }
            val originalUrl = state.pendingRetryExtractUrl
                ?: state.inputUrl.takeIf { it.isNotBlank() }
                ?: currentReport.sanitizedUrl

            var correction = RecoveryCorrection.NONE
            var updatedReport = currentReport

            // Step A: Update yt-dlp through signed in-app update system if outdated
            if (currentReport.ytDlpOutdated && manifest != null) {
                val outcome = orchestrator.repairComponent(
                    manifest = manifest,
                    componentId = "yt_dlp",
                    expectedVaultChecksum = state.expectedVaultChecksum,
                    simulateTamperedFailure = false,
                ) {}
                if (outcome == RepairOutcome.SUCCESS) {
                    correction = RecoveryCorrection.UPDATED_YTDLP
                    val net = state.network ?: manifestRepo.probeNetwork(TrustedKeyPin.MANIFEST_ENDPOINT_HTTPS)
                    val snap = diagnosticEngine.runFullScan(
                        manifest = manifest,
                        networkTelemetry = net,
                        expectedVaultChecksum = state.expectedVaultChecksum,
                        runtimeProbe = state.runtimeProbe,
                        isRepairing = false,
                    )
                    _uiState.update {
                        it.copy(
                            engines = snap.engines,
                            storage = snap.storage,
                            summary = snap.summary,
                        )
                    }
                }
            }

            // Step B: Normalize headers (and optional user-supplied authorized cookies)
            val normalizedHeaders = http403Repair.normalizedClientHeaders(
                existing = mapOf("User-Agent" to YouTube403SelfRepair.DEFAULT_CLIENT_UA),
                targetUrl = originalUrl,
            )
            if (correction == RecoveryCorrection.NONE && currentReport.headerIssues.isNotEmpty()) {
                correction = RecoveryCorrection.NORMALIZED_HEADERS
            }
            if (correction == RecoveryCorrection.NONE && state.youtubeAuthConfig.hasCookies) {
                correction = RecoveryCorrection.APPLIED_USER_COOKIES
            }
            if (correction == RecoveryCorrection.NONE &&
                (currentReport.urlExpired || currentReport.stage == FailureStage.MEDIA_DOWNLOAD)
            ) {
                correction = RecoveryCorrection.REFRESHED_METADATA
            }

            // Rule 10 & 11: NEVER retry an unchanged rejected request
            if (!http403Repair.canRetryMeaningfully(correction, currentReport.retryAttempt)) {
                updatedReport = currentReport.copy(
                    verifiedWorking = false,
                    correctionApplied = RecoveryCorrection.NONE,
                    recommendedAction = if (currentReport.retryAttempt >= YouTube403SelfRepair.MAX_MEANINGFUL_RETRIES) {
                        "Reached retry limit (${YouTube403SelfRepair.MAX_MEANINGFUL_RETRIES}). Review the sanitized report before making further requests."
                    } else {
                        "No meaningful in-app correction available. Supply optional authorized cookies / legitimate PO Token provider in Settings, or wait for rate limit recovery."
                    },
                )
                http403Repair.persistReportToRoom(dao, updatedReport)
                _uiState.update {
                    it.copy(
                        isRecoveringHttp403 = false,
                        lastHttpDiagnostic = updatedReport,
                        lastBannerMessage = "Cannot auto-fix HTTP ${currentReport.httpStatusCode ?: 403} without a new valid correction.",
                        lastBannerIsError = true,
                    )
                }
                return@launch
            }

            // Exponential backoff (honors server Retry-After on HTTP 429)
            val waitMs = http403Repair.computeBackoffDelayMs(currentReport.retryAttempt, currentReport.retryAfterSec)
            delay(waitMs)

            // Step C: Real metadata refresh + real HTTPS verification probe
            val (probeStatus, probeOk) = withContext(Dispatchers.IO) {
                http403Repair.verifyUrlAccessible(originalUrl, normalizedHeaders)
            }

            val nextAttempt = currentReport.retryAttempt + 1
            if (probeOk) {
                val (ytVer, ytOut, extVer) = http403Repair.readActiveVersions(manifest)
                val verified = currentReport.copy(
                    httpStatusCode = probeStatus,
                    ytDlpVersion = ytVer,
                    ytDlpOutdated = ytOut,
                    extractorVersion = extVer,
                    urlExpired = false,
                    headerIssues = emptyList(),
                    retryAttempt = nextAttempt,
                    correctionApplied = correction,
                    verifiedWorking = true,
                    recommendedAction = "Real HTTPS verification probe succeeded (HTTP $probeStatus). You can extract or download now.",
                )
                http403Repair.persistReportToRoom(dao, verified)
                _uiState.update {
                    it.copy(
                        isRecoveringHttp403 = false,
                        lastHttpDiagnostic = verified,
                        lastBannerMessage = "Verified access fixed (HTTP $probeStatus) after ${correction.label}.",
                        lastBannerIsError = false,
                    )
                }
                // Refresh metadata cleanly once access is actually verified
                if (originalUrl.startsWith("http://") || originalUrl.startsWith("https://")) {
                    extractUrl(originalUrl)
                }
            } else {
                val reDiagnosed = http403Repair.diagnose(
                    stage = currentReport.stage,
                    failingUrl = originalUrl,
                    httpStatusCode = probeStatus ?: currentReport.httpStatusCode,
                    requestHeaders = normalizedHeaders,
                    manifest = manifest,
                    retryAttempt = nextAttempt,
                    correctionApplied = correction,
                ).copy(verifiedWorking = false)
                http403Repair.persistReportToRoom(dao, reDiagnosed)
                _uiState.update {
                    it.copy(
                        isRecoveringHttp403 = false,
                        lastHttpDiagnostic = reDiagnosed,
                        lastBannerMessage = "Still blocked (HTTP ${reDiagnosed.httpStatusCode ?: "error"}). Diagnostic report updated.",
                        lastBannerIsError = true,
                    )
                }
            }
        }
    }

    fun selectFormat(formatId: String) {
        _uiState.update { it.copy(selectedFormatId = formatId) }
    }

    fun repairEngineAndRetryExtract(engineId: String, urlToRetry: String) {
        _uiState.update { it.copy(pendingRetryExtractUrl = urlToRetry) }
        requestRepair(engineId)
    }

    fun startDownloadSelected() {
        val state = _uiState.value
        val success = state.extractionState as? ExtractionState.Success ?: return
        val format = success.media.formats.firstOrNull { it.id == state.selectedFormatId }
            ?: success.media.formats.firstOrNull()
            ?: return

        if (state.activeDownload?.status == DownloadTaskStatus.DOWNLOADING ||
            state.activeDownload?.status == DownloadTaskStatus.TRANSCODING ||
            state.activeDownload?.status == DownloadTaskStatus.SAVING
        ) {
            _uiState.update {
                it.copy(lastBannerMessage = "A download is already in progress.", lastBannerIsError = true)
            }
            return
        }

        val taskId = UUID.randomUUID().toString()
        downloadJob = viewModelScope.launch {
            val appCtx = getApplication<Application>()
            MediaDownloadForegroundService.startOrUpdate(
                context = appCtx,
                title = success.media.title,
                text = "Preparing ${format.resolution}…",
                progress = -1,
            )
            try {
                var lastNotifMs = 0L
                val finalState = downloadManager.downloadFormat(
                    taskId = taskId,
                    mediaTitle = success.media.title,
                    format = format,
                    manifest = state.manifest,
                ) { progressState ->
                    _uiState.update { it.copy(activeDownload = progressState) }
                    val now = System.currentTimeMillis()
                    if (now - lastNotifMs >= 450L) {
                        lastNotifMs = now
                        val pct = progressState.progress?.let { (it * 100f).toInt().coerceIn(0, 100) } ?: -1
                        MediaDownloadForegroundService.startOrUpdate(
                            context = appCtx,
                            title = success.media.title,
                            text = progressState.stageNote ?: if (pct >= 0) "$pct% downloaded" else "Downloading…",
                            progress = pct,
                        )
                    }
                }

                if (finalState.status == DownloadTaskStatus.COMPLETED && finalState.savedFilePath != null) {
                    val entity = DownloadedMediaEntity(
                        id = taskId,
                        title = success.media.title,
                        sourceUrl = success.media.sourceUrl,
                        resolution = format.resolution,
                        formatLabel = format.label,
                        container = format.container,
                        filePath = finalState.savedFilePath,
                        sizeBytes = finalState.totalBytes ?: finalState.bytesDownloaded,
                        sha256Hash = finalState.savedSha256.orEmpty(),
                        thumbnailUrl = success.media.thumbnailUrl,
                        exportedToPublic = false,
                        downloadedAt = System.currentTimeMillis(),
                    )
                    dao.upsertDownloadedMedia(entity)
                    val newVaultHash = fileStore.computeVaultChecksum().second
                    _uiState.update {
                        it.copy(
                            expectedVaultChecksum = newVaultHash,
                            lastBannerMessage = "Downloaded ${format.resolution} (${format.container}). Ready to play.",
                            lastBannerIsError = false,
                        )
                    }
                    refreshStorageOnly()
                    // Non-blocking additive hook: never fails or slows the original download.
                    runCatching {
                        ArchiveScheduler.enqueueAutoArchiveIfEligible(
                            context = appCtx,
                            sourceUrl = success.media.sourceUrl,
                            title = success.media.title,
                            sourceVideoPath = finalState.savedFilePath,
                            thumbnailUrl = success.media.thumbnailUrl,
                            durationMs = success.media.durationMs,
                            extractedChannelId = success.media.channelId,
                            extractedChannelName = success.media.channelName,
                            extractedVideoId = success.media.videoId,
                        )
                    }
                } else if (finalState.status == DownloadTaskStatus.FAILED) {
                    val diag = finalState.diagnosticReport
                    if (diag != null) {
                        http403Repair.persistReportToRoom(dao, diag)
                    }
                    _uiState.update {
                        it.copy(
                            lastHttpDiagnostic = diag ?: it.lastHttpDiagnostic,
                            pendingRetryExtractUrl = if (diag != null) success.media.sourceUrl else it.pendingRetryExtractUrl,
                            lastBannerMessage = if (diag != null) {
                                "${diag.restrictionType.label} during Media Download. See diagnostic report."
                            } else {
                                "Download failed: ${finalState.errorMessage}"
                            },
                            lastBannerIsError = true,
                        )
                    }
                }
            } catch (_: CancellationException) {
                _uiState.update { it.copy(lastBannerMessage = "Download cancelled.", lastBannerIsError = false) }
            } finally {
                MediaDownloadForegroundService.stop(appCtx)
            }
        }
    }

    fun cancelActiveDownload() {
        pythonBridge.requestDownloadCancel()
        downloadJob?.cancel()
        downloadJob = null
    }

    fun dismissActiveDownload() {
        _uiState.update { it.copy(activeDownload = null) }
    }

    fun startPlaylistAudioDownload(media: ExtractedMedia, tracks: List<PlaylistTrackItem>) {
        val state = _uiState.value
        if (state.activeDownload?.status == DownloadTaskStatus.DOWNLOADING ||
            state.activeDownload?.status == DownloadTaskStatus.TRANSCODING ||
            state.activeDownload?.status == DownloadTaskStatus.SAVING
        ) {
            _uiState.update {
                it.copy(lastBannerMessage = "A download is already in progress.", lastBannerIsError = true)
            }
            return
        }

        val settings = state.playlistAudioSettings
        val queue = if (settings.maxItems.limit > 0) tracks.take(settings.maxItems.limit) else tracks
        if (queue.isEmpty()) {
            _uiState.update {
                it.copy(lastBannerMessage = "No playlist tracks selected.", lastBannerIsError = true)
            }
            return
        }

        val playlistTitle = media.playlistTitle?.takeIf { it.isNotBlank() } ?: media.title.ifBlank { "YouTube Playlist" }
        val total = queue.size

        downloadJob = viewModelScope.launch {
            val appCtx = getApplication<Application>()
            MediaDownloadForegroundService.startOrUpdate(
                context = appCtx,
                title = playlistTitle,
                text = "Preparing $total audio tracks (${settings.format.label})…",
                progress = 0,
            )

            val existingItems = downloadedMedia.value.filter { File(it.filePath).exists() }
            val existingUrls = existingItems.mapTo(mutableSetOf()) { it.sourceUrl.trim() }
            val existingVideoIds = existingItems.mapNotNullTo(mutableSetOf()) { extractYouTubeVideoId(it.sourceUrl) }

            var completed = 0
            var skipped = 0
            var failed = 0
            var totalSavedBytes = 0L
            var lastError: String? = null
            val batchId = "playlist_${UUID.randomUUID()}"

            try {
                var lastNotifMs = 0L
                for ((idx, track) in queue.withIndex()) {
                    val position = idx + 1
                    val trackVideoId = track.id.takeIf { it.length in 8..16 } ?: extractYouTubeVideoId(track.url)
                    val alreadyExists = settings.skipExisting && (
                        existingUrls.contains(track.url.trim()) ||
                            (trackVideoId != null && existingVideoIds.contains(trackVideoId))
                        )
                    if (alreadyExists) {
                        skipped++
                        val skipState = ActiveDownloadState(
                            taskId = batchId,
                            title = playlistTitle,
                            formatLabel = "${settings.format.label} Audio",
                            resolution = if (settings.format.supportsBitrate) settings.quality.displayLabel else "Audio Only",
                            sourceUrl = track.url,
                            status = DownloadTaskStatus.DOWNLOADING,
                            bytesDownloaded = totalSavedBytes,
                            totalBytes = null,
                            progress = position.toFloat() / total.toFloat(),
                            stageNote = "Skipped existing ($position/$total): ${track.title}",
                            batchCurrentIndex = position,
                            batchTotalCount = total,
                            batchCompletedCount = completed,
                            batchSkippedCount = skipped,
                            batchFailedCount = failed,
                        )
                        _uiState.update { it.copy(activeDownload = skipState) }
                        MediaDownloadForegroundService.startOrUpdate(
                            context = appCtx,
                            title = playlistTitle,
                            text = "Track $position/$total • Skipped existing ($skipped)",
                            progress = ((position * 100f) / total).toInt().coerceIn(0, 100),
                        )
                        continue
                    }

                    val trackTaskId = UUID.randomUUID().toString()
                    val (trackState, resolvedContainer) = downloadManager.downloadPlaylistAudioTrack(
                        taskId = trackTaskId,
                        track = track,
                        playlistTitle = playlistTitle,
                        settings = settings,
                        trackPosition = position,
                        trackTotal = total,
                        completedSoFar = completed,
                        skippedSoFar = skipped,
                        failedSoFar = failed,
                    ) { progressState ->
                        _uiState.update { it.copy(activeDownload = progressState) }
                        val now = System.currentTimeMillis()
                        if (now - lastNotifMs >= 450L) {
                            lastNotifMs = now
                            val trackPct = progressState.progress?.coerceIn(0f, 1f) ?: 0f
                            val overallPct = (((idx + trackPct) / total.toFloat()) * 100f).toInt().coerceIn(0, 100)
                            MediaDownloadForegroundService.startOrUpdate(
                                context = appCtx,
                                title = "$playlistTitle ($position/$total)",
                                text = "${track.title} • ${progressState.stageNote ?: settings.format.label}",
                                progress = overallPct,
                            )
                        }
                    }

                    if (trackState.status == DownloadTaskStatus.COMPLETED && trackState.savedFilePath != null) {
                        val sizeBytes = trackState.totalBytes ?: trackState.bytesDownloaded
                        totalSavedBytes += sizeBytes
                        val qualityLabel = if (settings.format.supportsBitrate) settings.quality.displayLabel else "Audio Only"
                        val entity = DownloadedMediaEntity(
                            id = trackTaskId,
                            title = track.title,
                            sourceUrl = track.url,
                            resolution = qualityLabel,
                            formatLabel = "${settings.format.label} Audio",
                            container = resolvedContainer.uppercase(),
                            filePath = trackState.savedFilePath,
                            sizeBytes = sizeBytes,
                            sha256Hash = trackState.savedSha256.orEmpty(),
                            thumbnailUrl = track.thumbnailUrl ?: media.thumbnailUrl,
                            exportedToPublic = false,
                            downloadedAt = System.currentTimeMillis(),
                        )
                        dao.upsertDownloadedMedia(entity)
                        existingUrls.add(track.url.trim())
                        if (trackVideoId != null) existingVideoIds.add(trackVideoId)
                        completed++
                    } else if (trackState.status == DownloadTaskStatus.FAILED) {
                        failed++
                        lastError = trackState.errorMessage ?: "Track $position failed"
                    }
                }

                val newVaultHash = fileStore.computeVaultChecksum().second
                val summaryParts = buildList {
                    if (completed > 0) add("$completed saved")
                    if (skipped > 0) add("$skipped skipped")
                    if (failed > 0) add("$failed failed")
                }.joinToString(", ").ifBlank { "No tracks downloaded" }

                val finalStatus = if (completed == 0 && skipped == 0 && failed > 0) {
                    DownloadTaskStatus.FAILED
                } else {
                    DownloadTaskStatus.COMPLETED
                }

                _uiState.update {
                    it.copy(
                        expectedVaultChecksum = newVaultHash,
                        activeDownload = ActiveDownloadState(
                            taskId = batchId,
                            title = playlistTitle,
                            formatLabel = "${settings.format.label} Playlist Audio",
                            resolution = if (settings.format.supportsBitrate) settings.quality.displayLabel else "Audio Only",
                            sourceUrl = media.sourceUrl,
                            status = finalStatus,
                            bytesDownloaded = totalSavedBytes,
                            totalBytes = totalSavedBytes.takeIf { b -> b > 0L },
                            progress = 1f,
                            stageNote = "Done • $summaryParts",
                            errorMessage = if (finalStatus == DownloadTaskStatus.FAILED) lastError else null,
                            batchCurrentIndex = total,
                            batchTotalCount = total,
                            batchCompletedCount = completed,
                            batchSkippedCount = skipped,
                            batchFailedCount = failed,
                        ),
                        lastBannerMessage = "Playlist audio finished: $summaryParts.",
                        lastBannerIsError = finalStatus == DownloadTaskStatus.FAILED,
                    )
                }
                refreshStorageOnly()
            } catch (_: CancellationException) {
                val newVaultHash = fileStore.computeVaultChecksum().second
                _uiState.update {
                    it.copy(
                        expectedVaultChecksum = newVaultHash,
                        activeDownload = ActiveDownloadState(
                            taskId = batchId,
                            title = playlistTitle,
                            formatLabel = "${settings.format.label} Playlist Audio",
                            resolution = if (settings.format.supportsBitrate) settings.quality.displayLabel else "Audio Only",
                            sourceUrl = media.sourceUrl,
                            status = DownloadTaskStatus.CANCELLED,
                            bytesDownloaded = totalSavedBytes,
                            totalBytes = null,
                            progress = null,
                            stageNote = "Cancelled • $completed saved, $skipped skipped",
                            batchCurrentIndex = (completed + skipped + failed).coerceAtMost(total),
                            batchTotalCount = total,
                            batchCompletedCount = completed,
                            batchSkippedCount = skipped,
                            batchFailedCount = failed,
                        ),
                        lastBannerMessage = "Playlist download cancelled ($completed saved).",
                        lastBannerIsError = false,
                    )
                }
                refreshStorageOnly()
            } finally {
                MediaDownloadForegroundService.stop(appCtx)
            }
        }
    }

    private fun extractYouTubeVideoId(url: String): String? {
        val trimmed = url.trim()
        val uri = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return null
        val host = uri.host?.lowercase().orEmpty()
        if (host.contains("youtu.be")) {
            return uri.pathSegments.firstOrNull()?.takeIf { it.length in 8..16 }
        }
        if (host.contains("youtube.com")) {
            uri.getQueryParameter("v")?.takeIf { it.length in 8..16 }?.let { return it }
            val segs = uri.pathSegments
            if (segs.size >= 2 && (segs[0] == "shorts" || segs[0] == "embed" || segs[0] == "live")) {
                return segs[1].takeIf { it.length in 8..16 }
            }
        }
        return null
    }

    fun exportMediaToDeviceDownloads(item: DownloadedMediaEntity) {
        viewModelScope.launch {
            val mime = MediaMimeHelper.mimeForContainer(item.container)
            val ext = item.container.lowercase()
            val isAudio = ext in setOf("mp3", "m4a", "opus", "flac", "aac", "ogg", "wav")
            val safeExportBase = MediaDownloadManager.truncateUtf8Bytes(
                MediaDownloadManager.sanitizeFilename(item.title),
                maxBytes = 100,
            ).ifBlank { if (isAudio) "mediax_audio" else "mediax_video" }
            val displayName = if (isAudio) {
                "$safeExportBase.$ext"
            } else {
                "${safeExportBase}_${item.resolution.replace("×", "x")}.$ext"
            }
            val parentSubfolder = runCatching {
                val parent = File(item.filePath).parentFile
                val vaultCanonical = fileStore.vaultDir.canonicalPath
                if (parent != null && parent.canonicalPath != vaultCanonical && parent.canonicalPath.startsWith(vaultCanonical)) {
                    parent.name
                } else null
            }.getOrNull()
            val result = downloadManager.exportToDeviceDownloads(
                filePath = item.filePath,
                displayName = displayName,
                mimeType = mime,
                relativeSubfolder = parentSubfolder,
            )
            result.onSuccess { msg ->
                dao.markMediaExported(item.id)
                _uiState.update { it.copy(lastBannerMessage = msg, lastBannerIsError = false) }
            }.onFailure { err ->
                _uiState.update { it.copy(lastBannerMessage = "Export failed: ${err.message}", lastBannerIsError = true) }
            }
        }
    }

    fun deleteDownloadedItem(item: DownloadedMediaEntity) {
        viewModelScope.launch {
            downloadManager.deleteVaultFile(item.filePath)
            dao.deleteDownloadedMedia(item.id)
            val newVaultHash = fileStore.computeVaultChecksum().second
            _uiState.update {
                it.copy(
                    expectedVaultChecksum = newVaultHash,
                    lastBannerMessage = "Removed ${item.title}.",
                    lastBannerIsError = false,
                )
            }
            refreshStorageOnly()
        }
    }

    private fun refreshStorageOnly() {
        val storage = fileStore.storageTelemetry(_uiState.value.expectedVaultChecksum)
        _uiState.update { it.copy(storage = storage) }
    }

    // ---- Manual Diagnostics, Repair & Rollback (inside Settings -> Repair Center) ----

    fun scanSystem(showToast: Boolean = true) {
        val state = _uiState.value
        val manifest = state.manifest ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isScanning = true) }
            val net = manifestRepo.probeNetwork(TrustedKeyPin.MANIFEST_ENDPOINT_HTTPS)
            recordUpdateCheckTimestamp(net.checkedAtEpochMs)
            val probe = withContext(Dispatchers.IO) { pythonBridge.probeRuntime() }
            recordSuccessfulHealthCheckIfReady(probe)
            val snapshot = diagnosticEngine.runFullScan(
                manifest = manifest,
                networkTelemetry = net,
                expectedVaultChecksum = state.expectedVaultChecksum,
                runtimeProbe = probe,
                isRepairing = state.isAutoHealing || state.isRepairRunning,
                isInstalling = state.setupProgress?.isRunning == true || state.installingOptionalEngineId != null,
                consentPending = state.consentState == SetupConsentState.NOT_ASKED,
            )
            val bannerMsg = if (showToast) {
                when (snapshot.summary.overallHealthLevel) {
                    RuntimeHealthLevel.HEALTHY -> "All engines healthy"
                    RuntimeHealthLevel.REPAIRING -> "Engines repairing…"
                    RuntimeHealthLevel.INSTALLING -> "Installing external engine components…"
                    RuntimeHealthLevel.PENDING -> "Setup pending — approve download in Diagnostics"
                    RuntimeHealthLevel.DEGRADED -> {
                        if (snapshot.summary.autoRepairableCount > 0) {
                            "${snapshot.summary.autoRepairableCount} issue(s) need attention"
                        } else {
                            "Runtime degraded — check Diagnostics"
                        }
                    }
                    RuntimeHealthLevel.UNHEALTHY -> {
                        val missing = snapshot.summary.criticalRuntimeMissingCount
                        if (missing > 0) "$missing critical runtime component(s) unavailable" else "System unhealthy — check Diagnostics"
                    }
                }
            } else {
                state.lastBannerMessage
            }
            _uiState.update {
                it.copy(
                    isScanning = false,
                    network = net,
                    runtimeProbe = probe,
                    engines = snapshot.engines,
                    storage = snapshot.storage,
                    summary = snapshot.summary,
                    runtimeCapabilities = platformDiagnostic.inspectCapabilities(probe),
                    lastBannerMessage = bannerMsg,
                    lastBannerIsError = showToast && snapshot.summary.overallHealthLevel == RuntimeHealthLevel.UNHEALTHY,
                )
            }
        }
    }

    fun runNetworkProbe() {
        val state = _uiState.value
        val manifest = state.manifest ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isProbingNetwork = true) }
            val net = manifestRepo.probeNetwork(TrustedKeyPin.MANIFEST_ENDPOINT_HTTPS)
            recordUpdateCheckTimestamp(net.checkedAtEpochMs)
            val snapshot = diagnosticEngine.runFullScan(
                manifest = manifest,
                networkTelemetry = net,
                expectedVaultChecksum = state.expectedVaultChecksum,
                runtimeProbe = state.runtimeProbe,
                isRepairing = state.isAutoHealing || state.isRepairRunning,
            )
            _uiState.update {
                it.copy(
                    isProbingNetwork = false,
                    network = net,
                    engines = snapshot.engines,
                    storage = snapshot.storage,
                    summary = snapshot.summary,
                    lastBannerMessage = if (net.tlsReachable) "HTTPS reachable (${net.latencyMs}ms)" else "Using verified offline recovery vault",
                    lastBannerIsError = false,
                )
            }
        }
    }

    fun requestRepair(componentId: String) {
        val state = _uiState.value
        val engine = state.engines.firstOrNull { it.id == componentId } ?: return
        val warning = "Current version (${engine.activeVersion ?: "none"}) is preserved as a rollback snapshot. Your downloads and data remain safe."
        _uiState.update {
            it.copy(
                pendingConfirmation = PendingConfirmation(
                    title = if (engine.status == HealthStatus.CRITICAL) "Repair ${engine.name}" else "Update ${engine.name}",
                    summary = engine.statusReason,
                    targetComponentIds = listOf(engine.id),
                    targetVersion = engine.latestVersion,
                    totalSizeBytes = engine.packageSizeBytes,
                    updateType = engine.updateType,
                    abi = engine.abi,
                    warningNote = warning,
                ),
            )
        }
    }

    fun requestRepairAll() {
        val state = _uiState.value
        val targets = state.engines
            .filter { it.status == HealthStatus.CRITICAL || it.hasUpdate }
            .sortedBy { if (it.id == "python_runtime_pkgs") 0 else 1 }
        if (targets.isEmpty()) {
            _uiState.update { it.copy(lastBannerMessage = "All engines are already healthy.", lastBannerIsError = false) }
            return
        }
        _uiState.update {
            it.copy(
                pendingConfirmation = PendingConfirmation(
                    title = "Repair ${targets.size} component(s)",
                    summary = targets.joinToString(", ") { "${it.name} → ${it.latestVersion}" },
                    targetComponentIds = targets.map { it.id },
                    isRepairAll = true,
                    totalSizeBytes = targets.sumOf { it.packageSizeBytes },
                    updateType = "ATOMIC BATCH",
                    abi = "universal",
                    warningNote = "Every package is verified (SHA-256 + ECDSA P-256), tested before activation, and backed up for rollback. Downloads stay safe.",
                ),
            )
        }
    }

    fun requestRollback(componentId: String) {
        val state = _uiState.value
        val engine = state.engines.firstOrNull { it.id == componentId } ?: return
        val prevVer = engine.previousVersion
        if (prevVer == null) {
            _uiState.update { it.copy(lastBannerMessage = "No previous snapshot saved for ${engine.name}.", lastBannerIsError = true) }
            return
        }
        _uiState.update {
            it.copy(
                pendingConfirmation = PendingConfirmation(
                    title = "Roll back ${engine.name}",
                    summary = "Restore previous working version $prevVer (replacing ${engine.activeVersion ?: "active"}).",
                    targetComponentIds = listOf(engine.id),
                    isRollback = true,
                    targetVersion = prevVer,
                    deliverySource = "Local previous snapshot",
                    warningNote = "Your downloaded media and settings are preserved.",
                ),
            )
        }
    }

    fun dismissConfirmation() {
        _uiState.update { it.copy(pendingConfirmation = null) }
    }

    fun confirmPendingAction() {
        val state = _uiState.value
        val confirmation = state.pendingConfirmation ?: return
        val manifest = state.manifest ?: return
        _uiState.update { it.copy(pendingConfirmation = null) }

        if (confirmation.isRollback) {
            viewModelScope.launch {
                val id = confirmation.targetComponentIds.first()
                val outcome = orchestrator.rollbackComponent(manifest, id, state.expectedVaultChecksum)
                val net = state.network ?: manifestRepo.probeNetwork(TrustedKeyPin.MANIFEST_ENDPOINT_HTTPS)
                val snapshot = diagnosticEngine.runFullScan(
                    manifest = manifest,
                    networkTelemetry = net,
                    expectedVaultChecksum = state.expectedVaultChecksum,
                    runtimeProbe = state.runtimeProbe,
                    isRepairing = false,
                )
                _uiState.update {
                    it.copy(
                        engines = snapshot.engines,
                        storage = snapshot.storage,
                        summary = snapshot.summary,
                        lastBannerMessage = if (outcome == RepairOutcome.SUCCESS) {
                            "Rolled back to ${confirmation.targetVersion}"
                        } else {
                            "Rollback unavailable"
                        },
                        lastBannerIsError = outcome != RepairOutcome.SUCCESS,
                    )
                }
            }
        } else {
            executeRepairs(manifest, confirmation.targetComponentIds, simulateTampered = false)
        }
    }

    fun runTamperedSignatureSelfTest() {
        val manifest = _uiState.value.manifest ?: return
        executeRepairs(manifest, listOf("extractor_modules"), simulateTampered = true)
    }

    private fun executeRepairs(
        manifest: SignedManifest,
        ids: List<String>,
        simulateTampered: Boolean,
    ) {
        viewModelScope.launch {
            val state = _uiState.value
            var succeeded = 0
            var blocked = 0
            val retryUrl = state.pendingRetryExtractUrl

            _uiState.update { it.copy(isRepairRunning = true) }

            ids.forEachIndexed { idx, componentId ->
                val name = state.engines.firstOrNull { it.id == componentId }?.name ?: componentId
                _uiState.update {
                    it.copy(
                        activeRepairTitle = if (simulateTampered) {
                            "Tampered package test"
                        } else if (ids.size > 1) {
                            "Repairing (${idx + 1}/${ids.size}) • $name"
                        } else {
                            "Repairing $name"
                        },
                    )
                }
                val outcome = orchestrator.repairComponent(
                    manifest = manifest,
                    componentId = componentId,
                    expectedVaultChecksum = state.expectedVaultChecksum,
                    simulateTamperedFailure = simulateTampered,
                ) { steps ->
                    _uiState.update { it.copy(repairSteps = steps) }
                }
                if (outcome == RepairOutcome.SUCCESS) succeeded++ else blocked++
            }

            val net = state.network ?: manifestRepo.probeNetwork(TrustedKeyPin.MANIFEST_ENDPOINT_HTTPS)
            val snapshot = diagnosticEngine.runFullScan(
                manifest = manifest,
                networkTelemetry = net,
                expectedVaultChecksum = state.expectedVaultChecksum,
                runtimeProbe = state.runtimeProbe,
                isRepairing = false,
            )

            _uiState.update {
                it.copy(
                    isRepairRunning = false,
                    activeRepairTitle = null,
                    repairSteps = emptyList(),
                    engines = snapshot.engines,
                    storage = snapshot.storage,
                    summary = snapshot.summary,
                    pendingRetryExtractUrl = null,
                    lastBannerMessage = when {
                        simulateTampered && blocked == 0 && succeeded > 0 ->
                            "Tampered artifact quarantined; fresh verified package passed all 8 stages."
                        simulateTampered ->
                            "Tampered package blocked — working engine preserved."
                        blocked == 0 -> "Verified and repaired $succeeded component(s)."
                        else -> "Repaired $succeeded; $blocked rolled back safely."
                    },
                    lastBannerIsError = blocked > 0 && !simulateTampered,
                )
            }

            if (!simulateTampered && blocked == 0 && retryUrl != null && ids.contains("extractor_modules")) {
                extractUrl(retryUrl)
            }
        }
    }

    fun injectSandboxFault(type: String) {
        val manifest = _uiState.value.manifest ?: return
        viewModelScope.launch {
            val msg = when (type) {
                "corrupt_extractor" -> diagnosticEngine.injectCorruptExtractor()
                "missing_python" -> diagnosticEngine.injectMissingPythonModule()
                "ffmpeg_fault" -> diagnosticEngine.injectFfmpegProfileFault()
                "downgrade_python" -> diagnosticEngine.injectDependencyDowngrade(manifest)
                else -> "Test fault injected"
            }
            val net = _uiState.value.network ?: manifestRepo.probeNetwork(TrustedKeyPin.MANIFEST_ENDPOINT_HTTPS)
            val snapshot = diagnosticEngine.runFullScan(
                manifest = manifest,
                networkTelemetry = net,
                expectedVaultChecksum = _uiState.value.expectedVaultChecksum,
                runtimeProbe = _uiState.value.runtimeProbe,
                isRepairing = false,
            )
            _uiState.update {
                it.copy(
                    engines = snapshot.engines,
                    storage = snapshot.storage,
                    summary = snapshot.summary,
                    lastBannerMessage = msg,
                    lastBannerIsError = false,
                )
            }
        }
    }

    fun clearHistoryLog() {
        viewModelScope.launch {
            dao.clearHistory()
            _uiState.update { it.copy(lastBannerMessage = "Repair history cleared.", lastBannerIsError = false) }
        }
    }

    fun openAppSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun isRepairableReport(report: DiagnosticReportEntity): Boolean {
        return report.repairability == Repairability.AUTO_REPAIRABLE.name ||
            report.repairability == Repairability.CONFIRMATION_REQUIRED.name
    }

    // ---- Physical Android Device Validation Suite ----

    fun openDeviceValidation() {
        _uiState.update { it.copy(showDeviceValidation = true) }
    }

    fun closeDeviceValidation() {
        _uiState.update { it.copy(showDeviceValidation = false) }
    }

    fun updateValidationTestUrl(url: String) {
        _uiState.update { it.copy(deviceValidation = it.deviceValidation.copy(testMediaUrl = url)) }
    }

    fun setValidationUseForegroundService(enabled: Boolean) {
        _uiState.update { it.copy(deviceValidation = it.deviceValidation.copy(useForegroundService = enabled)) }
    }

    fun runFullDeviceValidation() {
        if (_uiState.value.deviceValidation.isRunningFullValidation) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    deviceValidation = it.deviceValidation.copy(
                        isRunningFullValidation = true,
                        statusBanner = "Executing real runtime & native binary probes…",
                    ),
                )
            }
            val outcome = validationRunner.runFullDeviceValidation()
            val lastHealthy = if (outcome.allCorePassed) {
                System.currentTimeMillis()
            } else {
                _uiState.value.lastSuccessfulHealthCheckMs
            }
            _uiState.update { state ->
                state.copy(
                    runtimeProbe = outcome.probe,
                    runtimeCapabilities = platformDiagnostic.inspectCapabilities(outcome.probe),
                    externalEngines = bootstrapManager.listEngineRecords(outcome.probe),
                    externalStorageBytes = fileStore.externalStorageUsageBytes(),
                    lastSuccessfulHealthCheckMs = lastHealthy,
                    deviceValidation = state.deviceValidation.copy(
                        isRunningFullValidation = false,
                        checks = outcome.checks,
                        lastValidationRunMs = System.currentTimeMillis(),
                        statusBanner = if (outcome.allCorePassed) {
                            "Full validation passed (${outcome.checks.count { c -> c.status == ValidationStatus.PASS }}/${outcome.checks.size})."
                        } else {
                            "Validation finished with FAIL item(s) — check matrix above."
                        },
                    ),
                )
            }
        }
    }

    fun runManualEngineUpdateCheck() {
        if (_uiState.value.deviceValidation.isCheckingUpdates) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    deviceValidation = it.deviceValidation.copy(
                        isCheckingUpdates = true,
                        statusBanner = "Checking official PyPI/GitHub upstream releases…",
                    ),
                )
            }
            val rows = validationRunner.runManualUpdateCheck(_uiState.value.runtimeProbe)
            val now = System.currentTimeMillis()
            _uiState.update { state ->
                state.copy(
                    lastUpdateCheckMs = now,
                    externalEngines = bootstrapManager.listEngineRecords(state.runtimeProbe),
                    deviceValidation = state.deviceValidation.copy(
                        isCheckingUpdates = false,
                        updateRows = rows,
                        lastUpdateCheckMs = now,
                        statusBanner = "Upstream check done: ${rows.count { r -> r.status == ValidationStatus.PASS }}/${rows.size} reachable.",
                    ),
                )
            }
        }
    }

    fun runSafeTestDownloadAndMerge() {
        if (_uiState.value.deviceValidation.isRunningSafeDownload) return
        val dv = _uiState.value.deviceValidation
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    deviceValidation = it.deviceValidation.copy(
                        isRunningSafeDownload = true,
                        statusBanner = "Starting permitted HTTPS test download…",
                    ),
                )
            }
            val result = validationRunner.runSafeTestDownloadAndFfmpegVerify(
                rawUrl = dv.testMediaUrl,
                useForegroundService = dv.useForegroundService,
            ) { progressMsg ->
                _uiState.update {
                    it.copy(deviceValidation = it.deviceValidation.copy(statusBanner = progressMsg))
                }
            }
            _uiState.update { state ->
                state.copy(
                    deviceValidation = state.deviceValidation.copy(
                        isRunningSafeDownload = false,
                        safeDownloadResult = result,
                        statusBanner = "${result.status.label}: ${result.detail}",
                    ),
                )
            }
        }
    }

    fun runControlledSelfRepairValidation() {
        if (_uiState.value.deviceValidation.isRunningSelfRepairTest) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    deviceValidation = it.deviceValidation.copy(
                        isRunningSelfRepairTest = true,
                        statusBanner = "Running isolated sandbox self-repair test…",
                    ),
                )
            }
            val steps = validationRunner.runControlledSelfRepairTest()
            val passed = steps.count { it.status == ValidationStatus.PASS }
            _uiState.update { state ->
                state.copy(
                    deviceValidation = state.deviceValidation.copy(
                        isRunningSelfRepairTest = false,
                        selfRepairSteps = steps,
                        statusBanner = "Sandbox self-repair test: $passed/${steps.size} PASS.",
                    ),
                )
            }
        }
    }

    fun exportSanitizedDiagnosticLogs(context: Context) {
        viewModelScope.launch {
            val state = _uiState.value
            val fgs = MediaDownloadForegroundService.serviceStatus.value
            val fgsLine = if (fgs.isRunning) "ACTIVE (${fgs.foregroundType}) - ${fgs.text}" else "STOPPED (${fgs.foregroundType})"
            val recentLogs = withContext(Dispatchers.IO) {
                runCatching {
                    val logFile = File(fileStore.mediaxRootDir, "logs/engine_manager.log")
                    if (logFile.exists()) logFile.readLines().takeLast(60) else emptyList()
                }.getOrDefault(emptyList())
            }
            val report = DiagnosticLogSanitizer.buildReportText(
                deviceInfo = validationRunner.deviceSummaryLine(),
                lastHealthyMs = state.lastSuccessfulHealthCheckMs,
                checks = state.deviceValidation.checks + state.deviceValidation.selfRepairSteps,
                updateRows = state.deviceValidation.updateRows,
                fgsStatusLine = fgsLine,
                recentEngineLogs = recentLogs,
            )
            val outcome = DiagnosticLogSanitizer.exportAndShare(context, report)
            _uiState.update {
                it.copy(
                    lastBannerMessage = outcome.fold(
                        onSuccess = { file -> "Sanitized report ready to share (${file.name})." },
                        onFailure = { err -> "Failed to export diagnostic report: ${err.message}" },
                    ),
                    lastBannerIsError = outcome.isFailure,
                )
            }
        }
    }
}
