package com.koodoreader.reader.shell.stats

/**
 * Effective daily-goal period starting on [fromEpochDay] (inclusive, civil epoch day).
 * Both zero means no daily goal was set during this period.
 */
data class GoalPeriod(
    val fromEpochDay: Long,
    val dailyMinutes: Int,
    val dailyWords: Int,
)

/**
 * Pure encoding and lookup logic for the daily goal history table.
 * Persisted as `from1:min1:word1;from2:min2:word2` (no org.json dependency).
 *
 * Migration note: on first launch after upgrading, the current goals are recorded
 * starting from the initial day ([initialStartEpochDay]) so pre-existing reading
 * history keeps its original goal semantics; later edits only take effect from
 * their own effective day and never rewrite earlier periods.
 */
object GoalHistoryLogic {

    fun encodePeriods(periods: List<GoalPeriod>): String =
        normalize(periods).joinToString(";") { "${it.fromEpochDay}:${it.dailyMinutes}:${it.dailyWords}" }

    fun decodePeriods(raw: String?): List<GoalPeriod> {
        if (raw.isNullOrBlank()) return emptyList()
        val byStart = HashMap<Long, GoalPeriod>()
        raw.split(';').forEach { token ->
            val parts = token.trim().split(':')
            if (parts.size != 3) return@forEach
            val from = parts[0].trim().toLongOrNull() ?: return@forEach
            val min = parts[1].trim().toIntOrNull() ?: return@forEach
            val words = parts[2].trim().toIntOrNull() ?: return@forEach
            byStart[from] = GoalPeriod(from, min.coerceAtLeast(0), words.coerceAtLeast(0))
        }
        return byStart.values.sortedBy { it.fromEpochDay }
    }

    /**
     * Inserts or updates the segment starting at [fromEpochDay].
     * If a segment already starts on [fromEpochDay] (e.g. today's segment when
     * [fromEpochDay] is today), only that segment is replaced; otherwise a new
     * segment is inserted at its chronological position (appended when it is the
     * latest). All other historical segments keep their original values.
     */
    fun upsertGoalPeriod(
        periods: List<GoalPeriod>,
        fromEpochDay: Long,
        newMinutes: Int,
        newWords: Int,
    ): List<GoalPeriod> {
        val clean = normalize(periods)
        val entry = GoalPeriod(fromEpochDay, newMinutes.coerceAtLeast(0), newWords.coerceAtLeast(0))
        val sameStartIndex = clean.indexOfFirst { it.fromEpochDay == fromEpochDay }
        if (sameStartIndex >= 0) {
            return clean.toMutableList().apply { set(sameStartIndex, entry) }
        }
        val insertIndex = clean.indexOfFirst { it.fromEpochDay > fromEpochDay }
            .let { if (it < 0) clean.size else it }
        return clean.toMutableList().apply { add(insertIndex, entry) }
    }

    /**
     * Effective `(dailyMinutes, dailyWords)` on [dayEpoch].
     * Picks the last segment with `fromEpochDay <= dayEpoch`; days before the first
     * recorded segment fall back to the earliest segment (not today's goal), and
     * only an empty table falls back to [fallbackCurrent].
     */
    fun goalForDay(
        periods: List<GoalPeriod>,
        dayEpoch: Long,
        fallbackCurrent: Pair<Int, Int>,
    ): Pair<Int, Int> {
        if (periods.isEmpty()) return fallbackCurrent
        val match = periods.filter { it.fromEpochDay <= dayEpoch }.maxByOrNull { it.fromEpochDay }
            ?: periods.minByOrNull { it.fromEpochDay }
        return if (match != null) Pair(match.dailyMinutes, match.dailyWords) else fallbackCurrent
    }

    /**
     * First-day coverage for the initial migration segment: earliest activity day
     * (when known) or at least the current year start / last 365 days, never after today.
     */
    fun initialStartEpochDay(
        earliestActivityEpochDay: Long?,
        todayEpochDay: Long,
        firstDayOfCurrentYearEpochDay: Long,
    ): Long {
        val recentBase = minOf(firstDayOfCurrentYearEpochDay, todayEpochDay)
        return if (earliestActivityEpochDay != null) {
            minOf(recentBase, earliestActivityEpochDay, todayEpochDay)
        } else {
            minOf(recentBase, todayEpochDay - 365L)
        }
    }

    private fun normalize(periods: List<GoalPeriod>): List<GoalPeriod> {
        if (periods.isEmpty()) return emptyList()
        val byStart = HashMap<Long, GoalPeriod>(periods.size)
        periods.forEach { p ->
            byStart[p.fromEpochDay] = GoalPeriod(
                p.fromEpochDay,
                p.dailyMinutes.coerceAtLeast(0),
                p.dailyWords.coerceAtLeast(0),
            )
        }
        return byStart.values.sortedBy { it.fromEpochDay }
    }
}
