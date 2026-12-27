package com.example.core.engine

import android.os.StatFs
import com.example.core.manifest.UpstreamEngineSources
import com.example.core.security.CryptoVerifier
import com.example.core.security.TrustedKeyPin
import com.example.core.storage.EngineFileStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URI
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class EngineDownloadProgress(
    val engineId: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
    val stage: String,
)

sealed interface EngineInstallOutcome {
    data class Installed(
        val engineId: String,
        val version: String,
        val installPath: String,
        val sha256: String,
        val sizeBytes: Long,
    ) : EngineInstallOutcome

    data class Failed(
        val engineId: String,
        val reason: String,
        val rolledBack: Boolean = false,
    ) : EngineInstallOutcome
}

/**
 * Centralized secure downloader and installer for external MediaX pure-Python engine packages.
 * - Enforces HTTPS + official allowlisted hosts on initial request and every redirect
 * - Supports HTTP Range resumable downloads
 * - Exponential backoff retry for transient network failures
 * - Prevents duplicate concurrent downloads per engine
 * - Verifies exact size, SHA-256, optional pinned ECDSA P-256 signature, and ABI compatibility
 * - Safe ZIP/wheel extraction with path-traversal protection and Play DCL extension blocking
 * - Atomic staging -> active swap preserving previous working version for rollback
 */
