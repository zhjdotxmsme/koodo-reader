package com.koodoreader.reader.shell.stats

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class StatsMetricsMigrationTest {

    private val oldDefault = listOf("DURATION", "DAILY_AVG", "ACTIVE_DAYS", "WORDS", "BOOKS_TOUCHED", "BOOKS_FINISHED")
    private val newDefault = StatMetricId.DEFAULT_IDS

    @Test
    fun untouched_old_default_upgrades_to_reeden_10_metrics_regardless_of_order() {
        val shuffled = "WORDS,ACTIVE_DAYS,DURATION,BOOKS_FINISHED,BOOKS_TOUCHED,DAILY_AVG"
        assertEquals(newDefault, StatsViewPrefsLogic.migrateDefaultMetrics(shuffled, oldDefault.toSet(), newDefault))
        assertEquals(10, newDefault.size)
    }

    @Test
    fun customized_lists_or_null_are_never_overwritten() {
        assertNull(StatsViewPrefsLogic.migrateDefaultMetrics(null, oldDefault.toSet(), newDefault))
        assertNull(StatsViewPrefsLogic.migrateDefaultMetrics("DURATION,WORDS", oldDefault.toSet(), newDefault))
        val custom = "DURATION,ACTIVE_DAYS,MAX_DAY_DURATION"
        assertNull(StatsViewPrefsLogic.migrateDefaultMetrics(custom, oldDefault.toSet(), newDefault))
    }
}
