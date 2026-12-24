package com.koodoreader.reader.shell.shelf

import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.reader.shell.org.BookOrgSnapshot
import com.koodoreader.reader.shell.org.ShelfBookStatus
import com.koodoreader.reader.shell.org.ShelfSettings
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ShelfFilterLogicTest {

    private fun book(key: String, title: String, author: String = "作者A", format: String = "epub") =
        BookEntity(key = key, name = title, author = author, format = format, size = 1024)

    @Test
    fun `bare word search respects author and format scope toggles`() {
        val b = book("1", "南明史", author = "顾诚", format = "epub")
        assertTrue(ShelfFilterLogic.matchesSearch(b, "顾诚", searchAuthor = true, searchFormat = true))
        assertFalse(ShelfFilterLogic.matchesSearch(b, "顾诚", searchAuthor = false, searchFormat = true))
        assertTrue(ShelfFilterLogic.matchesSearch(b, "epub", searchAuthor = true, searchFormat = true))
        assertFalse(ShelfFilterLogic.matchesSearch(b, "epub", searchAuthor = true, searchFormat = false))
        assertTrue(ShelfFilterLogic.matchesSearch(b, "author:顾诚", searchAuthor = false))
    }

    @Test
    fun `category overview includes synthetic uncategorized group and respects order`() {
        val books = listOf(book("b1", "书1"), book("b2", "书2"), book("b3", "书3"))
        val categories = mapOf("历史" to listOf("b2"), "哲学" to listOf("b3"))
        val org = BookOrgSnapshot(categoryOrder = listOf("哲学", "历史"))
        val groups = ShelfFilterLogic.categoryOverview(books, categories, org)
        assertEquals(listOf("哲学", "历史", "未分组"), groups.map { it.name })
        assertEquals(listOf("b3"), groups[0].books.map { it.key })
        assertTrue(groups.last().isSyntheticUncategorized)
    }

    @Test
    fun `combined category tag status and format filters narrow correctly`() {
        val b1 = book("b1", "南明史", format = "epub")
        val b2 = book("b2", "史记", format = "pdf")
        val books = listOf(b1, b2)
        val categories = mapOf("历史" to listOf("b1", "b2"))
        val org = BookOrgSnapshot(
            bookTags = mapOf("b1" to listOf("明史")),
            statusOverrides = mapOf("b2" to ShelfBookStatus.PAUSED.key),
        )
        val settings = ShelfSettings()
        val fractions = mapOf("b1" to 0.0, "b2" to 0.5)

        val onlyHistory = ShelfFilterLogic.filterBooks(
            books, "", settings, org, fractions, "历史", null, null, false, emptySet(),
            formatFilter = emptySet(), categories = categories,
        )
        assertEquals(2, onlyHistory.size)

        val tagged = ShelfFilterLogic.filterBooks(
            books, "", settings, org, fractions, "历史", null, "明史", false, emptySet(),
            formatFilter = emptySet(), categories = categories,
        )
        assertEquals(listOf("b1"), tagged.map { it.key })

        val pausedPdf = ShelfFilterLogic.filterBooks(
            books, "", settings, org, fractions, "历史", ShelfBookStatus.PAUSED, null, false, emptySet(),
            formatFilter = setOf("PDF"), categories = categories,
        )
        assertEquals(listOf("b2"), pausedPdf.map { it.key })
    }

    @Test
    fun `spine heights are deterministic and jitter mode changes variance`() {
        val books = (1..20).map { book("k$it", "书$it") }
        val flat = books.map { ShelfFilterLogic.spineHeightDp(it, "中", "无") }.toSet()
        assertEquals(1, flat.size)
        val jittered = books.map { ShelfFilterLogic.spineHeightDp(it, "中", "错落") }.toSet()
        assertTrue(jittered.size > 1)
        val repeat = books.map { ShelfFilterLogic.spineHeightDp(it, "中", "错落") }
        assertEquals(jittered.size, repeat.toSet().size)
    }

    @Test
    fun `multi-select filter applies OR inside a dimension and AND across dimensions`() {
        val b1 = book("b1", "东晋", author = "张三", format = "epub")
        val b2 = book("b2", "南明史", author = "李四", format = "pdf")
        val b3 = book("b3", "哲学导论", author = "王五", format = "epub")
        val books = listOf(b1, b2, b3)
        val org = BookOrgSnapshot(
            bookTags = mapOf("b1" to listOf("历史"), "b2" to listOf("历史", "明史"), "b3" to listOf("哲学")),
            bookRatings = mapOf("b1" to 5, "b2" to 4),
        )
        val state = ShelfFilterState(tags = setOf("历史", "哲学"), formats = setOf("EPUB"))
        val result = ShelfMultiFilterLogic.filter(books, state, org, mapOf("b1" to 0.78), emptyMap(), favoriteKeys = setOf("b2"))
        assertEquals(listOf("b1", "b3"), result.map { it.key })

        val byRating = ShelfMultiFilterLogic.filter(
            books, ShelfFilterState(ratings = setOf(5, 0)), org, emptyMap(), emptyMap(),
        )
        assertEquals(listOf("b1", "b3"), byRating.map { it.key })

        val untagged = ShelfMultiFilterLogic.filter(books, ShelfFilterState(untaggedOnly = true), org, emptyMap(), emptyMap())
        assertEquals(0, untagged.size)

        val cleared = ShelfFilterState().clear()
        assertTrue(cleared.isEmpty)
    }

    @Test
    fun `spine width grows with book length`() {
        val short = book("s1", "短文").copy(totalChars = 30_000)
        val long = book("l1", "长篇").copy(totalChars = 600_000)
        assertTrue(ShelfFilterLogic.spineWidthDp(long, "中") > ShelfFilterLogic.spineWidthDp(short, "中"))
    }

    @Test
    fun `spine row planner keeps every book once and respects row width`() {
        val books = (1..40).map { book("bk$it", "书$it").copy(totalChars = 50_000 + it * 10_000) }
        val settings = com.koodoreader.reader.shell.org.ShelfSettings(spineCasual = true, spineGapDp = 2)
        val rows = ShelfFilterLogic.planSpineRows(books, 340f, settings)
        assertTrue(rows.size > 2)
        assertEquals(books.map { it.key }.toSet(), rows.flatten().flatMap { it.books }.map { it.key }.toSet())
        assertEquals(books.size, rows.flatten().flatMap { it.books }.size)
        for (row in rows) {
            val w = row.sumOf { it.widthDp.toDouble() } + (row.size - 1) * settings.spineGapDp
            assertTrue(w <= 400f, "row width $w within tolerance")
        }
    }
}
