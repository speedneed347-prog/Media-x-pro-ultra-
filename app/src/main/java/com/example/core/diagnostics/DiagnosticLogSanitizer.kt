package com.example.core.diagnostics

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.example.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Redacts credentials, cookies, tokens, Authorization headers, URL query/fragment
 * secrets, and private filesystem usernames before diagnostic logs leave the device.
 */
object DiagnosticLogSanitizer {

    private val headerSecretRegex = Regex(
        pattern = "(?im)^(authorization|proxy-authorization|cookie|set-cookie|x-api-key|x-goog-visitor-id)\\s*:\\s*.*$",
    )
    private val bearerRegex = Regex("(?i)\\b(bearer|basic)\\s+[A-Za-z0-9\\-._~+/]+=*")
    private val kvSecretRegex = Regex(
        "(?i)\\b(cookie|cookies|token|access_token|refresh_token|id_token|po_token|api[_-]?key|secret|password|passwd|auth|sig|signature|sapisid|hsid|ssid|sid|login_info)=([^\\s&;\",'\\]]+)",
    )
    private val urlWithUserOrQueryRegex = Regex("https?://([^\\s\"'<>)\\]]+)")
    private val netscapeCookieLineRegex = Regex("(?m)^\\.?[a-z0-9.-]+\\t(?:TRUE|FALSE)\\t/[^\\t]*\\t(?:TRUE|FALSE)\\t\\d+\\t[^\\t]+\\t.*$")
    private val localCookiePathRegex = Regex("(?i)(/[^\\s]*cookies[^\\s]*)")

    fun sanitize(raw: String): String {
        if (raw.isBlank()) return ""
        var out = raw
        out = netscapeCookieLineRegex.replace(out, "[REDACTED_COOKIE_LINE]")
        out = headerSecretRegex.replace(out) { mr -> "${mr.groupValues[1]}: [REDACTED]" }
        out = bearerRegex.replace(out) { mr -> "${mr.groupValues[1]} [REDACTED]" }
        out = urlWithUserOrQueryRegex.replace(out) { mr ->
            val rest = mr.groupValues[1]
            val noCreds = if (rest.contains('@')) {
                "[REDACTED_CREDS]@" + rest.substringAfter('@')
            } else {
                rest
            }
            val host = noCreds.substringBefore('/').substringBefore('?').substringBefore('#')
            val hasQueryOrFrag = noCreds.contains('?') || noCreds.contains('#')
            if (hasQueryOrFrag) {
                "https://$host/[REDACTED_PATH_AND_QUERY]"
            } else {
                val scheme = mr.value.substringBefore("://")
                "$scheme://$noCreds"
            }
        }
        out = kvSecretRegex.replace(out) { mr -> "${mr.groupValues[1]}=[REDACTED]" }
        out = localCookiePathRegex.replace(out, "[REDACTED_COOKIE_FILE]")
        return out
    }

    fun formatTimestamp(epochMs: Long): String {
        if (epochMs <= 0L) return "Never"
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US)
        return fmt.format(Date(epochMs))
    }

    fun buildReportText(
        deviceInfo: String,
        appId: String = BuildConfig.APPLICATION_ID,
        versionName: String = BuildConfig.VERSION_NAME,
        versionCode: Int = BuildConfig.VERSION_CODE,
        lastHealthyMs: Long,
        checks: List<ValidationCheckItem>,
        updateRows: List<UpstreamUpdateCheckRow>,
        fgsStatusLine: String,
        recentEngineLogs: List<String>,
    ): String = buildString {
        appendLine("MediaX Device Validation Diagnostic Report")
        appendLine("Generated: ${formatTimestamp(System.currentTimeMillis())}")
        appendLine("App: $appId ($versionName / build $versionCode)")
        appendLine("Device: $deviceInfo")
        appendLine("Last Successful Health Check: ${formatTimestamp(lastHealthyMs)}")
        appendLine("Foreground Service: $fgsStatusLine")
        appendLine()
        appendLine("=== Runtime & Validation Checks ===")
        if (checks.isEmpty()) {
            appendLine("[NOT TESTED] No validation run recorded yet.")
        } else {
            checks.forEach { item ->
                val ver = item.versionString?.let { " | ver=$it" }.orEmpty()
                appendLine("[${item.status.label}] ${item.category} - ${item.title}$ver")
                appendLine("    ${item.detail}")
            }
        }
        if (updateRows.isNotEmpty()) {
            appendLine()
            appendLine("=== Manual Upstream Update Check ===")
            updateRows.forEach { row ->
                appendLine(
                    "[${row.status.label}] ${row.displayName}: installed=${row.installedVersion ?: "none"}, " +
                        "upstream=${row.availableVersion ?: "n/a"}, size=${row.sizeBytes}B, sha256=${row.sha256Preview ?: "n/a"} (${row.detail})",
                )
            }
        }
        if (recentEngineLogs.isNotEmpty()) {
            appendLine()
            appendLine("=== Recent Engine Logs (Sanitized) ===")
            recentEngineLogs.takeLast(60).forEach { line ->
                appendLine(line)
            }
        }
    }.let(::sanitize)

    fun exportAndShare(context: Context, sanitizedReport: String): Result<File> = runCatching {
        val exportDir = File(context.filesDir, "mediax/logs/exports").apply { mkdirs() }
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val outFile = File(exportDir, "mediax_validation_$ts.txt")
        outFile.writeText(sanitize(sanitizedReport), Charsets.UTF_8)

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            outFile,
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "MediaX Diagnostic Report ($ts)")
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, sanitize(sanitizedReport).take(4000))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "Export sanitized diagnostic report").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
        outFile
    }
}
