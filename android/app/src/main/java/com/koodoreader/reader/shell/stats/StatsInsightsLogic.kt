package com.koodoreader.reader.shell.stats

import com.koodoreader.feature.stats.ReadingGoals
import java.util.Calendar

/** Pure goal-calendar and achievement calculations (no Android / Room). */
enum class GoalDayMark { NONE, READ_ONLY, ONE_MET, ALL_MET }

object GoalCalendarLogic {

    /**
     * Goal mark for one calendar day.
     * When no daily goal is configured, reading activity yields [GoalDayMark.READ_ONLY]
     * (never [GoalDayMark.ALL_MET]) so goal achievements are not fabricated.
     */
    fun markForDay(
        epochDay: Long,
        secondsByDay: Map<Long, Long>,
        wordsByDay: Map<Long, Long>,
        goals: ReadingGoals,
    ): GoalDayMark = markForValues(
        seconds = secondsByDay[epochDay] ?: 0L,
        words = wordsByDay[epochDay] ?: 0L,
        dailyMinutes = goals.dailyMinutes,
        dailyWords = goals.dailyWords,
    )

    fun markForDay(
        epochDay: Long,
        secondsByDay: Map<Long, Long>,
        wordsByDay: Map<Long, Long>,
        dailyMinutes: Int,
        dailyWords: Int,
    ): GoalDayMark = markForValues(
        seconds = secondsByDay[epochDay] ?: 0L,
        words = wordsByDay[epochDay] ?: 0L,
        dailyMinutes = dailyMinutes,
        dailyWords = dailyWords,
    )

    fun markForValues(seconds: Long, words: Long, dailyMinutes: Int, dailyWords: Int): GoalDayMark {
        val timeEnabled = dailyMinutes > 0
        val wordEnabled = dailyWords > 0
        if (!timeEnabled && !wordEnabled) {
            return if (seconds > 0L || words > 0L) GoalDayMark.READ_ONLY else GoalDayMark.NONE
        }
        var met = 0
        var enabled = 0
        if (timeEnabled) {
            enabled++
            if (seconds >= dailyMinutes * 60L) met++
        }
        if (wordEnabled) {
            enabled++
            if (words >= dailyWords) met++
        }
        return when {
            met == 0 -> GoalDayMark.NONE
            met == enabled -> GoalDayMark.ALL_MET
            else -> GoalDayMark.ONE_MET
        }
    }

    /**
     * Streaks of consecutive reading days (`seconds > 0`), independent of any goal.
     * Triple(totalReadingDays, currentStreak, longestStreak).
     */
    fun summarizeReadingStreaks(
        secondsByDay: Map<Long, Long>,
        todayEpochDay: Long? = null,
    ): Triple<Int, Int, Int> {
        val activeDays = secondsByDay.entries
            .filter { it.value > 0L && (todayEpochDay == null || it.key <= todayEpochDay) }
            .map { it.key }
            .toSortedSet()
        if (activeDays.isEmpty()) return Triple(0, 0, 0)

        var longest = 0
        var run = 0
        var prev: Long? = null
        for (day in activeDays) {
            run = if (prev != null && day == prev + 1L) run + 1 else 1
            if (run > longest) longest = run
            prev = day
        }
        val anchor = when {
            todayEpochDay == null -> activeDays.last()
            todayEpochDay in activeDays -> todayEpochDay
            else -> todayEpochDay - 1L
        }
        var cursor = anchor
        var current = 0
        while (cursor in activeDays) {
            current++
            cursor--
        }
        return Triple(activeDays.size, current, longest)
    }

    /**
     * Strictly goal-based achievement summary using [periods] (or [goals] when empty).
     * Days without an active daily goal never count as goal-met days.
     * Triple(totalDaysFullyMet, currentStreak, longestStreak).
     */
    fun summarizeGoalStreaks(
        secondsByDay: Map<Long, Long>,
        wordsByDay: Map<Long, Long>,
        goals: ReadingGoals,
        todayEpochDay: Long,
        periods: List<GoalPeriod> = emptyList(),
    ): Triple<Int, Int, Int> {
        val activeDays = (secondsByDay.keys + wordsByDay.keys).filter { it <= todayEpochDay }.toSortedSet()
        val fallback = Pair(goals.dailyMinutes, goals.dailyWords)
        val allMetDays = HashSet<Long>()
        for (d in activeDays) {
            val (minGoal, wordGoal) = GoalHistoryLogic.goalForDay(periods, d, fallback)
            if (markForDay(d, secondsByDay, wordsByDay, minGoal, wordGoal) == GoalDayMark.ALL_MET) {
                allMetDays.add(d)
            }
        }
        return summarizeMetDays(allMetDays, todayEpochDay)
    }

