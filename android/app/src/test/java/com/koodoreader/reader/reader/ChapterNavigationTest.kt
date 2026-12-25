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

    @Test
    fun part_level1_chapters_level2_next_chapter_does_not_skip_to_next_part() {
        val toc = listOf(
            ChapterNavigation.Entry("第一部", "p1.xhtml", "epubcfi(/6/2!)", 1),
            ChapterNavigation.Entry("第一章", "c1.xhtml", "epubcfi(/6/4!)", 2),
            ChapterNavigation.Entry("第二章", "c2.xhtml", "epubcfi(/6/6!)", 2),
            ChapterNavigation.Entry("第二部", "p2.xhtml", "epubcfi(/6/8!)", 1),
            ChapterNavigation.Entry("第一章", "p2c1.xhtml", "epubcfi(/6/10!)", 2),
        )
        val next1 = ChapterNavigation.adjacentTarget(toc, "第一章", "epubcfi(/6/4!,/4/2:3)", true, currentSpineIndex = 1)
        assertEquals("第二章", next1?.title)
        assertEquals("c2.xhtml", next1?.href)

        // Last chapter of Part 1 goes to first chapter of Part 2 (L2 sibling), NOT Part 2 heading.
        val nextAcross = ChapterNavigation.adjacentTarget(toc, "第二章", "epubcfi(/6/6!,/2/2:0)", true, currentSpineIndex = 2)
        assertEquals("p2c1.xhtml", nextAcross?.href)

        val prevAcross = ChapterNavigation.adjacentTarget(toc, "第一章", "epubcfi(/6/10!,/2/2:0)", false, currentSpineIndex = 4)
        assertEquals("c2.xhtml", prevAcross?.href)

        // Previous from very first chapter never lands on enclosing Part heading.
        assertNull(ChapterNavigation.adjacentTarget(toc, "第一章", "epubcfi(/6/4!)", false, currentSpineIndex = 1))
    }

    @Test
    fun boundary_state_distinguishes_chapter_ends_from_unknown_location() {
        assertEquals(
            ChapterNavigation.NavBoundary.AT_START_OR_END,
            ChapterNavigation.boundaryState(entries, "前言", "epubcfi(/6/2!)", forward = false),
        )
        assertEquals(
            ChapterNavigation.NavBoundary.AT_START_OR_END,
            ChapterNavigation.boundaryState(entries, "第二章 进展", "epubcfi(/6/6!)", forward = true),
        )
        assertEquals(
            ChapterNavigation.NavBoundary.FOUND,
            ChapterNavigation.boundaryState(entries, "前言", "epubcfi(/6/2!)", forward = true),
        )
        assertEquals(
            ChapterNavigation.NavBoundary.UNKNOWN,
            ChapterNavigation.boundaryState(entries, "不存在", "", forward = true),
        )
        assertEquals(
            ChapterNavigation.NavBoundary.UNKNOWN,
            ChapterNavigation.boundaryState(emptyList(), "", "", forward = true),
        )
    }

    @Test
    fun adjacent_index_by_id_jumps_descriptors_and_stops_at_bounds() {
        val ids = listOf("c0", "c1", "c2")
        assertEquals(1, ChapterNavigation.adjacentIndexById(ids, "c0", true))
        assertEquals(0, ChapterNavigation.adjacentIndexById(ids, "c1", false))
        assertNull(ChapterNavigation.adjacentIndexById(ids, "c0", false))
        assertNull(ChapterNavigation.adjacentIndexById(ids, "c2", true))
        assertNull(ChapterNavigation.adjacentIndexById(ids, "missing", true))
    }

    @Test
    fun duplicate_labels_use_first_match_or_matching_spine_index() {
        val toc = listOf(
            ChapterNavigation.Entry("重复标题", "v1.xhtml", "epubcfi(/6/2!)", 1),
            ChapterNavigation.Entry("中章", "mid.xhtml", "epubcfi(/6/4!)", 1),
            ChapterNavigation.Entry("重复标题", "v2.xhtml", "epubcfi(/6/6!)", 1),
        )
        assertEquals(0, ChapterNavigation.findCurrentIndex(toc, "重复标题", ""))
        assertEquals(2, ChapterNavigation.findCurrentIndex(toc, "重复标题", "", currentSpineIndex = 2))
    }
}
