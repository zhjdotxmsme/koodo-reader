package com.koodoreader.reader.shell

/**
 * Pure placement geometry for the Reeden-style anchored selection card and
 * dictionary / footnote bubbles (no Android/Compose types so JVM tests run fast).
 */
object SelectionCardGeometry {

    data class Placement(
        val x: Float,
        val y: Float,
        /** Arrow centre X relative to the card's left edge. */
        val arrowX: Float,
        /** True when the card sits below the selection (arrow on top, pointing up). */
        val arrowOnTop: Boolean,
    )

    /**
     * Prefer below the anchor (leaving room for selection handles); flip above
     * when the card would overflow the bottom safe area, then clamp vertically
     * inside `[safeTopPx, viewportHeightPx - safeBottomPx]`. Horizontally centre
     * on the selection, then clamp so the arrow still points at [preferredArrowX].
     */
    fun placeBelowOrAbove(
        anchorLeft: Float,
        anchorTop: Float,
        anchorRight: Float,
        anchorBottom: Float,
        preferredArrowX: Float,
        cardWidth: Float,
        cardHeight: Float,
        viewportWidth: Float,
        viewportHeight: Float,
        safeTopPx: Float = 0f,
        safeBottomPx: Float = 0f,
        gapPx: Float = 18f,
        marginPx: Float = 12f,
        handleClearancePx: Float = 20f,
    ): Placement {
        if (viewportWidth <= 0f || viewportHeight <= 0f) {
            return Placement(0f, 0f, cardWidth / 2f, arrowOnTop = true)
        }
        val w = cardWidth.coerceAtMost((viewportWidth - 2 * marginPx).coerceAtLeast(1f))
        val maxX = (viewportWidth - marginPx - w).coerceAtLeast(marginPx)
        var x = ((anchorLeft + anchorRight) / 2f) - w / 2f
        // Nudge horizontally so the arrow points at preferredArrowX without
        // the arrow leaving its safe corner inset on the card.
        val arrowInset = minOf(w * 0.3f, 28f)
        val desiredX = preferredArrowX - (arrowInset + (w - 2 * arrowInset) * 0.5f)
        // Blend towards preferredArrowX gently so the card doesn't jump wildly
        // on two-line selections, then clamp.
        x = (x * 0.5f + desiredX * 0.5f).coerceIn(marginPx, maxX)
        val arrowX = (preferredArrowX - x).coerceIn(arrowInset, (w - arrowInset).coerceAtLeast(arrowInset))

        val minY = safeTopPx.coerceAtLeast(0f)
        val maxY = (viewportHeight - safeBottomPx - cardHeight).coerceAtLeast(minY)
        val belowY = anchorBottom + gapPx + handleClearancePx
        val aboveY = anchorTop - cardHeight - gapPx - handleClearancePx * 0.5f
        val (y, arrowOnTop) = when {
            belowY + cardHeight <= viewportHeight - safeBottomPx && belowY >= minY -> belowY to true
            aboveY >= minY -> aboveY to false
            else -> (belowY).coerceIn(minY, maxY) to (belowY < aboveY)
        }
        return Placement(x, y.coerceIn(minY, maxY), arrowX, arrowOnTop)
    }

    /** Dot centre for a handle: start dot above the line, end dot below it. */
    fun handleDotCenterY(
        lineTop: Float,
        lineBottom: Float,
        isStartHandle: Boolean,
        stemLengthPx: Float,
        dotRadiusPx: Float,
    ): Float = if (isStartHandle) {
        lineTop - stemLengthPx - dotRadiusPx
    } else {
        lineBottom + stemLengthPx + dotRadiusPx
    }

    /**
     * Text probe point pushed inside the handle's line (never exactly on
     * `lineTop`/`lineBottom`, where caret hit-testing lands on the neighbouring
     * line): start probes at 40% into line 1, end probes at 60% into last line.
     * Degenerate zero-height bounds fall back to [fallbackLineHeightPx].
     */
    fun handleProbeY(
        lineTop: Float,
        lineBottom: Float,
        isStartHandle: Boolean,
        fallbackLineHeightPx: Float = 24f,
    ): Float {
        val h = (lineBottom - lineTop).takeIf { it.isFinite() && it > 0f }
            ?: fallbackLineHeightPx.coerceAtLeast(1f)
        val effectiveBottom = if (lineBottom - lineTop > 0f) lineBottom else lineTop + h
        return if (isStartHandle) lineTop + h * 0.4f else effectiveBottom - h * 0.4f
    }

    /** Clamp [value] into `[minValue, maxValue]` allowing infinite outer bounds. */
    fun clampAxis(value: Float, minValue: Float, maxValue: Float): Float {
        val lo = if (minValue.isFinite()) minValue else -Float.MAX_VALUE
        val hi = if (maxValue.isFinite()) maxValue else Float.MAX_VALUE
        return value.coerceIn(lo, maxOf(lo, hi))
    }

    /** Bubble that prefers sitting above the anchor (footnote preview, Reeden style). */
    fun placeBubbleAbove(
        anchorLeft: Float,
        anchorTop: Float,
        anchorRight: Float,
        anchorBottom: Float,
        cardWidth: Float,
        cardHeight: Float,
        viewportWidth: Float,
        viewportHeight: Float,
        safeTopPx: Float = 0f,
        safeBottomPx: Float = 0f,
        gapPx: Float = 12f,
        marginPx: Float = 12f,
    ): Placement {
        if (viewportWidth <= 0f || viewportHeight <= 0f) {
            return Placement(0f, 0f, cardWidth / 2f, arrowOnTop = false)
        }
        val w = cardWidth.coerceAtMost((viewportWidth - 2 * marginPx).coerceAtLeast(1f))
        val maxX = (viewportWidth - marginPx - w).coerceAtLeast(marginPx)
        val x = (((anchorLeft + anchorRight) / 2f) - w / 2f).coerceIn(marginPx, maxX)
        val arrowX = ((anchorLeft + anchorRight) / 2f - x).coerceIn(16f, (w - 16f).coerceAtLeast(16f))
        val minY = safeTopPx.coerceAtLeast(0f)
        val maxY = (viewportHeight - safeBottomPx - cardHeight).coerceAtLeast(minY)
        val aboveY = anchorTop - gapPx - cardHeight
        val belowY = anchorBottom + gapPx
        val (y, arrowOnTop) = when {
            aboveY >= minY -> aboveY to false
            belowY + cardHeight <= viewportHeight - safeBottomPx -> belowY to true
            else -> aboveY.coerceIn(minY, maxY) to false
        }
        return Placement(x, y.coerceIn(minY, maxY), arrowX, arrowOnTop)
    }
}