    fun countGoalMetDays(
        startEpochDay: Long,
        endEpochDayInclusive: Long,
        secondsByDay: Map<Long, Long>,
        wordsByDay: Map<Long, Long>,
        goals: ReadingGoals,
        periods: List<GoalPeriod> = emptyList(),
    ): Int {
        if (endEpochDayInclusive < startEpochDay) return 0
        val fallback = Pair(goals.dailyMinutes, goals.dailyWords)
        var count = 0
        var d = startEpochDay
        while (d <= endEpochDayInclusive) {
            val (minGoal, wordGoal) = GoalHistoryLogic.goalForDay(periods, d, fallback)
            if (markForDay(d, secondsByDay, wordsByDay, minGoal, wordGoal) == GoalDayMark.ALL_MET) count++
            if (d == Long.MAX_VALUE) break
            d++
        }
        return count
    }

    /**
     * Legacy current-goal summary kept for source compatibility: when goals are off
     * it falls back to the reading streak. New screens should use [summarizeGoalStreaks]
     * (strictly goal-based) or [summarizeReadingStreaks] (reading streak).
     * Triple(totalDaysFullyMet, currentStreak, longestStreak).
     */
    fun summarizeStreaks(
        secondsByDay: Map<Long, Long>,
        wordsByDay: Map<Long, Long>,
        goals: ReadingGoals,
        todayEpochDay: Long,
    ): Triple<Int, Int, Int> {
        if (goals.dailyMinutes <= 0 && goals.dailyWords <= 0) {
            return summarizeReadingStreaks(secondsByDay, todayEpochDay)
        }
        return summarizeGoalStreaks(secondsByDay, wordsByDay, goals, todayEpochDay)
    }

    private fun summarizeMetDays(allMetDays: Set<Long>, todayEpochDay: Long): Triple<Int, Int, Int> {
        if (allMetDays.isEmpty()) return Triple(0, 0, 0)
        val sortedDays = allMetDays.filter { it <= todayEpochDay }.sorted()
        if (sortedDays.isEmpty()) return Triple(0, 0, 0)
        var longest = 0
        var run = 0
        var prev: Long? = null
        for (day in sortedDays) {
            run = if (prev != null && day == prev + 1) run + 1 else 1
            if (run > longest) longest = run
            prev = day
        }
        // Current streak: count backwards from today (or yesterday if today not met yet).
        var cursor = if (todayEpochDay in allMetDays) todayEpochDay else todayEpochDay - 1L
        var current = 0
        while (cursor in allMetDays) {
            current++
            cursor--
        }
        return Triple(sortedDays.size, current, longest)
    }

    /** Whether the goal calendar year switcher may navigate to [targetYear] (never future years). */
    fun canStepToYear(targetYear: Int, currentYear: Int, minYear: Int = 2000): Boolean =
        targetYear in minYear..currentYear

    /**
     * Monday-first weeks for a month. `0` is an empty padding slot, `1..31` is a
     * day of month. Always returns 4..6 rows of 7 columns.
     */
    fun monthWeeks(year: Int, month1Based: Int): List<List<Int>> {
        val cal = Calendar.getInstance().apply {
            clear()
            set(year, (month1Based - 1).coerceIn(0, 11), 1, 12, 0, 0)
        }
        val daysInMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
        // Calendar.MONDAY..SUNDAY: convert to Monday=0..Sunday=6
        val firstDow = cal.get(Calendar.DAY_OF_WEEK)
        val leading = (firstDow - Calendar.MONDAY + 7) % 7
        val cells = ArrayList<Int>(leading + daysInMonth)
        repeat(leading) { cells.add(0) }
        for (day in 1..daysInMonth) cells.add(day)
        while (cells.size % 7 != 0) cells.add(0)
        return cells.chunked(7)
    }

