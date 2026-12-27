package com.example.core.engine

import com.example.core.manifest.UpstreamDeliveryMode

enum class SetupConsentState {
    NOT_ASKED,
    ACCEPTED,
    DECLINED,
}

enum class EngineInstallState(val label: String) {
    NOT_INSTALLED("Not installed"),
    DOWNLOADING("Downloading"),
    VERIFYING("Verifying"),
    INSTALLING("Installing"),
    READY("Ready"),
    PENDING_RESTART("Restart required"),
    UPDATE_AVAILABLE("Update available"),
    REPAIRING("Repairing"),
    FAILED("Failed"),
    UNAVAILABLE_ANDROID("APK-bound / Unavailable"),
}

data class ExternalEngineRecord(
    val id: String,
    val displayName: String,
    val isCore: Boolean,
    val deliveryMode: UpstreamDeliveryMode,
    val installedVersion: String?,
    val availableVersion: String?,
    val state: EngineInstallState,
    val estimatedBytes: Long,
    val downloadedBytes: Long = 0L,
    val sha256Verified: Boolean = false,
    val signatureVerified: Boolean = false,
    val verifiedExecutable: Boolean = false,
    val lastHealthCheckMs: Long = 0L,
    val officialSourceUrl: String,
    val detail: String,
    val errorMessage: String? = null,
)

data class SetupProgressState(
    val isRunning: Boolean = false,
    val isComplete: Boolean = false,
    val phaseLabel: String = "Idle",
    val currentComponentName: String = "",
    val progressFraction: Float = 0f,
    val speedBytesPerSec: Long = 0L,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val verificationStatus: String = "Pending",
    val installStatus: String = "Pending",
    val errorDetail: String? = null,
) {
    val remainingBytes: Long
        get() = (totalBytes - downloadedBytes).coerceAtLeast(0L)
}

data class SetupSummaryPlan(
    val requiredComponentNames: List<String>,
    val downloadableComponentIds: List<String>,
    val estimatedDownloadBytes: Long,
    val recommendedFreeStorageBytes: Long,
    val isMeteredNetwork: Boolean,
    val networkLabel: String,
    val deviceFreeBytes: Long,
)
