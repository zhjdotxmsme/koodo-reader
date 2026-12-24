package com.koodoreader.reader.shell.stats

import com.koodoreader.engine.annotate.AnnotationKind
import com.koodoreader.feature.stats.IsoDay
import com.koodoreader.feature.stats.ReadingGoals
import com.koodoreader.reader.shell.NoteKindSemantics
import com.koodoreader.reader.shell.NoteListItem
import java.util.TimeZone
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StatsInsightsLogicTest {

    @Test
    fun `goal marks distinguish all met, one met and none`() {
        val goals = ReadingGoals(dailyWords = 1000, dailyMinutes = 30, yearlyBooks = 0)
        assertEquals(GoalDayMark.NONE, GoalCalendarLogic.markForDay(10, mapOf(10L to 600), mapOf(10L to 100), goals))
        assertEquals(GoalDayMark.ONE_MET, GoalCalendarLogic.markForDay(10, mapOf(10L to 1800), mapOf(10L to 100), goals))
        assertEquals(GoalDayMark.ALL_MET, GoalCalendarLogic.markForDay(10, mapOf(10L to 1800), mapOf(10L to 1200), goals))
    }

    @Test
    fun `no daily goal never fabricates ALL_MET and does not count as goal achievement`() {
        val offGoals = ReadingGoals(dailyWords = 0, dailyMinutes = 0, yearlyBooks = 0)
        val seconds = mapOf(10L to 3600L, 12L to 120L)
        val words = mapOf(10L to 5000L)
        assertEquals(GoalDayMark.READ_ONLY, GoalCalendarLogic.markForDay(10, seconds, words, offGoals))
        assertEquals(GoalDayMark.NONE, GoalCalendarLogic.markForDay(11, seconds, words, offGoals))
        assertEquals(
            Triple(0, 0, 0),
            GoalCalendarLogic.summarizeGoalStreaks(seconds, words, offGoals, todayEpochDay = 12),
        )

        // Reading streaks are tracked separately from goal achievement.
        assertEquals(Triple(2, 1, 1), GoalCalendarLogic.summarizeReadingStreaks(seconds, todayEpochDay = 12))
        val consecutive = mapOf(10L to 10L, 11L to 20L, 12L to 30L)
        assertEquals(Triple(3, 3, 3), GoalCalendarLogic.summarizeReadingStreaks(consecutive, todayEpochDay = 12))
    }

    @Test
    fun `goal period history prevents todays goal edits from rewriting past days`() {
        val p0 = GoalHistoryLogic.upsertGoalPeriod(emptyList(), fromEpochDay = 100, newMinutes = 30, newWords = 1000)
        assertEquals(listOf(GoalPeriod(100, 30, 1000)), p0)

        val p1 = GoalHistoryLogic.upsertGoalPeriod(p0, fromEpochDay = 105, newMinutes = 60, newWords = 2000)
        assertEquals(2, p1.size)
        assertEquals(Pair(30, 1000), GoalHistoryLogic.goalForDay(p1, 104, Pair(0, 0)))
        assertEquals(Pair(60, 2000), GoalHistoryLogic.goalForDay(p1, 105, Pair(0, 0)))

        // Editing the same effective day twice updates today's segment in place.
        val p2 = GoalHistoryLogic.upsertGoalPeriod(p1, fromEpochDay = 105, newMinutes = 45, newWords = 1500)
        assertEquals(2, p2.size)
        assertEquals(Pair(30, 1000), GoalHistoryLogic.goalForDay(p2, 104, Pair(0, 0)))
        assertEquals(Pair(45, 1500), GoalHistoryLogic.goalForDay(p2, 105, Pair(0, 0)))

        // Days before the first segment use the earliest segment, not today's fallback.
        assertEquals(Pair(30, 1000), GoalHistoryLogic.goalForDay(p2, 50, Pair(99, 9999)))
        assertEquals(Pair(99, 9999), GoalHistoryLogic.goalForDay(emptyList(), 50, Pair(99, 9999)))

        // Codec round-trip and tolerance of malformed entries.
        assertEquals(p2, GoalHistoryLogic.decodePeriods(GoalHistoryLogic.encodePeriods(p2)))
        assertEquals(emptyList<GoalPeriod>(), GoalHistoryLogic.decodePeriods("oops;1:2;3:x:4;1:2:3:extra"))
        assertEquals(p2, GoalHistoryLogic.decodePeriods("105:45:1500;100:30:1000"))

        // Day 104 read 40 min + 1000 words: met old (30m, 1000w) goal fully; day 105 read 40 min: met neither new goal.
        val seconds = mapOf(104L to 40 * 60L, 105L to 40 * 60L)
        val wordsOn104 = mapOf(104L to 1000L)
        assertEquals(GoalDayMark.ALL_MET, GoalCalendarLogic.markForDay(104, seconds, wordsOn104, 30, 1000))
        assertEquals(GoalDayMark.NONE, GoalCalendarLogic.markForDay(105, seconds, emptyMap(), 45, 1500))
        val currentGoals = ReadingGoals(dailyWords = 1500, dailyMinutes = 45)
        assertEquals(1, GoalCalendarLogic.summarizeGoalStreaks(seconds, wordsOn104, currentGoals, 105, p2).first)
        // Without history periods, today's goal would wrongly apply to both days (0 met).
        assertEquals(0, GoalCalendarLogic.summarizeGoalStreaks(seconds, wordsOn104, currentGoals, 105).first)

        assertEquals(80L, GoalHistoryLogic.initialStartEpochDay(80L, todayEpochDay = 120L, firstDayOfCurrentYearEpochDay = 100L))
        assertTrue(GoalHistoryLogic.initialStartEpochDay(null, 120L, 100L) <= 120L)
    }

    @Test
    fun `reinsertOrdered puts toggled items back in canonical slots and moveItem persists order`() {
        val canonical = listOf("A", "B", "C", "D")
        assertEquals(listOf("A", "B", "C", "D"), StatsViewPrefsLogic.reinsertOrdered(listOf("A", "C", "D"), "B", canonical))
        assertEquals(listOf("A", "B"), StatsViewPrefsLogic.reinsertOrdered(listOf("A"), "B", canonical))
        assertEquals(listOf("B", "D"), StatsViewPrefsLogic.reinsertOrdered(listOf("D"), "B", canonical))
        assertEquals(listOf("A", "C"), StatsViewPrefsLogic.reinsertOrdered(listOf("A"), "C", canonical))
        assertEquals(canonical, StatsViewPrefsLogic.reinsertOrdered(canonical, "B", canonical))
        assertEquals(listOf("A", "Z"), StatsViewPrefsLogic.reinsertOrdered(listOf("A"), "Z", canonical))
        assertEquals(listOf("C"), StatsViewPrefsLogic.reinsertOrdered(emptyList(), "C", canonical))

        assertEquals(listOf("B", "A", "C"), StatsViewPrefsLogic.moveItem(listOf("A", "B", "C"), "B", up = true))
        assertEquals(listOf("A", "C", "B"), StatsViewPrefsLogic.moveItem(listOf("A", "B", "C"), "B", up = false))
        assertEquals(listOf("A", "B", "C"), StatsViewPrefsLogic.moveItem(listOf("A", "B", "C"), "A", up = true))
        assertEquals(listOf("A", "B", "C"), StatsViewPrefsLogic.moveItem(listOf("A", "B", "C"), "C", up = false))
        assertEquals(listOf("A", "B", "C"), StatsViewPrefsLogic.moveItem(listOf("A", "B", "C"), "X", up = true))
    }

    @Test
    fun `finishedAt range filter uses half-open intervals and excludes old books reread this year`() {
        assertFalse(StatsRangeLogic.isFinishedInRange(null, 1000L, 2000L))
        assertFalse(StatsRangeLogic.isFinishedInRange(0L, 1000L, 2000L))
        assertFalse(StatsRangeLogic.isFinishedInRange(999L, 1000L, 2000L))
        assertTrue(StatsRangeLogic.isFinishedInRange(1000L, 1000L, 2000L))
        assertTrue(StatsRangeLogic.isFinishedInRange(1999L, 1000L, 2000L))
        assertFalse(StatsRangeLogic.isFinishedInRange(2000L, 1000L, 2000L))

        val tz = TimeZone.getTimeZone("Asia/Shanghai")
        val y2026Start = IsoDay(2026, 1, 1).epochDay
        val y2026End = IsoDay(2026, 12, 31).epochDay
        val oldBookFinishedLastYear = StatsRangeLogic.localDayStartMillis(IsoDay(2025, 6, 1).epochDay, tz) + 3_600_000L
        val newBookFinishedThisYear = StatsRangeLogic.localDayStartMillis(IsoDay(2026, 5, 1).epochDay, tz) + 1_000L
        val boundaryNextYear = StatsRangeLogic.localDayStartMillis(IsoDay(2027, 1, 1).epochDay, tz)
        val finishedAt = mapOf(
            "oldReread" to oldBookFinishedLastYear,
            "newDone" to newBookFinishedThisYear,
            "boundary" to boundaryNextYear,
        )
        // "oldReread" was touched in 2026 (present in bookKeys) but finished in 2025 -> excluded.
        assertEquals(
            1,
            StatsRangeLogic.countFinishedInEpochDays(
                finishedAtByKey = finishedAt,
                bookKeys = listOf("oldReread", "newDone", "boundary"),
                startEpochDayInclusive = y2026Start,
                endEpochDayInclusive = y2026End,
                timeZone = tz,
            ),
        )
        assertEquals(
            1,
            StatsRangeLogic.countFinishedInEpochDays(
                finishedAtByKey = finishedAt,
                bookKeys = listOf("boundary"),
                startEpochDayInclusive = IsoDay(2027, 1, 1).epochDay,
                endEpochDayInclusive = IsoDay(2027, 12, 31).epochDay,
                timeZone = tz,
            ),
        )
    }

    @Test
    fun `prior year comparison end clamps to same date and handles leap February`() {
        val today = IsoDay(2026, 3, 15)
        assertEquals(IsoDay(2024, 12, 31).epochDay, StatsRangeLogic.previousYearComparisonEndEpoch(2025, today))
        assertEquals(IsoDay(2025, 3, 15).epochDay, StatsRangeLogic.previousYearComparisonEndEpoch(2026, today))

        val leapToday = IsoDay(2028, 2, 29)
        assertEquals(IsoDay(2027, 2, 28).epochDay, StatsRangeLogic.previousYearComparisonEndEpoch(2028, leapToday))
        assertEquals(IsoDay(2023, 2, 28).epochDay, StatsRangeLogic.previousYearComparisonEndEpoch(2024, IsoDay(2024, 2, 29)))
        assertEquals(IsoDay(2029, 2, 28).epochDay, StatsRangeLogic.previousYearComparisonEndEpoch(2030, IsoDay(2030, 2, 28)))
    }

    @Test
    fun `highlight and thought counts use canonical NoteKindSemantics`() {
        val items = listOf(
            note("n1", AnnotationKind.HIGHLIGHT, noteText = ""),
            note("n2", AnnotationKind.NOTE, noteText = "这句话很有启发"),
            note("n3", AnnotationKind.BOOKMARK, noteText = ""),
            note("n4", AnnotationKind.BOOKMARK, noteText = "书签备注也不算想法"),
        )
        val highlights = items.count { NoteKindSemantics.isHighlight(it) }
        val thoughts = items.count { NoteKindSemantics.isThought(it) }
        assertEquals(2, highlights)
        assertEquals(1, thoughts)

        val badges = AchievementsLogic.compute(BadgeInput(highlights = highlights, notes = thoughts))
        assertEquals(2L, badges.first { it.id == "hl_50" }.current)
        assertEquals(1L, badges.first { it.id == "note_20" }.current)
    }

    @Test
    fun `all-time trend aggregates months across history and caps at maxMonths`() {
        val today = IsoDay(2026, 3, 15)
        val secondsByDay = mapOf(
            IsoDay(2025, 10, 5).epochDay to 100L,
            IsoDay(2025, 10, 20).epochDay to 50L,
            IsoDay(2025, 12, 1).epochDay to 200L,
            IsoDay(2026, 3, 1).epochDay to 70L,
        )
        val trend = buildMonthlyTrend(secondsByDay, today, maxMonths = 36)
        assertEquals(6, trend.bars.size)
        assertEquals(6, trend.totalMonths)
        assertFalse(trend.isTruncated)
        assertEquals(listOf(150L, 0L, 200L, 0L, 0L, 70L), trend.bars)
        assertEquals(420L, trend.bars.sum())
        assertEquals(IsoDay(2025, 10, 1), trend.months.first())
        assertEquals(IsoDay(2026, 3, 1), trend.months.last())

        // 48 months of history: capped to 36 monthly bars covering those months, not 30 days.
        val longMap = HashMap<Long, Long>()
        for (m in 0 until 48) {
            val total = 2022 * 12 + (0 + m)
            val y = total / 12
            val month = total % 12 + 1
            longMap[IsoDay(y, month, 10).epochDay] = 600L
        }
        val capped = buildMonthlyTrend(longMap, IsoDay(2025, 12, 20), maxMonths = 36)
        assertEquals(36, capped.bars.size)
        assertEquals(48, capped.totalMonths)
        assertTrue(capped.isTruncated)
        assertEquals(36L * 600L, capped.bars.sum())
    }

    @Test
    fun `streak summary counts total, current and longest`() {
        val goals = ReadingGoals(dailyWords = 0, dailyMinutes = 10, yearlyBooks = 0)
        // Today is epochDay 100. Days 91,92,93 and 96,97,99,100 met (day 98 missed).
        val seconds = mapOf(91L to 700L, 92L to 700L, 93L to 700L, 96L to 700L, 97L to 700L, 99L to 700L, 100L to 700L)
        val (total, current, longest) = GoalCalendarLogic.summarizeStreaks(seconds, emptyMap(), goals, todayEpochDay = 100)
        assertEquals(7, total)
        assertEquals(2, current)
        assertEquals(3, longest)
    }

    @Test
    fun `goal year switcher never navigates to future years or below minimum`() {
        assertTrue(GoalCalendarLogic.canStepToYear(2025, currentYear = 2026))
        assertTrue(GoalCalendarLogic.canStepToYear(2026, currentYear = 2026))
        assertFalse(GoalCalendarLogic.canStepToYear(2027, currentYear = 2026))
        assertFalse(GoalCalendarLogic.canStepToYear(1999, currentYear = 2026))
    }

    @Test
    fun `month weeks are monday-first seven-wide and include every day`() {
        val weeks = GoalCalendarLogic.monthWeeks(2026, 12)
        assertEquals(7, weeks.first().size)
        for (w in weeks) assertEquals(7, w.size)
        val days = weeks.flatten().filter { it != 0 }
        assertEquals((1..31).toList(), days)
        // 2026-12-01 is a Tuesday -> Monday slot empty, Tuesday slot = 1.
        assertEquals(0, weeks[0][0])
        assertEquals(1, weeks[0][1])
    }

    @Test
    fun `epochDayOf matches calendar date`() {
        val e1 = GoalCalendarLogic.epochDayOf(2026, 12, 21)
        val e2 = GoalCalendarLogic.epochDayOf(2026, 12, 22)
        assertEquals(1L, e2 - e1)
    }

    @Test
    fun `badges compute unlock and progress fractions`() {
        val badges = AchievementsLogic.compute(
            BadgeInput(totalSeconds = 60 * 3600L, totalWords = 1_200_000L, finishedBooks = 12, activeDays = 8),
        )
        val hours = badges.first { it.id == "hours_50" }
        assertEquals(60L, hours.current)
        assertEquals(50L, hours.target)
        assertEquals(true, hours.unlocked)
        val words = badges.first { it.id == "words_1m" }
        assertEquals("Million Words", words.nameKey)
        assertEquals(1_000_000L, words.target)
        assertEquals(true, words.unlocked)
        val books30 = badges.first { it.id == "books_30" }
        assertEquals(false, books30.unlocked)
        assertEquals(12f / 30f, books30.fraction)
        assertEquals(18, badges.size)
        assertEquals(18, badges.map { it.nameKey }.distinct().size)
    }

    private fun note(key: String, kind: AnnotationKind, noteText: String): NoteListItem =
        NoteListItem(
            key = key,
            bookKey = "b1",
            kind = kind,
            selectedText = "摘录原文",
            noteText = noteText,
            chapter = "1",
            percentage = "10%",
            cfi = null,
        )
}
