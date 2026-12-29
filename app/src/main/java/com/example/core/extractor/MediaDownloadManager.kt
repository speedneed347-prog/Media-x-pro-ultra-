package com.example.core.extractor

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.example.core.recovery.FailureStage
import com.example.core.recovery.YouTube403SelfRepair
import com.example.core.recovery.YouTubeAuthConfigStore
import com.example.core.runtime.EmbeddedPythonBridge
import com.example.core.runtime.PythonDownloadOutcome
import com.example.core.security.CryptoVerifier
import com.example.core.storage.EngineFileStore
import com.example.data.model.SignedManifest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

class HttpAccessDeniedException(
    val httpStatus: Int,
    val failingUrl: String,
    val responseBodySnippet: String,
    val responseHeaders: Map<String, String>,
    val requestHeaders: Map<String, String>,
) : IllegalStateException("Server returned HTTP $httpStatus")

class MediaDownloadManager(
    private val context: Context,
    private val fileStore: EngineFileStore,
    private val verifier: CryptoVerifier,
    private val http403Repair: YouTube403SelfRepair? = null,
    private val authStore: YouTubeAuthConfigStore? = null,
    private val pythonBridge: EmbeddedPythonBridge? = null,
) {
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    suspend fun downloadFormat(
        taskId: String,
        mediaTitle: String,
        format: MediaFormatOption,
        manifest: SignedManifest? = null,
        onProgress: (ActiveDownloadState) -> Unit,
    ): ActiveDownloadState = withContext(Dispatchers.IO) {
        val safeBase = truncateUtf8Bytes(sanitizeFilename(mediaTitle), maxBytes = 120).ifBlank { "mediax_video" }
        val resTag = format.resolution.replace("×", "x").replace(" ", "_").lowercase(Locale.ROOT)
        val ext = format.container.lowercase(Locale.ROOT).ifBlank { "mp4" }
        val fileName = "${safeBase}_${resTag}_${System.currentTimeMillis() % 10000}.$ext"
        val outFile = File(fileStore.vaultDir, fileName)

        val downloadStartedAt = System.currentTimeMillis()
        var state = ActiveDownloadState(
            taskId = taskId,
            title = mediaTitle,
            formatLabel = format.label,
            resolution = format.resolution,
            sourceUrl = format.downloadUrl,
            status = DownloadTaskStatus.DOWNLOADING,
            bytesDownloaded = 0L,
            totalBytes = format.estimatedSizeBytes,
            progress = 0f,
            startedAtMs = downloadStartedAt,
        )
        onProgress(state)

        var finalTargetFile = outFile
        val tempSourceFile = File(context.cacheDir, "mediax_src_${taskId}.tmp")
        try {
            val freeBytes = runCatching { StatFs(fileStore.vaultDir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
            val minRequiredBytes = ((format.estimatedSizeBytes ?: (8L * 1024L * 1024L)) + 16L * 1024L * 1024L)
                .coerceAtLeast(24L * 1024L * 1024L)
            if (freeBytes < minRequiredBytes) {
                throw IllegalStateException(
                    "Insufficient storage space: ${freeBytes / (1024 * 1024)} MB free, need at least ${minRequiredBytes / (1024 * 1024)} MB.",
                )
            }

            when {
                format.kind == StreamKind.YTDLP_ENGINE -> {
                    val bridge = pythonBridge
                        ?: throw IllegalStateException("Embedded Python runtime is unavailable for yt-dlp downloads.")
                    val selector = format.formatSelector ?: format.id
                    state = state.copy(
                        stageNote = if (format.needsMerge) "Downloading via yt-dlp + FFmpeg merge…" else "Downloading via yt-dlp…",
                    )
                    onProgress(state)
                    val outcome = bridge.downloadMedia(
                        url = format.downloadUrl,
                        formatSelector = selector,
                        outputDir = fileStore.vaultDir,
                        safeTitle = "${safeBase}_${resTag}",
                        cookiesFile = authStore?.cookieFileForYtDlp(),
                    ) { status, downloaded, total, speed, _ ->
                        val effTotal = total.takeIf { it > 0L } ?: format.estimatedSizeBytes
                        val prog = if (effTotal != null && effTotal > 0L) {
                            (downloaded.toFloat() / effTotal.toFloat()).coerceIn(0f, 0.99f)
                        } else null
                        val stageText = when (status) {
                            "finished" -> if (format.needsMerge) "Merging audio & video (FFmpeg)…" else "Finalizing file…"
                            else -> if (format.needsMerge) "Downloading streams (yt-dlp)…" else "Downloading via yt-dlp…"
                        }
                        state = state.copy(
                            status = if (status == "finished" && format.needsMerge) DownloadTaskStatus.TRANSCODING else DownloadTaskStatus.DOWNLOADING,
                            bytesDownloaded = downloaded,
                            totalBytes = effTotal,
                            speedBytesPerSec = speed,
                            progress = prog,
                            stageNote = stageText,
                        )
                        onProgress(state)
                    }
                    when (outcome) {
                        is PythonDownloadOutcome.Ok -> {
                            finalTargetFile = File(outcome.filePath)
                        }
                        is PythonDownloadOutcome.HttpError -> {
                            throw HttpAccessDeniedException(
                                httpStatus = outcome.httpStatus,
                                failingUrl = format.downloadUrl,
                                responseBodySnippet = outcome.errorMessage,
                                responseHeaders = emptyMap(),
                                requestHeaders = buildMap {
                                    put("User-Agent", YouTube403SelfRepair.DEFAULT_CLIENT_UA)
                                },
                            )
                        }
                        is PythonDownloadOutcome.Cancelled -> {
                            throw kotlinx.coroutines.CancellationException(outcome.message)
                        }
                        is PythonDownloadOutcome.Failed -> {
                            throw IllegalStateException(outcome.errorMessage)
                        }
                    }
                }

                format.kind == StreamKind.HLS_VARIANT -> {
                    downloadHlsVariant(format, outFile) { updated ->
                        state = state.copy(
                            status = updated.status,
                            bytesDownloaded = updated.bytesDownloaded,
                            totalBytes = updated.totalBytes ?: format.estimatedSizeBytes,
                            segmentsDone = updated.segmentsDone,
                            segmentsTotal = updated.segmentsTotal,
                            speedBytesPerSec = updated.speedBytesPerSec,
                            progress = updated.progress,
                            stageNote = "Downloading HLS segments…",
                        )
                        onProgress(state)
                    }
                }

                format.kind == StreamKind.DASH_VARIANT && format.downloadUrl.substringBefore('?').endsWith(".mpd", true) -> {
                    val exportStart = System.currentTimeMillis()
                    state = state.copy(
                        status = DownloadTaskStatus.TRANSCODING,
                        startedAtMs = exportStart,
                        progress = 0f,
                        stageNote = "Exporting ${format.label} from DASH…",
                    )
                    onProgress(state)
                    transcodeWithMedia3(
                        inputUri = Uri.parse(format.downloadUrl),
                        outFile = outFile,
                        targetHeightPx = format.heightPx.takeIf { !format.isAudioOnly } ?: 0,
                        audioOnly = format.isAudioOnly,
                    ) { pct ->
                        state = state.copy(
                            status = DownloadTaskStatus.TRANSCODING,
                            progress = pct,
                            stageNote = if (format.isAudioOnly) "Extracting audio…" else "Saving ${format.resolution}…",
                        )
                        onProgress(state)
                    }
                }

                format.isTranscodeRequired -> {
                    // Phase 1: download source to cache (0% -> 50%)
                    val dlWeight = if (format.isAudioOnly) 0.65f else 0.50f
                    downloadDirectStream(format, tempSourceFile) { bytes, total, speed ->
                        val rawProg = if (total != null && total > 0L) (bytes.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                        state = state.copy(
                            status = DownloadTaskStatus.DOWNLOADING,
                            bytesDownloaded = bytes,
                            totalBytes = total,
                            speedBytesPerSec = speed,
                            progress = rawProg?.times(dlWeight),
                            stageNote = "Fetching source media…",
                        )
                        onProgress(state)
                    }
                    // Phase 2: genuine Media3 Transformer resize / audio extraction (50% -> 100%)
                    val transcodeStart = System.currentTimeMillis()
                    val stageText = if (format.isAudioOnly) {
                        "Extracting Audio (M4A)…"
                    } else {
                        "Converting to ${format.targetHeightPx}p…"
                    }
                    state = state.copy(
                        status = DownloadTaskStatus.TRANSCODING,
                        startedAtMs = transcodeStart,
                        progress = dlWeight,
                        stageNote = stageText,
                    )
                    onProgress(state)
                    transcodeWithMedia3(
                        inputUri = Uri.fromFile(tempSourceFile),
                        outFile = outFile,
                        targetHeightPx = if (format.isAudioOnly) 0 else format.targetHeightPx,
                        audioOnly = format.isAudioOnly,
                    ) { pct ->
                        val combined = (dlWeight + pct * (1f - dlWeight)).coerceIn(dlWeight, 0.99f)
                        state = state.copy(
                            status = DownloadTaskStatus.TRANSCODING,
                            progress = combined,
                            stageNote = stageText,
                        )
                        onProgress(state)
                    }
                }

                else -> {
                    downloadDirectStream(format, outFile) { bytes, total, speed ->
                        val effectiveTotal = total ?: format.estimatedSizeBytes
                        val prog = if (total != null && total > 0L) {
                            (bytes.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                        } else if (effectiveTotal != null && effectiveTotal > 0L) {
                            (bytes.toFloat() / effectiveTotal.toFloat()).coerceIn(0f, 0.99f)
                        } else null
                        state = state.copy(
                            bytesDownloaded = bytes,
                            totalBytes = effectiveTotal,
                            speedBytesPerSec = speed,
                            progress = prog,
                            stageNote = "Downloading…",
                        )
                        onProgress(state)
                    }
                }
            }

            state = state.copy(status = DownloadTaskStatus.SAVING, progress = 1f, stageNote = "Verifying output & SHA-256…")
            onProgress(state)

            if (!finalTargetFile.exists() || finalTargetFile.length() <= 0L) {
                throw IllegalStateException("Download output file is missing or empty after engine completion.")
            }

            val sha = verifier.sha256Hex(finalTargetFile)
            val finalState = state.copy(
                status = DownloadTaskStatus.COMPLETED,
                bytesDownloaded = finalTargetFile.length(),
                totalBytes = finalTargetFile.length(),
                progress = 1f,
                savedFilePath = finalTargetFile.absolutePath,
                savedSha256 = sha,
                stageNote = null,
            )
            onProgress(finalState)
            finalState
        } catch (e: kotlinx.coroutines.CancellationException) {
            if (outFile.exists()) outFile.delete()
            cleanupPartialFiles(fileStore.vaultDir, "${safeBase}_${resTag}")
            val cancelled = state.copy(status = DownloadTaskStatus.CANCELLED, errorMessage = "Download cancelled")
            onProgress(cancelled)
            throw e
        } catch (e: HttpAccessDeniedException) {
            if (outFile.exists()) outFile.delete()
            cleanupPartialFiles(fileStore.vaultDir, "${safeBase}_${resTag}")
            val helper = http403Repair ?: YouTube403SelfRepair(fileStore, authStore)
            val report = helper.diagnose(
                stage = FailureStage.MEDIA_DOWNLOAD,
                failingUrl = e.failingUrl,
                httpStatusCode = e.httpStatus,
                responseBodySnippet = e.responseBodySnippet,
                responseHeaders = e.responseHeaders,
                requestHeaders = e.requestHeaders,
                manifest = manifest,
            )
            val failed = state.copy(
                status = DownloadTaskStatus.FAILED,
                errorMessage = "${report.restrictionType.label}: ${report.rootCause}",
                diagnosticReport = report,
            )
            onProgress(failed)
            failed
        } catch (e: Exception) {
            if (outFile.exists()) outFile.delete()
            cleanupPartialFiles(fileStore.vaultDir, "${safeBase}_${resTag}")
            val failed = state.copy(
                status = DownloadTaskStatus.FAILED,
                errorMessage = e.message ?: "Download failed",
            )
            onProgress(failed)
            failed
        } finally {
            if (tempSourceFile.exists()) tempSourceFile.delete()
        }
    }

    private suspend fun downloadDirectStream(
        format: MediaFormatOption,
        outFile: File,
        onTick: (Long, Long?, Long) -> Unit,
    ) {
        val reqHeaders = http403Repair?.normalizedClientHeaders(format.sourceHeaders, format.downloadUrl)
            ?: format.sourceHeaders
        val reqBuilder = Request.Builder().url(format.downloadUrl)
        reqHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }

        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (resp.code == 403 || resp.code == 429) {
                val snippet = runCatching { resp.peekBody(2048L).string() }.getOrDefault("")
                val respHdrs = resp.headers.names().associateWith { resp.header(it).orEmpty() }
                throw HttpAccessDeniedException(resp.code, format.downloadUrl, snippet, respHdrs, reqHeaders)
            }
            if (!resp.isSuccessful) {
                throw IllegalStateException("Server returned HTTP ${resp.code}")
            }
            val body = resp.body ?: throw IllegalStateException("Empty media response")
            val total = body.contentLength().takeIf { it > 0L }
            val startMs = System.currentTimeMillis()
            var lastTickMs = 0L
            var downloaded = 0L

            body.byteStream().use { input ->
                FileOutputStream(outFile).use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastTickMs >= 160L) {
                            val elapsedSec = ((now - startMs).coerceAtLeast(1L)) / 1000.0
                            val speed = (downloaded / elapsedSec).toLong()
                            onTick(downloaded, total, speed)
                            lastTickMs = now
                        }
                    }
                }
            }
            val elapsedSec = ((System.currentTimeMillis() - startMs).coerceAtLeast(1L)) / 1000.0
            onTick(downloaded, total ?: downloaded, (downloaded / elapsedSec).toLong())
        }
    }

    private suspend fun downloadHlsVariant(
        format: MediaFormatOption,
        outFile: File,
        onTick: (ActiveDownloadState) -> Unit,
    ) {
        val reqHeaders = http403Repair?.normalizedClientHeaders(format.sourceHeaders, format.downloadUrl)
            ?: format.sourceHeaders
        val reqBuilder = Request.Builder().url(format.downloadUrl)
        reqHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }

        val playlist = httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (resp.code == 403 || resp.code == 429) {
                val snippet = runCatching { resp.peekBody(2048L).string() }.getOrDefault("")
                val respHdrs = resp.headers.names().associateWith { resp.header(it).orEmpty() }
                throw HttpAccessDeniedException(resp.code, format.downloadUrl, snippet, respHdrs, reqHeaders)
            }
            if (!resp.isSuccessful) throw IllegalStateException("Variant playlist returned HTTP ${resp.code}")
            resp.body?.string().orEmpty()
        }

        if (playlist.contains("#EXT-X-KEY", ignoreCase = true) &&
            !playlist.contains("METHOD=NONE", ignoreCase = true)
        ) {
            throw IllegalStateException("Encrypted HLS stream (#EXT-X-KEY) cannot be downloaded directly.")
        }

        val segmentUrls = playlist.lines()
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { URI(format.downloadUrl).resolve(it).toString() }

        if (segmentUrls.isEmpty()) {
            throw IllegalStateException("No downloadable segments found in HLS playlist.")
        }

        val startMs = System.currentTimeMillis()
        var totalBytes = 0L

        FileOutputStream(outFile).use { output ->
            segmentUrls.forEachIndexed { idx, segUrl ->
                coroutineContext.ensureActive()
                val segReq = Request.Builder().url(segUrl)
                format.sourceHeaders.forEach { (k, v) -> segReq.header(k, v) }
                httpClient.newCall(segReq.build()).execute().use { segResp ->
                    if (!segResp.isSuccessful) {
                        throw IllegalStateException("Segment ${idx + 1}/${segmentUrls.size} failed (HTTP ${segResp.code})")
                    }
                    segResp.body?.byteStream()?.use { input ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val r = input.read(buf)
                            if (r <= 0) break
                            output.write(buf, 0, r)
                            totalBytes += r
                        }
                    }
                }
                val elapsedSec = ((System.currentTimeMillis() - startMs).coerceAtLeast(1L)) / 1000.0
                val speed = (totalBytes / elapsedSec).toLong()
                onTick(
                    ActiveDownloadState(
                        taskId = "",
                        title = "",
                        formatLabel = format.label,
                        resolution = format.resolution,
                        sourceUrl = format.downloadUrl,
                        status = DownloadTaskStatus.DOWNLOADING,
                        bytesDownloaded = totalBytes,
                        totalBytes = null,
                        segmentsDone = idx + 1,
                        segmentsTotal = segmentUrls.size,
                        speedBytesPerSec = speed,
                        progress = (idx + 1).toFloat() / segmentUrls.size.toFloat(),
                    ),
                )
            }
        }
    }

    /**
     * Downloads a single playlist track as audio via yt-dlp + FFmpeg respecting the user's
     * configured format, bitrate, subfolder, filename numbering, cover art, and metadata tags.
     */
    suspend fun downloadPlaylistAudioTrack(
        taskId: String,
        track: PlaylistTrackItem,
        playlistTitle: String,
        settings: PlaylistAudioSettings,
        trackPosition: Int,
        trackTotal: Int,
        completedSoFar: Int,
        skippedSoFar: Int,
        failedSoFar: Int,
        onProgress: (ActiveDownloadState) -> Unit,
    ): Pair<ActiveDownloadState, String> = withContext(Dispatchers.IO) {
        val bridge = pythonBridge
            ?: return@withContext ActiveDownloadState(
                taskId = taskId,
                title = track.title,
                formatLabel = "${settings.format.label} Audio",
                resolution = settings.quality.displayLabel,
                sourceUrl = track.url,
                status = DownloadTaskStatus.FAILED,
                bytesDownloaded = 0L,
                totalBytes = null,
                progress = null,
                errorMessage = "Embedded Python runtime is unavailable.",
                batchCurrentIndex = trackPosition,
                batchTotalCount = trackTotal,
                batchCompletedCount = completedSoFar,
                batchSkippedCount = skippedSoFar,
                batchFailedCount = failedSoFar + 1,
            ) to settings.format.extension.uppercase(Locale.ROOT)

        val targetDir = if (settings.createSubfolder) {
            val folderName = truncateUtf8Bytes(sanitizeFilename(playlistTitle), maxBytes = 80)
                .ifBlank { "youtube_playlist" }
            File(fileStore.vaultDir, folderName).apply { mkdirs() }
        } else {
            fileStore.vaultDir
        }

        val numPrefix = if (settings.numberFilenames) {
            val padWidth = if (trackTotal >= 100) 3 else 2
            "${track.index.toString().padStart(padWidth, '0')}_"
        } else {
            ""
        }
        val safeTitle = truncateUtf8Bytes(
            "${numPrefix}${sanitizeFilename(track.title)}",
            maxBytes = 120,
        ).ifBlank { "${numPrefix}track_${track.index}" }

        var state = ActiveDownloadState(
            taskId = taskId,
            title = track.title,
            formatLabel = "${settings.format.label} • ${if (settings.format.supportsBitrate) settings.quality.displayLabel else "Best"}",
            resolution = if (settings.format.supportsBitrate) settings.quality.displayLabel else "Audio Only",
            sourceUrl = track.url,
            status = DownloadTaskStatus.DOWNLOADING,
            bytesDownloaded = 0L,
            totalBytes = null,
            progress = 0f,
            stageNote = "Track $trackPosition/$trackTotal • Starting…",
            batchCurrentIndex = trackPosition,
            batchTotalCount = trackTotal,
            batchCompletedCount = completedSoFar,
            batchSkippedCount = skippedSoFar,
            batchFailedCount = failedSoFar,
        )
        onProgress(state)

        try {
            val freeBytes = runCatching { StatFs(targetDir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
            if (freeBytes < 20L * 1024L * 1024L) {
                throw IllegalStateException("Insufficient storage space (${freeBytes / (1024 * 1024)} MB free).")
            }

            val outcome = bridge.downloadMedia(
                url = track.url,
                formatSelector = "bestaudio/best",
                outputDir = targetDir,
                safeTitle = safeTitle,
                cookiesFile = authStore?.cookieFileForYtDlp(),
                audioFormat = settings.format.codecArg,
                audioQualityKbps = if (settings.format.supportsBitrate) settings.quality.kbps else 0,
                embedThumbnail = settings.embedThumbnail && settings.format.supportsCoverEmbed,
                embedMetadata = settings.embedMetadata,
            ) { status, downloaded, total, speed, _ ->
                val effTotal = total.takeIf { it > 0L }
                val prog = if (effTotal != null && effTotal > 0L) {
                    (downloaded.toFloat() / effTotal.toFloat()).coerceIn(0f, 0.99f)
                } else null
                val note = when (status) {
                    "finished" -> "Track $trackPosition/$trackTotal • Converting to ${settings.format.label}…"
                    else -> "Track $trackPosition/$trackTotal • Downloading audio…"
                }
                state = state.copy(
                    status = if (status == "finished") DownloadTaskStatus.TRANSCODING else DownloadTaskStatus.DOWNLOADING,
                    bytesDownloaded = downloaded,
                    totalBytes = effTotal,
                    speedBytesPerSec = speed,
                    progress = prog,
                    stageNote = note,
                )
                onProgress(state)
            }

            when (outcome) {
                is PythonDownloadOutcome.Ok -> {
                    val savedFile = File(outcome.filePath)
                    if (!savedFile.exists() || savedFile.length() <= 0L) {
                        throw IllegalStateException("Audio file missing or empty after conversion.")
                    }
                    val sha = verifier.sha256Hex(savedFile)
                    val resolvedContainer = outcome.container.ifBlank {
                        savedFile.extension.uppercase(Locale.ROOT).ifBlank { settings.format.extension.uppercase(Locale.ROOT) }
                    }
                    val done = state.copy(
                        status = DownloadTaskStatus.COMPLETED,
                        bytesDownloaded = savedFile.length(),
                        totalBytes = savedFile.length(),
                        progress = 1f,
                        savedFilePath = savedFile.absolutePath,
                        savedSha256 = sha,
                        stageNote = "Saved ($trackPosition/$trackTotal)",
                        batchCompletedCount = completedSoFar + 1,
                    )
                    onProgress(done)
                    done to resolvedContainer
                }
                is PythonDownloadOutcome.Cancelled -> {
                    cleanupPartialFiles(targetDir, safeTitle)
                    throw kotlinx.coroutines.CancellationException(outcome.message)
                }
                is PythonDownloadOutcome.HttpError -> {
                    cleanupPartialFiles(targetDir, safeTitle)
                    state.copy(
                        status = DownloadTaskStatus.FAILED,
                        errorMessage = "HTTP ${outcome.httpStatus}: ${outcome.errorMessage}",
                        batchFailedCount = failedSoFar + 1,
                    ) to settings.format.extension.uppercase(Locale.ROOT)
                }
                is PythonDownloadOutcome.Failed -> {
                    cleanupPartialFiles(targetDir, safeTitle)
                    state.copy(
                        status = DownloadTaskStatus.FAILED,
                        errorMessage = outcome.errorMessage,
                        batchFailedCount = failedSoFar + 1,
                    ) to settings.format.extension.uppercase(Locale.ROOT)
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            cleanupPartialFiles(targetDir, safeTitle)
            throw e
        } catch (e: Exception) {
            cleanupPartialFiles(targetDir, safeTitle)
            state.copy(
                status = DownloadTaskStatus.FAILED,
                errorMessage = e.message ?: "Track download failed",
                batchFailedCount = failedSoFar + 1,
            ) to settings.format.extension.uppercase(Locale.ROOT)
        }
    }

    /**
     * Zero-permission export to the public Downloads/MediaX folder on Android 10+ (API 29+).
     */
    suspend fun exportToDeviceDownloads(
        filePath: String,
        displayName: String,
        mimeType: String,
        relativeSubfolder: String? = null,
    ): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val src = File(filePath)
                require(src.exists()) { "Downloaded file no longer exists in Vault." }

                val relPath = buildString {
                    append(Environment.DIRECTORY_DOWNLOADS)
                    append("/MediaX")
                    val cleanSub = relativeSubfolder?.let { truncateUtf8Bytes(sanitizeFilename(it), 80) }.orEmpty()
                    if (cleanSub.isNotBlank()) {
                        append("/")
                        append(cleanSub)
                    }
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                        put(MediaStore.Downloads.MIME_TYPE, mimeType)
                        put(MediaStore.Downloads.RELATIVE_PATH, relPath)
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val resolver = context.contentResolver
                    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: throw IllegalStateException("Could not create MediaStore Downloads entry.")
                    resolver.openOutputStream(uri)?.use { out ->
                        FileInputStream(src).use { input -> input.copyTo(out) }
                    } ?: throw IllegalStateException("Could not write to Downloads output stream.")

                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    "Saved to $relPath/$displayName"
                } else {
                    "Stored safely in app vault: ${src.name}"
                }
            }
        }

    fun deleteVaultFile(filePath: String): Boolean {
        val f = File(filePath)
        return if (f.exists() && f.canonicalPath.startsWith(fileStore.vaultDir.canonicalPath)) {
            f.delete()
        } else {
            false
        }
    }

    @OptIn(UnstableApi::class)
    private suspend fun transcodeWithMedia3(
        inputUri: Uri,
        outFile: File,
        targetHeightPx: Int,
        audioOnly: Boolean,
        onPercent: (Float) -> Unit,
    ) = withContext(Dispatchers.Main) {
        val done = CompletableDeferred<Unit>()
        val builder = Transformer.Builder(context)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
        if (!audioOnly) {
            builder.setVideoMimeType(MimeTypes.VIDEO_H264)
        }
        val transformer = builder.addListener(
            object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    if (!done.isCompleted) done.complete(Unit)
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException,
                ) {
                    if (!done.isCompleted) {
                        done.completeExceptionally(
                            IllegalStateException(
                                exportException.localizedMessage ?: "Media3 conversion failed (${exportException.errorCodeName})",
                            ),
                        )
                    }
                }
            },
        ).build()

        val mediaItem = MediaItem.fromUri(inputUri)
        val edited = if (audioOnly) {
            EditedMediaItem.Builder(mediaItem)
                .setRemoveVideo(true)
                .build()
        } else if (targetHeightPx > 0) {
            EditedMediaItem.Builder(mediaItem)
                .setEffects(Effects(emptyList(), listOf(Presentation.createForHeight(targetHeightPx))))
                .build()
        } else {
            EditedMediaItem.Builder(mediaItem).build()
        }

        if (outFile.exists()) outFile.delete()
        transformer.start(edited, outFile.absolutePath)

        val pollJob = launch {
            val holder = ProgressHolder()
            while (!done.isCompleted) {
                if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                    onPercent((holder.progress / 100f).coerceIn(0f, 1f))
                }
                delay(200L)
            }
        }

        try {
            done.await()
            onPercent(1f)
        } catch (e: kotlinx.coroutines.CancellationException) {
            transformer.cancel()
            throw e
        } finally {
            pollJob.cancel()
        }
    }

    companion object {
        private val INVALID_FILENAME_CHARS = Regex("[^\\p{L}\\p{M}\\p{N}._ -]+")
        private val WHITESPACE_RUN = Regex("\\s+")
        private val UNDERSCORE_RUN = Regex("_+")
        private val INTERMEDIATE_STREAM_RE = Regex("\\.f\\d+\\.(mp4|webm|m4a|mkv|mov|ogg|opus)$", RegexOption.IGNORE_CASE)

        /**
         * Preserves Unicode letters, combining marks (e.g., Bengali matras), and digits
         * while removing filesystem-invalid characters and control characters.
         */
        fun sanitizeFilename(raw: String): String {
            val cleaned = raw
                .replace(INVALID_FILENAME_CHARS, "_")
                .trim()
                .replace(WHITESPACE_RUN, "_")
                .replace(UNDERSCORE_RUN, "_")
                .trim('.', '_', '-', ' ')
            return cleaned.ifBlank { "mediax_video" }
        }

        /**
         * Truncates a string to at most [maxBytes] UTF-8 bytes without splitting
         * multi-byte code points or detaching combining marks from their base character.
         */
        fun truncateUtf8Bytes(input: String, maxBytes: Int): String {
            if (maxBytes <= 0 || input.isEmpty()) return ""
            val sb = StringBuilder()
            var usedBytes = 0
            var i = 0
            while (i < input.length) {
                val clusterStart = i
                val firstCp = input.codePointAt(i)
                i += Character.charCount(firstCp)
                while (i < input.length) {
                    val nextCp = input.codePointAt(i)
                    val type = Character.getType(nextCp)
                    val isCombining = type == Character.NON_SPACING_MARK.toInt() ||
                        type == Character.COMBINING_SPACING_MARK.toInt() ||
                        type == Character.ENCLOSING_MARK.toInt()
                    if (!isCombining) break
                    i += Character.charCount(nextCp)
                }
                val cluster = input.substring(clusterStart, i)
                val clusterBytes = cluster.toByteArray(Charsets.UTF_8).size
                if (usedBytes + clusterBytes > maxBytes) break
                sb.append(cluster)
                usedBytes += clusterBytes
            }
            return sb.toString().trimEnd('.', '_', '-', ' ')
        }

        /**
         * Deletes incomplete yt-dlp / FFmpeg merge artifacts matching [safeBasePrefix]
         * without disturbing any completed user files.
         */
        fun cleanupPartialFiles(dir: File, safeBasePrefix: String): Int {
            if (!dir.isDirectory || safeBasePrefix.isBlank()) return 0
            var deletedCount = 0
            val files = dir.listFiles().orEmpty()
            for (f in files) {
                if (!f.isFile) continue
                val name = f.name
                if (!name.startsWith(safeBasePrefix)) continue
                val lower = name.lowercase(Locale.ROOT)
                val isPartial = lower.endsWith(".part") ||
                    lower.endsWith(".ytdl") ||
                    lower.endsWith(".temp") ||
                    lower.endsWith(".webp") ||
                    lower.endsWith(".jpg") ||
                    lower.endsWith(".jpeg") ||
                    lower.endsWith(".png") ||
                    lower.contains(".part-frag") ||
                    lower.contains(".temp.") ||
                    INTERMEDIATE_STREAM_RE.containsMatchIn(lower)
                if (isPartial && runCatching { f.delete() }.getOrDefault(false)) {
                    deletedCount++
                }
            }
            return deletedCount
        }
    }
}
