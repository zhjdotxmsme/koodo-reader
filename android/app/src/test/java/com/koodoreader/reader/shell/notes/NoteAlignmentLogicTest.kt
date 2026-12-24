package com.koodoreader.reader.shell.notes

import com.koodoreader.engine.annotate.AnnotationKind
import com.koodoreader.reader.shell.NoteListItem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class NoteAlignmentLogicTest {

    private fun item(key: String, kind: AnnotationKind, selected: String = "", note: String = ""): NoteListItem =
        NoteListItem(
            key = key,
            bookKey = "b1",
            kind = kind,
            selectedText = selected,
            noteText = note,
            chapter = "第1章",
            percentage = "0.1",
            cfi = null,
        )

    @Test
    fun `L2 stat count uses full scope including bookmarks and matches scope total`() {
        // Reproduces screenshot k51 scenario: 2 notes-table rows + 1 bookmark = 3 items in ALL scope.
        val scoped = listOf(
            item("1", AnnotationKind.NOTE, selected = "摘录", note = "想法"),
            item("2", AnnotationKind.HIGHLIGHT, selected = "纯划线"),
            item("3", AnnotationKind.BOOKMARK),
        )
        val n = NoteAlignmentLogic.alignedTotalCount(scoped)
        assertEquals(3, n)
        val scopeText = "显示 {shown} / 共 {total} 条"
            .replace("{shown}", scoped.size.toString())
            .replace("{total}", NoteAlignmentLogic.alignedTotalCount(scoped).toString())
        assertEquals("显示 3 / 共 3 条", scopeText)
    }

    @Test
    fun `L2 stat count follows filtered kind scope`() {
        val bookmarksOnly = listOf(
            item("b1", AnnotationKind.BOOKMARK),
            item("b2", AnnotationKind.BOOKMARK),
        )
        assertEquals(2, NoteAlignmentLogic.alignedTotalCount(bookmarksOnly))
        assertEquals(0, NoteAlignmentLogic.alignedTotalCount(emptyList()))
    }
}
