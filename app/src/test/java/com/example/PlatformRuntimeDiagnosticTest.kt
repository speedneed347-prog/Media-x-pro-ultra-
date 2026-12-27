package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.diagnostics.PlatformRuntimeDiagnostic
import com.example.core.security.CryptoVerifier
import com.example.core.storage.EngineFileStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlatformRuntimeDiagnosticTest {

    @Test
    fun `classifyPlatform identifies major video platforms and stream types accurately`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val diag = PlatformRuntimeDiagnostic(context, EngineFileStore(context, CryptoVerifier()))

        val yt = diag.classifyPlatform("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
        assertEquals("YouTube", yt.platformName)
        assertEquals("youtube", yt.extractorName)
        assertTrue(yt.requiresNativeEngine)

        val fb = diag.classifyPlatform("https://fb.watch/abc123/")
        assertEquals("Facebook", fb.platformName)
        assertEquals("facebook", fb.extractorName)
        assertTrue(fb.requiresNativeEngine)

        val ig = diag.classifyPlatform("https://www.instagram.com/reel/xyz/")
        assertEquals("Instagram", ig.platformName)
        assertEquals("instagram", ig.extractorName)
        assertTrue(ig.requiresNativeEngine)

        val hls = diag.classifyPlatform("https://cdn.example.com/live/master.m3u8")
        assertEquals("HLS Stream", hls.platformName)
        assertEquals("hls_m3u8", hls.extractorName)
        assertFalse(hls.requiresNativeEngine)

        val dash = diag.classifyPlatform("https://cdn.example.com/video/manifest.mpd")
        assertEquals("DASH Stream", dash.platformName)
        assertEquals("dash_mpd", dash.extractorName)
        assertFalse(dash.requiresNativeEngine)

        val direct = diag.classifyPlatform("https://cdn.example.com/files/clip.mp4")
        assertEquals("Direct Media", direct.platformName)
        assertEquals("direct_http", direct.extractorName)
        assertFalse(direct.requiresNativeEngine)
    }

    @Test
    fun `inspectCapabilities truthfully reports unbundled native runtimes`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val diag = PlatformRuntimeDiagnostic(context, EngineFileStore(context, CryptoVerifier()))

        val caps = diag.inspectCapabilities()
        assertFalse("No embedded CPython is bundled in this APK", caps.hasEmbeddedPython)
        assertFalse("No executable yt-dlp package is bundled", caps.hasExecutableYtDlp)
        assertFalse("No JS runtime binary is bundled", caps.hasJsRuntime)
        assertFalse("No native FFmpeg binary is bundled", caps.hasNativeFfmpeg)
        assertFalse(caps.isTermuxParityReady)
        assertEquals(4, caps.missingNativeDependencies.size)
    }

    @Test
    fun `buildFailureReport keeps httpStatus null for missing-runtime failure and reports all required fields`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val diag = PlatformRuntimeDiagnostic(context, EngineFileStore(context, CryptoVerifier()))

        val report = diag.buildFailureReport(
            url = "https://www.youtube.com/watch?v=test",
            failureStage = "Runtime Capability Check",
            httpStatus = null,
            summary = "YouTube requires embedded CPython + yt-dlp + JS runtime + FFmpeg.",
        )

        assertEquals("YouTube", report.platformName)
        assertEquals("youtube", report.extractorName)
        assertEquals("Runtime Capability Check", report.failureStage)
        assertNull(report.httpStatus)
        assertTrue(report.missingDependencies.any { it.contains("CPython", ignoreCase = true) })
        assertTrue(report.missingDependencies.any { it.contains("JavaScript runtime", ignoreCase = true) })
        assertTrue(report.missingDependencies.any { it.contains("ffmpeg", ignoreCase = true) })

        val formatted = report.toFormattedText()
        assertTrue(formatted.contains("Platform: YouTube"))
        assertTrue(formatted.contains("Extractor: youtube"))
        assertTrue(formatted.contains("Engine version:"))
        assertTrue(formatted.contains("Failure stage: Runtime Capability Check"))
        assertTrue(formatted.contains("not an HTTP/HTTPS error"))
        assertTrue(formatted.contains("Suggested repair:"))
    }

    @Test
    fun `buildFailureReport preserves exact HTTP status for genuine server errors`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val diag = PlatformRuntimeDiagnostic(context, EngineFileStore(context, CryptoVerifier()))

        val report = diag.buildFailureReport(
            url = "https://cdn.example.com/media/video.mp4",
            failureStage = "Metadata Extraction (Direct Probe)",
            httpStatus = 404,
            summary = "Remote server returned HTTP 404.",
        )

        assertEquals(404, report.httpStatus)
        assertTrue(report.missingDependencies.isEmpty())
        assertTrue(report.toFormattedText().contains("HTTP status: 404"))
    }
}
