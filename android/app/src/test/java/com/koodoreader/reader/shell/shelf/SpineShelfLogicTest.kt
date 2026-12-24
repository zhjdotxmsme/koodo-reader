package com.koodoreader.reader.shell.shelf

import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.reader.shell.org.ShelfSettings
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SpineShelfLogicTest {

    private fun book(key: String, name: String = "书名$key", chars: Int? = null) = BookEntity(
        key = key,
        name = name,
        totalChars = chars,
    )

    @Test
    fun `spine width follows size tiers and grows with character count`() {
        val b = book("b1", chars = 100_000)
        val small = SpineShelfLogic.spineWidthDp(b, "小")
        val medium = SpineShelfLogic.spineWidthDp(b, "中")
        val large = SpineShelfLogic.spineWidthDp(b, "大")
        assertTrue(small < medium && medium < large, "size tiers must increase width: $small < $medium < $large")
        assertTrue(medium in 32f..50f, "medium spine width $medium should be in 32..50dp")

        val short = book("s", chars = 30_000)
        val long = book("l", chars = 600_000)
        assertTrue(
            SpineShelfLogic.spineWidthDp(long, "中") > SpineShelfLogic.spineWidthDp(short, "中"),
            "thicker content yields a wider spine",
        )
    }

    @Test
    fun `lean overhang reserves enough space so rotated corners never exceed slot bounds`() {
        val settings = ShelfSettings(spineCasual = true, spineGapDp = 2)
        val books = (1..200).map { book("k$it", chars = 40_000 + it * 3000) }
        val availW = 328f
        val rows = SpineShelfLogic.planShelfRows(books, availW, settings)
        assertTrue(rows.size > 5)

        var tiltedCount = 0
        for (row in rows) {
            val rowW = row.sumOf { it.widthDp.toDouble() } + (row.size - 1) * settings.spineGapDp
            assertTrue(rowW <= availW + 0.5, "row width $rowW must fit availWidth $availW")

            val first = row.first()
            assertEquals(0f, first.tiltDeg, 0.0001f, "first slot of a row must never tilt")
            assertEquals(0f, first.leftInsetDp, 0.0001f, "first slot must not need left inset")

            for (slot in row) {
                if (slot.tiltDeg != 0f) {
                    tiltedCount++
                    assertTrue(abs(slot.tiltDeg) <= 10f, "tilt angle bounded: ${slot.tiltDeg}")
                    assertTrue(slot.bottomLiftDp >= 0f)
                    // Check all 4 rotated corners relative to slot's left edge and bottom pivot.
                    val w = slot.spineWidthDp
                    val h = slot.heightDp
                    val rad = Math.toRadians(slot.tiltDeg.toDouble())
                    val s = sin(rad).toFloat()
                    val c = cos(rad).toFloat()
                    val corners = listOf((-w / 2f) to (-h), (w / 2f) to (-h), (-w / 2f) to 0f, (w / 2f) to 0f)
                    for ((cx, cy) in corners) {
                        val rx = cx * c - cy * s
                        // Position of point relative to slot start (leftInset shifts origin by +leftInset):
                        val slotX = slot.leftInsetDp + w / 2f + rx
                        assertTrue(slotX >= 0f, "rotated corner x=$slotX must stay inside slot start (no screen-left overhang)")
                        assertTrue(slotX <= slot.widthDp + 0.01f, "rotated corner x=$slotX must stay inside slot width ${slot.widthDp}")
                    }
                }
            }
        }
        assertTrue(tiltedCount > 0, "casual mode should produce at least some tilted books")
    }

    @Test
    fun `planShelfRows keeps every book exactly once`() {
        val settings = ShelfSettings(spineCasual = true, spineGapDp = 3)
        val books = (1..95).map { book("id-$it") }
        val rows = SpineShelfLogic.planShelfRows(books, 300f, settings)
        val flatKeys = rows.flatten().flatMap { slot -> slot.books.map { it.key } }
        assertEquals(books.size, flatKeys.size)
        assertEquals(books.map { it.key }.toSet(), flatKeys.toSet())
    }

    @Test
    fun `cleanSpineTitle strips promo brackets and edition parentheses`() {
        assertEquals("拓跋史探", SpineShelfLogic.cleanSpineTitle("拓跋史探（修订本）【三联出品！】", 12))
        assertEquals("南明史", SpineShelfLogic.cleanSpineTitle("南明史（全2册）", 10))
        assertEquals("哲学导论", SpineShelfLogic.cleanSpineTitle("【珍藏版】哲学导论：入门", 10))
        assertEquals("东晋", SpineShelfLogic.cleanSpineTitle("东晋：皇权与门阀的百年博弈", 10))
        assertEquals("A", SpineShelfLogic.cleanSpineTitle("A", 1))
        assertEquals("B", SpineShelfLogic.cleanSpineTitle("B", 10))
        assertEquals("", SpineShelfLogic.cleanSpineTitle("   ", 10))
    }

    @Test
    fun `category spine boards pack clusters cleanly with readable band widths`() {
        val groups = (1..14).map { i ->
            val gbooks = (1..(i * 3)).map { j -> book("g${i}b$j") }
            ShelfCategoryGroup(name = if (i % 2 == 0) "分类$i" else "历史专题名称$i", books = gbooks)
        }
        val availW = 328f
        val boards = SpineShelfLogic.planCategorySpineBoards(groups, availW)
        assertTrue(boards.size >= 3)

        val seenNames = boards.flatten().map { it.name }
        assertEquals(groups.map { it.name }.toSet(), seenNames.toSet())
        assertEquals(groups.size, seenNames.size)

        for (board in boards) {
            val totalW = board.sumOf { it.clusterWidthDp.toDouble() } + (board.size - 1) * 8f
            assertTrue(totalW <= availW + 0.5, "category board width $totalW within $availW")
            for (c in board) {
                assertTrue(c.previewBooks.size in 1..5)
                assertEquals(c.clusterWidthDp, c.previewSpineWidthsDp.sum(), 0.01f, "preview spine widths fill cluster width")
                val labelW = SpineShelfLogic.estimateTextWidthDp(c.name, 13f)
                assertTrue(c.clusterWidthDp >= labelW, "band width ${c.clusterWidthDp} fits label $labelW")
            }
        }
    }
}
