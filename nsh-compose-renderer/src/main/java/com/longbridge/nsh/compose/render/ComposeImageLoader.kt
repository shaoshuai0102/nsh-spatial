package com.longbridge.nsh.compose.render

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.longbridge.nsh.NshView
import com.longbridge.nsh.SpatialJniBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.roundToInt

/**
 * Asynchronous image & SVG loader backed by an in-memory [LruCache] and NSH's inline/SVG bridges.
 */
class ComposeImageLoader(
    private val nshViewProvider: () -> NshView?,
) {
    private data class CachedEntry(
        val bitmap: ImageBitmap,
        val sampledDown: Boolean,
    ) {
        val maxDimPx: Int get() = maxOf(bitmap.width, bitmap.height)
    }

    private val memoryCache = object : LruCache<String, CachedEntry>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: CachedEntry): Int =
            (value.bitmap.width * value.bitmap.height * 4).coerceAtLeast(1024)
    }

    fun getCached(uri: String, targetMaxPx: Int = 0): ImageBitmap? {
        val entry = memoryCache.get(uri) ?: return null
        if (isCacheEntrySufficient(entry, targetMaxPx)) {
            return entry.bitmap
        }
        return null
    }

    suspend fun load(uri: String, targetMaxPx: Int, density: Float): ImageBitmap? {
        memoryCache.get(uri)?.takeIf { isCacheEntrySufficient(it, targetMaxPx) }?.let { return it.bitmap }
        return withContext(Dispatchers.IO) {
            memoryCache.get(uri)?.takeIf { isCacheEntrySufficient(it, targetMaxPx) }?.let { return@withContext it.bitmap }
            val bytes = fetchBytes(uri) ?: return@withContext null
            val decoded = decodeBytes(uri, bytes, targetMaxPx, density) ?: return@withContext null
            val img = decoded.first.asImageBitmap()
            val entry = CachedEntry(bitmap = img, sampledDown = decoded.second)
            val existing = memoryCache.get(uri)
            if (existing == null || !entry.sampledDown || (existing.sampledDown && entry.maxDimPx >= existing.maxDimPx)) {
                memoryCache.put(uri, entry)
            }
            img
        }
    }

    private fun isCacheEntrySufficient(entry: CachedEntry, targetMaxPx: Int): Boolean {
        if (!entry.sampledDown || targetMaxPx <= 0) return true
        return entry.maxDimPx >= (targetMaxPx * 0.8f).roundToInt()
    }

    private fun fetchBytes(uri: String): ByteArray? {
        if (uri.startsWith("asset:/")) {
            nshViewProvider()?.let { view ->
                SpatialJniBridge.readAsset(view, uri)?.let { return it }
            }
            return null
        }
        if (uri.startsWith("data:") || uri.startsWith("blob:")) {
            nshViewProvider()?.let { view ->
                SpatialJniBridge.imageBytes(view, uri)?.let { return it }
            }
            if (uri.startsWith("data:") && uri.contains(";base64,")) {
                val b64 = uri.substringAfter(";base64,")
                return runCatching { android.util.Base64.decode(b64, android.util.Base64.DEFAULT) }.getOrNull()
            }
            return null
        }
        if (uri.startsWith("file://")) {
            val rawPath = uri.removePrefix("file://")
            val decoded = runCatching { android.net.Uri.parse(uri).path }.getOrNull()
            val file = File(decoded ?: rawPath)
            return if (file.isFile) runCatching { file.readBytes() }.getOrNull() else null
        }
        if (uri.startsWith("http://") || uri.startsWith("https://")) {
            return runCatching {
                val conn = (URL(uri).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8_000
                    readTimeout = 12_000
                    instanceFollowRedirects = true
                }
                try {
                    if (conn.responseCode in 200..299) {
                        conn.inputStream.use { it.readBytes() }
                    } else null
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
        }
        return null
    }

    private fun decodeBytes(uri: String, bytes: ByteArray, targetMaxPx: Int, density: Float): Pair<android.graphics.Bitmap, Boolean>? {
        val looksLikeSvg = uri.endsWith(".svg", ignoreCase = true) ||
            uri.startsWith("data:image/svg+xml") ||
            (bytes.size > 4 && String(bytes, 0, minOf(bytes.size, 64)).trimStart().let {
                it.startsWith("<svg") || it.startsWith("<?xml")
            })
        if (looksLikeSvg) {
            val sizeOut = IntArray(4)
            val intrinsicOut = FloatArray(2)
            val rgba = SpatialJniBridge.rasterizeSvg(bytes, targetMaxPx.coerceAtLeast(64), density, sizeOut, intrinsicOut)
            if (rgba != null && sizeOut[0] > 0 && sizeOut[1] > 0) {
                val bmp = android.graphics.Bitmap.createBitmap(
                    sizeOut[0],
                    sizeOut[1],
                    android.graphics.Bitmap.Config.ARGB_8888
                )
                bmp.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(rgba))
                return bmp to (targetMaxPx > 0)
            }
        }
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        var sample = 1
        if (targetMaxPx > 0 && opts.outWidth > 0 && opts.outHeight > 0) {
            val maxDim = maxOf(opts.outWidth, opts.outHeight)
            if (maxDim > targetMaxPx * 2) {
                sample = (maxDim.toFloat() / targetMaxPx).roundToInt().coerceAtLeast(1)
            }
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null
        return bmp to (sample > 1)
    }
}
