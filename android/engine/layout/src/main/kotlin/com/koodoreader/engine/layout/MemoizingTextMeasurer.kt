package com.koodoreader.engine.layout

/**
 * Prefix-width memo wrapped around another [TextMeasurer].
 *
 * ## Why it exists
 *
 * `LayoutEngine.shape` measures one block's text over and over: every line
 * probes several candidate break ends, and every probe is a
 * `prefixWidth(text, end)` — measured **from character 0** by the inner
 * measurer. For a proportional measurer that is O(prefix) work per probe, so
 * shaping one block cost O(block × line) `measureText` calls — quadratic in
 * the block length for CJK, where every character is a break opportunity.
 *
 * The memo exploits the engine's access pattern: the whole shaping pass works
 * on ONE string with ONE font, walking the same prefixes repeatedly. The
 * first `prefixWidth(text, end)` fills the per-character advance table up to
 * `end`; every later call on the same (text, font) is an array read. Shaping
 * becomes O(block) `measureText` calls total — what a browser pays.
 *
 * ## Contract
 *
 * The reconstruction relies on the measurer contract documented on
 * [TextMeasurer]: a run of n characters is `n × advance + (n − 1) ×
 * letterSpacing`, where advances are per UTF-16 code unit. The memo therefore
 * rebuilds prefixes from single-character widths (`inner.width(char)`) and
 * adds the tracking between characters — exactly what a conforming inner
 * measurer's `prefixWidth` returns.
 *
 * `width()` deliberately bypasses the memo (it is called with unrelated
 * strings elsewhere; caching it would thrash the block-shaped hot path).
 *
 * Single-threaded by design: the layout engine is single-threaded, and the
 * memo carries no synchronization for the same reason StringBuilder does not.
 */
class MemoizingTextMeasurer(
    private val inner: TextMeasurer,
) : TextMeasurer {

    /** The (text, font) the memo is valid for; `null` = nothing memoized. */
    private var text: String? = null
    private var fontSizePx = 0f
    private var letterSpacingPx = 0f

    /** Per-code-unit advances of [text] at the memo's font. */
    private var advances = FloatArray(0)

    /** `prefix[i]` = width of `text[0 until i]` (prefix[0] = 0). */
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
            var w = prefix[upTo]
            for (i in upTo until end) {
                advances[i] = inner.width(t.substring(i, i + 1), fontSizePx, 0f)
                w += advances[i]
                if (i > 0) w += letterSpacingPx
                prefix[i + 1] = w
            }
            upTo = end
        }
        return prefix[end]
    }

    override fun lineHeightPx(fontSizePx: Float): Float = inner.lineHeightPx(fontSizePx)

    override fun ascentPx(fontSizePx: Float): Float = inner.ascentPx(fontSizePx)
}
