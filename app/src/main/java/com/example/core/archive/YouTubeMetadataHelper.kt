package com.example.core.archive

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.text.Normalizer
import java.time.Instant
import java.util.Locale

/**
 * Pure, deterministic helpers for YouTube source detection, channel-based GitHub
 * repository naming, Markdown metadata generation, and atomic library.json updates.
 */
object YouTubeMetadataHelper {

    private val YOUTUBE_HOSTS = setOf(
        "youtube.com",
        "www.youtube.com",
        "m.youtube.com",
        "music.youtube.com",
        "youtu.be",
        "www.youtu.be",
    )

    private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{6,20}$")
    private val CHANNEL_ID_SAFE_REGEX = Regex("[^A-Za-z0-9_-]")
    private val NON_SLUG_REGEX = Regex("[^A-Za-z0-9]+")

    fun isYouTubeUrl(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        return runCatching {
            val host = URI(rawUrl.trim()).host?.lowercase(Locale.ROOT) ?: return@runCatching false
            host in YOUTUBE_HOSTS || host.endsWith(".youtube.com")
        }.getOrDefault(false)
    }

    fun extractYouTubeVideoId(rawUrl: String?): String? {
        if (rawUrl.isNullOrBlank() || !isYouTubeUrl(rawUrl)) return null
        return runCatching {
            val uri = URI(rawUrl.trim())
            val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
            val path = uri.path.orEmpty().trim('/')

            val candidate = when {
                host == "youtu.be" || host == "www.youtu.be" -> {
                    path.substringBefore('/').takeIf { it.isNotBlank() }
                }
                path.startsWith("shorts/") -> path.removePrefix("shorts/").substringBefore('/')
                path.startsWith("embed/") -> path.removePrefix("embed/").substringBefore('/')
                path.startsWith("live/") -> path.removePrefix("live/").substringBefore('/')
                else -> {
                    parseQueryParam(uri.rawQuery, "v")
                }
            }
            candidate?.takeIf { VIDEO_ID_REGEX.matches(it) }
        }.getOrNull()
    }

    fun sanitizeId(raw: String, fallback: String): String {
        val cleaned = raw.trim().replace(CHANNEL_ID_SAFE_REGEX, "_").trim('_', '-')
        return cleaned.take(64).ifBlank { fallback }
    }

    /**
     * Generates a valid, deterministic GitHub repository name:
     * Example: "Example Music Channel" -> "MediaX-Example-Music-Channel"
     * Handles unicode, special characters, length limits, and optional collision suffix.
     */
    fun buildRepositoryName(
        channelName: String?,
        channelId: String?,
        collisionSuffix: Boolean = false,
    ): String {
        val slug = sanitizeRepoSlug(channelName)
        val idTag = sanitizeId(channelId.orEmpty(), "ch")
            .takeLast(6)
            .replace("_", "")
            .ifBlank { "ch" }

        val base = if (slug.isBlank()) {
            "MediaX-Channel-$idTag"
        } else {
            "MediaX-$slug"
        }

        val withSuffix = if (collisionSuffix) {
            "${base.take(90)}-$idTag"
        } else {
            base
        }

        return withSuffix.take(100).trimEnd('-', '.')
    }

    fun sanitizeRepoSlug(rawName: String?): String {
        if (rawName.isNullOrBlank()) return ""
        val normalized = Normalizer.normalize(rawName.trim(), Normalizer.Form.NFKD)
            .replace(Regex("\\p{M}+"), "")
        return normalized
            .replace(NON_SLUG_REGEX, "-")
            .trim('-')
            .take(80)
            .trimEnd('-')
    }

    fun sanitizeRelativePathSegment(raw: String): String {
        val cleaned = raw.trim()
            .replace("..", "")
            .replace('/', '_')
            .replace('\\', '_')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('.')
        return cleaned.take(64).ifBlank { "item" }
    }

    fun buildRawGitHubUrl(owner: String, repositoryName: String, relativePath: String, branch: String = "main"): String {
        val safeOwner = owner.trim().trim('/')
        val safeRepo = repositoryName.trim().trim('/')
        val safePath = relativePath.trim().trimStart('/').replace("..", "")
        return "https://raw.githubusercontent.com/$safeOwner/$safeRepo/$branch/$safePath"
    }

