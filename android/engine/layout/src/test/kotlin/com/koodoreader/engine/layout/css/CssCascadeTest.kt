package com.koodoreader.engine.layout.css

import com.koodoreader.engine.layout.TextAlign
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

class CssCascadeTest {

    @Test
    fun `inline style overrides external rule`() {
        val rules = CssParser.parse("p { font-size: 18px; color: #111; }")
        val element = CssElement(tag = "p", inline = "font-size: 22px")
        assertEquals(22f, CssCascade.styleFor(element, rules).fontSizePx)
    }

    @Test
    fun `bad rule does not hide following valid rule`() {
        val rules = CssParser.parse("p { ??? } h1 { text-align: center; }")
        assertEquals(1, rules.size)
        assertEquals("h1", rules.single().selector)
    }

    @Test
    fun `class selector applies to matching element`() {
        val rules = CssParser.parse(".lead { font-size: 20px; }")
        val element = CssElement(tag = "p", classes = setOf("lead"))
        assertEquals(20f, CssCascade.styleFor(element, rules).fontSizePx)
    }

    @Test
    fun `display none is surfaced`() {
        val rules = CssParser.parse("p.hidden { display: none; }")
        val element = CssElement(tag = "p", classes = setOf("hidden"))
        assertEquals(true, CssCascade.styleFor(element, rules).displayNone)
    }

    @Test
    fun `text-align maps to enum`() {
        val rules = CssParser.parse("h1 { text-align: center; }")
        val element = CssElement(tag = "h1")
        // The engine has centre column maths now, so a centred heading is
        // centred rather than degraded to left.
        assertEquals(TextAlign.CENTER, CssCascade.styleFor(element, rules).textAlign)
    }

    @Test
    fun `every css alignment value maps to its own enum`() {
        val cases = mapOf(
            "left" to TextAlign.LEFT,
            "right" to TextAlign.RIGHT,
            "center" to TextAlign.CENTER,
            "justify" to TextAlign.JUSTIFY,
        )
        for ((css, expected) in cases) {
            val rules = CssParser.parse("p { text-align: $css; }")
            val element = CssElement(tag = "p")
            assertEquals(expected, CssCascade.styleFor(element, rules).textAlign, "css=$css")
        }
    }
}
