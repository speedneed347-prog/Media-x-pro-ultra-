package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.extractor.MediaExtractorService
import com.example.core.security.CryptoVerifier
import com.example.core.storage.EngineFileStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MediaExtractorParserTest {

    @Test
    fun `HLS master playlist parses multiple resolutions and audio track`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val service = MediaExtractorService(EngineFileStore(context, CryptoVerifier()))
        val m3u8 = """
            #EXTM3U
            #EXT-X-VERSION:4
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio",NAME="English",LANGUAGE="en",URI="audio_en.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360,FRAME-RATE=30.0,CODECS="avc1.4d401e,mp4a.40.2"
            360p/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2800000,RESOLUTION=1280x720,FRAME-RATE=30.0,CODECS="avc1.4d401f,mp4a.40.2"
            720p/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=5800000,RESOLUTION=1920x1080,FRAME-RATE=60.0,CODECS="avc1.64002a,mp4a.40.2"
            1080p/index.m3u8
        """.trimIndent()

        val formats = service.parseHlsMasterPlaylist(m3u8, "https://cdn.example.com/vod/master.m3u8")
        assertEquals(4, formats.size)
        assertTrue(formats.any { it.resolution == "1920×1080" && it.label.contains("60fps") })
        assertTrue(formats.any { it.resolution == "1280×720" })
        assertTrue(formats.any { it.resolution == "640×360" })
        assertTrue(formats.any { it.isAudioOnly && it.downloadUrl == "https://cdn.example.com/vod/audio_en.m3u8" })
    }

    @Test
    fun `HLS media duration parses EXTINF segments accurately`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val service = MediaExtractorService(EngineFileStore(context, CryptoVerifier()))
        val media = """
            #EXTM3U
            #EXTINF:6.0,
            seg0.ts
            #EXTINF:6.5,
            seg1.ts
            #EXTINF:3.5,
            seg2.ts
            #EXT-X-ENDLIST
        """.trimIndent()

        assertEquals(16_000L, service.parseHlsMediaDurationMs(media))
    }
}
