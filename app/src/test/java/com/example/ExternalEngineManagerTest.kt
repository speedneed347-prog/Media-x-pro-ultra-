package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.diagnostics.DiagnosticEngine
import com.example.core.engine.DiscoveredReleaseAsset
import com.example.core.engine.EngineBootstrapManager
import com.example.core.engine.EngineDownloadManager
import com.example.core.engine.EngineInstallOutcome
import com.example.core.engine.EngineInstallState
import com.example.core.engine.SetupConsentState
import com.example.core.engine.UpstreamReleaseDiscovery
import com.example.core.manifest.ManifestRepository
import com.example.core.manifest.UpstreamDeliveryMode
import com.example.core.manifest.UpstreamEngineSources
import com.example.core.security.CryptoVerifier
import com.example.core.security.TrustedKeyPin
import com.example.core.storage.EngineFileStore
import com.example.data.local.MediaXDatabase
import com.example.data.model.NetworkTelemetry
import com.example.data.model.RuntimeHealthLevel
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowStatFs
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExternalEngineManagerTest {

    private lateinit var context: Context
    private lateinit var verifier: CryptoVerifier
    private lateinit var fileStore: EngineFileStore
    private lateinit var server: HttpServer
    private var serverPort: Int = 0

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        verifier = CryptoVerifier()
        fileStore = EngineFileStore(context, verifier)
        ShadowStatFs.registerStats(context.filesDir.absolutePath, 2_000_000, 1_000_000, 1_000_000)
        ShadowStatFs.registerStats(fileStore.mediaxRootDir.absolutePath, 2_000_000, 1_000_000, 1_000_000)
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        serverPort = server.address.port
        server.start()
    }

    @After
    fun tearDown() {
        server.stop(0)
        fileStore.mediaxRootDir.deleteRecursively()
    }

    private fun buildZip(entries: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            entries.forEach { (name, data) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun `upstream release discovery selects py3-none-any wheel and rejects desktop binaries`() {
        val discovery = UpstreamReleaseDiscovery()
        val src = UpstreamEngineSources.byId("yt_dlp")!!
        val fakeSha = "a".repeat(64)
        val json = JSONObject(
            """
            {
              "info": {"version": "2026.12.20"},
              "urls": [
                {
                  "filename": "yt_dlp-2026.12.20.tar.gz",
                  "packagetype": "sdist",
                  "url": "https://files.pythonhosted.org/packages/yt_dlp-2026.12.20.tar.gz",
                  "size": 1000,
                  "digests": {"sha256": "$fakeSha"}
                },
                {
                  "filename": "yt_dlp-2026.12.20-py3-none-any.whl",
                  "packagetype": "bdist_wheel",
                  "url": "https://files.pythonhosted.org/packages/yt_dlp-2026.12.20-py3-none-any.whl",
                  "size": 3200000,
                  "digests": {"sha256": "$fakeSha"}
                }
              ]
            }
            """.trimIndent(),
        )
        val asset = discovery.parsePypiReleaseJson(src, json)
        assertTrue(asset.isCompatibleWithAndroid)
        assertEquals("2026.12.20", asset.version)
        assertEquals(fakeSha, asset.sha256)
        assertEquals("noarch", asset.abi)

        val (winOk, _) = discovery.classifyAssetCompatibility("ffmpeg-win64.zip", arrayOf("arm64-v8a"))
        assertFalse(winOk)
        val (linuxOk, _) = discovery.classifyAssetCompatibility("tool-manylinux_x86_64.whl", arrayOf("arm64-v8a"))
        assertFalse(linuxOk)
        val (armOk, _) = discovery.classifyAssetCompatibility("lib-arm64-v8a.zip", arrayOf("arm64-v8a"))
        assertTrue(armOk)
    }

    @Test
    fun `downloadManager verifies SHA-256, extracts safely, supports rollback, and blocks tampered or unsafe wheels`() = runBlocking {
        val goodV1 = buildZip(mapOf("gallery_dl/__init__.py" to "__version__ = '1.31.0'\n".toByteArray()))
        val goodV2 = buildZip(mapOf("gallery_dl/__init__.py" to "__version__ = '1.32.0'\n".toByteArray()))
        val badTraverse = buildZip(mapOf("../evil.py" to "print(1)".toByteArray()))
        val badSo = buildZip(mapOf("gallery_dl/native.so" to "ELF".toByteArray()))

        server.createContext("/v1.whl") { ex ->
            ex.sendResponseHeaders(200, goodV1.size.toLong())
            ex.responseBody.use { it.write(goodV1) }
        }
        server.createContext("/v2.whl") { ex ->
            val range = ex.requestHeaders.getFirst("Range")
            if (range != null && range.startsWith("bytes=")) {
                val start = range.removePrefix("bytes=").substringBefore("-").toInt()
                val slice = goodV2.copyOfRange(start, goodV2.size)
                ex.responseHeaders.add("Content-Range", "bytes $start-${goodV2.size - 1}/${goodV2.size}")
                ex.sendResponseHeaders(206, slice.size.toLong())
                ex.responseBody.use { it.write(slice) }
            } else {
                ex.sendResponseHeaders(200, goodV2.size.toLong())
                ex.responseBody.use { it.write(goodV2) }
            }
        }
        server.createContext("/traverse.whl") { ex ->
            ex.sendResponseHeaders(200, badTraverse.size.toLong())
            ex.responseBody.use { it.write(badTraverse) }
        }
        server.createContext("/so.whl") { ex ->
            ex.sendResponseHeaders(200, badSo.size.toLong())
            ex.responseBody.use { it.write(badSo) }
        }

        val testHttpClient = okhttp3.OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        val dm = EngineDownloadManager(
            fileStore = fileStore,
            verifier = verifier,
            httpClient = testHttpClient,
            allowedHostsOverride = setOf("127.0.0.1"),
            allowHttpForLocalTest = true,
        )

        // 1. Valid v1 install
        val r1 = dm.downloadAndInstall(
            DiscoveredReleaseAsset(
                engineId = "gallery_dl",
                version = "1.31.0",
                downloadUrl = "http://127.0.0.1:$serverPort/v1.whl",
                filename = "gallery_dl-1.31.0-py3-none-any.whl",
                sizeBytes = goodV1.size.toLong(),
                sha256 = verifier.sha256Hex(goodV1),
                abi = "noarch",
                sourceKind = "Test",
                publisherUrl = "https://github.com/mikf/gallery-dl",
                isCompatibleWithAndroid = true,
            ),
        )
        assertTrue(r1 is EngineInstallOutcome.Installed)
        assertEquals("1.31.0", fileStore.readExternalEngineVersion("gallery_dl"))

        // 2. Resumable Range download for v2 + backup preservation
        val partFile = File(fileStore.externalCacheDir, "gallery-dl_1.32.0.whl.part")
        partFile.writeBytes(goodV2.copyOfRange(0, 12))
        val r2 = dm.downloadAndInstall(
            DiscoveredReleaseAsset(
                engineId = "gallery_dl",
                version = "1.32.0",
                downloadUrl = "http://127.0.0.1:$serverPort/v2.whl",
                filename = "gallery_dl-1.32.0-py3-none-any.whl",
                sizeBytes = goodV2.size.toLong(),
                sha256 = verifier.sha256Hex(goodV2),
                abi = "noarch",
                sourceKind = "Test",
                publisherUrl = "https://github.com/mikf/gallery-dl",
                isCompatibleWithAndroid = true,
            ),
        )
        assertTrue(r2 is EngineInstallOutcome.Installed)
        assertEquals("1.32.0", fileStore.readExternalEngineVersion("gallery_dl"))
        assertTrue(fileStore.rollbackExternalEngine("gallery_dl"))
        assertEquals("1.31.0", fileStore.readExternalEngineVersion("gallery_dl"))

        // 3. Reject wrong SHA-256
        val badHash = dm.downloadAndInstall(
            DiscoveredReleaseAsset(
                engineId = "streamlink",
                version = "8.0.0",
                downloadUrl = "http://127.0.0.1:$serverPort/v1.whl",
                filename = "streamlink-8.0.0-py3-none-any.whl",
                sizeBytes = goodV1.size.toLong(),
                sha256 = "0".repeat(64),
                abi = "noarch",
                sourceKind = "Test",
                publisherUrl = "https://github.com/streamlink/streamlink",
                isCompatibleWithAndroid = true,
            ),
        )
        assertTrue(badHash is EngineInstallOutcome.Failed)
        assertTrue((badHash as EngineInstallOutcome.Failed).reason.contains("SHA-256"))

        // 4. Reject ZIP path traversal
        val trav = dm.downloadAndInstall(
            DiscoveredReleaseAsset(
                engineId = "you_get",
                version = "0.4.1",
                downloadUrl = "http://127.0.0.1:$serverPort/traverse.whl",
                filename = "you_get-0.4.1-py3-none-any.whl",
                sizeBytes = badTraverse.size.toLong(),
                sha256 = verifier.sha256Hex(badTraverse),
                abi = "noarch",
                sourceKind = "Test",
                publisherUrl = "https://github.com/soimort/you-get",
                isCompatibleWithAndroid = true,
            ),
        )
        assertTrue(trav is EngineInstallOutcome.Failed)
        assertTrue((trav as EngineInstallOutcome.Failed).reason.contains("traversal", ignoreCase = true))

        // 5. Reject .so dynamic executable inside downloaded wheel
        val blockedSo = dm.downloadAndInstall(
            DiscoveredReleaseAsset(
                engineId = "you_get",
                version = "0.4.2",
                downloadUrl = "http://127.0.0.1:$serverPort/so.whl",
                filename = "you_get-0.4.2-py3-none-any.whl",
                sizeBytes = badSo.size.toLong(),
                sha256 = verifier.sha256Hex(badSo),
                abi = "noarch",
                sourceKind = "Test",
                publisherUrl = "https://github.com/soimort/you-get",
                isCompatibleWithAndroid = true,
            ),
        )
        assertTrue(blockedSo is EngineInstallOutcome.Failed)
        assertTrue((blockedSo as EngineInstallOutcome.Failed).reason.contains("Blocked executable", ignoreCase = true))
    }

    @Test
    fun `bootstrapManager persists one-time consent and reports aria2 honestly`() {
        val manager = EngineBootstrapManager(context, fileStore, verifier)
        assertEquals(SetupConsentState.NOT_ASKED, manager.readConsentState())
        manager.setConsentAccepted()
        assertEquals(SetupConsentState.ACCEPTED, manager.readConsentState())

        val records = manager.listEngineRecords(probe = null)
        val aria2 = records.first { it.id == "aria2" }
        assertEquals(EngineInstallState.UNAVAILABLE_ANDROID, aria2.state)
        assertEquals(UpstreamDeliveryMode.OPTIONAL_EXTERNAL_UNAVAILABLE, aria2.deliveryMode)
        assertFalse(aria2.verifiedExecutable)

        // All 12 upstream sources are configured properly in hierarchy
        assertEquals(12, UpstreamEngineSources.all.size)
        assertTrue(File(fileStore.mediaxRootDir, "runtimes/python").isDirectory)
        assertTrue(File(fileStore.mediaxRootDir, "engines/yt-dlp").isDirectory)
        assertTrue(File(fileStore.mediaxRootDir, "backups").isDirectory)
        assertTrue(File(fileStore.mediaxRootDir, "logs").isDirectory)
    }

    @Test
    fun `diagnosticEngine reports PENDING and INSTALLING states truthfully`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, MediaXDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val diag = DiagnosticEngine(fileStore, verifier, db.mediaXDao())
            val manifest = ManifestRepository(context, fileStore, verifier).loadVerifiedOfflineManifest()
            val vaultHash = fileStore.computeVaultChecksum().second
            val net = NetworkTelemetry(
                isConnected = false,
                isValidated = false,
                isMetered = false,
                transportType = "Offline",
                httpsEndpoint = TrustedKeyPin.MANIFEST_ENDPOINT_HTTPS,
                dnsResolved = false,
                tlsReachable = false,
                latencyMs = null,
                probeDetail = "Offline test",
                usingOfflineFallback = true,
                checkedAtEpochMs = System.currentTimeMillis(),
            )
            val pending = diag.runFullScan(manifest, net, vaultHash, runtimeProbe = null, consentPending = true)
            assertEquals(RuntimeHealthLevel.PENDING, pending.summary.overallHealthLevel)

            val installing = diag.runFullScan(manifest, net, vaultHash, runtimeProbe = null, isInstalling = true)
            assertEquals(RuntimeHealthLevel.INSTALLING, installing.summary.overallHealthLevel)
        } finally {
            db.close()
        }
    }
}
