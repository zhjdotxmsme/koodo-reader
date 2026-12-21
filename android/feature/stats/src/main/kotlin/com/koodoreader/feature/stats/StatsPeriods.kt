package com.koodoreader.feature.stats

/**
 * 统计页的时间段切换（对照 Reeden 的 日/周/月/年/总 + 左右翻期）。
 *
 * 纯逻辑：范围计算、区间汇总、图表点。数据来自 [StatsSnapshot.secondsByDay]
 * / [StatsSnapshot.wordsByDay]，不碰数据库也不碰 UI。
 */
enum class StatsPeriod { DAY, WEEK, MONTH, YEAR, ALL }

/** 一个时间段的闭区间。 */
data class PeriodRange(val start: IsoDay, val end: IsoDay) {
    val days: Long get() = start.daysUntil(end) + 1
}

/** 区间的汇总值 + 图表点。 */
data class PeriodSummary(
    val seconds: Long,
    val words: Long,
    val activeDays: Int,
    val avgDailySeconds: Long,
    val points: List<DayPoint>,
)

object StatsPeriods {

    /** 图表点上限：超过就按月聚合，避免一年 365 根柱子糊成一片。 */
    private const val MAX_DAILY_POINTS = 62

    fun range(
        period: StatsPeriod,
        today: IsoDay,
        offset: Int,
        earliest: IsoDay? = null,
    ): PeriodRange = when (period) {
        StatsPeriod.DAY -> {
            val day = today.plusDays(offset.toLong())
            PeriodRange(day, day)
        }
        StatsPeriod.WEEK -> {
            // 周一为一周起点（dayOfWeek 0 = 周日）。
            val monday = today.plusDays(-((today.dayOfWeek + 6) % 7).toLong())
            val start = monday.plusDays(offset * 7L)
            PeriodRange(start, start.plusDays(6))
        }
        StatsPeriod.MONTH -> {
            val total = today.year * 12 + (today.month - 1) + offset
            val year = Math.floorDiv(total, 12)
            val month = Math.floorMod(total, 12) + 1
            PeriodRange(IsoDay(year, month, 1), IsoDay(year, month, daysInMonth(year, month)))
        }
        StatsPeriod.YEAR -> {
            val year = today.year + offset
            PeriodRange(IsoDay(year, 1, 1), IsoDay(year, 12, 31))
        }
        StatsPeriod.ALL -> PeriodRange(earliest ?: today, today)
    }

    fun isLeap(year: Int): Boolean =
        (year % 4 == 0 && year % 100 != 0) || year % 400 == 0

    fun daysInMonth(year: Int, month: Int): Int = when (month) {
        2 -> if (isLeap(year)) 29 else 28
        4, 6, 9, 11 -> 30
        else -> 31
    }

    /**
     * 汇总区间内的时间/字数，并给出图表点：
     *  - 日：单点；周/月：逐日；年：12 个按月聚合点；
     *  - 总览：沿用最近 30 天（与旧版一致）；
     *  - 超过 [MAX_DAILY_POINTS] 天的区间按月聚合。
     */
    fun summarize(
        period: StatsPeriod,
        range: PeriodRange,
        secondsByDay: Map<IsoDay, Long>,
        wordsByDay: Map<IsoDay, Long> = emptyMap(),
        recent30: List<DayPoint> = emptyList(),
    ): PeriodSummary {
        var seconds = 0L
        var words = 0L
        var active = 0
        var day = range.start
        val daily = ArrayList<DayPoint>()
        while (day <= range.end) {
            val s = secondsByDay[day] ?: 0L
            val w = wordsByDay[day] ?: 0L
            seconds += s
            words += w
            if (s > 0L) active++
            daily += DayPoint(day = day, label = "${day.month}/${day.day}", seconds = s)
            day = day.plusDays(1)
        }
        val points = when {
            period == StatsPeriod.ALL && recent30.isNotEmpty() -> recent30
            period == StatsPeriod.YEAR || daily.size > MAX_DAILY_POINTS ->
                monthBuckets(range, secondsByDay)
            else -> daily
        }
        return PeriodSummary(
            seconds = seconds,
            words = words,
            activeDays = active,
            avgDailySeconds = if (active > 0) Math.round(seconds / active.toDouble()) else 0L,
            points = points,
        )
    }

    /** 逐月聚合点：day = 当月 1 日，label = 月份，seconds = 当月合计。 */
    private fun monthBuckets(
        range: PeriodRange,
        secondsByDay: Map<IsoDay, Long>,
    ): List<DayPoint> {
        val buckets = LinkedHashMap<IsoDay, Long>()
        var day = range.start
        while (day <= range.end) {
            val monthStart = IsoDay(day.year, day.month, 1)
            buckets[monthStart] = (buckets[monthStart] ?: 0L) + (secondsByDay[day] ?: 0L)
            day = day.plusDays(1)
        }
        return buckets.map { (monthStart, seconds) ->
            DayPoint(day = monthStart, label = "${monthStart.month}", seconds = seconds)
        }
    }
}
