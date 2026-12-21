package com.koodoreader.reader.shell

import com.koodoreader.core.data.entity.BookEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AI 整理书架的纯逻辑：prompt 只带书目摘要（不发文件内容），
 * 解析容错（序号越界、重复、空名、无变化改名都忽略）。
 */
class AiShelfOrganizerTest {

    private fun book(key: String, name: String, author: String? = null, format: String = "EPUB") =
        BookEntity(key = key, name = name, author = author, format = format)

    private val books = listOf(
        book("k1", "三体", "刘慈欣"),
        book("k2", "球状闪电", "刘慈欣"),
        book("k3", "活着", "余华", format = "TXT"),
    )

    @Test
    fun `prompt numbers the books and names the existing shelves`() {
        val prompt = AiShelfOrganizer.buildPrompt(
            books,
            mapOf("科幻" to listOf("k1")),
        )
        assertTrue(prompt.contains("1. 三体 | 刘慈欣 | EPUB | shelf: 科幻"))
        assertTrue(prompt.contains("3. 活着 | 余华 | TXT"))
        assertTrue(prompt.contains("Existing shelves: 科幻"))
        assertTrue(prompt.contains("\"shelves\""))
    }

    @Test
    fun `parse maps indices to books and drops out-of-range entries`() {
        val answer = """
            Sure! Here you go:
            {"shelves":[
              {"title":"科幻","books":[1,2,2,99]},
              {"title":"","books":[3]},
              {"title":"文学","books":[3]}
            ],"renames":[]}
        """.trimIndent()
        val suggestion = AiShelfOrganizer.parse(answer, books)
        assertNotNull(suggestion)
        assertEquals(2, suggestion!!.shelves.size)
        assertEquals(listOf("k1", "k2"), suggestion.shelves[0].books.map { it.key })
        assertEquals(listOf("k3"), suggestion.shelves[1].books.map { it.key })
    }

    @Test
    fun `parse keeps only meaningful renames`() {
        val answer = """
            {"shelves":[],"renames":[
              {"book":1,"name":"三体（全集）"},
              {"book":2,"name":"球状闪电"},
              {"book":9,"name":"越界"},
              {"book":3,"name":"  "}
            ]}
        """.trimIndent()
        val suggestion = AiShelfOrganizer.parse(answer, books)
        assertEquals(1, suggestion!!.renames.size)
        assertEquals("k1", suggestion.renames[0].key)
        assertEquals("三体", suggestion.renames[0].oldName)
        assertEquals("三体（全集）", suggestion.renames[0].newName)
    }

    @Test
    fun `parse returns null for unparseable or empty answers`() {
        assertNull(AiShelfOrganizer.parse("I could not do that.", books))
        assertNull(AiShelfOrganizer.parse("""{"shelves":[],"renames":[]}""", books))
        assertNull(AiShelfOrganizer.parse("""{"shelves":[{"title":"x","books":[42]}]}""", books))
    }
}
