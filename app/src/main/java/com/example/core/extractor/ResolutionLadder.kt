package com.example.core.extractor

import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

object ResolutionLadder {
    data class TierSpec(
        val heightPx: Int,
        val title: String,
        val shortLabel: String,
        val referenceVideoBps: Long,
    )

    val STANDARD_TIERS: List<TierSpec> = listOf(
        TierSpec(4320, "8K UHD", "4320p", 35_000_000L),
        TierSpec(2160, "4K UHD", "2160p", 12_000_000L),
        TierSpec(1440, "2K QHD", "1440p", 6_500_000L),
        TierSpec(1080, "Full HD", "1080p", 3_500_000L),
        TierSpec(720, "HD", "720p", 1_800_000L),
        TierSpec(480, "SD", "480p", 950_000L),
        TierSpec(360, "360p", "360p", 550_000L),
        TierSpec(240, "240p", "240p", 300_000L),
        TierSpec(144, "144p", "144p", 160_000L),
    )

    private const val AUDIO_REFERENCE_BPS = 128_000L

    fun tierNameForHeight(heightPx: Int): String = when {
        heightPx >= 4320 -> "8K UHD"
        heightPx >= 2160 -> "4K UHD"
        heightPx >= 1440 -> "2K QHD"
        heightPx >= 1080 -> "Full HD"
        heightPx >= 720 -> "HD"
        heightPx >= 480 -> "SD"
        heightPx > 0 -> "${heightPx}p"
        else -> "Original"
    }

    /**
     * Infers a sensible resolution hint from a media URL or title when byte-range
     * probing via MediaMetadataRetriever is blocked by the remote server.
     */
    fun inferHeightFromHint(url: String, title: String? = null): Int {
        val text = "${url.lowercase(Locale.ROOT)} ${title.orEmpty().lowercase(Locale.ROOT)}"
        return when {
            Regex("""\b(4320p|8k)\b""").containsMatchIn(text) -> 4320
            Regex("""\b(2160p|4k|uhd)\b""").containsMatchIn(text) -> 2160
            Regex("""\b(1440p|2k|qhd)\b""").containsMatchIn(text) -> 1440
            Regex("""\b(1080p|full[_ -]?hd|fhd)\b""").containsMatchIn(text) -> 1080
            Regex("""\b(720p|hd)\b""").containsMatchIn(text) -> 720
            Regex("""\b(480p|sd)\b""").containsMatchIn(text) -> 480
            Regex("""\b360p\b""").containsMatchIn(text) -> 360
            Regex("""\b240p\b""").containsMatchIn(text) -> 240
            Regex("""\b144p\b""").containsMatchIn(text) -> 144
            else -> 0
        }
    }

