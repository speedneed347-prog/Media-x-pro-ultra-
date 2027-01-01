package com.example.core.extractor

enum class StreamKind {
    DIRECT_VIDEO,
    DIRECT_AUDIO,
    HLS_MASTER,
    HLS_VARIANT,
    DASH_VARIANT,
    YTDLP_ENGINE,
}

data class MediaFormatOption(
    val id: String,
    val label: String,
    val resolution: String,
    val heightPx: Int,
    val widthPx: Int,
    val container: String,
    val codecs: String,
    val bitrateBps: Long?,
    val estimatedSizeBytes: Long?,
    val frameRate: Double?,
    val isAudioOnly: Boolean,
    val kind: StreamKind,
    val downloadUrl: String,
    val sourceHeaders: Map<String, String> = emptyMap(),
    val isTranscodeRequired: Boolean = false,
    val targetHeightPx: Int = 0,
    val sourceTag: String? = null,
    val formatSelector: String? = null,
    val needsMerge: Boolean = false,
)

data class PlaylistTrackItem(
    val index: Int,
    val id: String,
    val title: String,
    val url: String,
    val durationMs: Long? = null,
    val uploader: String? = null,
    val thumbnailUrl: String? = null,
)

data class ExtractedMedia(
    val sourceUrl: String,
    val title: String,
    val siteName: String,
    val description: String,
    val thumbnailUrl: String?,
    val durationMs: Long?,
    val uploader: String?,
    val extractorUsed: String,
    val formats: List<MediaFormatOption>,
    val isDrmRestricted: Boolean = false,
    val notice: String? = null,
    val extractedAtEpochMs: Long = System.currentTimeMillis(),
    val isPlaylist: Boolean = false,
    val playlistCount: Int = 0,
    val playlistTitle: String? = null,
    val playlistEntries: List<PlaylistTrackItem> = emptyList(),
    val hasPlaylistParam: Boolean = false,
    val subtitles: List<String> = emptyList(),
    val engineVersion: String? = null,
    val channelId: String? = null,
    val channelName: String? = null,
    val videoId: String? = null,
)

sealed interface ExtractionState {
    data object Idle : ExtractionState
    data class Extracting(val url: String, val stage: String) : ExtractionState
    data class Success(val media: ExtractedMedia) : ExtractionState
    data class EngineFault(
        val url: String,
        val engineId: String,
        val title: String,
        val detail: String,
    ) : ExtractionState
    data class Error(
        val url: String,
        val title: String,
        val detail: String,
        val isDrmOrUnsupported: Boolean = false,
        val diagnosticReport: com.example.core.recovery.Http403DiagnosticReport? = null,
        val platformReport: com.example.core.diagnostics.PlatformFailureReport? = null,
    ) : ExtractionState
}

enum class DownloadTaskStatus {
    QUEUED,
    DOWNLOADING,
    TRANSCODING,
    SAVING,
    COMPLETED,
    FAILED,
    CANCELLED,
}

data class ActiveDownloadState(
    val taskId: String,
    val title: String,
    val formatLabel: String,
    val resolution: String,
    val sourceUrl: String,
    val status: DownloadTaskStatus,
    val bytesDownloaded: Long,
    val totalBytes: Long?,
    val segmentsDone: Int = 0,
    val segmentsTotal: Int = 0,
    val speedBytesPerSec: Long = 0L,
    val progress: Float?,
    val startedAtMs: Long = System.currentTimeMillis(),
    val stageNote: String? = null,
    val errorMessage: String? = null,
    val savedFilePath: String? = null,
    val savedSha256: String? = null,
    val diagnosticReport: com.example.core.recovery.Http403DiagnosticReport? = null,
    val batchCurrentIndex: Int = 0,
    val batchTotalCount: Int = 0,
    val batchCompletedCount: Int = 0,
    val batchSkippedCount: Int = 0,
    val batchFailedCount: Int = 0,
)



