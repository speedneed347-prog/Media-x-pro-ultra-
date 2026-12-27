package com.example.core.recovery

import android.content.Context
import android.net.Uri
import java.io.File
import java.net.URI
import java.util.Locale

/**
 * Manages optional, user-supplied authorized YouTube cookies and optional legitimate
 * HTTPS PO Token provider configuration in app-private storage.
 *
 * Security invariants:
 * - Never logs, prints, or includes cookie values in diagnostic reports.
 * - Sends cookies strictly over HTTPS to allowlisted YouTube / GoogleVideo domains.
 * - Rejects non-HTTPS PO Token provider endpoints.
 * - Never fabricates authentication or PO tokens.
 */
class YouTubeAuthConfigStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("mediax_yt_auth_prefs", Context.MODE_PRIVATE)
    private val secureDir = File(context.filesDir, "mediax_engine/config_secure").apply { mkdirs() }
    private val cookieFile = File(secureDir, "yt_user_cookies.txt")

    private val allowedCookieHostSuffixes = listOf(
        "youtube.com",
        "googlevideo.com",
        "ytimg.com",
    )

    data class CookieEntry(
        val domain: String,
        val path: String,
        val secureOnly: Boolean,
        val expiresEpochSec: Long,
        val name: String,
        val value: String,
    )

    fun readConfig(): YouTubeAuthConfig {
        val entries = readValidEntries()
        val domains = entries.map { it.domain.trimStart('.').lowercase(Locale.ROOT) }.toSet()
        val provider = prefs.getString(KEY_PO_TOKEN_PROVIDER, null)?.takeIf { it.isNotBlank() }
        val updatedAt = prefs.getLong(KEY_COOKIES_UPDATED_AT, 0L).takeIf { it > 0L }
        return YouTubeAuthConfig(
            poTokenProviderUrl = provider,
            cookieDomainCount = domains.size,
            cookieEntryCount = entries.size,
            cookieUpdatedAtMs = updatedAt,
        )
    }

    /**
     * Imports a user-supplied Netscape-format cookies.txt via zero-permission OpenDocument URI.
     * Filters entries strictly to allowlisted YouTube domains and skips expired cookies.
     */
    fun importCookiesFromUri(uri: Uri): Result<YouTubeAuthConfig> = runCatching {
        val rawText = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
            val buf = CharArray(256 * 1024) // Cap at 256 KB
            val read = reader.read(buf)
            if (read > 0) String(buf, 0, read) else ""
        } ?: error("Could not read selected cookies file.")

        val parsed = parseNetscapeCookies(rawText)
        require(parsed.isNotEmpty()) {
            "No valid, unexpired YouTube cookies found. Provide a Netscape-format cookies.txt containing youtube.com entries."
        }

        val normalizedLines = parsed.joinToString("\n") { e ->
            "${e.domain}\tTRUE\t${e.path}\t${if (e.secureOnly) "TRUE" else "FALSE"}\t${e.expiresEpochSec}\t${e.name}\t${e.value}"
        }
        cookieFile.writeText("# Netscape HTTP Cookie File (user-supplied authorized session)\n$normalizedLines\n")
        prefs.edit().putLong(KEY_COOKIES_UPDATED_AT, System.currentTimeMillis()).apply()
        readConfig()
    }

    fun clearCookies(): YouTubeAuthConfig {
        if (cookieFile.exists()) cookieFile.delete()
        prefs.edit().remove(KEY_COOKIES_UPDATED_AT).apply()
        return readConfig()
    }

    fun savePoTokenProviderUrl(rawUrl: String?): Result<YouTubeAuthConfig> = runCatching {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            prefs.edit().remove(KEY_PO_TOKEN_PROVIDER).apply()
            return@runCatching readConfig()
        }
        val parsed = URI(trimmed)
        require(parsed.scheme.equals("https", ignoreCase = true) && !parsed.host.isNullOrBlank()) {
            "PO Token provider URL must use HTTPS with a valid hostname."
        }
        prefs.edit().putString(KEY_PO_TOKEN_PROVIDER, trimmed).apply()
        readConfig()
    }

    /**
     * Returns an HTTP Cookie header strictly when targeting HTTPS allowlisted YouTube hosts.
     */
    fun cookieHeaderForUrl(targetUrl: String): String? {
        val uri = runCatching { URI(targetUrl) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (!isAllowedYouTubeHost(host)) return null

        val matching = readValidEntries().filter { entry ->
            val d = entry.domain.trimStart('.').lowercase(Locale.ROOT)
            host == d || host.endsWith(".$d")
        }
        if (matching.isEmpty()) return null
        return matching.joinToString("; ") { "${it.name}=${it.value}" }
    }

    fun isAllowedYouTubeHost(host: String): Boolean {
        val h = host.lowercase(Locale.ROOT)
        return allowedCookieHostSuffixes.any { h == it || h.endsWith(".$it") }
    }

    fun cookieFileForYtDlp(): File? = cookieFile.takeIf { it.exists() && it.length() > 0L }

    private fun readValidEntries(): List<CookieEntry> {
        if (!cookieFile.exists()) return emptyList()
        return runCatching { parseNetscapeCookies(cookieFile.readText()) }.getOrDefault(emptyList())
    }

    internal fun parseNetscapeCookies(rawText: String, nowEpochSec: Long = System.currentTimeMillis() / 1000L): List<CookieEntry> {
        val entries = mutableListOf<CookieEntry>()
        rawText.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || (line.startsWith("#") && !line.startsWith("#HttpOnly_"))) return@forEach
            val cleaned = line.removePrefix("#HttpOnly_")
            val cols = cleaned.split('\t')
            if (cols.size < 7) return@forEach
            val domain = cols[0].trim()
            val path = cols[2].trim().ifBlank { "/" }
            val secureOnly = cols[3].trim().equals("TRUE", ignoreCase = true)
            val expires = cols[4].trim().toLongOrNull() ?: 0L
            val name = cols[5].trim()
            val value = cols[6].trim()
            if (name.isEmpty() || value.isEmpty()) return@forEach
            if (!isAllowedYouTubeHost(domain.trimStart('.'))) return@forEach
            if (expires > 0L && expires <= nowEpochSec) return@forEach
            entries += CookieEntry(
                domain = domain,
                path = path,
                secureOnly = secureOnly,
                expiresEpochSec = expires,
                name = name,
                value = value,
            )
        }
        return entries
    }

    companion object {
        private const val KEY_PO_TOKEN_PROVIDER = "po_token_provider_url"
        private const val KEY_COOKIES_UPDATED_AT = "cookies_updated_at_ms"
    }
}
