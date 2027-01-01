package com.example.core.archive

import android.content.Context
import android.os.StatFs
import com.example.core.runtime.EmbeddedPythonBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

data class ProcessedArchiveAudio(
    val outputFile: File,
    val sizeBytes: Long,
    val durationSec: Long,
    val codec: String,
    val bitrateKbps: Int,
    val sha256Hex: String,
    val copiedWithoutReencode: Boolean,
)

/**
 * Reuses MediaX's existing embedded FFmpeg/FFprobe binaries to extract, encode, and
 * verify M4A (AAC-LC) audio files without altering or deleting the original downloaded video.
 */
class ArchiveAudioProcessor(
    private val context: Context,
) {
    private val stagingDir: File = File(context.applicationContext.filesDir, "mediax_archive_staging").apply {
        mkdirs()
    }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    data class SourceProbe(
        val audioCodec: String,
        val containerFormat: String,
        val durationSec: Long,
        val bitrateKbps: Int,
        val channels: Int,
    )

    suspend fun extractAndEncode(
        videoId: String,
        sourceVideoFile: File,
        preset: ArchiveQualityPreset,
    ): Result<ProcessedArchiveAudio> = withContext(Dispatchers.IO) {
        runCatching {
            require(sourceVideoFile.exists() && sourceVideoFile.length() > 0L) {
                "Original downloaded media file not found or empty."
            }

            val freeBytes = runCatching { StatFs(stagingDir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
            require(freeBytes >= MIN_FREE_BYTES) {
                "Insufficient storage for audio processing (${freeBytes / (1024 * 1024)} MB free)."
            }

            val bridge = EmbeddedPythonBridge.getInstance(context.applicationContext)
            val bins = bridge.locateNativeBinaries()
            val ffmpegPath = bins.ffmpegPath?.takeIf { File(it).exists() }
                ?: throw IllegalStateException("FFmpeg binary is unavailable on this device.")
            val ffprobePath = bins.ffprobePath?.takeIf { File(it).exists() }

            val safeVideoId = YouTubeMetadataHelper.sanitizeRelativePathSegment(videoId)
            val tempOut = File(stagingDir, "${safeVideoId}_${preset.id.lowercase(Locale.ROOT)}.part.m4a")
            val finalOut = File(stagingDir, "${safeVideoId}.m4a")
            if (tempOut.exists()) tempOut.delete()

            val probe = ffprobePath?.let { probeMedia(it, bins.ldLibraryPath, sourceVideoFile) }
            val canStreamCopy = shouldStreamCopy(probe, sourceVideoFile.extension, preset)

            val cmd = buildFfmpegCommand(
                ffmpegPath = ffmpegPath,
                inputPath = sourceVideoFile.absolutePath,
                outputPath = tempOut.absolutePath,
                preset = preset,
                streamCopy = canStreamCopy,
            )

            val (exitCode, stderr) = runProcess(cmd, bins.ldLibraryPath, timeoutSec = 300L)
            if (exitCode != 0 || !tempOut.exists() || tempOut.length() <= 1024L) {
                tempOut.delete()
                throw IllegalStateException(
                    "FFmpeg audio extraction failed (exit=$exitCode): ${stderr.takeLast(240).ifBlank { "invalid media" }}",
                )
            }

            // Verify generated M4A integrity via FFprobe when available
            val outProbe = ffprobePath?.let { probeMedia(it, bins.ldLibraryPath, tempOut) }
            if (outProbe != null && outProbe.durationSec <= 0L && (probe?.durationSec ?: 0L) > 0L) {
                tempOut.delete()
                throw IllegalStateException("Encoded audio failed integrity verification (zero duration).")
            }

            if (finalOut.exists()) finalOut.delete()
            if (!tempOut.renameTo(finalOut)) {
                tempOut.copyTo(finalOut, overwrite = true)
                tempOut.delete()
            }

            val sha256 = computeSha256Hex(finalOut)
            val effDuration = (outProbe?.durationSec ?: probe?.durationSec ?: 0L).coerceAtLeast(0L)
            val effBitrate = outProbe?.bitrateKbps?.takeIf { it > 0 }
                ?: probe?.bitrateKbps?.takeIf { canStreamCopy && it > 0 }
                ?: preset.bitrateKbps
            val effCodec = if (canStreamCopy) (outProbe?.audioCodec?.uppercase(Locale.ROOT) ?: "AAC") else "AAC-LC"

            ProcessedArchiveAudio(
                outputFile = finalOut,
                sizeBytes = finalOut.length(),
                durationSec = effDuration,
                codec = effCodec,
                bitrateKbps = effBitrate,
                sha256Hex = sha256,
                copiedWithoutReencode = canStreamCopy,
            )
        }
    }

    suspend fun fetchThumbnailToStaging(videoId: String, rawThumbnailUrl: String?): File? = withContext(Dispatchers.IO) {
        if (rawThumbnailUrl.isNullOrBlank()) return@withContext null
        runCatching {
            val uri = URI(rawThumbnailUrl.trim())
            if (!uri.scheme.equals("https", ignoreCase = true) && !uri.scheme.equals("http", ignoreCase = true)) {
                return@runCatching null
            }
            val safeId = YouTubeMetadataHelper.sanitizeRelativePathSegment(videoId)
            val out = File(stagingDir, "$safeId.jpg")
            val req = Request.Builder().url(rawThumbnailUrl.trim()).get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body ?: return@runCatching null
                val bytes = body.bytes()
                if (bytes.isEmpty() || bytes.size > MAX_THUMBNAIL_BYTES) return@runCatching null
                FileOutputStream(out).use { it.write(bytes) }
            }
            out.takeIf { it.exists() && it.length() > 0L }
        }.getOrNull()
    }

    fun cleanupTempFilesFor(videoId: String) {
        val safeId = YouTubeMetadataHelper.sanitizeRelativePathSegment(videoId)
        stagingDir.listFiles().orEmpty()
            .filter { it.name.startsWith(safeId) }
            .forEach { runCatching { it.delete() } }
    }

    fun stagingSizeBytes(): Long =
        stagingDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun probeMedia(ffprobePath: String, ldLibraryPath: String?, file: File): SourceProbe? {
        val cmd = listOf(
            ffprobePath,
            "-v", "quiet",
            "-print_format", "json",
            "-show_format",
            "-show_streams",
            "-select_streams", "a:0",
            file.absolutePath,
        )
        val (exitCode, stdout) = runProcessCaptureStdout(cmd, ldLibraryPath, timeoutSec = 20L)
        if (exitCode != 0 || stdout.isBlank()) return null
        return runCatching {
            val root = JSONObject(stdout)
            val format = root.optJSONObject("format")
            val stream = root.optJSONArray("streams")?.optJSONObject(0)
            val codec = stream?.optString("codec_name").orEmpty().lowercase(Locale.ROOT)
            val container = format?.optString("format_name").orEmpty().lowercase(Locale.ROOT)
            val durStr = stream?.optString("duration")?.takeIf { it.isNotBlank() && it != "null" }
                ?: format?.optString("duration")
            val durSec = durStr?.toDoubleOrNull()?.toLong()?.coerceAtLeast(0L) ?: 0L
            val brRaw = stream?.optString("bit_rate")?.toLongOrNull()
                ?: format?.optString("bit_rate")?.toLongOrNull()
                ?: 0L
            val channels = stream?.optInt("channels", 2) ?: 2
            SourceProbe(
                audioCodec = codec,
                containerFormat = container,
                durationSec = durSec,
                bitrateKbps = (brRaw / 1000L).toInt().coerceAtLeast(0),
                channels = channels,
            )
        }.getOrNull()
    }

    private fun runProcess(cmd: List<String>, ldLibraryPath: String?, timeoutSec: Long): Pair<Int?, String> {
        val pb = ProcessBuilder(cmd)
        if (!ldLibraryPath.isNullOrBlank()) {
            val existing = pb.environment()["LD_LIBRARY_PATH"].orEmpty()
            pb.environment()["LD_LIBRARY_PATH"] = if (existing.isBlank()) ldLibraryPath else "$ldLibraryPath:$existing"
        }
        val proc = pb.start()
        var errText = ""
        val outThread = thread(isDaemon = true, name = "mediax-arch-ff-out") {
            runCatching { proc.inputStream.use { it.readBytes() } }
        }
        val errThread = thread(isDaemon = true, name = "mediax-arch-ff-err") {
            errText = runCatching {
                proc.errorStream.bufferedReader(Charsets.UTF_8).use { it.readText().takeLast(2048) }
            }.getOrDefault("")
        }
        val done = EmbeddedPythonBridge.waitForProcessWithTimeout(proc, timeoutSec)
        if (!done) {
            EmbeddedPythonBridge.destroyProcessCompat(proc)
            outThread.join(300)
            errThread.join(300)
            return null to "Timed out after ${timeoutSec}s"
        }
        outThread.join(500)
        errThread.join(500)
        return proc.exitValue() to errText
    }

    private fun runProcessCaptureStdout(cmd: List<String>, ldLibraryPath: String?, timeoutSec: Long): Pair<Int?, String> {
        val pb = ProcessBuilder(cmd)
        if (!ldLibraryPath.isNullOrBlank()) {
            val existing = pb.environment()["LD_LIBRARY_PATH"].orEmpty()
            pb.environment()["LD_LIBRARY_PATH"] = if (existing.isBlank()) ldLibraryPath else "$ldLibraryPath:$existing"
        }
        val proc = pb.start()
        var outText = ""
        val outThread = thread(isDaemon = true, name = "mediax-arch-probe-out") {
            outText = runCatching {
                proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            }.getOrDefault("")
        }
        val errThread = thread(isDaemon = true, name = "mediax-arch-probe-err") {
            runCatching { proc.errorStream.use { it.readBytes() } }
        }
        val done = EmbeddedPythonBridge.waitForProcessWithTimeout(proc, timeoutSec)
        if (!done) {
            EmbeddedPythonBridge.destroyProcessCompat(proc)
            outThread.join(300)
            errThread.join(300)
            return null to ""
        }
        outThread.join(500)
        errThread.join(500)
        return proc.exitValue() to outText
    }

    companion object {
        private const val MIN_FREE_BYTES = 24L * 1024L * 1024L
        private const val MAX_THUMBNAIL_BYTES = 5 * 1024 * 1024

        internal fun shouldStreamCopy(
            probe: SourceProbe?,
            fileExtension: String,
            preset: ArchiveQualityPreset,
        ): Boolean {
            if (probe == null) return false
            val isAacInM4a = probe.audioCodec == "aac" &&
                (probe.containerFormat.contains("m4a") ||
                    probe.containerFormat.contains("mp4") ||
                    fileExtension.equals("m4a", ignoreCase = true))
            if (!isAacInM4a) return false
            return when (preset) {
                ArchiveQualityPreset.ORIGINAL -> true
                ArchiveQualityPreset.EFFICIENT -> probe.bitrateKbps in 48..108
                ArchiveQualityPreset.BALANCED -> probe.bitrateKbps in 96..140
            }
        }

        internal fun buildFfmpegCommand(
            ffmpegPath: String,
            inputPath: String,
            outputPath: String,
            preset: ArchiveQualityPreset,
            streamCopy: Boolean,
        ): List<String> = if (streamCopy) {
            listOf(
                ffmpegPath,
                "-y",
                "-i", inputPath,
                "-vn",
                "-c:a", "copy",
                "-movflags", "+faststart",
                outputPath,
            )
        } else {
            listOf(
                ffmpegPath,
                "-y",
                "-i", inputPath,
                "-vn",
                "-c:a", "aac",
                "-profile:a", "aac_low",
                "-b:a", "${preset.bitrateKbps}k",
                "-ac", "2",
                "-ar", "44100",
                "-movflags", "+faststart",
                outputPath,
            )
        }

        internal fun computeSha256Hex(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buf = ByteArray(8192)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    digest.update(buf, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
