package com.koodoreader.engine.layout

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SelectionGeometryTest {

    private val mono: (LayoutLine, String) -> Float = { _, text -> text.length * 10f }

    private fun line(text: String, start: Int, y: Float, x: Float = 20f, width: Float = text.length * 10f) =
        LayoutLine(
            page = 0,
            column = 0,
            position = LayoutPosition(0, 0, start),
            blockIndex = 0,
            text = text,
            start = start,
            end = start + text.length,
            fontSizePx = 20f,
            indentPx = 0f,
            x = x,
            y = y,
            width = width,
            height = 30f,
            baselineY = 24f,
            align = TextAlign.LEFT,
            justifyStretchPx = 0f,
            wordGaps = 0,
            forced = false,
        )

    @Test
    fun `initial word range matches Reeden word-at-point rules`() {
        assertEquals(2 to 3, SelectionGeometry.initialWordRange("陶寺的兴衰", 2))
        assertEquals(0 to 5, SelectionGeometry.initialWordRange("hello world", 2))
        assertEquals(6 to 11, SelectionGeometry.initialWordRange("hello world", 8))
        // Touch right after a Latin word expands that word.
        assertEquals(0 to 5, SelectionGeometry.initialWordRange("hello, world", 5))
        assertNull(SelectionGeometry.initialWordRange("", 0))
        assertNotNull(SelectionGeometry.initialWordRange("。", 0))
    }

    @Test
    fun `charXAt and localOffsetAtX are exact inverses`() {
        val l = line("abcdef", 0, 10f, x = 20f, width = 180f)
        assertEquals(20f, SelectionGeometry.charXAt(l, 0, mono))
        assertEquals(200f, SelectionGeometry.charXAt(l, 6, mono))
        for (i in 0..6) {
            val x = SelectionGeometry.charXAt(l, i, mono)
            assertEquals(i, SelectionGeometry.localOffsetAtX(l, x, mono), "offset $i")
        }
    }

    @Test
    fun `cross-line selection builds ordered rects and Reeden handle anchors`() {
        val lines = listOf(
            line("abcdef", 0, y = 100f),
            line("ghijkl", 6, y = 136f),
        )
        val v = SelectionGeometry.visualsForRange(lines, 3, 9, mono)!!
        assertEquals(2, v.rects.size)
        assertEquals(50f, v.rects[0].left)
        assertEquals(80f, v.rects[0].right)
        assertEquals(20f, v.rects[1].left)
        assertEquals(50f, v.rects[1].right)
        // Start handle anchors at start x on first line top; end handle at end x on last line bottom.
        assertEquals(50f, v.start.x)
        assertEquals(100f, v.start.lineTop)
        assertEquals(50f, v.end.x)
        assertEquals(166f, v.end.lineBottom)
        assertEquals(100f, v.bounds.top)
        assertEquals(166f, v.bounds.bottom)
    }

    @Test
    fun `multi-column lines are ordered by column before y`() {
        val leftCol = line("abcd", 0, y = 50f)
        val rightCol = line("efgh", 4, y = 10f).copy(column = 1)
        val v = SelectionGeometry.visualsForRange(listOf(rightCol, leftCol), 2, 6, mono)!!
        assertEquals(leftCol.y, v.start.lineTop, "start comes from column 0 even though its y is larger")
        assertEquals(rightCol.y + rightCol.height, v.end.lineBottom)
        assertEquals(2, v.rects.size)
        assertEquals(v.rects[0].top, v.start.lineTop)
    }

    @Test
    fun `drag and handle clamps never produce an empty range`() {
        assertEquals(2 to 8, SelectionGeometry.adjustedRangeForDrag(5, 8, 2))
        assertEquals(5 to 12, SelectionGeometry.adjustedRangeForDrag(5, 8, 12))
        assertEquals(5 to 8, SelectionGeometry.adjustedRangeForDrag(5, 8, 6))
        assertEquals(7 to 8, SelectionGeometry.clampHandleDrag(true, 20, 5, 8))
        assertEquals(5 to 6, SelectionGeometry.clampHandleDrag(false, 2, 5, 8))
        assertTrue(SelectionGeometry.clampHandleDrag(true, 0, 5, 8).first < 8)
    }

    @Test
    fun `lineAtPoint ignores taps in the outer page margin`() {
        val l = line("abcd", 0, y = 100f, x = 40f, width = 40f)
        assertEquals(l, SelectionGeometry.lineAtPoint(listOf(l), 50f, 110f))
        assertNull(SelectionGeometry.lineAtPoint(listOf(l), 2f, 110f))
        assertNull(SelectionGeometry.lineAtPoint(listOf(l), 50f, 30f))
    }
}
