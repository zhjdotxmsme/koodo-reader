package com.koodoreader.engine.layout

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HtmlFlattenerDisableAuthorCssTest {

    @Test
    fun `disableAuthorCss ignores author class and inline rules`() {
        val html = """
            <style>.hidden { display: none; }</style>
            <p>visible</p>
            <p class="hidden" style="font-size: 2em">hidden</p>
        """.trimIndent()

        val withCss = HtmlFlattener.DEFAULT.flatten(html, href = "x.xhtml")
        assertEquals(1, withCss.blocks.size, "author CSS hides the second paragraph")

        val noCss = HtmlFlattener.DEFAULT.flatten(
            html,
            href = "x.xhtml",
            disableAuthorCss = true,
        )
        assertEquals(2, noCss.blocks.size, "with author CSS disabled both paragraphs appear")
        assertEquals("hidden", noCss.blocks[1].text)
        assertEquals(ParagraphStyle.DEFAULT, noCss.blocks[1].style)
    }

    @Test
    fun `disableAuthorCss ignores linked and embedded stylesheets`() {
        val html = """
            <style>.red { color: red; }</style>
            <p class="red" style="font-size: 2em">text</p>
        """.trimIndent()

        val withCss = HtmlFlattener.DEFAULT.flatten(html, href = "x.xhtml")
        val withStyle = withCss.blocks.single().style
        assertTrue(withStyle.fontSizeScale != 1.0f) {
            "author CSS should affect style: $withStyle"
        }

        val noCss = HtmlFlattener.DEFAULT.flatten(
            html,
            href = "x.xhtml",
            css = ".red { font-size: 2em; }",
            disableAuthorCss = true,
        )
        val defaultStyle = noCss.blocks.single().style
        assertEquals(ParagraphStyle.DEFAULT, defaultStyle)
        assertEquals("text", noCss.blocks.single().text)
    }

    @Test
    fun `structural headings stay styled when author CSS is disabled`() {
        val html = "<h1 style=\"font-size: 0.5em\">Title</h1>"

        val noCss = HtmlFlattener.DEFAULT.flatten(
            html,
            href = "x.xhtml",
            disableAuthorCss = true,
        )
        val style = noCss.blocks.single().style
        // Heading preset must survive, but the inline scale must not.
        assertEquals(1.5f, style.fontSizeScale)
    }
}
