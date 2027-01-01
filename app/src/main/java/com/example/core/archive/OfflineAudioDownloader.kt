package com.example.core.archive

import android.content.Context
import android.os.StatFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

data class OfflineDownloadOutcome(
    val file: File,
    val sizeBytes: Long,
    val sha256Hex: String,
)

/**
 * Downloads public archived audio files into private app storage:
 *   context.filesDir/mediax_audio/<channelId>/<videoId>.m4a
 * Supports Range resume on interrupted downloads, disk-space validation, and SHA-256 checks.
 */
class OfflineAudioDownloader(
    private val context: Context,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build(),
) {
    val rootDir: File = File(context.applicationContext.filesDir, "mediax_audio").apply { mkdirs() }

    fun targetFileFor(channelId: String, videoId: String, ext: String = "m4a"): File {
        val safeChannel = YouTubeMetadataHelper.sanitizeRelativePathSegment(channelId)
        val safeVideo = YouTubeMetadataHelper.sanitizeRelativePathSegment(videoId)
        val safeExt = ext.lowercase().replace(Regex("[^a-z0-9]"), "").ifBlank { "m4a" }
        val channelDir = File(rootDir, safeChannel).apply { mkdirs() }
        val file = File(channelDir, "$safeVideo.$safeExt")
        val rootCanon = rootDir.canonicalPath
        val fileCanon = file.canonicalPath
        require(fileCanon.startsWith(rootCanon + File.separator)) {
            "Unsafe offline audio path blocked."
        }
        return file
    }

    fun offlineStorageBytes(): Long =
        rootDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    suspend fun download(
        channelId: String,
        videoId: String,
        audioUrl: String,
        expectedSizeBytes: Long,
        expectedSha256: String?,
        ext: String = "m4a",
        onProgress: (bytesDownloaded: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): Result<OfflineDownloadOutcome> = withContext(Dispatchers.IO) {
        runCatching {
            val uri = URI(audioUrl.trim())
            require(uri.scheme.equals("https", ignoreCase = true)) {
                "Only HTTPS audio URLs are permitted for offline download."
            }
            val finalFile = targetFileFor(channelId, videoId, ext)
            if (finalFile.exists() && finalFile.length() > 0L) {
                val existingHash = ArchiveAudioProcessor.computeSha256Hex(finalFile)
                if (expectedSha256.isNullOrBlank() || existingHash.equals(expectedSha256, ignoreCase = true)) {
                    onProgress(finalFile.length(), finalFile.length())
                    return@runCatching OfflineDownloadOutcome(finalFile, finalFile.length(), existingHash)
                }
            }

            val freeBytes = runCatching { StatFs(rootDir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
            val needed = (expectedSizeBytes.coerceAtLeast(1024L * 1024L)) + 8L * 1024L * 1024L
            require(freeBytes >= needed) {
                "Insufficient storage (${freeBytes / (1024 * 1024)} MB free)."
            }

            val partFile = File(finalFile.parentFile, "${finalFile.name}.part")
            val existingOffset = if (partFile.exists()) partFile.length() else 0L

            val reqBuilder = Request.Builder().url(audioUrl.trim()).get()
            if (existingOffset > 0L) {
                reqBuilder.addHeader("Range", "bytes=$existingOffset-")
            }

            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful && resp.code != 206) {
                    throw IllegalStateException("Remote audio returned HTTP ${resp.code}.")
                }
                val body = resp.body ?: throw IllegalStateException("Empty response body for audio download.")
                val append = resp.code == 206 && existingOffset > 0L
                val totalBytes = when {
                    append -> {
                        val cr = resp.header("Content-Range")
                        cr?.substringAfter('/')?.toLongOrNull() ?: (existingOffset + body.contentLength().coerceAtLeast(0L))
                    }
                    body.contentLength() > 0L -> body.contentLength()
                    else -> expectedSizeBytes.coerceAtLeast(0L)
                }

                var written = if (append) existingOffset else 0L
                body.byteStream().use { input ->
                    val buf = ByteArray(16 * 1024)
                    if (append) {
                        RandomAccessFile(partFile, "rw").use { raf ->
                            raf.seek(existingOffset)
                            while (true) {
                                coroutineContext.ensureActive()
                                val n = input.read(buf)
                                if (n <= 0) break
                                raf.write(buf, 0, n)
                                written += n
                                onProgress(written, totalBytes)
                            }
                        }
                    } else {
                        FileOutputStream(partFile, false).use { out ->
                            while (true) {
                                coroutineContext.ensureActive()
                                val n = input.read(buf)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                                written += n
                                onProgress(written, totalBytes)
                            }
                        }
                    }
                }
            }

            if (!partFile.exists() || partFile.length() <= 0L) {
                throw IllegalStateException("Downloaded audio file is empty.")
            }

            val actualHash = ArchiveAudioProcessor.computeSha256Hex(partFile)
            if (!expectedSha256.isNullOrBlank() && !actualHash.equals(expectedSha256, ignoreCase = true)) {
                partFile.delete()
                throw IllegalStateException("Downloaded audio integrity check failed (SHA-256 mismatch).")
            }

            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }

            OfflineDownloadOutcome(
                file = finalFile,
                sizeBytes = finalFile.length(),
                sha256Hex = actualHash,
            )
        }
    }

    fun deleteOfflineFile(localFilePath: String): Boolean {
        return runCatching {
            val f = File(localFilePath)
            val rootCanon = rootDir.canonicalPath
            if (f.canonicalPath.startsWith(rootCanon + File.separator) && f.exists()) {
                f.delete()
            } else {
                false
            }
        }.getOrDefault(false)
    }
}
