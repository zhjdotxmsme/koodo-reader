package com.koodoreader.reader.shell

import android.content.Context
import android.content.SharedPreferences
import com.koodoreader.feature.stats.ManualStatsRepository
import com.koodoreader.feature.stats.ReadingGoals
import com.koodoreader.feature.stats.platform.ReadingSessionWiring

/**
 * 阅读目标持久化 + 手动补录的 app 侧接线（P1-8）。
 *
 * 目标（每日字数/每日时长/年度完本）与防挂机上限放 SharedPreferences——
 * 与 [ReaderProgressPrefs] 同一理由：不碰 schema.lock 冻结的 books 表。
 * 手动补录走 feature:stats 自己的 Room 表（manual_stats，独立库）。
 */
class StatsPrefs(context: Context) {

    private val sp: SharedPreferences =
        context.getSharedPreferences("reading_stats_prefs", Context.MODE_PRIVATE)

    fun loadGoals(): ReadingGoals = ReadingGoals.of(
        dailyWords = sp.getInt(KEY_DAILY_WORDS, 0),
        dailyMinutes = sp.getInt(KEY_DAILY_MINUTES, 0),
        yearlyBooks = sp.getInt(KEY_YEARLY_BOOKS, 0),
    )

    fun saveGoals(goals: ReadingGoals) {
        sp.edit()
            .putInt(KEY_DAILY_WORDS, goals.dailyWords)
            .putInt(KEY_DAILY_MINUTES, goals.dailyMinutes)
            .putInt(KEY_YEARLY_BOOKS, goals.yearlyBooks)
            .apply()
    }

    /** 防挂机上限（秒）；0 = 不封顶。默认 600（D-ST-01 单页 10 分钟）。 */
    fun loadMaxPageSeconds(): Long = sp.getLong(KEY_MAX_PAGE_SECONDS, 600L)

    fun saveMaxPageSeconds(seconds: Long) {
        sp.edit().putLong(KEY_MAX_PAGE_SECONDS, seconds.coerceIn(0L, 86_400L)).apply()
    }

    private companion object {
        const val KEY_DAILY_WORDS = "goals:dailyWords"
        const val KEY_DAILY_MINUTES = "goals:dailyMinutes"
        const val KEY_YEARLY_BOOKS = "goals:yearlyBooks"
        const val KEY_MAX_PAGE_SECONDS = "stats:maxPageSeconds"
    }
}

/**
 * app 侧统计接线：防挂机上限走 [StatsPrefs]，手动补录走 stats 模块 Room。
 */
object StatsWiring {

    fun repository(context: Context, nowMillis: () -> Long = { System.currentTimeMillis() }) =
        ReadingSessionWiring.repositoryWithCap(
            context,
            StatsPrefs(context).loadMaxPageSeconds(),
            nowMillis,
        )

    fun manualStats(context: Context): ManualStatsRepository =
        ManualStatsRepository(ReadingSessionWiring.manualStatsStore(context))
}
