package com.koodoreader.reader.font

import android.annotation.TargetApi
import android.content.Context
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.os.Build
import android.util.LruCache
import com.koodoreader.engine.font.RareFontSlice
import com.koodoreader.reader.shell.FontManager
import java.io.File

/**
 * Builds a single [Typeface] whose font fallback chain is:
 *
 *     [user's primary font] -> [installed rare-font slices...] -> [system generic chain]
 *
 * Contract (API 29+):
 *  - Every slice font file gets its own independent `android.graphics.fonts.FontFamily`
 *    (one `Font` per `FontFamily`), then `Typeface.CustomFallbackBuilder` chains them
 *    via `addCustomFallback`. Never put different fonts into one `FontFamily`.
 *  - `setSystemFallback(genericRole)` keeps the system fallback chain after slices so
 *    glyphs outside pack coverage still fall back to ROM fonts.
 *  - Limited to `CustomFallbackBuilder.getMaxCustomFallbackCount()` (usually 64) custom
 *    families; callers pass slices pre-sorted by chapter relevance.
 *
 * Below API 29 `CustomFallbackBuilder` does not exist: [build] returns [primaryTypeface]
 * unchanged (P0's cluster-safe measure/draw already keeps glyphs atomic on every API).
 */
object RareFontTypefaceChain {

    private val chainCache = object : LruCache<String, Typeface>(10) {}

    fun build(
        context: Context,
        primaryTypeface: Typeface?,
        fontKey: String?,
        genericRole: String = "serif",
        activeSlices: List<RareFontSlice>,
        sliceFileProvider: (RareFontSlice) -> File,
    ): Typeface? {
        if (activeSlices.isEmpty()) return primaryTypeface
        if (Build.VERSION.SDK_INT < 29) return primaryTypeface
        return Api29Impl.build(context, primaryTypeface, fontKey, genericRole, activeSlices, sliceFileProvider)
    }

    fun clearCache() {
        chainCache.evictAll()
    }

    /** Locates a readable CJK system font file for generic base when user uses generic default font. */
    private fun findSystemFontFile(genericRole: String): File? {
        val dirs = listOf(File("/system/fonts"), File("/system/product/fonts"), File("/system/vendor/fonts"))
        val candidates = ArrayList<File>()
        for (d in dirs) {
            val list = d.listFiles()?.filter { it.isFile && (it.name.endsWith(".ttf") || it.name.endsWith(".ttc") || it.name.endsWith(".otf")) }
            if (list != null) candidates.addAll(list)
        }
        if (candidates.isEmpty()) return null
        val role = genericRole.lowercase()
        fun score(f: File): Int {
            val n = f.name.lowercase()
            var s = 0
            if (role == "serif") {
                if ("serifcjk" in n || "notoserifcjk" in n || "sourceserif" in n) s += 50
                else if ("serif" in n) s += 30
                if ("cjk" in n || "droidsansfallback" in n) s += 20
            } else if (role == "monospace") {
                if ("mono" in n) s += 50
            } else {
                if ("sanscjk" in n || "notosanscjk" in n) s += 50
                else if ("sans" in n) s += 25
                if ("cjk" in n || "droidsansfallback" in n) s += 20
            }
            if ("bold" in n || "italic" in n || "light" in n || "thin" in n || "medium" in n || "black" in n) s -= 15
            return s
        }
        return candidates.filter { score(it) >= 20 }.maxByOrNull { score(it) } ?: candidates.firstOrNull()
    }

    @TargetApi(29)
    private object Api29Impl {
        fun build(
            context: Context,
            primaryTypeface: Typeface?,
            fontKey: String?,
            genericRole: String,
            activeSlices: List<RareFontSlice>,
            sliceFileProvider: (RareFontSlice) -> File,
        ): Typeface? {
            val generic = when (genericRole.lowercase()) {
                "sans-serif", "sans_serif", "sans" -> "sans-serif"
                "monospace" -> "monospace"
                else -> "serif"
            }
            val primaryFile: File? = FontManager.fontFileFor(context, fontKey)
                ?: findSystemFontFile(generic)

            val maxCustom = runCatching {
                Typeface.CustomFallbackBuilder.getMaxCustomFallbackCount()
            }.getOrDefault(64).coerceIn(1, 64)

            val usableSlices = activeSlices.mapNotNull { s ->
                val f = sliceFileProvider(s)
                if (f.isFile && f.length() > 0L) s to f else null
            }.take(maxCustom)
            if (usableSlices.isEmpty()) return primaryTypeface

            val sig = StringBuilder()
                .append(primaryFile?.absolutePath ?: "null-primary")
                .append('|').append(primaryTypeface?.hashCode() ?: 0)
                .append('|').append(generic)
            for ((s, f) in usableSlices) {
                sig.append('|').append(s.id).append(':').append(f.length()).append(':').append(f.lastModified())
            }
            chainCache.get(sig.toString())?.let { return it }

            val built: Typeface? = runCatching {
                if (primaryFile == null) null else {
                    val baseFont: Font = Font.Builder(primaryFile).build()
                    val baseFamily = FontFamily.Builder(baseFont).build()
                    val builder = Typeface.CustomFallbackBuilder(baseFamily)
                    for ((_, f) in usableSlices) {
                        val font = Font.Builder(f).setWeight(400).build()
                        // One FontFamily per font file — required for cross-font fallback.
                        val fam = FontFamily.Builder(font).build()
                        builder.addCustomFallback(fam)
                    }
                    builder.setSystemFallback(generic).build()
                }
            }.getOrNull()

            if (built != null) {
                chainCache.put(sig.toString(), built)
                return built
            }
            return primaryTypeface
        }
    }
}
