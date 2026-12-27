package com.example.core.diagnostics

import android.content.Context
import com.example.core.runtime.EmbeddedRuntimeProbeResult
import com.example.core.storage.EngineFileStore
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.util.Locale

data class RuntimeCapabilitySnapshot(
    val hasEmbeddedPython: Boolean,
    val pythonDetail: String,
    val hasExecutableYtDlp: Boolean,
    val ytDlpDetail: String,
    val hasJsRuntime: Boolean,
    val jsRuntimeDetail: String,
    val hasNativeFfmpeg: Boolean,
    val ffmpegDetail: String,
    val manifestYtDlpVersion: String,
    val manifestPythonVersion: String,
    val manifestFfmpegVersion: String,
    val manifestGalleryDlVersion: String,
    val manifestStreamlinkVersion: String,
    val manifestYouGetVersion: String,
) {
    val isTermuxParityReady: Boolean
        get() = hasEmbeddedPython && hasExecutableYtDlp && hasJsRuntime && hasNativeFfmpeg

    val missingNativeDependencies: List<String>
        get() = buildList {
            if (!hasEmbeddedPython) add("Embedded CPython runtime (Chaquopy 17.2+ or libpython3.so)")
            if (!hasExecutableYtDlp) add("Executable yt-dlp Python package (currently JSON manifest only)")
            if (!hasJsRuntime) add("JavaScript runtime (QuickJS-NG or Deno) for challenge solving (EJS)")
            if (!hasNativeFfmpeg) add("Native ffmpeg & ffprobe binaries for target ABI")
        }
}

data class PlatformIdentity(
    val platformName: String,
    val extractorName: String,
    val requiresNativeEngine: Boolean,
)

data class PlatformFailureReport(
    val platformName: String,
    val extractorName: String,
    val engineVersion: String,
    val failureStage: String,
    val httpStatus: Int?,
    val missingDependencies: List<String>,
    val suggestedRepair: String,
    val summary: String,
) {
    fun toFormattedText(): String = buildString {
        appendLine("MediaX Platform Diagnostic Report")
        appendLine("─────────────────────────────────")
        appendLine("Platform: $platformName")
        appendLine("Extractor: $extractorName")
        appendLine("Engine version: $engineVersion")
        appendLine("Failure stage: $failureStage")
        appendLine("HTTP status: ${httpStatus?.toString() ?: "N/A (not an HTTP/HTTPS error)"}")
        appendLine(
            "Missing dependencies: ${
                if (missingDependencies.isEmpty()) "None detected" else missingDependencies.joinToString("; ")
            }",
        )
        appendLine("Summary: $summary")
        appendLine("Suggested repair: $suggestedRepair")
    }
}

/**
 * Audits actual runtime capabilities inside the APK (no fabricated binaries) and produces
 * structured per-platform failure reports distinguishing missing native runtimes from HTTP errors.
 */
