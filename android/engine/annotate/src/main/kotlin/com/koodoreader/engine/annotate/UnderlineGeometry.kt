package com.koodoreader.engine.annotate

/**
 * Underline geometry for a highlighted run (P0-6 item 3).
 *
 * ## What this adds
 *
 * The reader has always drawn a highlight as one translucent **band** behind
 * the text ([HighlightPalette] owns its colour and the 30% alpha rule). P0-6
 * adds a configurable **underline** on top of that band: its stroke width and
 * how far it sits from the bottom of the line are user settings, and
 * [Annotation.style] selects a solid or dashed stroke.
 *
 * Everything here is a pure function of the line metrics, so both render
 * tracks (the native Canvas and the foliate SVG overlay) draw the same shape
 * and the rules are unit-testable without a device.
 *
 * ## The band is not the underline
 *
 * A highlight's band keeps its historical geometry (full line height, 2px of
 * horizontal bleed) — changing it would re-tint every existing annotation. The
 * underline is drawn INSIDE that band, so a wide underline on a short line
 * never spills outside the highlighted area.
 */
object UnderlineGeometry {

    /** Default stroke width in px — thin enough to read as a rule, not a bar. */
    const val DEFAULT_WIDTH_PX = 1.5f

    /** Narrowest stroke that still renders as a line at 1x density. */
    const val MIN_WIDTH_PX = 0.5f

    /**
     * Widest stroke. Capped so an underline cannot grow into the glyphs above
     * it: at some point a "thick underline" is just a second band, and it
     * starts to obscure the descenders it is supposed to sit under.
     */
    const val MAX_WIDTH_PX = 6f

    /** Default gap between the line's bottom edge and the top of the stroke. */
    const val DEFAULT_GAP_PX = 0f

    /** Largest gap that still keeps the stroke inside the band. */
    const val MAX_GAP_PX = 8f

    /** Dash pattern for [LineStyle.DASHED], in px (on, off). */
    const val DASH_ON_PX = 6f
    const val DASH_OFF_PX = 4f

    /**
     * Clamp a user-supplied stroke width into the supported range.
     *
     * Non-finite input (NaN from a bad locale parse, Infinity) falls back to
     * [DEFAULT_WIDTH_PX] rather than propagating into a draw call, where a NaN
     * rect would silently draw nothing and look like a lost highlight.
     */
    fun clampWidth(widthPx: Float): Float =
        if (!widthPx.isFinite()) DEFAULT_WIDTH_PX else widthPx.coerceIn(MIN_WIDTH_PX, MAX_WIDTH_PX)

    /** Clamp a user-supplied gap; non-finite input falls back to the default. */
    fun clampGap(gapPx: Float): Float =
        if (!gapPx.isFinite()) DEFAULT_GAP_PX else gapPx.coerceIn(0f, MAX_GAP_PX)

    /**
     * The vertical extent of the underline stroke, in page px.
     *
     * @param lineTopPx the line box's top ([LayoutLine.y]).
     * @param lineHeightPx the line box's height ([LayoutLine.height]).
     * @param widthPx stroke width; clamped by [clampWidth].
     * @param gapPx distance from the line's bottom edge up to the stroke's top
     *   edge; clamped by [clampGap]. 0 = the stroke touches the bottom edge.
     * @return `(top, bottom)` of the stroke, or null when the line is too short
     *   to hold it — the caller then draws no underline rather than one that
     *   runs outside the band.
     */
    fun strokeVerticalRangeOrNull(
        lineTopPx: Float,
        lineHeightPx: Float,
        widthPx: Float = DEFAULT_WIDTH_PX,
        gapPx: Float = DEFAULT_GAP_PX,
    ): Pair<Float, Float>? {
        if (!lineTopPx.isFinite() || !lineHeightPx.isFinite()) return null
        if (lineHeightPx <= 0f) return null
        val width = clampWidth(widthPx)
        val gap = clampGap(gapPx)
        val bottom = lineTopPx + lineHeightPx - gap
        val top = bottom - width
        // The stroke must stay inside the line box: a gap larger than the line
        // is taller, or a stroke taller than the space left, would paint over
        // the text above.
        if (top < lineTopPx || bottom > lineTopPx + lineHeightPx) return null
        return top to bottom
    }

    /**
     * The horizontal extent of the underline, in page px.
     *
     * Mirrors the band's 2px horizontal bleed so the underline never looks
     * shorter than the highlight it belongs to.
     *
     * @param lineLeftPx the run's left ink edge.
     * @param lineRightPx the run's right edge including justification stretch.
     * @param bleedPx horizontal bleed on each side.
     */
    fun strokeHorizontalRange(
        lineLeftPx: Float,
        lineRightPx: Float,
        bleedPx: Float = 2f,
    ): Pair<Float, Float> {
        val bleed = if (bleedPx.isFinite() && bleedPx >= 0f) bleedPx else 0f
        val left = if (lineLeftPx.isFinite()) lineLeftPx - bleed else 0f
        val right = if (lineRightPx.isFinite()) lineRightPx + bleed else 0f
        return left to right
    }

    /**
     * Dash intervals for [style], or null for a solid stroke.
     *
     * Returned as a `(on, off)` pair so the caller can feed it to
     * `Paint.setPathEffect(DashPathEffect(...))` or build an SVG
     * `stroke-dasharray` without this module depending on either renderer.
     */
    fun dashIntervalsOrNull(style: LineStyle): Pair<Float, Float>? = when (style) {
        LineStyle.SOLID -> null
        LineStyle.DASHED -> DASH_ON_PX to DASH_OFF_PX
    }

    /**
     * An SVG `stroke-dasharray` value for [style], or null when solid.
     *
     * The foliate track draws the underline as an SVG `<line>`; this keeps the
     * dash pattern identical to the native Canvas one.
     */
    fun svgDashArrayOrNull(style: LineStyle): String? =
        dashIntervalsOrNull(style)?.let { (on, off) -> "$on $off" }
}
