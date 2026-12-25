package com.koodoreader.reader.reader

import com.koodoreader.engine.layout.LayoutLine
import com.koodoreader.engine.layout.LayoutPosition
import com.koodoreader.engine.layout.TextAlign
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LineSelectionHandleRegressionTest {

    private val measure: (LayoutLine, String) -> Float = { _, t -> t.length * 10f }

    private fun line(
        text: String,
        start: Int,
        y: Float,
        page: Int = 0,
        blockIndex: Int = 0,
        x: Float = 30f,
    ) = LayoutLine(
        page = page,
        column = 0,
        position = LayoutPosition(1, blockIndex, start),
        blockIndex = blockIndex,
        text = text,
        start = start,
        end = start + text.length,
        fontSizePx = 10f,
        indentPx = 0f,
        x = x,
        y = y,
        width = text.length * 10f,
        height = 20f,
        baselineY = 15f,
        align = TextAlign.LEFT,
        justifyStretchPx = 0f,
        wordGaps = 0,
        forced = false,
    )

    @Test
    fun `scroll mode word selection on later page picks that page line not first page at same y`() {
        val page1Line0 = line("alpha beta", start = 0, y = 40f, page = 0)
        val page2Line3 = line("gamma delta", start = 0, y = 40f, page = 1)
        val lines = listOf(page1Line0, page2Line3)
        val c = LineSelectionController(
            lineStartOf = { l -> l.page * 1000 + l.start },
        )

        // Pointer at x = line.x(30) + 65 (inside 'delta' first char offset 6), Canvas-local coordinate.
        val ok = c.startWordSelectionInLine(page2Line3, page2Line3.x + 65f, measure)
        assertTrue(ok)
        assertEquals("delta", c.excerpt(lines), "must select 'delta' on page 1's line, not 'beta' on page 0's same-y line")
        assertEquals(1000 + 6 to 1000 + 11, c.start to c.end)
    }

    @Test
    fun `start handle dragged horizontally at exact lineTop stays on its own line`() {
        val l0 = line("first line words", start = 0, y = 100f)
        val l1 = line("second line words", start = 0, y = 120f, blockIndex = 1)
        val lines = listOf(l0, l1)
        val c = LineSelectionController(lineStartOf = { l -> if (l.blockIndex == 0) 0 else 100 })
        // Select "line" on l1 ("second line words" -> "line" starts at char 7).
        val ok = c.startWordSelectionInLine(l1, l1.x + 75f, measure)
        assertTrue(ok)
        assertEquals("line", c.excerpt(lines))

        // Probe Y exactly on l1.lineTop (120f); pure horizontal move left toward l1 start.
        c.dragHandleTo(isStartHandle = true, lines = lines, x = l1.x + 5f, y = l1.y, measure = measure)
        val out = c.excerpt(lines)
        assertTrue(out.contains("second") || out.startsWith("s"), "start handle must extend inside l1, not jump to l0 (got '$out')")
        assertTrue(c.start >= 100, "selection start offset must stay in block/line space of l1 (>=100), got ${c.start}")
    }

    @Test
    fun `end handle dragged horizontally at exact lineBottom stays on its own line`() {
        val l0 = line("first line words", start = 0, y = 100f)
        val l1 = line("second line words", start = 0, y = 120f, blockIndex = 1)
        val lines = listOf(l0, l1)
        val c = LineSelectionController(lineStartOf = { l -> if (l.blockIndex == 0) 0 else 100 })
        // Select "line" on l0 (start 6..10).
        assertTrue(c.startWordSelectionInLine(l0, l0.x + 65f, measure))
        assertEquals("line", c.excerpt(lines))

        // Probe Y exactly on l0.lineBottom (120f); move right within l0 to near end of l0.
        val l0Bottom = l0.y + l0.height
        c.dragHandleTo(isStartHandle = false, lines = lines, x = l0.x + 150f, y = l0Bottom, measure = measure)
        assertTrue(c.end <= l0.end, "end handle at l0.lineBottom must stay within l0 (end=${c.end}, l0.end=${l0.end})")
    }
}
