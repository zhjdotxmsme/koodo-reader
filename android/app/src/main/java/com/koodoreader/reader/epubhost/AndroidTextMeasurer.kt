package com.koodoreader.reader.epubhost

import android.graphics.Paint
import com.koodoreader.core.common.ClusterPrefixMath
import com.koodoreader.engine.layout.TextMeasurer
import com.koodoreader.reader.reader.ClusterAdvances

/**
 * Device [TextMeasurer] backed by Minikin/HarfBuzz shaped advances.
 *
 * Units contract: [fontSizePx] parameters are in **sp (logical px)** per
 * `PaginatorOptions.fontSizePx` / `LayoutLine.fontSizePx`; this measurer and the
 * canvas painter each multiply by `density` once so both measure and draw at
 * `fontSizePx * density` physical px.
 *
 * Cluster tracking contract matches [TextMeasurer.fillPrefixWidths]: at cluster
 * boundary `e` after `k` clusters, prefix = sum of cluster advances + (k − 1) × tracking.
 */
class AndroidTextMeasurer(
    private val density: Float,
    fontFamily: android.graphics.Typeface? = null,
    @Suppress("UNUSED_PARAMETER")
    private val fallback: com.koodoreader.reader.shell.FontFallbackResolver? = null,
) : TextMeasurer {

    private val family: android.graphics.Typeface? = fontFamily
    private val paints = HashMap<Pair<Float, android.graphics.Typeface?>, Paint>()

    override fun width(text: String, fontSizePx: Float, letterSpacingPx: Float): Float =
        runWidth(text, fontSizePx, letterSpacingPx)

    override fun prefixWidth(text: String, endExclusive: Int, fontSizePx: Float, letterSpacingPx: Float): Float {
        val e = endExclusive.coerceIn(0, text.length)
        if (e == 0) return 0f
        val out = FloatArray(text.length + 1)
        fillPrefixWidths(text, fontSizePx, letterSpacingPx, out)
        return out[e]
    }

    override fun fillPrefixWidths(text: String, fontSizePx: Float, letterSpacingPx: Float, outPrefix: FloatArray): Boolean {
        if (outPrefix.size < text.length + 1) return false
        if (text.isEmpty()) {
            outPrefix[0] = 0f
            return true
        }
        val p = paint(fontSizePx)
        val posAdv = ClusterAdvances.positionAdvances(p, text)
        val built = ClusterPrefixMath.buildPrefix(posAdv, text, letterSpacingPx)
        built.copyInto(outPrefix, 0, 0, built.size)
        return true
    }

    override fun emAdvancePx(fontSizePx: Float): Float = fontSizePx * density

    override fun lineHeightPx(fontSizePx: Float): Float {
        val fm = paint(fontSizePx).fontMetrics
        return fm.descent - fm.ascent
    }

    override fun ascentPx(fontSizePx: Float): Float = -paint(fontSizePx).fontMetrics.ascent

    private fun runWidth(text: String, fontSizePx: Float, letterSpacingPx: Float): Float {
        if (text.isEmpty()) return 0f
        val out = FloatArray(text.length + 1)
        fillPrefixWidths(text, fontSizePx, letterSpacingPx, out)
        return out[text.length]
    }

    private fun paint(fontSizePx: Float, typeface: android.graphics.Typeface? = family): Paint =
        synchronized(paints) {
            paints.getOrPut(fontSizePx to typeface) {
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.typeface = typeface
                    textSize = fontSizePx * density
                    letterSpacing = 0f
                }
            }
        }
}
