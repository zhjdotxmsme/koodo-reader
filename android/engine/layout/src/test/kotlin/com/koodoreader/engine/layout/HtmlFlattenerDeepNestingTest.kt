package com.koodoreader.engine.layout

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Deep-nesting regression: the sibling counters grow with the document, so a
 * decorative EPUB nested past any fixed depth still yields unique per-element
 * indexes (CFI addressing stays unambiguous).
 */
class HtmlFlattenerDeepNestingTest {

    @Test
    fun `sibling indexes stay unique past the old 64-layer cap`() {
        val depth = 200
        val html = buildString {
            append("<html><body>")
            repeat(depth) { append("<div>") }
            append("<p>deep text</p>")
            repeat(depth) { append("</div>") }
            append("</body></html>")
        }

        val blocks = HtmlFlattener.DEFAULT.flatten(html, 0, "ch1").blocks

        assertTrue(blocks.isNotEmpty(), "deep text must produce a block")
        assertEquals("deep text", blocks.last().text)
        // The <p> sits 200 levels down; its sibling index must be 1 (it is the
        // first child of its parent div) and must have been counted in a real
        // slot — a capped counter would have wrapped long before depth 200.
        assertEquals(1, blocks.last().elementIndex)
    }

    @Test
    fun `siblings at depth are counted separately`() {
        val html = buildString {
            append("<html><body>")
            repeat(70) { append("<div>") }
            append("<p>first</p><p>second</p><p>third</p>")
            repeat(70) { append("</div>") }
            append("</body></html>")
        }

        val blocks = HtmlFlattener.DEFAULT.flatten(html, 0, "ch1").blocks

        assertEquals(listOf("first", "second", "third"), blocks.map { it.text })
        assertEquals(listOf(1, 2, 3), blocks.map { it.elementIndex })
    }
}
