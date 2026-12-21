package com.koodoreader.core.dbio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Kindle「My Clippings.txt」导入（对照 Reeden 的“从其他 App 导入阅读数据”）。
 * 字段映射对齐 NoteEntity 导入列；Kindle 没有 bookKey，按书名匹配书库。
 */
class DataImportKindleTest {

    private val clippings = """
        三体 (刘慈欣)
        - Your Highlight on page 12 | Location 100-105 | Added on Monday, January 1, 2024 10:00:00 PM

        黑暗森林。
        ==========
        三体 (刘慈欣)
        - Your Note on page 12 | Location 100-105 | Added on Monday, January 1, 2024 10:05:00 PM

        这里的比喻很好
        ==========
        三体 (刘慈欣)
        - Your Bookmark on page 13 | Location 110 | Added on Monday, January 1, 2024 10:06:00 PM

        ==========
        活着 (余华)
        - Your Highlight on page 3 | Location 20-21 | Added on Tuesday, January 2, 2024 9:30:00 AM

        人是为活着本身而活着。
        ==========
    """.trimIndent()

    @Test
    fun `parses highlights and notes, drops bookmarks`() {
        val rows = DataImport.decodeKindleClippings(clippings)
        assertEquals(3, rows.size)
        val highlight = rows[0]
        assertEquals(DataImport.ExportType.HIGHLIGHT, highlight.exportType)
        assertEquals("三体", highlight.raw["bookName"])
        assertEquals("刘慈欣", highlight.raw["bookAuthor"])
        assertEquals("黑暗森林。", highlight.raw["text"])
        assertEquals("2024-01-01 22:00:00", highlight.raw["date"])
        val note = rows[1]
        assertEquals(DataImport.ExportType.NOTE, note.exportType)
        assertEquals("这里的比喻很好", note.raw["notes"])
        assertEquals("三体", note.raw["bookName"])
    }

    @Test
    fun `keys are deterministic and distinct per entry`() {
        val first = DataImport.decodeKindleClippings(clippings).map { it.raw["key"] }
        val second = DataImport.decodeKindleClippings(clippings).map { it.raw["key"] }
        assertEquals(first, second)
        assertEquals(first.size, first.toSet().size)
        assertTrue(first.all { it?.startsWith("kindle-") == true })
    }

    @Test
    fun `txt files route to the kindle parser`() {
        val rows = DataImport.decodeFile("My Clippings.txt", clippings)
        assertEquals(3, rows.size)
    }

    @Test
    fun `rows without keys resolve to library books by normalized title`() {
        val rows = DataImport.decodeKindleClippings(clippings)
        val index = DataImport.BookIndex(
            byKey = mapOf("k1" to "三体", "k2" to "活着"),
            byMd5 = emptyMap(),
            byTitle = mapOf(
                DataImport.normalizeTitle("三体") to "k1",
                DataImport.normalizeTitle("活着（余华）") to "k2",
            ),
        )
        val (resolved, missing) = DataImport.resolveBooks(rows, index)
        assertTrue(missing.isEmpty())
        assertEquals("k1", resolved[0].raw["bookKey"])
        assertEquals("k1", resolved[1].raw["bookKey"])
        assertEquals("k2", resolved[2].raw["bookKey"])
    }

    @Test
    fun `unknown books surface as missing`() {
        val rows = DataImport.decodeKindleClippings(clippings)
        val index = DataImport.BookIndex(
            byKey = mapOf("k1" to "三体"),
            byMd5 = emptyMap(),
            byTitle = mapOf(DataImport.normalizeTitle("三体") to "k1"),
        )
        val (_, missing) = DataImport.resolveBooks(rows, index)
        assertEquals(listOf("活着"), missing)
    }

    @Test
    fun `normalizeTitle ignores brackets, width, spaces and case`() {
        assertEquals(
            DataImport.normalizeTitle("The Hobbit"),
            DataImport.normalizeTitle("【精校】ＴＨＥ  hobbit!! (托尔金)"),
        )
        assertNotEquals(
            DataImport.normalizeTitle("山海旧梦(上)"),
            DataImport.normalizeTitle("山海旧梦(下)"),
        )
    }

    @Test
    fun `unparseable dates keep the raw text`() {
        assertEquals("sometime", DataImport.formatKindleDate("sometime"))
        assertEquals("", DataImport.formatKindleDate(""))
    }
}
