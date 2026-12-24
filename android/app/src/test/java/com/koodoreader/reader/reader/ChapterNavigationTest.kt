package com.koodoreader.reader.reader

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ChapterNavigationTest {

    private val entries = listOf(
        ChapterNavigation.Entry("前言", "OEBPS/a.html", "epubcfi(/6/2!)", 1),
        ChapterNavigation.Entry("第一章 总论", "OEBPS/b.html", "epubcfi(/6/4!)", 1),
        ChapterNavigation.Entry("一　小节一", "OEBPS/b.html#s1", "epubcfi(/6/4!,/2)", 2),
        ChapterNavigation.Entry("二　小节二", "OEBPS/b.html#s2", "epubcfi(/6/4!,/4)", 2),
        ChapterNavigation.Entry("第二章 进展", "OEBPS/c.html", "epubcfi(/6/6!)", 1),
    )

    @Test
    fun next_chapter_skips_level2_subsections() {
        val next = ChapterNavigation.adjacentTarget(entries, "一　小节一", "epubcfi(/6/4!,/2,/6)", forward = true)
        assertEquals("第二章 进展", next?.title)
        assertEquals("OEBPS/c.html", next?.href)
    }

    @Test
    fun prev_chapter_jumps_to_previous_level1() {
        val prev = ChapterNavigation.adjacentTarget(entries, "第二章 进展", "epubcfi(/6/6!)", forward = false)
        assertEquals("第一章 总论", prev?.title)
    }

    @Test
    fun boundaries_return_null_when_no_next_or_prev_chapter() {
        assertNull(ChapterNavigation.adjacentTarget(entries, "第二章 进展", "epubcfi(/6/6!)", forward = true))
        assertNull(ChapterNavigation.adjacentTarget(entries, "前言", "epubcfi(/6/2!)", forward = false))
    }
}
