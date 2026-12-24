package com.koodoreader.engine.layout

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HtmlEntitiesRareCharTest {

    @Test
    fun `supplementary numeric hex entities decode to full surrogate pairs`() {
        val bExt = String(Character.toChars(0x20000))
        val biang = String(Character.toChars(0x30EDE))
        val extB2 = String(Character.toChars(0x2A6A5))
        assertEquals(bExt, HtmlEntities.decode("&#x20000;"))
        assertEquals(bExt, HtmlEntities.decode("&#X20000;"))
        assertEquals(bExt, HtmlEntities.decode("&#x20000"), "semicolon-less numeric reference still supported")
        assertEquals(bExt, HtmlEntities.decode("&#131072;"))
        assertEquals(biang, HtmlEntities.decode("&#x30EDE;"))
        assertEquals(bExt + extB2, HtmlEntities.decode("&#x20000;&#x2A6A5;"), "two Ext B entities must decode to 4 UTF-16 units")
    }

    @Test
    fun `entities decode inside surrounding markup without breaking offsets`() {
        val bExt = String(Character.toChars(0x20000))
        val html = "<p>前&#x20000;后&#x30EDE;尾</p>"
        val blocks = DefaultHtmlFlattener().blocks(html)
        val text = blocks.joinToString("") { it.text }
        assertTrue(text.contains("前" + bExt + "后"), "flattened text must contain whole Ext B char: $text")
    }

    @Test
    fun `invalid code points and unknown entities keep legacy tolerant behaviour`() {
        assertEquals("�", HtmlEntities.decode("&#xD800;"), "surrogate numeric reference maps to U+FFFD")
        assertEquals("�", HtmlEntities.decode("&#55296;"), "decimal high surrogate maps to U+FFFD")
        assertEquals("�", HtmlEntities.decode("&#x110000;"), "above U+10FFFF maps to U+FFFD")
        assertEquals("&notAnEntity;", HtmlEntities.decode("&notAnEntity;"), "unknown named entity passes through")
        assertEquals("&#xZZZZ;", HtmlEntities.decode("&#xZZZZ;"), "malformed hex passes through")
        assertEquals(" ", HtmlEntities.decode("&nbsp;"), "nbsp must stay U+00A0 non-breaking space")
        assertEquals("A\uFFFD", HtmlEntities.decode("A&#xD800;"))
    }
}
