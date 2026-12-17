package com.koodoreader.engine.annotate

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * P0-6 item 3: the underline's stroke width and its distance from the bottom
 * of the line are configurable, and [LineStyle] selects solid or dashed.
 */
class UnderlineGeometryTest {

    // ── clamping ──────────────────────────────────────────────────────────

    @Test
    fun `default width and gap are the documented values`() {
        assertEquals(1.5f, UnderlineGeometry.DEFAULT_WIDTH_PX)
        assertEquals(0f, UnderlineGeometry.DEFAULT_GAP_PX)
    }

    @Test
    fun `width is clamped into the supported range`() {
        assertEquals(UnderlineGeometry.MIN_WIDTH_PX, UnderlineGeometry.clampWidth(0f))
        assertEquals(UnderlineGeometry.MIN_WIDTH_PX, UnderlineGeometry.clampWidth(-5f))
        assertEquals(UnderlineGeometry.MAX_WIDTH_PX, UnderlineGeometry.clampWidth(100f))
        assertEquals(2.5f, UnderlineGeometry.clampWidth(2.5f))
    }

    @Test
    fun `non-finite width falls back to the default`() {
        // A NaN rect draws nothing, which would look like a lost highlight.
        assertEquals(UnderlineGeometry.DEFAULT_WIDTH_PX, UnderlineGeometry.clampWidth(Float.NaN))
        assertEquals(
            UnderlineGeometry.DEFAULT_WIDTH_PX,
            UnderlineGeometry.clampWidth(Float.POSITIVE_INFINITY),
        )
    }

    @Test
    fun `gap is clamped and never negative`() {
        assertEquals(0f, UnderlineGeometry.clampGap(-3f))
        assertEquals(UnderlineGeometry.MAX_GAP_PX, UnderlineGeometry.clampGap(999f))
        assertEquals(2f, UnderlineGeometry.clampGap(2f))
        assertEquals(UnderlineGeometry.DEFAULT_GAP_PX, UnderlineGeometry.clampGap(Float.NaN))
    }

    // ── vertical placement ────────────────────────────────────────────────

    @Test
    fun `stroke sits on the bottom edge when gap is zero`() {
        val (top, bottom) = UnderlineGeometry.strokeVerticalRangeOrNull(100f, 40f, 2f, 0f)!!
        assertEquals(140f, bottom, "bottom edge = lineTop + lineHeight")
        assertEquals(138f, top, "top = bottom - width")
    }

    @Test
    fun `gap lifts the stroke off the bottom edge`() {
        val (top, bottom) = UnderlineGeometry.strokeVerticalRangeOrNull(100f, 40f, 2f, 5f)!!
        assertEquals(135f, bottom)
        assertEquals(133f, top)
    }

    @Test
    fun `stroke always stays inside the line box`() {
        val top0 = 100f
        val height = 40f
        for (width in listOf(0.5f, 1.5f, 4f, 6f)) {
            for (gap in listOf(0f, 2f, 6f, 8f)) {
                val range = UnderlineGeometry.strokeVerticalRangeOrNull(top0, height, width, gap)
                if (range == null) continue
                val (top, bottom) = range
                assertTrue(top >= top0, "stroke top $top escaped the line top $top0 (w=$width gap=$gap)")
                assertTrue(
                    bottom <= top0 + height,
                    "stroke bottom $bottom escaped the line bottom (w=$width gap=$gap)",
                )
                assertTrue(bottom - top > 0f, "stroke must have positive thickness")
            }
        }
    }

    @Test
    fun `a stroke that cannot fit is refused rather than drawn over the text`() {
        // Gap 8 + width 6 = 14px needed, but the line is only 10px tall.
        assertNull(UnderlineGeometry.strokeVerticalRangeOrNull(0f, 10f, 6f, 8f))
    }

    @Test
    fun `a zero or negative line height yields no stroke`() {
        assertNull(UnderlineGeometry.strokeVerticalRangeOrNull(0f, 0f))
        assertNull(UnderlineGeometry.strokeVerticalRangeOrNull(0f, -10f))
    }

    @Test
    fun `non-finite line metrics yield no stroke`() {
        assertNull(UnderlineGeometry.strokeVerticalRangeOrNull(Float.NaN, 40f))
        assertNull(UnderlineGeometry.strokeVerticalRangeOrNull(0f, Float.NaN))
    }

    @Test
    fun `a wider stroke is strictly taller than a narrower one`() {
        val thin = UnderlineGeometry.strokeVerticalRangeOrNull(0f, 100f, 1f, 0f)!!
        val thick = UnderlineGeometry.strokeVerticalRangeOrNull(0f, 100f, 4f, 0f)!!
        assertTrue(thick.second - thick.first > thin.second - thin.first)
    }

    // ── horizontal extent ─────────────────────────────────────────────────

    @Test
    fun `horizontal range bleeds past the run by default`() {
        val (left, right) = UnderlineGeometry.strokeHorizontalRange(50f, 200f)
        assertEquals(48f, left)
        assertEquals(202f, right)
    }

    @Test
    fun `bleed can be disabled`() {
        val (left, right) = UnderlineGeometry.strokeHorizontalRange(50f, 200f, bleedPx = 0f)
        assertEquals(50f, left)
        assertEquals(200f, right)
    }

    @Test
    fun `a negative bleed is ignored`() {
        val (left, right) = UnderlineGeometry.strokeHorizontalRange(50f, 200f, bleedPx = -10f)
        assertEquals(50f, left)
        assertEquals(200f, right)
    }

    @Test
    fun `non-finite horizontal metrics degrade to zero instead of NaN`() {
        val (left, right) = UnderlineGeometry.strokeHorizontalRange(Float.NaN, Float.NaN)
        assertEquals(0f, left)
        assertEquals(0f, right)
    }

    // ── dash pattern ──────────────────────────────────────────────────────

    @Test
    fun `solid style has no dash pattern`() {
        assertNull(UnderlineGeometry.dashIntervalsOrNull(LineStyle.SOLID))
        assertNull(UnderlineGeometry.svgDashArrayOrNull(LineStyle.SOLID))
    }

    @Test
    fun `dashed style exposes a dash pattern`() {
        val intervals = UnderlineGeometry.dashIntervalsOrNull(LineStyle.DASHED)
        assertNotNull(intervals)
        assertEquals(UnderlineGeometry.DASH_ON_PX, intervals!!.first)
        assertEquals(UnderlineGeometry.DASH_OFF_PX, intervals.second)
    }

    @Test
    fun `svg dash array matches the canvas dash intervals`() {
        // The foliate track draws an SVG line; it must not drift from the
        // native Canvas pattern.
        val (on, off) = UnderlineGeometry.dashIntervalsOrNull(LineStyle.DASHED)!!
        assertEquals("$on $off", UnderlineGeometry.svgDashArrayOrNull(LineStyle.DASHED))
    }

    @Test
    fun `dash intervals are positive`() {
        val (on, off) = UnderlineGeometry.dashIntervalsOrNull(LineStyle.DASHED)!!
        assertTrue(on > 0f)
        assertTrue(off > 0f)
    }
}
