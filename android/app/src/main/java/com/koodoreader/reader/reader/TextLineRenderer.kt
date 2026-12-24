package com.koodoreader.reader.reader

import android.graphics.Canvas
import android.graphics.Paint
import com.koodoreader.core.common.ClusterPrefixMath
import com.koodoreader.core.common.Utf16Clusters

/**
 * Draws a laid-out line with the SAME cluster metrics and `Paint` configuration
 * the pagination engine measured it with.
 *
 * Font fallback is delegated to Minikin's FontCollection inside `paint.typeface`
 * (whole shaping runs, surrogate pairs and base + variation selector sequences
 * intact). It never re-picks a typeface per UTF-16 `Char` — doing that was what
 * split Ext B+ ideographs into two U+FFFD glyphs.
 */
object TextLineRenderer {

    fun drawLine(
        canvas: Canvas,
        text: String,
        x: Float,
        baselineY: Float,
        paint: Paint,
        letterSpacingPx: Float = 0f,
        stretchPx: Float = 0f,
        wordGaps: Int = 0,
        ideographGaps: Int = 0,
        @Suppress("UNUSED_PARAMETER") fallback: com.koodoreader.reader.shell.FontFallbackResolver? = null,
    ) {
        if (text.isEmpty()) return
        if (letterSpacingPx == 0f && stretchPx == 0f) {
            canvas.drawText(text, x, baselineY, paint)
            return
        }

        val posAdv = ClusterAdvances.positionAdvances(paint, text)
        val prefix = ClusterPrefixMath.buildPrefix(posAdv, text, letterSpacingPx)
        val gapCount = when {
            wordGaps > 0 -> wordGaps
            ideographGaps > 0 -> ideographGaps
            else -> 0
        }
        val perGapStretch = if (gapCount > 0) stretchPx / gapCount else 0f

        var gapsSeen = 0
        var cs = 0
        while (cs < text.length) {
            val ce = Utf16Clusters.nextClusterEnd(text, cs)
            val baseX = if (cs == 0) x else x + prefix[cs] + letterSpacingPx
            val xPos = baseX + gapsSeen * perGapStretch
            canvas.drawText(text, cs, ce, xPos, baselineY, paint)
            if (ce < text.length && perGapStretch != 0f) {
                val isGap = if (wordGaps > 0) {
                    isCollapsibleWhitespace(text[cs])
                } else {
                    isIdeographCodePoint(text.codePointAt(cs)) && isIdeographCodePoint(text.codePointAt(ce))
                }
                if (isGap) gapsSeen++
            }
            cs = ce
        }
    }

    private fun isCollapsibleWhitespace(ch: Char): Boolean = when (ch) {
        ' ', '\t', '\n', '\r', '\u000C', '\u000B' -> true
        else -> false
    }

    private fun isIdeographCodePoint(cp: Int): Boolean = com.koodoreader.engine.layout.isIdeographCodePoint(cp)
}
