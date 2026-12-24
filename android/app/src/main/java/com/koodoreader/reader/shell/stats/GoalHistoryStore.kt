package com.koodoreader.reader.shell.stats

import android.content.Context
import android.content.SharedPreferences
import com.koodoreader.feature.stats.ReadingGoals

/**
 * Thin SharedPreferences persistence for [GoalHistoryLogic] in the same file as
 * [com.koodoreader.reader.shell.StatsPrefs] (`reading_stats_prefs`), without
 * modifying `StatsPrefs.kt`.
 */
object GoalHistoryStore {
    const val PREFS_FILE: String = "reading_stats_prefs"
    const val KEY_PERIODS: String = "goal_daily_periods_v1"
    const val KEY_GOAL_MINUTES: String = "goals:dailyMinutes"
    const val KEY_GOAL_WORDS: String = "goals:dailyWords"

    fun preferences(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    fun loadPeriods(context: Context): List<GoalPeriod> =
        GoalHistoryLogic.decodePeriods(preferences(context).getString(KEY_PERIODS, null))

    fun savePeriods(context: Context, periods: List<GoalPeriod>) {
        val encoded = GoalHistoryLogic.encodePeriods(periods)
        preferences(context).edit().putString(KEY_PERIODS, encoded).apply()
    }

    /** Records an explicit goal save effective from [effectiveFromDayEpoch]. */
    @Synchronized
    fun recordGoalSnapshot(
        context: Context,
        goals: ReadingGoals,
        effectiveFromDayEpoch: Long,
    ): List<GoalPeriod> {
        val next = GoalHistoryLogic.upsertGoalPeriod(
            periods = loadPeriods(context),
            fromEpochDay = effectiveFromDayEpoch,
            newMinutes = goals.dailyMinutes,
            newWords = goals.dailyWords,
        )
        savePeriods(context, next)
        return next
    }

    /**
     * Ensures the history table exists and reflects [goals] for [todayEpochDay].
     * Unlike [recordGoalSnapshot], an unchanged goal does not append a redundant
     * period, so opening the screen repeatedly never bloats the table.
     */
    @Synchronized
    fun syncCurrentGoals(
        context: Context,
        goals: ReadingGoals,
        todayEpochDay: Long,
        earliestActivityEpochDay: Long?,
        firstDayOfCurrentYearEpochDay: Long,
    ): List<GoalPeriod> {
        val existing = loadPeriods(context)
        if (existing.isEmpty()) {
            val startDay = GoalHistoryLogic.initialStartEpochDay(
                earliestActivityEpochDay = earliestActivityEpochDay,
                todayEpochDay = todayEpochDay,
                firstDayOfCurrentYearEpochDay = firstDayOfCurrentYearEpochDay,
            )
            val initial = listOf(GoalPeriod(startDay, goals.dailyMinutes, goals.dailyWords))
            savePeriods(context, initial)
            return initial
        }
        val last = existing.last()
        if (last.dailyMinutes == goals.dailyMinutes && last.dailyWords == goals.dailyWords && last.fromEpochDay <= todayEpochDay) {
            return existing
        }
        return recordGoalSnapshot(context, goals, todayEpochDay)
    }
}
