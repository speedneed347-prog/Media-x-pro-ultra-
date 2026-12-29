package com.example

import com.example.core.extractor.ResolutionLadder
import com.example.util.Formatters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ResolutionLadderTest {
    @Test
    fun fourKDirectVideoBuildsFullLadderDownTo144pWithDecreasingSizes() {
        val ladder = ResolutionLadder.buildDirectVideoLadder(
            url = "https://cdn.example.com/clip_4k.mp4",
            ext = "mp4",
            contentType = "video/mp4",
            sourceWidthPx = 3840,
            sourceHeightPx = 2160,
            durationMs = 120_000L,
            sourceBitrateBps = null,
            sourceSizeBytes = 180_000_000L,
            headers = emptyMap(),
            titleHint = "Clip 4K",
        )

        val videoHeights = ladder.filter { !it.isAudioOnly }.map { it.heightPx }
        assertEquals(listOf(2160, 1440, 1080, 720, 480, 360, 240, 144), videoHeights)
        assertTrue(ladder.last().isAudioOnly)
        assertEquals(false, ladder.first().isTranscodeRequired)
        assertTrue(ladder.drop(1).all { it.isTranscodeRequired })

        // Verify strictly decreasing estimated sizes down the ladder
        val videoSizes = ladder.filter { !it.isAudioOnly }.map { it.estimatedSizeBytes!! }
        for (i in 0 until videoSizes.lastIndex) {
            assertTrue("Expected ${videoSizes[i]} > ${videoSizes[i + 1]}", videoSizes[i] > videoSizes[i + 1])
        }
    }

    @Test
    fun fullHdVideoCapsAt1080pWithoutUpscalingAndIncludes144p() {
        val ladder = ResolutionLadder.buildDirectVideoLadder(
            url = "https://cdn.example.com/sample.mp4",
            ext = "mp4",
            contentType = "video/mp4",
            sourceWidthPx = 1920,
            sourceHeightPx = 1080,
            durationMs = 60_000L,
            sourceBitrateBps = 4_000_000L,
            sourceSizeBytes = 30_000_000L,
            headers = emptyMap(),
        )

        val videoHeights = ladder.filter { !it.isAudioOnly }.map { it.heightPx }
        assertEquals(listOf(1080, 720, 480, 360, 240, 144), videoHeights)
        assertTrue(ladder.all { (it.estimatedSizeBytes ?: 0L) > 0L })
    }

    @Test
    fun dashManifestParsesResolutionsAndSizes() {
        val mpd = """
            <MPD mediaPresentationDuration="PT2M0S">
              <Period>
                <AdaptationSet mimeType="video/mp4">
                  <Representation width="3840" height="2160" bandwidth="12000000" codecs="avc1.640033" />
                  <Representation width="1920" height="1080" bandwidth="4000000" codecs="avc1.640028" />
                  <Representation width="1280" height="720" bandwidth="2000000" codecs="avc1.4d401f" />
                  <Representation width="256" height="144" bandwidth="180000" codecs="avc1.42c00c" />
                </AdaptationSet>
                <AdaptationSet mimeType="audio/mp4">
                  <Representation bandwidth="128000" codecs="mp4a.40.2" />
                </AdaptationSet>
              </Period>
            </MPD>
        """.trimIndent()

        val (durationMs, formats) = ResolutionLadder.parseDashManifest(
            mpdXml = mpd,
            baseUrl = "https://cdn.example.com/stream.mpd",
            headers = emptyMap(),
        )
        assertEquals(120_000L, durationMs)
        assertEquals(listOf(2160, 1080, 720, 144), formats.filter { !it.isAudioOnly }.map { it.heightPx })
        assertTrue(formats.all { (it.estimatedSizeBytes ?: 0L) > 0L })
    }

    @Test
    fun etaFormatterDisplaysReadableRemainingTime() {
        assertEquals("Calculating…", Formatters.eta(1000L, 0L))
        assertEquals("10s left", Formatters.eta(10_000L, 1_000L))
        assertEquals("2m 05s left", Formatters.etaFromMs(125_000L))
        assertEquals("1h 02m left", Formatters.etaFromMs(3_720_000L))
    }

    @Test
    fun dashManifestPreservesDistinctCodecsBitratesAnd8kTier() {
        val mpd = """
            <MPD mediaPresentationDuration="PT1M0S">
              <Period>
                <AdaptationSet mimeType="video/mp4">
                  <Representation width="7680" height="4320" bandwidth="25000000" codecs="av01.0.16M.08" />
                  <Representation width="1920" height="1080" bandwidth="5000000" codecs="avc1.640028" />
                  <Representation width="1920" height="1080" bandwidth="3800000" codecs="vp09.00.40.08" />
                </AdaptationSet>
                <AdaptationSet mimeType="audio/mp4">
                  <Representation bandwidth="128000" codecs="mp4a.40.2" />
                  <Representation bandwidth="256000" codecs="mp4a.40.2" />
                </AdaptationSet>
              </Period>
            </MPD>
        """.trimIndent()

        val (_, formats) = ResolutionLadder.parseDashManifest(
            mpdXml = mpd,
            baseUrl = "https://cdn.example.com/8k.mpd",
            headers = emptyMap(),
        )
        val videos = formats.filter { !it.isAudioOnly }
        val audios = formats.filter { it.isAudioOnly }

        assertEquals(3, videos.size)
        assertEquals(4320, videos.first().heightPx)
        assertTrue(videos.first().label.contains("8K"))
        assertEquals(2, videos.count { it.heightPx == 1080 })
        assertEquals(2, audios.size)
    }
}

