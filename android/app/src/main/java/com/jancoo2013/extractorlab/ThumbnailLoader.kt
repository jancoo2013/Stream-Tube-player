// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal object ThumbnailLoader {
    private const val MAX_BYTES = 1024 * 1024
    private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private val slots = Semaphore(3)

    // Limit work per card, including fallbacks; no media stream or video
    // download is required. Successful frames are reused by video ID.
    suspend fun loadVideo(id: String, thumbnail: String?): Bitmap? {
        val key = "video:$id"
        if (NetworkPolicy.validId(id)) cache.get(key)?.let { return it }
        val result = withTimeoutOrNull(20_000L) {
            VideoThumbnailFallback.resolve(id, thumbnail) { candidate ->
                load(candidate.url, candidate.minimumWidth)
            }
        }
        if (result != null && NetworkPolicy.validId(id)) cache.put(key, result)
        return result
    }

    suspend fun load(url: String): Bitmap? = load(url, 1)

    private suspend fun load(url: String, minimumWidth: Int): Bitmap? = withContext(Dispatchers.IO) {
        if (!NetworkPolicy.thumbnailUrl(url)) return@withContext null
        // Separate keys for images subject to a minimum-size check.
        val key = if (minimumWidth > 1) "$url|$minimumWidth" else url
        cache.get(key)?.let { return@withContext it }
        slots.withPermit {
            cache.get(key)?.let { return@withPermit it }
            val image = try { fetch(url, minimumWidth) }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { null }
            if (image != null) cache.put(key, image)
            image
        }
    }

    private fun fetch(url: String, minimumWidth: Int): Bitmap? {
        val connection = URL(url).openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 5000
            connection.readTimeout = 5000
            connection.useCaches = false
            if (connection.responseCode != 200 || connection.contentLength > MAX_BYTES) return null
            if (connection.contentType?.startsWith("image/") != true) return null
            val output = java.io.ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buf = ByteArray(8192)
                val deadline = System.nanoTime() + 8_000_000_000L
                while (true) {
                    if (System.nanoTime() > deadline || Thread.currentThread().isInterrupted) return null
                    val n = input.read(buf)
                    if (n < 0) break
                    if (output.size() + n > MAX_BYTES) return null
                    output.write(buf, 0, n)
                }
            }
            val bytes = output.toByteArray()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth !in minimumWidth..4096 || bounds.outHeight !in 1..4096) return null
            var sample = 1
            while (bounds.outWidth / sample > 640 || bounds.outHeight / sample > 480) sample *= 2
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample })
        } finally { connection.disconnect() }
    }
}
