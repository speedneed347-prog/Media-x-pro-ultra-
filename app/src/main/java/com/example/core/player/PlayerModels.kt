package com.example.core.player

import android.net.Uri
import androidx.media3.common.Player

enum class PlayerMode {
    NONE,
    VIDEO,
    AUDIO_MINI,
    AUDIO_EXPANDED,
}

enum class PlayerOrientationPref(val label: String) {
    AUTO("Auto"),
    PORTRAIT("Portrait"),
    LANDSCAPE("Landscape"),
}

enum class AspectResizeMode(val label: String) {
    ORIGINAL("Original"),
    FIT("Fit screen"),
    FILL("Fill screen"),
    CROP("Crop"),
    ZOOM("Zoom"),
}

data class PlayerMediaRequest(
    val id: String,
    val title: String,
    val uri: Uri,
    val subtitle: String? = null,
    val artworkUrl: String? = null,
    val isLocalFile: Boolean = true,
    val isAudioOnlySource: Boolean = false,
)

data class MediaTrackInfo(
    val groupIndex: Int,
    val trackIndex: Int,
    val label: String,
    val language: String?,
    val isSelected: Boolean,
    val isAudio: Boolean,
    val codec: String? = null,
    val channels: Int = 0,
)

data class PlayerMediaDetails(
    val fileName: String = "—",
    val filePath: String = "—",
    val fileSize: String = "—",
    val container: String = "—",
    val duration: String = "—",
    val videoCodec: String = "—",
    val resolution: String = "—",
    val frameRate: String = "—",
    val videoBitrate: String = "—",
    val audioCodec: String = "—",
    val audioBitrate: String = "—",
    val audioChannels: String = "—",
    val sampleRate: String = "—",
    val subtitleCount: Int = 0,
    val source: String = "ExoPlayer",
)

data class SubtitleStyleConfig(
    val fontSizeSp: Float = 17f,
    val bottomPaddingDp: Float = 28f,
    val textColorArgb: Long = 0xFFFFFFFFL,
    val bgColorArgb: Long = 0x99000000L,
    val delayMs: Long = 0L,
)

data class PlayerSettings(
    // Video defaults
    val defaultSpeed: Float = 1.0f,
    val doubleTapSeekSeconds: Int = 10,
    val controlTimeoutSeconds: Int = 4,
    val defaultOrientation: PlayerOrientationPref = PlayerOrientationPref.AUTO,
    val defaultAspectRatio: AspectResizeMode = AspectResizeMode.FIT,
    val brightnessGestureEnabled: Boolean = true,
    val volumeGestureEnabled: Boolean = true,
    val seekGestureEnabled: Boolean = true,
    val pinchZoomEnabled: Boolean = true,
    val resumeVideoPlayback: Boolean = true,
    val keepScreenOn: Boolean = true,
    val defaultSubtitleSizeSp: Float = 17f,
    val defaultSubtitleBottomDp: Float = 28f,
    val defaultSubtitleTextColor: Long = 0xFFFFFFFFL,
    val defaultSubtitleBgColor: Long = 0x99000000L,
    // Audio defaults
    val defaultEqPresetName: String = "Flat",
    val defaultBassBoost: Int = 0, // 0..1000
    val defaultVirtualizer: Int = 0, // 0..1000
    val resumeAudioPlayback: Boolean = true,
    val audioNotificationEnabled: Boolean = true,
    val pauseOnHeadphoneUnplug: Boolean = true,
)

data class EqPresetData(
    val id: String,
    val name: String,
    /** 10 bands in millibels: 31Hz, 63Hz, 125Hz, 250Hz, 500Hz, 1kHz, 2kHz, 4kHz, 8kHz, 16kHz. */
    val bandLevelsMb: List<Int>,
    val preampMb: Int = 0,
    val bassBoostStrength: Int = 0,
    val virtualizerStrength: Int = 0,
    val isBuiltIn: Boolean = false,
) {
    companion object {
        val FREQ_LABELS = listOf("31", "63", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
        val FREQ_HZ = listOf(31, 63, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)

        val BUILT_IN: List<EqPresetData> = listOf(
            EqPresetData("builtin_flat", "Flat", listOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0), isBuiltIn = true),
            EqPresetData("builtin_classical", "Classical", listOf(400, 350, 250, 150, -50, -50, 100, 250, 300, 350), isBuiltIn = true),
            EqPresetData("builtin_club", "Club", listOf(0, 0, 250, 400, 400, 350, 200, 0, 0, 0), isBuiltIn = true),
            EqPresetData("builtin_dance", "Dance", listOf(550, 450, 200, 0, -100, 150, 350, 400, 300, 100), isBuiltIn = true),
            EqPresetData("builtin_full_bass", "Full Bass", listOf(600, 550, 450, 300, 100, -150, -250, -300, -300, -250), bassBoostStrength = 450, isBuiltIn = true),
            EqPresetData("builtin_full_bass_treble", "Full Bass and Treble", listOf(450, 350, 100, -200, -250, 50, 350, 500, 550, 600), bassBoostStrength = 250, isBuiltIn = true),
            EqPresetData("builtin_full_treble", "Full Treble", listOf(-400, -350, -250, -100, 100, 300, 500, 600, 650, 650), isBuiltIn = true),
            EqPresetData("builtin_headphones", "Headphones", listOf(300, 450, 200, -100, -50, 100, 250, 400, 500, 450), virtualizerStrength = 350, isBuiltIn = true),
            EqPresetData("builtin_custom", "Custom", listOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0), isBuiltIn = true),
        )
    }
}

data class AudioEffectUiState(
    val enabled: Boolean = false,
    val eqSupported: Boolean = false,
    val bassBoostSupported: Boolean = false,
    val virtualizerSupported: Boolean = false,
    val preampSupported: Boolean = false,
    val hardwareBandCount: Int = 0,
    val minBandMb: Int = -1500,
    val maxBandMb: Int = 1500,
    val activePresetId: String = "builtin_flat",
    val activePresetName: String = "Flat",
    val bandLevelsMb: List<Int> = List(10) { 0 },
    val preampMb: Int = 0,
    val bassBoostStrength: Int = 0, // 0..1000
    val virtualizerStrength: Int = 0, // 0..1000
    val statusNote: String? = null,
)

data class PlaybackUiState(
    val mode: PlayerMode = PlayerMode.NONE,
    val currentMedia: PlayerMediaRequest? = null,
    val queue: List<PlayerMediaRequest> = emptyList(),
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val currentPosMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val shuffleEnabled: Boolean = false,
    val isMuted: Boolean = false,
    val abStartMs: Long? = null,
    val abEndMs: Long? = null,
    val sleepTimerRemainingMs: Long? = null,
    val sleepTimerLabel: String? = null,
    val audioTracks: List<MediaTrackInfo> = emptyList(),
    val subtitleTracks: List<MediaTrackInfo> = emptyList(),
    val subtitlesDisabled: Boolean = false,
    val activeExternalSubtitleUri: Uri? = null,
    val subtitleStyle: SubtitleStyleConfig = SubtitleStyleConfig(),
    val mediaDetails: PlayerMediaDetails = PlayerMediaDetails(),
    val isProbingFfprobe: Boolean = false,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val audioSessionId: Int = 0,
    val audioServiceActive: Boolean = false,
    val errorMessage: String? = null,
    val bannerMessage: String? = null,
)
