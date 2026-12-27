package com.example.core.recovery

enum class FailureStage(val label: String) {
    METADATA_EXTRACTION("Metadata Extraction"),
    MEDIA_DOWNLOAD("Media Download"),
    VERIFICATION_PROBE("Verification Probe"),
}

enum class HttpRestrictionType(val label: String) {
    NONE("No Restriction"),
    HTTP_403_FORBIDDEN("HTTP 403 Forbidden"),
    HTTP_429_RATE_LIMITED("HTTP 429 Too Many Requests"),
    URL_EXPIRED("Signed Media URL Expired"),
    PO_TOKEN_REQUIRED("PO Token Required"),
    AUTH_COOKIE_REQUIRED("Authorization / Cookies Required"),
    OUTDATED_EXTRACTOR("Outdated yt-dlp / Extractor"),
    HEADER_CONFIG_MISMATCH("Request Header / Client Mismatch"),
    DRM_OR_UNSUPPORTED("DRM / Unsupported Access Restriction"),
}

enum class RecoveryCorrection(val label: String) {
    NONE("No correction applied"),
    REFRESHED_METADATA("Refreshed metadata & stream URL"),
    UPDATED_YTDLP("Updated yt-dlp via signed manifest"),
    NORMALIZED_HEADERS("Validated & normalized client headers"),
    APPLIED_USER_COOKIES("Applied user-supplied authorized cookies"),
    APPLIED_PO_TOKEN_PROVIDER("Configured supported PO Token provider"),
}

data class YouTubeAuthConfig(
    val poTokenProviderUrl: String? = null,
    val cookieDomainCount: Int = 0,
    val cookieEntryCount: Int = 0,
    val cookieUpdatedAtMs: Long? = null,
) {
    val hasCookies: Boolean get() = cookieEntryCount > 0
    val hasPoTokenProvider: Boolean get() = !poTokenProviderUrl.isNullOrBlank()
}

data class Http403DiagnosticReport(
    val id: String,
    val stage: FailureStage,
    val domain: String,
    val sanitizedUrl: String,
    val httpStatusCode: Int?,
    val restrictionType: HttpRestrictionType,
    val ytDlpVersion: String,
    val ytDlpOutdated: Boolean,
    val extractorVersion: String,
    val urlExpired: Boolean,
    val expiresAtEpochSec: Long?,
    val headerIssues: List<String>,
    val poTokenDetected: Boolean,
    val poTokenProviderConfigured: Boolean,
    val cookieSupplied: Boolean,
    val retryAfterSec: Long?,
    val retryAttempt: Int,
    val correctionApplied: RecoveryCorrection = RecoveryCorrection.NONE,
    val rootCause: String,
    val recommendedAction: String,
    val isFixableInApp: Boolean,
    val verifiedWorking: Boolean = false,
    val timestampEpochMs: Long = System.currentTimeMillis(),
) {
    fun toSanitizedReportText(): String = buildString {
        appendLine("MediaX HTTP Diagnostic Report")
        appendLine("─────────────────────────────")
        appendLine("Stage: ${stage.label}")
        appendLine("Status: ${httpStatusCode ?: "N/A"} (${restrictionType.label})")
        appendLine("Domain: $domain")
        appendLine("URL (sanitized): $sanitizedUrl")
        appendLine("yt-dlp version: $ytDlpVersion${if (ytDlpOutdated) " (outdated)" else ""}")
        appendLine("Extractor version: $extractorVersion")
        appendLine("URL expired: $urlExpired${expiresAtEpochSec?.let { " (exp=$it)" } ?: ""}")
        appendLine("Header issues: ${if (headerIssues.isEmpty()) "None" else headerIssues.joinToString("; ")}")
        appendLine("PO Token required: $poTokenDetected (provider configured: $poTokenProviderConfigured)")
        appendLine("Authorized cookies supplied: $cookieSupplied (values redacted)")
        if (retryAfterSec != null) appendLine("Retry-After: ${retryAfterSec}s")
        appendLine("Correction applied: ${correctionApplied.label}")
        appendLine("Verified working: $verifiedWorking")
        appendLine("Retry attempt: $retryAttempt")
        appendLine("Root cause: $rootCause")
        appendLine("Recommended action: $recommendedAction")
    }
}
