package com.example

import android.content.Context
import android.util.Base64
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.diagnostics.DiagnosticEngine
import com.example.core.manifest.ManifestRepository
import com.example.core.repair.SelfHealingOrchestrator
import com.example.core.security.CryptoVerifier
import com.example.core.storage.EngineFileStore
import com.example.data.local.MediaXDatabase
import com.example.data.model.RepairOutcome
import com.example.data.model.RepairStageStep
import com.example.data.model.StageStatus
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CryptoAndManifestVerificationTest {

    private fun newDb(context: Context): MediaXDatabase {
        return Room.inMemoryDatabaseBuilder(context, MediaXDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @Test
    fun `bundled signed manifest and all 16 recovery packages verify against pinned ECDSA key`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val verifier = CryptoVerifier()
        val store = EngineFileStore(context, verifier)
        val repo = ManifestRepository(context, store, verifier)

        val manifest = repo.loadVerifiedOfflineManifest()
        assertTrue("Manifest signature must verify", manifest.signatureValid)
        assertEquals("Expected 16 signed packages (prev + stable x 8 engines)", 16, manifest.packages.size)

        manifest.packages.forEach { pkg ->
            val bytes = store.readAssetBytes(pkg.assetFile)
            val result = verifier.verifyPackage(
                zipBytes = bytes,
                expectedSha256 = pkg.sha256,
                signatureBase64 = pkg.signature,
                packageAbi = pkg.abi,
                expectedSizeBytes = pkg.sizeBytes,
                expectedPackageId = pkg.id,
                expectedVersion = pkg.version,
                expectedFileHashes = pkg.fileHashes,
            )
            assertTrue("Package ${pkg.id}@${pkg.version} failed: ${result.reason}", result.allPassed)
        }
    }

    @Test
    fun `correct package hash, size, signature, identity, version, and fileHashes pass`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val verifier = CryptoVerifier()
        val store = EngineFileStore(context, verifier)
        val repo = ManifestRepository(context, store, verifier)

        val manifest = repo.loadVerifiedOfflineManifest()
        val pkg = manifest.latestPackageFor("yt_dlp")!!
        val bytes = store.readAssetBytes(pkg.assetFile)

        val result = verifier.verifyPackage(
            zipBytes = bytes,
            expectedSha256 = pkg.sha256,
            signatureBase64 = pkg.signature,
            packageAbi = pkg.abi,
            expectedSizeBytes = pkg.sizeBytes,
            expectedPackageId = pkg.id,
            expectedVersion = pkg.version,
            expectedFileHashes = pkg.fileHashes,
        )
        assertTrue(result.allPassed)
        assertTrue(result.sha256Ok)
        assertTrue(result.signatureOk)
        assertTrue(result.sizeOk)
        assertTrue(result.abiOk)
        assertTrue(result.identityOk)
        assertTrue(result.versionOk)
        assertTrue(result.fileHashesOk)
        assertTrue(result.payloadSafe)
        assertTrue(result.failedChecks.isEmpty())
    }

    @Test
    fun `modified package byte is rejected by SHA-256 and ECDSA`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val verifier = CryptoVerifier()
        val store = EngineFileStore(context, verifier)
        val repo = ManifestRepository(context, store, verifier)

        val manifest = repo.loadVerifiedOfflineManifest()
        val pkg = manifest.latestPackageFor("extractor_modules")!!
        val tampered = store.readAssetBytes(pkg.assetFile).clone()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0xFF).toByte()

        val result = verifier.verifyPackage(
            zipBytes = tampered,
            expectedSha256 = pkg.sha256,
            signatureBase64 = pkg.signature,
            packageAbi = pkg.abi,
            expectedSizeBytes = pkg.sizeBytes,
            expectedPackageId = pkg.id,
            expectedVersion = pkg.version,
            expectedFileHashes = pkg.fileHashes,
        )
        assertFalse(result.sha256Ok)
        assertFalse(result.signatureOk)
        assertFalse(result.allPassed)
        assertTrue(result.expectedSha256.startsWith("afb81a5dd58c"))
        assertTrue(result.computedSha256.startsWith("69f07ee8e876"))
    }

    @Test
    fun `incorrect manifest hash fails verification`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val verifier = CryptoVerifier()
        val store = EngineFileStore(context, verifier)
        val repo = ManifestRepository(context, store, verifier)

        val manifest = repo.loadVerifiedOfflineManifest()
        val pkg = manifest.latestPackageFor("yt_dlp")!!
        val bytes = store.readAssetBytes(pkg.assetFile)

        val result = verifier.verifyPackage(
            zipBytes = bytes,
            expectedSha256 = "0000000000000000000000000000000000000000000000000000000000000000",
            signatureBase64 = pkg.signature,
            packageAbi = pkg.abi,
            expectedSizeBytes = pkg.sizeBytes,
        )
        assertFalse(result.sha256Ok)
        assertTrue(result.signatureOk)
        assertFalse(result.allPassed)
        assertTrue("SHA-256" in result.failedChecks)
    }

    @Test
    fun `invalid signature fails verification even when SHA-256 matches`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val verifier = CryptoVerifier()
        val store = EngineFileStore(context, verifier)
        val repo = ManifestRepository(context, store, verifier)

        val manifest = repo.loadVerifiedOfflineManifest()
        val pkg = manifest.latestPackageFor("yt_dlp")!!
        val bytes = store.readAssetBytes(pkg.assetFile)
        val badSig = Base64.encodeToString(byteArrayOf(0x30, 0x06, 0x02, 0x01, 0x01, 0x02, 0x01, 0x02), Base64.NO_WRAP)

        val result = verifier.verifyPackage(
            zipBytes = bytes,
            expectedSha256 = pkg.sha256,
            signatureBase64 = badSig,
            packageAbi = pkg.abi,
            expectedSizeBytes = pkg.sizeBytes,
        )
        assertTrue(result.sha256Ok)
        assertFalse(result.signatureOk)
        assertFalse(result.allPassed)
        assertTrue("ECDSA-P256" in result.failedChecks)
    }

    @Test
    fun `wrong ABI fails verification`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val verifier = CryptoVerifier()
        val store = EngineFileStore(context, verifier)
        val repo = ManifestRepository(context, store, verifier)

        val manifest = repo.loadVerifiedOfflineManifest()
        val pkg = manifest.latestPackageFor("yt_dlp")!!
        val bytes = store.readAssetBytes(pkg.assetFile)

        val result = verifier.verifyPackage(
            zipBytes = bytes,
            expectedSha256 = pkg.sha256,
            signatureBase64 = pkg.signature,
            packageAbi = "mips64-nonexistent",
            expectedSizeBytes = pkg.sizeBytes,
        )
        assertTrue(result.sha256Ok)
        assertTrue(result.signatureOk)
        assertFalse(result.abiOk)
        assertFalse(result.allPassed)
        assertTrue("ABI" in result.failedChecks)
    }

    @Test
    fun `wrong package identity or version in engine json fails verification`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val verifier = CryptoVerifier()
        val store = EngineFileStore(context, verifier)
        val repo = ManifestRepository(context, store, verifier)

        val manifest = repo.loadVerifiedOfflineManifest()
        val pkg = manifest.latestPackageFor("yt_dlp")!!
        val bytes = store.readAssetBytes(pkg.assetFile)

        val wrongId = verifier.verifyPackage(
            zipBytes = bytes,
            expectedSha256 = pkg.sha256,
            signatureBase64 = pkg.signature,
            packageAbi = pkg.abi,
            expectedPackageId = "gallery_dl",
            expectedVersion = pkg.version,
        )
        assertFalse(wrongId.identityOk)
        assertFalse(wrongId.allPassed)

        val wrongVer = verifier.verifyPackage(
            zipBytes = bytes,
            expectedSha256 = pkg.sha256,
            signatureBase64 = pkg.signature,
            packageAbi = pkg.abi,
            expectedPackageId = pkg.id,
            expectedVersion = "99.99.99",
        )
        assertFalse(wrongVer.versionOk)
        assertFalse(wrongVer.allPassed)
    }

    @Test
    fun `cached stale package is detected, quarantined, invalidated, and recovered with fresh verified artifact`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val verifier = CryptoVerifier()
        val store = EngineFileStore(context, verifier)
        val db = newDb(context)
        try {
            val dao = db.mediaXDao()
            val repo = ManifestRepository(context, store, verifier)
            val diag = DiagnosticEngine(store, verifier, dao)
            val orchestrator = SelfHealingOrchestrator(store, verifier, diag, dao)
            val manifest = repo.loadVerifiedOfflineManifest()
            val vaultHash = diag.bootstrapIfNeeded(manifest)

            val targetPkg = manifest.latestPackageFor("extractor_modules")!!
            val staleBytes = store.readAssetBytes(manifest.previousPackageFor("extractor_modules")!!.assetFile)
            store.quarantineDir.deleteRecursively()
            store.quarantineDir.mkdirs()
            // Place a stale/wrong-version artifact in cache for extractor_modules@2.6.1
            store.writeCachedPackage(targetPkg.id, targetPkg.version, staleBytes)

            var lastSteps: List<RepairStageStep> = emptyList()
            val outcome = orchestrator.repairComponent(
                manifest = manifest,
                componentId = targetPkg.id,
                expectedVaultChecksum = vaultHash,
                simulateTamperedFailure = false,
            ) { lastSteps = it }

            assertEquals(RepairOutcome.SUCCESS, outcome)
            assertEquals(8, lastSteps.size)
            assertTrue("All 8 stages must pass after quarantine + fresh re-fetch", lastSteps.all { it.status == StageStatus.PASSED })
            assertTrue("Stale artifact must be quarantined", store.listQuarantinedFiles().isNotEmpty())
            assertTrue(lastSteps[2].detail.contains("Quarantined bad", ignoreCase = true))

            // Cache must now hold the fresh verified artifact matching manifest SHA-256
            val healedCache = store.readCachedPackage(targetPkg.id, targetPkg.version)!!
            assertEquals(targetPkg.sha256, verifier.sha256Hex(healedCache))
        } finally {
            db.close()
        }
    }

    @Test
    fun `tampered package test quarantines 69f07ee8e876, re-verifies afb81a5dd58c, and passes all 8 stages`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val verifier = CryptoVerifier()
        val store = EngineFileStore(context, verifier)
        val db = newDb(context)
        try {
            val dao = db.mediaXDao()
            val repo = ManifestRepository(context, store, verifier)
            val diag = DiagnosticEngine(store, verifier, dao)
            val orchestrator = SelfHealingOrchestrator(store, verifier, diag, dao)
            val manifest = repo.loadVerifiedOfflineManifest()
            val vaultHash = diag.bootstrapIfNeeded(manifest)

            store.quarantineDir.deleteRecursively()
            store.quarantineDir.mkdirs()

            var lastSteps: List<RepairStageStep> = emptyList()
            val outcome = orchestrator.repairComponent(
                manifest = manifest,
                componentId = "extractor_modules",
                expectedVaultChecksum = vaultHash,
                simulateTamperedFailure = true,
            ) { lastSteps = it }

            assertEquals(RepairOutcome.SUCCESS, outcome)
            assertEquals(8, lastSteps.size)
            lastSteps.forEachIndexed { idx, step ->
                assertEquals("Stage ${idx + 1} (${step.title}) must pass: ${step.detail}", StageStatus.PASSED, step.status)
            }
            assertTrue(lastSteps[2].detail.contains("69f07ee8e876"))
            assertTrue(lastSteps[2].detail.contains("afb81a5dd58c"))
            val quarantined = store.listQuarantinedFiles()
            assertTrue("Tampered archive must be quarantined", quarantined.isNotEmpty())
            assertTrue(verifier.sha256Hex(quarantined.first()).startsWith("69f07ee8e876"))
        } finally {
            db.close()
        }
    }

    @Test
    fun `corrupted fresh artifact fails safely, invalidates cache, and preserves active working version`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val verifier = CryptoVerifier()
        val store = EngineFileStore(context, verifier)
        val db = newDb(context)
        try {
            val dao = db.mediaXDao()
            val repo = ManifestRepository(context, store, verifier)
            val diag = DiagnosticEngine(store, verifier, dao)
            val manifest = repo.loadVerifiedOfflineManifest()
            val vaultHash = diag.bootstrapIfNeeded(manifest)

            val activeDir = store.activeComponentDir("yt_dlp")
            val beforeEngineJson = File(activeDir, "engine.json").readText()
            val badFreshProvider: (com.example.data.model.SignedPackageEntry) -> ByteArray = { pkg ->
                store.readAssetBytes(pkg.assetFile).clone().also {
                    it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0xFF).toByte()
                }
            }
            val orchestrator = SelfHealingOrchestrator(
                fileStore = store,
                verifier = verifier,
                diagnosticEngine = diag,
                dao = dao,
                freshArtifactProvider = badFreshProvider,
            )

            var lastSteps: List<RepairStageStep> = emptyList()
            val outcome = orchestrator.repairComponent(
                manifest = manifest,
                componentId = "yt_dlp",
                expectedVaultChecksum = vaultHash,
            ) { lastSteps = it }

            assertEquals(RepairOutcome.ROLLED_BACK, outcome)
            assertEquals(StageStatus.FAILED, lastSteps[2].status)
            assertEquals(StageStatus.SKIPPED, lastSteps[5].status)
            assertTrue(lastSteps[2].detail.contains("SHA-256"))
            assertEquals("Existing working engine files must remain untouched", beforeEngineJson, File(activeDir, "engine.json").readText())
            assertEquals(null, store.readCachedPackage("yt_dlp", manifest.latestPackageFor("yt_dlp")!!.version))
        } finally {
            db.close()
        }
    }

    @Test
    fun `valid rollback preserves previous working version`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val verifier = CryptoVerifier()
        val store = EngineFileStore(context, verifier)
        val db = newDb(context)
        try {
            val dao = db.mediaXDao()
            val repo = ManifestRepository(context, store, verifier)
            val diag = DiagnosticEngine(store, verifier, dao)
            val orchestrator = SelfHealingOrchestrator(store, verifier, diag, dao)
            val manifest = repo.loadVerifiedOfflineManifest()
            val vaultHash = diag.bootstrapIfNeeded(manifest)

            // Upgrade yt_dlp from previous (2025.02.19) to stable (2025.04.18)
            val upgradeOutcome = orchestrator.repairComponent(manifest, "yt_dlp", vaultHash) {}
            assertEquals(RepairOutcome.SUCCESS, upgradeOutcome)
            assertEquals("2025.04.18", dao.getSnapshotsForComponent("yt_dlp").first { it.isActive }.version)
            assertEquals("2025.02.19", dao.getSnapshotsForComponent("yt_dlp").first { it.isPrevious }.version)

            // Roll back to previous working version
            val rollbackOutcome = orchestrator.rollbackComponent(manifest, "yt_dlp", vaultHash)
            assertEquals(RepairOutcome.SUCCESS, rollbackOutcome)
            val snapsAfter = dao.getSnapshotsForComponent("yt_dlp")
            assertEquals("2025.02.19", snapsAfter.first { it.isActive }.version)
            assertEquals("2025.04.18", snapsAfter.first { it.isPrevious }.version)
            assertTrue(File(store.activeComponentDir("yt_dlp"), "engine.json").readText().contains("2025.02.19"))
        } finally {
            db.close()
        }
    }

    @Test
    fun `DCL executable extension inside zip is blocked`() {
        val verifier = CryptoVerifier()
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("classes.dex"))
            zos.write(byteArrayOf(1, 2, 3, 4))
            zos.closeEntry()
        }
        val (safe, reason) = verifier.isPayloadZipSafe(baos.toByteArray())
        assertFalse(safe)
        assertTrue(reason.contains(".dex"))
    }

    @Test
    fun `semver constraints evaluate accurately`() {
        val verifier = CryptoVerifier()
        assertTrue(verifier.satisfiesConstraint("3.11.9", ">=3.11.8"))
        assertFalse(verifier.satisfiesConstraint("3.11.7", ">=3.11.8"))
        assertTrue(verifier.compareVersions("2025.02.19", "2025.04.18") < 0)
    }
}
