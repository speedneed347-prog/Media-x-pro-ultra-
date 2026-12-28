package com.example

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import com.example.core.engine.EngineBootstrapManager
import com.example.core.engine.EngineInstallState
import com.example.core.engine.UpstreamReleaseDiscovery
import com.example.core.extractor.MediaDownloadManager
import com.example.core.manifest.ManifestRepository
import com.example.core.runtime.EmbeddedRuntimeProbeResult
import com.example.core.runtime.PackageProbeStatus
import com.example.core.security.CryptoVerifier
import com.example.core.security.TrustedKeyPin
import com.example.core.service.MediaDownloadForegroundService
import com.example.core.storage.EngineFileStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProductionFixesVerificationTest {

    @Test
    fun `sanitizeFilename preserves Bengali letters matras and digits`() {
        val raw = "বাংলা গান ২০২৬: সেরা হিট / অফিসিয়াল ভিডিও? *HD*"
        val sanitized = MediaDownloadManager.sanitizeFilename(raw)

        assertTrue("Expected Bengali letters preserved: $sanitized", sanitized.contains("বাংলা"))
        assertTrue("Expected Bengali digits preserved: $sanitized", sanitized.contains("২০২৬"))
        assertTrue("Expected matra-bearing word preserved: $sanitized", sanitized.contains("অফিসিয়াল"))
        assertFalse("Should strip colon", sanitized.contains(":"))
        assertFalse("Should strip slash", sanitized.contains("/"))
        assertFalse("Should strip question mark", sanitized.contains("?"))
        assertFalse("Should strip asterisk", sanitized.contains("*"))
    }

    @Test
    fun `truncateUtf8Bytes respects byte budget without breaking Bengali code points`() {
        val title = "আমি_বাংলায়_গান_গাই_এই_বাংলার_সুন্দর_প্রকৃতি_নিয়ে_একটি_লম্বা_শিরোনাম"
        val truncated = MediaDownloadManager.truncateUtf8Bytes(title, maxBytes = 40)
        val byteLen = truncated.toByteArray(Charsets.UTF_8).size
        assertTrue("Expected <= 40 UTF-8 bytes, got $byteLen", byteLen <= 40)
        assertTrue("Expected non-empty truncated string", truncated.isNotEmpty())
        // Round-trip UTF-8 decode must produce no replacement character U+FFFD
        assertFalse("Must not corrupt UTF-8 sequence", truncated.contains('\uFFFD'))
        val lastType = Character.getType(truncated.codePointBefore(truncated.length))
        // Still valid UTF-8 and starts with original prefix
        assertTrue("Expected original prefix match", title.startsWith(truncated))
        assertTrue("Expected valid char type", lastType >= 0)
    }

    @Test
    fun `cleanupPartialFiles removes only matching incomplete merge artifacts`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val tempDir = File(ctx.cacheDir, "partial_cleanup_${System.nanoTime()}").apply { mkdirs() }
        try {
            val part = File(tempDir, "আমার_ভিডিও_1080p_abc.mp4.part").apply { writeText("partial") }
            val ytdl = File(tempDir, "আমার_ভিডিও_1080p_abc.mp4.ytdl").apply { writeText("meta") }
            val fVideo = File(tempDir, "আমার_ভিডিও_1080p_abc.f137.mp4").apply { writeText("v") }
            val fAudio = File(tempDir, "আমার_ভিডিও_1080p_abc.f251.webm").apply { writeText("a") }
            val unrelated = File(tempDir, "অন্য_ভিডিও_720p_xyz.mp4").apply { writeText("keep") }
            val completedSamePrefix = File(tempDir, "আমার_ভিডিও_1080p_done.mp4").apply { writeText("keep") }

            val removed = MediaDownloadManager.cleanupPartialFiles(tempDir, "আমার_ভিডিও_1080p")
            assertEquals(4, removed)
            assertFalse(part.exists())
            assertFalse(ytdl.exists())
            assertFalse(fVideo.exists())
            assertFalse(fAudio.exists())
            assertTrue(unrelated.exists())
            assertTrue(completedSamePrefix.exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `manifest probeNetwork redirects invalid host to effectiveEndpoint`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val verifier = CryptoVerifier()
        val store = EngineFileStore(ctx, verifier)
        val repo = ManifestRepository(ctx, store, verifier)

        val telemetry = repo.probeNetwork("https://updates.mediax.invalid/manifest.json")
        assertEquals(TrustedKeyPin.MANIFEST_ENDPOINT_HTTPS, telemetry.httpsEndpoint)
        assertFalse(telemetry.httpsEndpoint.contains(".invalid", ignoreCase = true))
    }

    @Test
    fun `foreground service onTimeout broadcasts cancel stops status and terminates`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val cancelled = AtomicBoolean(false)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == MediaDownloadForegroundService.BROADCAST_CANCEL_DOWNLOAD) {
                    cancelled.set(true)
                }
            }
        }
        ContextCompat.registerReceiver(
            ctx,
            receiver,
            IntentFilter(MediaDownloadForegroundService.BROADCAST_CANCEL_DOWNLOAD),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        try {
            val controller = Robolectric.buildService(MediaDownloadForegroundService::class.java).create()
            val service = controller.get()
            service.onTimeout(startId = 1, fgsType = 1)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue("Expected cancel broadcast on onTimeout", cancelled.get())
            val status = MediaDownloadForegroundService.serviceStatus.value
            assertFalse("Expected serviceStatus.isRunning == false", status.isRunning)
            assertTrue("Expected timeout status text", status.text.contains("time limit", ignoreCase = true))
        } finally {
            ctx.unregisterReceiver(receiver)
        }
    }

    @Test
    fun `external engine fallback prefers backup then bundled then none`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val verifier = CryptoVerifier()
        val store = EngineFileStore(ctx, verifier)

        val engineId = "yt_dlp"
        val activeDir = store.externalEngineActiveDir(engineId)
        val backupDir = store.externalEngineBackupDir(engineId)
        activeDir.deleteRecursively()
        backupDir.deleteRecursively()

        // Case 1: backup exists -> restore backup
        activeDir.mkdirs()
        backupDir.mkdirs()
        File(activeDir, ".mediax_version").writeText("2026.99.99")
        File(backupDir, ".mediax_version").writeText("2026.12.12")
        val r1 = store.restoreExternalEngineWithFallback(engineId, hasBundledFallback = true)
        assertEquals("backup", r1)
        assertEquals("2026.12.12", store.readExternalEngineVersion(engineId))

        // Case 2: no backup, bundled fallback exists -> remove broken active/
        backupDir.deleteRecursively()
        File(activeDir, ".mediax_version").writeText("2026.99.99-broken")
        val r2 = store.restoreExternalEngineWithFallback(engineId, hasBundledFallback = true)
        assertEquals("bundled", r2)
        assertNull(store.readExternalEngineVersion(engineId))

        // Case 3: no backup and no bundled fallback -> none
        val r3 = store.restoreExternalEngineWithFallback("gallery_dl", hasBundledFallback = false)
        assertEquals("none", r3)
    }

    @Test
    fun `upstream requirement parser pins yt-dlp-ejs and filters python 311 markers`() {
        val ytDlpRequires = listOf(
            "curl-cffi<0.18,>=0.5.10; implementation_name == \"cpython\" and extra == \"curl-cffi\"",
            "certifi>=2026.10.19; extra == \"default\"",
            "yt-dlp-ejs==0.9.0; extra == \"default\"",
            "exceptiongroup; python_version < \"3.11\"",
            "trio<1,>=0.25.0; python_version >= \"3.13\"",
            "trio<1,>=0.22.0; python_version < \"3.13\"",
            "requests>=2.11.0",
            "jinja2; extra == \"extra\"",
        )

        assertEquals(
            "0.9.0",
            UpstreamReleaseDiscovery.extractPinnedDependencyVersion(ytDlpRequires, "yt-dlp-ejs", extra = "default"),
        )
        assertFalse(UpstreamReleaseDiscovery.evaluatePython311Marker("python_version < \"3.11\""))
        assertFalse(UpstreamReleaseDiscovery.evaluatePython311Marker("python_version >= \"3.13\""))
        assertTrue(UpstreamReleaseDiscovery.evaluatePython311Marker("python_version < \"3.13\""))
        assertFalse(UpstreamReleaseDiscovery.evaluatePython311Marker("extra == \"extra\"", requestedExtra = null))
        assertTrue(UpstreamReleaseDiscovery.evaluatePython311Marker("extra == \"default\"", requestedExtra = "default"))
        // Streamlink/trio Windows-only cffi marker must evaluate false on Android CPython 3.11
        assertFalse(UpstreamReleaseDiscovery.evaluatePython311Marker("os_name == \"nt\" and implementation_name != \"pypy\""))
        assertTrue(UpstreamReleaseDiscovery.evaluatePython311Marker("os_name != \"nt\""))
        assertFalse(UpstreamReleaseDiscovery.evaluatePython311Marker("sys_platform == \"cygwin\""))
        assertFalse(UpstreamReleaseDiscovery.evaluatePython311Marker("os_name == 'windows'"))
    }

    @Test
    fun `startup update check respects consent and 6-hour interval`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val prefs = ctx.getSharedPreferences("mediax_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val verifier = CryptoVerifier()
        val store = EngineFileStore(ctx, verifier)
        val bootstrap = EngineBootstrapManager(ctx, store, verifier)

        // Not consented -> never run automatically
        assertFalse(bootstrap.shouldRunStartupUpdateCheck(nowMs = 10_000_000L))

        bootstrap.setConsentAccepted()
        // Never checked before -> should run
        assertTrue(bootstrap.shouldRunStartupUpdateCheck(nowMs = 10_000_000L))

        // Checked 1 hour ago -> should NOT run yet
        val now = 100_000_000L
        prefs.edit().putLong(EngineBootstrapManager.KEY_LAST_UPDATE_CHECK_MS, now - (1L * 60L * 60L * 1000L)).commit()
        assertFalse(bootstrap.shouldRunStartupUpdateCheck(nowMs = now))

        // Checked 6 hours ago -> SHOULD run
        prefs.edit().putLong(EngineBootstrapManager.KEY_LAST_UPDATE_CHECK_MS, now - EngineBootstrapManager.STARTUP_UPDATE_CHECK_INTERVAL_MS).commit()
        assertTrue(bootstrap.shouldRunStartupUpdateCheck(nowMs = now))
    }

    @Test
    fun `update checker includes installed optional engines only and skips native binaries`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val verifier = CryptoVerifier()
        val store = EngineFileStore(ctx, verifier)
        val gdlActive = store.externalEngineActiveDir("gallery_dl").apply { deleteRecursively(); mkdirs() }
        val slActive = store.externalEngineActiveDir("streamlink").apply { deleteRecursively() }
        File(gdlActive, ".mediax_version").writeText("1.32.23")

        try {
            val bootstrap = EngineBootstrapManager(ctx, store, verifier)
            val ids = bootstrap.enginesToCheckForUpdates()
            assertTrue(ids.contains("yt_dlp"))
            assertTrue(ids.contains("yt_dlp_ejs"))
            assertTrue(ids.contains("gallery_dl"))
            assertFalse(ids.contains("streamlink"))
            assertFalse(ids.contains("ffmpeg"))
            assertFalse(ids.contains("quickjs"))
            assertFalse(ids.contains("python"))
        } finally {
            gdlActive.deleteRecursively()
            slActive.deleteRecursively()
        }
    }

    @Test
    fun `pending restart state displays properly and clears after startup verification`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val prefs = ctx.getSharedPreferences("mediax_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val verifier = CryptoVerifier()
        val store = EngineFileStore(ctx, verifier)
        val bootstrap = EngineBootstrapManager(ctx, store, verifier)

        bootstrap.setPendingRestartVersion("yt_dlp", "2026.12.20")
        assertEquals("2026.12.20", bootstrap.readPendingRestartVersion("yt_dlp"))

        val pendingRecords = bootstrap.listEngineRecords(null)
        val ytRec = pendingRecords.first { it.id == "yt_dlp" }
        assertEquals(EngineInstallState.PENDING_RESTART, ytRec.state)
        assertNotNull(ytRec.detail)

        val healthyProbe = EmbeddedRuntimeProbeResult(
            initialized = true,
            pythonAvailable = true,
            pythonVersion = "3.11.11",
            pythonPlatform = "android",
            packages = listOf(
                PackageProbeStatus("yt_dlp", "yt-dlp", available = true, version = "2026.12.20", error = null),
            ),
            binaries = emptyList(),
        )
        bootstrap.verifyPendingRestarts(healthyProbe)
        assertNull(bootstrap.readPendingRestartVersion("yt_dlp"))
    }
}
