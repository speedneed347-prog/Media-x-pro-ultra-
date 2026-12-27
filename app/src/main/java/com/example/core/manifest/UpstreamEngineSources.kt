package com.example.core.manifest

enum class UpstreamDeliveryMode {
    /** Pure-Python package (py3-none-any.whl) safely verified and loaded via sys.path inside CPython. */
    RUNTIME_PYTHON_WHEEL,

    /** Native binary/runtime bound to the signed APK/AAB due to Android 10+ W^X & Play DCL policy. */
    HOST_NATIVE_APK_BOUND,

    /** Upstream project does not ship official Android-compatible binaries. */
    OPTIONAL_EXTERNAL_UNAVAILABLE,

    /** Build toolchain / SDK identifier (informational only). */
    TOOLCHAIN_REFERENCE,
}

/**
 * Registry of all 12 official upstream source identifiers for MediaX.
 * Zero fictional domains or unverified third-party mirrors are permitted.
 */
data class UpstreamEngineSource(
    val id: String,
    val displayName: String,
    val officialRepoUrl: String,
    val latestReleaseApiUrl: String? = null,
    val pypiJsonUrl: String? = null,
    val pypiPackageName: String? = null,
    val pythonModuleName: String? = null,
    val deliveryMode: UpstreamDeliveryMode = UpstreamDeliveryMode.HOST_NATIVE_APK_BOUND,
    val isCore: Boolean = false,
    val estimatedSizeBytes: Long = 0L,
    val note: String,
)

object UpstreamEngineSources {
    val allowedHosts: Set<String> = setOf(
        "api.github.com",
        "github.com",
        "objects.githubusercontent.com",
        "raw.githubusercontent.com",
        "pypi.org",
        "files.pythonhosted.org",
    )

