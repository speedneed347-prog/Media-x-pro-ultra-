package com.example.core.player

import android.content.Context
import android.media.audiofx.LoudnessEnhancer
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi

@OptIn(UnstableApi::class)
class AudioBoostController {
    private var enhancer: LoudnessEnhancer? = null
    private var attachedSessionId: Int = C.AUDIO_SESSION_ID_UNSET

    fun attach(audioSessionId: Int) {
        if (audioSessionId == C.AUDIO_SESSION_ID_UNSET || audioSessionId == 0) return
        if (attachedSessionId == audioSessionId && enhancer != null) return
        release()
        try {
            enhancer = LoudnessEnhancer(audioSessionId).apply { enabled = false }
            attachedSessionId = audioSessionId
        } catch (_: Exception) {
            enhancer = null
            attachedSessionId = C.AUDIO_SESSION_ID_UNSET
        }
    }

    /**
     * boostPercent: 100..200 (100 = normal 0mB gain, 200 = +600mB VLC-style boost).
     */
    fun applyBoostPercent(boostPercent: Int) {
        val clamped = boostPercent.coerceIn(100, 200)
        val e = enhancer ?: return
        try {
            if (clamped <= 100) {
                e.enabled = false
                e.setTargetGain(0)
            } else {
                val gainMb = ((clamped - 100) * 6).coerceIn(0, 600)
                e.setTargetGain(gainMb)
                e.enabled = true
            }
        } catch (_: Exception) {
            // AudioEffect can fail on some emulators or Bluetooth sinks gracefully.
        }
    }

    fun release() {
        try {
            enhancer?.release()
        } catch (_: Exception) {
            // ignore
        } finally {
            enhancer = null
            attachedSessionId = C.AUDIO_SESSION_ID_UNSET
        }
    }
}

object ResumePositionStore {
    private const val PREF_NAME = "mediax_playback_positions"

    fun save(context: Context, mediaId: String, positionMs: Long, durationMs: Long) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        if (durationMs > 5_000L && positionMs > 3_000L && positionMs < durationMs - 4_000L) {
            prefs.edit().putLong(mediaId, positionMs).apply()
        } else if (durationMs > 0L && positionMs >= durationMs - 4_000L) {
            prefs.edit().remove(mediaId).apply()
        }
    }

    fun get(context: Context, mediaId: String): Long {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return prefs.getLong(mediaId, 0L)
    }
}

@OptIn(UnstableApi::class)
object TrackInspector {
    fun extractTracks(tracks: Tracks): Pair<List<MediaTrackInfo>, List<MediaTrackInfo>> {
        val audio = mutableListOf<MediaTrackInfo>()
        val subs = mutableListOf<MediaTrackInfo>()

        tracks.groups.forEachIndexed { gIdx, group ->
            val type = group.type
            if (type != C.TRACK_TYPE_AUDIO && type != C.TRACK_TYPE_TEXT) return@forEachIndexed
            for (tIdx in 0 until group.length) {
                val fmt = group.getTrackFormat(tIdx)
                val selected = group.isTrackSelected(tIdx)
                val lang = fmt.language
                val label = fmt.label?.takeIf { it.isNotBlank() }
                    ?: lang?.uppercase()?.let { code ->
                        if (type == C.TRACK_TYPE_AUDIO) "Audio ($code)" else "Subtitles ($code)"
                    }
                    ?: if (type == C.TRACK_TYPE_AUDIO) "Track ${audio.size + 1}" else "Subtitle ${subs.size + 1}"
                val info = MediaTrackInfo(
                    groupIndex = gIdx,
                    trackIndex = tIdx,
                    label = label,
                    language = lang,
                    isSelected = selected,
                    isAudio = type == C.TRACK_TYPE_AUDIO,
                    codec = fmt.sampleMimeType ?: fmt.codecs,
                    channels = fmt.channelCount.coerceAtLeast(0),
                )
                if (type == C.TRACK_TYPE_AUDIO) audio += info else subs += info
            }
        }
        return audio to subs
    }

    fun extractMediaDetails(tracks: Tracks): PlayerMediaDetails {
        var videoCodec = "—"
        var resolution = "—"
        var fps = "—"
        var vBitrate = "—"
        var audioCodec = "—"
        var channels = "—"
        var sampleRate = "—"

        tracks.groups.forEach { group ->
            for (i in 0 until group.length) {
                if (!group.isTrackSelected(i)) continue
                val f = group.getTrackFormat(i)
                when (group.type) {
                    C.TRACK_TYPE_VIDEO -> {
                        videoCodec = f.sampleMimeType ?: f.codecs ?: "video"
                        if (f.width > 0 && f.height > 0) resolution = "${f.width} × ${f.height}"
                        if (f.frameRate > 0f) fps = "${String.format(java.util.Locale.US, "%.2f", f.frameRate)} fps"
                        if (f.bitrate > 0) vBitrate = "${f.bitrate / 1000} kbps"
                    }
                    C.TRACK_TYPE_AUDIO -> {
                        audioCodec = f.sampleMimeType ?: f.codecs ?: "audio"
                        if (f.channelCount > 0) channels = "${f.channelCount} ch"
                        if (f.sampleRate > 0) sampleRate = "${f.sampleRate} Hz"
                    }
                }
            }
        }
        return PlayerMediaDetails(
            videoCodec = videoCodec,
            resolution = resolution,
            frameRate = fps,
            videoBitrate = vBitrate,
            audioCodec = audioCodec,
            audioChannels = channels,
            sampleRate = sampleRate,
        )
    }
}

object MediaMimeHelper {
    fun mimeForContainer(container: String): String {
        return when (container.lowercase()) {
            "mp4", "m4v" -> "video/mp4"
            "webm" -> "video/webm"
            "mkv" -> "video/x-matroska"
            "mov" -> "video/quicktime"
            "ts" -> "video/mp2t"
            "3gp" -> "video/3gpp"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "aac" -> "audio/aac"
            "ogg", "opus" -> "audio/ogg"
            "flac" -> "audio/flac"
            "wav" -> "audio/wav"
            else -> "video/*"
        }
    }
}

