package com.koodoreader.reader.shell.stats

import com.koodoreader.feature.stats.IsoDay
import com.koodoreader.feature.stats.StatsPeriods
import java.util.Calendar
import java.util.TimeZone

/** Pure range / finished-at / month-bucket helpers shared by stats screens and JVM tests. */
object StatsRangeLogic {

    /** True iff [finishedAtMillis] is non-zero and inside `[startInclusiveMillis, endExclusiveMillis)`. */
    fun isFinishedInRange(
        finishedAtMillis: Long?,
        startInclusiveMillis: Long,
        endExclusiveMillis: Long,
    ): Boolean =
        finishedAtMillis != null &&
            finishedAtMillis > 0L &&
            finishedAtMillis in startInclusiveMillis until endExclusiveMillis

    /** Local midnight (device default time zone unless [timeZone] given) for a civil epoch day. */
    fun localDayStartMillis(epochDay: Long, timeZone: TimeZone = TimeZone.getDefault()): Long {
        val iso = IsoDay.ofEpochDay(epochDay)
        return Calendar.getInstance(timeZone).apply {
            clear()
            set(iso.year, iso.month - 1, iso.day, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    /** `[startMillis, endExclusiveMillis)` covering inclusive civil epoch days `[startDay, endDay]`. */
    fun epochDayBoundsMillis(
        startEpochDayInclusive: Long,
        endEpochDayInclusive: Long,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): Pair<Long, Long> {
        val startMs = localDayStartMillis(startEpochDayInclusive, timeZone)
        val endMs = localDayStartMillis(endEpochDayInclusive + 1L, timeZone)
        return Pair(startMs, endMs)
    }

    fun isFinishedInEpochDays(
        finishedAtMillis: Long?,
        startEpochDayInclusive: Long,
        endEpochDayInclusive: Long,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): Boolean {
        if (endEpochDayInclusive < startEpochDayInclusive) return false
        val (startMs, endMs) = epochDayBoundsMillis(startEpochDayInclusive, endEpochDayInclusive, timeZone)
        return isFinishedInRange(finishedAtMillis, startMs, endMs)
    }

    fun countFinishedInEpochDays(
        finishedAtByKey: Map<String, Long>,
        bookKeys: Iterable<String>,
        startEpochDayInclusive: Long,
        endEpochDayInclusive: Long,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): Int {
        if (endEpochDayInclusive < startEpochDayInclusive) return 0
        val (startMs, endMs) = epochDayBoundsMillis(startEpochDayInclusive, endEpochDayInclusive, timeZone)
        return bookKeys.count { key -> isFinishedInRange(finishedAtByKey[key], startMs, endMs) }
    }

    /**
     * End of the prior-year comparison window:
     * - past full year (`year < today.year`): Dec 31 of `year - 1` (full year vs full year);
     * - current year (`year == today.year`): same month/day last year, with Feb 29
     *   clamped to Feb 28 when the previous year is not a leap year.
     */
    fun previousYearComparisonEndEpoch(year: Int, today: IsoDay): Long {
        val prevYear = year - 1
        if (year < today.year) return IsoDay(prevYear, 12, 31).epochDay
        val month = today.month.coerceIn(1, 12)
        val maxDay = StatsPeriods.daysInMonth(prevYear, month)
        val day = today.day.coerceIn(1, maxDay)
        return IsoDay(prevYear, month, day).epochDay
    }
}

data class MonthlyTrendResult(
    val bars: List<Long>,
    /** First day (`day = 1`) of each bar's calendar month. */
    val months: List<IsoDay>,
    /** Total months spanned before applying `maxMonths`. */
    val totalMonths: Int,
) {
    val isTruncated: Boolean get() = totalMonths > bars.size
}

/**
 * Monthly aggregation from the earliest month present in [secondsByDay] (never after
 * [today]) through the current month, with zero-reading months filled as 0 and capped
 * to the latest [maxMonths] buckets when history is long.
 */
fun buildMonthlyTrend(
    secondsByDay: Map<Long, Long>,
    today: IsoDay,
    maxMonths: Int = 36,
): MonthlyTrendResult {
    val todayIndex = today.year.toLong() * 12L + (today.month - 1L)
    val monthSeconds = HashMap<Long, Long>()
    for ((epochDay, sec) in secondsByDay) {
        val iso = IsoDay.ofEpochDay(epochDay)
        val idx = iso.year.toLong() * 12L + (iso.month - 1L)
        if (idx <= todayIndex) {
            monthSeconds[idx] = (monthSeconds[idx] ?: 0L) + sec
        }
    }
    val firstIndex = monthSeconds.keys.minOrNull() ?: todayIndex
    val allMonths = ArrayList<IsoDay>()
    val allBars = ArrayList<Long>()
    var idx = minOf(firstIndex, todayIndex)
    while (idx <= todayIndex) {
        val year = Math.floorDiv(idx, 12L).toInt()
        val month = (Math.floorMod(idx, 12L) + 1L).toInt()
        allMonths.add(IsoDay(year, month, 1))
        allBars.add(monthSeconds[idx] ?: 0L)
        idx++
    }
    val totalMonths = allBars.size
    val visibleIndices = if (maxMonths > 0 && allBars.size > maxMonths) {
        (allBars.size - maxMonths) until allBars.size
    } else {
        allBars.indices
    }
    return MonthlyTrendResult(
        bars = visibleIndices.map { allBars[it] },
        months = visibleIndices.map { allMonths[it] },
        totalMonths = totalMonths,
    )
}
