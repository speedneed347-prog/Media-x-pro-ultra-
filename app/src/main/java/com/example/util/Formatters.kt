package com.example.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Formatters {
    fun bytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }

    fun shortHash(hash: String?, len: Int = 14): String {
        if (hash.isNullOrBlank()) return "—"
        if (hash.length <= len) return hash
        return "${hash.take(len)}…"
    }

    fun timestamp(epochMs: Long): String {
        if (epochMs <= 0L) return "Never"
        val sdf = SimpleDateFormat("MMM d, HH:mm:ss", Locale.US)
        return sdf.format(Date(epochMs))
    }

    fun dateOnly(epochMs: Long): String {
        if (epochMs <= 0L) return "—"
        val sdf = SimpleDateFormat("MMM d, yyyy", Locale.US)
        return sdf.format(Date(epochMs))
    }

    fun duration(ms: Long?): String {
        if (ms == null || ms <= 0L) return "Unknown"
        val totalSec = ms / 1000L
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%d:%02d", m, s)
        }
    }

    fun bitrate(bps: Long?): String {
        if (bps == null || bps <= 0L) return "—"
        val kbps = bps / 1000.0
        return if (kbps >= 1000.0) {
            String.format(Locale.US, "%.1f Mbps", kbps / 1000.0)
        } else {
            String.format(Locale.US, "%.0f kbps", kbps)
        }
    }

    fun speed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "0 KB/s"
        return "${bytes(bytesPerSec)}/s"
    }

    fun etaFromMs(remainingMs: Long?): String {
        if (remainingMs == null || remainingMs < 0L) return "Calculating…"
        val totalSec = (remainingMs / 1000L).coerceAtLeast(0L)
        if (totalSec == 0L) return "Almost done"
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return when {
            h > 0L -> String.format(Locale.US, "%dh %02dm left", h, m)
            m > 0L -> String.format(Locale.US, "%dm %02ds left", m, s)
            else -> "${s}s left"
        }
    }

    fun eta(remainingBytes: Long?, speedBytesPerSec: Long): String {
        if (remainingBytes == null || remainingBytes < 0L || speedBytesPerSec <= 0L) {
            return "Calculating…"
        }
        val remainingMs = ((remainingBytes.toDouble() / speedBytesPerSec.toDouble()) * 1000.0).toLong()
        return etaFromMs(remainingMs)
    }
}

