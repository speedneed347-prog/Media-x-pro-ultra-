package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.diagnostics.PlatformRuntimeDiagnostic
import com.example.core.extractor.StreamKind
import com.example.core.runtime.EmbeddedPythonBridge
import com.example.core.runtime.PythonDownloadOutcome
import com.example.core.runtime.PythonExtractOutcome
import com.example.core.security.CryptoVerifier
import com.example.core.storage.EngineFileStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EmbeddedPythonBridgeTest {

    @Test
    fun `parseProbeJson marks full runtime ready only when python, yt_dlp, quickjs, ffmpeg, and ffprobe succeed`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bridge = EmbeddedPythonBridge(context)
        val json = """
            {
              "python": {"ok": true, "version": "3.11.11", "platform": "linux"},
              "packages": {
                "yt_dlp": {"ok": true, "version": "2026.12.12", "error": null},
                "yt_dlp_ejs": {"ok": true, "version": "0.9.0", "error": null},
                "gallery_dl": {"ok": true, "version": "1.32.23", "error": null},
                "streamlink": {"ok": true, "version": "8.6.3", "error": null},
                "you_get": {"ok": true, "version": "0.4.1700", "error": null},
                "certifi": {"ok": true, "version": "2026.11.20", "error": null},
                "mutagen": {"ok": true, "version": "1.48.1", "error": null},
                "Cryptodome": {"ok": true, "version": "3.21.0", "error": null},
                "urllib3": {"ok": true, "version": "2.8.1", "error": null},
                "websockets": {"ok": true, "version": "17.4", "error": null}
              },
              "binaries": {
                "ffmpeg": {"ok": true, "version": "ffmpeg version n7.1", "path": "/data/bin/ffmpeg", "error": null},
                "ffprobe": {"ok": true, "version": "ffprobe version n7.1", "path": "/data/bin/ffprobe", "error": null},
                "quickjs": {"ok": true, "version": "2", "path": "/data/lib/libqjs.so", "error": null}
              }
            }
        """.trimIndent()

        val probe = bridge.parseProbeJson(json)
        assertTrue(probe.pythonAvailable)
        assertEquals("3.11.11", probe.pythonVersion)
        assertTrue(probe.isYtDlpReady)
        assertTrue(probe.isQuickJsReady)
        assertTrue(probe.isFfmpegReady)
        assertTrue(probe.isFfprobeReady)
        assertTrue(probe.isFullEngineReady)
        assertEquals(10, probe.packages.size)
        assertEquals(3, probe.binaries.size)

        val diag = PlatformRuntimeDiagnostic(context, EngineFileStore(context, CryptoVerifier()))
        val caps = diag.inspectCapabilities(probe)
        assertTrue(caps.isTermuxParityReady)
        assertTrue(caps.missingNativeDependencies.isEmpty())
        assertEquals("2026.12.12", caps.manifestYtDlpVersion)
        assertEquals("3.11.11", caps.manifestPythonVersion)
    }

    @Test
    fun `parseExtractJson maps yt-dlp formats, playlists, subtitles, and HTTP 403 accurately`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bridge = EmbeddedPythonBridge(context)

        val okJson = """
            {
              "ok": true,
              "source_url": "https://example.com/watch?v=123",
              "title": "Sample 4K Clip",
              "site_name": "YouTube",
              "extractor": "youtube",
              "engine_version": "2026.12.12",
              "description": "Demo description",
              "thumbnail_url": "https://example.com/thumb.jpg",
              "duration_ms": 120000,
              "uploader": "Creator",
              "is_playlist": true,
              "playlist_count": 5,
              "subtitles": ["en", "bn"],
              "formats": [
                {
                  "id": "313+bestaudio/best",
                  "label": "4K UHD (MP4 + Audio)",
                  "resolution": "3840×2160",
                  "height_px": 2160,
                  "width_px": 3840,
                  "container": "MP4",
                  "codecs": "vp9/none",
                  "bitrate_bps": 12000000,
                  "estimated_size_bytes": 180000000,
                  "frame_rate": 30.0,
                  "is_audio_only": false,
                  "needs_merge": true,
                  "source_tag": "yt-dlp + FFmpeg merge"
                },
                {
                  "id": "140",
                  "label": "Audio Only (M4A 128k)",
                  "resolution": "Audio Only",
                  "height_px": -1,
                  "width_px": 0,
                  "container": "M4A",
                  "codecs": "mp4a.40.2",
                  "bitrate_bps": 128000,
                  "estimated_size_bytes": 1920000,
                  "frame_rate": null,
                  "is_audio_only": true,
                  "needs_merge": false,
                  "source_tag": "yt-dlp audio"
                }
              ]
            }
        """.trimIndent()

        val ok = bridge.parseExtractJson("https://example.com/watch?v=123", okJson) as PythonExtractOutcome.Ok
        assertEquals("Sample 4K Clip", ok.media.title)
        assertTrue(ok.media.isPlaylist)
        assertEquals(5, ok.media.playlistCount)
        assertEquals(listOf("en", "bn"), ok.media.subtitles)
        assertEquals(2, ok.media.formats.size)
        assertEquals(StreamKind.YTDLP_ENGINE, ok.media.formats[0].kind)
        assertTrue(ok.media.formats[0].needsMerge)
        assertEquals("313+bestaudio/best", ok.media.formats[0].formatSelector)

        val err403Json = """
            {
              "ok": false,
              "stage": "Metadata Extraction",
              "extractor": "yt_dlp",
              "engine_version": "2026.12.12",
              "http_status": 403,
              "error": "ERROR: HTTP Error 403: Forbidden"
            }
        """.trimIndent()
        val httpErr = bridge.parseExtractJson("https://youtube.com/watch?v=blocked", err403Json) as PythonExtractOutcome.HttpError
        assertEquals(403, httpErr.httpStatus)
        assertEquals("2026.12.12", httpErr.engineVersion)
    }

    @Test
    fun `parseDownloadJson maps completed download and HTTP 429 cleanly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bridge = EmbeddedPythonBridge(context)

        val ok = bridge.parseDownloadJson(
            """{"ok": true, "file_path": "/data/vault/clip.mp4", "size_bytes": 4096, "engine_version": "2026.12.12", "extractor": "youtube"}""",
        ) as PythonDownloadOutcome.Ok
        assertEquals("/data/vault/clip.mp4", ok.filePath)
        assertEquals(4096L, ok.sizeBytes)

        val err429 = bridge.parseDownloadJson(
            """{"ok": false, "stage": "Media Download", "engine_version": "2026.12.12", "http_status": 429, "error": "HTTP Error 429: Too Many Requests"}""",
        ) as PythonDownloadOutcome.HttpError
        assertEquals(429, err429.httpStatus)
    }

    @Test
    fun `parseExtractJson and parseDownloadJson map playlist entries, playlist flag, and audio container`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bridge = EmbeddedPythonBridge(context)

        val playlistJson = """
            {
              "ok": true,
              "source_url": "https://www.youtube.com/playlist?list=PL12345",
              "title": "My Music Mix",
              "site_name": "YouTube",
              "extractor": "youtube:tab",
              "engine_version": "2026.12.12",
              "is_playlist": true,
              "playlist_count": 2,
              "playlist_title": "My Music Mix",
              "has_playlist_param": true,
              "formats": [],
              "playlist_entries": [
                {
                  "index": 1,
                  "id": "abc12345678",
                  "title": "Song One",
                  "url": "https://www.youtube.com/watch?v=abc12345678",
                  "duration_ms": 215000,
                  "uploader": "Artist A",
                  "thumbnail_url": "https://img.example.com/1.jpg"
                },
                {
                  "index": 2,
                  "id": "xyz98765432",
                  "title": "Song Two",
                  "url": "https://www.youtube.com/watch?v=xyz98765432",
                  "duration_ms": 180000,
                  "uploader": "Artist B",
                  "thumbnail_url": null
                }
              ]
            }
        """.trimIndent()

        val ok = bridge.parseExtractJson("https://www.youtube.com/playlist?list=PL12345", playlistJson) as PythonExtractOutcome.Ok
        assertTrue(ok.media.isPlaylist)
        assertTrue(ok.media.hasPlaylistParam)
        assertEquals("My Music Mix", ok.media.playlistTitle)
        assertEquals(2, ok.media.playlistEntries.size)
        assertEquals(1, ok.media.playlistEntries[0].index)
        assertEquals("Song One", ok.media.playlistEntries[0].title)
        assertEquals(215000L, ok.media.playlistEntries[0].durationMs)
        assertEquals("Artist A", ok.media.playlistEntries[0].uploader)
        assertNull(ok.media.playlistEntries[1].thumbnailUrl)

        val audioOk = bridge.parseDownloadJson(
            """{"ok": true, "file_path": "/data/vault/mix/01_Song_One.mp3", "size_bytes": 5120000, "container": "MP3", "engine_version": "2026.12.12", "extractor": "youtube"}""",
        ) as PythonDownloadOutcome.Ok
        assertEquals("MP3", audioOk.container)
        assertEquals(5120000L, audioOk.sizeBytes)
    }

    @Test
    fun `probeRuntime never crashes or fabricates availability on pure JVM without native libs`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bridge = EmbeddedPythonBridge(context)
        val probe = bridge.probeRuntime()
        assertFalse(probe.pythonAvailable)
        assertFalse(probe.isFullEngineReady)
        assertNotNull(probe.initError)
        assertNull(probe.ytDlpVersion)
    }

    @Test
    fun `locateNativeBinaries includes python usr lib after ffmpeg usr lib for libc++_shared`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val ffmpegLib = java.io.File(context.noBackupFilesDir, "youtubedl-android/packages/ffmpeg/usr/lib").apply { mkdirs() }
        val pythonLib = java.io.File(context.noBackupFilesDir, "youtubedl-android/packages/python/usr/lib").apply { mkdirs() }
        try {
            val paths = EmbeddedPythonBridge(context).locateNativeBinaries()
            val entries = paths.ldLibraryPath.orEmpty().split(":").filter { it.isNotBlank() }
            val ffmpegIdx = entries.indexOf(ffmpegLib.absolutePath)
            val pythonIdx = entries.indexOf(pythonLib.absolutePath)
            assertTrue("Expected ffmpeg/usr/lib in LD_LIBRARY_PATH: $entries", ffmpegIdx >= 0)
            assertTrue("Expected python/usr/lib in LD_LIBRARY_PATH: $entries", pythonIdx >= 0)
            assertTrue("Expected ffmpeg/usr/lib before python/usr/lib: $entries", ffmpegIdx < pythonIdx)
        } finally {
            ffmpegLib.parentFile?.parentFile?.deleteRecursively()
        }
    }
}
