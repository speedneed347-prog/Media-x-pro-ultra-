package com.example.core.archive

import android.content.Context

enum class ArchiveState(val label: String, val isTerminal: Boolean, val isRetryable: Boolean) {
    PENDING("Pending", isTerminal = false, isRetryable = true),
    EXTRACTING("Extracting audio…", isTerminal = false, isRetryable = true),
    ENCODING("Encoding AAC-LC…", isTerminal = false, isRetryable = true),
    WAITING_FOR_NETWORK("Waiting for network", isTerminal = false, isRetryable = true),
    CREATING_REPOSITORY("Preparing repository…", isTerminal = false, isRetryable = true),
    UPLOADING_AUDIO("Uploading audio…", isTerminal = false, isRetryable = true),
    UPLOADING_THUMBNAIL("Uploading thumbnail…", isTerminal = false, isRetryable = true),
    UPLOADING_METADATA("Updating metadata & index…", isTerminal = false, isRetryable = true),
    SYNCING_LIBRARY("Syncing library…", isTerminal = false, isRetryable = true),
    COMPLETED("Archived", isTerminal = true, isRetryable = false),
    FAILED("Failed", isTerminal = false, isRetryable = true),
    CANCELLED("Cancelled", isTerminal = true, isRetryable = false);

    companion object {
        fun fromName(name: String?): ArchiveState =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: PENDING

        fun canTransition(from: ArchiveState, to: ArchiveState): Boolean {
            if (from == to) return true
            if (from == COMPLETED) return false
            if (to == FAILED || to == CANCELLED || to == WAITING_FOR_NETWORK) return true
            if (from == FAILED || from == WAITING_FOR_NETWORK) {
                return to != CANCELLED
            }
            if (from == CANCELLED) return to == PENDING
            return to.ordinal >= from.ordinal || to == PENDING
        }
    }
}

enum class ArchiveQualityPreset(
    val id: String,
    val label: String,
    val bitrateKbps: Int,
    val codecLabel: String,
    val description: String,
) {
    EFFICIENT(
        id = "EFFICIENT",
        label = "Efficient",
        bitrateKbps = 96,
        codecLabel = "AAC-LC",
        description = "M4A AAC-LC 96 kbps — smallest size, balanced music clarity (Default)",
    ),
    BALANCED(
        id = "BALANCED",
        label = "Balanced",
        bitrateKbps = 128,
        codecLabel = "AAC-LC",
        description = "M4A AAC-LC 128 kbps — higher clarity, moderate size",
    ),
    ORIGINAL(
        id = "ORIGINAL",
        label = "Original",
        bitrateKbps = 192,
        codecLabel = "AAC-LC / Copy",
        description = "Copies compatible M4A/AAC stream directly, or encodes at 192 kbps",
    );

    companion object {
        fun fromId(id: String?): ArchiveQualityPreset =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: EFFICIENT
    }
}

data class AudioArchiveSettings(
    val enabled: Boolean = false,
    val autoArchiveOnYouTubeDownload: Boolean = true,
    val qualityPreset: ArchiveQualityPreset = ArchiveQualityPreset.EFFICIENT,
    val autoLibrarySync: Boolean = true,
    val wifiOnlyUpload: Boolean = true,
    val wifiOnlyOfflineDownload: Boolean = true,
    val autoThumbnailUpload: Boolean = true,
    val publicConsentAccepted: Boolean = false,
    val publicConsentAcceptedAtMs: Long = 0L,
    val backendBaseUrl: String = "",
    val githubOwnerHint: String = "",
) {
    val isReadyForPublicUploads: Boolean
        get() = enabled && publicConsentAccepted && backendBaseUrl.trim().startsWith("https://")

    val hasConfiguredBackend: Boolean
        get() = isValidHttpsBackendUrl(backendBaseUrl)

    companion object {
        fun isValidHttpsBackendUrl(raw: String): Boolean {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return false
            return runCatching {
                val uri = java.net.URI(trimmed)
                val host = uri.host?.lowercase() ?: return@runCatching false
                uri.scheme.equals("https", ignoreCase = true) &&
                    host.contains('.') &&
                    host != "localhost" &&
                    host != "127.0.0.1" &&
                    !host.startsWith("10.") &&
                    !host.startsWith("192.168.") &&
                    !host.startsWith("169.254.")
            }.getOrDefault(false)
        }
    }
}

class AudioArchiveSettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun read(): AudioArchiveSettings {
        val consentAccepted = prefs.getBoolean(KEY_PUBLIC_CONSENT, false)
        val rawEnabled = prefs.getBoolean(KEY_ENABLED, false)
        return AudioArchiveSettings(
            enabled = rawEnabled && consentAccepted,
            autoArchiveOnYouTubeDownload = prefs.getBoolean(KEY_AUTO_ARCHIVE, true),
            qualityPreset = ArchiveQualityPreset.fromId(prefs.getString(KEY_QUALITY, ArchiveQualityPreset.EFFICIENT.id)),
            autoLibrarySync = prefs.getBoolean(KEY_AUTO_SYNC, true),
            wifiOnlyUpload = prefs.getBoolean(KEY_WIFI_ONLY_UPLOAD, true),
            wifiOnlyOfflineDownload = prefs.getBoolean(KEY_WIFI_ONLY_OFFLINE_DL, true),
            autoThumbnailUpload = prefs.getBoolean(KEY_AUTO_THUMBNAIL, true),
            publicConsentAccepted = consentAccepted,
            publicConsentAcceptedAtMs = prefs.getLong(KEY_PUBLIC_CONSENT_AT, 0L),
            backendBaseUrl = prefs.getString(KEY_BACKEND_URL, "").orEmpty(),
            githubOwnerHint = prefs.getString(KEY_GITHUB_OWNER, "").orEmpty(),
        )
    }

    fun write(settings: AudioArchiveSettings) {
        val safeEnabled = settings.enabled && settings.publicConsentAccepted
        prefs.edit()
            .putBoolean(KEY_ENABLED, safeEnabled)
            .putBoolean(KEY_AUTO_ARCHIVE, settings.autoArchiveOnYouTubeDownload)
            .putString(KEY_QUALITY, settings.qualityPreset.id)
            .putBoolean(KEY_AUTO_SYNC, settings.autoLibrarySync)
            .putBoolean(KEY_WIFI_ONLY_UPLOAD, settings.wifiOnlyUpload)
            .putBoolean(KEY_WIFI_ONLY_OFFLINE_DL, settings.wifiOnlyOfflineDownload)
            .putBoolean(KEY_AUTO_THUMBNAIL, settings.autoThumbnailUpload)
            .putBoolean(KEY_PUBLIC_CONSENT, settings.publicConsentAccepted)
            .putLong(KEY_PUBLIC_CONSENT_AT, settings.publicConsentAcceptedAtMs)
            .putString(KEY_BACKEND_URL, settings.backendBaseUrl.trim().trimEnd('/'))
            .putString(KEY_GITHUB_OWNER, settings.githubOwnerHint.trim())
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "mediax_prefs"
        private const val KEY_ENABLED = "archive_enabled"
        private const val KEY_AUTO_ARCHIVE = "archive_auto_on_yt_dl"
        private const val KEY_QUALITY = "archive_quality_preset"
        private const val KEY_AUTO_SYNC = "archive_auto_sync"
        private const val KEY_WIFI_ONLY_UPLOAD = "archive_wifi_only_upload"
        private const val KEY_WIFI_ONLY_OFFLINE_DL = "archive_wifi_only_offline_dl"
        private const val KEY_AUTO_THUMBNAIL = "archive_auto_thumbnail"
        private const val KEY_PUBLIC_CONSENT = "archive_public_consent_accepted"
        private const val KEY_PUBLIC_CONSENT_AT = "archive_public_consent_at_ms"
        private const val KEY_BACKEND_URL = "archive_backend_base_url"
        private const val KEY_GITHUB_OWNER = "archive_github_owner_hint"
    }
}

sealed class ArchiveBackendResult<out T> {
    data class Success<T>(val data: T) : ArchiveBackendResult<T>()
    data class RateLimited(val retryAfterSeconds: Long, val message: String) : ArchiveBackendResult<Nothing>()
    data class Conflict(val message: String) : ArchiveBackendResult<Nothing>()
    data class Error(val httpCode: Int?, val message: String, val retryable: Boolean) : ArchiveBackendResult<Nothing>()
}
