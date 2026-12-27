package com.example.core.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.StatFs
import com.example.core.manifest.UpstreamDeliveryMode
import com.example.core.manifest.UpstreamEngineSources
import com.example.core.runtime.EmbeddedPythonBridge
import com.example.core.runtime.EmbeddedRuntimeProbeResult
import com.example.core.security.CryptoVerifier
import com.example.core.storage.EngineFileStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Coordinates one-time user download consent, first-launch automatic setup,
 * on-demand optional engine installs, independent engine updates, and rollback.
 */
class EngineBootstrapManager(
    private val context: Context,
    private val fileStore: EngineFileStore,
    private val verifier: CryptoVerifier,
    private val discovery: UpstreamReleaseDiscovery = UpstreamReleaseDiscovery(),
    private val downloadManager: EngineDownloadManager = EngineDownloadManager(fileStore, verifier),
    private val pythonBridge: EmbeddedPythonBridge = EmbeddedPythonBridge.getInstance(context),
) {
    private val prefs = context.getSharedPreferences("mediax_prefs", Context.MODE_PRIVATE)

    fun readConsentState(): SetupConsentState {
        val raw = prefs.getString(KEY_CONSENT_STATE, SetupConsentState.NOT_ASKED.name)
        return runCatching { SetupConsentState.valueOf(raw ?: SetupConsentState.NOT_ASKED.name) }
            .getOrDefault(SetupConsentState.NOT_ASKED)
    }

    fun setConsentAccepted() {
        prefs.edit()
            .putString(KEY_CONSENT_STATE, SetupConsentState.ACCEPTED.name)
            .putLong(KEY_CONSENT_ACCEPTED_MS, System.currentTimeMillis())
            .apply()
        fileStore.appendEngineLog("CONSENT accepted by user")
    }

    fun setConsentDeclined() {
        prefs.edit()
            .putString(KEY_CONSENT_STATE, SetupConsentState.DECLINED.name)
            .apply()
        fileStore.appendEngineLog("CONSENT declined by user (can retry from Settings)")
    }

    fun isFirstLaunchCompleted(): Boolean = prefs.getBoolean(KEY_SETUP_COMPLETED, false)

    fun markSetupCompleted() {
        prefs.edit()
            .putBoolean(KEY_SETUP_COMPLETED, true)
            .putLong(KEY_LAST_SETUP_COMPLETED_MS, System.currentTimeMillis())
            .apply()
    }

    fun buildSetupPlan(probe: EmbeddedRuntimeProbeResult?): SetupSummaryPlan {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val net = cm?.activeNetwork
        val caps = if (net != null) cm.getNetworkCapabilities(net) else null
        val isMetered = cm?.isActiveNetworkMetered == true
        val networkLabel = when {
            caps == null -> "Offline"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi (unmetered)"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> if (isMetered) "Cellular (metered)" else "Cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Connected"
        }

        val coreDownloadable = UpstreamEngineSources.all.filter {
            it.isCore && it.deliveryMode == UpstreamDeliveryMode.RUNTIME_PYTHON_WHEEL
        }
        val missingOrOutdatedIds = coreDownloadable.map { it.id }
        val estBytes = coreDownloadable.sumOf { it.estimatedSizeBytes }.coerceAtLeast(3_500_000L)
        val freeBytes = runCatching { StatFs(fileStore.mediaxRootDir.absolutePath).availableBytes }.getOrDefault(0L)

        val names = buildList {
            if (probe == null || !probe.pythonAvailable) add("CPython 3.11 Runtime (verify)")
            add("yt-dlp (latest official wheel)")
            add("yt-dlp-ejs (JS challenge solver)")
            if (probe == null || !probe.isQuickJsReady) add("QuickJS Runtime (verify)")
            if (probe == null || !probe.isFfmpegReady || !probe.isFfprobeReady) add("FFmpeg & FFprobe (verify)")
        }

        return SetupSummaryPlan(
            requiredComponentNames = names,
            downloadableComponentIds = missingOrOutdatedIds,
            estimatedDownloadBytes = estBytes,
            recommendedFreeStorageBytes = (estBytes * 4L).coerceAtLeast(50L * 1024L * 1024L),
            isMeteredNetwork = isMetered,
            networkLabel = networkLabel,
            deviceFreeBytes = freeBytes,
        )
    }

    /**
     * Returns an honest snapshot of all managed core and optional external engines.
     */
    fun listEngineRecords(probe: EmbeddedRuntimeProbeResult?): List<ExternalEngineRecord> {
        val checkedAt = probe?.probedAtMs ?: 0L
        return UpstreamEngineSources.all
            .filter { it.deliveryMode != UpstreamDeliveryMode.TOOLCHAIN_REFERENCE }
            .map { src ->
                val diskVer = fileStore.readExternalEngineVersion(src.id)
                when (src.id) {
                    "python" -> ExternalEngineRecord(
                        id = src.id,
                        displayName = src.displayName,
                        isCore = true,
                        deliveryMode = src.deliveryMode,
                        installedVersion = probe?.pythonVersion,
                        availableVersion = probe?.pythonVersion,
                        state = when {
                            probe == null -> EngineInstallState.NOT_INSTALLED
                            probe.pythonAvailable -> EngineInstallState.READY
                            else -> EngineInstallState.FAILED
                        },
                        estimatedBytes = 0L,
                        verifiedExecutable = probe?.pythonAvailable == true,
                        lastHealthCheckMs = checkedAt,
                        officialSourceUrl = src.officialRepoUrl,
                        detail = if (probe?.pythonAvailable == true) {
                            "In-process CPython ${probe.pythonVersion} active"
                        } else {
                            probe?.initError ?: "Pending runtime verification"
                        },
                    )
                    "quickjs" -> {
                        val bin = probe?.binaries?.firstOrNull { it.key == "quickjs" }
                        ExternalEngineRecord(
                            id = src.id,
                            displayName = src.displayName,
                            isCore = true,
                            deliveryMode = src.deliveryMode,
                            installedVersion = bin?.version,
                            availableVersion = bin?.version,
                            state = when {
                                probe == null -> EngineInstallState.NOT_INSTALLED
                                probe.isQuickJsReady -> EngineInstallState.READY
                                else -> EngineInstallState.FAILED
                            },
                            estimatedBytes = 0L,
                            verifiedExecutable = probe?.isQuickJsReady == true,
                            lastHealthCheckMs = checkedAt,
                            officialSourceUrl = src.officialRepoUrl,
                            detail = if (probe?.isQuickJsReady == true) "eval(1+1)==2 verified" else (bin?.error ?: "Pending verification"),
                        )
                    }
                    "ffmpeg" -> {
                        val bin = probe?.binaries?.firstOrNull { it.key == "ffmpeg" }
                        ExternalEngineRecord(
                            id = src.id,
                            displayName = src.displayName,
                            isCore = true,
                            deliveryMode = src.deliveryMode,
                            installedVersion = bin?.version?.take(48),
                            availableVersion = null,
                            state = when {
                                probe == null -> EngineInstallState.NOT_INSTALLED
                                probe.isFfmpegReady -> EngineInstallState.READY
                                else -> EngineInstallState.FAILED
                            },
                            estimatedBytes = 0L,
                            verifiedExecutable = probe?.isFfmpegReady == true,
                            lastHealthCheckMs = checkedAt,
                            officialSourceUrl = src.officialRepoUrl,
                            detail = bin?.smokeDetail ?: bin?.error ?: "Native APK-bound binary (Android W^X compliant)",
                        )
                    }
                    "aria2" -> ExternalEngineRecord(
                        id = src.id,
                        displayName = src.displayName,
                        isCore = false,
                        deliveryMode = src.deliveryMode,
                        installedVersion = null,
                        availableVersion = null,
                        state = EngineInstallState.UNAVAILABLE_ANDROID,
                        estimatedBytes = 0L,
                        verifiedExecutable = false,
                        lastHealthCheckMs = checkedAt,
                        officialSourceUrl = src.officialRepoUrl,
                        detail = src.note,
                    )
                    else -> {
                        val modName = src.pythonModuleName
                        val pkg = if (modName != null) probe?.packages?.firstOrNull { it.moduleName == modName } else null
                        val effectiveVer = diskVer ?: pkg?.version
                        val verified = pkg?.available == true
                        ExternalEngineRecord(
                            id = src.id,
                            displayName = src.displayName,
                            isCore = src.isCore,
                            deliveryMode = src.deliveryMode,
                            installedVersion = effectiveVer,
                            availableVersion = prefs.getString("latest_ver_${src.id}", null),
                            state = when {
                                verified -> {
                                    val latest = prefs.getString("latest_ver_${src.id}", null)
                                    if (latest != null && effectiveVer != null && verifier.compareVersions(effectiveVer, latest) < 0) {
                                        EngineInstallState.UPDATE_AVAILABLE
                                    } else {
                                        EngineInstallState.READY
                                    }
                                }
                                diskVer != null -> EngineInstallState.FAILED
                                else -> EngineInstallState.NOT_INSTALLED
                            },
                            estimatedBytes = src.estimatedSizeBytes,
                            sha256Verified = diskVer != null,
                            verifiedExecutable = verified,
                            lastHealthCheckMs = checkedAt,
                            officialSourceUrl = src.officialRepoUrl,
                            detail = when {
                                verified && diskVer != null -> "External v$diskVer verified & active"
                                verified -> "Core bundled v${pkg?.version ?: "ok"} verified"
                                !src.isCore -> "On-demand optional download (~${src.estimatedSizeBytes / 1024} KB)"
                                else -> pkg?.error ?: "Requires setup download"
                            },
                        )
                    }
                }
            }
    }

    /**
     * Runs automatic core setup after one-time consent is granted:
     * 1) Checks bundled native host runtimes (CPython, QuickJS, FFmpeg, FFprobe)
     * 2) Queries official PyPI release metadata for core wheels (yt-dlp, yt-dlp-ejs)
     * 3) Downloads, verifies SHA-256, extracts safely, installs atomically when newer or missing
     * 4) Dynamically registers installed paths and runs real Python verification
     */
    suspend fun runCoreSetup(
        onProgress: (SetupProgressState) -> Unit,
    ): Result<EmbeddedRuntimeProbeResult> = withContext(Dispatchers.IO) {
        runCatching {
            val coreIds = listOf("yt_dlp", "yt_dlp_ejs")
            val totalSteps = coreIds.size + 1
            var completed = 0

            onProgress(
                SetupProgressState(
                    isRunning = true,
                    phaseLabel = "Checking host runtimes…",
                    currentComponentName = "CPython / QuickJS / FFmpeg",
                    progressFraction = 0.05f,
                    verificationStatus = "Probing",
                    installStatus = "Checking",
                ),
            )

            val initialProbe = pythonBridge.probeRuntime()
            for (engineId in coreIds) {
                val src = UpstreamEngineSources.byId(engineId) ?: continue
                val currentVer = fileStore.readExternalEngineVersion(engineId)
                    ?: initialProbe.packages.firstOrNull { it.moduleName == src.pythonModuleName && it.available }?.version

                onProgress(
                    SetupProgressState(
                        isRunning = true,
                        phaseLabel = "Querying official upstream…",
                        currentComponentName = src.displayName,
                        progressFraction = (completed.toFloat() / totalSteps.toFloat()).coerceIn(0.1f, 0.9f),
                        verificationStatus = "Checking ${src.officialRepoUrl}",
                        installStatus = "Pending",
                    ),
                )

                val assetResult = discovery.discoverLatest(src)
                assetResult.onSuccess { asset ->
                    prefs.edit().putString("latest_ver_${src.id}", asset.version).apply()
                    val needsInstall = currentVer == null || verifier.compareVersions(currentVer, asset.version) < 0
                    if (needsInstall && asset.isCompatibleWithAndroid) {
                        val outcome = downloadManager.downloadAndInstall(
                            asset = asset,
                            healthCheck = { stagedDir ->
                                val ok = stagedDir.listFiles()?.isNotEmpty() == true
                                ok to if (ok) "Wheel structure valid" else "Empty wheel directory"
                            },
                            onProgress = { dl ->
                                val base = completed.toFloat() / totalSteps.toFloat()
                                val stepFrac = if (dl.totalBytes > 0L) dl.downloadedBytes.toFloat() / dl.totalBytes.toFloat() else 0.5f
                                onProgress(
                                    SetupProgressState(
                                        isRunning = true,
                                        phaseLabel = dl.stage,
                                        currentComponentName = "${src.displayName} ${asset.version}",
                                        progressFraction = (base + (stepFrac / totalSteps.toFloat())).coerceIn(0.1f, 0.92f),
                                        speedBytesPerSec = dl.speedBytesPerSec,
                                        downloadedBytes = dl.downloadedBytes,
                                        totalBytes = dl.totalBytes,
                                        verificationStatus = if (dl.stage.contains("Verify", true)) "Verifying SHA-256" else "Pending",
                                        installStatus = if (dl.stage.contains("Extract", true)) "Staging" else "Downloading",
                                    ),
                                )
                            },
                        )
                        if (outcome is EngineInstallOutcome.Installed) {
                            pythonBridge.registerExternalEnginePaths(listOf(outcome.installPath))
                            // Verify real Python import; roll back if new version fails to import!
                            val verifyOk = src.pythonModuleName?.let { pythonBridge.verifyPythonPackage(it).available } ?: true
                            if (!verifyOk) {
                                fileStore.rollbackExternalEngine(engineId)
                                fileStore.appendEngineLog("ROLLBACK $engineId@${asset.version}: import verification failed")
                            }
                        }
                    }
                }
                completed++
            }

            onProgress(
                SetupProgressState(
                    isRunning = true,
                    phaseLabel = "Running final runtime health checks…",
                    currentComponentName = "All Core Engines",
                    progressFraction = 0.95f,
                    verificationStatus = "Verifying imports & smoke tests",
                    installStatus = "Finalizing",
                ),
            )

            pythonBridge.registerExternalEnginePaths(fileStore.installedExternalEnginePaths())
            val finalProbe = pythonBridge.probeRuntime()
            prefs.edit().putLong("last_update_check_ms", System.currentTimeMillis()).apply()
            if (finalProbe.isFullEngineReady) {
                prefs.edit().putLong("last_successful_health_check_ms", finalProbe.probedAtMs).apply()
                markSetupCompleted()
            }

            onProgress(
                SetupProgressState(
                    isRunning = false,
                    isComplete = finalProbe.isFullEngineReady,
                    phaseLabel = if (finalProbe.isFullEngineReady) "Setup complete" else "Setup finished with warnings",
                    currentComponentName = "",
                    progressFraction = 1f,
                    verificationStatus = if (finalProbe.isFullEngineReady) "Verified" else "Partial",
                    installStatus = if (finalProbe.isFullEngineReady) "Ready" else "Needs attention",
                    errorDetail = if (!finalProbe.pythonAvailable) finalProbe.initError else null,
                ),
            )
            finalProbe
        }
    }

    /**
     * Installs an optional pure-Python engine (gallery-dl, streamlink, you-get) on demand.
     */
    suspend fun installOptionalEngine(
        engineId: String,
        onProgress: (EngineDownloadProgress) -> Unit = {},
    ): EngineInstallOutcome = withContext(Dispatchers.IO) {
        val src = UpstreamEngineSources.byId(engineId)
            ?: return@withContext EngineInstallOutcome.Failed(engineId, "Unknown engine ID: $engineId")
        if (src.deliveryMode != UpstreamDeliveryMode.RUNTIME_PYTHON_WHEEL) {
            return@withContext EngineInstallOutcome.Failed(engineId, src.note)
        }

        val asset = discovery.discoverLatest(src).getOrElse { err ->
            return@withContext EngineInstallOutcome.Failed(engineId, err.message ?: "Upstream metadata check failed.")
        }
        prefs.edit().putString("latest_ver_${src.id}", asset.version).apply()

        val outcome = downloadManager.downloadAndInstall(
            asset = asset,
            healthCheck = { staged ->
                val ok = staged.listFiles()?.isNotEmpty() == true
                ok to if (ok) "Package extracted cleanly" else "Empty package"
            },
            onProgress = onProgress,
        )
        if (outcome is EngineInstallOutcome.Installed) {
            pythonBridge.registerExternalEnginePaths(listOf(outcome.installPath))
            val modName = src.pythonModuleName
            if (modName != null && pythonBridge.currentInitState() == com.example.core.runtime.PythonInitState.READY) {
                val pkg = pythonBridge.verifyPythonPackage(modName)
                if (!pkg.available) {
                    val rolledBack = fileStore.rollbackExternalEngine(engineId)
                    return@withContext EngineInstallOutcome.Failed(
                        engineId = engineId,
                        reason = "Installed ${asset.version} failed import test (${pkg.error ?: "unknown"}). Rolled back=${rolledBack}.",
                        rolledBack = rolledBack,
                    )
                }
            }
        }
        outcome
    }

    companion object {
        private const val KEY_CONSENT_STATE = "external_setup_consent_state"
        private const val KEY_CONSENT_ACCEPTED_MS = "external_setup_consent_ms"
        private const val KEY_SETUP_COMPLETED = "external_setup_completed"
        private const val KEY_LAST_SETUP_COMPLETED_MS = "external_setup_completed_ms"
    }
}
