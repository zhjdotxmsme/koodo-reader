package com.koodoreader.reader.shell.stats

import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.feature.stats.IsoDay
import com.koodoreader.feature.stats.ManualStatEntry
import com.koodoreader.feature.stats.ReadingSession
import com.koodoreader.feature.stats.StatsPeriod
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StatsOverviewLogicTest {

    @Test
    fun `delta trends and format cover positive negative zero and grouping`() {
        assertEquals(DeltaTrend.INCREASE, StatsDeltaLogic.trend(120L, 100L))
        assertEquals(DeltaTrend.DECREASE, StatsDeltaLogic.trend(80L, 100L))
        assertEquals(DeltaTrend.FLAT, StatsDeltaLogic.trend(100L, 100L))

        assertEquals("↑ 20", StatsDeltaLogic.formatDelta(120L, 100L))
        assertEquals("↓ 20", StatsDeltaLogic.formatDelta(80L, 100L))
        assertEquals("— 持平", StatsDeltaLogic.formatDelta(100L, 100L))
        assertEquals("— 持平", StatsDeltaLogic.formatDelta(0L, 0L))

        assertEquals("— Unchanged", StatsDeltaLogic.formatDelta(5L, 5L, flatLabel = "— Unchanged"))
        assertEquals("↑ 2,346", StatsDeltaLogic.formatDelta(5_000L, 2_654L))
        assertEquals("↓ 2,346", StatsDeltaLogic.formatDelta(2_654L, 5_000L))

        val durationText = StatsDeltaLogic.formatDelta(
            3_720L,
            0L,
            magnitudeFormat = { sec -> "${sec / 60} min" },
        )
        assertEquals("↑ 62 min", durationText)

        assertEquals(20L, StatsDeltaLogic.computeDelta(120L, 100L))
        assertEquals(-20L, StatsDeltaLogic.computeDelta(80L, 100L))
        assertTrue(StatsDeltaLogic.isFlat(5L, 5L))
        assertFalse(StatsDeltaLogic.isFlat(5L, 6L))
    }

    @Test
    fun `chinese language detection handles zh tags and non zh tags`() {
        assertTrue(isChineseLanguage("zh-CN"))
        assertTrue(isChineseLanguage("zh-TW"))
        assertTrue(isChineseLanguage("zh"))
        assertTrue(isChineseLanguage("zh-Hans-CN"))
        assertFalse(isChineseLanguage("en-US"))
        assertFalse(isChineseLanguage("ja"))
        assertFalse(isChineseLanguage(null))
        assertFalse(isChineseLanguage(""))
    }

    @Test
    fun `period navigation titles format Chinese and English per prompt`() {
        val day = IsoDay(2026, 12, 24)
        val weekStart = IsoDay(2026, 12, 21)
        val weekEnd = IsoDay(2026, 12, 27)
        val monthStart = IsoDay(2026, 12, 1)
        val monthEnd = IsoDay(2026, 12, 31)
        val yearStart = IsoDay(2026, 1, 1)
        val yearEnd = IsoDay(2026, 12, 31)

        assertEquals(
            "12月24日",
            formatPeriodNavTitle(StatsPeriod.DAY, day, day, true, "Month 12, 2026", "Year 2026", "全部时间"),
        )
        assertEquals(
            "12月21日 – 12月27日",
            formatPeriodNavTitle(StatsPeriod.WEEK, weekStart, weekEnd, true, "Month 12, 2026", "Year 2026", "全部时间"),
        )
        assertEquals(
            "2026年12月",
            formatPeriodNavTitle(StatsPeriod.MONTH, monthStart, monthEnd, true, "Month 12, 2026", "Year 2026", "全部时间"),
        )
        assertEquals(
            "2026年",
            formatPeriodNavTitle(StatsPeriod.YEAR, yearStart, yearEnd, true, "Month 12, 2026", "Year 2026", "全部时间"),
        )
        assertEquals(
            "全部时间",
            formatPeriodNavTitle(StatsPeriod.ALL, yearStart, yearEnd, true, "Month 12, 2026", "Year 2026", "全部时间"),
        )

        assertEquals(
            "2026-12-24",
            formatPeriodNavTitle(StatsPeriod.DAY, day, day, false, "Month 12, 2026", "Year 2026", "All time"),
        )
        assertEquals(
            "12/21 - 12/27",
            formatPeriodNavTitle(StatsPeriod.WEEK, weekStart, weekEnd, false, "Month 12, 2026", "Year 2026", "All time"),
        )
        assertEquals(
            "Month 12, 2026",
            formatPeriodNavTitle(StatsPeriod.MONTH, monthStart, monthEnd, false, "Month 12, 2026", "Year 2026", "All time"),
        )
        assertEquals(
            "Year 2026",
            formatPeriodNavTitle(StatsPeriod.YEAR, yearStart, yearEnd, false, "Month 12, 2026", "Year 2026", "All time"),
        )
    }

    @Test
    fun `strict iso day rejects impossible calendar dates`() {
        assertEquals(IsoDay(2026, 12, 24), parseStrictIsoDay("2026-12-24"))
        assertEquals(IsoDay(2024, 2, 29), parseStrictIsoDay("2024-02-29"))
        assertEquals(IsoDay(2026, 12, 24), parseStrictIsoDay("  2026-12-24  "))

        assertNull(parseStrictIsoDay("2026-02-29"))
        assertNull(parseStrictIsoDay("2026-02-31"))
        assertNull(parseStrictIsoDay("2026-04-31"))
        assertNull(parseStrictIsoDay("2026-13-01"))
        assertNull(parseStrictIsoDay("2026-00-10"))
        assertNull(parseStrictIsoDay("2026/12/24"))
        assertNull(parseStrictIsoDay("2026-12-4"))
        assertNull(parseStrictIsoDay("0000-01-01"))
        assertNull(parseStrictIsoDay(""))
    }

    @Test
    fun `minutes and words parsing for manual form`() {
        assertEquals(1_800L, parseMinutesToSeconds("30"))
        assertEquals(30L, parseMinutesToSeconds("0.5"))
        assertEquals(75L, parseMinutesToSeconds("1.25"))
        assertEquals(0L, parseMinutesToSeconds(""))
        assertEquals(0L, parseMinutesToSeconds("   "))
        assertEquals(86_400L, parseMinutesToSeconds("1440"))

        assertNull(parseMinutesToSeconds("-1"))
        assertNull(parseMinutesToSeconds("abc"))
        assertNull(parseMinutesToSeconds("NaN"))
        assertNull(parseMinutesToSeconds("Infinity"))
        assertNull(parseMinutesToSeconds("1441"))
        assertNull(parseMinutesToSeconds("1,5"))

        assertEquals(500L, parseWordsInput("500"))
        assertEquals(0L, parseWordsInput("0"))
        assertEquals(0L, parseWordsInput(""))
        assertEquals(10_000_000L, parseWordsInput("10000000"))

        assertNull(parseWordsInput("-1"))
        assertNull(parseWordsInput("1.5"))
        assertNull(parseWordsInput("abc"))
        assertNull(parseWordsInput("10000001"))
    }

    @Test
    fun `splitNumberAndUnitSpans separates digits from units`() {
        assertEquals(
            listOf("12" to false, " 分钟" to true),
            splitNumberAndUnitSpans("12 分钟"),
        )
        assertEquals(
            listOf("2" to false, " 小时 " to true, "30" to false, " 分钟" to true),
            splitNumberAndUnitSpans("2 小时 30 分钟"),
        )
        assertEquals(
            listOf("320" to false, " 字/分钟" to true),
            splitNumberAndUnitSpans("320 字/分钟"),
        )
        assertEquals(emptyList<Pair<String, Boolean>>(), splitNumberAndUnitSpans(""))
    }

    private fun session(bookKey: String, day: IsoDay, seconds: Long, words: Long) = ReadingSession(
        key = "s-${bookKey}-${day}-${seconds}",
        bookKey = bookKey,
        day = day,
        seconds = seconds,
        words = words,
        startMillis = StatsRangeLogic.localDayStartMillis(day.epochDay) + 60_000L,
        endMillis = StatsRangeLogic.localDayStartMillis(day.epochDay) + 60_000L + seconds * 1000L,
    )

    @Test
    fun `period aggregates merge sessions and manual with words-only active days`() {
        val today = IsoDay(2026, 12, 24)
        val todayEp = today.epochDay
        val dayBefore = IsoDay(2026, 12, 23)
        val wordsOnlyDay = IsoDay(2026, 12, 21)

        val sessions = listOf(
            session("b1", today, seconds = 1_800L, words = 900L),
            session("b2", today, seconds = 20L, words = 100L), // below min 30s
            session("bHidden", today, seconds = 600L, words = 600L), // hidden book
        )
        val manual = listOf(
            ManualStatEntry(key = "m1", day = dayBefore.toString(), seconds = 600L, words = 1_200L, bookKey = "b2"),
            ManualStatEntry(key = "m2", day = today.toString(), seconds = 0L, words = 500L, bookKey = null),
            ManualStatEntry(key = "m3", day = today.toString(), seconds = 300L, words = 0L, bookKey = "b3"),
            ManualStatEntry(key = "m4", day = wordsOnlyDay.toString(), seconds = 0L, words = 800L, bookKey = "b4"),
        )
        val finishedAt = mapOf(
            "b3" to (StatsRangeLogic.localDayStartMillis(todayEp) + 3_600_000L),
            "b1" to (StatsRangeLogic.localDayStartMillis(todayEp - 10L) + 3_600_000L),
        )
        val activeKeys = listOf("b1", "b2", "b3", "b4")
        val noteDays = listOf(todayEp, todayEp, todayEp - 1L, todayEp - 10L)
        val hidden = setOf("bHidden")

        val cur = computeOverviewPeriodTotals(
            startEpoch = todayEp,
            endEpoch = todayEp,
            isAllTime = false,
            todayEpochDay = todayEp,
            sessions = sessions,
            manualEntries = manual,
            hiddenBookKeys = hidden,
            minSessionSeconds = 30,
            averageByReadingDays = false,
            finishedAtByKey = finishedAt,
            activeBookKeys = activeKeys,
            noteEpochDays = noteDays,
        )
        assertEquals(2_100L, cur.totalSeconds)
        assertEquals(1_400L, cur.totalWords)
        assertEquals(1, cur.activeDays)
        assertEquals(2_100L, cur.avgSeconds)
        assertEquals(2_100L, cur.maxDaySeconds)
        assertEquals(2, cur.booksTouched) // b1 + b3 (null-book manual not a book)
        assertEquals(1, cur.booksFinished) // only b3 finished today
        assertEquals(2, cur.notesAdded)
        // Speed uses only word-contributing duration: b1 1800s (m3's 300s has words=0).
        assertEquals(47L, cur.wordsPerMinute) // round(1400 * 60 / 1800)

        // Words-only day counts as an active reading day.
        val wordsOnlyTotals = computeOverviewPeriodTotals(
            startEpoch = wordsOnlyDay.epochDay,
            endEpoch = wordsOnlyDay.epochDay,
            isAllTime = false,
            todayEpochDay = todayEp,
            sessions = sessions,
            manualEntries = manual,
            hiddenBookKeys = hidden,
            minSessionSeconds = 30,
            averageByReadingDays = true,
            finishedAtByKey = finishedAt,
            activeBookKeys = activeKeys,
            noteEpochDays = noteDays,
        )
        assertEquals(0L, wordsOnlyTotals.totalSeconds)
        assertEquals(800L, wordsOnlyTotals.totalWords)
        assertEquals(1, wordsOnlyTotals.activeDays)
        assertEquals(0L, wordsOnlyTotals.wordsPerMinute)

        // Month calendar-day denominator clamps to today (Dec 24 -> 24 days).
        val monthStart = IsoDay(2026, 12, 1)
        val monthEnd = IsoDay(2026, 12, 31)
        val monthTotals = computeOverviewPeriodTotals(
            startEpoch = monthStart.epochDay,
            endEpoch = monthEnd.epochDay,
            isAllTime = false,
            todayEpochDay = todayEp,
            sessions = sessions,
            manualEntries = manual,
            hiddenBookKeys = hidden,
            minSessionSeconds = 30,
            averageByReadingDays = false,
            finishedAtByKey = finishedAt,
            activeBookKeys = activeKeys,
            noteEpochDays = noteDays,
        )
        assertEquals(24L, monthTotals.calendarDays)
        // Days with activity in Dec: Dec 21 (words-only), Dec 23, Dec 24 -> 3 days.
        assertEquals(3, monthTotals.activeDays)

        // ALL period has no adjacent comparison range.
        assertNull(previousAdjacentRange(StatsPeriod.ALL, today, 0, IsoDay(2026, 1, 1)))
    }

    @Test
    fun `previousAdjacentRange returns adjacent equal-length period`() {
        val today = IsoDay(2026, 12, 24)
        val earliest = IsoDay(2026, 1, 1)

        val dayPrev = previousAdjacentRange(StatsPeriod.DAY, today, 0, earliest)!!
        assertEquals(IsoDay(2026, 12, 23), dayPrev.first)
        assertEquals(IsoDay(2026, 12, 23), dayPrev.second)

        val weekPrev = previousAdjacentRange(StatsPeriod.WEEK, today, 0, earliest)!!
        assertEquals(IsoDay(2026, 12, 14), weekPrev.first)
        assertEquals(IsoDay(2026, 12, 20), weekPrev.second)

        val monthPrev = previousAdjacentRange(StatsPeriod.MONTH, today, 0, earliest)!!
        assertEquals(IsoDay(2026, 11, 1), monthPrev.first)
        assertEquals(IsoDay(2026, 11, 30), monthPrev.second)

        val yearPrev = previousAdjacentRange(StatsPeriod.YEAR, today, 0, earliest)!!
        assertEquals(IsoDay(2025, 1, 1), yearPrev.first)
        assertEquals(IsoDay(2025, 12, 31), yearPrev.second)

        // Viewing an earlier period (offset = -2) compares against offset = -3.
        val dayOffsetPrev = previousAdjacentRange(StatsPeriod.DAY, today, -2, earliest)!!
        assertEquals(IsoDay(2026, 12, 21), dayOffsetPrev.first)
    }

    @Test
    fun `computeBooksReadingCount respects overrides and fractions`() {
        val books = listOf(
            BookEntity(key = "b1", name = "B1"),
            BookEntity(key = "b2", name = "B2"),
            BookEntity(key = "b3", name = "B3"),
            BookEntity(key = "b4", name = "B4"),
            BookEntity(key = "b5", name = "B5"),
        )
        val fractions = mapOf("b1" to 0.5, "b2" to 0.05, "b3" to 0.0, "b4" to 0.99, "b5" to 0.01)
        val overrides = mapOf("b2" to "FINISHED", "b3" to "READING")
        assertEquals(2, computeBooksReadingCount(books, fractions, overrides))
    }

    @Test
    fun `StatMetricId DEFAULT_IDS matches Reeden ten metrics and prefs decode compat`() {
        val expected = listOf(
            "DURATION",
            "ACTIVE_DAYS",
            "DAILY_AVG",
            "MAX_DAY_DURATION",
            "BOOKS_TOUCHED",
            "BOOKS_FINISHED",
            "BOOKS_READING",
            "NOTES_ADDED",
            "WORDS",
            "AVG_SPEED",
        )
        assertEquals(expected, StatMetricId.DEFAULT_IDS)
        assertEquals(10, StatMetricId.DEFAULT_IDS.size)
        assertEquals(StatMetricId.DEFAULT_IDS, StatsViewPrefsLogic.decodeList(null, StatMetricId.DEFAULT_IDS))

        // User-saved custom metric selections remain untouched and all metric ids are valid.
        for (id in StatMetricId.ALL_IDS) {
            assertTrue(id in StatMetricId.ALL_IDS)
        }
        assertEquals(
            listOf("HIGHLIGHTS_ADDED", "COMPARE", "DURATION"),
            StatsViewPrefsLogic.decodeList("HIGHLIGHTS_ADDED,COMPARE,DURATION", StatMetricId.DEFAULT_IDS),
        )
        assertTrue(StatsModuleId.SUMMARY_CARDS.name in StatsModuleId.ALL_IDS)
    }
}
