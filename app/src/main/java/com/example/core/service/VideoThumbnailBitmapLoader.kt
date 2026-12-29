package com.example.core.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.ListeningExecutorService
import com.google.common.util.concurrent.MoreExecutors
import java.util.concurrent.Executors

/**
 * Loads artwork for Android's native lock-screen media control panel:
 * - For local video/audio files (`file://` / `content://`), extracts a scaled frame/cover
 *   via MediaMetadataRetriever so lock-screen cards show the real thumbnail instead of blank.
 * - For remote HTTP(S) URLs, delegates to Media3's [DataSourceBitmapLoader].
 */
@OptIn(UnstableApi::class)
class VideoThumbnailBitmapLoader(
    private val context: Context,
) : BitmapLoader {

    private val executor: ListeningExecutorService =
        MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor())

    private val delegate = DataSourceBitmapLoader(context)

    private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    override fun supportsMimeType(mimeType: String): Boolean = delegate.supportsMimeType(mimeType)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> =
        executor.submit<Bitmap> {
            BitmapFactory.decodeByteArray(data, 0, data.size)
                ?: error("Failed to decode artwork bytes")
        }

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme == "http" || scheme == "https") {
            return delegate.loadBitmap(uri)
        }
        val key = uri.toString()
        cache.get(key)?.let { cached ->
            if (!cached.isRecycled) {
                return com.google.common.util.concurrent.Futures.immediateFuture(cached)
            }
        }
        return executor.submit<Bitmap> {
            val bitmap = extractLocalArtworkOrFrame(uri)
                ?: throw IllegalStateException("No local artwork or frame available for $uri")
            cache.put(key, bitmap)
            bitmap
        }
    }

    private fun extractLocalArtworkOrFrame(uri: Uri): Bitmap? {
        // First try decoding directly in case it is an actual image file URI
        runCatching {
            val filePath = uri.path
            if (uri.scheme == "file" && filePath != null) {
                val lower = filePath.lowercase()
                if (lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") || lower.endsWith(".webp")) {
                    return BitmapFactory.decodeFile(filePath)
                }
            }
        }

        val retriever = MediaMetadataRetriever()
        return try {
            when (uri.scheme?.lowercase()) {
                "file" -> {
                    val path = uri.path ?: return null
                    retriever.setDataSource(path)
                }
                "content" -> {
                    retriever.setDataSource(context, uri)
                }
                else -> return null
            }

            // Embedded cover art (MP3/M4A/MKV) takes priority
            val embedded = retriever.embeddedPicture
            if (embedded != null && embedded.isNotEmpty()) {
                val decoded = decodeSampled(embedded, maxDim = 512)
                if (decoded != null) return decoded
            }

            // Otherwise extract a sharp representative video frame (~2s or first keyframe)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val targetUs = if (durationMs > 4_000L) {
                minOf(durationMs / 4L, 15_000L) * 1_000L
            } else {
                0L
            }
            val frame = retriever.getFrameAtTime(targetUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.frameAtTime
            frame?.let { scaleDown(it, maxDim = 512) }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun decodeSampled(bytes: ByteArray, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun scaleDown(src: Bitmap, maxDim: Int): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= maxDim && h <= maxDim) return src
        val ratio = maxDim.toFloat() / maxOf(w, h).toFloat()
        val nw = (w * ratio).toInt().coerceAtLeast(1)
        val nh = (h * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, nw, nh, true).also {
            if (it !== src) src.recycle()
        }
    }

    fun release() {
        executor.shutdownNow()
        cache.evictAll()
    }
}
