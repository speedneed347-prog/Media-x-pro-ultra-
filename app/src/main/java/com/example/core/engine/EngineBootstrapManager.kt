package com.example.core.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.StatFs
import com.example.core.manifest.UpstreamDeliveryMode
import com.example.core.manifest.UpstreamEngineSources
import com.example.core.runtime.EmbeddedPythonBridge
import com.example.core.runtime.EmbeddedRuntimeProbeResult
import com.example.core.runtime.PythonInitState
import com.example.core.security.CryptoVerifier
import com.example.core.storage.EngineFileStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class DependencyResolutionReport(
    val installedDeps: List<String> = emptyList(),
    val skippedBundled: List<String> = emptyList(),
    val missingNativeDeps: List<String> = emptyList(),
    val failedDeps: List<String> = emptyList(),
)

/**
 * Coordinates one-time user download consent, first-launch automatic setup,
 * on-demand optional engine installs (with pure-Python dependency resolution),
 * official PyPI updates (with yt-dlp-ejs exact version pinning), honest
 * PENDING_RESTART handling, and backup/bundled fallback on failure.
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

    fun readLastUpdateCheckMs(): Long = prefs.getLong(KEY_LAST_UPDATE_CHECK_MS, 0L)

    fun shouldRunStartupUpdateCheck(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (readConsentState() != SetupConsentState.ACCEPTED) return false
        val last = readLastUpdateCheckMs()
        return last <= 0L || (nowMs - last) >= STARTUP_UPDATE_CHECK_INTERVAL_MS
    }

    fun readPendingRestartVersion(engineId: String): String? =
        prefs.getString(pendingRestartKey(engineId), null)?.takeIf { it.isNotBlank() }

    internal fun setPendingRestartVersion(engineId: String, version: String) {
        prefs.edit().putString(pendingRestartKey(engineId), version).apply()
    }

    internal fun clearPendingRestartVersion(engineId: String) {
        prefs.edit().remove(pendingRestartKey(engineId)).apply()
    }

    /**
     * Verifies engines marked PENDING_RESTART on a fresh process launch where external
     * `files/mediax/engines/<id>/active` paths were already prepended to `sys.path`
     * before any module import. Falls back to backup wheel or APK-bundled copy on failure.
     */
    fun verifyPendingRestarts(probe: EmbeddedRuntimeProbeResult) {
        if (!probe.pythonAvailable) return
        val candidates = UpstreamEngineSources.downloadablePythonSources()
        for (src in candidates) {
            val expectedVer = readPendingRestartVersion(src.id) ?: continue
            val modName = src.pythonModuleName ?: continue
            val pkg = probe.packages.firstOrNull { it.moduleName == modName }
            if (pkg?.available == true) {
                clearPendingRestartVersion(src.id)
                fileStore.appendEngineLog("ACTIVATED ${src.id}@${pkg.version ?: expectedVer} after restart")
            } else {
                val fallback = fileStore.restoreExternalEngineWithFallback(
                    engineId = src.id,
                    hasBundledFallback = src.isCore,
                )
                clearPendingRestartVersion(src.id)
                fileStore.appendEngineLog(
                    "RESTART_VERIFY_FAIL ${src.id}@$expectedVer (${pkg?.error ?: "import failed"}); fallback=$fallback",
                )
            }
        }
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
            add("yt-dlp-ejs (pinned by yt-dlp)")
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
                val pendingRestartVer = readPendingRestartVersion(src.id)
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
                            "In-process CPython ${probe.pythonVersion} active (APK-updated)"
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
                            detail = if (probe?.isQuickJsReady == true) "eval(1+1)==2 verified (APK-updated)" else (bin?.error ?: "Pending verification"),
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
                                pendingRestartVer != null -> EngineInstallState.PENDING_RESTART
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
                            verifiedExecutable = verified && pendingRestartVer == null,
                            lastHealthCheckMs = checkedAt,
                            officialSourceUrl = src.officialRepoUrl,
                            detail = when {
                                pendingRestartVer != null -> "Updated to v$pendingRestartVer — restart app to activate & verify"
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
     * Returns core engines plus any optional pure-Python engines already installed on disk.
     * Native binaries (FFmpeg, FFprobe, QuickJS, Python) are never updated externally.
     */
    internal fun enginesToCheckForUpdates(): List<String> {
        val ids = mutableListOf("yt_dlp", "yt_dlp_ejs")
        for (src in UpstreamEngineSources.downloadablePythonSources()) {
            if (!src.isCore && fileStore.readExternalEngineVersion(src.id) != null) {
                ids.add(src.id)
            }
        }
        return ids
    }

    /**
     * Runs automatic core setup AND checks/updates all installed optional engines from
     * official PyPI JSON endpoints (`pypi.org` / `files.pythonhosted.org`).
     * Never downloads without accepted user consent.
     * Never downloads native binaries (FFmpeg, FFprobe, QuickJS, Python).
     */
    suspend fun runCoreSetup(
        onProgress: (SetupProgressState) -> Unit,
    ): Result<EmbeddedRuntimeProbeResult> = checkAndUpdateEngines(onProgress = onProgress)

    suspend fun checkAndUpdateEngines(
        onProgress: (SetupProgressState) -> Unit,
    ): Result<EmbeddedRuntimeProbeResult> = withContext(Dispatchers.IO) {
        runCatching {
            if (readConsentState() != SetupConsentState.ACCEPTED) {
                error("External engine download requires user consent.")
            }

            val engineIds = enginesToCheckForUpdates()
            val totalSteps = engineIds.size + 1
            var completed = 0
            var pinnedEjsVersion: String? = null
            var anyPendingRestart = false
            val warnings = mutableListOf<String>()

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
            verifyPendingRestarts(initialProbe)

            for (engineId in engineIds) {
                val src = UpstreamEngineSources.byId(engineId) ?: continue
                val currentVer = fileStore.readExternalEngineVersion(engineId)
                    ?: initialProbe.packages.firstOrNull { it.moduleName == src.pythonModuleName && it.available }?.version

                onProgress(
                    SetupProgressState(
                        isRunning = true,
                        phaseLabel = "Querying official PyPI…",
                        currentComponentName = src.displayName,
                        progressFraction = (completed.toFloat() / totalSteps.toFloat()).coerceIn(0.1f, 0.9f),
                        verificationStatus = "Checking ${src.pypiJsonUrl ?: src.officialRepoUrl}",
                        installStatus = "Pending",
                    ),
                )

                val exactPin = if (engineId == "yt_dlp_ejs") pinnedEjsVersion else null
                val assetResult = discovery.discoverLatest(src, pinnedVersion = exactPin)
                assetResult.onSuccess { asset ->
                    if (engineId == "yt_dlp") {
                        pinnedEjsVersion = UpstreamReleaseDiscovery.extractPinnedDependencyVersion(
                            requiresDist = asset.requiresDist,
                            targetPackage = "yt-dlp-ejs",
                            extra = "default",
                        )
                        if (pinnedEjsVersion != null) {
                            fileStore.appendEngineLog("PIN yt_dlp_ejs==$pinnedEjsVersion (from yt-dlp ${asset.version} requires_dist)")
                        }
                    }

                    prefs.edit().putString("latest_ver_${src.id}", asset.version).apply()
                    val needsInstall = if (engineId == "yt_dlp_ejs" && exactPin != null) {
                        currentVer == null || currentVer != exactPin
                    } else {
                        currentVer == null || verifier.compareVersions(currentVer, asset.version) < 0
                    }

                    if (needsInstall && asset.isCompatibleWithAndroid) {
                        val depReport = if (asset.requiresDist.isNotEmpty() && !src.isCore) {
                            resolveAndInstallPurePythonDeps(asset) { dl ->
                                onProgress(
                                    SetupProgressState(
                                        isRunning = true,
                                        phaseLabel = "Dependency: ${dl.engineId.removePrefix("dep_")}",
                                        currentComponentName = dl.engineId.removePrefix("dep_"),
                                        progressFraction = ((completed + 0.3f) / totalSteps.toFloat()).coerceIn(0.1f, 0.92f),
                                        downloadedBytes = dl.downloadedBytes,
                                        totalBytes = dl.totalBytes,
                                        verificationStatus = "Verifying SHA-256",
                                        installStatus = "Installing dep",
                                    ),
                                )
                            }
                        } else {
                            DependencyResolutionReport()
                        }
                        if (depReport.missingNativeDeps.isNotEmpty()) {
                            warnings.add("${src.displayName}: missing native deps (${depReport.missingNativeDeps.joinToString()})")
                        }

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
                            val modName = src.pythonModuleName
                            if (modName != null && pythonBridge.isModuleLoaded(modName)) {
                                // Do NOT pretend an in-process import verified the updated wheel when the old module is cached in sys.modules.
                                setPendingRestartVersion(engineId, asset.version)
                                anyPendingRestart = true
                                fileStore.appendEngineLog(
                                    "PENDING_RESTART $engineId@${asset.version}: $modName already loaded in memory; will verify on next cold start",
                                )
                            } else {
                                pythonBridge.registerExternalEnginePaths(listOf(outcome.installPath))
                                val verifyOk = modName?.let { pythonBridge.verifyPythonPackage(it).available } ?: true
                                if (!verifyOk) {
                                    val fallback = fileStore.restoreExternalEngineWithFallback(
                                        engineId = engineId,
                                        hasBundledFallback = src.isCore,
                                    )
                                    fileStore.appendEngineLog("ROLLBACK $engineId@${asset.version}: import failed; fallback=$fallback")
                                    warnings.add("${src.displayName} ${asset.version} failed import (fallback: $fallback)")
                                } else {
                                    clearPendingRestartVersion(engineId)
                                }
                            }
                        } else if (outcome is EngineInstallOutcome.Failed) {
                            warnings.add("${src.displayName}: ${outcome.reason}")
                        }
                    }
                }.onFailure { err ->
                    fileStore.appendEngineLog("UPDATE_CHECK_FAIL $engineId: ${err.message}")
                    warnings.add("${src.displayName}: ${err.message}")
                }
                completed++
            }

            onProgress(
                SetupProgressState(
                    isRunning = true,
                    phaseLabel = if (anyPendingRestart) "Restart app to activate updated engines" else "Running final runtime health checks…",
                    currentComponentName = "All Engines",
                    progressFraction = 0.95f,
                    verificationStatus = if (anyPendingRestart) "Pending restart" else "Verifying imports & smoke tests",
                    installStatus = if (anyPendingRestart) "Restart required" else "Finalizing",
                ),
            )

            pythonBridge.registerExternalEnginePaths(fileStore.installedExternalEnginePaths())
            val finalProbe = pythonBridge.probeRuntime()
            prefs.edit().putLong(KEY_LAST_UPDATE_CHECK_MS, System.currentTimeMillis()).apply()
            if (finalProbe.isFullEngineReady) {
                prefs.edit().putLong("last_successful_health_check_ms", finalProbe.probedAtMs).apply()
                markSetupCompleted()
            }

            val phaseLabel = when {
                anyPendingRestart -> "Update ready — restart app to activate"
                warnings.isNotEmpty() -> "Finished with warnings"
                finalProbe.isFullEngineReady -> "Setup & update check complete"
                else -> "Setup finished with warnings"
            }

            onProgress(
                SetupProgressState(
                    isRunning = false,
                    isComplete = finalProbe.isFullEngineReady && warnings.isEmpty(),
                    phaseLabel = phaseLabel,
                    currentComponentName = "",
                    progressFraction = 1f,
                    verificationStatus = when {
                        anyPendingRestart -> "Pending restart"
                        finalProbe.isFullEngineReady -> "Verified"
                        else -> "Partial"
                    },
                    installStatus = when {
                        anyPendingRestart -> "Restart required"
                        finalProbe.isFullEngineReady -> "Ready"
                        else -> "Needs attention"
                    },
                    errorDetail = when {
                        !finalProbe.pythonAvailable -> finalProbe.initError
                        warnings.isNotEmpty() -> warnings.joinToString("; ")
                        else -> null
                    },
                ),
            )
            finalProbe
        }
    }

    /**
     * Installs pure-Python (`py3-none-any.whl` / `py2.py3-none-any.whl`) transitive
     * dependencies declared in [rootAsset.requiresDist] for Python 3.11 (extras excluded).
     * Uses a visited set (cycle guard), max depth 4, max 40 packages, HTTPS allowlist,
     * and mandatory SHA-256 verification. Reports missing native-only deps honestly.
     */
    suspend fun resolveAndInstallPurePythonDeps(
        rootAsset: DiscoveredReleaseAsset,
        onProgress: (EngineDownloadProgress) -> Unit = {},
    ): DependencyResolutionReport = withContext(Dispatchers.IO) {
        val visited = mutableSetOf<String>()
        val installed = mutableListOf<String>()
        val skippedBundled = mutableListOf<String>()
        val missingNative = mutableListOf<String>()
        val failed = mutableListOf<String>()

        suspend fun visit(reqs: List<String>, depth: Int) {
            if (depth > MAX_DEP_DEPTH) return
            for (raw in reqs) {
                if (visited.size >= MAX_DEP_COUNT) return
                val parsed = UpstreamReleaseDiscovery.parseRequirement(raw) ?: continue
                if (!UpstreamReleaseDiscovery.evaluatePython311Marker(parsed.marker, requestedExtra = null)) {
                    continue
                }
                val norm = UpstreamReleaseDiscovery.normalizePackageName(parsed.packageName)
                if (!visited.add(norm)) continue
                if (norm in UpstreamReleaseDiscovery.BUNDLED_PYTHON_PACKAGES) {
                    skippedBundled.add(norm)
                    continue
                }

                val depId = "dep_$norm"
                val existingVer = fileStore.readExternalEngineVersion(depId)
                val depAsset = discovery.discoverPackageByName(parsed.packageName).getOrElse { err ->
                    failed.add("$norm (${err.message ?: "lookup failed"})")
                    continue
                }

                if (!depAsset.isCompatibleWithAndroid) {
                    missingNative.add("$norm (${depAsset.version} has no pure-Python wheel)")
                    fileStore.appendEngineLog("DEP_NATIVE_MISSING $norm@${depAsset.version}: no py3-none-any.whl")
                    continue
                }

                val needsDl = existingVer == null || verifier.compareVersions(existingVer, depAsset.version) < 0
                if (needsDl) {
                    val outcome = downloadManager.downloadAndInstall(
                        asset = depAsset,
                        healthCheck = { staged ->
                            val ok = staged.listFiles()?.isNotEmpty() == true
                            ok to if (ok) "Dependency wheel valid" else "Empty dependency wheel"
                        },
                        onProgress = onProgress,
                    )
                    if (outcome is EngineInstallOutcome.Installed) {
                        installed.add("$norm==${depAsset.version}")
                        pythonBridge.registerExternalEnginePaths(listOf(outcome.installPath))
                    } else if (outcome is EngineInstallOutcome.Failed) {
                        failed.add("$norm (${outcome.reason})")
                        continue
                    }
                } else {
                    pythonBridge.registerExternalEnginePaths(listOf(fileStore.externalEngineActiveDir(depId).absolutePath))
                }
                if (depAsset.requiresDist.isNotEmpty()) {
                    visit(depAsset.requiresDist, depth + 1)
                }
            }
        }

        visit(rootAsset.requiresDist, 0)
        DependencyResolutionReport(
            installedDeps = installed,
            skippedBundled = skippedBundled,
            missingNativeDeps = missingNative,
            failedDeps = failed,
        )
    }

    /**
     * Installs an optional pure-Python engine (gallery-dl, streamlink, you-get) on demand,
     * including its pure-Python transitive dependencies from official PyPI.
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

        val depReport = resolveAndInstallPurePythonDeps(asset, onProgress)
        if (depReport.missingNativeDeps.isNotEmpty()) {
            fileStore.appendEngineLog(
                "OPT_NATIVE_DEP_WARN $engineId: missing native deps=${depReport.missingNativeDeps.joinToString()}",
            )
        }

        if (depReport.failedDeps.isNotEmpty()) {
            fileStore.appendEngineLog(
                "OPT_DEP_FAIL_WARN $engineId: failed deps=${depReport.failedDeps.joinToString()}",
            )
        }

        val outcome = downloadManager.downloadAndInstall(
            asset = asset,
            healthCheck = { staged ->
                val ok = staged.listFiles()?.isNotEmpty() == true
                ok to if (ok) "Package extracted cleanly" else "Empty package"
            },
            onProgress = onProgress,
        )
        if (outcome is EngineInstallOutcome.Installed) {
            val modName = src.pythonModuleName
            if (modName != null && pythonBridge.isModuleLoaded(modName)) {
                setPendingRestartVersion(engineId, asset.version)
                fileStore.appendEngineLog("PENDING_RESTART $engineId@${asset.version}: already loaded in memory")
                return@withContext outcome
            }

            pythonBridge.registerExternalEnginePaths(fileStore.installedExternalEnginePaths())
            if (modName != null && pythonBridge.currentInitState() == PythonInitState.READY) {
                val pkg = pythonBridge.verifyPythonPackage(modName)
                if (!pkg.available) {
                    val fallback = fileStore.restoreExternalEngineWithFallback(
                        engineId = engineId,
                        hasBundledFallback = src.isCore,
                    )
                    val nativeNote = if (depReport.missingNativeDeps.isNotEmpty()) {
                        " Missing native deps: ${depReport.missingNativeDeps.joinToString()}."
                    } else {
                        ""
                    }
                    val failedDepNote = if (depReport.failedDeps.isNotEmpty()) {
                        " Failed deps: ${depReport.failedDeps.joinToString()}."
                    } else {
                        ""
                    }
                    return@withContext EngineInstallOutcome.Failed(
                        engineId = engineId,
                        reason = "Installed ${asset.version} failed import test (${pkg.error ?: "unknown"}).$nativeNote$failedDepNote Fallback=$fallback.",
                        rolledBack = fallback != "none",
                    )
                }
            }
            clearPendingRestartVersion(engineId)
        }
        outcome
    }

    companion object {
        const val STARTUP_UPDATE_CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L
        const val KEY_LAST_UPDATE_CHECK_MS = "last_update_check_ms"
        private const val KEY_CONSENT_STATE = "external_setup_consent_state"
        private const val KEY_CONSENT_ACCEPTED_MS = "external_setup_consent_ms"
        private const val KEY_SETUP_COMPLETED = "external_setup_completed"
        private const val KEY_LAST_SETUP_COMPLETED_MS = "external_setup_completed_ms"
        private const val MAX_DEP_DEPTH = 4
        private const val MAX_DEP_COUNT = 40

        private fun pendingRestartKey(engineId: String): String = "pending_restart_$engineId"
    }
}
