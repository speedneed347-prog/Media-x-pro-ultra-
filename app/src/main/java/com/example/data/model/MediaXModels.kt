package com.example.data.model

enum class HealthStatus {
    HEALTHY,
    WARNING,
    CRITICAL,
    UNKNOWN,
}

enum class RuntimeHealthLevel(val label: String) {
    HEALTHY("HEALTHY"),
    DEGRADED("DEGRADED"),
    UNHEALTHY("UNHEALTHY"),
    INSTALLING("INSTALLING"),
    REPAIRING("REPAIRING"),
    PENDING("PENDING"),
}

enum class Repairability {
    AUTO_REPAIRABLE,
    CONFIRMATION_REQUIRED,
    MANUAL_ACTION_REQUIRED,
    UNSUPPORTED_EXTERNAL,
}

enum class DiagnosticCategory {
    PYTHON_MODULE,
    FILE_CORRUPTION,
    OUTDATED_ENGINE,
    FFMPEG_FAILURE,
    DEPENDENCY_CONFLICT,
    RUNTIME_INIT,
    EXTRACTOR_FAILURE,
    STORAGE_PERMISSION,
    NETWORK,
    APK_REQUIRED,
    DRM_RESTRICTED,
    EXTERNAL_SERVER,
}

enum class ActionType {
    DIAGNOSE,
    REPAIR,
    UPDATE,
    ROLLBACK,
    VERIFY,
    SELF_TEST,
}

enum class RepairOutcome {
    SUCCESS,
    ROLLED_BACK,
    FAILED,
    BLOCKED,
}

data class SignedPackageEntry(
    val id: String,
    val name: String,
    val category: String,
    val version: String,
    val channel: String,
    val abi: String,
    val updateType: String,
    val assetFile: String,
    val sizeBytes: Long,
    val sha256: String,
    val signature: String,
    val requires: Map<String, String>,
    val description: String,
    val fileHashes: Map<String, String>,
)

data class SignedManifest(
    val manifestVersion: String,
    val generatedAtEpochMs: Long,
    val minAppVersionCode: Int,
    val keyId: String,
    val algorithm: String,
    val httpsEndpoint: String,
    val signatureValid: Boolean,
    val verificationNote: String,
    val rawSignatureB64: String,
    val packages: List<SignedPackageEntry>,
) {
    fun latestPackageFor(id: String): SignedPackageEntry? =
        packages.firstOrNull { it.id == id && it.channel == "stable" }

    fun previousPackageFor(id: String): SignedPackageEntry? =
        packages.firstOrNull { it.id == id && it.channel == "previous" }

    fun findPackage(id: String, version: String): SignedPackageEntry? =
        packages.firstOrNull { it.id == id && it.version == version }
}

data class EngineStatus(
    val id: String,
    val name: String,
    val category: String,
    val description: String,
    val activeVersion: String?,
    val previousVersion: String?,
    val latestVersion: String,
    val abi: String,
    val updateType: String,
    val packageSizeBytes: Long,
    val activeSha256: String?,
    val manifestSha256: String,
    val signatureValid: Boolean,
    val offlineBackupAvailable: Boolean,
    val hasUpdate: Boolean,
    val status: HealthStatus,
    val statusReason: String,
    val requires: Map<String, String>,
    val filesOnDisk: List<EngineDiskFile>,
)

data class EngineDiskFile(
    val name: String,
    val sizeBytes: Long,
    val actualSha256: String,
    val expectedSha256: String?,
    val integrityOk: Boolean,
)

data class StorageTelemetry(
    val deviceTotalBytes: Long,
    val deviceFreeBytes: Long,
    val activeEngineBytes: Long,
    val previousBackupBytes: Long,
    val stagingBytes: Long,
    val vaultBytes: Long,
    val vaultFileCount: Int,
    val vaultChecksum: String,
    val vaultIntact: Boolean,
    val engineWritable: Boolean,
)

data class NetworkTelemetry(
    val isConnected: Boolean,
    val isValidated: Boolean,
    val isMetered: Boolean,
    val transportType: String,
    val httpsEndpoint: String,
    val dnsResolved: Boolean,
    val tlsReachable: Boolean,
    val latencyMs: Long?,
    val probeDetail: String,
    val usingOfflineFallback: Boolean,
    val checkedAtEpochMs: Long,
)

data class RepairStageStep(
    val title: String,
    val status: StageStatus,
    val detail: String = "",
)

enum class StageStatus {
    PENDING,
    RUNNING,
    PASSED,
    FAILED,
    SKIPPED,
}

data class PendingConfirmation(
    val title: String,
    val summary: String,
    val targetComponentIds: List<String>,
    val isRollback: Boolean = false,
    val isRepairAll: Boolean = false,
    val targetVersion: String? = null,
    val deliverySource: String = "Signed Offline Recovery Vault",
    val totalSizeBytes: Long = 0L,
    val updateType: String = "INCREMENTAL",
    val abi: String = "universal",
    val warningNote: String? = null,
)

data class SystemHealthSummary(
    val overallScore: Int,
    val overallStatus: HealthStatus,
    val runtimeStatus: HealthStatus,
    val engineStatus: HealthStatus,
    val dependencyStatus: HealthStatus,
    val storageStatus: HealthStatus,
    val networkStatus: HealthStatus,
    val autoRepairableCount: Int,
    val manualActionCount: Int,
    val realManualIssueCount: Int = 0,
    val updatesAvailableCount: Int,
    val lastScanEpochMs: Long,
    val overallHealthLevel: RuntimeHealthLevel = RuntimeHealthLevel.UNHEALTHY,
    val criticalRuntimeMissingCount: Int = 0,
)

enum class MainDestination {
    EXTRACT,
    HEALTH,
    ENGINES,
    DIAGNOSTICS,
    HISTORY,
    SECURITY,
}
