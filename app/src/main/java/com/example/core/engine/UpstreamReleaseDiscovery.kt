package com.example.core.engine

import com.example.core.manifest.UpstreamDeliveryMode
import com.example.core.manifest.UpstreamEngineSource
import com.example.core.manifest.UpstreamEngineSources
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit

data class DiscoveredReleaseAsset(
    val engineId: String,
    val version: String,
    val downloadUrl: String,
    val filename: String,
    val sizeBytes: Long,
    val sha256: String?,
    val abi: String,
    val sourceKind: String,
    val publisherUrl: String,
    val isCompatibleWithAndroid: Boolean,
    val incompatibilityReason: String? = null,
)

/**
 * Discovers real upstream release metadata and Android-compatible assets from
 * official PyPI JSON API and GitHub Releases API over TLS.
 * Never invents URLs or treats desktop Linux/macOS/Windows binaries as Android-executable.
 */
class UpstreamReleaseDiscovery(
    private val httpClient: OkHttpClient = defaultClient(),
    private val allowedHostsOverride: Set<String>? = null,
) {
    private fun isHostAllowed(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        if (!"https".equals(uri.scheme, ignoreCase = true) && allowedHostsOverride == null) return false
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        val hosts = allowedHostsOverride ?: UpstreamEngineSources.allowedHosts
        return host in hosts
    }

    suspend fun discoverLatest(source: UpstreamEngineSource): Result<DiscoveredReleaseAsset> =
        withContext(Dispatchers.IO) {
            runCatching {
                when (source.deliveryMode) {
                    UpstreamDeliveryMode.RUNTIME_PYTHON_WHEEL -> {
                        val pypiUrl = source.pypiJsonUrl
                            ?: error("No official PyPI metadata URL configured for ${source.id}")
                        require(isHostAllowed(pypiUrl)) { "Blocked untrusted metadata host: $pypiUrl" }
                        val json = fetchJson(pypiUrl)
                        parsePypiReleaseJson(source, json)
                    }
                    UpstreamDeliveryMode.HOST_NATIVE_APK_BOUND -> {
                        error("${source.displayName} is bound to the signed APK/AAB native host for Android W^X & Play DCL compliance.")
                    }
                    UpstreamDeliveryMode.OPTIONAL_EXTERNAL_UNAVAILABLE -> {
                        error("${source.displayName} does not publish official Android-compatible binaries.")
                    }
                    UpstreamDeliveryMode.TOOLCHAIN_REFERENCE -> {
                        error("${source.displayName} is a build/source reference, not a downloadable engine.")
                    }
                }
            }
        }

    suspend fun discoverGitHubLatestVersion(source: UpstreamEngineSource): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val apiUrl = source.latestReleaseApiUrl
                    ?: error("No official GitHub release API URL for ${source.id}")
                require(isHostAllowed(apiUrl)) { "Blocked untrusted API host: $apiUrl" }
                val json = fetchJson(apiUrl)
                val tag = json.optString("tag_name", "").trim().removePrefix("v")
                require(tag.isNotBlank()) { "Missing tag_name in official GitHub release response for ${source.id}" }
                tag
            }
        }

    fun parsePypiReleaseJson(source: UpstreamEngineSource, json: JSONObject): DiscoveredReleaseAsset {
        val info = json.getJSONObject("info")
        val version = info.getString("version").trim()
        val urls = json.getJSONArray("urls")

        var selected: DiscoveredReleaseAsset? = null
        for (i in 0 until urls.length()) {
            val item = urls.getJSONObject(i)
            val filename = item.optString("filename", "")
            val packagetype = item.optString("packagetype", "")
            val downloadUrl = item.optString("url", "")
            val size = item.optLong("size", 0L)
            val yanked = item.optBoolean("yanked", false)
            if (yanked || downloadUrl.isBlank()) continue
            if (packagetype == "bdist_wheel" && filename.endsWith("-py3-none-any.whl", ignoreCase = true)) {
                require(isHostAllowed(downloadUrl)) {
                    "Rejected non-allowlisted download host in upstream metadata: $downloadUrl"
                }
                val digests = item.optJSONObject("digests")
                val sha256 = digests?.optString("sha256", "")?.takeIf { it.length == 64 }
                selected = DiscoveredReleaseAsset(
                    engineId = source.id,
                    version = version,
                    downloadUrl = downloadUrl,
                    filename = filename,
                    sizeBytes = size,
                    sha256 = sha256,
                    abi = "noarch",
                    sourceKind = "PyPI Official Wheel",
                    publisherUrl = source.officialRepoUrl,
                    isCompatibleWithAndroid = true,
                )
                break
            }
        }

        return selected ?: DiscoveredReleaseAsset(
            engineId = source.id,
            version = version,
            downloadUrl = "",
            filename = "",
            sizeBytes = 0L,
            sha256 = null,
            abi = "unsupported",
            sourceKind = "PyPI Official",
            publisherUrl = source.officialRepoUrl,
            isCompatibleWithAndroid = false,
            incompatibilityReason = "No universal pure-Python (py3-none-any.whl) asset found for ${source.displayName} $version.",
        )
    }

    /**
     * Checks whether a GitHub release asset filename is safe to classify as Android-compatible.
     * Explicitly rejects desktop Linux, macOS, and Windows native binaries.
     */
    fun classifyAssetCompatibility(filename: String, supportedAbis: Array<String>): Pair<Boolean, String?> {
        val lower = filename.lowercase(Locale.ROOT)
        if (lower.endsWith("-py3-none-any.whl")) {
            return true to null
        }
        val desktopTokens = listOf("win32", "win64", "windows", ".exe", "macos", "darwin", "osx", "manylinux", "musllinux", "x86_64-linux", "linux-x64")
        if (desktopTokens.any { lower.contains(it) }) {
            return false to "Desktop OS binary ($filename) cannot execute on Android."
        }
        val matchedAbi = supportedAbis.firstOrNull { lower.contains(it.lowercase(Locale.ROOT)) }
        return if (matchedAbi != null) {
            true to null
        } else {
            false to "No matching Android ABI (${supportedAbis.joinToString()}) for asset $filename."
        }
    }

    private fun fetchJson(url: String): JSONObject {
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "MediaX-Android/1.0 (+https://github.com/gamingmanojit14-lab/Media-x-pro)")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                error("Upstream metadata request failed (HTTP ${resp.code}) for $url")
            }
            val body = resp.body?.string().orEmpty()
            require(body.isNotBlank()) { "Empty upstream metadata response from $url" }
            return JSONObject(body)
        }
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.COMPATIBLE_TLS))
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
}
