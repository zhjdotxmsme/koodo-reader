package com.koodoreader.reader.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.koodoreader.core.importer.EpubChapterLoader
import com.koodoreader.core.importer.EpubResourceLoader
import com.koodoreader.engine.layout.LayoutLine
import com.koodoreader.engine.layout.reader.ChapterLoader

/** Cache key for [LayoutLine] inline images (matches legacy canvas reader). */
fun imageLineKey(line: LayoutLine): String =
    "${line.position.spineIndex}:${line.imageSrc}"

fun ChapterLoader.chapterHrefForSpine(spineIndex: Int): String {
    if (spineIndex < 1) return ""
    val epub = this as? EpubChapterLoader ?: return ""
    val order = spineIndex - 1
    return epub.epubSpine.chapters.getOrNull(order)?.href ?: ""
}

fun ChapterLoader.readInlineImage(baseHref: String, src: String): ByteArray? {
    if (baseHref.isBlank() || src.isBlank()) return null
    val srcClean = src.trim()
    if (srcClean.startsWith("data:")) {
        val base64 = srcClean.substringAfter("base64=", "").trim()
        return runCatching { java.util.Base64.getDecoder().decode(base64) }.getOrNull()
    }
    val resolved = EpubResourceLoader.resolve(baseHref, srcClean) ?: return null
    val epub = this as? EpubChapterLoader ?: return null
    return epub.epubSpine.readResource(resolved)
}

fun ChapterLoader.decodeInlineImage(line: LayoutLine): Bitmap? {
    val src = line.imageSrc?.takeIf { it.isNotBlank() } ?: return null
    val baseHref = chapterHrefForSpine(line.position.spineIndex)
    val bytes = readInlineImage(baseHref, src) ?: return null
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}

/**
 * Decoded-bitmap LRU (P1 perf): the same image used to be `decodeByteArray`d
 * on every page change — and again when the reader turned back. The cache is
 * process-global, so the key embeds the book identity (loader file path) on
 * top of [imageLineKey]'s spine+src: two books both containing
 * `1:images/cover.png` must never serve each other's bitmap.
 */
private const val IMAGE_CACHE_BYTES = 24 * 1024 * 1024

private val inlineImageCache = object : android.util.LruCache<String, Bitmap>(IMAGE_CACHE_BYTES) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount.coerceAtLeast(1)
}

private fun ChapterLoader.imageCacheScope(): String =
    (this as? EpubChapterLoader)?.epubSpine?.file?.absolutePath
        ?: "loader-${System.identityHashCode(this)}"

fun ChapterLoader.loadInlineImages(lines: List<LayoutLine>): Map<String, Bitmap?> {
    val scope = imageCacheScope()
    return lines.filter { it.imageSrc != null }
        .associate { line ->
            val key = "$scope:${imageLineKey(line)}"
            key to (inlineImageCache.get(key) ?: synchronized(inlineImageCache) {
                // Double-checked decode: two threads may miss the same key.
                inlineImageCache.get(key) ?: decodeInlineImage(line)?.also { bitmap ->
                    inlineImageCache.put(key, bitmap)
                }
            })
        }
}
