package com.example.core.extractor

import android.media.MediaMetadataRetriever
import com.example.core.diagnostics.PlatformFailureReport
import com.example.core.diagnostics.PlatformRuntimeDiagnostic
import com.example.core.recovery.FailureStage
import com.example.core.recovery.Http403DiagnosticReport
import com.example.core.recovery.YouTube403SelfRepair
import com.example.core.recovery.YouTubeAuthConfigStore
import com.example.core.runtime.EmbeddedPythonBridge
import com.example.core.runtime.PythonExtractOutcome
import com.example.core.storage.EngineFileStore
import com.example.data.model.SignedManifest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

class MediaExtractorService(
    private val fileStore: EngineFileStore,
    private val http403Repair: YouTube403SelfRepair? = null,
    private val authStore: YouTubeAuthConfigStore? = null,
    private val platformDiagnostic: PlatformRuntimeDiagnostic? = null,
    private val pythonBridge: EmbeddedPythonBridge? = null,
) {
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val userAgent = YouTube403SelfRepair.DEFAULT_CLIENT_UA

    private val directVideoExts = setOf("mp4", "webm", "mkv", "mov", "m4v", "3gp", "ts")
    private val directAudioExts = setOf("mp3", "m4a", "aac", "opus", "ogg", "flac", "wav")

    sealed interface ExtractResult {
        data class Ok(val media: ExtractedMedia) : ExtractResult
        data class EngineBroken(val engineId: String, val title: String, val detail: String) : ExtractResult
        data class AccessRestricted(val report: Http403DiagnosticReport) : ExtractResult
        data class Failed(
            val title: String,
            val detail: String,
            val isDrmOrUnsupported: Boolean = false,
            val platformReport: PlatformFailureReport? = null,
        ) : ExtractResult
    }

    private fun buildRequestHeaders(url: String): Map<String, String> {
        val base = mapOf("User-Agent" to userAgent)
        return http403Repair?.normalizedClientHeaders(base, url) ?: base.let {
            val cookie = authStore?.cookieHeaderForUrl(url)
            if (!cookie.isNullOrBlank()) it + ("Cookie" to cookie) else it
        }
    }

    private fun Request.Builder.applyHeaders(headers: Map<String, String>): Request.Builder {
        headers.forEach { (k, v) -> header(k, v) }
        return this
    }

    private fun diagnoseRestriction(
        url: String,
        statusCode: Int,
        bodySnippet: String,
        responseHeaders: Map<String, String>,
        requestHeaders: Map<String, String>,
        manifest: SignedManifest? = null,
    ): ExtractResult.AccessRestricted {
        val helper = http403Repair ?: YouTube403SelfRepair(fileStore, authStore)
        val report = helper.diagnose(
            stage = FailureStage.METADATA_EXTRACTION,
            failingUrl = url,
            httpStatusCode = statusCode,
            responseBodySnippet = bodySnippet,
            responseHeaders = responseHeaders,
            requestHeaders = requestHeaders,
            manifest = manifest,
        )
        return ExtractResult.AccessRestricted(report)
    }

    suspend fun extract(
        rawUrl: String,
        playlistAudioSettings: PlaylistAudioSettings = PlaylistAudioSettings(),
    ): ExtractResult = withContext(Dispatchers.IO) {
        val trimmed = rawUrl.trim()
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return@withContext ExtractResult.Failed(
                title = "Invalid URL format",
                detail = "Please enter a valid http:// or https:// media link.",
            )
        }

        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") {
            return@withContext ExtractResult.Failed(
                title = "Unsupported URL scheme",
                detail = "Only http:// and https:// links are allowed for security.",
            )
        }
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
        if (host.isBlank()) {
            return@withContext ExtractResult.Failed(
                title = "Missing host name",
                detail = "Could not parse the website domain from this link.",
            )
        }

        // Self-healing integration: verify active extractor_modules/extractors.json before running!
        val extractorCheck = checkExtractorEngine(trimmed)
        if (extractorCheck is ExtractResult.EngineBroken) {
            return@withContext extractorCheck
        }
        if (extractorCheck is ExtractResult.Failed && extractorCheck.isDrmOrUnsupported) {
            return@withContext extractorCheck
        }

        val pathExt = uri.path.orEmpty()
            .substringAfterLast('.', "")
            .substringBefore('?')
            .lowercase(Locale.ROOT)

        try {
            when {
                pathExt == "m3u8" -> extractHlsPlaylist(trimmed, host)
                pathExt == "mpd" -> extractDashManifest(trimmed, host)
                pathExt in directVideoExts -> extractDirectMedia(trimmed, host, isAudio = false)
                pathExt in directAudioExts -> extractDirectMedia(trimmed, host, isAudio = true)
                else -> {
                    val pyOutcome = pythonBridge?.extractMedia(
                        url = trimmed,
                        cookiesFile = authStore?.cookieFileForYtDlp(),
                        playlistAudioEnabled = playlistAudioSettings.enabled,
                        playlistMaxItems = playlistAudioSettings.maxItems.limit,
                    )
                    when (pyOutcome) {
                        is PythonExtractOutcome.Ok -> ExtractResult.Ok(pyOutcome.media)
                        is PythonExtractOutcome.HttpError -> diagnoseRestriction(
                            url = trimmed,
                            statusCode = pyOutcome.httpStatus,
                            bodySnippet = pyOutcome.errorMessage,
                            responseHeaders = emptyMap(),
                            requestHeaders = buildRequestHeaders(trimmed),
                        )
                        is PythonExtractOutcome.Failed -> {
                            val diag = (platformDiagnostic ?: PlatformRuntimeDiagnostic(null, fileStore)).buildFailureReport(
                                url = trimmed,
                                failureStage = pyOutcome.stage,
                                httpStatus = null,
                                summary = pyOutcome.errorMessage,
                                overrideExtractor = pyOutcome.extractor,
                            )
                            val isYoutubeHost = host.contains("youtube.com") || host.contains("youtu.be")
                            val fallback = if (isYoutubeHost) null else probeAndExtract(trimmed, host)
                            if (fallback is ExtractResult.Ok && fallback.media.formats.isNotEmpty()) {
                                fallback
                            } else {
                                ExtractResult.Failed(
                                    title = "Extraction failed (${pyOutcome.stage})",
                                    detail = pyOutcome.errorMessage,
                                    platformReport = diag,
                                )
                            }
                        }
                        is PythonExtractOutcome.Unavailable, null -> probeAndExtract(trimmed, host)
                    }
                }
            }
        } catch (e: Exception) {
            ExtractResult.Failed(
                title = "Connection or parse error",
                detail = "${e.javaClass.simpleName}: ${e.message ?: "Unable to reach URL."}",
            )
        }
    }

    private fun checkExtractorEngine(url: String): ExtractResult? {
        val extFile = File(fileStore.activeComponentDir("extractor_modules"), "extractors.json")
        if (!extFile.exists()) {
            return ExtractResult.EngineBroken(
                engineId = "extractor_modules",
                title = "Extractor Modules missing",
                detail = "Active extractors.json was not found. Tap Repair to restore the signed bundle and retry automatically.",
            )
        }
        return try {
            val obj = JSONObject(extFile.readText())
            val rules = obj.optJSONArray("rules") ?: JSONArray()
            for (i in 0 until rules.length()) {
                val r = rules.getJSONObject(i)
                val patternStr = r.getString("pattern")
                val mode = r.optString("mode", "")
                if (Pattern.compile(patternStr).matcher(url).matches()) {
                    if (mode.startsWith("drm")) {
                        return ExtractResult.Failed(
                            title = "DRM-protected media cannot be downloaded",
                            detail = "Host matches a Widevine/FairPlay encrypted rule ($mode). MediaX never bypasses DRM.",
                            isDrmOrUnsupported = true,
                        )
                    }
                }
            }
            null
        } catch (e: Exception) {
            ExtractResult.EngineBroken(
                engineId = "extractor_modules",
                title = "Extractor Modules corrupted",
                detail = "Active extractors.json failed to parse (${e.message}). Tap Repair & Retry to self-heal from the signed vault.",
            )
        }
    }

    private fun probeAndExtract(url: String, host: String): ExtractResult {
        val headReq = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .head()
            .build()

        val contentType = try {
            httpClient.newCall(headReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    resp.header("Content-Type").orEmpty().lowercase(Locale.ROOT)
                } else {
                    ""
                }
            }
        } catch (_: Exception) {
            ""
        }

        return when {
            contentType.contains("mpegurl") || contentType.contains("vnd.apple.mpegurl") ->
                extractHlsPlaylist(url, host)
            contentType.contains("dash+xml") ->
                extractDashManifest(url, host)
            contentType.startsWith("video/") ->
                extractDirectMedia(url, host, isAudio = false)
            contentType.startsWith("audio/") ->
                extractDirectMedia(url, host, isAudio = true)
            else -> extractHtmlPage(url, host)
        }
    }

    private fun extractDirectMedia(
        url: String,
        host: String,
        isAudio: Boolean,
        overrideTitle: String? = null,
        overrideThumb: String? = null,
    ): ExtractResult {
        var contentLength: Long? = null
        var contentType = if (isAudio) "audio/mpeg" else "video/mp4"
        var dispositionName: String? = null

        val reqHeaders = buildRequestHeaders(url)
        val probeReq = Request.Builder()
            .url(url)
            .applyHeaders(reqHeaders)
            .header("Range", "bytes=0-0")
            .get()
            .build()

        httpClient.newCall(probeReq).execute().use { resp ->
            if (resp.code == 403 || resp.code == 429) {
                val snippet = runCatching { resp.peekBody(2048L).string() }.getOrDefault("")
                val respHdrs = resp.headers.names().associateWith { resp.header(it).orEmpty() }
                return diagnoseRestriction(url, resp.code, snippet, respHdrs, reqHeaders)
            }
            if (!resp.isSuccessful && resp.code != 206) {
                val diag = (platformDiagnostic ?: PlatformRuntimeDiagnostic(null, fileStore)).buildFailureReport(
                    url = url,
                    failureStage = "Metadata Extraction (Direct Probe)",
                    httpStatus = resp.code,
                    summary = "Remote server returned HTTP ${resp.code} for direct media.",
                )
                return ExtractResult.Failed(
                    title = "Remote server returned HTTP ${resp.code}",
                    detail = "Unable to access this media file directly. The server may require login or have expired the link.",
                    platformReport = diag,
                )
            }
            resp.header("Content-Type")?.let { if (it.isNotBlank()) contentType = it.substringBefore(';').trim() }
            val contentRange = resp.header("Content-Range")
            contentLength = contentRange?.substringAfterLast('/')?.toLongOrNull()
                ?: resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 1L }
            dispositionName = parseContentDispositionFilename(resp.header("Content-Disposition"))
        }

        // Real metadata inspection using Android MediaMetadataRetriever
        var widthPx = 0
        var heightPx = 0
        var durationMs: Long? = null
        var bitrateBps: Long? = null
        var metaTitle: String? = null

        try {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(url, mapOf("User-Agent" to userAgent))
                widthPx = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                heightPx = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                bitrateBps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()
                metaTitle = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
            } finally {
                retriever.release()
            }
        } catch (_: Exception) {
            // Remote server may block byte-range seeks for retriever; fall back cleanly to HTTP metadata.
        }

        val urlFile = URI(url).path.orEmpty().substringAfterLast('/').ifBlank { "media_stream" }
        val ext = contentTypeToExt(contentType, urlFile)
        val finalTitle = overrideTitle ?: metaTitle ?: dispositionName ?: urlFile
        val isActuallyAudio = isAudio || contentType.startsWith("audio/")

        val formats = if (isActuallyAudio) {
            listOf(
                MediaFormatOption(
                    id = "direct_${ext}_audio",
                    label = "Audio Only (${ext.uppercase(Locale.ROOT)})",
                    resolution = "Audio Only",
                    heightPx = -1,
                    widthPx = 0,
                    container = ext.uppercase(Locale.ROOT),
                    codecs = contentType,
                    bitrateBps = bitrateBps,
                    estimatedSizeBytes = contentLength,
                    frameRate = null,
                    isAudioOnly = true,
                    kind = StreamKind.DIRECT_AUDIO,
                    downloadUrl = url,
                    sourceHeaders = mapOf("User-Agent" to userAgent),
                    sourceTag = "Original",
                ),
            )
        } else {
            ResolutionLadder.buildDirectVideoLadder(
                url = url,
                ext = ext,
                contentType = contentType,
                sourceWidthPx = widthPx,
                sourceHeightPx = heightPx,
                durationMs = durationMs,
                sourceBitrateBps = bitrateBps,
                sourceSizeBytes = contentLength,
                headers = mapOf("User-Agent" to userAgent),
                titleHint = finalTitle,
            )
        }

        val maxH = formats.filter { !it.isAudioOnly }.maxOfOrNull { it.heightPx } ?: 0
        val descText = if (isActuallyAudio) {
            "Direct $contentType audio stream inspected from $host."
        } else {
            "Inspected $contentType from $host • ${formats.count { !it.isAudioOnly }} resolutions from ${if (maxH >= 2160) "4K" else "${maxH}p"} down to 144p."
        }

        return ExtractResult.Ok(
            ExtractedMedia(
                sourceUrl = url,
                title = finalTitle,
                siteName = host,
                description = descText,
                thumbnailUrl = overrideThumb,
                durationMs = durationMs,
                uploader = host,
                extractorUsed = "direct_http + Media3 ladder",
                formats = formats,
            ),
        )
    }

    private fun extractDashManifest(
        url: String,
        host: String,
        overrideTitle: String? = null,
        overrideThumb: String? = null,
        overrideDesc: String? = null,
    ): ExtractResult {
        val reqHeaders = buildRequestHeaders(url)
        val req = Request.Builder().url(url).applyHeaders(reqHeaders).get().build()
        val xml = httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 403 || resp.code == 429) {
                val snippet = runCatching { resp.peekBody(2048L).string() }.getOrDefault("")
                val respHdrs = resp.headers.names().associateWith { resp.header(it).orEmpty() }
                return diagnoseRestriction(url, resp.code, snippet, respHdrs, reqHeaders)
            }
            if (!resp.isSuccessful) {
                val diag = (platformDiagnostic ?: PlatformRuntimeDiagnostic(null, fileStore)).buildFailureReport(
                    url = url,
                    failureStage = "Metadata Extraction (DASH Manifest)",
                    httpStatus = resp.code,
                    summary = "DASH manifest returned HTTP ${resp.code} from $host.",
                    overrideExtractor = "dash_mpd_parser",
                )
                return ExtractResult.Failed(
                    title = "DASH manifest returned HTTP ${resp.code}",
                    detail = "Could not load the .mpd manifest from $host.",
                    platformReport = diag,
                )
            }
            resp.body?.string().orEmpty()
        }
        if (xml.contains("ContentProtection", ignoreCase = true) &&
            (xml.contains("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed", ignoreCase = true) ||
                xml.contains("widevine", ignoreCase = true) ||
                xml.contains("playready", ignoreCase = true))
        ) {
            return ExtractResult.Failed(
                title = "DRM-encrypted DASH stream",
                detail = "This DASH manifest uses Widevine/PlayReady encryption and cannot be downloaded.",
                isDrmOrUnsupported = true,
            )
        }
        val (durationMs, variants) = ResolutionLadder.parseDashManifest(
            mpdXml = xml,
            baseUrl = url,
            headers = mapOf("User-Agent" to userAgent),
        )
        if (variants.isEmpty()) {
            return ExtractResult.Failed(
                title = "No DASH resolutions found",
                detail = "Could not parse playable video representations from the .mpd manifest.",
            )
        }
        val title = overrideTitle ?: URI(url).path.orEmpty().substringAfterLast('/').ifBlank { "DASH Adaptive Stream" }
        return ExtractResult.Ok(
            ExtractedMedia(
                sourceUrl = url,
                title = title,
                siteName = host,
                description = overrideDesc ?: "Adaptive DASH stream with ${variants.count { !it.isAudioOnly }} resolutions available.",
                thumbnailUrl = overrideThumb,
                durationMs = durationMs,
                uploader = host,
                extractorUsed = "dash_mpd_parser",
                formats = variants,
            ),
        )
    }

    private fun extractHlsPlaylist(
        url: String,
        host: String,
        overrideTitle: String? = null,
        overrideThumb: String? = null,
        overrideDesc: String? = null,
    ): ExtractResult {
        val reqHeaders = buildRequestHeaders(url)
        val req = Request.Builder().url(url).applyHeaders(reqHeaders).get().build()
        val body = httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 403 || resp.code == 429) {
                val snippet = runCatching { resp.peekBody(2048L).string() }.getOrDefault("")
                val respHdrs = resp.headers.names().associateWith { resp.header(it).orEmpty() }
                return diagnoseRestriction(url, resp.code, snippet, respHdrs, reqHeaders)
            }
            if (!resp.isSuccessful) {
                val diag = (platformDiagnostic ?: PlatformRuntimeDiagnostic(null, fileStore)).buildFailureReport(
                    url = url,
                    failureStage = "Metadata Extraction (HLS Playlist)",
                    httpStatus = resp.code,
                    summary = "HLS playlist returned HTTP ${resp.code} from $host.",
                    overrideExtractor = "hls_m3u8_parser",
                )
                return ExtractResult.Failed(
                    title = "HLS playlist returned HTTP ${resp.code}",
                    detail = "Could not load the .m3u8 manifest from $host.",
                    platformReport = diag,
                )
            }
            resp.body?.string().orEmpty()
        }

        if (!body.trimStart().startsWith("#EXTM3U")) {
            return ExtractResult.Failed(
                title = "Not a valid HLS playlist",
                detail = "The response did not contain the #EXTM3U header.",
            )
        }

        if (body.contains("SAMPLE-AES", ignoreCase = true) ||
            body.contains("com.apple.streamingkeydelivery", ignoreCase = true) ||
            body.contains("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed", ignoreCase = true)
        ) {
            return ExtractResult.Failed(
                title = "DRM-encrypted HLS stream",
                detail = "This playlist uses Widevine/FairPlay encryption and cannot be downloaded.",
                isDrmOrUnsupported = true,
            )
        }

        val parsed = parseHlsMasterPlaylist(body, url)
        val formats = if (parsed.isNotEmpty()) {
            val estDurationMs = estimateFirstVariantDurationMs(parsed.first().downloadUrl)
            val withSizes = parsed.map { opt ->
                val estBytes = if (estDurationMs != null && opt.bitrateBps != null && opt.bitrateBps > 0) {
                    (opt.bitrateBps / 8L) * (estDurationMs / 1000L)
                } else {
                    null
                }
                opt.copy(estimatedSizeBytes = estBytes)
            }.sortedWith(compareByDescending<MediaFormatOption> { it.heightPx }.thenByDescending { it.bitrateBps ?: 0L })

            val title = overrideTitle ?: URI(url).path.orEmpty().substringAfterLast('/').ifBlank { "HLS Adaptive Stream" }
            return ExtractResult.Ok(
                ExtractedMedia(
                    sourceUrl = url,
                    title = title,
                    siteName = host,
                    description = overrideDesc ?: "Adaptive HLS master playlist with ${withSizes.size} available stream quality variant(s).",
                    thumbnailUrl = overrideThumb,
                    durationMs = estDurationMs,
                    uploader = host,
                    extractorUsed = "hls_m3u8_parser",
                    formats = withSizes,
                ),
            )
        } else {
            // Single media playlist (not master)
            val durationMs = parseHlsMediaDurationMs(body)
            listOf(
                MediaFormatOption(
                    id = "hls_single",
                    label = "HLS Stream (Original)",
                    resolution = "Auto",
                    heightPx = 0,
                    widthPx = 0,
                    container = "TS",
                    codecs = "HLS",
                    bitrateBps = null,
                    estimatedSizeBytes = null,
                    frameRate = null,
                    isAudioOnly = false,
                    kind = StreamKind.HLS_VARIANT,
                    downloadUrl = url,
                    sourceHeaders = mapOf("User-Agent" to userAgent),
                ),
            ).also {
                val title = overrideTitle ?: URI(url).path.orEmpty().substringAfterLast('/').ifBlank { "HLS Video Stream" }
                return ExtractResult.Ok(
                    ExtractedMedia(
                        sourceUrl = url,
                        title = title,
                        siteName = host,
                        description = overrideDesc ?: "Single-quality HLS media playlist.",
                        thumbnailUrl = overrideThumb,
                        durationMs = durationMs,
                        uploader = host,
                        extractorUsed = "hls_m3u8_parser",
                        formats = it,
                    ),
                )
            }
        }
    }

    internal fun parseHlsMasterPlaylist(playlistText: String, baseUrl: String): List<MediaFormatOption> {
        val lines = playlistText.lines().map { it.trim() }
        val results = mutableListOf<MediaFormatOption>()
        var pendingInf: String? = null

        lines.forEachIndexed { idx, line ->
            when {
                line.startsWith("#EXT-X-STREAM-INF:") -> pendingInf = line.removePrefix("#EXT-X-STREAM-INF:")
                line.startsWith("#EXT-X-MEDIA:") && line.contains("TYPE=AUDIO", ignoreCase = true) -> {
                    val uriMatch = Regex("""URI="([^"]+)"""").find(line)
                    if (uriMatch != null) {
                        val audioUrl = resolveUrl(baseUrl, uriMatch.groupValues[1])
                        val name = Regex("""NAME="([^"]+)"""").find(line)?.groupValues?.get(1) ?: "Audio"
                        val lang = Regex("""LANGUAGE="([^"]+)"""").find(line)?.groupValues?.get(1)
                        results += MediaFormatOption(
                            id = "hls_audio_$idx",
                            label = if (lang != null) "Audio • $name ($lang)" else "Audio • $name",
                            resolution = "Audio Only",
                            heightPx = -1,
                            widthPx = 0,
                            container = "TS",
                            codecs = "AAC",
                            bitrateBps = 128_000L,
                            estimatedSizeBytes = null,
                            frameRate = null,
                            isAudioOnly = true,
                            kind = StreamKind.HLS_VARIANT,
                            downloadUrl = audioUrl,
                            sourceHeaders = mapOf("User-Agent" to userAgent),
                        )
                    }
                }
                pendingInf != null && line.isNotBlank() && !line.startsWith("#") -> {
                    val attrs = pendingInf ?: return@forEachIndexed
                    pendingInf = null
                    val variantUrl = resolveUrl(baseUrl, line)
                    val resMatch = Regex("""RESOLUTION=(\d+)x(\d+)""", RegexOption.IGNORE_CASE).find(attrs)
                    val w = resMatch?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    val h = resMatch?.groupValues?.get(2)?.toIntOrNull() ?: 0
                    val bw = Regex("""AVERAGE-BANDWIDTH=(\d+)""", RegexOption.IGNORE_CASE).find(attrs)?.groupValues?.get(1)?.toLongOrNull()
                        ?: Regex("""BANDWIDTH=(\d+)""", RegexOption.IGNORE_CASE).find(attrs)?.groupValues?.get(1)?.toLongOrNull()
                    val fps = Regex("""FRAME-RATE=([0-9.]+)""", RegexOption.IGNORE_CASE).find(attrs)?.groupValues?.get(1)?.toDoubleOrNull()
                    val codecs = Regex("""CODECS="([^"]+)"""").find(attrs)?.groupValues?.get(1) ?: "HLS"

                    val tier = when {
                        h >= 2160 -> "4K UHD"
                        h >= 1440 -> "1440p QHD"
                        h >= 1080 -> "1080p Full HD"
                        h >= 720 -> "720p HD"
                        h >= 480 -> "480p SD"
                        h > 0 -> "${h}p"
                        else -> "Adaptive"
                    }
                    val label = if (fps != null && fps > 35.0) "$tier ${fps.toInt()}fps" else tier

                    results += MediaFormatOption(
                        id = "hls_${w}x${h}_${bw ?: idx}",
                        label = label,
                        resolution = if (w > 0 && h > 0) "${w}×${h}" else "Auto",
                        heightPx = h,
                        widthPx = w,
                        container = "TS",
                        codecs = codecs,
                        bitrateBps = bw,
                        estimatedSizeBytes = null,
                        frameRate = fps,
                        isAudioOnly = false,
                        kind = StreamKind.HLS_VARIANT,
                        downloadUrl = variantUrl,
                        sourceHeaders = mapOf("User-Agent" to userAgent),
                        sourceTag = "Server stream",
                    )
                }
            }
        }
        return results
    }

    private fun estimateFirstVariantDurationMs(variantUrl: String): Long? {
        return try {
            val req = Request.Builder().url(variantUrl).header("User-Agent", userAgent).get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                parseHlsMediaDurationMs(resp.body?.string().orEmpty())
            }
        } catch (_: Exception) {
            null
        }
    }

    internal fun parseHlsMediaDurationMs(playlistText: String): Long? {
        val matches = Regex("""#EXTINF:([0-9.]+)""").findAll(playlistText)
        var totalSec = 0.0
        var count = 0
        matches.forEach { m ->
            val v = m.groupValues[1].toDoubleOrNull()
            if (v != null) {
                totalSec += v
                count++
            }
        }
        return if (count > 0) (totalSec * 1000.0).toLong() else null
    }

    private fun extractHtmlPage(url: String, host: String): ExtractResult {
        val reqHeaders = buildRequestHeaders(url)
        val req = Request.Builder()
            .url(url)
            .applyHeaders(reqHeaders)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .get()
            .build()

        val html = httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 403 || resp.code == 429) {
                val snippet = runCatching { resp.peekBody(4096L).string() }.getOrDefault("")
                val respHdrs = resp.headers.names().associateWith { resp.header(it).orEmpty() }
                return diagnoseRestriction(url, resp.code, snippet, respHdrs, reqHeaders)
            }
            if (!resp.isSuccessful) {
                val diag = (platformDiagnostic ?: PlatformRuntimeDiagnostic(null, fileStore)).buildFailureReport(
                    url = url,
                    failureStage = "Metadata Extraction (HTML Page)",
                    httpStatus = resp.code,
                    summary = "Page returned HTTP ${resp.code} from $host.",
                )
                return ExtractResult.Failed(
                    title = "Page returned HTTP ${resp.code}",
                    detail = "Server denied access or returned an error for $host.",
                    platformReport = diag,
                )
            }
            val ct = resp.header("Content-Type").orEmpty().lowercase(Locale.ROOT)
            if (ct.startsWith("video/")) {
                return extractDirectMedia(url, host, isAudio = false)
            }
            if (ct.startsWith("audio/")) {
                return extractDirectMedia(url, host, isAudio = true)
            }
            // Cap HTML read to 1.5MB for safety
            val source = resp.body?.source() ?: return ExtractResult.Failed("Empty response", "No content returned from $host.")
            source.request(1_500_000L)
            source.buffer.clone().readUtf8(minOf(source.buffer.size, 1_500_000L))
        }

        val title = findMetaContent(html, "og:title")
            ?: findMetaContent(html, "twitter:title")
            ?: Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(html)?.groupValues?.get(1)?.let(::decodeHtmlEntities)?.trim()
            ?: host
        val description = findMetaContent(html, "og:description")
            ?: findMetaContent(html, "description")
            ?: ""
        val thumb = findMetaContent(html, "og:image")
            ?: findMetaContent(html, "twitter:image")
            ?: findJsonLdField(html, "thumbnailUrl")
        val resolvedThumb = thumb?.let { resolveUrl(url, it) }
        val siteName = findMetaContent(html, "og:site_name") ?: host
        val durationIso = findJsonLdField(html, "duration")
        val durationMs = parseIsoDurationMs(durationIso)

        val discovered = linkedSetOf<String>()
        listOf("og:video:secure_url", "og:video:url", "og:video", "og:audio").forEach { prop ->
            findMetaContent(html, prop)?.let { discovered += resolveUrl(url, decodeHtmlEntities(it)) }
        }
        findJsonLdField(html, "contentUrl")?.let { discovered += resolveUrl(url, decodeHtmlEntities(it)) }

        Regex("""<(?:video|source)[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .findAll(html).forEach { m ->
                discovered += resolveUrl(url, decodeHtmlEntities(m.groupValues[1]))
            }

        Regex("""https?://[^"'\\s<>]+\.(?:m3u8|mpd|mp4|webm|m4a|mp3)(?:\?[^"'\\s<>]*)?""", RegexOption.IGNORE_CASE)
            .findAll(html).take(12).forEach { m ->
                discovered += decodeHtmlEntities(m.value)
            }

        val cleanStreams = discovered
            .filter { it.startsWith("http://") || it.startsWith("https://") }
            .filterNot { it.contains("analytics", ignoreCase = true) || it.endsWith(".jpg", true) || it.endsWith(".png", true) }
            .distinct()
            .take(12)

        // Prioritize HLS/DASH master playlists first since they yield full server resolution ladders
        val hlsUrl = cleanStreams.firstOrNull { it.substringBefore('?').endsWith(".m3u8", ignoreCase = true) }
        if (hlsUrl != null) {
            val hlsRes = extractHlsPlaylist(
                url = hlsUrl,
                host = siteName,
                overrideTitle = title,
                overrideThumb = resolvedThumb,
                overrideDesc = description.ifBlank { null },
            )
            if (hlsRes is ExtractResult.Ok) return hlsRes
        }

        val dashUrl = cleanStreams.firstOrNull { it.substringBefore('?').endsWith(".mpd", ignoreCase = true) }
        if (dashUrl != null) {
            val dashRes = extractDashManifest(
                url = dashUrl,
                host = siteName,
                overrideTitle = title,
                overrideThumb = resolvedThumb,
                overrideDesc = description.ifBlank { null },
            )
            if (dashRes is ExtractResult.Ok) return dashRes
        }

        // If page exposes a single direct video link, expand it into the full 144p..source resolution ladder!
        val videoStreams = cleanStreams.filter {
            val e = URI(it).path.orEmpty().substringAfterLast('.', "").lowercase(Locale.ROOT)
            e in directVideoExts
        }
        if (videoStreams.size == 1 && cleanStreams.none { it.substringBefore('?').endsWith(".m3u8", true) }) {
            val directRes = extractDirectMedia(
                url = videoStreams.first(),
                host = siteName,
                isAudio = false,
                overrideTitle = title,
                overrideThumb = resolvedThumb,
            )
            if (directRes is ExtractResult.Ok) return directRes
        }

        val formats = mutableListOf<MediaFormatOption>()
        cleanStreams.forEachIndexed { idx, streamUrl ->
            val ext = URI(streamUrl).path.orEmpty().substringAfterLast('.', "").lowercase(Locale.ROOT)
            val isAudio = ext in directAudioExts
            val isHls = ext == "m3u8"
            if (isHls) {
                formats += MediaFormatOption(
                    id = "page_hls_$idx",
                    label = "HLS Stream #${idx + 1}",
                    resolution = "Auto",
                    heightPx = 720,
                    widthPx = 0,
                    container = "TS",
                    codecs = "HLS",
                    bitrateBps = null,
                    estimatedSizeBytes = null,
                    frameRate = null,
                    isAudioOnly = false,
                    kind = StreamKind.HLS_VARIANT,
                    downloadUrl = streamUrl,
                    sourceHeaders = mapOf("User-Agent" to userAgent),
                )
            } else {
                val resGuess = Regex("""(\d{3,4})p""").find(streamUrl)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val sizeAndDims = quickHeadInspect(streamUrl)
                formats += MediaFormatOption(
                    id = "page_stream_$idx",
                    label = when {
                        isAudio -> "Audio (${ext.uppercase(Locale.ROOT)})"
                        resGuess > 0 -> "${resGuess}p (${ext.uppercase(Locale.ROOT).ifBlank { "MP4" }})"
                        else -> "Video Stream #${idx + 1} (${ext.uppercase(Locale.ROOT).ifBlank { "MP4" }})"
                    },
                    resolution = if (resGuess > 0) "${resGuess}p" else if (isAudio) "Audio Only" else "Original",
                    heightPx = if (isAudio) -1 else resGuess,
                    widthPx = 0,
                    container = ext.uppercase(Locale.ROOT).ifBlank { "MP4" },
                    codecs = sizeAndDims.second,
                    bitrateBps = null,
                    estimatedSizeBytes = sizeAndDims.first,
                    frameRate = null,
                    isAudioOnly = isAudio,
                    kind = if (isAudio) StreamKind.DIRECT_AUDIO else StreamKind.DIRECT_VIDEO,
                    downloadUrl = streamUrl,
                    sourceHeaders = mapOf("User-Agent" to userAgent),
                )
            }
        }

        val sortedFormats = formats.sortedByDescending { it.heightPx }
        val drmHint = html.contains("widevine", ignoreCase = true) ||
            html.contains("fairplay", ignoreCase = true) ||
            html.contains("encrypted-media", ignoreCase = true)

        val diagHelper = platformDiagnostic ?: PlatformRuntimeDiagnostic(null, fileStore)
        val platformInfo = diagHelper.classifyPlatform(url)
        val caps = diagHelper.inspectCapabilities()

        if (sortedFormats.isEmpty() && !drmHint && platformInfo.requiresNativeEngine && !caps.isTermuxParityReady) {
            val report = diagHelper.buildFailureReport(
                url = url,
                failureStage = "Runtime Capability Check",
                httpStatus = null,
                summary = "${platformInfo.platformName} requires an embedded CPython yt-dlp runtime with a JS runtime (QuickJS/Deno) and native FFmpeg. This APK currently bundles declarative JSON manifests only.",
            )
            return ExtractResult.Failed(
                title = "${platformInfo.platformName}: Embedded engine required",
                detail = report.summary,
                isDrmOrUnsupported = false,
                platformReport = report,
            )
        }

        val notice = when {
            sortedFormats.isEmpty() && drmHint ->
                "This page appears to use DRM encryption (Widevine/FairPlay). MediaX cannot extract protected streams."
            sortedFormats.isEmpty() ->
                "Metadata extracted cleanly, but no direct downloadable MP4/WebM/HLS stream URL was exposed in the page HTML. Sites using JS-signed/dynamic streams require the embedded CPython yt-dlp runtime."
            else -> null
        }

        return ExtractResult.Ok(
            ExtractedMedia(
                sourceUrl = url,
                title = title,
                siteName = siteName,
                description = description,
                thumbnailUrl = resolvedThumb,
                durationMs = durationMs,
                uploader = siteName,
                extractorUsed = "html_opengraph + jsonld_extractor",
                formats = sortedFormats,
                isDrmRestricted = sortedFormats.isEmpty() && drmHint,
                notice = notice,
            ),
        )
    }

    private fun quickHeadInspect(url: String): Pair<Long?, String> {
        return try {
            val req = Request.Builder().url(url).header("User-Agent", userAgent).head().build()
            httpClient.newCall(req).execute().use { resp ->
                val len = resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0 }
                val ct = resp.header("Content-Type")?.substringBefore(';')?.trim().orEmpty().ifBlank { "video/mp4" }
                len to ct
            }
        } catch (_: Exception) {
            null to "video/mp4"
        }
    }

    private fun findMetaContent(html: String, key: String): String? {
        val patterns = listOf(
            Regex("""<meta[^>]+(?:property|name)=["']${Regex.escape(key)}["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["']${Regex.escape(key)}["']""", RegexOption.IGNORE_CASE),
        )
        for (p in patterns) {
            val match = p.find(html)
            if (match != null) return decodeHtmlEntities(match.groupValues[1].trim())
        }
        return null
    }

    private fun findJsonLdField(html: String, field: String): String? {
        val match = Regex(""""${Regex.escape(field)}"\s*:\s*"([^"]+)"""", RegexOption.IGNORE_CASE).find(html)
        return match?.groupValues?.get(1)?.replace("\\/", "/")
    }

    private fun parseIsoDurationMs(iso: String?): Long? = ResolutionLadder.parseIsoDurationMs(iso)

    private fun parseContentDispositionFilename(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val m = Regex("""filename\*?=(?:UTF-8'')?["']?([^"';]+)["']?""", RegexOption.IGNORE_CASE).find(header)
        return m?.groupValues?.get(1)?.trim()
    }

    private fun contentTypeToExt(ct: String, fallbackFile: String): String {
        val fromFile = fallbackFile.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (fromFile in directVideoExts || fromFile in directAudioExts) return fromFile
        return when {
            ct.contains("mp4") -> "mp4"
            ct.contains("webm") -> "webm"
            ct.contains("matroska") || ct.contains("mkv") -> "mkv"
            ct.contains("quicktime") -> "mov"
            ct.contains("mpeg") -> "mp3"
            ct.contains("flac") -> "flac"
            ct.contains("ogg") || ct.contains("opus") -> "ogg"
            ct.contains("aac") -> "aac"
            else -> "mp4"
        }
    }

    private fun resolveUrl(baseUrl: String, relative: String): String {
        return try {
            URI(baseUrl).resolve(relative.trim()).toString()
        } catch (_: Exception) {
            relative.trim()
        }
    }

    private fun decodeHtmlEntities(input: String): String {
        return input
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
    }
}