    /** Civil epoch day (days since 1970-01-01 of the calendar date, matching [IsoDay]). */
    fun epochDayOf(year: Int, month1Based: Int, day: Int): Long =
        com.koodoreader.feature.stats.IsoDay(year, month1Based, day).epochDay
}

data class BadgeInput(
    val totalSeconds: Long = 0L,
    val totalWords: Long = 0L,
    val finishedBooks: Int = 0,
    val activeDays: Int = 0,
    val goalMetDays: Int = 0,
    val nightDays: Int = 0,
    val morningDays: Int = 0,
    val highlights: Int = 0,
    val notes: Int = 0,
    val savedWords: Int = 0,
    val formatsRead: Int = 0,
    val rereadBooks: Int = 0,
    /** Longest consecutive reading streak (seconds > 0), independent of daily goals. */
    val longestStreak: Int = 0,
)

data class BadgeProgress(
    val id: String,
    val groupLabelKey: String,
    val nameKey: String,
    val iconName: String,
    val current: Long,
    val target: Long,
    val unit: String = "",
) {
    val unlocked: Boolean get() = current >= target
    val fraction: Float get() = if (target <= 0) 1f else (current.toFloat() / target).coerceIn(0f, 1f)
}

object AchievementsLogic {

    const val GROUP_ACCUMULATE = "Reading accumulation"
    const val GROUP_PERSISTENCE = "Persistence"
    const val GROUP_STYLE = "Reading style"

    fun compute(input: BadgeInput): List<BadgeProgress> = listOf(
        // 阅读积累
        BadgeProgress("hours_50", GROUP_ACCUMULATE, "Book Pages & Time", "hourglass", input.totalSeconds / 3600L, 50, "h"),
        BadgeProgress("words_1m", GROUP_ACCUMULATE, "Million Words", "note", input.totalWords, 1_000_000L, "w"),
        BadgeProgress("books_10", GROUP_ACCUMULATE, "Close the Book", "book", input.finishedBooks.toLong(), 10L),
        BadgeProgress("books_30", GROUP_ACCUMULATE, "Well-Read", "books", input.finishedBooks.toLong(), 30L),
        BadgeProgress("words_5m", GROUP_ACCUMULATE, "Ocean of Words", "quote", input.totalWords, 5_000_000L, "w"),
        BadgeProgress("formats_3", GROUP_ACCUMULATE, "Omnivore", "layers", input.formatsRead.toLong(), 3L),
        // 坚持
        BadgeProgress("days_7", GROUP_PERSISTENCE, "Daily Pages", "calendar", input.activeDays.toLong(), 7L),
        BadgeProgress("days_30", GROUP_PERSISTENCE, "Steadfast", "calendar_check", input.activeDays.toLong(), 30L),
        BadgeProgress("streak_7", GROUP_PERSISTENCE, "Never Miss", "flame", input.longestStreak.toLong(), 7L),
        BadgeProgress("days_100", GROUP_PERSISTENCE, "Hundred Days", "trophy", input.activeDays.toLong(), 100L),
        BadgeProgress("night_10", GROUP_PERSISTENCE, "Night Owl", "moon", input.nightDays.toLong(), 10L),
        BadgeProgress("morning_10", GROUP_PERSISTENCE, "Early Bird", "sun", input.morningDays.toLong(), 10L),
        // 读法
        BadgeProgress("hl_50", GROUP_STYLE, "Excerpt Collector", "pen_box", input.highlights.toLong(), 50L),
        BadgeProgress("note_20", GROUP_STYLE, "Thoughtful Reader", "edit", input.notes.toLong(), 20L),
        BadgeProgress("word_30", GROUP_STYLE, "Word Hunter", "type", input.savedWords.toLong(), 30L),
        BadgeProgress("hl_200", GROUP_STYLE, "Annotation Master", "bookmark", input.highlights.toLong(), 200L),
        BadgeProgress("reread_3", GROUP_STYLE, "Revisit", "sync", input.rereadBooks.toLong(), 3L),
        BadgeProgress("books_1", GROUP_STYLE, "First Finish", "check_circle", input.finishedBooks.toLong(), 1L),
    )

    fun groupOrder(): List<String> = listOf(GROUP_ACCUMULATE, GROUP_PERSISTENCE, GROUP_STYLE)
}
