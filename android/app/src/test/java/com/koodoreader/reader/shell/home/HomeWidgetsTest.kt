package com.koodoreader.reader.shell.home

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

class HomeWidgetsTest {

    @Test
    fun `toggle off and back on restores canonical default order instead of appending`() {
        val initial = HomeWidgets.DEFAULT_ORDER
        val withoutGoal = HomeWidgets.toggle(initial, HomeWidgetId.TODAY_GOAL)
        assertFalse(HomeWidgetId.TODAY_GOAL in withoutGoal)

        val reEnabled = HomeWidgets.toggle(withoutGoal, HomeWidgetId.TODAY_GOAL)
        assertEquals(initial, reEnabled)
        // TODAY_GOAL sits right after CURRENTLY_READING and before WEEK_STATS, not at the end.
        assertEquals(
            HomeWidgetId.TODAY_GOAL,
            reEnabled[reEnabled.indexOf(HomeWidgetId.WEEK_STATS) - 1],
        )
    }

    @Test
    fun `multiple removals and re-enables converge back to canonical order`() {
        var current = HomeWidgets.DEFAULT_ORDER
        current = HomeWidgets.toggle(current, HomeWidgetId.TODAY_GOAL)
        current = HomeWidgets.toggle(current, HomeWidgetId.CURRENTLY_READING)
        current = HomeWidgets.toggle(current, HomeWidgetId.CURRENTLY_READING)
        current = HomeWidgets.toggle(current, HomeWidgetId.TODAY_GOAL)
        assertEquals(HomeWidgets.DEFAULT_ORDER, current)
    }

    @Test
    fun `reinsertWidget skips absent canonical neighbors and inserts before first present one`() {
        val current = listOf(
            HomeWidgetId.REPORT_BANNER,
            HomeWidgetId.WEEK_STATS,
            HomeWidgetId.YEAR_FINISHED,
        )
        // Between CURRENTLY_READING and WEEK_STATS in DEFAULT_ORDER is TODAY_GOAL, which is NOT enabled.
        val result = HomeWidgets.reinsertWidget(current, HomeWidgetId.CURRENTLY_READING, HomeWidgets.DEFAULT_ORDER)
        assertEquals(
            listOf(
                HomeWidgetId.REPORT_BANNER,
                HomeWidgetId.CURRENTLY_READING,
                HomeWidgetId.WEEK_STATS,
                HomeWidgetId.YEAR_FINISHED,
            ),
            result,
        )
    }

    @Test
    fun `reinsertWidget appends at end when no later canonical anchor is present`() {
        val current = listOf(HomeWidgetId.NEXT_TO_READ, HomeWidgetId.SHELF_OVERVIEW)
        // KEEP_LISTENING is last in PICKER_ORDER and absent from DEFAULT_ORDER.
        val result = HomeWidgets.reinsertWidget(current, HomeWidgetId.KEEP_LISTENING, HomeWidgets.PICKER_ORDER)
        assertEquals(listOf(HomeWidgetId.NEXT_TO_READ, HomeWidgetId.SHELF_OVERVIEW, HomeWidgetId.KEEP_LISTENING), result)

        // Custom canonical order where anchor exists earlier only -> append.
        val customCanonical = listOf(HomeWidgetId.READING_TIMER, HomeWidgetId.YEAR_FINISHED)
        assertEquals(
            listOf(HomeWidgetId.SHELF_OVERVIEW, HomeWidgetId.READING_TIMER),
            HomeWidgets.reinsertWidget(
                listOf(HomeWidgetId.SHELF_OVERVIEW),
                HomeWidgetId.READING_TIMER,
                customCanonical,
            ),
        )
    }

    @Test
    fun `reinsertWidget edge cases are idempotent and handle empty list`() {
        val current = listOf(HomeWidgetId.CURRENTLY_READING, HomeWidgetId.WEEK_STATS)
        assertEquals(current, HomeWidgets.reinsertWidget(current, HomeWidgetId.WEEK_STATS, HomeWidgets.DEFAULT_ORDER))
        assertEquals(
            listOf(HomeWidgetId.WEEK_STATS),
            HomeWidgets.reinsertWidget(emptyList(), HomeWidgetId.WEEK_STATS, HomeWidgets.DEFAULT_ORDER),
        )
        // Unknown id relative to custom canonical order falls back to appending.
        assertEquals(
            listOf(HomeWidgetId.CURRENTLY_READING, HomeWidgetId.WEEK_STATS),
            HomeWidgets.reinsertWidget(listOf(HomeWidgetId.CURRENTLY_READING), HomeWidgetId.WEEK_STATS, emptyList()),
        )
    }

    @Test
    fun `moveWidget swaps adjacent items and respects boundaries`() {
        val list = listOf(HomeWidgetId.WEEK_STATS, HomeWidgetId.TODAY_GOAL, HomeWidgetId.RANDOM_PICK)

        assertEquals(
            listOf(HomeWidgetId.TODAY_GOAL, HomeWidgetId.WEEK_STATS, HomeWidgetId.RANDOM_PICK),
            HomeWidgets.moveWidget(list, HomeWidgetId.TODAY_GOAL, up = true),
        )
        assertEquals(
            listOf(HomeWidgetId.WEEK_STATS, HomeWidgetId.RANDOM_PICK, HomeWidgetId.TODAY_GOAL),
            HomeWidgets.moveWidget(list, HomeWidgetId.TODAY_GOAL, up = false),
        )

        // First item cannot move further up.
        assertEquals(list, HomeWidgets.moveWidget(list, HomeWidgetId.WEEK_STATS, up = true))
        // Last item cannot move further down.
        assertEquals(list, HomeWidgets.moveWidget(list, HomeWidgetId.RANDOM_PICK, up = false))
        // Missing item is a no-op.
        assertEquals(list, HomeWidgets.moveWidget(list, HomeWidgetId.READING_TIMER, up = true))
        // Size and distinctness preserved.
        assertEquals(list.size, HomeWidgets.moveWidget(list, HomeWidgetId.TODAY_GOAL, up = true).distinct().size)
    }

    @Test
    fun `picker order covers all widgets and style count descriptions are removed`() {
        assertEquals(HomeWidgetId.entries.toSet(), HomeWidgets.PICKER_ORDER.toSet())
        assertEquals(HomeWidgetId.entries.size, HomeWidgets.PICKER_ORDER.size)
        assertFalse(HomeWidgetId.entries.any { it.descKey == "2 styles" || it.descKey == "3 styles" })
        assertFalse(HomeWidgets.toggle(emptyList(), HomeWidgetId.RANDOM_PICK).isEmpty())
    }
}
