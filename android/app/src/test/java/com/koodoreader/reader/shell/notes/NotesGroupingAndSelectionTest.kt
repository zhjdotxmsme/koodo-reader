package com.koodoreader.reader.shell.notes

import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.engine.annotate.AnnotationKind
import com.koodoreader.reader.shell.NoteKindSemantics
import com.koodoreader.reader.shell.NoteListItem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NotesGroupingAndSelectionTest {

    private fun item(
        key: String,
        book: String = "b1",
        kind: AnnotationKind = AnnotationKind.HIGHLIGHT,
        text: String = "原文",
        note: String = "",
        label: String = "",
        pct: String = "0.1",
        chapterIndex: Long? = 1L,
        date: String? = null,
        tags: List<String> = emptyList(),
    ) = NoteListItem(
        key = key,
        bookKey = book,
        kind = kind,
        selectedText = text,
        noteText = note,
        label = label,
        chapter = "第${chapterIndex ?: 0}章",
        percentage = pct,
        cfi = null,
        date = date,
        tags = tags,
        chapterIndex = chapterIndex,
    )

    @Test
    fun `NEWEST groupByBook sorts groups by latest note desc and items newest first`() {
        val items = listOf(
            item("1700000000010", book = "b1"),
            item("1700000000030", book = "b2"),
            item("1700000000020", book = "b1"),
            item("1700000000005", book = "b3"),
            item("1700000000040", book = "b2"),
        )
        val books = listOf(
            BookEntity(key = "b1", name = "书一"),
            BookEntity(key = "b2", name = "书二"),
            BookEntity(key = "b3", name = "书三"),
        )
        val groups = NotesCenterLogic.groupByBook(items, books, order = NoteOrderOption.NEWEST)
        assertEquals(listOf("b2", "b1", "b3"), groups.map { it.bookKey })
        assertEquals(listOf("1700000000040", "1700000000030"), groups[0].items.map { it.key })
        assertEquals(listOf("1700000000020", "1700000000010"), groups[1].items.map { it.key })
    }

    @Test
    fun `OLDEST groupByBook sorts groups by earliest note asc and items oldest first`() {
        val items = listOf(
            item("1700000000010", book = "b1"),
            item("1700000000030", book = "b2"),
            item("1700000000005", book = "b2"),
            item("1700000000020", book = "b1"),
        )
        val books = listOf(BookEntity(key = "b1", name = "书一"), BookEntity(key = "b2", name = "书二"))
        val groups = NotesCenterLogic.groupByBook(items, books, order = NoteOrderOption.OLDEST)
        // b2 earliest is 5, b1 earliest is 10 -> b2 first.
        assertEquals(listOf("b2", "b1"), groups.map { it.bookKey })
        assertEquals(listOf("1700000000005", "1700000000030"), groups[0].items.map { it.key })
        assertEquals(listOf("1700000000010", "1700000000020"), groups[1].items.map { it.key })
    }

    @Test
    fun `POSITION groupByBook sorts groups and items by book position`() {
        val items = listOf(
            item("k3", book = "b1", pct = "0.9", chapterIndex = 9L),
            item("k1", book = "b1", pct = "0.1", chapterIndex = 1L),
            item("k5", book = "b2", pct = "0.5", chapterIndex = 5L),
            item("kb", book = "b2", kind = AnnotationKind.BOOKMARK, text = "", label = "书签", pct = "0.2", chapterIndex = null),
        )
        val books = listOf(BookEntity(key = "b1", name = "书一"), BookEntity(key = "b2", name = "书二"))
        val groups = NotesCenterLogic.groupByBook(items, books, order = NoteOrderOption.POSITION)
        assertEquals(listOf("b1", "b2"), groups.map { it.bookKey })
        assertEquals(listOf("k1", "k3"), groups[0].items.map { it.key })
        // POSITION keeps chaptered items first and bookmark (null chapterIndex) after them.
        assertEquals(listOf("k5", "kb"), groups[1].items.map { it.key })
    }

    @Test
    fun `POSITION groupByBook bookmark-only groups fall back to percentage instead of sinking`() {
        val items = listOf(
            item("kbLate", book = "bLate", kind = AnnotationKind.BOOKMARK, text = "", label = "后", pct = "0.8", chapterIndex = null),
            item("kbEarly", book = "bEarly", kind = AnnotationKind.BOOKMARK, text = "", label = "先", pct = "0.1", chapterIndex = null),
        )
        val books = listOf(BookEntity(key = "bLate", name = "后书"), BookEntity(key = "bEarly", name = "先书"))
        val groups = NotesCenterLogic.groupByBook(items, books, order = NoteOrderOption.POSITION)
        assertEquals(listOf("bEarly", "bLate"), groups.map { it.bookKey })
    }

    @Test
    fun `DEFAULT groupByBook puts most recently annotated book first and mixes bookmarks by position`() {
        val bookmark = item(
            "1700000000015",
            kind = AnnotationKind.BOOKMARK,
            text = "",
            label = "中间书签",
            pct = "0.2",
            chapterIndex = null,
        )
        val lateNote = item("1700000000030", text = "后段划线", pct = "0.3", chapterIndex = 3L)
        val earlyNote = item("1700000000010", text = "前段划线", pct = "0.1", chapterIndex = 1L)
        val otherBook = item("1700000000005", book = "b2", text = "别的书", pct = "0.1", chapterIndex = 1L)

        val items = listOf(lateNote, bookmark, earlyNote, otherBook)
        val books = listOf(BookEntity(key = "b1", name = "主书"), BookEntity(key = "b2", name = "别的书"))
        val groups = NotesCenterLogic.groupByBook(items, books, order = NoteOrderOption.DEFAULT)

        // b1 latest millis = 30 > b2 latest = 5 -> b1 first even though b2 would tie on count.
        assertEquals(listOf("b1", "b2"), groups.map { it.bookKey })
        // Bookmark (pct 0.2) sits between 0.1 and 0.3 instead of being appended after all notes.
        assertEquals(listOf("1700000000010", "1700000000015", "1700000000030"), groups[0].items.map { it.key })
    }

    @Test
    fun `groupByBook query filters before grouping and search titles work`() {
        val items = listOf(
            item("1700000000001", book = "b1", text = "苹果"),
            item("1700000000002", book = "b2", text = "香蕉"),
        )
        val books = listOf(BookEntity(key = "b1", name = "水果百科"), BookEntity(key = "b2", name = "航天"))
        val byText = NotesCenterLogic.groupByBook(items, books, query = "香蕉")
        assertEquals(listOf("b2"), byText.map { it.bookKey })
        val byTitle = NotesCenterLogic.groupByBook(items, books, query = "水果")
        assertEquals(listOf("b1"), byTitle.map { it.bookKey })
    }

    @Test
    fun `selectedFromAll resolves against unfiltered pool and keeps selected count equal`() {
        val items = listOf(
            item("1700000000001", kind = AnnotationKind.HIGHLIGHT, text = "划线A", tags = listOf("哲学")),
            item("1700000000002", kind = AnnotationKind.HIGHLIGHT, text = "划线B", tags = listOf("历史")),
            item("1700000000003", kind = AnnotationKind.HIGHLIGHT, text = "划线C", tags = listOf("哲学")),
            item("1700000000004", kind = AnnotationKind.BOOKMARK, text = "", label = "书签D"),
        )
        val selectedKeys = setOf(items[1].uiKey, items[3].uiKey)
        val selected = NotesCenterLogic.selectedFromAll(items, selectedKeys)
        assertEquals(2, selected.size)
        assertEquals(selectedKeys.size, selected.size)
        assertEquals(selectedKeys, selected.map { it.uiKey }.toSet())

        // Even when a narrower filtered list would only contain 1 of them, unfiltered resolution keeps both.
        val filteredOnly = items.filter { "哲学" in it.tags }
        assertEquals(0, filteredOnly.count { it.uiKey in selectedKeys })
        assertEquals(2, NotesCenterLogic.selectedFromAll(items, selectedKeys).size)
        assertTrue(NotesCenterLogic.selectedFromAll(items, emptySet()).isEmpty())
    }

    @Test
    fun `selectedFromAll uses uiKey so same raw key across kinds never cross-selects`() {
        val note = item("1700000000999", kind = AnnotationKind.HIGHLIGHT, text = "同key笔记")
        val bookmark = item("1700000000999", kind = AnnotationKind.BOOKMARK, text = "", label = "同key书签")
        assertEquals(note.key, bookmark.key)
        val onlyBookmark = NotesCenterLogic.selectedFromAll(listOf(note, bookmark), setOf(bookmark.uiKey))
        assertEquals(listOf(bookmark), onlyBookmark)
    }

    @Test
    fun `reviews scope and book header count share NoteKindSemantics`() {
        val pureHighlight = item("1700000000001", kind = AnnotationKind.HIGHLIGHT, text = "纯划线")
        val highlightWithThought = item("1700000000002", kind = AnnotationKind.NOTE, text = "带原文", note = "批注")
        val standaloneThought = item("1700000000003", kind = AnnotationKind.NOTE, text = "", note = "纯书评想法")
        val bookmark = item("1700000000004", kind = AnnotationKind.BOOKMARK, text = "", label = "书签")
        val items = listOf(pureHighlight, highlightWithThought, standaloneThought, bookmark)

        val reviews = items.filter { NoteKindSemantics.isStandaloneThought(it) }
        assertEquals(listOf(standaloneThought), reviews)

        val headerCount = items.count { NoteKindSemantics.isHighlight(it) }
        assertEquals(2, headerCount, "纯想法与书签均不计入划线，纯划线与带原文想法计入划线")
        assertTrue(NoteKindSemantics.isHighlight(pureHighlight))
        assertTrue(NoteKindSemantics.isHighlight(highlightWithThought))
        assertFalse(NoteKindSemantics.isHighlight(standaloneThought))
        assertFalse(NoteKindSemantics.isHighlight(bookmark))
        assertFalse(NoteKindFilter.HIGHLIGHT.matches(standaloneThought))
        assertFalse(NoteKindFilter.BOOKMARK.matches(items.first()))
    }

    @Test
    fun `baseScopeItems subset invariant guarantees shown never exceeds total`() {
        val items = listOf(
            item("1", kind = AnnotationKind.HIGHLIGHT, text = "苹果", tags = listOf("t1")),
            item("2", kind = AnnotationKind.NOTE, text = "香蕉", note = "想法", tags = listOf("t2")),
            item("3", kind = AnnotationKind.BOOKMARK, text = "", label = "苹果书签", tags = listOf("t1")),
        )
        for (kindFilter in NoteKindFilter.entries) {
            val baseScopeItems = items.filter { kindFilter.matches(it) }
            for (tagFilter in listOf<String?>(null, "t1", "t2")) {
                for (query in listOf("", "苹果", "不存在")) {
                    val byTag = if (tagFilter == null) baseScopeItems else baseScopeItems.filter { tagFilter in it.tags }
                    val filtered = NotesCenterLogic.search(byTag, query)
                    assertTrue(filtered.size <= baseScopeItems.size)
                }
            }
        }
    }
}
