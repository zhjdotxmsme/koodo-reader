package com.koodoreader.reader.shell

import android.graphics.Paint
import android.graphics.Typeface
import android.util.LruCache

/**
 * Per-character typeface resolution for mixed-script text (a Latin custom font
 * plus a CJK system fallback, or an embedded book font missing Han glyphs).
 *
 * Measurement and drawing MUST go through the same resolver: the pagination
 * engine measures character by character, so if the measurer picked a
 * fallback but the renderer drew with the primary font (or vice versa), line
 * widths and glyph positions would disagree and tap-to-select would drift.
 */
interface FontFallbackResolver {
    /** The typeface to use for [text] as a whole (first missing glyph wins). */
    fun resolve(text: CharSequence, primary: Typeface?): Typeface

    /** The typeface to use for one character. */
    fun resolveChar(ch: Char, primary: Typeface?): Typeface
}

/**
 * Probes glyph coverage with [Paint.hasGlyph] and falls back to the platform's
 * default sans family, which on Android includes Noto Sans CJK for Han/Kana.
 *
 * Coverage is cached per (primary typeface, character): the probe is a native
 * call and a chapter probes the same few hundred characters thousands of times
 * during pagination.
 */
class SystemFallbackResolver(
    private val fallback: Typeface = Typeface.create("sans-serif", Typeface.NORMAL),
) : FontFallbackResolver {

    private val probe = Paint(Paint.ANTI_ALIAS_FLAG)
    private val coverage = LruCache<Long, Boolean>(4096)

    override fun resolve(text: CharSequence, primary: Typeface?): Typeface {
        if (primary == null) return fallback
        for (i in text.indices) {
            if (resolveChar(text[i], primary) !== primary) return resolveChar(text[i], primary)
        }
        return primary
    }

    override fun resolveChar(ch: Char, primary: Typeface?): Typeface {
        if (primary == null) return fallback
        val key = (primary.hashCode().toLong() shl 32) or ch.code.toLong()
        val covered = coverage.get(key) ?: run {
            probe.typeface = primary
            val has = probe.hasGlyph(ch.toString())
            coverage.put(key, has)
            has
        }
        return if (covered) primary else fallback
    }
}
