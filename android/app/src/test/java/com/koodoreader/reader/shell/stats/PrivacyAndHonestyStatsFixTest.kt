package com.koodoreader.reader.shell.stats

import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.core.data.entity.WordEntity
import com.koodoreader.feature.stats.IsoDay
import com.koodoreader.feature.stats.ManualStatEntry
import com.koodoreader.feature.stats.ReadingGoals
import com.koodoreader.feature.stats.ReadingSession
import com.koodoreader.feature.stats.StatsPeriod
import com.koodoreader.reader.shell.org.BookOrgSnapshot
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

class PrivacyAndHonestyStatsFixTest {

    private fun session(
        key: String,
        bookKey: String,
        day: IsoDay,
        seconds: Long,
        words: Long = 0L,
    ): ReadingSession = ReadingSession(
        key = key,
        bookKey = bookKey,
        day = day,
        seconds = seconds,
        words = words,
        startMillis = StatsRangeLogic.localDayStartMillis(day.epochDay) + 3_600_000L,
        endMillis = StatsRangeLogic.localDayStartMillis(day.epochDay) + 3_600_000L + seconds * 1_000L,
    )

    @Test
    fun `effectiveSessionsForStats filters short sessions as a whole and keeps zero min unchanged`() {
        val day = IsoDay(2026, 12, 24)
        val sessions = listOf(
            session("s1", "b1", day, seconds = 29L, words = 500L),
            session("s2", "b1", day, seconds = 30L, words = 600L),
            session("s3", "b1", day, seconds = 120L, words = 1_000L),
        )
        assertEquals(listOf("s2", "s3"), effectiveSessionsForStats(sessions, 30L).map { it.key })
        assertEquals(sessions, effectiveSessionsForStats(sessions, 0L))
        assertEquals(sessions, effectiveSessionsForStats(sessions, -5L))
    }

    @Test
    fun `slice and overview share identical seconds words activeDays and speed rules`() {
        val today = IsoDay(2026, 12, 24)
        val yesterday = IsoDay.ofEpochDay(today.epochDay - 1L)
        val wordsOnlyDay = IsoDay.ofEpochDay(today.epochDay - 2L)

        val sessions = listOf(
            session("s1", "b1", today, seconds = 1_800L, words = 900L),
            session("short", "b1", today, seconds = 20L, words = 100L), // excluded as a whole
            session("priv", "secret", today, seconds = 900L, words = 900L), // hidden private
            session("trash", "trash", today, seconds = 600L, words = 600L), // hidden trashed
            session("sYesterday", "b2", yesterday, seconds = 600L, words = 1_200L),
        )
        val manual = listOf(
            ManualStatEntry(key = "mWordsOnly", day = wordsOnlyDay.toString(), seconds = 0L, words = 500L, bookKey = null),
            ManualStatEntry(key = "mTimer", day = yesterday.toString(), seconds = 300L, words = 0L, bookKey = "b3"),
            ManualStatEntry(key = "mPriv", day = today.toString(), seconds = 999L, words = 999L, bookKey = "secret"),
        )
        val hidden = setOf("secret", "trash")

        val slice = computeStatsPeriodSlice(
            period = StatsPeriod.MONTH,
            offset = 0,
            today = today,
            earliest = IsoDay(2026, 12, 1),
            sessions = sessions,
            manualEntries = manual,
            hiddenBookKeys = hidden,
            minSessionSeconds = 30,
            averageByReadingDays = true,
        )
        val overview = computeOverviewPeriodTotals(
            startEpoch = slice.startEpoch,
            endEpoch = slice.endEpoch,
            isAllTime = false,
            todayEpochDay = today.epochDay,
            sessions = sessions,
            manualEntries = manual,
            hiddenBookKeys = hidden,
            minSessionSeconds = 30,
            averageByReadingDays = true,
            finishedAtByKey = emptyMap(),
            activeBookKeys = listOf("b1", "b2", "b3"),
            noteEpochDays = emptyList(),
        )

        assertEquals(2_700L, slice.totalSeconds)
        assertEquals(2_600L, slice.totalWords)
        assertEquals(3, slice.activeDays) // Dec 22 (words-only manual), Dec 23, Dec 24

        assertEquals(slice.totalSeconds, overview.totalSeconds)
        assertEquals(slice.totalWords, overview.totalWords)
        assertEquals(slice.activeDays, overview.activeDays)
        assertEquals(slice.avgSeconds, overview.avgSeconds)
        assertEquals(Math.round(2_600.0 / 3.0), slice.avgWords)
        assertEquals(overview.activeDays.toLong(), overview.avgDenominator)

        // Speed denominator excludes mTimer's 300s (words=0) and short session's 20s:
        // timedWordsSeconds = 1800 (s1) + 600 (sYesterday) = 2400s -> 2600 * 60 / 2400 = 65.
        assertEquals(65L, overview.wordsPerMinute)
    }

