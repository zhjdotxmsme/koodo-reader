package com.koodoreader.reader.shell

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.withContext

/**
 * Shared, byte-bounded thumbnail cover cache used by [com.koodoreader.reader.shell.ui.ReedCover]
 * and [rememberCoverState].
 *
 * - Targets ~460 px long edge (sharp on 3x screens for ~110–132 dp covers, ~250 KB per
 *   ARGB_8888 bitmap instead of 4–6 MB), so a 32–64 MB cache holds a whole screen
 *   plus neighbours without LRU thrashing.
 * - Decodes on a 2-thread-limited dispatcher to avoid pile-ups of uninterruptible
 *   BitmapFactory/Base64 work during flings.
 * - Tracks negative lookups (books with no cover) to avoid repeated directory IO.
 * - Disk covers are re-checked against file lastModified so replacing a cover refreshes it.
 */
internal object CoverBitmapCache {

    private val maxCacheBytes = (Runtime.getRuntime().maxMemory() / 10L)
        .toInt()
        .coerceIn(32 * 1024 * 1024, 64 * 1024 * 1024)

    private data class Entry(val stamp: Long, val bitmap: Bitmap)

    private val bitmaps: LruCache<String, Entry> = object : LruCache<String, Entry>(maxCacheBytes) {
        override fun sizeOf(key: String, value: Entry): Int = value.bitmap.byteCount
    }

    fun put(key: String, stamp: Long, bitmap: Bitmap) {
        bitmaps.put(key, Entry(stamp, bitmap))
        negativeKeys.remove(key)
    }

    private val negativeKeys = LruCache<String, Boolean>(1024)

    /** Two-thread ceiling for uninterruptible image decoding. */
    val decodeDispatcher = Dispatchers.IO.limitedParallelism(2)

    fun peek(key: String): Bitmap? = bitmaps.get(key)?.bitmap

    suspend fun load(context: Context, bookKey: String, cover: String?, cacheKey: String): Bitmap? {
        // Fast synchronous path handled by caller via peek; do IO work here.
        val coverStore = CoverStore(context)
        val file = if (cover.isNullOrBlank()) coverStore.fileFor(bookKey) else null
        val fileStamp = file?.let { it.lastModified() * 31 + it.length() } ?: 0L

        bitmaps.get(cacheKey)?.let { entry ->
            if (entry.stamp == fileStamp) return entry.bitmap
        }
        if (file == null && cover.isNullOrBlank() && negativeKeys.get(cacheKey) == true) {
            return null
        }

        return withContext(decodeDispatcher) {
            val decoded = runCatching {
                if (!cover.isNullOrBlank()) {
                    val b64 = cover.substringAfter("base64,", "")
                    if (b64.isNotBlank()) {
                        val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                        decodeSampled(bytes)?.let { return@runCatching it }
                    }
                }
                if (file != null && file.isFile && file.length() > 0L) {
                    decodeSampled(file.readBytes())
                } else {
                    null
                }
            }.getOrNull()

            if (decoded != null) {
                bitmaps.put(cacheKey, Entry(fileStamp, decoded))
                negativeKeys.remove(cacheKey)
            } else {
                negativeKeys.put(cacheKey, true)
            }
            decoded
        }
    }

    private fun decodeSampled(bytes: ByteArray, targetLongEdge: Int = 460): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= targetLongEdge) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }
}
