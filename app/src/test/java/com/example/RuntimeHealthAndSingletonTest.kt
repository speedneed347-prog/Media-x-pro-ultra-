package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.diagnostics.DiagnosticEngine
import com.example.core.manifest.ManifestRepository
import com.example.core.manifest.UpstreamEngineSources
import com.example.core.repair.SelfHealingOrchestrator
import com.example.core.runtime.BinaryProbeStatus
import com.example.core.runtime.EmbeddedPythonBridge
import com.example.core.runtime.EmbeddedRuntimeProbeResult
import com.example.core.runtime.PackageProbeStatus
import com.example.core.runtime.PythonDownloadOutcome
import com.example.core.security.CryptoVerifier
import com.example.core.security.TrustedKeyPin
import com.example.core.storage.EngineFileStore
import com.example.data.local.MediaXDatabase
import com.example.data.model.NetworkTelemetry
import com.example.data.model.RepairOutcome
import com.example.data.model.RuntimeHealthLevel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowStatFs
import java.util.concurrent.Callable
import java.util.concurrent.Executors

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RuntimeHealthAndSingletonTest {

    private lateinit var context: Context
    private lateinit var db: MediaXDatabase
    private lateinit var verifier: CryptoVerifier
    private lateinit var fileStore: EngineFileStore
    private lateinit var manifestRepo: ManifestRepository
    private lateinit var diagnosticEngine: DiagnosticEngine

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, MediaXDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        verifier = CryptoVerifier()
        fileStore = EngineFileStore(context, verifier)
        ShadowStatFs.registerStats(context.filesDir.absolutePath, 1_000_000, 500_000, 500_000)
        ShadowStatFs.registerStats(fileStore.rootDir.absolutePath, 1_000_000, 500_000, 500_000)
        manifestRepo = ManifestRepository(context, fileStore, verifier)
        diagnosticEngine = DiagnosticEngine(fileStore, verifier, db.mediaXDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `getInstance returns the same singleton across concurrent threads`() {
        val pool = Executors.newFixedThreadPool(8)
        try {
            val tasks = (1..16).map {
                Callable { EmbeddedPythonBridge.getInstance(context) }
            }
            val results = pool.invokeAll(tasks).map { it.get() }
            val first = results.first()
            results.forEach { assertSame(first, it) }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `trusted manifest endpoint uses real HTTPS GitHub URL and never fictional domain`() {
        assertTrue(TrustedKeyPin.MANIFEST_ENDPOINT_HTTPS.startsWith("https://"))
        assertFalse(TrustedKeyPin.MANIFEST_ENDPOINT_HTTPS.contains(".invalid", ignoreCase = true))
        assertTrue(TrustedKeyPin.MANIFEST_ENDPOINT_HTTPS.contains("gamingmanojit14-lab/Media-x-pro"))
        assertTrue(TrustedKeyPin.MANIFEST_SIG_ENDPOINT_HTTPS.startsWith("https://"))
        assertTrue(TrustedKeyPin.RELEASES_API_HTTPS.startsWith("https://"))
    }

    @Test
    fun `upstream engine sources registry uses official HTTPS URLs`() {
        val expectedIds = setOf(
            "yt_dlp", "yt_dlp_ejs", "gallery_dl", "streamlink", "you_get",
            "ffmpeg", "ffmpeg_source", "quickjs", "python", "aria2", "chaquopy", "android_ndk",
        )
        val actualIds = UpstreamEngineSources.all.map { it.id }.toSet()
        assertEquals(expectedIds, actualIds)
        UpstreamEngineSources.all.forEach { src ->
            assertTrue("Expected HTTPS repo URL for ${src.id}", src.officialRepoUrl.startsWith("https://"))
            assertFalse("Unexpected .invalid URL for ${src.id}", src.officialRepoUrl.contains(".invalid", ignoreCase = true))
            src.latestReleaseApiUrl?.let { apiUrl ->
                assertTrue("Expected HTTPS API URL for ${src.id}", apiUrl.startsWith("https://"))
            }
            src.pypiJsonUrl?.let { pypiUrl ->
                assertTrue("Expected HTTPS PyPI URL for ${src.id}", pypiUrl.startsWith("https://"))
            }
        }
    }

    @Test
    fun `diagnostic engine computes UNHEALTHY, DEGRADED, and HEALTHY truthfully from runtime probe`() = runBlocking {
        val manifest = manifestRepo.loadVerifiedOfflineManifest()
        val vaultHash = fileStore.computeVaultChecksum().second
        val orchestrator = SelfHealingOrchestrator(fileStore, verifier, diagnosticEngine, db.mediaXDao())

        // Install clean latest snapshots for every manifest component so only runtimeProbe drives status
        diagnosticEngine.bootstrapIfNeeded(manifest)
        manifest.packages.map { it.id }.distinct().forEach { id ->
            orchestrator.repairComponent(
                manifest = manifest,
                componentId = id,
                expectedVaultChecksum = vaultHash,
            ) {}
        }

        val net = NetworkTelemetry(
            isConnected = false,
            isValidated = false,
            isMetered = false,
            transportType = "Offline",
            httpsEndpoint = TrustedKeyPin.MANIFEST_ENDPOINT_HTTPS,
            dnsResolved = false,
            tlsReachable = false,
            latencyMs = null,
            probeDetail = "Offline unit test",
            usingOfflineFallback = true,
            checkedAtEpochMs = System.currentTimeMillis(),
        )

        // 1. No runtime probe yet -> must NOT claim HEALTHY
        val unprobed = diagnosticEngine.runFullScan(manifest, net, vaultHash, runtimeProbe = null)
        assertEquals(RuntimeHealthLevel.DEGRADED, unprobed.summary.overallHealthLevel)

        // 2. Python missing -> UNHEALTHY
        val pyMissingProbe = EmbeddedRuntimeProbeResult(
            initialized = false,
            pythonAvailable = false,
            pythonVersion = null,
            pythonPlatform = null,
            packages = emptyList(),
            binaries = emptyList(),
            initError = "No native lib in JVM",
        )
        val unhealthySnap = diagnosticEngine.runFullScan(manifest, net, vaultHash, runtimeProbe = pyMissingProbe)
        assertEquals(RuntimeHealthLevel.UNHEALTHY, unhealthySnap.summary.overallHealthLevel)
        assertTrue(unhealthySnap.summary.criticalRuntimeMissingCount >= 1)

        // 3. Python + yt_dlp ready, but FFmpeg missing -> DEGRADED
        val partialProbe = EmbeddedRuntimeProbeResult(
            initialized = true,
            pythonAvailable = true,
            pythonVersion = "3.11.11",
            pythonPlatform = "linux",
            packages = listOf(
                PackageProbeStatus("yt_dlp", "yt-dlp", true, "2026.12.12", null),
                PackageProbeStatus("yt_dlp_ejs", "yt-dlp-ejs", true, "0.9.0", null, solverAssetsOk = true),
                PackageProbeStatus("gallery_dl", "gallery-dl", true, "1.32.23", null),
                PackageProbeStatus("streamlink", "Streamlink", true, "8.6.3", null),
                PackageProbeStatus("you_get", "you-get", true, "0.4.1700", null),
            ),
            binaries = listOf(
                BinaryProbeStatus("quickjs", "QuickJS", true, "2", "/lib/libqjs.so", null, evalOk = true),
                BinaryProbeStatus("ffmpeg", "FFmpeg", false, null, null, "smoke failed", smokeOk = false),
                BinaryProbeStatus("ffprobe", "FFprobe", true, "ffprobe 7.1", "/lib/libffprobe.so", null),
            ),
        )
        val degradedSnap = diagnosticEngine.runFullScan(manifest, net, vaultHash, runtimeProbe = partialProbe)
        assertEquals(RuntimeHealthLevel.DEGRADED, degradedSnap.summary.overallHealthLevel)

        // 4. All critical engines verified -> HEALTHY
        val fullProbe = partialProbe.copy(
            binaries = listOf(
                BinaryProbeStatus("quickjs", "QuickJS", true, "2", "/lib/libqjs.so", null, evalOk = true),
                BinaryProbeStatus("ffmpeg", "FFmpeg", true, "ffmpeg 7.1", "/lib/libffmpeg.so", null, smokeOk = true, smokeDetail = "null-mux OK"),
                BinaryProbeStatus("ffprobe", "FFprobe", true, "ffprobe 7.1", "/lib/libffprobe.so", null),
            ),
        )
        val healthySnap = diagnosticEngine.runFullScan(manifest, net, vaultHash, runtimeProbe = fullProbe)
        assertEquals(
            "Expected HEALTHY; reports=${healthySnap.reports.map { "${it.id}:${it.severity}:${it.repairability}" }}, warningEngines=${healthySnap.engines.filter { it.status != com.example.data.model.HealthStatus.HEALTHY }.map { "${it.id}:${it.status}" }}",
            RuntimeHealthLevel.HEALTHY,
            healthySnap.summary.overallHealthLevel,
        )
        assertEquals(0, healthySnap.summary.criticalRuntimeMissingCount)
    }

    @Test
    fun `self healing orchestrator blocks infinite loops after max retry attempts`() = runBlocking {
        val manifest = manifestRepo.loadVerifiedOfflineManifest()
        val vaultHash = fileStore.computeVaultChecksum().second
        val orchestrator = SelfHealingOrchestrator(fileStore, verifier, diagnosticEngine, db.mediaXDao())

        val first = orchestrator.repairComponent(
            manifest = manifest,
            componentId = "yt_dlp",
            expectedVaultChecksum = vaultHash,
            enforceLoopGuard = true,
        ) {}
        val second = orchestrator.repairComponent(
            manifest = manifest,
            componentId = "yt_dlp",
            expectedVaultChecksum = vaultHash,
            enforceLoopGuard = true,
        ) {}
        val third = orchestrator.repairComponent(
            manifest = manifest,
            componentId = "yt_dlp",
            expectedVaultChecksum = vaultHash,
            enforceLoopGuard = true,
        ) {}

        assertEquals(RepairOutcome.SUCCESS, first)
        assertEquals(RepairOutcome.SUCCESS, second)
        assertEquals(RepairOutcome.BLOCKED, third)
    }

    @Test
    fun `parseDownloadJson maps cooperative cancellation cleanly`() {
        val bridge = EmbeddedPythonBridge.getInstance(context)
        val outcome = bridge.parseDownloadJson(
            """{"ok": false, "cancelled": true, "engine_version": "2026.12.12", "error": "Download cancelled by user"}""",
        )
        assertTrue(outcome is PythonDownloadOutcome.Cancelled)
        assertEquals("2026.12.12", (outcome as PythonDownloadOutcome.Cancelled).engineVersion)
    }
}
