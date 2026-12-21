package com.koodoreader.reader.epubhost

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 引用卡片的纯文本布局：规范化、截断、署名。 */
class QuoteCardTextTest {

    @Test
    fun `empty quote yields null`() {
        assertNull(QuoteCardText.build("   ", "三体", "刘慈欣"))
        assertNull(QuoteCardText.build("", null, null))
    }

    @Test
    fun `whitespace is collapsed and trimmed`() {
        val content = QuoteCardText.build("  第一行\n\n第二行\t 结束  ", null, null)
        assertEquals("第一行 第二行 结束", content!!.quote)
    }

    @Test
    fun `long quotes are clipped with an ellipsis`() {
        val long = "字".repeat(QuoteCardText.MAX_QUOTE_CHARS + 50)
        val content = QuoteCardText.build(long, null, null)!!
        assertEquals(QuoteCardText.MAX_QUOTE_CHARS, content.quote.length)
        assertTrue(content.quote.endsWith("…"))
    }

    @Test
    fun `attribution joins title and author, skipping blanks`() {
        assertEquals("三体 · 刘慈欣", QuoteCardText.build("x", "三体", "刘慈欣")!!.attribution)
        assertEquals("三体", QuoteCardText.build("x", "三体", "  ")!!.attribution)
        assertEquals("", QuoteCardText.build("x", null, null)!!.attribution)
    }
}
