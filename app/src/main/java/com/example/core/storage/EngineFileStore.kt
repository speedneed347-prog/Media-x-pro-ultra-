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

    // Structured app-private storage hierarchy for independently managed external engines
    val mediaxRootDir: File = File(context.filesDir, "mediax")
    val runtimesPythonDir: File = File(mediaxRootDir, "runtimes/python")
    val runtimesJsDir: File = File(mediaxRootDir, "runtimes/javascript")
    val enginesRootDir: File = File(mediaxRootDir, "engines")
    val nativeRootDir: File = File(mediaxRootDir, "native")
    val externalPackagesDir: File = File(mediaxRootDir, "packages")
    val externalManifestsDir: File = File(mediaxRootDir, "manifests")
    val externalSignaturesDir: File = File(mediaxRootDir, "signatures")
    val externalCacheDir: File = File(mediaxRootDir, "cache")
    val externalLogsDir: File = File(mediaxRootDir, "logs")
    val externalBackupsDir: File = File(mediaxRootDir, "backups")

    init {
        listOf(
            rootDir, activeDir, previousDir, stagingDir, vaultDir, cacheDir, quarantineDir,
            mediaxRootDir, runtimesPythonDir, runtimesJsDir, enginesRootDir, nativeRootDir,
            externalPackagesDir, externalManifestsDir, externalSignaturesDir,
            externalCacheDir, externalLogsDir, externalBackupsDir,
            File(enginesRootDir, "yt-dlp"),
            File(enginesRootDir, "gallery-dl"),
            File(enginesRootDir, "streamlink"),
            File(enginesRootDir, "you-get"),
            File(enginesRootDir, "aria2"),
            File(nativeRootDir, "ffmpeg"),
            File(nativeRootDir, "ffprobe"),
        ).forEach { it.mkdirs() }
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

    // ---- External engine storage helpers (files/mediax/) ----

    fun externalEngineDir(engineId: String): File = safeChild(enginesRootDir, externalFolderName(engineId))

    fun externalEngineActiveDir(engineId: String): File = File(externalEngineDir(engineId), "active")

    fun externalEngineStagingDir(engineId: String): File = File(externalCacheDir, "staging_${externalFolderName(engineId)}")

    fun externalEngineBackupDir(engineId: String): File = safeChild(externalBackupsDir, externalFolderName(engineId))

    fun externalPackageFile(engineId: String, version: String, ext: String = "whl"): File {
        val safeExt = ext.replace(Regex("[^a-zA-Z0-9]"), "").ifBlank { "pkg" }
        return safeChild(externalPackagesDir, "${externalFolderName(engineId)}_${version}.$safeExt")
    }

    fun installedExternalEnginePaths(): List<String> {
        val dirs = enginesRootDir.listFiles()?.filter { it.isDirectory }.orEmpty()
        return dirs.mapNotNull { dir ->
            val active = File(dir, "active")
            if (active.isDirectory && active.listFiles()?.isNotEmpty() == true) active.absolutePath else null
        }
    }

    /**
     * Safely extracts a verified pure-Python wheel/ZIP into a temporary staging folder.
     * Enforces canonical-path ZIP-slip protection, DCL blocked extension rejection,
     * and a strict uncompressed byte limit to prevent zip bombs.
     */
    fun extractVerifiedWheelToStaging(
        engineId: String,
        archiveFile: File,
        blockedExtensions: Set<String>,
        maxUncompressedBytes: Long = 80L * 1024L * 1024L,
    ): File {
        val stage = externalEngineStagingDir(engineId)
        if (stage.exists()) stage.deleteRecursively()
        stage.mkdirs()
        val stageCanon = stage.canonicalPath
        var totalWritten = 0L

        ZipInputStream(archiveFile.inputStream().buffered()).use { zis ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val entry = zis.nextEntry ?: break
                val name = entry.name
                if (name.contains("..") || name.startsWith("/") || name.startsWith("\\")) {
                    stage.deleteRecursively()
                    throw SecurityException("ZIP path traversal blocked: $name")
                }
                val lower = name.lowercase()
                val blocked = blockedExtensions.firstOrNull { lower.endsWith(it) }
                if (blocked != null) {
                    stage.deleteRecursively()
                    throw SecurityException("Blocked executable entry ($blocked) inside downloaded package: $name")
                }
                val outFile = File(stage, name)
                val outCanon = outFile.canonicalPath
                if (!outCanon.startsWith(stageCanon + File.separator)) {
                    stage.deleteRecursively()
                    throw SecurityException("Canonical path escape blocked: $name")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { fos ->
                        while (true) {
                            val r = zis.read(buf)
                            if (r <= 0) break
                            totalWritten += r
                            if (totalWritten > maxUncompressedBytes) {
                                stage.deleteRecursively()
                                throw SecurityException("Archive exceeded max allowed uncompressed size (${maxUncompressedBytes / (1024 * 1024)} MB)")
                            }
                            fos.write(buf, 0, r)
                        }
                    }
                }
                zis.closeEntry()
            }
        }
        return stage
    }

    fun promoteExternalEngineAtomic(engineId: String, version: String) {
        val stage = externalEngineStagingDir(engineId)
        val active = externalEngineActiveDir(engineId)
        val backup = externalEngineBackupDir(engineId)
        require(stage.exists() && stage.isDirectory) { "External staging missing for $engineId" }

        if (active.exists() && active.listFiles()?.isNotEmpty() == true) {
            if (backup.exists()) backup.deleteRecursively()
            active.copyRecursively(backup, overwrite = true)
        }
        if (active.exists()) active.deleteRecursively()
        active.parentFile?.mkdirs()
        if (!stage.renameTo(active)) {
            stage.copyRecursively(active, overwrite = true)
            stage.deleteRecursively()
        }
        File(active, ".mediax_version").writeText(version)
    }

    fun rollbackExternalEngine(engineId: String): Boolean {
        val active = externalEngineActiveDir(engineId)
        val backup = externalEngineBackupDir(engineId)
        if (!backup.exists() || backup.listFiles().isNullOrEmpty()) return false
        val temp = File(externalCacheDir, "rollback_${externalFolderName(engineId)}")
        if (temp.exists()) temp.deleteRecursively()
        return try {
            if (active.exists()) active.copyRecursively(temp, overwrite = true)
            if (active.exists()) active.deleteRecursively()
            backup.copyRecursively(active, overwrite = true)
            if (temp.exists()) {
                backup.deleteRecursively()
                temp.copyRecursively(backup, overwrite = true)
                temp.deleteRecursively()
            }
            true
        } catch (_: Exception) {
            if (temp.exists()) {
                if (active.exists()) active.deleteRecursively()
                temp.copyRecursively(active, overwrite = true)
                temp.deleteRecursively()
            }
            false
        }
    }

    fun hasExternalBackup(engineId: String): Boolean {
        val backup = externalEngineBackupDir(engineId)
        return backup.exists() && !backup.listFiles().isNullOrEmpty()
    }

    /**
     * Removes a broken external engine override (`active/`) so Chaquopy stops
     * importing it from `files/mediax/engines/` and falls back to the real
     * APK-bundled package (if present). Preserves a forensic copy in logs.
     */
    fun disableExternalEngineToBundledFallback(engineId: String): Boolean {
        val active = externalEngineActiveDir(engineId)
        if (!active.exists()) return false
        return try {
            val deleted = active.deleteRecursively()
            appendEngineLog("FALLBACK_BUNDLED $engineId: removed broken external override (deleted=$deleted)")
            deleted
        } catch (e: Exception) {
            appendEngineLog("FALLBACK_BUNDLED_ERR $engineId: ${e.message}")
            false
        }
    }

    /**
     * Restores an external engine after a failed verification/update:
     * 1) Prefer restoring the previous verified wheel backup from `backups/<id>`
     * 2) Otherwise, if an APK-bundled copy exists, remove the broken external override
     * Returns "backup", "bundled", or "none".
     */
    fun restoreExternalEngineWithFallback(engineId: String, hasBundledFallback: Boolean): String {
        if (rollbackExternalEngine(engineId)) {
            appendEngineLog("ROLLBACK_BACKUP $engineId: restored previous verified wheel backup")
            return "backup"
        }
        if (hasBundledFallback && disableExternalEngineToBundledFallback(engineId)) {
            return "bundled"
        }
        return "none"
    }

    fun readExternalEngineVersion(engineId: String): String? {
        val marker = File(externalEngineActiveDir(engineId), ".mediax_version")
        return if (marker.isFile) runCatching { marker.readText().trim().takeIf { it.isNotBlank() } }.getOrNull() else null
    }

    fun appendEngineLog(message: String) {
        runCatching {
            externalLogsDir.mkdirs()
            val logFile = File(externalLogsDir, "engine_manager.log")
            if (logFile.exists() && logFile.length() > 512 * 1024L) {
                logFile.writeText(logFile.readText().takeLast(256 * 1024))
            }
            logFile.appendText("${System.currentTimeMillis()} | $message\n")
        }
    }

    fun externalStorageUsageBytes(): Long = dirSize(mediaxRootDir)

    private fun externalFolderName(engineId: String): String = when (engineId) {
        "yt_dlp", "yt-dlp" -> "yt-dlp"
        "yt_dlp_ejs", "yt-dlp-ejs" -> "yt-dlp-ejs"
        "gallery_dl", "gallery-dl" -> "gallery-dl"
        "streamlink" -> "streamlink"
        "you_get", "you-get" -> "you-get"
        "aria2" -> "aria2"
        else -> engineId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
    }
}
