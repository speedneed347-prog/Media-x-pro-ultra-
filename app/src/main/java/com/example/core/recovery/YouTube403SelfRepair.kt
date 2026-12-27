package com.example.core.recovery

import com.example.core.storage.EngineFileStore
import com.example.data.local.DiagnosticReportEntity
import com.example.data.local.MediaXDao
import com.example.data.model.DiagnosticCategory
import com.example.data.model.HealthStatus
import com.example.data.model.Repairability
import com.example.data.model.SignedManifest
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.net.URLDecoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.min

/**
 * Dedicated diagnostic and recovery engine for YouTube HTTP 403 / HTTP 429 failures.
 *
 * Strictly obeys security rules:
 * - Uses default TLS/certificate verification (never disables trust managers).
 * - Never fabricates authentication or PO tokens.
 * - Redacts sensitive query parameters and never logs cookie values.
 * - Never retries an unchanged rejected request blindly.
 * - Never marks a failure resolved until a real HTTP probe returns 200 or 206.
 */
class YouTube403SelfRepair(
    private val fileStore: EngineFileStore,
    private val authStore: YouTubeAuthConfigStore? = null,
) {
    private val probeClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val sensitiveQueryParams = setOf(
        "sig", "signature", "lsig", "s", "pot", "po_token", "token",
        "key", "api_key", "apikey", "auth", "authorization", "cookie",
        "sid", "sapisid", "hsid", "ssid", "ip", "ipbypass",
    )

    private val youTubeDomains = setOf(
        "youtube.com", "youtu.be", "googlevideo.com", "youtube-nocookie.com",
    )

    fun isYouTubeRelatedUrl(url: String): Boolean {
        val host = extractDomain(url)
        return youTubeDomains.any { host == it || host.endsWith(".$it") }
    }

    fun extractDomain(rawUrl: String): String {
        return runCatching {
            URI(rawUrl.trim()).host?.lowercase(Locale.ROOT).orEmpty()
        }.getOrDefault("").ifBlank { "unknown-host" }
    }

    /**
     * Strips sensitive signature/token/auth query parameters so diagnostic reports are safe to share.
     */
    fun sanitizeUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return trimmed.substringBefore('?')
        val query = uri.rawQuery ?: return "${uri.scheme ?: "https"}://${uri.host.orEmpty()}${uri.rawPath.orEmpty()}"
        val sanitizedPairs = query.split('&')
            .filter { it.isNotBlank() }
            .mapNotNull { part ->
                val eqIdx = part.indexOf('=')
                val name = if (eqIdx >= 0) part.substring(0, eqIdx) else part
                val nameLower = name.lowercase(Locale.ROOT)
                when {
                    nameLower in sensitiveQueryParams -> "$name=[REDACTED]"
                    nameLower == "expire" || nameLower == "itag" || nameLower == "mime" || nameLower == "ratebypass" -> part
                    else -> null
                }
            }
        val base = "${uri.scheme ?: "https"}://${uri.host.orEmpty()}${uri.rawPath.orEmpty()}"
        return if (sanitizedPairs.isEmpty()) base else "$base?${sanitizedPairs.joinToString("&")}"
    }

    /**
     * Checks signed media URL expiration (`expire=` Unix epoch seconds).
     */
    fun checkUrlExpiration(rawUrl: String, nowEpochSec: Long = System.currentTimeMillis() / 1000L): Pair<Boolean, Long?> {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false to null
        val query = uri.rawQuery ?: return false to null
        var expireEpoch: Long? = null
        query.split('&').forEach { part ->
            val k = part.substringBefore('=').lowercase(Locale.ROOT)
            val v = part.substringAfter('=', "")
            if (k == "expire") {
                val decoded = runCatching { URLDecoder.decode(v, "UTF-8") }.getOrDefault(v)
                expireEpoch = decoded.toLongOrNull()
            }
        }
        val exp = expireEpoch ?: return false to null
        // Consider expired if already past or within 30s safety buffer
        return (exp <= nowEpochSec + 30L) to exp
    }

    fun detectPoTokenRequirement(httpStatus: Int?, responseBody: String, headers: Map<String, String>): Boolean {
        val lowerBody = responseBody.lowercase(Locale.ROOT)
        val hasChallengeHeader = headers.entries.any { (k, v) ->
            k.lowercase(Locale.ROOT).contains("challenge") || v.lowercase(Locale.ROOT).contains("po_token")
        }
        if (hasChallengeHeader) return true
        val indicators = listOf(
            "po_token",
            "po token",
            "gvs po token",
            "botguard",
            "confirm you're not a bot",
            "confirm you’re not a bot",
            "sign in to confirm",
            "require_po_token",
        )
        return (httpStatus == 403 || httpStatus == 429) && indicators.any { lowerBody.contains(it) }
    }

    fun detectAuthCookieRequirement(responseBody: String): Boolean {
        val lower = responseBody.lowercase(Locale.ROOT)
        return listOf(
            "age-restricted",
            "age restricted",
            "members-only",
            "members only",
            "private video",
            "login_required",
            "sign in to view",
        ).any { lower.contains(it) }
    }

    fun validateRequestHeaders(headers: Map<String, String>, targetUrl: String): List<String> {
        val issues = mutableListOf<String>()
        val lowerKeys = headers.mapKeys { it.key.lowercase(Locale.ROOT) }
        val ua = lowerKeys["user-agent"]?.trim().orEmpty()
        if (ua.isBlank()) {
            issues += "Missing User-Agent header"
        } else if (ua.length < 16 || ua.contains("okhttp", ignoreCase = true)) {
            issues += "Non-standard HTTP client User-Agent"
        }
        if (isYouTubeRelatedUrl(targetUrl)) {
            if (!lowerKeys.containsKey("accept")) {
                issues += "Missing Accept header for YouTube host"
            }
            if (!lowerKeys.containsKey("origin") && !lowerKeys.containsKey("referer")) {
                issues += "Missing Origin/Referer client context header"
            }
        }
        return issues
    }

    fun normalizedClientHeaders(existing: Map<String, String>, targetUrl: String): Map<String, String> {
        val out = existing.toMutableMap()
        if (out.keys.none { it.equals("User-Agent", true) } ||
            out.entries.any { it.key.equals("User-Agent", true) && it.value.contains("okhttp", true) }
        ) {
            out["User-Agent"] = DEFAULT_CLIENT_UA
        }
        if (out.keys.none { it.equals("Accept", true) }) {
            out["Accept"] = "*/*"
        }
        if (isYouTubeRelatedUrl(targetUrl)) {
            if (out.keys.none { it.equals("Origin", true) }) {
                out["Origin"] = "https://www.youtube.com"
            }
            if (out.keys.none { it.equals("Referer", true) }) {
                out["Referer"] = "https://www.youtube.com/"
            }
        }
        val cookieHeader = authStore?.cookieHeaderForUrl(targetUrl)
        if (!cookieHeader.isNullOrBlank()) {
            out["Cookie"] = cookieHeader
        }
        return out
    }

    fun readActiveVersions(manifest: SignedManifest? = null): Triple<String, Boolean, String> {
        val ytDlpVer = readVersionField("yt_dlp", "version") ?: "unknown"
        val extractorVer = readVersionField("extractor_modules", "version") ?: "unknown"
        val latestYtDlp = manifest?.latestPackageFor("yt_dlp")?.version
        val isOutdated = latestYtDlp != null && ytDlpVer != "unknown" && compareVersions(ytDlpVer, latestYtDlp) < 0
        return Triple(ytDlpVer, isOutdated, extractorVer)
    }

    private fun readVersionField(componentId: String, field: String): String? {
        val dir = fileStore.activeComponentDir(componentId)
        val candidates = listOf("manifest.json", "version.json", "metadata.json", "extractors.json")
        for (name in candidates) {
            val f = File(dir, name)
            if (!f.exists()) continue
            val v = runCatching { JSONObject(f.readText()).optString(field, "").trim() }.getOrNull()
            if (!v.isNullOrBlank()) return v
        }
        return null
    }

    private fun compareVersions(a: String, b: String): Int {
        val pa = a.split(Regex("[.\\-_]")).map { it.toIntOrNull() ?: 0 }
        val pb = b.split(Regex("[.\\-_]")).map { it.toIntOrNull() ?: 0 }
        val n = maxOf(pa.size, pb.size)
        for (i in 0 until n) {
            val diff = (pa.getOrElse(i) { 0 }) - (pb.getOrElse(i) { 0 })
            if (diff != 0) return diff
        }
        return 0
    }

    /**
     * Generates a complete, sanitized diagnostic report distinguishing HTTP 403 vs HTTP 429,
     * metadata vs download stage, expiration, headers, PO Token, cookies, and yt-dlp compatibility.
     */
    fun diagnose(
        stage: FailureStage,
        failingUrl: String,
        httpStatusCode: Int?,
        responseBodySnippet: String = "",
        responseHeaders: Map<String, String> = emptyMap(),
        requestHeaders: Map<String, String> = emptyMap(),
        manifest: SignedManifest? = null,
        retryAttempt: Int = 0,
        correctionApplied: RecoveryCorrection = RecoveryCorrection.NONE,
    ): Http403DiagnosticReport {
        val domain = extractDomain(failingUrl)
        val sanitized = sanitizeUrl(failingUrl)
        val (expired, expEpoch) = checkUrlExpiration(failingUrl)
        val headerIssues = validateRequestHeaders(requestHeaders, failingUrl)
        val poTokenDetected = detectPoTokenRequirement(httpStatusCode, responseBodySnippet, responseHeaders)
        val authNeeded = detectAuthCookieRequirement(responseBodySnippet)
        val (ytVer, ytOutdated, extVer) = readActiveVersions(manifest)
        val authCfg = authStore?.readConfig()
        val retryAfterSec = responseHeaders.entries
            .firstOrNull { it.key.equals("Retry-After", ignoreCase = true) }
            ?.value?.trim()?.toLongOrNull()

        val restriction: HttpRestrictionType
        val rootCause: String
        val recommendedAction: String
        val fixableInApp: Boolean

        when {
            httpStatusCode == 429 -> {
                restriction = HttpRestrictionType.HTTP_429_RATE_LIMITED
                rootCause = "Remote server rate-limited requests (HTTP 429 Too Many Requests). This is separate from HTTP 403 authorization rejection."
                recommendedAction = if (retryAfterSec != null) {
                    "Pause and retry after server Retry-After interval (${retryAfterSec}s) with exponential backoff."
                } else {
                    "Wait briefly before retrying. Avoid rapid repeated requests from the same network."
                }
                fixableInApp = false
            }

            expired -> {
                restriction = HttpRestrictionType.URL_EXPIRED
                rootCause = "The signed media URL expired before the download completed or started."
                recommendedAction = "Refresh metadata from the original link to obtain a fresh media URL, then retry once."
                fixableInApp = true
            }

            poTokenDetected -> {
                restriction = HttpRestrictionType.PO_TOKEN_REQUIRED
                rootCause = "Server requested a Proof-of-Origin (PO) Token or bot verification check. MediaX never forges tokens or bypasses verification."
                recommendedAction = if (authCfg?.hasPoTokenProvider == true) {
                    "Configured HTTPS PO Token provider did not satisfy the challenge. Verify the provider endpoint and try again."
                } else {
                    "Optionally configure a supported, legitimate HTTPS PO Token provider in Settings, or open the media in its official player."
                }
                fixableInApp = authCfg?.hasPoTokenProvider == true
            }

            authNeeded -> {
                restriction = HttpRestrictionType.AUTH_COOKIE_REQUIRED
                rootCause = "Content requires account authorization (age-restricted, private, or members-only)."
                recommendedAction = if (authCfg?.hasCookies == true) {
                    "Supplied cookies may be expired or lack permission for this content. Re-export authorized cookies in Settings."
                } else {
                    "Supply optional authorized YouTube cookies (Netscape cookies.txt) in Settings if you have legitimate access to this video."
                }
                fixableInApp = false
            }

            ytOutdated -> {
                restriction = HttpRestrictionType.OUTDATED_EXTRACTOR
                rootCause = "Installed yt-dlp ($ytVer) is behind the signed manifest release and may use outdated YouTube extractor compatibility rules."
                recommendedAction = "Update yt-dlp through the signed in-app update system (SHA-256 + ECDSA verified), refresh metadata, and verify access."
                fixableInApp = true
            }

            headerIssues.isNotEmpty() && httpStatusCode == 403 -> {
                restriction = HttpRestrictionType.HEADER_CONFIG_MISMATCH
                rootCause = "Request returned HTTP 403 and client headers failed compatibility checks: ${headerIssues.joinToString(", ")}."
                recommendedAction = "Normalize standard client headers (User-Agent, Accept, Origin/Referer) and run a real verification probe."
                fixableInApp = true
            }

            httpStatusCode == 403 -> {
                restriction = HttpRestrictionType.HTTP_403_FORBIDDEN
                rootCause = "Server actively rejected access with HTTP 403 during ${stage.label.lowercase(Locale.ROOT)} on $domain."
                recommendedAction = "If you have authorized access, supply optional cookies or a supported PO Token provider in Settings. MediaX will not repeatedly retry an unchanged rejected request."
                fixableInApp = false
            }

            else -> {
                restriction = HttpRestrictionType.NONE
                rootCause = "No HTTP 403 or 429 restriction detected."
                recommendedAction = "Proceed normally."
                fixableInApp = true
            }
        }

        return Http403DiagnosticReport(
            id = "http403_${UUID.randomUUID().toString().take(8)}",
            stage = stage,
            domain = domain,
            sanitizedUrl = sanitized,
            httpStatusCode = httpStatusCode,
            restrictionType = restriction,
            ytDlpVersion = ytVer,
            ytDlpOutdated = ytOutdated,
            extractorVersion = extVer,
            urlExpired = expired,
            expiresAtEpochSec = expEpoch,
            headerIssues = headerIssues,
            poTokenDetected = poTokenDetected,
            poTokenProviderConfigured = authCfg?.hasPoTokenProvider == true,
            cookieSupplied = authCfg?.hasCookies == true,
            retryAfterSec = retryAfterSec,
            retryAttempt = retryAttempt,
            correctionApplied = correctionApplied,
            rootCause = rootCause,
            recommendedAction = recommendedAction,
            isFixableInApp = fixableInApp,
            verifiedWorking = false,
        )
    }

    /**
     * Rule 10 & 11: Only allow retrying after a meaningful correction — never hammer
     * an unchanged rejected request.
     */
    fun canRetryMeaningfully(
        correction: RecoveryCorrection,
        attemptNumber: Int,
        maxRetries: Int = MAX_MEANINGFUL_RETRIES,
    ): Boolean {
        if (attemptNumber >= maxRetries) return false
        return correction != RecoveryCorrection.NONE
    }

    /**
     * Bounded exponential backoff respecting optional server Retry-After header (capped for UX).
     */
    fun computeBackoffDelayMs(attemptIndex: Int, retryAfterSec: Long? = null): Long {
        if (retryAfterSec != null && retryAfterSec > 0L) {
            return min(retryAfterSec * 1000L, 15_000L)
        }
        val base = when (attemptIndex) {
            0 -> 1_500L
            1 -> 3_500L
            else -> 7_000L
        }
        return base
    }

    /**
     * Rule 12: Real HTTPS range probe (default system TLS verification, NEVER disabled).
     * Returns pair (httpStatus, accessible == HTTP 200 or 206).
     */
    fun verifyUrlAccessible(url: String, headers: Map<String, String>): Pair<Int?, Boolean> {
        return try {
            val builder = Request.Builder()
                .url(url)
                .header("Range", "bytes=0-0")
                .get()
            headers.forEach { (k, v) -> builder.header(k, v) }
            probeClient.newCall(builder.build()).execute().use { resp ->
                val ok = resp.code == 200 || resp.code == 206
                resp.code to ok
            }
        } catch (_: Exception) {
            null to false
        }
    }

    suspend fun persistReportToRoom(dao: MediaXDao, report: Http403DiagnosticReport) {
        val entity = DiagnosticReportEntity(
            id = report.id,
            timestamp = report.timestampEpochMs,
            componentId = if (report.ytDlpOutdated) "yt_dlp" else "extractor_modules",
            componentName = "YouTube / HTTP (${report.domain})",
            category = if (report.httpStatusCode == 429) {
                DiagnosticCategory.NETWORK.name
            } else {
                DiagnosticCategory.EXTRACTOR_FAILURE.name
            },
            severity = when {
                report.verifiedWorking -> HealthStatus.HEALTHY.name
                report.httpStatusCode == 429 -> HealthStatus.WARNING.name
                else -> HealthStatus.CRITICAL.name
            },
            issueTitle = "${report.restrictionType.label} (${report.stage.label})",
            technicalDetail = report.toSanitizedReportText(),
            rootCause = report.rootCause,
            recommendedFix = report.recommendedAction,
            repairability = if (report.isFixableInApp) {
                Repairability.AUTO_REPAIRABLE.name
            } else {
                Repairability.MANUAL_ACTION_REQUIRED.name
            },
            isResolved = report.verifiedWorking,
        )
        dao.upsertReports(listOf(entity))
    }

    companion object {
        const val MAX_MEANINGFUL_RETRIES = 2
        const val DEFAULT_CLIENT_UA =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) MediaX/1.0 Mobile Safari/537.36"
    }
}
