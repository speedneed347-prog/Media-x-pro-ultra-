package com.example.core.player

import android.net.Uri

data class PlayerMediaRequest(
    val id: String,
    val title: String,
    val uri: Uri,
    val subtitle: String? = null,
    val isLocalFile: Boolean = true,
)

enum class AspectResizeMode(val label: String) {
    FIT("Best fit"),
    FILL("Fill screen"),
    ZOOM("Crop / Zoom"),
    RATIO_16_9("16:9"),
    RATIO_4_3("4:3"),
}

data class MediaTrackInfo(
    val groupIndex: Int,
    val trackIndex: Int,
    val label: String,
    val language: String?,
    val isSelected: Boolean,
    val isAudio: Boolean,
)

data class PlayerMediaDetails(
    val videoCodec: String = "—",
    val resolution: String = "—",
    val frameRate: String = "—",
    val videoBitrate: String = "—",
    val audioCodec: String = "—",
    val audioChannels: String = "—",
    val sampleRate: String = "—",
)
