package com.koodoreader.engine.layout

import com.koodoreader.core.common.Utf16Clusters

/**
 * Prefix-width memo wrapped around another [TextMeasurer].
 *
 * Memoizes **cluster-based** prefix widths so a surrogate pair or base + variation
 * selector sequence is never passed to the inner measurer as two half-characters.
 * The memo unit is a grapheme cluster (see [Utf16Clusters]): a run of `k` clusters
 * at cluster boundaries costs `sum(cluster advances) + (k - 1) * letterSpacingPx`,
 * matching the [TextMeasurer] contract with clusters replacing single `Char`s.
 *
 * If [inner] implements [TextMeasurer.fillPrefixWidths], its shaped advances are
 * copied in one batch; otherwise clusters are measured incrementally on demand.
 *
 * Single-threaded by design: the layout engine is single-threaded.
 */
class MemoizingTextMeasurer(
    private val inner: TextMeasurer,
) : TextMeasurer {

    private var text: String? = null
    private var fontSizePx = 0f
    private var letterSpacingPx = 0f

    private var advances = FloatArray(0)
    private var prefix = FloatArray(1)
    private var upTo = 0

    override fun width(t: String, fontSizePx: Float, letterSpacingPx: Float): Float =
        inner.width(t, fontSizePx, letterSpacingPx)

    override fun prefixWidth(t: String, endExclusive: Int, fontSizePx: Float, letterSpacingPx: Float): Float {
        val end = endExclusive.coerceIn(0, t.length)
        if (end == 0) return 0f
        if (t !== text || fontSizePx != this.fontSizePx || letterSpacingPx != this.letterSpacingPx) {
            text = t
            this.fontSizePx = fontSizePx
            this.letterSpacingPx = letterSpacingPx
            advances = FloatArray(t.length)
            prefix = FloatArray(t.length + 1)
            upTo = 0
        }
        if (upTo < end) {
            val batch = FloatArray(t.length + 1)
            if (inner.fillPrefixWidths(t, fontSizePx, letterSpacingPx, batch)) {
                batch.copyInto(prefix)
                // Also fill advances per position so nothing reads uninitialised slots.
                for (i in advances.indices) {
                    advances[i] = prefix[i + 1] - prefix[i]
                }
                upTo = t.length
            } else {
                var i = upTo
                var w = prefix[i]
                while (i < end) {
                    val next = Utf16Clusters.nextClusterEnd(t, i)
                    val cw = inner.width(t.substring(i, next), fontSizePx, 0f)
                    val ls = if (i > 0) letterSpacingPx else 0f
                    val targetW = w + cw + ls
                    val span = next - i
                    for (k in 1..span) {
                        advances[i + k - 1] = cw / span
                        prefix[i + k] = w + (targetW - w) * (k.toFloat() / span)
                    }
                    w = targetW
                    i = next
                    upTo = i
                }
            }
        }
        return prefix[end]
    }

    override fun emAdvancePx(fontSizePx: Float): Float = inner.emAdvancePx(fontSizePx)

    override fun lineHeightPx(fontSizePx: Float): Float = inner.lineHeightPx(fontSizePx)

    override fun ascentPx(fontSizePx: Float): Float = inner.ascentPx(fontSizePx)
}
