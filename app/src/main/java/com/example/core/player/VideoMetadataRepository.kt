package com.example.core.player

import android.content.Context
import android.net.Uri
import com.example.core.runtime.EmbeddedPythonBridge
import com.example.util.Formatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Inspects media files using MediaX's existing FFprobe binary when available.
 * Never blocks playback and gracefully falls back to ExoPlayer track info.
 */
class VideoMetadataRepository(private val context: Context) {

    suspend fun inspectWithFfprobe(
        request: PlayerMediaRequest,
        fallback: PlayerMediaDetails,
    ): PlayerMediaDetails = withContext(Dispatchers.IO) {
        val path = resolveReadablePath(request.uri)
        val base = fallback.copy(
            fileName = request.title,
            filePath = path ?: request.uri.toString(),
            fileSize = path?.let { File(it) }?.takeIf { it.exists() }?.let { Formatters.bytes(it.length()) } ?: fallback.fileSize,
        )
        if (path == null || !File(path).exists()) {
            return@withContext base
        }

        val bridge = EmbeddedPythonBridge.getInstance(context)
        val bins = bridge.locateNativeBinaries()
        val ffprobePath = bins.ffprobePath ?: return@withContext base
        if (!File(ffprobePath).exists()) return@withContext base

        val jsonText = runCatching {
            val pb = ProcessBuilder(
                ffprobePath,
                "-v", "quiet",
                "-print_format", "json",
                "-show_format",
                "-show_streams",
                path,
            )
            if (!bins.ldLibraryPath.isNullOrBlank()) {
                val cur = pb.environment()["LD_LIBRARY_PATH"].orEmpty()
                pb.environment()["LD_LIBRARY_PATH"] = if (cur.isBlank()) bins.ldLibraryPath else "${bins.ldLibraryPath}:$cur"
            }
            val proc = pb.start()
            var outText = ""
            val outReader = thread(isDaemon = true, name = "mediax-ffprobe-out") {
                outText = runCatching {
                    proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                }.getOrDefault("")
            }
            val errReader = thread(isDaemon = true, name = "mediax-ffprobe-err") {
                runCatching { proc.errorStream.use { it.readBytes() } }
            }
            val finished = EmbeddedPythonBridge.waitForProcessWithTimeout(proc, 5L)
            if (!finished) {
                EmbeddedPythonBridge.destroyProcessCompat(proc)
                outReader.join(300)
                errReader.join(300)
                return@runCatching null
            }
            outReader.join(500)
            errReader.join(300)
            if (proc.exitValue() != 0) return@runCatching null
            outText
        }.getOrNull() ?: return@withContext base

        parseFfprobeJson(jsonText, base)
    }

    internal fun parseFfprobeJson(rawJson: String, fallback: PlayerMediaDetails): PlayerMediaDetails {
        return runCatching {
            val root = JSONObject(rawJson)
            val format = root.optJSONObject("format")
            val streams = root.optJSONArray("streams")

            val container = format?.optString("format_long_name")?.takeIf { it.isNotBlank() }
                ?: format?.optString("format_name")?.takeIf { it.isNotBlank() }
                ?: fallback.container
            val durationSec = format?.optString("duration")?.toDoubleOrNull()
            val sizeBytes = format?.optString("size")?.toLongOrNull()

            var videoCodec = fallback.videoCodec
            var resolution = fallback.resolution
            var fps = fallback.frameRate
            var vBitrate = fallback.videoBitrate
            var audioCodec = fallback.audioCodec
            var aBitrate = fallback.audioBitrate
            var channels = fallback.audioChannels
            var sampleRate = fallback.sampleRate
            var subCount = 0

            if (streams != null) {
                for (i in 0 until streams.length()) {
                    val s = streams.optJSONObject(i) ?: continue
                    when (s.optString("codec_type")) {
                        "video" -> {
                            val disp = s.optJSONObject("disposition")
                            if (disp?.optInt("attached_pic") == 1) continue
                            videoCodec = s.optString("codec_long_name").ifBlank { s.optString("codec_name") }.ifBlank { videoCodec }
                            val w = s.optInt("width", 0)
                            val h = s.optInt("height", 0)
                            if (w > 0 && h > 0) resolution = "$w × $h"
                            val rFrame = s.optString("avg_frame_rate").ifBlank { s.optString("r_frame_rate") }
                            parseFraction(rFrame)?.let { if (it > 0.0) fps = String.format(Locale.US, "%.2f fps", it) }
                            s.optString("bit_rate").toLongOrNull()?.let { if (it > 0L) vBitrate = "${it / 1000} kbps" }
                        }
                        "audio" -> {
                            if (audioCodec == fallback.audioCodec) {
                                audioCodec = s.optString("codec_long_name").ifBlank { s.optString("codec_name") }.ifBlank { audioCodec }
                                val ch = s.optInt("channels", 0)
                                val layout = s.optString("channel_layout")
                                if (ch > 0) channels = if (layout.isNotBlank()) "$ch ch ($layout)" else "$ch ch"
                                s.optString("sample_rate").toIntOrNull()?.let { if (it > 0) sampleRate = "$it Hz" }
                                s.optString("bit_rate").toLongOrNull()?.let { if (it > 0L) aBitrate = "${it / 1000} kbps" }
                            }
                        }
                        "subtitle" -> subCount++
                    }
                }
            }

            fallback.copy(
                container = container,
                duration = durationSec?.let { Formatters.duration((it * 1000.0).toLong()) } ?: fallback.duration,
                fileSize = sizeBytes?.let { Formatters.bytes(it) } ?: fallback.fileSize,
                videoCodec = videoCodec,
                resolution = resolution,
                frameRate = fps,
                videoBitrate = vBitrate,
                audioCodec = audioCodec,
                audioBitrate = aBitrate,
                audioChannels = channels,
                sampleRate = sampleRate,
                subtitleCount = subCount,
                source = "FFprobe",
            )
        }.getOrDefault(fallback)
    }

    private fun parseFraction(raw: String): Double? {
        val parts = raw.split("/")
        if (parts.size != 2) return raw.toDoubleOrNull()
        val num = parts[0].toDoubleOrNull() ?: return null
        val den = parts[1].toDoubleOrNull() ?: return null
        if (den == 0.0) return null
        return num / den
    }

    private fun resolveReadablePath(uri: Uri): String? = when (uri.scheme) {
        "file" -> uri.path
        else -> null
    }
}
