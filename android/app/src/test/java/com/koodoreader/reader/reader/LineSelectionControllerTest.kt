package com.koodoreader.reader.reader

import com.koodoreader.engine.layout.LayoutLine
import com.koodoreader.engine.layout.LayoutPosition
import com.koodoreader.engine.layout.TextAlign
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LineSelectionControllerTest {

    private val measure: (LayoutLine, String) -> Float = { _, text -> text.length * 10f }

    private fun line(text: String, start: Int, y: Float, x: Float = 20f) = LayoutLine(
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
        width = text.length * 10f,
        height = 30f,
        baselineY = 24f,
        align = TextAlign.LEFT,
        justifyStretchPx = 0f,
        wordGaps = 0,
        forced = false,
    )

    @Test
    fun `long press selects word then drag extends and handles adjust`() {
        val lines = listOf(
            line("Hello world here", 0, y = 100f),
            line("second line text", 16, y = 140f),
        )
        val c = LineSelectionController()
        // Touch inside "world" (x=20+60+5 = 85).
        assertTrue(c.startLongPressAt(lines, 85f, 110f, measure))
        assertEquals("world", c.excerpt(lines))
        assertEquals(6 to 11, c.start to c.end)

        // Drag past end of line -> extends end only, anchor word kept.
        c.extendLongPressTo(lines, 190f, 110f, measure)
        assertTrue(c.excerpt(lines).startsWith("world"))

        // Handle drag start handle beyond end clamps to end-1.
        c.dragHandleTo(isStartHandle = true, lines = lines, x = 1000f, y = 110f, measure = measure)
        assertTrue(c.start < c.end)
        assertEquals(1, c.end - c.start)
    }

    @Test
    fun `cross-line excerpt joins lines cleanly`() {
        val lines = listOf(
            line("abcd", 0, y = 100f),
            line("efgh", 4, y = 140f),
        )
        val c = LineSelectionController()
        c.setRange(2, 6)
        assertEquals("cdef", c.excerpt(lines))
        val v = c.visuals(lines, measure)!!
        assertEquals(2, v.rects.size)
        c.clear()
        assertFalse(c.hasSelection)
    }
}