    val all: List<UpstreamEngineSource> = listOf(
        UpstreamEngineSource(
            id = "yt_dlp",
            displayName = "yt-dlp",
            officialRepoUrl = "https://github.com/yt-dlp/yt-dlp",
            latestReleaseApiUrl = "https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest",
            pypiJsonUrl = "https://pypi.org/pypi/yt-dlp/json",
            pypiPackageName = "yt-dlp",
            pythonModuleName = "yt_dlp",
            deliveryMode = UpstreamDeliveryMode.RUNTIME_PYTHON_WHEEL,
            isCore = true,
            estimatedSizeBytes = 3_400_000L,
            note = "Core extractor; supports independent verified pure-Python wheel updates from official PyPI/GitHub releases.",
        ),
        UpstreamEngineSource(
            id = "yt_dlp_ejs",
            displayName = "yt-dlp-ejs",
            officialRepoUrl = "https://github.com/yt-dlp/ejs",
            latestReleaseApiUrl = "https://api.github.com/repos/yt-dlp/ejs/releases/latest",
            pypiJsonUrl = "https://pypi.org/pypi/yt-dlp-ejs/json",
            pypiPackageName = "yt-dlp-ejs",
            pythonModuleName = "yt_dlp_ejs",
            deliveryMode = UpstreamDeliveryMode.RUNTIME_PYTHON_WHEEL,
            isCore = true,
            estimatedSizeBytes = 60_000L,
            note = "Official JS challenge solver scripts for yt-dlp; executed inside bundled QuickJS.",
        ),
        UpstreamEngineSource(
            id = "gallery_dl",
            displayName = "gallery-dl",
            officialRepoUrl = "https://github.com/mikf/gallery-dl",
            latestReleaseApiUrl = "https://api.github.com/repos/mikf/gallery-dl/releases/latest",
            pypiJsonUrl = "https://pypi.org/pypi/gallery-dl/json",
            pypiPackageName = "gallery-dl",
            pythonModuleName = "gallery_dl",
            deliveryMode = UpstreamDeliveryMode.RUNTIME_PYTHON_WHEEL,
            isCore = false,
            estimatedSizeBytes = 1_900_000L,
            note = "Optional on-demand image/gallery extractor downloaded as a verified pure-Python wheel.",
        ),
        UpstreamEngineSource(
            id = "streamlink",
            displayName = "Streamlink",
            officialRepoUrl = "https://github.com/streamlink/streamlink",
            latestReleaseApiUrl = "https://api.github.com/repos/streamlink/streamlink/releases/latest",
            pypiJsonUrl = "https://pypi.org/pypi/streamlink/json",
            pypiPackageName = "streamlink",
            pythonModuleName = "streamlink",
            deliveryMode = UpstreamDeliveryMode.RUNTIME_PYTHON_WHEEL,
            isCore = false,
            estimatedSizeBytes = 1_100_000L,
            note = "Optional on-demand live stream extractor downloaded as a verified pure-Python wheel.",
        ),
        UpstreamEngineSource(
            id = "you_get",
            displayName = "you-get",
            officialRepoUrl = "https://github.com/soimort/you-get",
            latestReleaseApiUrl = "https://api.github.com/repos/soimort/you-get/releases/latest",
            pypiJsonUrl = "https://pypi.org/pypi/you-get/json",
            pypiPackageName = "you-get",
            pythonModuleName = "you_get",
            deliveryMode = UpstreamDeliveryMode.RUNTIME_PYTHON_WHEEL,
            isCore = false,
            estimatedSizeBytes = 500_000L,
            note = "Optional on-demand fallback media extractor downloaded as a verified pure-Python wheel.",
        ),
        UpstreamEngineSource(
            id = "ffmpeg",
            displayName = "FFmpeg",
            officialRepoUrl = "https://ffmpeg.org/",
            latestReleaseApiUrl = null,
            deliveryMode = UpstreamDeliveryMode.HOST_NATIVE_APK_BOUND,
            isCore = true,
            estimatedSizeBytes = 0L,
            note = "Native Android binary shipped inside APK/AAB nativeLibraryDir because Android 10+ W^X blocks executing downloaded ELF binaries from writable storage.",
        ),
        UpstreamEngineSource(
            id = "ffmpeg_source",
            displayName = "FFmpeg Source",
            officialRepoUrl = "https://github.com/FFmpeg/FFmpeg",
            latestReleaseApiUrl = "https://api.github.com/repos/FFmpeg/FFmpeg/releases/latest",
            deliveryMode = UpstreamDeliveryMode.TOOLCHAIN_REFERENCE,
            isCore = false,
            note = "Official FFmpeg upstream source repository used for reproducible Android NDK builds.",
        ),
        UpstreamEngineSource(
            id = "quickjs",
            displayName = "QuickJS",
            officialRepoUrl = "https://github.com/quickjs-ng/quickjs",
            latestReleaseApiUrl = "https://api.github.com/repos/quickjs-ng/quickjs/releases/latest",
            deliveryMode = UpstreamDeliveryMode.HOST_NATIVE_APK_BOUND,
            isCore = true,
            estimatedSizeBytes = 0L,
            note = "Native JavaScript runtime (libqjs.so) shipped inside APK/AAB for yt-dlp-ejs challenge evaluation.",
        ),
        UpstreamEngineSource(
            id = "python",
            displayName = "Python",
            officialRepoUrl = "https://www.python.org/",
            latestReleaseApiUrl = null,
            deliveryMode = UpstreamDeliveryMode.HOST_NATIVE_APK_BOUND,
            isCore = true,
            estimatedSizeBytes = 0L,
            note = "CPython 3.11 native runtime packaged for Android ABIs via Chaquopy 17.2.0.",
        ),
        UpstreamEngineSource(
            id = "aria2",
            displayName = "aria2",
            officialRepoUrl = "https://github.com/aria2/aria2",
            latestReleaseApiUrl = "https://api.github.com/repos/aria2/aria2/releases/latest",
            deliveryMode = UpstreamDeliveryMode.OPTIONAL_EXTERNAL_UNAVAILABLE,
            isCore = false,
            estimatedSizeBytes = 0L,
            note = "Upstream does not publish official Android native binaries; MediaX uses its resumable HTTPS downloader instead.",
        ),
        UpstreamEngineSource(
            id = "chaquopy",
            displayName = "Chaquopy",
            officialRepoUrl = "https://chaquo.com/chaquopy/",
            latestReleaseApiUrl = null,
            deliveryMode = UpstreamDeliveryMode.TOOLCHAIN_REFERENCE,
            isCore = false,
            note = "Official Android Python SDK/Gradle plugin powering MediaX's in-process CPython runtime.",
        ),
        UpstreamEngineSource(
            id = "android_ndk",
            displayName = "Android NDK",
            officialRepoUrl = "https://developer.android.com/ndk",
            latestReleaseApiUrl = null,
            deliveryMode = UpstreamDeliveryMode.TOOLCHAIN_REFERENCE,
            isCore = false,
            note = "Native toolchain used for reproducible ARM64 Android builds of bundled media libraries.",
        ),
    )

    fun byId(id: String): UpstreamEngineSource? = all.firstOrNull { it.id == id }

    fun downloadablePythonSources(): List<UpstreamEngineSource> =
        all.filter { it.deliveryMode == UpstreamDeliveryMode.RUNTIME_PYTHON_WHEEL }

    fun isAllowedHost(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        val lower = host.lowercase()
        return lower in allowedHosts
    }
}
