package com.koodoreader.reader.shell

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChapterEditorSavePolicyTest {

    @Test
    fun `default title appends edited marker only when source title present`() {
        assertEquals("我的书 (edited)", defaultEditedBookTitle("我的书"))
        assertEquals("", defaultEditedBookTitle(""))
        assertEquals("", defaultEditedBookTitle("   "))
    }

    @Test
    fun `can save requires non-blank title and body and not currently saving`() {
        assertTrue(canSaveEditedBook("新书", "正文内容", saving = false))
        assertFalse(canSaveEditedBook("", "正文内容", saving = false))
        assertFalse(canSaveEditedBook("   ", "正文内容", saving = false))
        assertFalse(canSaveEditedBook("新书", "   ", saving = false))
        assertFalse(canSaveEditedBook("新书", "正文内容", saving = true))
    }
}