class PlatformRuntimeDiagnostic(
    private val context: Context?,
    private val fileStore: EngineFileStore,
) {
    fun classifyPlatform(rawUrl: String): PlatformIdentity {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull()
        val host = uri?.host?.lowercase(Locale.ROOT).orEmpty().removePrefix("www.")
        val ext = uri?.path.orEmpty().substringAfterLast('.', "").substringBefore('?').lowercase(Locale.ROOT)

        return when {
            ext == "m3u8" -> PlatformIdentity("HLS Stream", "hls_m3u8", requiresNativeEngine = false)
            ext == "mpd" -> PlatformIdentity("DASH Stream", "dash_mpd", requiresNativeEngine = false)
            ext in setOf("mp4", "webm", "mkv", "mov", "m4v", "3gp", "ts", "mp3", "m4a", "aac", "opus", "ogg", "flac", "wav") ->
                PlatformIdentity("Direct Media", "direct_http", requiresNativeEngine = false)
            host == "youtu.be" || host.endsWith("youtube.com") || host.endsWith("youtube-nocookie.com") ->
                PlatformIdentity("YouTube", "youtube", requiresNativeEngine = true)
            host.endsWith("facebook.com") || host == "fb.watch" || host.endsWith("fb.com") ->
                PlatformIdentity("Facebook", "facebook", requiresNativeEngine = true)
            host.endsWith("instagram.com") || host == "instagr.am" ->
                PlatformIdentity("Instagram", "instagram", requiresNativeEngine = true)
            host.endsWith("tiktok.com") ->
                PlatformIdentity("TikTok", "tiktok", requiresNativeEngine = true)
            host == "x.com" || host.endsWith("twitter.com") || host == "t.co" ->
                PlatformIdentity("X (Twitter)", "twitter", requiresNativeEngine = true)
            host.endsWith("reddit.com") || host == "v.redd.it" ->
                PlatformIdentity("Reddit", "reddit", requiresNativeEngine = true)
            host.endsWith("vimeo.com") ->
                PlatformIdentity("Vimeo", "vimeo", requiresNativeEngine = true)
            host.endsWith("soundcloud.com") ->
                PlatformIdentity("SoundCloud", "soundcloud", requiresNativeEngine = true)
            host.endsWith("twitch.tv") ->
                PlatformIdentity("Twitch", "twitch", requiresNativeEngine = true)
            else ->
                PlatformIdentity(
                    platformName = host.ifBlank { "Web Page" },
                    extractorName = "generic_html",
                    requiresNativeEngine = false,
                )
        }
    }

    fun inspectCapabilities(runtimeProbe: EmbeddedRuntimeProbeResult? = null): RuntimeCapabilitySnapshot {
        val nativeDir = runCatching { context?.applicationInfo?.nativeLibraryDir?.let(::File) }.getOrNull()
        val nativeLibs = nativeDir?.listFiles()?.map { it.name.lowercase(Locale.ROOT) }.orEmpty()

        val hasPythonSo = nativeLibs.any { it.contains("libpython") && it.endsWith(".so") }
        val hasEmbeddedPython = runtimeProbe?.pythonAvailable ?: hasPythonSo

        val ytDlpManifestVer = readActiveVersion("yt_dlp") ?: "not installed"
        val pyManifestVer = readActiveVersion("python_runtime_pkgs") ?: "not installed"
        val ffmpegManifestVer = readActiveVersion("ffmpeg_profiles") ?: "not installed"
        val galleryManifestVer = readActiveVersion("gallery_dl") ?: "not installed"
        val streamlinkManifestVer = readActiveVersion("streamlink") ?: "not installed"
        val youGetManifestVer = readActiveVersion("you_get") ?: "not installed"

        val probedYtDlp = runtimeProbe?.packages?.firstOrNull { it.moduleName == "yt_dlp" }
        val hasExecYtDlp = probedYtDlp?.available ?: (
            hasEmbeddedPython && nativeLibs.any { it.contains("ytdlp") || it.contains("yt_dlp") } ||
                File(fileStore.activeComponentDir("yt_dlp"), "yt_dlp/__main__.py").exists()
            )

        val probedQjs = runtimeProbe?.binaries?.firstOrNull { it.key == "quickjs" }
        val hasJsBinary = probedQjs?.available ?: (
            nativeLibs.any {
                it.contains("quickjs") || it.contains("qjs") || it.contains("deno") || it.contains("node")
            } || listOf("quickjs", "qjs", "deno", "node").any { name ->
                File(fileStore.rootDir, "bin/$name").let { it.exists() && it.canExecute() }
            }
            )

        val probedFfmpeg = runtimeProbe?.binaries?.firstOrNull { it.key == "ffmpeg" }
        val probedFfprobe = runtimeProbe?.binaries?.firstOrNull { it.key == "ffprobe" }
        val hasNativeFfmpeg = if (probedFfmpeg != null && probedFfprobe != null) {
            probedFfmpeg.available && probedFfprobe.available
        } else {
            nativeLibs.any {
                (it.contains("ffmpeg") || it.contains("ffprobe")) && it.endsWith(".so")
            } || (
                File(fileStore.rootDir, "bin/ffmpeg").let { it.exists() && it.canExecute() } &&
                    File(fileStore.rootDir, "bin/ffprobe").let { it.exists() && it.canExecute() }
                )
        }

        val pyVer = runtimeProbe?.pythonVersion
        val ytVer = probedYtDlp?.version ?: ytDlpManifestVer

        return RuntimeCapabilitySnapshot(
            hasEmbeddedPython = hasEmbeddedPython,
            pythonDetail = when {
                runtimeProbe?.pythonAvailable == true -> "CPython ${pyVer ?: "3.11"} running (${runtimeProbe.pythonPlatform ?: "android"})"
                runtimeProbe != null && !runtimeProbe.initError.isNullOrBlank() -> "Init failed (${runtimeProbe.initState.name}): ${runtimeProbe.initError}"
                hasPythonSo -> "Native libpython shared object detected (not yet probed)"
                else -> "Not bundled (manifest targets $pyManifestVer)"
            },
            hasExecutableYtDlp = hasExecYtDlp,
            ytDlpDetail = when {
                probedYtDlp?.available == true -> "yt-dlp ${probedYtDlp.version ?: ytDlpManifestVer} verified (YoutubeDL instantiated)"
                probedYtDlp != null && !probedYtDlp.error.isNullOrBlank() -> "Import/init failed: ${probedYtDlp.error}"
                runtimeProbe != null && !runtimeProbe.pythonAvailable -> "Unavailable — CPython runtime not initialized (manifest $ytDlpManifestVer)"
                hasExecYtDlp -> "Executable yt-dlp package available ($ytDlpManifestVer)"
                else -> "Manifest-only JSON ($ytDlpManifestVer); HTML/HLS/DASH fallback active"
            },
            hasJsRuntime = hasJsBinary,
            jsRuntimeDetail = when {
                probedQjs?.available == true && probedQjs.evalOk == true ->
                    "QuickJS executed & verified (${probedQjs.version ?: "eval ok"}${probedQjs.arch?.let { " • $it" } ?: ""})"
                probedQjs?.available == true ->
                    "QuickJS executed (${probedQjs.version ?: "ok"})"
                probedQjs != null && !probedQjs.error.isNullOrBlank() ->
                    "QuickJS check failed: ${probedQjs.error}"
                hasJsBinary -> "JavaScript runtime binary detected (not yet probed)"
                else -> "Not bundled (QuickJS-NG or Deno required for JS challenges)"
            },
            hasNativeFfmpeg = hasNativeFfmpeg,
            ffmpegDetail = when {
                probedFfmpeg?.available == true && probedFfprobe?.available == true -> {
                    val smokeNote = when (probedFfmpeg.smokeOk) {
                        true -> " • smoke test passed"
                        false -> " • smoke test FAILED"
                        null -> ""
                    }
                    "FFmpeg & FFprobe executed (${probedFfmpeg.version?.take(42) ?: "ok"}$smokeNote)"
                }
                probedFfmpeg != null && !probedFfmpeg.available ->
                    "FFmpeg failed: ${probedFfmpeg.error ?: "unavailable"}"
                probedFfprobe != null && !probedFfprobe.available ->
                    "FFprobe failed: ${probedFfprobe.error ?: "unavailable"}"
                hasNativeFfmpeg -> "Native ffmpeg/ffprobe detected (not yet probed)"
                else -> "Not bundled (Media3 Transformer handles MP4/M4A resize/extract)"
            },
            manifestYtDlpVersion = ytVer,
            manifestPythonVersion = pyVer ?: pyManifestVer,
            manifestFfmpegVersion = probedFfmpeg?.version?.take(32) ?: ffmpegManifestVer,
            manifestGalleryDlVersion = runtimeProbe?.packages?.firstOrNull { it.moduleName == "gallery_dl" && it.available }?.version
                ?: galleryManifestVer,
            manifestStreamlinkVersion = runtimeProbe?.packages?.firstOrNull { it.moduleName == "streamlink" && it.available }?.version
                ?: streamlinkManifestVer,
            manifestYouGetVersion = runtimeProbe?.packages?.firstOrNull { it.moduleName == "you_get" && it.available }?.version
                ?: youGetManifestVer,
        )
    }

    fun buildFailureReport(
        url: String,
        failureStage: String,
        httpStatus: Int? = null,
        summary: String,
        overrideExtractor: String? = null,
    ): PlatformFailureReport {
        val platform = classifyPlatform(url)
        val caps = inspectCapabilities()
        val missing = if (platform.requiresNativeEngine || !caps.isTermuxParityReady) {
            if (httpStatus != null && httpStatus >= 400 && !platform.requiresNativeEngine) {
                emptyList()
            } else {
                caps.missingNativeDependencies
            }
        } else {
            emptyList()
        }

        val engineVersion = buildString {
            append("yt-dlp manifest ${caps.manifestYtDlpVersion}")
            if (!caps.hasExecutableYtDlp) append(" (runtime not bundled)")
            append(" • HTML/Media3 extractor")
        }

        val suggestedRepair = when {
            platform.requiresNativeEngine && !caps.hasEmbeddedPython ->
                "This failure is caused by a missing native runtime (not an HTTP/HTTPS error). Bundle Chaquopy 17.2+ (or youtubedl-android) with yt-dlp[default], QuickJS-NG/Deno, and static FFmpeg/FFprobe in the APK build, then run regression downloads."
            httpStatus == 403 ->
                "Run HTTP 403 Diagnostics to inspect headers, URL expiration, yt-dlp version, PO Token challenge, or optional authorized cookies."
            httpStatus == 429 ->
                "Server rate-limited requests (HTTP 429). Wait for Retry-After backoff before retrying."
            httpStatus == 404 || httpStatus == 410 ->
                "Media link does not exist or has expired on the remote host. Refresh or obtain a new URL."
            httpStatus != null && httpStatus >= 500 ->
                "Remote media server returned a server error (HTTP $httpStatus). Retry later."
            platform.requiresNativeEngine && !caps.hasJsRuntime ->
                "Bundle a compatible JS runtime (QuickJS-NG or Deno) so yt-dlp can solve platform extraction challenges."
            else ->
                "Verify the URL is publicly accessible (non-DRM, non-private) and check the active extractor configuration."
        }

        return PlatformFailureReport(
            platformName = platform.platformName,
            extractorName = overrideExtractor ?: platform.extractorName,
            engineVersion = engineVersion,
            failureStage = failureStage,
            httpStatus = httpStatus,
            missingDependencies = missing,
            suggestedRepair = suggestedRepair,
            summary = summary,
        )
    }

    private fun readActiveVersion(componentId: String): String? {
        val dir = fileStore.activeComponentDir(componentId)
        for (name in listOf("engine.json", "modules_index.json", "version.json", "manifest.json")) {
            val f = File(dir, name)
            if (!f.exists()) continue
            val ver = runCatching { JSONObject(f.readText()).optString("version", "").trim() }.getOrNull()
            if (!ver.isNullOrBlank()) return ver
        }
        return null
    }
}
