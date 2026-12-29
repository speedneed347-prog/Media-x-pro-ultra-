package com.example.core.diagnostics

import com.example.core.runtime.EmbeddedRuntimeProbeResult
import com.example.core.security.CryptoVerifier
import com.example.core.storage.EngineFileStore
import com.example.data.local.DiagnosticReportEntity
import com.example.data.local.DownloadJobEntity
import com.example.data.local.EngineSnapshotEntity
import com.example.data.local.MediaXDao
import com.example.data.model.DiagnosticCategory
import com.example.data.model.EngineStatus
import com.example.data.model.HealthStatus
import com.example.data.model.NetworkTelemetry
import com.example.data.model.Repairability
import com.example.data.model.RuntimeHealthLevel
import com.example.data.model.SignedManifest
import com.example.data.model.StorageTelemetry
import com.example.data.model.SystemHealthSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.regex.Pattern

data class FullDiagnosticSnapshot(
    val engines: List<EngineStatus>,
    val reports: List<DiagnosticReportEntity>,
    val storage: StorageTelemetry,
    val summary: SystemHealthSummary,
)

class DiagnosticEngine(
    private val fileStore: EngineFileStore,
    private val verifier: CryptoVerifier,
    private val dao: MediaXDao,
) {
    /**
     * Seeds initial working & diagnostic state on first launch so every self-healing
     * capability is immediately inspectable and repairable using real files in filesDir.
     */
    suspend fun bootstrapIfNeeded(manifest: SignedManifest): String = withContext(Dispatchers.IO) {
        val sentinel = File(fileStore.rootDir, ".bootstrapped_v1")
        if (!sentinel.exists()) {
            val distinctIds = manifest.packages.map { it.id }.distinct()
            val now = System.currentTimeMillis()

            distinctIds.forEach { id ->
                val prevPkg = manifest.previousPackageFor(id)
                val latestPkg = manifest.latestPackageFor(id) ?: return@forEach

                // Install previous version to previous/ so rollback works out of the box
                if (prevPkg != null) {
                    val prevBytes = fileStore.readAssetBytes(prevPkg.assetFile)
                    fileStore.extractZipToStaging(id, prevBytes)
                    fileStore.promoteStagingAtomic(id, preserveCurrentAsPrevious = false)
                    dao.upsertSnapshot(
                        EngineSnapshotEntity(
                            snapshotKey = "$id@${prevPkg.version}",
                            componentId = id,
                            version = prevPkg.version,
                            installPath = fileStore.activeComponentDir(id).absolutePath,
                            sha256Hash = prevPkg.sha256,
                            signatureB64 = prevPkg.signature,
                            abi = prevPkg.abi,
                            installedAt = now - 86_400_000L * 6,
                            isActive = false,
                            isPrevious = true,
                        ),
                    )
                }

                // Start yt_dlp, python_runtime_pkgs, extractor_modules on previous version
                // so the Repair Center demonstrates real updates & repairs immediately
                val installTarget = when (id) {
                    "yt_dlp", "python_runtime_pkgs", "extractor_modules" -> prevPkg ?: latestPkg
                    else -> latestPkg
                }

                val targetBytes = fileStore.readAssetBytes(installTarget.assetFile)
                fileStore.extractZipToStaging(id, targetBytes)
                fileStore.promoteStagingAtomic(id, preserveCurrentAsPrevious = prevPkg != null && installTarget.version != prevPkg.version)

                dao.upsertSnapshot(
                    EngineSnapshotEntity(
                        snapshotKey = "$id@${installTarget.version}",
                        componentId = id,
                        version = installTarget.version,
                        installPath = fileStore.activeComponentDir(id).absolutePath,
                        sha256Hash = installTarget.sha256,
                        signatureB64 = installTarget.signature,
                        abi = installTarget.abi,
                        installedAt = now - 86_400_000L * 2,
                        isActive = true,
                        isPrevious = false,
                    ),
                )
            }

            // Introduce 2 real verifiable filesystem faults on initial boot for immediate self-healing demonstration:
            // 1. Remove mutagen.mod.json from active python_runtime_pkgs/ (real missing module file!)
            val mutagenFile = File(fileStore.activeComponentDir("python_runtime_pkgs"), "mutagen.mod.json")
            if (mutagenFile.exists()) mutagenFile.delete()

            // 2. Corrupt 1 byte inside active extractor_modules/extractors.json (real SHA-256 mismatch + invalid JSON!)
            val extFile = File(fileStore.activeComponentDir("extractor_modules"), "extractors.json")
            if (extFile.exists()) {
                extFile.appendText("\n/* CORRUPTED_TAIL_BYTE_0xFE */")
            }

            // Seed retryable download jobs waiting for repair
            dao.upsertJobs(
                listOf(
                    DownloadJobEntity(
                        id = "job_yt_001",
                        title = "4K Documentary Trailer (HLS)",
                        sourceUrl = "https://example-video.net/watch/docu-4k",
                        requiredEngineId = "yt_dlp",
                        status = "FAILED_AWAITING_REPAIR",
                        lastError = "Outdated yt-dlp (2025.02.19) failed HLS segment rule check",
                        attemptCount = 1,
                        updatedAt = now - 320_000L,
                    ),
                    DownloadJobEntity(
                        id = "job_py_002",
                        title = "Audio Tag Embedding (FLAC)",
                        sourceUrl = "https://audiovault.org/track/symphony-no9",
                        requiredEngineId = "python_runtime_pkgs",
                        status = "FAILED_AWAITING_REPAIR",
                        lastError = "Missing Python module manifest: mutagen.mod.json",
                        attemptCount = 1,
                        updatedAt = now - 180_000L,
                    ),
                ),
            )

            sentinel.writeText("ok:$now")
        }
        fileStore.computeVaultChecksum().second
    }

    suspend fun runFullScan(
        manifest: SignedManifest,
        networkTelemetry: NetworkTelemetry,
        expectedVaultChecksum: String,
        runtimeProbe: EmbeddedRuntimeProbeResult? = null,
        isRepairing: Boolean = false,
        isInstalling: Boolean = false,
        consentPending: Boolean = false,
    ): FullDiagnosticSnapshot = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val snapshotsByComponent = manifest.packages.map { it.id }.distinct()
            .associateWith { dao.getSnapshotsForComponent(it) }

        val reports = mutableListOf<DiagnosticReportEntity>()
        val engines = mutableListOf<EngineStatus>()
        val activeVersions = mutableMapOf<String, String>()

        val distinctIds = manifest.packages.map { it.id }.distinct()
        distinctIds.forEach { id ->
            val latest = manifest.latestPackageFor(id) ?: return@forEach
            val prevManifestPkg = manifest.previousPackageFor(id)
            val snaps = snapshotsByComponent[id].orEmpty()
            val activeSnap = snaps.firstOrNull { it.isActive }
            val previousSnap = snaps.firstOrNull { it.isPrevious }
            val activeVersion = activeSnap?.version
            if (activeVersion != null) activeVersions[id] = activeVersion

            val expectedPkg = if (activeVersion != null) {
                manifest.findPackage(id, activeVersion) ?: latest
            } else {
                latest
            }
            val diskFiles = fileStore.inspectActiveFiles(id, expectedPkg.fileHashes)
            val missingFiles = diskFiles.filter { it.actualSha256 == "MISSING" }
            val corruptedFiles = diskFiles.filter { !it.integrityOk && it.actualSha256 != "MISSING" }
            val hasUpdate = activeVersion != null && verifier.compareVersions(activeVersion, latest.version) < 0

            // Check syntax / runtime validity on disk
            var syntaxError: String? = null
            var extractorRegexError: String? = null
            val activeDir = fileStore.activeComponentDir(id)
            diskFiles.filter { it.name.endsWith(".json") && it.actualSha256 != "MISSING" }.forEach { df ->
                val f = File(activeDir, df.name)
                try {
                    val parsed = JSONObject(f.readText())
                    if (id == "extractor_modules" && df.name == "extractors.json") {
                        val rules = parsed.optJSONArray("rules")
                        if (rules != null) {
                            for (i in 0 until rules.length()) {
                                val pat = rules.getJSONObject(i).getString("pattern")
                                Pattern.compile(pat)
                            }
                        }
                    }
                } catch (e: Exception) {
                    if (id == "extractor_modules") {
                        extractorRegexError = "${df.name}: ${e.message}"
                    } else {
                        syntaxError = "${df.name}: ${e.message}"
                    }
                }
            }

            // Build specific diagnostic reports per Section A
            if (id == "python_runtime_pkgs" && missingFiles.isNotEmpty()) {
                reports += DiagnosticReportEntity(
                    id = "diag_missing_py_$id",
                    timestamp = now,
                    componentId = id,
                    componentName = latest.name,
                    category = DiagnosticCategory.PYTHON_MODULE.name,
                    severity = HealthStatus.CRITICAL.name,
                    issueTitle = "Missing Python module: ${missingFiles.joinToString { it.name.removeSuffix(".mod.json") }}",
                    technicalDetail = "Expected ${missingFiles.size} module definition file(s) inside filesDir/mediax_engine/active/$id/.",
                    rootCause = "Module descriptor removed or interrupted during extraction.",
                    recommendedFix = "Download & verify signed ${latest.name} ${latest.version} bundle from recovery vault and restore atomically.",
                    repairability = Repairability.AUTO_REPAIRABLE.name,
                    isResolved = false,
                    linkedJobId = "job_py_002",
                )
            } else if (missingFiles.isNotEmpty()) {
                reports += DiagnosticReportEntity(
                    id = "diag_missing_$id",
                    timestamp = now,
                    componentId = id,
                    componentName = latest.name,
                    category = DiagnosticCategory.FILE_CORRUPTION.name,
                    severity = HealthStatus.CRITICAL.name,
                    issueTitle = "Missing engine file(s) in ${latest.name}",
                    technicalDetail = "Missing: ${missingFiles.joinToString { it.name }}",
                    rootCause = "Incomplete local package directory state.",
                    recommendedFix = "Verify and reinstall signed ${latest.name} ${latest.version}.",
                    repairability = Repairability.AUTO_REPAIRABLE.name,
                    isResolved = false,
                )
            }

            if (corruptedFiles.isNotEmpty()) {
                val sample = corruptedFiles.first()
                reports += DiagnosticReportEntity(
                    id = "diag_corrupt_$id",
                    timestamp = now,
                    componentId = id,
                    componentName = latest.name,
                    category = if (id == "extractor_modules") {
                        DiagnosticCategory.EXTRACTOR_FAILURE.name
                    } else if (id == "ffmpeg_profiles") {
                        DiagnosticCategory.FFMPEG_FAILURE.name
                    } else {
                        DiagnosticCategory.FILE_CORRUPTION.name
                    },
                    severity = HealthStatus.CRITICAL.name,
                    issueTitle = if (id == "extractor_modules") {
                        "Extractor integrity & parse failure"
                    } else if (id == "ffmpeg_profiles") {
                        "FFmpeg/FFprobe profile corruption"
                    } else {
                        "Corrupted file detected (SHA-256 mismatch)"
                    },
                    technicalDetail = "File ${sample.name} digest ${sample.actualSha256.take(16)}… ≠ signed ${sample.expectedSha256?.take(16)}…" +
                        (extractorRegexError?.let { "\nParser: $it" } ?: ""),
                    rootCause = "Local byte modification or truncated write broke cryptographic checksum.",
                    recommendedFix = "Replace from signed ${latest.name} ${latest.version} package after ECDSA verification & JSON/regex smoke test.",
                    repairability = Repairability.AUTO_REPAIRABLE.name,
                    isResolved = false,
                )
            } else if (syntaxError != null) {
                reports += DiagnosticReportEntity(
                    id = "diag_init_$id",
                    timestamp = now,
                    componentId = id,
                    componentName = latest.name,
                    category = DiagnosticCategory.RUNTIME_INIT.name,
                    severity = HealthStatus.CRITICAL.name,
                    issueTitle = "Runtime initialization JSON parse error",
                    technicalDetail = syntaxError.orEmpty(),
                    rootCause = "Malformed configuration file prevents clean initialization.",
                    recommendedFix = "Restore verified configuration bundle ${latest.version}.",
                    repairability = Repairability.AUTO_REPAIRABLE.name,
                    isResolved = false,
                )
            }

            if (hasUpdate && corruptedFiles.isEmpty() && missingFiles.isEmpty()) {
                reports += DiagnosticReportEntity(
                    id = "diag_outdated_$id",
                    timestamp = now,
                    componentId = id,
                    componentName = latest.name,
                    category = DiagnosticCategory.OUTDATED_ENGINE.name,
                    severity = HealthStatus.WARNING.name,
                    issueTitle = if (id == "yt_dlp") {
                        "Outdated yt-dlp (${activeVersion} → ${latest.version})"
                    } else {
                        "Signed update available (${activeVersion} → ${latest.version})"
                    },
                    technicalDetail = "Active version $activeVersion is behind manifest stable release ${latest.version} (${latest.updateType}).",
                    rootCause = "Site extractors or runtime modules updated in newer signed manifest ${manifest.manifestVersion}.",
                    recommendedFix = "Apply verified ${latest.updateType.lowercase()} update to ${latest.version} with automatic rollback snapshot.",
                    repairability = Repairability.CONFIRMATION_REQUIRED.name,
                    isResolved = false,
                    linkedJobId = if (id == "yt_dlp") "job_yt_001" else null,
                )
            }

            // Compute status for this engine
            val engineStatus = when {
                missingFiles.isNotEmpty() || corruptedFiles.isNotEmpty() || syntaxError != null || extractorRegexError != null -> HealthStatus.CRITICAL
                hasUpdate -> HealthStatus.WARNING
                else -> HealthStatus.HEALTHY
            }
            val reason = when {
                missingFiles.isNotEmpty() -> "Missing ${missingFiles.size} file(s): ${missingFiles.first().name}"
                corruptedFiles.isNotEmpty() -> "SHA-256 checksum mismatch in ${corruptedFiles.first().name}"
                syntaxError != null -> "JSON initialization error"
                extractorRegexError != null -> "Extractor rule syntax failure"
                hasUpdate -> "Update ${latest.version} ready (${latest.updateType})"
                else -> "SHA-256 & ECDSA verified"
            }

            val assetExists = try {
                fileStore.readAssetBytes(latest.assetFile).isNotEmpty()
            } catch (_: Exception) {
                false
            }

            engines += EngineStatus(
                id = id,
                name = latest.name,
                category = latest.category,
                description = latest.description,
                activeVersion = activeVersion,
                previousVersion = previousSnap?.version ?: prevManifestPkg?.version,
                latestVersion = latest.version,
                abi = latest.abi,
                updateType = latest.updateType,
                packageSizeBytes = latest.sizeBytes,
                activeSha256 = activeSnap?.sha256Hash,
                manifestSha256 = latest.sha256,
                signatureValid = manifest.signatureValid,
                offlineBackupAvailable = assetExists,
                hasUpdate = hasUpdate,
                status = engineStatus,
                statusReason = reason,
                requires = latest.requires,
                filesOnDisk = diskFiles,
            )
        }

        // Cross-engine dependency conflict check (real semver verification)
        var depConflictFound = false
        manifest.packages.filter { it.channel == "stable" }.forEach { pkg ->
            pkg.requires.forEach { (depId, constraint) ->
                val actualVer = activeVersions[depId]
                if (actualVer != null && !verifier.satisfiesConstraint(actualVer, constraint)) {
                    depConflictFound = true
                    reports += DiagnosticReportEntity(
                        id = "diag_dep_${pkg.id}_$depId",
                        timestamp = now,
                        componentId = depId,
                        componentName = pkg.name,
                        category = DiagnosticCategory.DEPENDENCY_CONFLICT.name,
                        severity = HealthStatus.CRITICAL.name,
                        issueTitle = "Dependency conflict: ${pkg.id} needs $depId $constraint",
                        technicalDetail = "Installed $depId version $actualVer does not satisfy constraint '$constraint' required by ${pkg.name}.",
                        rootCause = "Component version drift between engine and supporting package.",
                        recommendedFix = "Upgrade $depId to latest signed version matching constraint $constraint.",
                        repairability = Repairability.AUTO_REPAIRABLE.name,
                        isResolved = false,
                    )
                }
            }
        }

        // Storage & permission diagnostics (real StatFs!)
        val storage = fileStore.storageTelemetry(expectedVaultChecksum)
        if (!storage.engineWritable) {
            reports += DiagnosticReportEntity(
                id = "diag_storage_ro",
                timestamp = now,
                componentId = "storage_system",
                componentName = "App-Private Storage",
                category = DiagnosticCategory.STORAGE_PERMISSION.name,
                severity = HealthStatus.CRITICAL.name,
                issueTitle = "Engine directory is not writable",
                technicalDetail = "Context filesDir/mediax_engine denied write access.",
                rootCause = "OS sandbox storage error or insufficient device quota.",
                recommendedFix = "Free device space and verify app storage permissions in Android Settings.",
                repairability = Repairability.MANUAL_ACTION_REQUIRED.name,
                isResolved = false,
            )
        } else if (storage.deviceFreeBytes < 100L * 1024L * 1024L) {
            reports += DiagnosticReportEntity(
                id = "diag_storage_low",
                timestamp = now,
                componentId = "storage_system",
                componentName = "Device Storage",
                category = DiagnosticCategory.STORAGE_PERMISSION.name,
                severity = HealthStatus.WARNING.name,
                issueTitle = "Low free storage space",
                technicalDetail = "Only ${storage.deviceFreeBytes / (1024 * 1024)} MB free on app storage partition.",
                rootCause = "Atomic rollback snapshots need temporary staging headroom.",
                recommendedFix = "Clear temporary files or free at least 100 MB on device storage.",
                repairability = Repairability.MANUAL_ACTION_REQUIRED.name,
                isResolved = false,
            )
        }

        // Transparent non-repairable failure notices (Section G)
        reports += DiagnosticReportEntity(
            id = "diag_info_drm",
            timestamp = now - 600_000L,
            componentId = "drm_boundary",
            componentName = "DRM-Protected Host",
            category = DiagnosticCategory.DRM_RESTRICTED.name,
            severity = HealthStatus.WARNING.name,
            issueTitle = "DRM-encrypted streams cannot be repaired",
            technicalDetail = "Host drm-cinema.example uses Widevine/FairPlay hardware encryption.",
            rootCause = "Protected commercial media rights cannot be bypassed by extractor updates.",
            recommendedFix = "No automatic repair available. Use the provider's official authorized app.",
            repairability = Repairability.UNSUPPORTED_EXTERNAL.name,
            isResolved = false,
        )

        reports += DiagnosticReportEntity(
            id = "diag_info_apk_boundary",
            timestamp = now - 900_000L,
            componentId = "core_host_runtime",
            componentName = "Core APK Native Host",
            category = DiagnosticCategory.APK_REQUIRED.name,
            severity = HealthStatus.HEALTHY.name,
            issueTitle = "Native binary upgrades require signed APK",
            technicalDetail = "Play Policy forbids runtime replacement of .dex, .jar, or .so executables.",
            rootCause = "Android platform & Google Play Dynamic Code Loading security model.",
            recommendedFix = "Declarative configs, extractors, and scripts update in-app; core binaries update via store APK.",
            repairability = Repairability.MANUAL_ACTION_REQUIRED.name,
            isResolved = false,
        )

        if (!networkTelemetry.tlsReachable) {
            reports += DiagnosticReportEntity(
                id = "diag_net_offline_fallback",
                timestamp = now,
                componentId = "network_sync",
                componentName = "HTTPS Update Endpoint",
                category = DiagnosticCategory.NETWORK.name,
                severity = HealthStatus.WARNING.name,
                issueTitle = "Remote HTTPS manifest unreachable — offline vault active",
                technicalDetail = networkTelemetry.probeDetail,
                rootCause = "Endpoint offline, DNS unresolved, or remote server maintenance.",
                recommendedFix = "Automatic repair continues using verified offline recovery bundles.",
                repairability = Repairability.UNSUPPORTED_EXTERNAL.name,
                isResolved = false,
            )
        }

        // Actual Embedded Runtime Verification (never claim HEALTHY when critical runtimes are missing/broken!)
        val runtimeCriticalMissing = mutableListOf<String>()
        val runtimeDegraded = mutableListOf<String>()
        if (runtimeProbe != null) {
            if (!runtimeProbe.pythonAvailable) {
                runtimeCriticalMissing += "CPython"
                reports += DiagnosticReportEntity(
                    id = "diag_rt_cpython_failed",
                    timestamp = now,
                    componentId = "python_runtime_pkgs",
                    componentName = "CPython Runtime",
                    category = DiagnosticCategory.RUNTIME_INIT.name,
                    severity = HealthStatus.CRITICAL.name,
                    issueTitle = "CPython runtime initialization failed",
                    technicalDetail = runtimeProbe.initError ?: "Python runtime is not started or unavailable.",
                    rootCause = "Native Python initialization did not complete cleanly in this process.",
                    recommendedFix = "Run Embedded Runtime Self-Test. If persistent, reinstall the signed APK build containing libpython3.11.so.",
                    repairability = Repairability.MANUAL_ACTION_REQUIRED.name,
                    isResolved = false,
                )
            } else {
                if (!runtimeProbe.isYtDlpReady) {
                    val ytErr = runtimeProbe.packages.firstOrNull { it.moduleName == "yt_dlp" }?.error
                    runtimeCriticalMissing += "yt-dlp"
                    reports += DiagnosticReportEntity(
                        id = "diag_rt_ytdlp_missing",
                        timestamp = now,
                        componentId = "yt_dlp",
                        componentName = "yt-dlp Engine",
                        category = DiagnosticCategory.PYTHON_MODULE.name,
                        severity = HealthStatus.CRITICAL.name,
                        issueTitle = "Executable yt-dlp module missing or unimportable",
                        technicalDetail = ytErr ?: "yt_dlp import or YoutubeDL instantiation failed.",
                        rootCause = "A JSON manifest alone is not an executable downloader engine.",
                        recommendedFix = "Verify the APK bundles genuine yt_dlp inside Chaquopy requirements and run Self-Test.",
                        repairability = Repairability.MANUAL_ACTION_REQUIRED.name,
                        isResolved = false,
                    )
                }
                if (!runtimeProbe.isYtDlpEjsReady) {
                    val ejsErr = runtimeProbe.packages.firstOrNull { it.moduleName == "yt_dlp_ejs" }?.error
                    runtimeDegraded += "yt-dlp-ejs"
                    reports += DiagnosticReportEntity(
                        id = "diag_rt_ytdlp_ejs_missing",
                        timestamp = now,
                        componentId = "yt_dlp",
                        componentName = "yt-dlp-ejs Challenge Solver",
                        category = DiagnosticCategory.PYTHON_MODULE.name,
                        severity = HealthStatus.WARNING.name,
                        issueTitle = "yt-dlp-ejs solver scripts missing or failed check",
                        technicalDetail = ejsErr ?: "core.min.js / lib.min.js could not be verified.",
                        rootCause = "JS challenge solving may fail on sites requiring EJS solvers.",
                        recommendedFix = "Reinstall the signed APK build including yt-dlp-ejs.",
                        repairability = Repairability.MANUAL_ACTION_REQUIRED.name,
                        isResolved = false,
                    )
                }
                if (!runtimeProbe.isQuickJsReady) {
                    val qjsErr = runtimeProbe.binaries.firstOrNull { it.key == "quickjs" }?.error
                    runtimeDegraded += "QuickJS"
                    reports += DiagnosticReportEntity(
                        id = "diag_rt_quickjs_failed",
                        timestamp = now,
                        componentId = "core_host_runtime",
                        componentName = "QuickJS Runtime",
                        category = DiagnosticCategory.RUNTIME_INIT.name,
                        severity = HealthStatus.WARNING.name,
                        issueTitle = "QuickJS execution verification failed",
                        technicalDetail = qjsErr ?: "QuickJS failed eval(1+1)==2 check.",
                        rootCause = "Missing execute permission, wrong ABI, or unbundled libqjs.so.",
                        recommendedFix = "Verify arm64-v8a / x86_64 libqjs.so packaging in the APK.",
                        repairability = Repairability.MANUAL_ACTION_REQUIRED.name,
                        isResolved = false,
                    )
                }
                if (!runtimeProbe.isFfmpegReady) {
                    val ffErr = runtimeProbe.binaries.firstOrNull { it.key == "ffmpeg" }?.error
                    runtimeDegraded += "FFmpeg"
                    reports += DiagnosticReportEntity(
                        id = "diag_rt_ffmpeg_failed",
                        timestamp = now,
                        componentId = "ffmpeg_profiles",
                        componentName = "FFmpeg",
                        category = DiagnosticCategory.FFMPEG_FAILURE.name,
                        severity = HealthStatus.WARNING.name,
                        issueTitle = "FFmpeg runtime smoke test failed",
                        technicalDetail = ffErr ?: runtimeProbe.ffmpegInitError ?: "FFmpeg executable unavailable.",
                        rootCause = "FFmpeg binary or shared libraries failed to initialize or execute.",
                        recommendedFix = "Ensure youtubedl-android ffmpeg init completes and APK includes native libs for device ABI.",
                        repairability = Repairability.MANUAL_ACTION_REQUIRED.name,
                        isResolved = false,
                    )
                }
                if (!runtimeProbe.isFfprobeReady) {
                    val fpErr = runtimeProbe.binaries.firstOrNull { it.key == "ffprobe" }?.error
                    runtimeDegraded += "FFprobe"
                    reports += DiagnosticReportEntity(
                        id = "diag_rt_ffprobe_failed",
                        timestamp = now,
                        componentId = "ffmpeg_profiles",
                        componentName = "FFprobe",
                        category = DiagnosticCategory.FFMPEG_FAILURE.name,
                        severity = HealthStatus.WARNING.name,
                        issueTitle = "FFprobe execution check failed",
                        technicalDetail = fpErr ?: "FFprobe executable unavailable.",
                        rootCause = "FFprobe binary missing or failed to execute.",
                        recommendedFix = "Ensure native libffprobe.so and ffmpeg shared libraries are packaged.",
                        repairability = Repairability.MANUAL_ACTION_REQUIRED.name,
                        isResolved = false,
                    )
                }
                val optionalMissing = runtimeProbe.packages.filter {
                    it.moduleName in setOf("gallery_dl", "streamlink", "you_get") && !it.available
                }
                if (optionalMissing.isNotEmpty()) {
                    runtimeDegraded += optionalMissing.map { it.displayName }
                }
            }
        }

        dao.clearReports()
        dao.upsertReports(reports)

        val runtimeStatus = when {
            runtimeProbe == null -> HealthStatus.UNKNOWN
            !runtimeProbe.pythonAvailable -> HealthStatus.CRITICAL
            engines.filter { it.category == "RUNTIME" || it.category == "CONFIG" }.any { it.status == HealthStatus.CRITICAL } -> HealthStatus.CRITICAL
            runtimeDegraded.contains("QuickJS") -> HealthStatus.WARNING
            engines.filter { it.category == "RUNTIME" || it.category == "CONFIG" }.any { it.status == HealthStatus.WARNING } -> HealthStatus.WARNING
            else -> HealthStatus.HEALTHY
        }
        val engineHealth = when {
            runtimeProbe == null -> HealthStatus.UNKNOWN
            !runtimeProbe.isYtDlpReady -> HealthStatus.CRITICAL
            engines.filter { it.category == "ENGINE" || it.category == "EXTRACTOR" || it.category == "MEDIA" }.any { it.status == HealthStatus.CRITICAL } -> HealthStatus.CRITICAL
            runtimeDegraded.any { it != "QuickJS" } -> HealthStatus.WARNING
            engines.filter { it.category == "ENGINE" || it.category == "EXTRACTOR" || it.category == "MEDIA" }.any { it.status == HealthStatus.WARNING } -> HealthStatus.WARNING
            else -> HealthStatus.HEALTHY
        }
        val depHealth = if (depConflictFound) HealthStatus.CRITICAL else HealthStatus.HEALTHY
        val storageHealth = when {
            !storage.engineWritable || !storage.vaultIntact -> HealthStatus.CRITICAL
            storage.deviceFreeBytes < 100L * 1024L * 1024L -> HealthStatus.WARNING
            else -> HealthStatus.HEALTHY
        }
        val netHealth = when {
            !networkTelemetry.isConnected -> HealthStatus.CRITICAL
            !networkTelemetry.tlsReachable -> HealthStatus.WARNING
            else -> HealthStatus.HEALTHY
        }

        val repairableCount = reports.count {
            it.repairability == Repairability.AUTO_REPAIRABLE.name ||
                it.repairability == Repairability.CONFIRMATION_REQUIRED.name
        }
        val manualCount = reports.count {
            it.repairability == Repairability.MANUAL_ACTION_REQUIRED.name ||
                it.repairability == Repairability.UNSUPPORTED_EXTERNAL.name
        }
        val realManualCount = reports.count {
            !it.isResolved &&
                it.id != "diag_info_drm" &&
                it.id != "diag_info_apk_boundary" &&
                it.id != "diag_net_offline_fallback" &&
                it.repairability == Repairability.MANUAL_ACTION_REQUIRED.name
        } + if (!storage.vaultIntact) 1 else 0
        val updatesCount = engines.count { it.hasUpdate }

        val criticalDeduction = engines.count { it.status == HealthStatus.CRITICAL } * 18 +
            (if (depConflictFound) 15 else 0) +
            (runtimeCriticalMissing.size * 25)
        val warningDeduction = engines.count { it.status == HealthStatus.WARNING } * 6 +
            (runtimeDegraded.size * 8)
        val score = (100 - criticalDeduction - warningDeduction).coerceIn(10, 100)

        val healthLevel = when {
            isInstalling -> RuntimeHealthLevel.INSTALLING
            isRepairing -> RuntimeHealthLevel.REPAIRING
            consentPending && (runtimeProbe == null || !runtimeProbe.isFullEngineReady) -> RuntimeHealthLevel.PENDING
            runtimeCriticalMissing.isNotEmpty() || !storage.engineWritable || !storage.vaultIntact -> RuntimeHealthLevel.UNHEALTHY
            engines.any { it.status == HealthStatus.CRITICAL } || depConflictFound -> RuntimeHealthLevel.UNHEALTHY
            runtimeProbe == null -> RuntimeHealthLevel.DEGRADED
            runtimeDegraded.isNotEmpty() || engines.any { it.status == HealthStatus.WARNING } || realManualCount > 0 -> RuntimeHealthLevel.DEGRADED
            else -> RuntimeHealthLevel.HEALTHY
        }

        val overall = when (healthLevel) {
            RuntimeHealthLevel.HEALTHY -> HealthStatus.HEALTHY
            RuntimeHealthLevel.DEGRADED, RuntimeHealthLevel.REPAIRING, RuntimeHealthLevel.INSTALLING -> HealthStatus.WARNING
            RuntimeHealthLevel.PENDING -> HealthStatus.UNKNOWN
            RuntimeHealthLevel.UNHEALTHY -> HealthStatus.CRITICAL
        }

        FullDiagnosticSnapshot(
            engines = engines,
            reports = reports,
            storage = storage,
            summary = SystemHealthSummary(
                overallScore = score,
                overallStatus = overall,
                runtimeStatus = runtimeStatus,
                engineStatus = engineHealth,
                dependencyStatus = depHealth,
                storageStatus = storageHealth,
                networkStatus = netHealth,
                autoRepairableCount = repairableCount,
                manualActionCount = manualCount,
                realManualIssueCount = realManualCount,
                updatesAvailableCount = updatesCount,
                lastScanEpochMs = now,
                overallHealthLevel = healthLevel,
                criticalRuntimeMissingCount = runtimeCriticalMissing.size,
            ),
        )
    }

    /**
     * Real filesystem smoke test executed against staging before atomic promotion.
     */
    fun smokeTestStaging(componentId: String): Pair<Boolean, String> {
        val stage = fileStore.stagingComponentDir(componentId)
        val files = stage.listFiles()?.filter { it.isFile }.orEmpty()
        if (files.isEmpty()) return false to "Staged directory is empty"

        return try {
            files.forEach { file ->
                if (file.name.endsWith(".json")) {
                    val obj = JSONObject(file.readText())
                    if (componentId == "extractor_modules" && file.name == "extractors.json") {
                        val rules = obj.getJSONArray("rules")
                        for (i in 0 until rules.length()) {
                            Pattern.compile(rules.getJSONObject(i).getString("pattern"))
                        }
                    }
                    if (componentId == "engine_configs" && file.name == "global.json") {
                        check(obj.optBoolean("https_only", false)) { "HTTPS-only flag must remain enabled" }
                    }
                    if (componentId == "ffmpeg_profiles" && file.name == "codecs.json") {
                        check(obj.getJSONArray("video").length() > 0) { "Codec table cannot be empty" }
                    }
                }
            }
            true to "Passed syntax, schema, and extractor regex tests (${files.size} files)"
        } catch (e: Exception) {
            false to "Smoke test failed: ${e.message ?: "invalid package payload"}"
        }
    }

    // Real Sandbox Self-Test Fault Injectors (to demonstrate detection & repair on live files)
    suspend fun injectCorruptExtractor(): String = withContext(Dispatchers.IO) {
        val f = File(fileStore.activeComponentDir("extractor_modules"), "extractors.json")
        if (f.exists()) f.appendText("\n{BAD_BYTE_INJECTION}")
        "Injected real byte corruption into active extractor_modules/extractors.json"
    }

    suspend fun injectMissingPythonModule(): String = withContext(Dispatchers.IO) {
        val f = File(fileStore.activeComponentDir("python_runtime_pkgs"), "mutagen.mod.json")
        if (f.exists()) f.delete()
        "Removed mutagen.mod.json from active python_runtime_pkgs/"
    }

    suspend fun injectFfmpegProfileFault(): String = withContext(Dispatchers.IO) {
        val f = File(fileStore.activeComponentDir("ffmpeg_profiles"), "codecs.json")
        if (f.exists()) f.writeText("""{"video":[],"audio":[]}""")
        "Corrupted active ffmpeg_profiles/codecs.json with empty codec table"
    }

    suspend fun injectDependencyDowngrade(manifest: SignedManifest): String = withContext(Dispatchers.IO) {
        val prev = manifest.previousPackageFor("python_runtime_pkgs") ?: return@withContext "No previous version found"
        val prevBytes = fileStore.readAssetBytes(prev.assetFile)
        fileStore.extractZipToStaging("python_runtime_pkgs", prevBytes)
        fileStore.promoteStagingAtomic("python_runtime_pkgs", preserveCurrentAsPrevious = true)
        dao.upsertSnapshot(
            EngineSnapshotEntity(
                snapshotKey = "python_runtime_pkgs@${prev.version}",
                componentId = "python_runtime_pkgs",
                version = prev.version,
                installPath = fileStore.activeComponentDir("python_runtime_pkgs").absolutePath,
                sha256Hash = prev.sha256,
                signatureB64 = prev.signature,
                abi = prev.abi,
                installedAt = System.currentTimeMillis(),
                isActive = true,
                isPrevious = false,
            ),
        )
        "Downgraded python_runtime_pkgs to ${prev.version} (outdated)"
    }
}