    fun buildReadmeMarkdown(
        channelName: String,
        channelId: String,
        createdDateIso: String,
        trackCount: Int,
        formatSummary: String = "M4A (AAC-LC, 96 kbps default)",
    ): String = buildString {
        appendLine("# MediaX Audio Archive — $channelName")
        appendLine()
        appendLine("- **Channel Name:** $channelName")
        appendLine("- **Channel ID:** `$channelId`")
        appendLine("- **Archive Description:** Public audio archive indexed automatically by MediaX for authorized content.")
        appendLine("- **Archive Creation Date:** $createdDateIso")
        appendLine("- **Archived Tracks:** $trackCount")
        appendLine("- **Audio Format:** $formatSummary")
        appendLine()
        appendLine("## Directory Structure")
        appendLine("- `audio/` — Encoded M4A (AAC-LC) audio files")
        appendLine("- `thumbnails/` — Track thumbnails (JPG)")
        appendLine("- `metadata/` — Per-track Markdown metadata")
        appendLine("- `index/library.json` — Machine-readable archive catalogue")
    }

    fun buildTrackMarkdown(
        title: String,
        channelName: String,
        channelId: String,
        videoId: String,
        originalUrl: String,
        durationSec: Long,
        format: String,
        codec: String,
        bitrateKbps: Int,
        fileSizeLabel: String,
        thumbnailRelPath: String?,
        audioRelPath: String,
        archiveDateIso: String = Instant.now().toString(),
    ): String = buildString {
        appendLine("# Audio Metadata")
        appendLine()
        appendLine("Title: $title")
        appendLine()
        appendLine("Channel Name: $channelName")
        appendLine()
        appendLine("Channel ID: $channelId")
        appendLine()
        appendLine("YouTube Video ID: $videoId")
        appendLine()
        appendLine("Original URL: $originalUrl")
        appendLine()
        appendLine("Duration: $durationSec seconds")
        appendLine()
        appendLine("Audio Format: ${format.uppercase(Locale.ROOT)}")
        appendLine()
        appendLine("Audio Codec: $codec")
        appendLine()
        appendLine("Bitrate: $bitrateKbps kbps")
        appendLine()
        appendLine("File Size: $fileSizeLabel")
        appendLine()
        if (!thumbnailRelPath.isNullOrBlank()) {
            appendLine("Thumbnail: ../$thumbnailRelPath")
            appendLine()
        }
        appendLine("Audio Path: ../$audioRelPath")
        appendLine()
        appendLine("Archive Date: $archiveDateIso")
        appendLine()
        appendLine("Archive Source: MediaX")
        appendLine()
        appendLine("Content Authorization: USER_CONFIRMED")
    }

    data class LibraryTrackEntry(
        val videoId: String,
        val title: String,
        val audioFile: String,
        val thumbnail: String?,
        val metadata: String,
        val durationSec: Long,
        val format: String,
        val bitrateKbps: Int,
        val archiveStatus: String = "completed",
    )

    /**
     * Safely merges a new or updated track into index/library.json without dropping
     * previously archived tracks and without creating duplicate entries for the same video_id.
     */
    fun mergeLibraryIndexJson(
        existingJson: String?,
        channelId: String,
        channelName: String,
        newTrack: LibraryTrackEntry,
    ): Pair<String, Int> {
        val root = runCatching {
            if (!existingJson.isNullOrBlank()) JSONObject(existingJson) else JSONObject()
        }.getOrElse { JSONObject() }

        root.put("channel_id", channelId)
        root.put("channel_name", channelName)

        val existingArray = root.optJSONArray("tracks") ?: JSONArray()
        val deduped = LinkedHashMap<String, JSONObject>()

        for (i in 0 until existingArray.length()) {
            val item = existingArray.optJSONObject(i) ?: continue
            val vid = item.optString("video_id").trim()
            if (vid.isNotBlank()) {
                deduped[vid] = item
            }
        }

        val trackObj = JSONObject().apply {
            put("video_id", newTrack.videoId)
            put("title", newTrack.title)
            put("audio_file", newTrack.audioFile)
            if (!newTrack.thumbnail.isNullOrBlank()) {
                put("thumbnail", newTrack.thumbnail)
            }
            put("metadata", newTrack.metadata)
            put("duration", newTrack.durationSec)
            put("format", newTrack.format.lowercase(Locale.ROOT))
            put("bitrate", newTrack.bitrateKbps)
            put("archive_status", newTrack.archiveStatus)
        }
        deduped[newTrack.videoId] = trackObj

        val mergedArray = JSONArray()
        deduped.values.forEach { mergedArray.put(it) }
        root.put("tracks", mergedArray)
        return root.toString(2) to mergedArray.length()
    }

    private fun parseQueryParam(rawQuery: String?, key: String): String? {
        if (rawQuery.isNullOrBlank()) return null
        return rawQuery.split('&').firstNotNullOfOrNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) return@firstNotNullOfOrNull null
            val k = pair.substring(0, idx)
            if (k == key) pair.substring(idx + 1).takeIf { it.isNotBlank() } else null
        }
    }
}