    @Test
    fun `words only manual day counts as one active day in both slice and overview`() {
        val wordsDay = IsoDay(2026, 12, 20)
        val manual = listOf(
            ManualStatEntry(key = "m1", day = wordsDay.toString(), seconds = 0L, words = 500L, bookKey = null),
        )
        val sliceForWordsDay = computeStatsPeriodSlice(
            period = StatsPeriod.DAY,
            offset = -4,
            today = IsoDay(2026, 12, 24),
            earliest = IsoDay(2026, 12, 1),
            sessions = emptyList(),
            manualEntries = manual,
            hiddenBookKeys = emptySet(),
            minSessionSeconds = 30,
            averageByReadingDays = true,
        )
        assertEquals(wordsDay, sliceForWordsDay.range.start)
        assertEquals(0L, sliceForWordsDay.totalSeconds)
        assertEquals(500L, sliceForWordsDay.totalWords)
        assertEquals(1, sliceForWordsDay.activeDays)

        val overview = computeOverviewPeriodTotals(
            startEpoch = wordsDay.epochDay,
            endEpoch = wordsDay.epochDay,
            isAllTime = false,
            todayEpochDay = IsoDay(2026, 12, 24).epochDay,
            sessions = emptyList(),
            manualEntries = manual,
            hiddenBookKeys = emptySet(),
            minSessionSeconds = 30,
            averageByReadingDays = true,
            finishedAtByKey = emptyMap(),
            activeBookKeys = emptyList(),
            noteEpochDays = emptyList(),
        )
        assertEquals(1, overview.activeDays)
        assertEquals(0L, overview.totalSeconds)
        assertEquals(500L, overview.totalWords)
        assertEquals(0L, overview.wordsPerMinute)
    }

    @Test
    fun `wordsPerMinute is zero when only untimed words or zero words exist`() {
        val today = IsoDay(2026, 12, 24)
        // words > 0 but zero timed seconds -> no meaningful speed -> 0 (no divide-by-zero)
        val untimedWords = computeOverviewPeriodTotals(
            startEpoch = today.epochDay,
            endEpoch = today.epochDay,
            isAllTime = false,
            todayEpochDay = today.epochDay,
            sessions = listOf(session("s", "b1", today, seconds = 0L, words = 800L)),
            manualEntries = emptyList(),
            hiddenBookKeys = emptySet(),
            minSessionSeconds = 0,
            averageByReadingDays = false,
            finishedAtByKey = emptyMap(),
            activeBookKeys = listOf("b1"),
            noteEpochDays = emptyList(),
        )
        assertEquals(0L, untimedWords.wordsPerMinute)
        assertEquals(1, untimedWords.activeDays)

        val onlyTimerSeconds = computeOverviewPeriodTotals(
            startEpoch = today.epochDay,
            endEpoch = today.epochDay,
            isAllTime = false,
            todayEpochDay = today.epochDay,
            sessions = listOf(session("s", "b1", today, seconds = 1_200L, words = 0L)),
            manualEntries = emptyList(),
            hiddenBookKeys = emptySet(),
            minSessionSeconds = 0,
            averageByReadingDays = false,
            finishedAtByKey = emptyMap(),
            activeBookKeys = listOf("b1"),
            noteEpochDays = emptyList(),
        )
        assertEquals(1_200L, onlyTimerSeconds.totalSeconds)
        assertEquals(0L, onlyTimerSeconds.wordsPerMinute)
    }

    @Test
    fun `buildStatsBadgeInput honors minSessionSeconds when provided and defaults to unfiltered sessions`() {
        val today = IsoDay(2026, 12, 24)
        val books = listOf(BookEntity(key = "b1", name = "One"))
        val sessions = listOf(
            session("s1", "b1", today, seconds = 120L, words = 500L),
            session("short", "b1", today, seconds = 10L, words = 200L),
        )
        fun input(minSec: Long = 0L) = buildStatsBadgeInput(
            books = books,
            hiddenBookKeys = emptySet(),
            sessions = sessions,
            manualEntries = emptyList(),
            annotations = emptyList(),
            savedWordsCount = 0,
            progressFractions = emptyMap(),
            orgSnapshot = BookOrgSnapshot(),
            goals = ReadingGoals(dailyWords = 0, dailyMinutes = 0, yearlyBooks = 0),
            todayEpochDay = today.epochDay,
            minSessionSeconds = minSec,
        )
        assertEquals(120L, input(30L).totalSeconds)
        assertEquals(500L, input(30L).totalWords)
        assertEquals(130L, input().totalSeconds)
        assertEquals(700L, input().totalWords)
    }

    @Test
    fun `countVisibleSavedWords drops private and trashed book words but keeps dictionary words`() {
        val words = listOf(
            WordEntity(key = "w1", bookKey = "b1", word = "alpha"),
            WordEntity(key = "w2", bookKey = "p1", word = "secret"),
            WordEntity(key = "w3", bookKey = null, word = "lookup"),
            WordEntity(key = "w4", bookKey = "t1", word = "trashed"),
        )
        assertEquals(2, countVisibleSavedWords(words, setOf("p1", "t1")))
        assertEquals(4, countVisibleSavedWords(words, emptySet()))
    }

