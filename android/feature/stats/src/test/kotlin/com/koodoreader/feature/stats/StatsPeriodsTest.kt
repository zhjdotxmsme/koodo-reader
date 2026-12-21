package com.koodoreader.feature.stats

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** 时间段切换的纯逻辑：范围计算、汇总、图表点。 */
class StatsPeriodsTest {

    private val today = IsoDay(2026, 12, 21) // Monday

    @Test
    fun `day range moves one day at a time`() {
        assertEquals(PeriodRange(today, today), StatsPeriods.range(StatsPeriod.DAY, today, 0))
        val yesterday = IsoDay(2026, 12, 20)
        assertEquals(PeriodRange(yesterday, yesterday), StatsPeriods.range(StatsPeriod.DAY, today, -1))
    }

    @Test
    fun `week starts on monday and shifts by whole weeks`() {
        val range = StatsPeriods.range(StatsPeriod.WEEK, today, 0)
        assertEquals(IsoDay(2026, 12, 21), range.start)
        assertEquals(IsoDay(2026, 12, 27), range.end)
        val previous = StatsPeriods.range(StatsPeriod.WEEK, today, -1)
        assertEquals(IsoDay(2026, 12, 14), previous.start)
        assertEquals(IsoDay(2026, 12, 20), previous.end)
    }

    @Test
    fun `month range crosses the year boundary backwards`() {
        val range = StatsPeriods.range(StatsPeriod.MONTH, today, -1)
        assertEquals(IsoDay(2026, 11, 1), range.start)
        assertEquals(IsoDay(2026, 11, 30), range.end)
        val january = StatsPeriods.range(StatsPeriod.MONTH, IsoDay(2027, 1, 15), -1)
        assertEquals(IsoDay(2026, 12, 1), january.start)
        assertEquals(IsoDay(2026, 12, 31), january.end)
        assertEquals(29, StatsPeriods.daysInMonth(2024, 2))
        assertEquals(28, StatsPeriods.daysInMonth(2023, 2))
    }

    @Test
    fun `year range covers the whole year`() {
        val range = StatsPeriods.range(StatsPeriod.YEAR, today, -1)
        assertEquals(IsoDay(2025, 1, 1), range.start)
        assertEquals(IsoDay(2025, 12, 31), range.end)
        assertEquals(365L, range.days)
    }

    @Test
    fun `all range starts at the earliest recorded day`() {
        val earliest = IsoDay(2024, 3, 5)
        assertEquals(PeriodRange(earliest, today), StatsPeriods.range(StatsPeriod.ALL, today, 0, earliest))
        assertEquals(PeriodRange(today, today), StatsPeriods.range(StatsPeriod.ALL, today, 0, null))
    }

    @Test
    fun `summarize totals the range and counts active days`() {
        val range = PeriodRange(IsoDay(2026, 12, 14), IsoDay(2026, 12, 20))
        val seconds = mapOf(
            IsoDay(2026, 12, 14) to 60L,
            IsoDay(2026, 12, 16) to 120L,
            IsoDay(2026, 12, 27) to 999L, // outside
        )
        val words = mapOf(IsoDay(2026, 12, 14) to 100L)
        val summary = StatsPeriods.summarize(StatsPeriod.WEEK, range, seconds, words)
        assertEquals(180L, summary.seconds)
        assertEquals(100L, summary.words)
        assertEquals(2, summary.activeDays)
        assertEquals(90L, summary.avgDailySeconds)
        assertEquals(7, summary.points.size)
    }

    @Test
    fun `year points aggregate by month`() {
        val range = StatsPeriods.range(StatsPeriod.YEAR, today, 0)
        val seconds = mapOf(
            IsoDay(2026, 1, 2) to 10L,
            IsoDay(2026, 1, 20) to 20L,
            IsoDay(2026, 3, 1) to 5L,
        )
        val summary = StatsPeriods.summarize(StatsPeriod.YEAR, range, seconds)
        assertEquals(12, summary.points.size)
        assertEquals(30L, summary.points[0].seconds)
        assertEquals(5L, summary.points[2].seconds)
    }

    @Test
    fun `all period reuses the recent-30-day points`() {
        val recent = listOf(DayPoint(today, "12/21", 42L))
        val summary = StatsPeriods.summarize(
            period = StatsPeriod.ALL,
            range = PeriodRange(today, today),
            secondsByDay = mapOf(today to 42L),
            recent30 = recent,
        )
        assertEquals(recent, summary.points)
        assertEquals(42L, summary.seconds)
    }

    @Test
    fun `long ranges fall back to monthly points`() {
        val range = PeriodRange(IsoDay(2026, 1, 1), IsoDay(2026, 6, 30))
        val summary = StatsPeriods.summarize(StatsPeriod.MONTH, range, emptyMap())
        assertEquals(6, summary.points.size)
        assertTrue(summary.points.all { it.day.day == 1 })
    }
}
