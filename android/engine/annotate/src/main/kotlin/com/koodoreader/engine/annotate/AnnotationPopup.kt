package com.koodoreader.engine.annotate

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The four shapes an annotation popup can take (P0-7).
 *
 * The popup is what opens when the reader taps an existing annotation (the
 * tinted band and its page-margin tick). The four shapes differ in radius,
 * padding, tail and background; they do **not** differ in what they show, so a
 * reader who switches the style never loses information.
 *
 * The shape lives here, in the pure-JVM annotation module, for the same reason
 * [SidemarkGeometry] does: the placement maths is the part that can go wrong in
 * a way that is hard to see on a screen (a popup half off the edge, an arrow
 * pointing at nothing), so it is unit-tested rather than eyeballed.
 */
enum class AnnotationPopupStyle(val key: String) {
    /** 纸片 — a flat paper card with a small tail. */
    PAPER_SLIP("paperSlip"),

    /** 气泡 — a rounded speech bubble. */
    BUBBLE("bubble"),

    /** 便签 — a sticky note with a folded corner. */
    STICKY("sticky"),

    /** 经典 — the plain bordered card; also the fallback for unknown keys. */
    CLASSIC("classic"),
    ;

    companion object {
        /** Unknown / missing values fall back to [CLASSIC], never to a broken style. */
        fun fromKey(raw: String?): AnnotationPopupStyle =
            entries.firstOrNull { it.key == raw } ?: CLASSIC
    }
}

/**
 * Per-shape measurements, in px.
 *
 * Kept as a data class rather than four `when` branches so the placement maths
 * can be tested against every shape with one call, and so a new shape is a new
 * value — not a new branch in the geometry.
 *
 * @param cornerRadiusPx card corner radius.
 * @param tailWidthPx the tail's base width; 0 for shapes without a tail.
 * @param tailHeightPx the tail's height; 0 for shapes without a tail.
 * @param paddingHorizontalPx the card's inner horizontal inset.
 * @param paddingVerticalPx the card's inner vertical inset.
 * @param elevationDp shadow depth, passed through to Compose.
 * @param maxWidthFraction widest the card may get, as a fraction of the viewport.
 * @param stickyFoldPx the folded corner size (sticky note only; 0 otherwise).
 */
data class AnnotationPopupSpec(
    val cornerRadiusPx: Float,
    val tailWidthPx: Float,
    val tailHeightPx: Float,
    val paddingHorizontalPx: Float,
    val paddingVerticalPx: Float,
    val elevationDp: Float,
    val maxWidthFraction: Float,
    val stickyFoldPx: Float = 0f,
) {
    val hasTail: Boolean get() = tailWidthPx > 0f && tailHeightPx > 0f
}

/**
 * Where the popup goes for a given anchor and style.
 *
 * @property left / [top] the card's top-left in the same coordinate space as the
 *   anchor (the reader's content box).
 * @property right / [bottom] the card's bottom-right.
 * @property arrowX the tail's centre, **relative to the card's left edge**. It
 *   is clamped so the tail always sits on the card even when the anchor is near
 *   a screen edge and the card itself was pushed inwards.
 * @property below true when the card sits under the anchor (a flip).
 */
data class AnnotationPopupPlacement(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val arrowX: Float,
    val below: Boolean,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    /** The tail's base, measured from the card's top: 0 when the tail is on top. */
    fun tailBaseFromCardTop(spec: AnnotationPopupSpec): Float =
        if (below) 0f else height - spec.tailHeightPx
}

/**
 * A rectangle in the reader's content coordinates.
 *
 * Deliberately not Compose's `Rect`: this module is pure JVM and the geometry is
 * the thing under test.
 */
data class PopupAnchorRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val centerX: Float get() = (left + right) / 2f
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    companion object {
        val EMPTY = PopupAnchorRect(0f, 0f, 0f, 0f)

        /**
         * The union of several rects, as a single anchor.
         *
         * A multi-line highlight reports one rect per line; the popup should
         * point at the run as a whole, not at whichever fragment was tapped.
         */
        fun union(rects: List<PopupAnchorRect>): PopupAnchorRect {
            val usable = rects.filter { it.isUsable() }
            if (usable.isEmpty()) return EMPTY
            return PopupAnchorRect(
                left = usable.minOf { it.left },
                top = usable.minOf { it.top },
                right = usable.maxOf { it.right },
                bottom = usable.maxOf { it.bottom },
            )
        }

        /** The visible part of [rect] inside a scroll viewport, or null when gone. */
        fun clipToViewport(
            rect: PopupAnchorRect,
            viewportTop: Float,
            viewportBottom: Float,
        ): PopupAnchorRect? {
            if (!rect.isUsable()) return null
            val top = max(rect.top, viewportTop)
            val bottom = min(rect.bottom, viewportBottom)
            if (bottom <= top) return null
            return PopupAnchorRect(rect.left, top, rect.right, bottom)
        }
    }

    fun isUsable(): Boolean =
        left.isFinite() && top.isFinite() && right.isFinite() && bottom.isFinite() &&
            right > left && bottom > top
}