    /**
     * Builds the full descending resolution ladder from the source's true resolution
     * down to 144p (plus Audio Only M4A), with realistic decreasing file sizes for
     * every single option.
     */
    fun buildDirectVideoLadder(
        url: String,
        ext: String,
        contentType: String,
        sourceWidthPx: Int,
        sourceHeightPx: Int,
        durationMs: Long?,
        sourceBitrateBps: Long?,
        sourceSizeBytes: Long?,
        headers: Map<String, String>,
        titleHint: String? = null,
    ): List<MediaFormatOption> {
        val containerUpper = ext.uppercase(Locale.ROOT).ifBlank { "MP4" }
        val hintedHeight = if (sourceHeightPx > 0) sourceHeightPx else inferHeightFromHint(url, titleHint)
        // If remote server blocks metadata probing, expose a standard 1080p→144p ladder
        val effectiveCeiling = if (hintedHeight > 0) hintedHeight else 1080
        val aspectRatio = if (sourceWidthPx > 0 && sourceHeightPx > 0) {
            sourceWidthPx.toDouble() / sourceHeightPx.toDouble()
        } else {
            16.0 / 9.0
        }

        val durationSec = durationMs?.takeIf { it > 0L }?.let { it / 1000.0 }
        val inferredSourceBps: Long? = when {
            sourceBitrateBps != null && sourceBitrateBps > 0L -> sourceBitrateBps
            sourceSizeBytes != null && sourceSizeBytes > 0L && durationSec != null && durationSec > 0.0 ->
                ((sourceSizeBytes * 8.0) / durationSec).roundToLong()
            else -> null
        }

        val refSourceBps = closestTierReferenceBps(effectiveCeiling)
        val topLabel = when {
            sourceHeightPx > 0 -> "${tierNameForHeight(sourceHeightPx)} (${sourceHeightPx}p)"
            hintedHeight > 0 -> "${tierNameForHeight(hintedHeight)} (${hintedHeight}p)"
            else -> "Original"
        }
        val topResolution = when {
            sourceWidthPx > 0 && sourceHeightPx > 0 -> "${sourceWidthPx}×${sourceHeightPx}"
            hintedHeight > 0 -> "${evenDimension((hintedHeight * aspectRatio).roundToInt())}×${hintedHeight}"
            else -> "Original"
        }

        val formats = mutableListOf<MediaFormatOption>()

        // 1. Original source file (exact Content-Length when known, zero transcoding)
        formats += MediaFormatOption(
            id = "direct_${ext}_orig_${effectiveCeiling}",
            label = topLabel,
            resolution = topResolution,
            heightPx = effectiveCeiling,
            widthPx = if (sourceWidthPx > 0) sourceWidthPx else evenDimension((effectiveCeiling * aspectRatio).roundToInt()),
            container = containerUpper,
            codecs = contentType,
            bitrateBps = inferredSourceBps,
            estimatedSizeBytes = sourceSizeBytes ?: computeSizeFromBps(inferredSourceBps ?: refSourceBps, durationSec),
            frameRate = null,
            isAudioOnly = false,
            kind = StreamKind.DIRECT_VIDEO,
            downloadUrl = url,
            sourceHeaders = headers,
            isTranscodeRequired = false,
            targetHeightPx = 0,
            sourceTag = "Original",
        )

        val originalSizeForScaling = sourceSizeBytes
            ?: computeSizeFromBps(inferredSourceBps ?: refSourceBps, durationSec)

        // 2. Every lower standard resolution down to 144p (real on-device Media3 downscale)
        var previousSizeBytes = originalSizeForScaling
        STANDARD_TIERS
            .filter { it.heightPx < effectiveCeiling }
            .forEach { tier ->
                val targetWidth = evenDimension((tier.heightPx * aspectRatio).roundToInt())
                val estBps = if (inferredSourceBps != null && inferredSourceBps > 0L) {
                    val ratio = tier.referenceVideoBps.toDouble() / refSourceBps.toDouble()
                    ((inferredSourceBps * ratio).roundToLong() + AUDIO_REFERENCE_BPS)
                        .coerceAtMost((inferredSourceBps * 0.90).roundToLong().coerceAtLeast(160_000L))
                        .coerceAtLeast(140_000L)
                } else {
                    tier.referenceVideoBps + AUDIO_REFERENCE_BPS
                }

                val rawSize = when {
                    originalSizeForScaling != null && originalSizeForScaling > 0L -> {
                        val ratio = (tier.referenceVideoBps + AUDIO_REFERENCE_BPS).toDouble() /
                            (refSourceBps + AUDIO_REFERENCE_BPS).toDouble()
                        (originalSizeForScaling * ratio).roundToLong()
                    }
                    durationSec != null && durationSec > 0.0 -> computeSizeFromBps(estBps, durationSec)
                    else -> null
                }

                // Guarantee strictly decreasing realistic size estimate down the ladder
                val finalSize = if (rawSize != null && rawSize > 0L) {
                    val prevSize = previousSizeBytes
                    val capped = if (prevSize != null && rawSize >= prevSize) {
                        (prevSize * 0.72).roundToLong()
                    } else {
                        rawSize
                    }
                    capped.coerceAtLeast(32_000L).also { previousSizeBytes = it }
                } else {
                    null
                }

                formats += MediaFormatOption(
                    id = "direct_${ext}_resize_${tier.heightPx}p",
                    label = if (tier.title == tier.shortLabel) tier.shortLabel else "${tier.title} (${tier.shortLabel})",
                    resolution = "${targetWidth}×${tier.heightPx}",
                    heightPx = tier.heightPx,
                    widthPx = targetWidth,
                    container = "MP4",
                    codecs = "H.264 / AAC",
                    bitrateBps = estBps,
                    estimatedSizeBytes = finalSize,
                    frameRate = null,
                    isAudioOnly = false,
                    kind = StreamKind.DIRECT_VIDEO,
                    downloadUrl = url,
                    sourceHeaders = headers,
                    isTranscodeRequired = true,
                    targetHeightPx = tier.heightPx,
                    sourceTag = "Auto-resize",
                )
            }

        // 3. Audio Only (M4A) real extraction option
        val audioEstSize = when {
            durationSec != null && durationSec > 0.0 -> computeSizeFromBps(AUDIO_REFERENCE_BPS, durationSec)
            originalSizeForScaling != null && originalSizeForScaling > 0L ->
                (originalSizeForScaling * (AUDIO_REFERENCE_BPS.toDouble() / (refSourceBps + AUDIO_REFERENCE_BPS).toDouble()))
                    .roundToLong()
                    .coerceAtLeast(32_000L)
            else -> null
        }
        formats += MediaFormatOption(
            id = "direct_audio_m4a",
            label = "Audio Only",
            resolution = "128 kbps",
            heightPx = -1,
            widthPx = 0,
            container = "M4A",
            codecs = "AAC",
            bitrateBps = AUDIO_REFERENCE_BPS,
            estimatedSizeBytes = audioEstSize,
            frameRate = null,
            isAudioOnly = true,
            kind = StreamKind.DIRECT_VIDEO,
            downloadUrl = url,
            sourceHeaders = headers,
            isTranscodeRequired = true,
            targetHeightPx = 0,
            sourceTag = "Audio extract",
        )

        return formats
    }

