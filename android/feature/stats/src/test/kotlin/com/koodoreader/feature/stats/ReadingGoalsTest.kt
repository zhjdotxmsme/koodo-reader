package com.koodoreader.feature.stats

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P1-8 扩展目标的纯 JVM 验证：三指标进度（时间/字数/完本）、海报数据行、
 * 年度热力图几何、手动补录校验与聚合合并。全部对齐桌面
 * `src/utils/stats/statsUtil.ts` 的行为。
 */
class ReadingGoalsTest {

    @Test
    fun `all three metrics progress and clamp`() {
        val p = goalsProgress(
            goals = ReadingGoals(dailyWords = 1000, dailyMinutes = 30, yearlyBooks = 12),
            todaySeconds = 45 * 60L,
            todayWords = 1500,
            finishedBooksThisYear = 15,
        )
        assertEquals(1f, p.time.fraction)
        assertTrue(p.time.met)
        assertEquals(1f, p.wordsFraction)
        assertTrue(p.wordsMet)
        assertEquals(1f, p.booksFraction)
        assertTrue(p.booksMet)
        assertTrue(p.enabled)
    }

    @Test
    fun `no goals reads as zero everywhere`() {
        val p = goalsProgress(ReadingGoals(), 600, 500, 3)
        assertFalse(p.enabled)
        assertFalse(p.time.met)
        assertFalse(p.wordsMet)
        assertFalse(p.booksMet)
        assertEquals(0f, p.time.fraction)
    }

    @Test
    fun `half-way standing computes fractions`() {
        val p = goalsProgress(
            ReadingGoals(dailyWords = 1000, dailyMinutes = 60, yearlyBooks = 10),
            todaySeconds = 30 * 60L,
            todayWords = 500,
            finishedBooksThisYear = 5,
        )
        assertEquals(0.5f, p.time.fraction)
        assertEquals(0.5f, p.wordsFraction)
        assertEquals(0.5f, p.booksFraction)
        assertFalse(p.time.met)
    }

    @Test
    fun `negative input reads as zero`() {
        val p = goalsProgress(ReadingGoals(dailyMinutes = 30), -5, -10, -1)
        assertEquals(0f, p.time.fraction)
        assertEquals(0f, p.wordsFraction)
        assertEquals(0f, p.booksFraction)
    }

    @Test
    fun `of clamps garbage out of range`() {
        val g = ReadingGoals.of(dailyWords = 500_000, dailyMinutes = 9_999, yearlyBooks = 5_000)
        assertEquals(ReadingGoals.MAX_DAILY_WORDS, g.dailyWords)
        assertEquals(ReadingGoal.MAX_MINUTES, g.dailyMinutes)
        assertEquals(ReadingGoals.MAX_YEARLY_BOOKS, g.yearlyBooks)
    }

    @Test
    fun `yearly finished counts touched books at or above 99pct`() {
        val count = YearlyBooks.finishedInYear(
            progressByBook = mapOf("a" to 1.0, "b" to 0.995, "c" to 0.5, "d" to 0.0),
            touchedInYear = setOf("a", "b", "c", "d"),
        )
        assertEquals(2, count)
    }

    @Test
    fun `untouched books never count even at 100pct`() {
        val count = YearlyBooks.finishedInYear(
            progressByBook = mapOf("a" to 1.0),
            touchedInYear = emptySet(),
        )
        assertEquals(0, count)
    }
}

class GoalPosterTest {

    @Test
    fun `lines match the desktop format`() {
        val lines = GoalPoster.buildLines(
            goals = ReadingGoals(dailyWords = 1000, dailyMinutes = 30, yearlyBooks = 12),
            todaySeconds = 15 * 60L,
            todayWords = 500,
            finishedBooksThisYear = 4,
        )
        assertEquals(
            listOf(
                "Reading goals",
                "Daily words: 50% (500/1000)",
                "Daily time: 50% (15min/30min)",
                "Yearly books: 4/12",
            ),
            lines,
        )
    }

    @Test
    fun `off metrics are omitted not zeroed`() {
        val lines = GoalPoster.buildLines(
            goals = ReadingGoals(dailyMinutes = 30),
            todaySeconds = 30 * 60L,
            todayWords = 0,
            finishedBooksThisYear = 0,
        )
        assertEquals(
            listOf("Reading goals", "Daily time: 100% (30min/30min)"),
            lines,
        )
    }

    @Test
    fun `no goals yields just the headline`() {
        val lines = GoalPoster.buildLines(ReadingGoals(), 0, 0, 0)
        assertEquals(listOf("Reading goals"), lines)
    }
}

class YearHeatmapTest {

    private val aggregator = StatsAggregator()

    @Test
    fun `year heatmap starts at the week containing jan 1`() {
        // 2024-01-01 是周一（dayOfWeek=1）；today 拉到年中。
        val today = IsoDay(2024, 6, 30)
        val cells = aggregator.yearHeatmap(emptyMap(), 2024, today)
        // 从 2023-12-31（周日）起，含 lead 7 天 + 全年到 6/30。
        assertEquals(IsoDay(2023, 12, 31), cells.first().day)
        assertEquals(IsoDay(2024, 6, 30), cells.last().day)
        // lead 天（去年部分）全为 0 秒。
        assertEquals(0L, cells.first().seconds)
    }

