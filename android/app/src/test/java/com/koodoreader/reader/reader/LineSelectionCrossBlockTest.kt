package com.koodoreader.reader.reader

import com.koodoreader.core.common.Utf16Clusters
import com.koodoreader.engine.layout.LayoutLine
import com.koodoreader.engine.layout.LayoutPosition
import com.koodoreader.engine.layout.TextAlign
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LineSelectionCrossBlockTest {

    private fun cp(v: Int): String = String(Character.toChars(v))

    private fun line(text: String, localStart: Int, blockIndex: Int, y: Float): LayoutLine = LayoutLine(
        page = 0, column = 0, position = LayoutPosition(0, blockIndex, localStart), blockIndex = blockIndex,
        text = text, start = localStart, end = localStart + text.length, fontSizePx = 10f, indentPx = 0f,
        x = 0f, y = y, width = 200f, height = 20f, baselineY = 15f, align = TextAlign.LEFT,
        justifyStretchPx = 0f, wordGaps = 0, forced = false,
    )

    private val measure: (LayoutLine, String) -> Float = { _, t -> t.length * 10f }

    @Test
    fun `global lineStartOf prevents cross block offset collisions in excerpt`() {
        val ext = cp(0x20000)
        // Two blocks on same page both have block-local line.start = 0.
        val l0 = line("abc", 0, 0, y = 0f)
        val l1 = line("${ext}汉", 0, 1, y = 30f)
        val lines = listOf(l0, l1)
        val c = LineSelectionController(lineStartOf = { l -> if (l.blockIndex == 0) 0 else 100 })
        // Select the two characters in block 1 (global offsets [100, 103)).
        c.setRange(100, 103)
        assertEquals(ext + "汉", c.excerpt(lines), "excerpt must slice block 1, not block 0 with overlapping local offsets")
        val vis = c.visuals(lines, measure)
        assertTrue(vis != null)
        assertEquals(1, vis!!.rects.size, "only block 1's line should be highlighted")
        assertEquals(30f, vis.rects[0].top, 0.001f)
    }

    @Test
    fun `handle drag on supplementary text never produces unpaired surrogate slices`() {
        val ext = cp(0x20000)
        val l1 = line(ext + "汉字", 0, 0, y = 0f)
        val lines = listOf(l1)
        val c = LineSelectionController()
        assertTrue(c.startLongPressAt(lines, 5f, 10f, measure), "long press on Ext B must succeed")
        assertEquals(ext, c.excerpt(lines), "initial long press must select exactly the whole Ext B ideograph")

        // Try to drag end handle into the middle of a surrogate pair / next char by tiny offsets.
        for (x in listOf(1f, 3f, 7f, 11f, 15f, 19f, 25f)) {
            c.dragHandleTo(isStartHandle = false, lines = lines, x = x, y = 10f, measure = measure)
            val out = c.excerpt(lines)
            assertTrue(Utf16Clusters.hasOnlyWellFormedSurrogates(out), "excerpt after handle drag at x=$x must be well formed")
            assertTrue(out.isNotEmpty(), "selection must never collapse to empty")
        }
    }
}