class EngineDownloadManager(
    private val fileStore: EngineFileStore,
    private val verifier: CryptoVerifier,
    private val httpClient: OkHttpClient = defaultClient(),
    private val allowedHostsOverride: Set<String>? = null,
    private val allowHttpForLocalTest: Boolean = false,
) {
    private val engineLocks = ConcurrentHashMap<String, Mutex>()

    private fun lockFor(engineId: String): Mutex =
        engineLocks.getOrPut(engineId) { Mutex() }

    private fun validateUrl(rawUrl: String): String {
        val uri = runCatching { URI(rawUrl) }.getOrNull()
            ?: throw SecurityException("Malformed download URL: $rawUrl")
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (!allowHttpForLocalTest && scheme != "https") {
            throw SecurityException("Insecure non-HTTPS download URL rejected: $rawUrl")
        }
        val host = uri.host?.lowercase(Locale.ROOT)
            ?: throw SecurityException("Missing host in download URL: $rawUrl")
        val allowed = allowedHostsOverride ?: UpstreamEngineSources.allowedHosts
        if (host !in allowed) {
            throw SecurityException("Untrusted download host rejected: $host")
        }
        return rawUrl
    }

    suspend fun downloadAndInstall(
        asset: DiscoveredReleaseAsset,
        expectedSignatureBase64: String? = null,
        healthCheck: ((File) -> Pair<Boolean, String>)? = null,
        onProgress: (EngineDownloadProgress) -> Unit = {},
    ): EngineInstallOutcome = withContext(Dispatchers.IO) {
        val mutex = lockFor(asset.engineId)
        if (!mutex.tryLock()) {
            return@withContext EngineInstallOutcome.Failed(
                engineId = asset.engineId,
                reason = "Download already in progress for ${asset.engineId}.",
            )
        }
        try {
            if (!asset.isCompatibleWithAndroid) {
                val msg = asset.incompatibilityReason ?: "Incompatible Android asset (${asset.abi})."
                fileStore.appendEngineLog("REJECT ${asset.engineId}@${asset.version}: $msg")
                return@withContext EngineInstallOutcome.Failed(asset.engineId, msg)
            }
            if (!verifier.isAbiCompatible(asset.abi)) {
                val msg = "ABI '${asset.abi}' is incompatible with this device."
                fileStore.appendEngineLog("REJECT ${asset.engineId}@${asset.version}: $msg")
                return@withContext EngineInstallOutcome.Failed(asset.engineId, msg)
            }

            // Free space check (require 3x asset size or at least 24 MB headroom)
            val freeBytes = runCatching { StatFs(fileStore.mediaxRootDir.absolutePath).availableBytes }
                .getOrDefault(Long.MAX_VALUE)
            val minNeeded = (asset.sizeBytes.coerceAtLeast(1_000_000L) * 3L).coerceAtLeast(24L * 1024L * 1024L)
            if (freeBytes < minNeeded) {
                val msg = "Insufficient storage space (${freeBytes / (1024 * 1024)} MB free; need ${minNeeded / (1024 * 1024)} MB)."
                fileStore.appendEngineLog("LOW_STORAGE ${asset.engineId}: $msg")
                return@withContext EngineInstallOutcome.Failed(asset.engineId, msg)
            }

            val ext = asset.filename.substringAfterLast('.', "whl")
            val finalPkg = fileStore.externalPackageFile(asset.engineId, asset.version, ext)
            val partialPkg = File(fileStore.externalCacheDir, "${finalPkg.name}.part")

            // Download with resumable Range + exponential backoff + manual safe redirects
            val dlOk = downloadWithRetry(
                engineId = asset.engineId,
                initialUrl = asset.downloadUrl,
                expectedSizeBytes = asset.sizeBytes,
                targetPartFile = partialPkg,
                onProgress = onProgress,
            )
            if (dlOk != null) {
                fileStore.appendEngineLog("DL_FAIL ${asset.engineId}@${asset.version}: $dlOk")
                return@withContext EngineInstallOutcome.Failed(asset.engineId, dlOk)
            }

            onProgress(
                EngineDownloadProgress(
                    engineId = asset.engineId,
                    downloadedBytes = partialPkg.length(),
                    totalBytes = asset.sizeBytes.coerceAtLeast(partialPkg.length()),
                    speedBytesPerSec = 0L,
                    stage = "Verifying integrity & signature…",
                ),
            )

            // Verify exact size when upstream metadata supplied one
            if (asset.sizeBytes > 0L && partialPkg.length() != asset.sizeBytes) {
                val msg = "Size mismatch (expected ${asset.sizeBytes} bytes, got ${partialPkg.length()} bytes)."
                partialPkg.delete()
                fileStore.appendEngineLog("VERIFY_FAIL ${asset.engineId}@${asset.version}: $msg")
                return@withContext EngineInstallOutcome.Failed(asset.engineId, msg)
            }

            // Verify SHA-256 against official upstream digest (mandatory)
            val expectedSha = asset.sha256?.trim().orEmpty()
            if (expectedSha.length != 64) {
                partialPkg.delete()
                val msg = "Missing SHA-256 digest from official upstream metadata; refusing unverified package."
                fileStore.appendEngineLog("VERIFY_FAIL ${asset.engineId}@${asset.version}: $msg")
                return@withContext EngineInstallOutcome.Failed(asset.engineId, msg)
            }
            val actualSha = verifier.sha256Hex(partialPkg)
            if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                partialPkg.delete()
                val msg = "SHA-256 mismatch (expected ${expectedSha.take(12)}…, actual ${actualSha.take(12)}…)."
                fileStore.appendEngineLog("VERIFY_FAIL ${asset.engineId}@${asset.version}: $msg")
                return@withContext EngineInstallOutcome.Failed(asset.engineId, msg)
            }

            // Verify pinned ECDSA P-256 signature when provided (MediaX-signed release metadata)
            if (!expectedSignatureBase64.isNullOrBlank()) {
                val sigOk = verifier.verifyEcdsaSignature(partialPkg.readBytes(), expectedSignatureBase64)
                if (!sigOk) {
                    partialPkg.delete()
                    val msg = "ECDSA P-256 signature verification failed against pinned key ${TrustedKeyPin.KEY_ID}."
                    fileStore.appendEngineLog("SIG_FAIL ${asset.engineId}@${asset.version}: $msg")
                    return@withContext EngineInstallOutcome.Failed(asset.engineId, msg)
                }
            }

            // Move verified archive into packages/
            if (finalPkg.exists()) finalPkg.delete()
            if (!partialPkg.renameTo(finalPkg)) {
                partialPkg.copyTo(finalPkg, overwrite = true)
                partialPkg.delete()
            }

            onProgress(
                EngineDownloadProgress(
                    engineId = asset.engineId,
                    downloadedBytes = finalPkg.length(),
                    totalBytes = finalPkg.length(),
                    speedBytesPerSec = 0L,
                    stage = "Extracting safely to staging…",
                ),
            )

            // Safe extraction into temporary staging (blocks path traversal, zip bombs, and DCL executables)
            val stagedDir = try {
                fileStore.extractVerifiedWheelToStaging(
                    engineId = asset.engineId,
                    archiveFile = finalPkg,
                    blockedExtensions = TrustedKeyPin.BLOCKED_EXECUTABLE_EXTENSIONS,
                )
            } catch (e: Exception) {
                finalPkg.delete()
                val msg = e.message ?: "Unsafe archive extraction aborted."
                fileStore.appendEngineLog("EXTRACT_FAIL ${asset.engineId}@${asset.version}: $msg")
                return@withContext EngineInstallOutcome.Failed(asset.engineId, msg)
            }

            // Optional health check on staging BEFORE swapping over the active working engine
            if (healthCheck != null) {
                val (ok, detail) = healthCheck(stagedDir)
                if (!ok) {
                    stagedDir.deleteRecursively()
                    val msg = "Staged health check failed: $detail"
                    fileStore.appendEngineLog("HEALTH_FAIL ${asset.engineId}@${asset.version}: $msg")
                    return@withContext EngineInstallOutcome.Failed(asset.engineId, msg)
                }
            }

            // Atomic promote while preserving previous working version in backups/
            fileStore.promoteExternalEngineAtomic(asset.engineId, asset.version)
            val activeDir = fileStore.externalEngineActiveDir(asset.engineId)
            fileStore.appendEngineLog(
                "INSTALLED ${asset.engineId}@${asset.version} (${finalPkg.length()} bytes, sha256=${actualSha.take(12)})",
            )

            EngineInstallOutcome.Installed(
                engineId = asset.engineId,
                version = asset.version,
                installPath = activeDir.absolutePath,
                sha256 = actualSha,
                sizeBytes = finalPkg.length(),
            )
        } catch (e: Exception) {
            val msg = e.message ?: "Unexpected installation failure."
            fileStore.appendEngineLog("ERROR ${asset.engineId}@${asset.version}: $msg")
            EngineInstallOutcome.Failed(asset.engineId, msg)
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun downloadWithRetry(
        engineId: String,
        initialUrl: String,
        expectedSizeBytes: Long,
        targetPartFile: File,
        onProgress: (EngineDownloadProgress) -> Unit,
    ): String? {
        var lastError: String? = null
        val maxAttempts = 3
        for (attempt in 1..maxAttempts) {
            try {
                executeResumableDownload(engineId, initialUrl, expectedSizeBytes, targetPartFile, onProgress)
                return null
            } catch (se: SecurityException) {
                return se.message ?: "Security policy rejected download."
            } catch (e: IOException) {
                lastError = "${e.javaClass.simpleName}: ${e.message ?: "Network error"}"
                if (attempt < maxAttempts) {
                    delay(500L * (1L shl (attempt - 1)))
                }
            } catch (e: Exception) {
                return e.message ?: "Download failed."
            }
        }
        return "Download failed after $maxAttempts attempts ($lastError)"
    }

    private fun executeResumableDownload(
        engineId: String,
        initialUrl: String,
        expectedSizeBytes: Long,
        partFile: File,
        onProgress: (EngineDownloadProgress) -> Unit,
    ) {
        var currentUrl = validateUrl(initialUrl)
        var redirectsLeft = 5
        var existingOffset = if (partFile.exists()) partFile.length() else 0L
        if (expectedSizeBytes > 0L && existingOffset > expectedSizeBytes) {
            partFile.delete()
            existingOffset = 0L
        }

        while (true) {
            val reqBuilder = Request.Builder()
                .url(currentUrl)
                .header("User-Agent", "MediaX-Android/1.0 (+https://github.com/gamingmanojit14-lab/Media-x-pro)")
            if (existingOffset > 0L) {
                reqBuilder.header("Range", "bytes=$existingOffset-")
            }

            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.isRedirect) {
                    if (redirectsLeft-- <= 0) throw IOException("Too many redirects")
                    val loc = resp.header("Location") ?: throw IOException("Redirect without Location header")
                    val resolved = URI(currentUrl).resolve(loc).toString()
                    currentUrl = validateUrl(resolved)
                    return@use
                }
                if (resp.code == 416 && expectedSizeBytes > 0L && existingOffset == expectedSizeBytes) {
                    return
                }
                if (resp.code != 200 && resp.code != 206) {
                    throw IllegalStateException("Server returned HTTP ${resp.code}")
                }
                val body = resp.body ?: throw IOException("Empty response body")
                val appendMode = resp.code == 206 && existingOffset > 0L
                if (!appendMode) existingOffset = 0L
                val totalBytes = when {
                    expectedSizeBytes > 0L -> expectedSizeBytes
                    body.contentLength() > 0L -> existingOffset + body.contentLength()
                    else -> 0L
                }

                partFile.parentFile?.mkdirs()
                val startMs = System.currentTimeMillis()
                var downloaded = existingOffset
                var sessionBytes = 0L
                var lastTickMs = 0L

                body.byteStream().use { input ->
                    FileOutputStream(partFile, appendMode).use { output ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            output.write(buf, 0, r)
                            downloaded += r
                            sessionBytes += r
                            val now = System.currentTimeMillis()
                            if (now - lastTickMs >= 150L) {
                                val elapsedSec = ((now - startMs).coerceAtLeast(1L)) / 1000.0
                                onProgress(
                                    EngineDownloadProgress(
                                        engineId = engineId,
                                        downloadedBytes = downloaded,
                                        totalBytes = totalBytes,
                                        speedBytesPerSec = (sessionBytes / elapsedSec).toLong(),
                                        stage = if (appendMode) "Resuming download…" else "Downloading…",
                                    ),
                                )
                                lastTickMs = now
                            }
                        }
                    }
                }
                onProgress(
                    EngineDownloadProgress(
                        engineId = engineId,
                        downloadedBytes = downloaded,
                        totalBytes = totalBytes.coerceAtLeast(downloaded),
                        speedBytesPerSec = 0L,
                        stage = "Download complete",
                    ),
                )
                return
            }
        }
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.COMPATIBLE_TLS))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            // Manual redirect validation enforces HTTPS + allowlisted hosts on every hop.
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }
}
