package com.koodoreader.reader.shell

import com.koodoreader.core.data.entity.NoteEntity
import com.koodoreader.engine.annotate.AnnotationKind
import com.koodoreader.reader.shell.notes.BOOK_REVIEW_TAG
import com.koodoreader.reader.shell.notes.buildBookReviewEntity
import com.koodoreader.reader.shell.notes.isBookReviewListItem
import com.koodoreader.reader.shell.notes.isBookReviewNote
import com.koodoreader.reader.shell.notes.isStandaloneReviewEntity
import com.koodoreader.reader.shell.notes.selectCanonicalReviewRow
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

    @Test
    fun `highlight with excerpt or cfi tagged review is never treated as review note`() {
        val taggedHighlight = NoteEntity(
            key = "highlight-1",
            bookKey = "book-1",
            text = "这是一段划线原文，绝不能被清空",
            notes = "读书时写的想法",
            cfi = "epubcfi(/6/4!/2/1)",
            range = "{\"start\":1}",
            tag = NoteTags.serialize(listOf(BOOK_REVIEW_TAG)),
        )
        assertFalse(isBookReviewNote(taggedHighlight))
        assertFalse(isStandaloneReviewEntity(taggedHighlight))

        // Even if a caller passes a highlight entity as existing, buildBookReviewEntity must
        // refuse to reuse its key or clear its excerpt.
        val built = buildBookReviewEntity(
            existing = taggedHighlight,
            bookKey = "book-1",
            reviewText = "新书评正文",
            newKey = "fresh-review-key",
            dateText = "2026-12-25 09:00:00",
        )
        assertEquals("fresh-review-key", built.key)
        assertTrue(built.text.isNullOrBlank())
        assertEquals(null, built.cfi)
        assertEquals("新书评正文", built.notes)
        // Original highlight entity is untouched.
        assertEquals("这是一段划线原文，绝不能被清空", taggedHighlight.text)
        assertEquals("epubcfi(/6/4!/2/1)", taggedHighlight.cfi)
    }

    @Test
    fun `canonical review selection is shared stable and skips highlights and empty body`() {
        val duplicateOld = buildBookReviewEntity(
            existing = null,
            bookKey = "b1",
            reviewText = "旧书评正文",
            newKey = "100",
            dateText = "d",
        )
        val canonicalNew = buildBookReviewEntity(
            existing = null,
            bookKey = "b1",
            reviewText = "新书评正文",
            newKey = "200",
            dateText = "d",
        )
        val clearedDuplicate = buildBookReviewEntity(
            existing = null,
            bookKey = "b1",
            reviewText = "",
            newKey = "50",
            dateText = "d",
        )
        val taggedHighlight = NoteEntity(
            key = "10",
            bookKey = "b1",
            text = "原文",
            notes = "想法",
            tag = NoteTags.serialize(listOf(BOOK_REVIEW_TAG)),
        )
        val rows = listOf(duplicateOld, taggedHighlight, canonicalNew, clearedDuplicate)
        // 非空正文优先于已清空行，同条件下按数值 key 升序取最小；与列表传入顺序无关。
        assertEquals("100", selectCanonicalReviewRow(rows)?.key)
        assertEquals("100", selectCanonicalReviewRow(rows.reversed())?.key)
        assertEquals("50", selectCanonicalReviewRow(listOf(clearedDuplicate))?.key)
        assertTrue(isBookReviewNote(clearedDuplicate))

        // Notes-center review exclusion helper only excludes excerpt-less tagged rows.
        val items = noteRowsToItems(listOf(canonicalNew, taggedHighlight, duplicateOld), emptyList())
        assertTrue(isBookReviewListItem(items.first { it.key == "200" }))
        assertFalse(isBookReviewListItem(items.first { it.key == "10" }))
    }
}
