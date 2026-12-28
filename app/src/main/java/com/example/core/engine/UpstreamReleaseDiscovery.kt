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
    val requiresDist: List<String> = emptyList(),
)

data class ParsedRequirement(
    val raw: String,
    val packageName: String,
    val versionSpecifier: String?,
    val marker: String?,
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

    suspend fun discoverLatest(
        source: UpstreamEngineSource,
        pinnedVersion: String? = null,
    ): Result<DiscoveredReleaseAsset> =
        withContext(Dispatchers.IO) {
            runCatching {
                when (source.deliveryMode) {
                    UpstreamDeliveryMode.RUNTIME_PYTHON_WHEEL -> {
                        val pkgName = source.pypiPackageName
                        val pypiUrl = if (!pinnedVersion.isNullOrBlank() && !pkgName.isNullOrBlank()) {
                            "https://pypi.org/pypi/$pkgName/${pinnedVersion.trim()}/json"
                        } else {
                            source.pypiJsonUrl
                        } ?: error("No official PyPI metadata URL configured for ${source.id}")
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

    /**
     * Fetches official PyPI metadata for any transitive dependency package (optionally pinned).
     */
    suspend fun discoverPackageByName(
        packageName: String,
        pinnedVersion: String? = null,
        baseUrlOverride: String? = null,
    ): Result<DiscoveredReleaseAsset> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = normalizePackageName(packageName)
            val url = when {
                baseUrlOverride != null && !pinnedVersion.isNullOrBlank() ->
                    "$baseUrlOverride/pypi/$normalized/${pinnedVersion.trim()}/json"
                baseUrlOverride != null ->
                    "$baseUrlOverride/pypi/$normalized/json"
                !pinnedVersion.isNullOrBlank() ->
                    "https://pypi.org/pypi/$normalized/${pinnedVersion.trim()}/json"
                else ->
                    "https://pypi.org/pypi/$normalized/json"
            }
            require(isHostAllowed(url)) { "Blocked untrusted metadata host: $url" }
            val json = fetchJson(url)
            val syntheticSource = UpstreamEngineSource(
                id = "dep_$normalized",
                displayName = packageName,
                officialRepoUrl = "https://pypi.org/project/$normalized/",
                pypiJsonUrl = url,
                pypiPackageName = normalized,
                deliveryMode = UpstreamDeliveryMode.RUNTIME_PYTHON_WHEEL,
                isCore = false,
                note = "Pure-Python dependency wheel from official PyPI",
            )
            parsePypiReleaseJson(syntheticSource, json)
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
        val requiresDist = buildList {
            val arr = info.optJSONArray("requires_dist")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "").trim()
                    if (s.isNotEmpty()) add(s)
                }
            }
        }

        var selected: DiscoveredReleaseAsset? = null
        for (i in 0 until urls.length()) {
            val item = urls.getJSONObject(i)
            val filename = item.optString("filename", "")
            val packagetype = item.optString("packagetype", "")
            val downloadUrl = item.optString("url", "")
            val size = item.optLong("size", 0L)
            val yanked = item.optBoolean("yanked", false)
            if (yanked || downloadUrl.isBlank()) continue
            val isPureWheel = packagetype == "bdist_wheel" && (
                filename.endsWith("-py3-none-any.whl", ignoreCase = true) ||
                    filename.endsWith("-py2.py3-none-any.whl", ignoreCase = true)
                )
            if (isPureWheel) {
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
                    requiresDist = requiresDist,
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
            requiresDist = requiresDist,
        )
    }

    /**
     * Checks whether a GitHub release asset filename is safe to classify as Android-compatible.
     * Explicitly rejects desktop Linux, macOS, and Windows native binaries.
     */
    fun classifyAssetCompatibility(filename: String, supportedAbis: Array<String>): Pair<Boolean, String?> {
        val lower = filename.lowercase(Locale.ROOT)
        if (lower.endsWith("-py3-none-any.whl") || lower.endsWith("-py2.py3-none-any.whl")) {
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
        private val REQ_NAME_RE = Regex("^([A-Za-z0-9][A-Za-z0-9._-]*)(?:\\[[^]]*])?(.*)$")
        private val PY_VER_CLAUSE_RE = Regex("python_version\\s*(==|!=|<=|>=|<|>)\\s*['\"]([0-9.]+)['\"]")
        private val EXTRA_CLAUSE_RE = Regex("extra\\s*==\\s*['\"]([^'\"]+)['\"]")
        private val OS_NAME_CLAUSE_RE = Regex("os_name\\s*(==|!=)\\s*['\"]([^'\"]+)['\"]")
        private val SYS_PLATFORM_CLAUSE_RE = Regex("sys_platform\\s*(==|!=)\\s*['\"]([^'\"]+)['\"]")

        /**
         * Packages already bundled natively / via Chaquopy pip inside the signed APK.
         */
        val BUNDLED_PYTHON_PACKAGES: Set<String> = setOf(
            "certifi",
            "mutagen",
            "pycryptodomex",
            "pycryptodome",
            "lxml",
            "urllib3",
            "websockets",
        )

        fun normalizePackageName(name: String): String =
            name.trim().lowercase(Locale.ROOT).replace(Regex("[-_.]+"), "-")

        fun parseRequirement(raw: String): ParsedRequirement? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val parts = trimmed.split(";", limit = 2)
            val head = parts[0].trim()
            val marker = parts.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
            val match = REQ_NAME_RE.matchEntire(head) ?: return null
            val name = match.groupValues[1].trim()
            val spec = match.groupValues[2].trim().takeIf { it.isNotEmpty() }
            return ParsedRequirement(
                raw = trimmed,
                packageName = name,
                versionSpecifier = spec,
                marker = marker,
            )
        }

        /**
         * Evaluates a PEP-508 environment marker for Android CPython 3.11.
         * Extra-gated dependencies are excluded unless [requestedExtra] matches.
         */
        fun evaluatePython311Marker(marker: String?, requestedExtra: String? = null): Boolean {
            if (marker.isNullOrBlank()) return true
            val lower = marker.lowercase(Locale.ROOT)
            val extraMatches = EXTRA_CLAUSE_RE.findAll(lower).toList()
            if (extraMatches.isNotEmpty()) {
                val want = requestedExtra?.lowercase(Locale.ROOT)
                if (want == null || extraMatches.none { it.groupValues[1].lowercase(Locale.ROOT) == want }) {
                    return false
                }
            }
            if (lower.contains("implementation_name") && lower.contains("!= \"cpython\"")) return false
            if (lower.contains("implementation_name") && lower.contains("!= 'cpython'")) return false

            for (m in OS_NAME_CLAUSE_RE.findAll(lower)) {
                val op = m.groupValues[1]
                val rhs = m.groupValues[2].trim()
                val isNonAndroidOs = rhs == "nt" || rhs == "windows" || rhs == "java" || rhs == "ce"
                val ok = when (op) {
                    "==" -> !isNonAndroidOs
                    "!=" -> isNonAndroidOs
                    else -> true
                }
                if (!ok) return false
            }
            for (m in SYS_PLATFORM_CLAUSE_RE.findAll(lower)) {
                val op = m.groupValues[1]
                val rhs = m.groupValues[2].trim()
                val isNonAndroidPlatform = rhs == "win32" || rhs == "cygwin" || rhs == "darwin"
                val ok = when (op) {
                    "==" -> !isNonAndroidPlatform
                    "!=" -> isNonAndroidPlatform
                    else -> true
                }
                if (!ok) return false
            }

            for (m in PY_VER_CLAUSE_RE.findAll(lower)) {
                val op = m.groupValues[1]
                val rhs = m.groupValues[2]
                val cmp = compareNumericVersions("3.11", rhs)
                val ok = when (op) {
                    "==" -> cmp == 0
                    "!=" -> cmp != 0
                    "<" -> cmp < 0
                    "<=" -> cmp <= 0
                    ">" -> cmp > 0
                    ">=" -> cmp >= 0
                    else -> true
                }
                if (!ok) return false
            }
            return true
        }

        /**
         * Extracts the exact pinned version for [targetPackage] from a package's `requires_dist`
         * (for example, extracting `yt-dlp-ejs==0.9.0` from `yt-dlp`'s `default` extra).
         */
        fun extractPinnedDependencyVersion(
            requiresDist: List<String>,
            targetPackage: String,
            extra: String? = "default",
        ): String? {
            val wantName = normalizePackageName(targetPackage)
            for (raw in requiresDist) {
                val req = parseRequirement(raw) ?: continue
                if (normalizePackageName(req.packageName) != wantName) continue
                if (!evaluatePython311Marker(req.marker, requestedExtra = extra) &&
                    !evaluatePython311Marker(req.marker, requestedExtra = null)
                ) {
                    continue
                }
                val spec = req.versionSpecifier ?: continue
                val eqMatch = Regex("==\\s*([0-9A-Za-z._+-]+)").find(spec)
                if (eqMatch != null) {
                    return eqMatch.groupValues[1]
                }
            }
            return null
        }

        fun compareNumericVersions(a: String, b: String): Int {
            val pa = a.split(".").map { it.toIntOrNull() ?: 0 }
            val pb = b.split(".").map { it.toIntOrNull() ?: 0 }
            val n = maxOf(pa.size, pb.size)
            for (i in 0 until n) {
                val va = pa.getOrElse(i) { 0 }
                val vb = pb.getOrElse(i) { 0 }
                if (va != vb) return va.compareTo(vb)
            }
            return 0
        }

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.COMPATIBLE_TLS))
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
}
