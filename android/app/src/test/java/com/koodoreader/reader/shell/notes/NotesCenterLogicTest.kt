package com.koodoreader.reader.shell.notes

import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.engine.annotate.AnnotationKind
import com.koodoreader.reader.shell.NoteListItem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NotesCenterLogicTest {

    private fun item(key: String, book: String, kind: AnnotationKind, text: String, note: String = "", chapter: String = "第一章") =
        NoteListItem(key, book, kind, text, note, chapter = chapter, percentage = "", cfi = null)

    @Test
    fun `kind filter keeps highlights with thoughts under highlights and thoughts under notes`() {
        val h = item("1", "b1", AnnotationKind.HIGHLIGHT, "纯划线内容")
        val n = item("2", "b1", AnnotationKind.NOTE, "原文", note = "我的想法")
        val standalone = item("4", "b1", AnnotationKind.NOTE, "", note = "纯想法")
        val b = item("3", "b1", AnnotationKind.BOOKMARK, "").copy(label = "书签1")
        val all = listOf(h, n, b, standalone)

        assertEquals(listOf("1", "2", "4"), all.filter { NoteKindFilter.HIGHLIGHT.matches(it) }.map { it.key })
        assertEquals(listOf("2", "4"), all.filter { NoteKindFilter.NOTE.matches(it) }.map { it.key })
        assertEquals(listOf("3"), all.filter { NoteKindFilter.BOOKMARK.matches(it) }.map { it.key })
        assertEquals(4, all.filter { NoteKindFilter.ALL.matches(it) }.size)
    }

    @Test
    fun `search is AND over terms and groupByBook defaults to newest activity first`() {
        val items = listOf(
            item("1700000000001", "b1", AnnotationKind.HIGHLIGHT, "孔子论仁"),
            item("1700000000005", "b1", AnnotationKind.HIGHLIGHT, "孟子论仁"),
            item("1700000000003", "b2", AnnotationKind.HIGHLIGHT, "康德道德哲学"),
        )
        val books = listOf(BookEntity(key = "b1", name = "论语"), BookEntity(key = "b2", name = "道德形而上学"))
        assertEquals(1, NotesCenterLogic.search(items, "孔子 仁").size)
        assertTrue(NotesCenterLogic.search(items, "康德 仁").isEmpty())

        val groups = NotesCenterLogic.groupByBook(items, books)
        assertEquals(2, groups.size)
        // b1 has the newest note (millis 5 > 3), so it leads even with fewer/same counts.
        assertEquals("b1", groups[0].bookKey)
        assertEquals(2, groups[0].count)
        assertEquals("论语", groups[0].bookTitle)
        assertEquals("b2", groups[1].bookKey)
        assertEquals(listOf("1700000000005", "1700000000001"), groups[0].items.map { it.key })
    }

    @Test
    fun `plain text export includes excerpt note and book title once`() {
        val items = listOf(
            item("1", "b1", AnnotationKind.HIGHLIGHT, "原文一", note = "想法一", chapter = "序"),
            item("2", "b1", AnnotationKind.HIGHLIGHT, "原文二", chapter = "一"),
        )
        val text = NotesCenterLogic.plainText(items, bookTitle = "测试书")
        assertEquals(1, text.split("测试书").size - 1)
        assertTrue(text.contains("原文一\n想法一"))
        assertTrue(text.contains("原文二"))
        assertFalse(text.contains("测试书\n\n测试书"))
    }
}