/**
 * Placement maths for the annotation popup (P0-7).
 *
 * ## Boundary flipping
 *
 * The popup prefers to sit **above** the anchor: the annotation being tapped is
 * usually near the bottom of the line, and covering the text above the finger is
 * less annoying than covering the words the reader just read. When there is not
 * enough room above (measured against the *visible* viewport, which is why the
 * insets are passed in), it flips **below**. When neither side fits, it takes
 * the roomier side and is clamped inside the viewport rather than drawn
 * half-off-screen.
 *
 * ## Scroll following
 *
 * There is no animation state here: the anchor is recomputed from the live
 * layout on every frame (page offset, scroll offset or WebView rect), and
 * [place] is called again. That makes "the popup follows the anchor" the same
 * code path as "the popup opened", so the two cannot disagree.
 */
object AnnotationPopupGeometry {

    /** Clearance between the anchor's edge and the popup's own edge, in px. */
    const val DEFAULT_MARGIN_PX = 8f

    /** Spec for a shape; the tail and radii scale with density at the call site. */
    fun spec(style: AnnotationPopupStyle, density: Float = 1f): AnnotationPopupSpec {
        val d = density.coerceAtLeast(0.5f)
        return when (style) {
            AnnotationPopupStyle.PAPER_SLIP -> AnnotationPopupSpec(
                cornerRadiusPx = 6f * d,
                tailWidthPx = 14f * d,
                tailHeightPx = 7f * d,
                paddingHorizontalPx = 14f * d,
                paddingVerticalPx = 11f * d,
                elevationDp = 3f,
                maxWidthFraction = 0.86f,
            )
            AnnotationPopupStyle.BUBBLE -> AnnotationPopupSpec(
                cornerRadiusPx = 18f * d,
                tailWidthPx = 16f * d,
                tailHeightPx = 8f * d,
                paddingHorizontalPx = 16f * d,
                paddingVerticalPx = 12f * d,
                elevationDp = 6f,
                maxWidthFraction = 0.82f,
            )
            AnnotationPopupStyle.STICKY -> AnnotationPopupSpec(
                cornerRadiusPx = 10f * d,
                tailWidthPx = 0f,
                tailHeightPx = 0f,
                paddingHorizontalPx = 16f * d,
                paddingVerticalPx = 14f * d,
                elevationDp = 5f,
                maxWidthFraction = 0.88f,
                stickyFoldPx = 18f * d,
            )
            AnnotationPopupStyle.CLASSIC -> AnnotationPopupSpec(
                cornerRadiusPx = 8f * d,
                tailWidthPx = 10f * d,
                tailHeightPx = 6f * d,
                paddingHorizontalPx = 14f * d,
                paddingVerticalPx = 10f * d,
                elevationDp = 2f,
                maxWidthFraction = 0.9f,
            )
        }
    }

    /**
     * The widest the card may be for [style] in a viewport [viewportWidthPx] wide.
     *
     * Returned separately from [place] because the card must be *measured*
     * before its height is known, and the width is the input to that measurement.
     */
    fun maxCardWidthPx(
        style: AnnotationPopupStyle,
        viewportWidthPx: Float,
        density: Float = 1f,
        marginPx: Float = DEFAULT_MARGIN_PX,
    ): Float {
        val spec = spec(style, density)
        val usable = viewportWidthPx - 2f * marginPx
        return max(0f, min(usable, viewportWidthPx * spec.maxWidthFraction))
    }

