package com.example.core.manifest

/**
 * Registry of trusted official upstream sources for MediaX engines.
 * Never uses fictional domains or silently installs unverified third-party binaries.
 */
data class UpstreamEngineSource(
    val id: String,
    val displayName: String,
    val officialRepoUrl: String,
    val latestReleaseApiUrl: String? = null,
    val note: String,
)

object UpstreamEngineSources {
    val all: List<UpstreamEngineSource> = listOf(
        UpstreamEngineSource(
            id = "yt_dlp",
            displayName = "yt-dlp",
            officialRepoUrl = "https://github.com/yt-dlp/yt-dlp",
            latestReleaseApiUrl = "https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest",
            note = "Bundled via Chaquopy pip from PyPI upstream release; native challenge runtime uses QuickJS.",
        ),
        UpstreamEngineSource(
            id = "gallery_dl",
            displayName = "gallery-dl",
            officialRepoUrl = "https://github.com/mikf/gallery-dl",
            latestReleaseApiUrl = "https://api.github.com/repos/mikf/gallery-dl/releases/latest",
            note = "Bundled via Chaquopy pip from upstream source wheel.",
        ),
        UpstreamEngineSource(
            id = "streamlink",
            displayName = "Streamlink",
            officialRepoUrl = "https://github.com/streamlink/streamlink",
            latestReleaseApiUrl = "https://api.github.com/repos/streamlink/streamlink/releases/latest",
            note = "Bundled via Chaquopy pip from upstream source release.",
        ),
        UpstreamEngineSource(
            id = "you_get",
            displayName = "you-get",
            officialRepoUrl = "https://github.com/soimort/you-get",
            latestReleaseApiUrl = "https://api.github.com/repos/soimort/you-get/releases/latest",
            note = "Bundled via Chaquopy pip as fallback resolver for supported public sites.",
        ),
        UpstreamEngineSource(
            id = "ffmpeg",
            displayName = "FFmpeg",
            officialRepoUrl = "https://ffmpeg.org/",
            latestReleaseApiUrl = null,
            note = "Packaged for Android ABIs via youtubedl-android ffmpeg module; native updates ship in signed APKs.",
        ),
        UpstreamEngineSource(
            id = "aria2",
            displayName = "aria2",
            officialRepoUrl = "https://github.com/aria2/aria2",
            latestReleaseApiUrl = "https://api.github.com/repos/aria2/aria2/releases/latest",
            note = "Optional external native accelerator; not bundled by default in this APK.",
        ),
        UpstreamEngineSource(
            id = "python",
            displayName = "Python",
            officialRepoUrl = "https://www.python.org/",
            latestReleaseApiUrl = null,
            note = "CPython 3.11 runtime built and packaged via Chaquopy 17.2.0.",
        ),
    )

    fun byId(id: String): UpstreamEngineSource? = all.firstOrNull { it.id == id }
}
