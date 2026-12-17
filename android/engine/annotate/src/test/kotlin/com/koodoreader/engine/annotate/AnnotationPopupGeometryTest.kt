package com.koodoreader.engine.annotate

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AnnotationPopupGeometryTest {

    private val viewportTop = 100f
    private val viewportBottom = 2000f
    private val viewportLeft = 0f
    private val viewportRight = 1080f

    private fun anchor(top: Float, bottom: Float, left: Float = 400f, right: Float = 700f) =
        PopupAnchorRect(left, top, right, bottom)

    private fun place(
        anchor: PopupAnchorRect,
        style: AnnotationPopupStyle = AnnotationPopupStyle.CLASSIC,
        cardWidth: Float = 500f,
        cardHeight: Float = 300f,
        top: Float = viewportTop,
        bottom: Float = viewportBottom,
    ) = AnnotationPopupGeometry.place(
        anchor = anchor,
        cardWidthPx = cardWidth,
        cardHeightPx = cardHeight,
        viewportLeftPx = viewportLeft,
        viewportTopPx = top,
        viewportRightPx = viewportRight,
        viewportBottomPx = bottom,
        style = style,
        density = 1f,
    )

    // ------------------------------------------------------------- styles

    @Test
    fun `all four styles are available and round-trip through their key`() {
        assertEquals(4, AnnotationPopupStyle.entries.size)
        for (style in AnnotationPopupStyle.entries) {
            assertEquals(style, AnnotationPopupStyle.fromKey(style.key))
        }
    }

    @Test
    fun `unknown style key falls back to classic`() {
        assertEquals(AnnotationPopupStyle.CLASSIC, AnnotationPopupStyle.fromKey("nope"))
        assertEquals(AnnotationPopupStyle.CLASSIC, AnnotationPopupStyle.fromKey(null))
        assertEquals(AnnotationPopupStyle.CLASSIC, AnnotationPopupStyle.fromKey(""))
    }

    @Test
    fun `sticky note has no tail and has a fold`() {
        val spec = AnnotationPopupGeometry.spec(AnnotationPopupStyle.STICKY, density = 2f)
        assertFalse(spec.hasTail)
        assertTrue(spec.stickyFoldPx > 0f)
        // Radii and paddings scale with density.
        assertEquals(20f, spec.cornerRadiusPx, 0.001f)
        assertEquals(32f, spec.paddingHorizontalPx, 0.001f)
    }

    @Test
    fun `bubble is the roundest of the four`() {
        val radii = AnnotationPopupStyle.entries
            .map { AnnotationPopupGeometry.spec(it, 1f).cornerRadiusPx }
        val bubble = AnnotationPopupGeometry.spec(AnnotationPopupStyle.BUBBLE, 1f).cornerRadiusPx
        assertEquals(radii.max(), bubble, 0.001f)
    }

    // ----------------------------------------------------- boundary flip

    @Test
    fun `roomy anchor puts the popup above`() {
        val placement = place(anchor(top = 1200f, bottom = 1250f))
        assertFalse(placement.below)
        // classic tail 6px + gap 6px: the card bottom sits 12px above the
        // anchor — the tail fills the 6px gap, the remaining 6px is clearance.
        assertEquals(1200f - 12f, placement.bottom, 0.001f)
        assertTrue(placement.bottom < 1200f)
    }

    @Test
    fun `anchor near the top flips the popup below`() {
        val placement = place(anchor(top = 140f, bottom = 190f))
        assertTrue(placement.below)
        // classic tail 6: card top == anchor.bottom + gap + tail
        assertEquals(190f + 6f + 6f, placement.top, 0.001f)
        assertTrue(placement.top >= 190f)
    }

    @Test
    fun `popup never leaves the viewport vertically`() {
        val styles = AnnotationPopupStyle.entries
        for (style in styles) {
            // Anchor right at the very top: only "below" has room, and the card
            // is 300px tall so it must still fit inside a 1900px viewport.
            val placement = place(anchor(top = 101f, bottom = 121f), style = style)
            assertTrue(placement.top >= viewportTop, "$style escaped the top")
            assertTrue(placement.bottom <= viewportBottom, "$style escaped the bottom")
        }
    }

    @Test
    fun `neither side fits picks the roomier side and clamps`() {
        // A 300px card, viewport only 400px tall, anchor in the middle: neither
        // side can hold it, so it must stay clamped inside rather than flip out.
        val placement = place(
            anchor(top = 280f, bottom = 300f),
            cardHeight = 300f,
            bottom = 500f,
        )
        assertTrue(placement.top >= viewportTop)
        assertTrue(placement.bottom <= 500f || placement.top == viewportTop + 8f)
    }

    @Test
    fun `popup never leaves the viewport horizontally`() {
        val atLeftEdge = place(anchor(top = 1200f, bottom = 1250f, left = 0f, right = 20f))
        assertTrue(atLeftEdge.left >= viewportLeft)
        val atRightEdge = place(anchor(top = 1200f, bottom = 1250f, left = 1060f, right = 1080f))
        assertTrue(atRightEdge.right <= viewportRight)
    }

    @Test
    fun `card width is capped by the style's fraction of the viewport`() {
        // The width cap is the tighter of (viewport - 2*margin) and
        // (viewport * maxWidthFraction). For CLASSIC (0.90) the margin cap
        // (1080 - 16 = 1064) is tighter than the fraction cap (972), so a
        // 5000px request becomes 1064 — but never wider than the viewport.
        val wide = place(anchor(1200f, 1250f), cardWidth = 5000f)
        assertTrue(wide.width <= viewportRight)
        assertTrue(wide.width <= viewportRight - 2f * AnnotationPopupGeometry.DEFAULT_MARGIN_PX + 0.001f)
        // A narrower style cap (BUBBLE 0.82) wins over the margin cap.
        val bubble = place(anchor(1200f, 1250f), style = AnnotationPopupStyle.BUBBLE, cardWidth = 5000f)
        assertTrue(bubble.width <= viewportRight * 0.82f + 0.001f)
    }

    @Test
    fun `max card width respects the viewport and is never negative`() {
        assertTrue(
            AnnotationPopupGeometry.maxCardWidthPx(AnnotationPopupStyle.BUBBLE, 1080f) <= 1080f,
        )
        assertEquals(0f, AnnotationPopupGeometry.maxCardWidthPx(AnnotationPopupStyle.BUBBLE, 0f))
    }

    // ----------------------------------------------------- tail placement

    @Test
    fun `tail points at the anchor centre when the card is centred`() {
        val placement = place(anchor(1200f, 1250f), cardWidth = 300f)
        assertEquals(placement.width / 2f, placement.arrowX, 1f)
    }

    @Test
    fun `tail stays on the card when the card is pushed inwards at an edge`() {
        val placement = place(anchor(1200f, 1250f, left = 0f, right = 10f), cardWidth = 400f)
        val spec = AnnotationPopupGeometry.spec(AnnotationPopupStyle.CLASSIC, 1f)
        val minArrow = spec.cornerRadiusPx + spec.tailWidthPx / 2f
        assertTrue(placement.arrowX >= minArrow - 0.001f)
        assertTrue(placement.arrowX <= placement.width - minArrow + 0.001f)
    }

    @Test
    fun `sticky note reports no tail base`() {
        val placement = place(anchor(1200f, 1250f), style = AnnotationPopupStyle.STICKY)
        val spec = AnnotationPopupGeometry.spec(AnnotationPopupStyle.STICKY, 1f)
        assertEquals(placement.height, placement.tailBaseFromCardTop(spec), 0.001f)
    }

    @Test
    fun `tail base is the card bottom when the popup sits above`() {
        val placement = place(anchor(1200f, 1250f))
        val spec = AnnotationPopupGeometry.spec(AnnotationPopupStyle.CLASSIC, 1f)
        assertFalse(placement.below)
        assertEquals(
            placement.height - spec.tailHeightPx,
            placement.tailBaseFromCardTop(spec),
            0.001f,
        )
    }

    // --------------------------------------------------- scroll following

    @Test
    fun `follow shifts the placement by the scroll delta`() {
        val before = place(anchor(1200f, 1250f))
        val after = AnnotationPopupGeometry.follow(before, 100f, viewportTop, viewportBottom)
        assertEquals(before.top + 100f, after.top, 0.001f)
        assertEquals(before.bottom + 100f, after.bottom, 0.001f)
        assertEquals(before.arrowX, after.arrowX, 0.001f)
    }

    @Test
    fun `follow clamps at the viewport edge instead of scrolling off`() {
        val before = place(anchor(1600f, 1650f))
        val after = AnnotationPopupGeometry.follow(before, 5000f, viewportTop, viewportBottom)
        assertTrue(after.bottom <= viewportBottom)
        val up = AnnotationPopupGeometry.follow(before, -5000f, viewportTop, viewportBottom)
        assertTrue(up.top >= viewportTop)
    }

    @Test
    fun `follow with no delta is the identity`() {
        val before = place(anchor(1200f, 1250f))
        assertEquals(before, AnnotationPopupGeometry.follow(before, 0f, viewportTop, viewportBottom))
        assertEquals(before, AnnotationPopupGeometry.follow(before, Float.NaN, viewportTop, viewportBottom))
    }

    // --------------------------------------------------------- anchoring

    @Test
    fun `union spans every line of a multi-line highlight`() {
        val union = PopupAnchorRect.union(
            listOf(
                PopupAnchorRect(100f, 200f, 900f, 240f),
                PopupAnchorRect(100f, 240f, 640f, 280f),
            ),
        )
        assertEquals(100f, union.left, 0.001f)
        assertEquals(900f, union.right, 0.001f)
        assertEquals(200f, union.top, 0.001f)
        assertEquals(280f, union.bottom, 0.001f)
    }

    @Test
    fun `union of degenerate rects is empty`() {
        assertEquals(PopupAnchorRect.EMPTY, PopupAnchorRect.union(emptyList()))
        assertEquals(
            PopupAnchorRect.EMPTY,
            PopupAnchorRect.union(listOf(PopupAnchorRect(0f, 0f, 0f, 0f))),
        )
    }

    @Test
    fun `clip to viewport drops an anchor that scrolled away`() {
        val rect = PopupAnchorRect(100f, 50f, 300f, 80f)
        assertEquals(null, PopupAnchorRect.clipToViewport(rect, 900f, 1800f))
    }

    @Test
    fun `clip to viewport trims a partially visible anchor`() {
        val rect = PopupAnchorRect(100f, 800f, 300f, 1200f)
        val clipped = PopupAnchorRect.clipToViewport(rect, 900f, 1800f)!!
        assertEquals(900f, clipped.top, 0.001f)
        assertEquals(1200f, clipped.bottom, 0.001f)
    }

    @Test
    fun `dismiss when the anchor is well outside the viewport`() {
        assertTrue(
            AnnotationPopupGeometry.shouldDismiss(
                anchor = PopupAnchorRect(100f, 10f, 300f, 40f),
                viewportTopPx = 900f,
                viewportBottomPx = 1800f,
            ),
        )
        assertFalse(
            AnnotationPopupGeometry.shouldDismiss(
                anchor = anchor(1200f, 1250f),
                viewportTopPx = viewportTop,
                viewportBottomPx = viewportBottom,
            ),
        )
    }

    @Test
    fun `an unmeasured card is not placeable`() {
        val zero = AnnotationPopupGeometry.place(
            anchor = anchor(1200f, 1250f),
            cardWidthPx = 0f,
            cardHeightPx = 0f,
            viewportLeftPx = viewportLeft,
            viewportTopPx = viewportTop,
            viewportRightPx = viewportRight,
            viewportBottomPx = viewportBottom,
            style = AnnotationPopupStyle.PAPER_SLIP,
            density = 1f,
        )
        assertTrue(zero.width == 0f)
    }
}