    /**
     * Places the card for [anchor].
     *
     * @param cardWidthPx / cardHeightPx the measured card size (the tail excluded —
     *   [place] adds the tail itself, so the caller passes exactly what it drew).
     * @param viewportLeftPx / viewportTopPx / viewportRightPx / viewportBottomPx the
     *   *visible* area in content coordinates. On the native paginated track this
     *   is the page box; on the scroll track it is the viewport rectangle in the
     *   scrolled coordinate space; on the WebView track it is the WebView bounds.
     *   Passing the visible area (rather than the content area) is what makes the
     *   flip correct while scrolled.
     */
    fun place(
        anchor: PopupAnchorRect,
        cardWidthPx: Float,
        cardHeightPx: Float,
        viewportLeftPx: Float,
        viewportTopPx: Float,
        viewportRightPx: Float,
        viewportBottomPx: Float,
        style: AnnotationPopupStyle = AnnotationPopupStyle.CLASSIC,
        density: Float = 1f,
        marginPx: Float = DEFAULT_MARGIN_PX,
        gapPx: Float = 6f,
    ): AnnotationPopupPlacement {
        val spec = spec(style, density)
        val margin = marginPx.coerceAtLeast(0f)
        val gap = gapPx.coerceAtLeast(0f)
        val tail = if (spec.hasTail) spec.tailHeightPx else 0f
        val width = cardWidthPx.coerceAtLeast(0f)
        val height = cardHeightPx.coerceAtLeast(0f)

        val viewportW = (viewportRightPx - viewportLeftPx).coerceAtLeast(1f)
        val viewportH = (viewportBottomPx - viewportTopPx).coerceAtLeast(1f)
        // The card plus its tail and the clearance; the vertical decision is made
        // on the whole footprint so the tail never punches off the screen.
        val totalH = height + tail
        val spaceAbove = anchor.top - (viewportTopPx + margin)
        val spaceBelow = (viewportBottomPx - margin) - anchor.bottom
        val needs = totalH + gap

        val below = when {
            spaceAbove >= needs -> false
            spaceBelow >= needs -> true
            // Neither side fits: take the roomier one and clamp.
            spaceBelow > spaceAbove -> true
            else -> false
        }

        val rawTop = if (below) {
            anchor.bottom + gap
        } else {
            anchor.top - gap - totalH
        }
        val top = rawTop.coerceIn(
            viewportTopPx + margin,
            max(viewportTopPx + margin, viewportBottomPx - margin - totalH),
        )

        // Horizontal: centre on the anchor, then pull back inside the viewport.
        // The width is capped twice: by the style's own fraction of the viewport
        // (a bubble should never be as wide as the screen) and by the margins, so
        // the card always keeps its clearance from the edges.
        val marginCap = max(0f, viewportW - 2f * margin)
        val styleCap = viewportW * spec.maxWidthFraction
        val w = min(width, min(marginCap, styleCap))
        val rawLeft = anchor.centerX - w / 2f
        val left = rawLeft.coerceIn(
            viewportLeftPx + margin,
            max(viewportLeftPx + margin, viewportRightPx - margin - w),
        )

        // The tail must stay on the card: inset it by half its base plus the
        // corner radius, so a near-edge anchor still draws a valid tail (pointing
        // as close to the anchor as the shape allows) instead of one floating in
        // mid-air or over the rounded corner.
        val tailInset = max(
            spec.cornerRadiusPx + spec.tailWidthPx / 2f,
            spec.tailWidthPx / 2f,
        )
        val arrowX = if (spec.hasTail) {
            val raw = anchor.centerX - left
            raw.coerceIn(
                min(tailInset, w / 2f),
                max(w - tailInset, w / 2f),
            )
        } else {
            w / 2f
        }

        // The card's own rect excludes the tail: when the card is above the
        // anchor the tail occupies the bottom of the footprint, and vice versa.
        val cardTop = if (below) top + tail else top
        return AnnotationPopupPlacement(
            left = left,
            top = cardTop,
            right = left + w,
            bottom = cardTop + height,
            arrowX = arrowX,
            below = below,
        )
    }

    /**
     * Moves an existing placement by a scroll delta, then re-clamps it.
     *
     * The caller normally recomputes from the live anchor instead; this exists
     * for tracks that only know the delta (a WebView `scroll` event without a
     * re-query) and is tested so both paths agree.
     */
    fun follow(
        placement: AnnotationPopupPlacement,
        scrollDeltaYPx: Float,
        viewportTopPx: Float,
        viewportBottomPx: Float,
        marginPx: Float = DEFAULT_MARGIN_PX,
    ): AnnotationPopupPlacement {
        if (!scrollDeltaYPx.isFinite() || scrollDeltaYPx == 0f) return placement
        val margin = marginPx.coerceAtLeast(0f)
        val height = placement.height
        val minTop = viewportTopPx + margin
        val maxTop = max(minTop, viewportBottomPx - margin - height)
        val top = (placement.top + scrollDeltaYPx).coerceIn(minTop, maxTop)
        val dy = top - placement.top
        return placement.copy(top = top, bottom = placement.bottom + dy)
    }

    /**
     * Whether the anchor is far enough outside the viewport that the popup
     * should be dismissed rather than clamped onto the edge.
     *
     * A popup pinned to the top of the screen while its text is 400px above is
     * worse than no popup: it asserts a relationship that is no longer visible.
     */
    fun shouldDismiss(
        anchor: PopupAnchorRect,
        viewportTopPx: Float,
        viewportBottomPx: Float,
    ): Boolean {
        if (!anchor.isUsable()) return true
        val slack = max(anchor.height, 1f)
        return anchor.bottom < viewportTopPx - slack || anchor.top > viewportBottomPx + slack
    }

    /** The anchor that means "no room was measured yet" — the caller skips drawing. */
    fun isMeasurable(placement: AnnotationPopupPlacement): Boolean =
        placement.width > 0f && placement.width.isFinite() && placement.left.isFinite() &&
            placement.top.isFinite() && abs(placement.right - placement.left) > 0f
}
