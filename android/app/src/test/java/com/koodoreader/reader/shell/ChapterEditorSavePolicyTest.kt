package com.koodoreader.reader.shell

import com.koodoreader.engine.text.ChapterSplitter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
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

    @Test
    fun `edited chapter save requires at least one non-blank edit and zero chapter load errors`() {
        assertTrue(canSaveEditedEpubChapters(false, false, false, mapOf(1 to "改后正文")))
        assertFalse(canSaveEditedEpubChapters(false, false, false, emptyMap()), "未编辑任何章节时不整本重写")
        assertFalse(canSaveEditedEpubChapters(true, false, false, mapOf(1 to "改后正文")), "文件加载失败禁存")
        assertFalse(canSaveEditedEpubChapters(false, true, false, mapOf(1 to "改后正文")), "原章节读取失败禁存")
        assertFalse(canSaveEditedEpubChapters(false, false, true, mapOf(1 to "改后正文")), "保存中禁重复保存")
        assertFalse(canSaveEditedEpubChapters(false, false, false, mapOf(1 to "改后"), chapterOpening = true))
        assertFalse(canSaveEditedEpubChapters(false, false, false, mapOf(1 to "   ")), "空章正文不写空章")
    }

    @Test
    fun `extractChapterBodiesOnce extracts every chapter in one pass`() {
        val text = "第一章 标题\n正文一\n第二章 标题\n正文二"
        val chapters = ChapterSplitter.split(text, ChapterSplitter.Options())
        assertEquals(2, chapters.size)
        val bodies = extractChapterBodiesOnce(text, chapters)
        assertEquals(listOf("第一章 标题\n正文一\n", "第二章 标题\n正文二"), bodies)
        assertTrue(bodies[0].contains("正文一") && bodies[1].contains("正文二"))
    }

    @Test
    fun `draft session key changes when a new chapter is put and survives non destructive take`() {
        val holder = ReaderChapterEditorHolder
        try {
            holder.clear()
            holder.put("书A", "第一章 原始正文", bookKey = "book-1", chapterId = "idref:c1")
            val firstTake = holder.take()
            val secondTake = holder.take()
            assertEquals("书A" to "第一章 原始正文", firstTake)
            assertEquals(firstTake, secondTake, "take() must be non-destructive across activity recreation")
            assertEquals("book-1", holder.bookKey)
            assertEquals("idref:c1", holder.chapterId)

            val keyBefore = chapterEditorDraftSessionKey(holder.putCounter, "书A", "第一章 原始正文")
            val keySame = chapterEditorDraftSessionKey(holder.putCounter, "书A", "第一章 原始正文")
            assertEquals(keyBefore, keySame, "rotation with same holder session keeps same draft key")

            holder.put("书B", "第二章 内容")
            val keyAfterNewPut = chapterEditorDraftSessionKey(holder.putCounter, "书B", "第二章 内容")
            assertNotEquals(keyBefore, keyAfterNewPut, "new put must invalidate old chapter draft cache")
            assertNull(holder.bookKey)
            assertNull(holder.chapterId)
        } finally {
            holder.clear()
        }
    }
}
