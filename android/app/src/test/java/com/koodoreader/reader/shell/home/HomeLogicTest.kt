package com.koodoreader.reader.shell.home

import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.feature.stats.IsoDay
import com.koodoreader.feature.stats.ManualStatEntry
import com.koodoreader.feature.stats.ReadingSession
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HomeLogicTest {

    private fun book(key: String): BookEntity = BookEntity(key = key, name = "Book $key")

    private fun session(key: String, day: String, seconds: Long, words: Long = 0L): ReadingSession =
        ReadingSession(
            key = "$key:$day:$seconds",
            bookKey = key,
            day = IsoDay.parse(day),
            seconds = seconds,
            words = words,
        )

    @Test
    fun `last year finished book re-read this year is not counted as finished this year`() {
        val oldBook = book("old")
        val newBook = book("new")
        val books = listOf(oldBook, newBook)
        val oldFinishedAt = HomeLogic.localDayStartMillis(IsoDay.parse("2025-06-15").epochDay) + 3_600_000L
        val newFinishedAt = HomeLogic.localDayStartMillis(IsoDay.parse("2026-01-05").epochDay) + 3_600_000L
        val finishedAt = mapOf(oldBook.key to oldFinishedAt, newBook.key to newFinishedAt)

        val yearStart = IsoDay.parse("2026-01-01").epochDay
        val yearEnd = IsoDay.parse("2026-12-31").epochDay
        val thisYear = HomeLogic.finishedBooksInPeriod(books, finishedAt, yearStart, yearEnd)
        assertEquals(listOf("new"), thisYear.map { it.key })

        // A reading session in 2026 on oldBook does NOT change finishedAt, so it stays excluded.
        val sessions = listOf(session(oldBook.key, "2026-01-10", seconds = 1800L))
        assertTrue(sessions.isNotEmpty())
        assertEquals(listOf("new"), HomeLogic.finishedBooksInPeriod(books, finishedAt, yearStart, yearEnd).map { it.key })

        // The month window uses the exact same completion timestamp.
        val janStart = IsoDay.parse("2026-01-01").epochDay
        val janEnd = IsoDay.parse("2026-01-31").epochDay
        assertEquals(
            listOf("new"),
            HomeLogic.finishedBooksInPeriod(books, finishedAt, janStart, janEnd).map { it.key },
        )
        val decStart = IsoDay.parse("2025-06-01").epochDay
        val decEnd = IsoDay.parse("2025-06-30").epochDay
        assertEquals(
            listOf("old"),
            HomeLogic.finishedBooksInPeriod(books, finishedAt, decStart, decEnd).map { it.key },
        )
    }

    @Test
    fun `completion timestamp range is start inclusive and end exclusive`() {
        val startDay = IsoDay.parse("2026-03-10").epochDay
        val nextDay = startDay + 1L
        val startMillis = HomeLogic.localDayStartMillis(startDay)
        val endExclusiveMillis = HomeLogic.localDayStartMillis(nextDay)

        val b1 = book("before")
        val b2 = book("atStart")
        val b3 = book("lastMs")
        val b4 = book("atNextMidnight")
        val finishedAt = mapOf(
            b1.key to startMillis - 1L,
            b2.key to startMillis,
            b3.key to endExclusiveMillis - 1L,
            b4.key to endExclusiveMillis,
        )

        val result = HomeLogic.finishedBooksInPeriod(listOf(b1, b2, b3, b4), finishedAt, startDay, startDay)
        assertEquals(listOf("lastMs", "atStart"), result.map { it.key })
    }

    @Test
    fun `missing finishedAt entries are excluded and result sorted newest completion first`() {
        val a = book("a")
        val b = book("b")
        val c = book("c")
        val day = IsoDay.parse("2026-05-20").epochDay
        val base = HomeLogic.localDayStartMillis(day)
        val finishedAt = mapOf(a.key to base + 100L, b.key to base + 900L)
        val result = HomeLogic.finishedBooksInPeriod(listOf(a, b, c), finishedAt, day, day)
        assertEquals(listOf("b", "a"), result.map { it.key })
    }

    @Test
    fun `inverted day range returns empty list`() {
        val a = book("a")
        val result = HomeLogic.finishedBooksInPeriod(
            books = listOf(a),
            finishedAtByKey = mapOf("a" to System.currentTimeMillis()),
            startDay = 20_000L,
            endDay = 19_000L,
        )
        assertTrue(result.isEmpty())
    }

    @Test
    fun `bookKeysReadInRange counts distinct active books inside window including manual entries`() {
        val sessions = listOf(
            session("a", "2026-04-01", seconds = 120L),
            session("a", "2026-04-02", seconds = 60L),
            session("b", "2026-04-07", seconds = 30L),
            session("c", "2026-04-03", seconds = 0L),
            session("d", "2026-03-31", seconds = 999L),
            session("e", "2026-04-08", seconds = 999L),
        )
        val manual = listOf(
            ManualStatEntry(key = "m1", day = "2026-04-05", seconds = 45L, words = 0L, bookKey = "f"),
            ManualStatEntry(key = "m2", day = "2026-04-05", seconds = 0L, words = 0L, bookKey = "g"),
            ManualStatEntry(key = "m3", day = "2026-04-05", seconds = 60L, words = 0L, bookKey = null),
        )
        val start = IsoDay.parse("2026-04-01").epochDay
        val end = IsoDay.parse("2026-04-07").epochDay
        assertEquals(setOf("a", "b", "f"), HomeLogic.bookKeysReadInRange(sessions, manual, start, end))
    }
}
