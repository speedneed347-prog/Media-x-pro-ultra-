package com.example.core.extractor

import android.content.Context

enum class PlaylistAudioFormat(
    val id: String,
    val label: String,
    val extension: String,
    val codecArg: String,
    val supportsBitrate: Boolean,
    val supportsCoverEmbed: Boolean,
) {
    MP3("mp3", "MP3", "mp3", "mp3", supportsBitrate = true, supportsCoverEmbed = true),
    M4A("m4a", "M4A", "m4a", "m4a", supportsBitrate = true, supportsCoverEmbed = true),
    OPUS("opus", "Opus", "opus", "opus", supportsBitrate = true, supportsCoverEmbed = true),
    FLAC("flac", "FLAC", "flac", "flac", supportsBitrate = false, supportsCoverEmbed = true),
    BEST("best", "Best", "m4a", "best", supportsBitrate = false, supportsCoverEmbed = false);

    companion object {
        fun fromId(id: String?): PlaylistAudioFormat =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: MP3
    }
}

enum class PlaylistAudioQuality(val kbps: Int, val label: String) {
    BEST(0, "Best"),
    KBPS_320(320, "320k"),
    KBPS_256(256, "256k"),
    KBPS_192(192, "192k"),
    KBPS_128(128, "128k");

    val displayLabel: String
        get() = if (kbps == 0) "Best available" else "$kbps kbps"

    companion object {
        fun fromKbps(kbps: Int): PlaylistAudioQuality =
            entries.firstOrNull { it.kbps == kbps } ?: KBPS_320
    }
}

enum class PlaylistMaxItems(val limit: Int, val label: String) {
    ALL(0, "All"),
    LIMIT_10(10, "10"),
    LIMIT_25(25, "25"),
    LIMIT_50(50, "50"),
    LIMIT_100(100, "100");

    companion object {
        fun fromLimit(limit: Int): PlaylistMaxItems =
            entries.firstOrNull { it.limit == limit } ?: ALL
    }
}

enum class PlaylistDownloadBehavior(val id: String, val label: String, val subtitle: String) {
    PREVIEW_FIRST("preview", "Preview list", "Show all tracks to review or select before downloading"),
    AUTO_DOWNLOAD("auto", "Auto-download", "Start downloading all playlist tracks as audio immediately");

    companion object {
        fun fromId(id: String?): PlaylistDownloadBehavior =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: PREVIEW_FIRST
    }
}

data class PlaylistAudioSettings(
    val enabled: Boolean = false,
    val format: PlaylistAudioFormat = PlaylistAudioFormat.MP3,
    val quality: PlaylistAudioQuality = PlaylistAudioQuality.KBPS_320,
    val maxItems: PlaylistMaxItems = PlaylistMaxItems.ALL,
    val behavior: PlaylistDownloadBehavior = PlaylistDownloadBehavior.PREVIEW_FIRST,
    val embedThumbnail: Boolean = true,
    val embedMetadata: Boolean = true,
    val createSubfolder: Boolean = true,
    val skipExisting: Boolean = true,
    val numberFilenames: Boolean = true,
) {
    fun shortSummary(): String {
        val qPart = if (format.supportsBitrate) " • ${quality.displayLabel}" else ""
        val limitPart = if (maxItems.limit > 0) " • max ${maxItems.limit}" else " • all tracks"
        return "${format.label}$qPart$limitPart"
    }
}

class PlaylistAudioSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun read(): PlaylistAudioSettings = PlaylistAudioSettings(
        enabled = prefs.getBoolean(KEY_ENABLED, false),
        format = PlaylistAudioFormat.fromId(prefs.getString(KEY_FORMAT, PlaylistAudioFormat.MP3.id)),
        quality = PlaylistAudioQuality.fromKbps(prefs.getInt(KEY_QUALITY_KBPS, PlaylistAudioQuality.KBPS_320.kbps)),
        maxItems = PlaylistMaxItems.fromLimit(prefs.getInt(KEY_MAX_ITEMS, PlaylistMaxItems.ALL.limit)),
        behavior = PlaylistDownloadBehavior.fromId(prefs.getString(KEY_BEHAVIOR, PlaylistDownloadBehavior.PREVIEW_FIRST.id)),
        embedThumbnail = prefs.getBoolean(KEY_EMBED_THUMB, true),
        embedMetadata = prefs.getBoolean(KEY_EMBED_META, true),
        createSubfolder = prefs.getBoolean(KEY_SUBFOLDER, true),
        skipExisting = prefs.getBoolean(KEY_SKIP_EXISTING, true),
        numberFilenames = prefs.getBoolean(KEY_NUMBER_FILES, true),
    )

    fun write(settings: PlaylistAudioSettings) {
        prefs.edit()
            .putBoolean(KEY_ENABLED, settings.enabled)
            .putString(KEY_FORMAT, settings.format.id)
            .putInt(KEY_QUALITY_KBPS, settings.quality.kbps)
            .putInt(KEY_MAX_ITEMS, settings.maxItems.limit)
            .putString(KEY_BEHAVIOR, settings.behavior.id)
            .putBoolean(KEY_EMBED_THUMB, settings.embedThumbnail)
            .putBoolean(KEY_EMBED_META, settings.embedMetadata)
            .putBoolean(KEY_SUBFOLDER, settings.createSubfolder)
            .putBoolean(KEY_SKIP_EXISTING, settings.skipExisting)
            .putBoolean(KEY_NUMBER_FILES, settings.numberFilenames)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "mediax_prefs"
        private const val KEY_ENABLED = "yt_playlist_audio_enabled"
        private const val KEY_FORMAT = "yt_playlist_audio_format"
        private const val KEY_QUALITY_KBPS = "yt_playlist_audio_quality_kbps"
        private const val KEY_MAX_ITEMS = "yt_playlist_audio_max_items"
        private const val KEY_BEHAVIOR = "yt_playlist_audio_behavior"
        private const val KEY_EMBED_THUMB = "yt_playlist_audio_embed_thumb"
        private const val KEY_EMBED_META = "yt_playlist_audio_embed_meta"
        private const val KEY_SUBFOLDER = "yt_playlist_audio_subfolder"
        private const val KEY_SKIP_EXISTING = "yt_playlist_audio_skip_existing"
        private const val KEY_NUMBER_FILES = "yt_playlist_audio_number_files"
    }
}
