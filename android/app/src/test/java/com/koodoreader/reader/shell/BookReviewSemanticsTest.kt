package com.koodoreader.reader.shell

import com.koodoreader.core.data.entity.NoteEntity
import com.koodoreader.engine.annotate.AnnotationKind
import com.koodoreader.reader.shell.notes.BOOK_REVIEW_TAG
import com.koodoreader.reader.shell.notes.buildBookReviewEntity
import com.koodoreader.reader.shell.notes.isBookReviewNote
import com.koodoreader.reader.shell.notes.isStandaloneReviewEntity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BookReviewSemanticsTest {

    @Test
    fun `constructed review NoteEntity satisfies isStandaloneThought after real Room-to-UI mapping`() {
        val entity = buildBookReviewEntity(
            existing = null,
            bookKey = "book-42",
            reviewText = "  非常值得一读，人物弧光完整。\n第二行感想  ",
            newKey = "1712345678901",
            dateText = "2026-12-24 10:30:00",
        )

        assertEquals("book-42", entity.bookKey)
        assertTrue(entity.text.isNullOrEmpty(), "excerpt column `text` must stay empty")
        assertEquals("非常值得一读，人物弧光完整。\n第二行感想", entity.notes)
        assertTrue(isBookReviewNote(entity))
        assertTrue(NoteTags.parse(entity.tag).contains(BOOK_REVIEW_TAG))

        // Map through the exact production Room -> NoteListItem mapper used by NotesViewModel.
        val items = noteRowsToItems(listOf(entity), emptyList())
        assertEquals(1, items.size)
        val item = items.single()
        assertEquals(AnnotationKind.NOTE, item.kind)
        assertTrue(NoteKindSemantics.isStandaloneThought(item), "review must be a standalone thought")
        assertTrue(item.selectedText.isBlank())
        assertEquals(entity.notes, item.noteText)
    }

    @Test
    fun `updating review preserves row key and user tags without creating duplicates`() {
        val existing = buildBookReviewEntity(
            existing = null,
            bookKey = "book-1",
            reviewText = "第一版书评",
            newKey = "1712345678000",
            dateText = "2026-12-20 09:00:00",
        )

        val taggedExisting = existing.copy(
            tag = NoteTags.serialize(listOf("文学", BOOK_REVIEW_TAG, "文学")),
        )
        val updated = buildBookReviewEntity(
            existing = taggedExisting,
            bookKey = "book-1",
            reviewText = "修改后的书评正文",
            newKey = "9999999999999",
            dateText = "2026-12-24 12:00:00",
        )

        assertEquals(existing.key, updated.key, "update must reuse primary key so upsert replaces, not duplicates")
        assertEquals("修改后的书评正文", updated.notes)
        assertEquals(listOf("文学", BOOK_REVIEW_TAG), NoteTags.parse(updated.tag))
        assertTrue(isBookReviewNote(updated))
        assertTrue(isStandaloneReviewEntity(updated))

        val mapped = noteRowsToItems(listOf(updated), emptyList())
        assertTrue(mapped.all { NoteKindSemantics.isStandaloneThought(it) })
    }

    @Test
    fun `ordinary standalone thought without review tag is not mistaken for tagged review`() {
        val plainThought = NoteEntity(
            key = "1712345678001",
            bookKey = "book-1",
            text = "",
            notes = "普通纯想法，不带书评标签",
            chapter = "第3章",
            tag = NoteTags.serialize(listOf("随想")),
        )
        assertFalse(isBookReviewNote(plainThought))
        assertTrue(
            NoteKindSemantics.isStandaloneThought(noteRowsToItems(listOf(plainThought), emptyList()).single()),
            "pre-existing standalone thoughts keep showing in My Reviews",
        )
    }
}