    @Test
    fun `a past year renders complete to dec 31`() {
        val today = IsoDay(2025, 3, 1)
        val seconds = mapOf(IsoDay(2024, 2, 29) to 400L)
        val cells = aggregator.yearHeatmap(seconds, 2024, today)
        assertEquals(IsoDay(2024, 12, 31), cells.last().day)
        val leap = cells.first { it.day == IsoDay(2024, 2, 29) }
        assertEquals(400L, leap.seconds)
        assertEquals(2, leap.level)
    }

    @Test
    fun `future year yields nothing`() {
        val cells = aggregator.yearHeatmap(emptyMap(), 2030, IsoDay(2025, 1, 1))
        assertTrue(cells.isEmpty())
    }
}

class ManualStatsTest {

    private val store = InMemoryManualStatsStore()
    private val repo = ManualStatsRepository(store)
    private var now = 1_000_000L

    @Test
    fun `valid entry is stored and listed`() = runBlocking {
        val entry = repo.add(day = "2026-12-07", seconds = 1200, words = 3000, nowMillis = now)
        assertEquals(1, store.size())
        assertEquals("2026-12-07", entry.day)
        assertEquals(1200L, entry.seconds)
    }

    @Test
    fun `validation mirrors the desktop limits`() {
        fun errorOf(day: String, seconds: Long, words: Long): String =
            ManualStatEntry.validate(day, seconds, words, nowMillis = 0L)
                .exceptionOrNull()?.message.orEmpty()

        // 顺序：date → seconds → words（与桌面 validateManualEntry 一致）。
        assertEquals(
            ManualEntryError.INVALID_DATE.name,
            errorOf("2026/12/07", 60, 0),
        )
        assertEquals(
            ManualEntryError.INVALID_SECONDS.name,
            errorOf("2026-12-07", 0, 0),
        )
        assertEquals(
            ManualEntryError.SECONDS_TOO_LARGE.name,
            errorOf("2026-12-07", 86_401, 0),
        )
        assertEquals(
            ManualEntryError.INVALID_WORDS.name,
            errorOf("2026-12-07", 60, -1),
        )
        assertEquals(
            ManualEntryError.WORDS_TOO_LARGE.name,
            errorOf("2026-12-07", 60, 10_000_001),
        )
        // 恰好压线的合法值。
        assertTrue(ManualStatEntry.validate("2026-12-07", 86_400, 10_000_000, nowMillis = 0L).isSuccess)
    }

    @Test
    fun `merge adds manual seconds and words onto engine days`() = runBlocking {
        repo.add(day = "2026-12-07", seconds = 600, words = 800, nowMillis = now++)
        val (seconds, words) = repo.mergedInto(
            secondsByDay = mapOf(IsoDay(2026, 12, 7) to 1200L),
            wordsByDay = mapOf(IsoDay(2026, 12, 7) to 200L, IsoDay(2026, 12, 6) to 50L),
        )
        assertEquals(1800L, seconds[IsoDay(2026, 12, 7)])
        assertEquals(1000L, words[IsoDay(2026, 12, 7)])
        // 无手动补录的日不受影响。
        assertEquals(50L, words[IsoDay(2026, 12, 6)])
    }

    @Test
    fun `remove deletes by key`() = runBlocking {
        val entry = repo.add(day = "2026-12-07", seconds = 60, words = 0, nowMillis = now)
        repo.remove(entry.key)
        assertEquals(0, store.size())
    }

    @Test
    fun `words-only entry with zero seconds is accepted`() = runBlocking {
        val validated = ManualStatEntry.validate("2026-12-07", 0L, 2500L, nowMillis = now)
        assertTrue(validated.isSuccess)
        val entry = repo.add(day = "2026-12-07", seconds = 0L, words = 2500L, nowMillis = now)
        assertEquals(0L, entry.seconds)
        assertEquals(2500L, entry.words)
        assertEquals(1, store.size())
    }

    @Test
    fun `zero seconds only rejected when words are not positive`() {
        fun errorOf(seconds: Long, words: Long): String =
            ManualStatEntry.validate("2026-12-07", seconds, words, nowMillis = 0L)
                .exceptionOrNull()?.message.orEmpty()

        assertEquals(ManualEntryError.INVALID_SECONDS.name, errorOf(0L, 0L))
        assertEquals(ManualEntryError.INVALID_SECONDS.name, errorOf(-1L, 500L))
        assertEquals(ManualEntryError.INVALID_SECONDS.name, errorOf(-60L, 0L))
        assertEquals(ManualEntryError.INVALID_WORDS.name, errorOf(0L, -10L))
        assertTrue(ManualStatEntry.validate("2026-12-07", 1L, 0L, nowMillis = 0L).isSuccess)
        assertTrue(ManualStatEntry.validate("2026-12-07", 0L, 1L, nowMillis = 0L).isSuccess)
    }

    @Test
    fun `rapid adds in the same millisecond never overwrite each other`() = runBlocking {
        val a = repo.add(day = "2026-12-07", seconds = 0L, words = 100L, nowMillis = now)
        val b = repo.add(day = "2026-12-07", seconds = 120L, words = 0L, nowMillis = now)
        assertTrue(a.key != b.key)
        assertEquals(2, store.size())
    }
}