    /**
     * Parses MPEG-DASH (.mpd) XML video and audio representations cleanly (no external XML deps needed).
     */
    fun parseDashManifest(
        mpdXml: String,
        baseUrl: String,
        headers: Map<String, String>,
    ): Pair<Long?, List<MediaFormatOption>> {
        val durIso = Regex("""mediaPresentationDuration=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(mpdXml)?.groupValues?.get(1)
        val durationMs = parseIsoDurationMs(durIso)
        val durationSec = durationMs?.takeIf { it > 0L }?.let { it / 1000.0 }

        val results = mutableListOf<MediaFormatOption>()
        val repMatches = Regex("""<Representation\b([^>]*)(?:/>|>(.*?)</Representation>)""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .findAll(mpdXml)

        repMatches.forEachIndexed { idx, match ->
            val attrs = match.groupValues[1]
            val body = match.groupValues[2]
            val w = Regex("""\bwidth=["'](\d+)["']""", RegexOption.IGNORE_CASE).find(attrs)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val h = Regex("""\bheight=["'](\d+)["']""", RegexOption.IGNORE_CASE).find(attrs)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val bw = Regex("""\bbandwidth=["'](\d+)["']""", RegexOption.IGNORE_CASE).find(attrs)?.groupValues?.get(1)?.toLongOrNull()
            val codecs = Regex("""\bcodecs=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(attrs)?.groupValues?.get(1) ?: "DASH"
            val mime = Regex("""\bmimeType=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(attrs)?.groupValues?.get(1).orEmpty()
            val isAudio = mime.startsWith("audio/", ignoreCase = true) || (h == 0 && w == 0 && codecs.startsWith("mp4a", true))

            val baseUrlTag = Regex("""<BaseURL[^>]*>(.*?)</BaseURL>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(body)?.groupValues?.get(1)?.trim()
            val resolvedUrl = if (!baseUrlTag.isNullOrBlank()) {
                runCatching { java.net.URI(baseUrl).resolve(baseUrlTag).toString() }.getOrDefault(baseUrl)
            } else {
                baseUrl
            }

            val estSize = computeSizeFromBps(bw, durationSec)
            if (isAudio) {
                results += MediaFormatOption(
                    id = "dash_audio_${bw ?: idx}",
                    label = "Audio Only",
                    resolution = if (bw != null) "${bw / 1000L} kbps" else "Audio",
                    heightPx = -1,
                    widthPx = 0,
                    container = "M4A",
                    codecs = codecs,
                    bitrateBps = bw,
                    estimatedSizeBytes = estSize,
                    frameRate = null,
                    isAudioOnly = true,
                    kind = StreamKind.DASH_VARIANT,
                    downloadUrl = resolvedUrl,
                    sourceHeaders = headers,
                    sourceTag = "DASH stream",
                )
            } else if (h > 0) {
                val tierLabel = tierNameForHeight(h)
                results += MediaFormatOption(
                    id = "dash_${w}x${h}_${bw ?: idx}",
                    label = if (tierLabel == "${h}p") tierLabel else "$tierLabel (${h}p)",
                    resolution = if (w > 0) "${w}×${h}" else "${h}p",
                    heightPx = h,
                    widthPx = w,
                    container = "MP4",
                    codecs = codecs,
                    bitrateBps = bw,
                    estimatedSizeBytes = estSize,
                    frameRate = null,
                    isAudioOnly = false,
                    kind = StreamKind.DASH_VARIANT,
                    downloadUrl = resolvedUrl,
                    sourceHeaders = headers,
                    sourceTag = "DASH stream",
                )
            }
        }

        val deduped = results
            .groupBy {
                if (it.isAudioOnly) "audio_${it.codecs}_${it.bitrateBps ?: 0L}"
                else "${it.heightPx}x${it.widthPx}_${it.codecs.substringBefore('.')}"
            }
            .mapNotNull { (_, group) -> group.maxByOrNull { it.bitrateBps ?: 0L } }
            .sortedWith(compareByDescending<MediaFormatOption> { it.heightPx }.thenByDescending { it.bitrateBps ?: 0L })

        return durationMs to deduped
    }

    internal fun parseIsoDurationMs(iso: String?): Long? {
        if (iso.isNullOrBlank()) return null
        val m = Regex("""PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?""", RegexOption.IGNORE_CASE).find(iso) ?: return null
        val h = m.groupValues[1].toDoubleOrNull() ?: 0.0
        val min = m.groupValues[2].toDoubleOrNull() ?: 0.0
        val s = m.groupValues[3].toDoubleOrNull() ?: 0.0
        val totalMs = ((h * 3600.0 + min * 60.0 + s) * 1000.0).roundToLong()
        return totalMs.takeIf { it > 0L }
    }

    private fun closestTierReferenceBps(heightPx: Int): Long {
        val exact = STANDARD_TIERS.firstOrNull { heightPx >= it.heightPx }
        return exact?.referenceVideoBps ?: 160_000L
    }

    private fun computeSizeFromBps(bps: Long?, durationSec: Double?): Long? {
        if (bps == null || bps <= 0L || durationSec == null || durationSec <= 0.0) return null
        return ((bps.toDouble() / 8.0) * durationSec).roundToLong().coerceAtLeast(1_024L)
    }

    private fun evenDimension(value: Int): Int {
        val clamped = value.coerceAtLeast(2)
        return if (clamped % 2 == 0) clamped else clamped + 1
    }
}