    @Test
    fun `manual sheet visible books require both showPrivate and gate unlock and never list trashed`() {
        val books = listOf(
            BookEntity(key = "b1", name = "Alpha"),
            BookEntity(key = "p1", name = "SecretTitle", isPrivate = true),
            BookEntity(key = "t1", name = "TrashedTitle"),
        )
        val trashed = setOf("t1")

        assertEquals(
            listOf("b1"),
            filterManualSheetVisibleBooks(books, trashed, showPrivate = false, gateUnlocked = false).map { it.key },
        )
        // showPrivate=true alone must NOT expose private books without gate unlock.
        assertEquals(
            listOf("b1"),
            filterManualSheetVisibleBooks(books, trashed, showPrivate = true, gateUnlocked = false).map { it.key },
        )
        assertEquals(
            listOf("b1"),
            filterManualSheetVisibleBooks(books, trashed, showPrivate = false, gateUnlocked = true).map { it.key },
        )
        assertEquals(
            listOf("Alpha", "SecretTitle"),
            filterManualSheetVisibleBooks(books, trashed, showPrivate = true, gateUnlocked = true).map { it.name },
        )
    }

    @Test
    fun `manual sheet recent entries never resolve hidden private or trashed titles`() {
        val books = listOf(
            BookEntity(key = "b1", name = "Alpha"),
            BookEntity(key = "p1", name = "SecretTitle", isPrivate = true),
            BookEntity(key = "t1", name = "TrashedTitle"),
        )
        val entries = listOf(
            ManualStatEntry(key = "m1", day = "2026-12-24", seconds = 60L, words = 100L, bookKey = "b1"),
            ManualStatEntry(key = "m2", day = "2026-12-24", seconds = 60L, words = 100L, bookKey = "p1", note = "secret note"),
            ManualStatEntry(key = "m3", day = "2026-12-23", seconds = 0L, words = 50L, bookKey = null),
            ManualStatEntry(key = "m4", day = "2026-12-22", seconds = 60L, words = 0L, bookKey = "t1"),
        )
        val lockedVisible = filterManualSheetVisibleBooks(books, setOf("t1"), showPrivate = false, gateUnlocked = false)
        val visibleKeys = lockedVisible.map { it.key }.toSet()
        val visibleByKey = lockedVisible.associateBy { it.key }
        val recent = filterManualSheetRecentEntries(entries, visibleKeys)

        assertEquals(listOf("b1", null), recent.map { it.bookKey })
        assertFalse(recent.any { it.bookKey == "p1" || it.note?.contains("secret") == true })
        assertFalse(visibleByKey.values.any { it.name == "SecretTitle" || it.name == "TrashedTitle" })

        // Unlocked and switched on: private entries allowed, trashed entries still excluded.
        val unlockedVisible = filterManualSheetVisibleBooks(books, setOf("t1"), showPrivate = true, gateUnlocked = true)
        val unlockedRecent = filterManualSheetRecentEntries(entries, unlockedVisible.map { it.key }.toSet())
        assertEquals(listOf("b1", "p1", null), unlockedRecent.map { it.bookKey })
        assertFalse(unlockedRecent.any { it.bookKey == "t1" })
    }

    @Test
    fun `annual reader year count uses selected year rather than current year`() {
        assertEquals(2, annualReaderYearCount(selectedYear = 2024, sinceYear = 2023))
        assertEquals(4, annualReaderYearCount(selectedYear = 2026, sinceYear = 2023))
        assertEquals(1, annualReaderYearCount(selectedYear = 2023, sinceYear = 2023))
        assertEquals(1, annualReaderYearCount(selectedYear = 2022, sinceYear = 2023))
    }

    @Test
    fun `timeline estimated words are flagged and formatted with tilde`() {
        assertEquals(1_000L to false, timelineWordsWithEstimate(recordedWords = 1_000L, totalChars = 20_000, fraction = 0.5))
        assertEquals(10_000L to true, timelineWordsWithEstimate(recordedWords = 0L, totalChars = 20_000, fraction = 0.5))
        assertEquals(0L to false, timelineWordsWithEstimate(recordedWords = 0L, totalChars = null, fraction = 0.5))

        assertEquals("~10,000", formatTimelineWordsValue(10_000L, true, "10,000"))
        assertEquals("1,000", formatTimelineWordsValue(1_000L, false, "1,000"))
    }

    @Test
    fun `statsActiveDayCount unions days with positive seconds or positive words`() {
        val seconds = mapOf(10L to 60L, 11L to 0L, 12L to 30L)
        val words = mapOf(10L to 0L, 11L to 500L, 13L to 20L, 14L to 0L)
        assertEquals(4, statsActiveDayCount(seconds, words)) // days 10, 11, 12, 13
    }
}
