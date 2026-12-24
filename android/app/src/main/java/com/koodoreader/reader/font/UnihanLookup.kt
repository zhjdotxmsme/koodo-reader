package com.koodoreader.reader.font

import android.content.Context
import com.koodoreader.engine.font.UnihanCardInfo
import com.koodoreader.engine.font.UnihanCardModelBuilder
import com.koodoreader.engine.font.UnihanIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Offline Unihan lookup backed by `assets/font/unihan_kuh1.bin` (~1.2 MB raw, ~0.43 MB in APK).
 * Loaded lazily once into a single immutable in-memory [UnihanIndex] (~1.25 MB RAM).
 * Lookup performs a fixed-12-byte binary search in O(log N) and never touches network.
 */
object UnihanLookup {

    @Volatile private var cachedIndex: UnihanIndex? = null
    private val loadMutex = Mutex()

    suspend fun index(context: Context): UnihanIndex? = withContext(Dispatchers.IO) {
        cachedIndex?.let { return@withContext it }
        loadMutex.withLock {
            cachedIndex?.let { return@withLock it }
            val idx = runCatching {
                context.applicationContext.assets.open(ASSET_PATH).use { stream ->
                    UnihanIndex.fromByteArray(stream.readBytes())
                }
            }.getOrNull()
            cachedIndex = idx
            return@withLock idx
        }
    }

    /** Looks up pinyin/strokes/radical card for the first code point of [text] (cluster-safe). */
    suspend fun lookupCard(context: Context, text: String): UnihanCardInfo? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val cp = trimmed.codePointAt(0)
        val idx = index(context) ?: return null
        var entry = idx.lookup(cp)
        if (entry == null) {
            // Try NFC-folded standard code point as last resort for compatibility characters.
            val folded = java.text.Normalizer.normalize(String(Character.toChars(cp)), java.text.Normalizer.Form.NFC)
            if (folded.isNotEmpty()) entry = idx.lookup(folded.codePointAt(0))
        }
        return entry?.let { UnihanCardModelBuilder.buildWithFallback(it, idx) }
    }

    fun isCardCandidate(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        // Single CJK cluster (or <= 2 code points counting variation selector) is a character lookup.
        var count = 0
        var i = 0
        while (i < t.length) {
            val cp = t.codePointAt(i)
            if (cp !in 0xfe00..0xfe0f && cp !in 0xe0100..0xe01ef) count++
            i += Character.charCount(cp)
        }
        return count == 1
    }

    private const val ASSET_PATH = "font/unihan_kuh1.bin"
}
