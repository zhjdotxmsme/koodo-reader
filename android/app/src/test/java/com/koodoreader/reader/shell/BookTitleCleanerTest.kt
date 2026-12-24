package com.koodoreader.reader.shell

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BookTitleCleanerTest {

    @Test
    fun strips_long_promotional_trailing_brackets_from_tuoba_title() {
        val raw = "拓跋史探（修订本）【三联出品！豆瓣9.6！田余庆先生力作！研究北魏史必读书！】"
        val c = BookTitleCleaner.clean(raw)
        assertEquals("拓跋史探（修订本）", c.main)
        assertTrue(c.promo!!.contains("豆瓣9.6"))
        assertEquals("拓跋史探（修订本）", BookTitleCleaner.shortTitle(raw))
    }

    @Test
    fun keeps_short_parenthetical_edition_notes_and_leading_brackets() {
        assertEquals("中国历史（修订版）", BookTitleCleaner.clean("中国历史（修订版）").main)
        // Leading bracket prefix is part of the series label — never strip it.
        assertEquals("【全三册】明朝那些事儿", BookTitleCleaner.clean("【全三册】明朝那些事儿").main)
        // Short meaningful tag like 【完】 must not be mistaken for promo blurb.
        assertEquals("活着【完】", BookTitleCleaner.clean("活着【完】").main)
    }

    @Test
    fun blank_and_unbracketed_titles_pass_through_cleanly() {
        assertEquals("", BookTitleCleaner.clean(null).main)
        assertEquals("", BookTitleCleaner.clean("   ").main)
        assertEquals("南明史", BookTitleCleaner.clean("  南明史  ").main)
        assertNull(BookTitleCleaner.clean("南明史").promo)
    }
}
