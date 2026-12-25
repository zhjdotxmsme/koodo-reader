package com.koodoreader.reader.shell.home

import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.core.data.entity.WordEntity
import com.koodoreader.engine.annotate.AnnotationKind
import com.koodoreader.feature.stats.IsoDay
import com.koodoreader.feature.stats.ManualStatEntry
import com.koodoreader.feature.stats.ReadingSession
import com.koodoreader.reader.shell.NoteListItem
import java.util.Calendar
import java.util.TimeZone
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HomePrivacyAndTimerFixTest {

    private fun ms(zone: TimeZone, year: Int, month1: Int, day: Int, hour: Int, minute: Int): Long =
        Calendar.getInstance(zone).apply {
            clear()
            set(year, month1 - 1, day, hour, minute, 0)
        }.timeInMillis

    private fun session(key: String, bookKey: String, dayIso: String, seconds: Long, words: Long = 0L): ReadingSession =
        ReadingSession(
            key = key,
            bookKey = bookKey,
            day = IsoDay.parse(dayIso),
            seconds = seconds,
            words = words,
        )

    private fun note(key: String, bookKey: String, text: String): NoteListItem = NoteListItem(
        key = key,
        bookKey = bookKey,
        kind = AnnotationKind.HIGHLIGHT,
        selectedText = text,
        noteText = "",
        chapter = "1",
        percentage = "10%",
        cfi = null,
    )

    @Test
    fun `cross midnight 23h50 to 00h10 splits into two equal day buckets`() {
        val zone = TimeZone.getTimeZone("GMT+08:00")
        val start = ms(zone, 2026, 12, 24, 23, 50)
        val end = ms(zone, 2026, 12, 25, 0, 10)

        val split = splitSecondsByDayBetween(start, end, zone)
        assertEquals(listOf("2026-12-24" to 600L, "2026-12-25" to 600L), split)
        assertEquals(1_200L, split.sumOf { it.second })

        // Even when active elapsed differs from wall-clock due to pauses, sum == totalSeconds.
        val activeTotal = splitSecondsByDayBetween(start, end, zone, totalSeconds = 1_000L)
        assertEquals(1_000L, activeTotal.sumOf { it.second })
        assertEquals(2, activeTotal.size)
        assertTrue(activeTotal.all { it.second > 0L })
    }

    @Test
    fun `multi day split sums strictly to totalSeconds and drops zero second buckets`() {
        val zone = TimeZone.getTimeZone("UTC")
        val start = ms(zone, 2026, 12, 24, 23, 0)
        val end = ms(zone, 2026, 12, 26, 1, 0) // 26 wall-clock hours: 1h + 24h + 1h

        val exact = splitSecondsByDayBetween(start, end, zone, totalSeconds = 26L * 3_600L)
        assertEquals(
            listOf("2026-12-24" to 3_600L, "2026-12-25" to 86_400L, "2026-12-26" to 3_600L),
            exact,
        )

        val tiny = splitSecondsByDayBetween(start, end, zone, totalSeconds = 2L)
        assertEquals(2L, tiny.sumOf { it.second })
        assertTrue(tiny.all { it.second > 0L }) // ManualStats rejects seconds=0 && words=0 rows
        assertTrue(tiny.size <= 3)

        val inverted = splitSecondsByDayBetween(end, start, zone, totalSeconds = 90L)
        assertEquals(90L, inverted.sumOf { it.second })
        assertEquals(1, inverted.size)

        assertTrue(splitSecondsByDayBetween(start, end, zone, totalSeconds = 0L).isEmpty())
    }

    @Test
    fun `day split respects local midnight across DST transition`() {
        val zone = TimeZone.getTimeZone("America/New_York")
        // 2026-03-08 US spring forward at 02:00 local.
        val start = ms(zone, 2026, 3, 7, 23, 30)
        val end = ms(zone, 2026, 3, 8, 3, 30) // 4 wall-clock hours later, 3.5h elapsed clock time

        val defaultSplit = splitSecondsByDayBetween(start, end, zone)
        assertEquals(listOf("2026-03-07", "2026-03-08"), defaultSplit.map { it.first })
        assertEquals((end - start) / 1_000L, defaultSplit.sumOf { it.second })
        assertEquals(1_800L, defaultSplit[0].second) // 23:30..24:00 local on Mar 7

        val explicit = splitSecondsByDayBetween(start, end, zone, totalSeconds = 10_000L)
        assertEquals(10_000L, explicit.sumOf { it.second })
        assertEquals(2, explicit.size)
    }

    @Test
    fun `timer selected book only falls back to recent when user never picked a book`() {
        val b1 = BookEntity(key = "b1", name = "One")
        val b2 = BookEntity(key = "b2", name = "Two")
        val byKey = mapOf("b1" to b1, "b2" to b2)
        val recent = listOf(b2, b1)

        assertEquals(b2, resolveReadingTimerSelectedBook(null, byKey, recent))
        assertEquals(b1, resolveReadingTimerSelectedBook("b1", byKey, recent))
        // Explicitly chosen book disappeared (deleted/hidden): never record onto another book!
        assertNull(resolveReadingTimerSelectedBook("missing", byKey, recent))
        assertNull(resolveReadingTimerSelectedBook("missing", emptyMap(), emptyList()))
    }

    @Test
    fun `unset daily minute goal yields zero ring fraction instead of fake ten minute arc`() {
        assertEquals(0f, homeGoalRingFraction(dailyMinutesGoal = 0, computedFraction = 0.95f))
        assertEquals(0f, homeGoalRingFraction(dailyMinutesGoal = -1, computedFraction = 1f))
        assertEquals(0.5f, homeGoalRingFraction(dailyMinutesGoal = 30, computedFraction = 0.5f))
        assertEquals(1f, homeGoalRingFraction(dailyMinutesGoal = 30, computedFraction = 1.4f))
        assertEquals(0f, homeGoalRingFraction(dailyMinutesGoal = 30, computedFraction = -0.2f))
    }

    @Test
    fun `quote and word pools exclude private books even when present in shelf booksByKey`() {
        // Simulates shelf unlocked with showPrivate=true: booksByKey contains private book p1,
        // but privateOrTrashedBookKeys must still hard-exclude its content from Home widgets.
        val visibleBookKeys = setOf("b1", "p1")
        val hiddenKeys = setOf("p1", "t1")

        val annotations = listOf(
            note("n1", "b1", "public quote"),
            note("n2", "p1", "SECRET PRIVATE QUOTE"),
            note("n3", "t1", "TRASHED QUOTE"),
            note("n4", "b1", ""),
        )
        val quotePool = homeQuoteReviewPool(annotations, visibleBookKeys, hiddenKeys)
        assertEquals(listOf("n1"), quotePool.map { it.key })
        assertFalse(quotePool.any { it.selectedText.contains("SECRET") })

        val words = listOf(
            WordEntity(key = "w1", bookKey = "b1", word = "serendipity", sentence = "public context"),
            WordEntity(key = "w2", bookKey = "p1", word = "secretword", sentence = "SECRET SENTENCE"),
            WordEntity(key = "w3", bookKey = null, word = "dictionary"),
            WordEntity(key = "w4", bookKey = "b1", word = ""),
        )
        val wordPool = homeWordCardPool(words, visibleBookKeys, hiddenKeys)
        assertEquals(listOf("w1", "w3"), wordPool.map { it.key })
        assertFalse(wordPool.any { it.sentence?.contains("SECRET") == true })
    }

    @Test
    fun `home stats filtered sessions and manual exclude private trashed and short sessions`() {
        val sessions = listOf(
            session("ok", "b1", "2026-12-24", seconds = 600L, words = 1_200L),
            session("short", "b1", "2026-12-24", seconds = 10L, words = 50L),
            session("priv", "p1", "2026-12-24", seconds = 900L, words = 900L),
            session("trash", "t1", "2026-12-24", seconds = 700L, words = 700L),
        )
        val manual = listOf(
            ManualStatEntry(key = "mOk", day = "2026-12-24", seconds = 120L, words = 300L, bookKey = null),
            ManualStatEntry(key = "mPriv", day = "2026-12-24", seconds = 500L, words = 500L, bookKey = "p1"),
            ManualStatEntry(key = "mTrash", day = "2026-12-24", seconds = 500L, words = 500L, bookKey = "t1"),
        )
        val hidden = setOf("p1", "t1")
        val countedSessions = filterHomeStatsSessions(sessions, hidden, minSessionSeconds = 30L)
        val countedManual = filterHomeStatsManual(manual, hidden)

        assertEquals(listOf("ok"), countedSessions.map { it.key })
        assertEquals(listOf("mOk"), countedManual.map { it.key })
        assertEquals(720L, HomeLogic.totalSeconds(countedSessions, countedManual))
        assertEquals(1_500L, HomeLogic.totalWords(countedSessions, countedManual))
        val ep = IsoDay.parse("2026-12-24").epochDay
        assertEquals(720L, HomeLogic.secondsByDay(countedSessions, countedManual)[ep])
        assertEquals(1_500L, HomeLogic.wordsByDay(countedSessions, countedManual)[ep])
    }

    @Test
    fun `finished-this-month cards exclude private books even when shelf shows them`() {
        // Regression 2026-12-25 (device): with 显示私密书籍 on and gate unlocked, the
        // "Finished this month" card leaked a private book; stats-facing lists must
        // reuse the hiddenStatsBookKeys hard exclusion like sessions/manual/badges.
        val visible = listOf(
            BookEntity(key = "normal", name = "Normal"),
            BookEntity(key = "priv", name = "Private", isPrivate = true),
        )
        val hidden = setOf("priv", "gone")
        val statsBooks = HomeLogic.statsVisibleBooks(visible, hidden)
        assertEquals(listOf("normal"), statsBooks.map { it.key })

        val zone = TimeZone.getDefault()
        val cal = Calendar.getInstance(zone).apply { clear(); set(2026, 11, 25, 10, 0, 0) }
        val finishedAt = mapOf("normal" to cal.timeInMillis, "priv" to cal.timeInMillis)
        val day = IsoDay.parse("2026-12-25").epochDay
        val finishedThisMonth = HomeLogic.finishedBooksInPeriod(
            books = statsBooks,
            finishedAtByKey = finishedAt,
            startDay = day,
            endDay = day,
        )
        assertEquals(listOf("normal"), finishedThisMonth.map { it.key })
    }
}
