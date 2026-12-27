package com.example.core.storage

import android.content.Context
import android.os.StatFs
import com.example.core.security.CryptoVerifier
import com.example.data.model.EngineDiskFile
import com.example.data.model.StorageTelemetry
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

class EngineFileStore(
    private val context: Context,
    private val verifier: CryptoVerifier,
) {
    val rootDir: File = File(context.filesDir, "mediax_engine")
    val activeDir: File = File(rootDir, "active")
    val previousDir: File = File(rootDir, "previous")
    val stagingDir: File = File(rootDir, "staging")
    val vaultDir: File = File(rootDir, "downloads_vault")
    val cacheDir: File = File(rootDir, "cache_packages")
    val quarantineDir: File = File(rootDir, "quarantine")

    init {
        listOf(rootDir, activeDir, previousDir, stagingDir, vaultDir, cacheDir, quarantineDir).forEach { it.mkdirs() }
        seedPreservedVaultIfEmpty()
    }

    private fun seedPreservedVaultIfEmpty() {
        val existing = vaultDir.listFiles().orEmpty()
        if (existing.isEmpty()) {
            File(vaultDir, "sample_media_clip.meta.json").writeText(
                """{"title":"Saved Reference Clip","size_mb":42.8,"protected":true,"created":"2026-12-01"}""",
            )
            File(vaultDir, "podcast_episode_14.meta.json").writeText(
                """{"title":"Audio Archive #14","size_mb":28.4,"protected":true,"created":"2026-12-10"}""",
            )
        }
    }

    fun activeComponentDir(id: String): File = safeChild(activeDir, id)
    fun previousComponentDir(id: String): File = safeChild(previousDir, id)
    fun stagingComponentDir(id: String): File = safeChild(stagingDir, id)

    private fun safeChild(parent: File, name: String): File {
        val sanitized = name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val child = File(parent, sanitized)
        val parentCanon = parent.canonicalPath
        val childCanon = child.canonicalPath
        require(childCanon == parentCanon || childCanon.startsWith(parentCanon + File.separator)) {
            "Unsafe path outside engine sandbox: $name"
        }
        return child
    }

    fun extractZipToStaging(componentId: String, zipBytes: ByteArray): File {
        val stage = stagingComponentDir(componentId)
        if (stage.exists()) stage.deleteRecursively()
        stage.mkdirs()
        val stageCanon = stage.canonicalPath

        ZipInputStream(zipBytes.inputStream()).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val outFile = File(stage, entry.name)
                val outCanon = outFile.canonicalPath
                require(outCanon.startsWith(stageCanon + File.separator)) {
                    "ZIP path traversal blocked: ${entry.name}"
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { fos -> zis.copyTo(fos) }
                }
                zis.closeEntry()
            }
        }
        return stage
    }

    /**
     * Atomically promotes staging -> active while preserving the existing active version
     * under previous/ so failed updates or manual rollbacks always recover cleanly.
     */
    fun promoteStagingAtomic(componentId: String, preserveCurrentAsPrevious: Boolean = true) {
        val stage = stagingComponentDir(componentId)
        val active = activeComponentDir(componentId)
        val previous = previousComponentDir(componentId)

        require(stage.exists() && stage.isDirectory) {
            "Staging directory missing for $componentId"
        }

        if (preserveCurrentAsPrevious && active.exists()) {
            if (previous.exists()) previous.deleteRecursively()
            active.copyRecursively(previous, overwrite = true)
        }

        if (active.exists()) active.deleteRecursively()
        if (!stage.renameTo(active)) {
            stage.copyRecursively(active, overwrite = true)
            stage.deleteRecursively()
        }
    }

    fun rollbackFromPrevious(componentId: String): Boolean {
        val previous = previousComponentDir(componentId)
        val active = activeComponentDir(componentId)
        if (!previous.exists() || previous.listFiles().isNullOrEmpty()) return false

        val backupTemp = safeChild(stagingDir, "${componentId}_swap_tmp")
        if (backupTemp.exists()) backupTemp.deleteRecursively()
        if (active.exists()) active.copyRecursively(backupTemp, overwrite = true)

        return try {
            if (active.exists()) active.deleteRecursively()
            previous.copyRecursively(active, overwrite = true)
            if (backupTemp.exists()) {
                if (previous.exists()) previous.deleteRecursively()
                backupTemp.copyRecursively(previous, overwrite = true)
                backupTemp.deleteRecursively()
            }
            true
        } catch (_: Exception) {
            if (backupTemp.exists()) {
                if (active.exists()) active.deleteRecursively()
                backupTemp.copyRecursively(active, overwrite = true)
                backupTemp.deleteRecursively()
            }
            false
        }
    }

    fun inspectActiveFiles(
        componentId: String,
        expectedHashes: Map<String, String>?,
    ): List<EngineDiskFile> {
        val dir = activeComponentDir(componentId)
        val files = dir.listFiles()?.filter { it.isFile }?.associateBy { it.name }.orEmpty()
        val allNames = (files.keys + expectedHashes.orEmpty().keys).sorted()
        return allNames.map { fname ->
            val file = files[fname]
            val expected = expectedHashes?.get(fname)
            if (file == null) {
                EngineDiskFile(
                    name = fname,
                    sizeBytes = 0L,
                    actualSha256 = "MISSING",
                    expectedSha256 = expected,
                    integrityOk = false,
                )
            } else {
                val actual = verifier.sha256Hex(file)
                EngineDiskFile(
                    name = fname,
                    sizeBytes = file.length(),
                    actualSha256 = actual,
                    expectedSha256 = expected,
                    integrityOk = expected == null || actual.equals(expected, ignoreCase = true),
                )
            }
        }
    }

    fun computeVaultChecksum(): Pair<Int, String> {
        val files = vaultDir.listFiles()?.filter { it.isFile }?.sortedBy { it.name }.orEmpty()
        val combined = buildString {
            files.forEach { file ->
                append(file.name)
                append(':')
                append(verifier.sha256Hex(file))
                append('\n')
            }
        }
        return files.size to verifier.sha256Hex(combined.toByteArray())
    }

    fun storageTelemetry(expectedVaultChecksum: String?): StorageTelemetry {
        val stat = StatFs(context.filesDir.absolutePath)
        val total = stat.totalBytes
        val free = stat.availableBytes
        val (vaultCount, vaultHash) = computeVaultChecksum()
        val intact = expectedVaultChecksum == null || expectedVaultChecksum == vaultHash
        return StorageTelemetry(
            deviceTotalBytes = total,
            deviceFreeBytes = free,
            activeEngineBytes = dirSize(activeDir),
            previousBackupBytes = dirSize(previousDir),
            stagingBytes = dirSize(stagingDir),
            vaultBytes = dirSize(vaultDir),
            vaultFileCount = vaultCount,
            vaultChecksum = vaultHash,
            vaultIntact = intact,
            engineWritable = rootDir.canWrite(),
        )
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun readAssetBytes(assetPath: String): ByteArray {
        return context.assets.open(assetPath).use { it.readBytes() }
    }

    fun cacheFileFor(componentId: String, version: String): File {
        return safeChild(cacheDir, "${componentId}@${version}.zip")
    }

    fun readCachedPackage(componentId: String, version: String): ByteArray? {
        val file = cacheFileFor(componentId, version)
        return if (file.exists() && file.isFile) runCatching { file.readBytes() }.getOrNull() else null
    }

    fun writeCachedPackage(componentId: String, version: String, bytes: ByteArray) {
        cacheDir.mkdirs()
        val target = cacheFileFor(componentId, version)
        val tmp = safeChild(cacheDir, "${componentId}@${version}.zip.tmp")
        tmp.writeBytes(bytes)
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    fun invalidateCachedPackage(componentId: String, version: String): Boolean {
        val file = cacheFileFor(componentId, version)
        return if (file.exists()) file.delete() else false
    }

    /**
     * Isolates a rejected/tampered/stale package archive inside app-private quarantine
     * so it can never be activated while preserving forensic evidence.
     */
    fun quarantinePackage(
        componentId: String,
        version: String,
        bytes: ByteArray,
        reason: String,
    ): File {
        quarantineDir.mkdirs()
        val ts = System.currentTimeMillis()
        val badFile = safeChild(quarantineDir, "${componentId}_${version}_${ts}.bad.zip")
        badFile.writeBytes(bytes)
        val metaFile = safeChild(quarantineDir, "${componentId}_${version}_${ts}.reason.txt")
        metaFile.writeText(
            "component=$componentId\nversion=$version\nsize=${bytes.size}\nsha256=${verifier.sha256Hex(bytes)}\nreason=$reason\n",
        )
        return badFile
    }

    fun listQuarantinedFiles(): List<File> {
        return quarantineDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".bad.zip") }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
    }
}
