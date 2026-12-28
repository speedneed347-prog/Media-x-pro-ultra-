package com.example.core.player

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.Locale

/**
 * Shifts SRT/VTT cue timestamps into a cached temp file so external subtitles support
 * exact positive AND negative sync offsets without fragile internal ExoPlayer reflection.
 */
object SubtitleOffsetHelper {
    private val SRT_TIME_RE = Regex("(\\d{2}):(\\d{2}):(\\d{2})([,.])(\\d{3})")

    fun buildShiftedSubtitleFile(
        context: Context,
        sourceUri: Uri,
        delayMs: Long,
        mediaId: String,
    ): Result<File> = runCatching {
        val input = context.contentResolver.openInputStream(sourceUri)
            ?: error("Could not read subtitle file.")
        val raw = input.use { it.bufferedReader(Charsets.UTF_8).readText() }
        val ext = if (sourceUri.toString().endsWith(".vtt", ignoreCase = true) || raw.trimStart().startsWith("WEBVTT")) {
            "vtt"
        } else {
            "srt"
        }
        val shifted = shiftTimestamps(raw, delayMs)
        val cacheDir = File(context.cacheDir, "shifted_subtitles").apply { mkdirs() }
        val safeId = mediaId.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(32)
        val out = File(cacheDir, "${safeId}_${delayMs}.$ext")
        out.writeText(shifted, Charsets.UTF_8)
        out
    }

    internal fun shiftTimestamps(content: String, delayMs: Long): String {
        if (delayMs == 0L) return content
        return SRT_TIME_RE.replace(content) { m ->
            val h = m.groupValues[1].toLong()
            val min = m.groupValues[2].toLong()
            val s = m.groupValues[3].toLong()
            val sep = m.groupValues[4]
            val ms = m.groupValues[5].toLong()
            val totalMs = (((h * 3600L) + (min * 60L) + s) * 1000L + ms + delayMs).coerceAtLeast(0L)
            val nh = totalMs / 3_600_000L
            val nmin = (totalMs % 3_600_000L) / 60_000L
            val ns = (totalMs % 60_000L) / 1000L
            val nms = totalMs % 1000L
            String.format(Locale.US, "%02d:%02d:%02d%s%03d", nh, nmin, ns, sep, nms)
        }
    }

    fun mimeTypeForUri(uri: Uri): String {
        val lower = uri.toString().lowercase(Locale.ROOT)
        return when {
            lower.endsWith(".vtt") -> "text/vtt"
            lower.endsWith(".ass") || lower.endsWith(".ssa") -> "text/x-ssa"
            lower.endsWith(".ttml") || lower.endsWith(".xml") -> "application/ttml+xml"
            else -> "application/x-subrip"
        }
    }
}
