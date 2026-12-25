package com.koodoreader.reader.shell

import com.koodoreader.engine.annotate.AnnotationKind
import com.koodoreader.engine.annotate.JsonValue
import com.koodoreader.engine.annotate.parseJson
import com.koodoreader.engine.annotate.toJsonString
import com.koodoreader.reader.shell.notes.NoteOrderOption
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NotesFixesTest {

    @Test
    fun `NoteTags JSON round trip preserves commas quotes backslashes and newlines`() {
        val tags = listOf(
            "R&D,100%",
            "say \"hi\"",
            "a\\nb",
            "line1\nline2",
            "“引用”",
        )
        val serialized = NoteTags.serialize(tags)
        assertNotNull(serialized)
        assertEquals(tags, NoteTags.parse(serialized))

        val parsed = parseJson(serialized!!)
        assertTrue(parsed is JsonValue.JsonArray, "serialized tags must be a JSON array: $serialized")

        val directJson = toJsonString(JsonValue.stringArray(tags))
        assertTrue(parseJson(directJson) is JsonValue.JsonArray)
        assertEquals(tags, NoteTags.parse(directJson))
    }

    @Test
    fun `NoteTags legacy comma separated fallback still parses`() {
        assertEquals(listOf("alpha", "beta"), NoteTags.parse("alpha, beta"))
        assertEquals(emptyList<String>(), NoteTags.parse(null))
        assertEquals("[]", NoteTags.serialize(emptyList()))
        assertEquals(emptyList<String>(), NoteTags.parse(NoteTags.serialize(emptyList())))
    }

    @Test
    fun `noteRowsToItems parses legacy comma tags and explicit empty array tag`() {
        val commaTagged = com.koodoreader.core.data.entity.NoteEntity(
            key = "1",
            bookKey = "b1",
            text = "摘录",
            notes = null,
            tag = "文学, 哲学",
        )
        val clearedTags = commaTagged.copy(key = "2", tag = "[]")
        val items = noteRowsToItems(listOf(commaTagged, clearedTags), emptyList())
        assertEquals(listOf("文学", "哲学"), items[0].tags)
        assertTrue(items[1].tags.isEmpty())
    }

    private fun noteItem(
        key: String,
        kind: AnnotationKind,
        chapter: String,
        chapterIndex: Long?,
        percentage: String = "0.0",
    ): NoteListItem = NoteListItem(
        key = key,
        bookKey = "book-1",
        kind = kind,
        selectedText = "excerpt",
        noteText = "",
        chapter = chapter,
        percentage = percentage,
        cfi = null,
        chapterIndex = chapterIndex,
    )

    @Test
    fun `POSITION order uses chapterIndex rather than chapter title string`() {
        val ch10 = noteItem("k10", AnnotationKind.HIGHLIGHT, "第10章", 10L, "0.10")
        val ch2 = noteItem("k2", AnnotationKind.HIGHLIGHT, "第2章", 2L, "0.20")
        val ch1 = noteItem("k1", AnnotationKind.HIGHLIGHT, "第1章", 1L, "0.30")
        val sorted = NoteOrderOption.POSITION.apply(listOf(ch10, ch2, ch1))
        assertEquals(listOf(1L, 2L, 10L), sorted.map { it.chapterIndex })
        assertEquals(listOf(ch1, ch2, ch10), sorted)
    }

    @Test
    fun `POSITION order puts null chapterIndex last and breaks ties by percentage`() {
        val later = noteItem("a", AnnotationKind.HIGHLIGHT, "第二章", 2L, "0.75")
        val earlier = noteItem("b", AnnotationKind.HIGHLIGHT, "第二章", 2L, "0.25")
        val bookmark = noteItem("c", AnnotationKind.BOOKMARK, "序章", null, "0.01")
        val sorted = NoteOrderOption.POSITION.apply(listOf(bookmark, later, earlier))
        assertEquals(listOf(earlier, later, bookmark), sorted)
    }

    @Test
    fun `uiKey distinguishes items with identical raw key across kinds`() {
        val highlight = noteItem("1700000000000", AnnotationKind.HIGHLIGHT, "第一章", 1L)
        val bookmark = noteItem("1700000000000", AnnotationKind.BOOKMARK, "第一章", null)
        assertEquals(highlight.key, bookmark.key)
        assertNotEquals(highlight.uiKey, bookmark.uiKey)
    }
}
