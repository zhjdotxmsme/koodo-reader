package com.koodoreader.reader.shell.home

/**
 * Catalog of Home dashboard widgets (首页卡片流) and their default order.
 * Pure data so widget visibility/order round-trips are unit-testable.
 */
enum class HomeWidgetCategory(val labelKey: String) {
    BOOK("Books"),
    DATA("Data"),
    REVIEW("Review"),
    TOOL("Tools"),
}

enum class HomeWidgetId(val labelKey: String, val descKey: String, val category: HomeWidgetCategory) {
    CURRENTLY_READING("Continue Reading", "Continue reading your current book", HomeWidgetCategory.BOOK),
    TODAY_GOAL("Today's Goal", "Today's reading goal progress", HomeWidgetCategory.TOOL),
    WEEK_STATS("Reading Stats", "Time, words and days", HomeWidgetCategory.DATA),
    TOTAL_READING("Total Reading", "Cumulative reading data", HomeWidgetCategory.DATA),
    RANDOM_PICK("Random Picks", "Discover a random book from your shelf", HomeWidgetCategory.BOOK),
    YEAR_FINISHED("Yearly Goal", "Books finished toward your yearly goal", HomeWidgetCategory.TOOL),
    MONTH_FINISHED("Finished This Month", "Books finished this month", HomeWidgetCategory.BOOK),
    ALMOST_FINISHED("Almost Done", "Books close to the end", HomeWidgetCategory.BOOK),
    LONG_UNREAD("Long Time No See", "In-progress books untouched for a while", HomeWidgetCategory.BOOK),
    NEW_BOOKS("New on Shelf", "Recently imported", HomeWidgetCategory.BOOK),
    NEXT_TO_READ("Up Next", "Want-to-read list", HomeWidgetCategory.BOOK),
    SHELF_OVERVIEW("Shelf Overview", "Reading status of your library", HomeWidgetCategory.DATA),
    READING_CALENDAR("Reading Calendar", "Reading days in recent weeks", HomeWidgetCategory.DATA),
    QUOTE_REVIEW("Highlight Revisit", "A random highlight", HomeWidgetCategory.REVIEW),
    WORD_CARD("Vocabulary Card", "A random saved word", HomeWidgetCategory.TOOL),
    ON_THIS_DAY("On This Day", "What you read on this date in past years", HomeWidgetCategory.REVIEW),
    ACHIEVEMENT_CARD("Achievements", "Unlocked badges", HomeWidgetCategory.DATA),
    READING_TIMER("Reading Timer", "Time a reading session", HomeWidgetCategory.TOOL),
    KEEP_LISTENING("Keep Listening", "Continue listening to your last book", HomeWidgetCategory.BOOK),
    REPORT_BANNER("Annual Report Banner", "Yearly reading report banner", HomeWidgetCategory.REVIEW),
}

object HomeWidgets {

    val DEFAULT_ORDER: List<HomeWidgetId> = listOf(
        HomeWidgetId.REPORT_BANNER,
        HomeWidgetId.CURRENTLY_READING,
        HomeWidgetId.TODAY_GOAL,
        HomeWidgetId.WEEK_STATS,
        HomeWidgetId.RANDOM_PICK,
        HomeWidgetId.YEAR_FINISHED,
    )

    /** Order of cards inside the 「添加组件」 picker (mirrors Reeden screenshot order). */
    val PICKER_ORDER: List<HomeWidgetId> = listOf(
        HomeWidgetId.CURRENTLY_READING,
        HomeWidgetId.TODAY_GOAL,
        HomeWidgetId.WEEK_STATS,
        HomeWidgetId.TOTAL_READING,
        HomeWidgetId.RANDOM_PICK,
        HomeWidgetId.YEAR_FINISHED,
        HomeWidgetId.MONTH_FINISHED,
        HomeWidgetId.ALMOST_FINISHED,
        HomeWidgetId.LONG_UNREAD,
        HomeWidgetId.NEW_BOOKS,
        HomeWidgetId.NEXT_TO_READ,
        HomeWidgetId.SHELF_OVERVIEW,
        HomeWidgetId.READING_CALENDAR,
        HomeWidgetId.QUOTE_REVIEW,
        HomeWidgetId.WORD_CARD,
        HomeWidgetId.ON_THIS_DAY,
        HomeWidgetId.ACHIEVEMENT_CARD,
        HomeWidgetId.READING_TIMER,
        HomeWidgetId.KEEP_LISTENING,
        HomeWidgetId.REPORT_BANNER,
    )

    fun encode(enabled: List<HomeWidgetId>): String =
        enabled.joinToString(",") { it.name }

    fun decode(raw: String?): List<HomeWidgetId> {
        if (raw == null) return DEFAULT_ORDER
        if (raw.isEmpty()) return emptyList() // user explicitly removed all widgets
        val out = LinkedHashSet<HomeWidgetId>()
        for (token in raw.split(',')) {
            val id = HomeWidgetId.entries.firstOrNull { it.name == token.trim() } ?: continue
            out.add(id)
        }
        // Non-blank garbage (no valid token at all) falls back to the default layout.
        return if (out.isEmpty()) DEFAULT_ORDER else out.toList()
    }

    /** Canonical reference order used when re-enabling a hidden widget. */
    fun canonicalOrderFor(id: HomeWidgetId): List<HomeWidgetId> =
        if (id in DEFAULT_ORDER) DEFAULT_ORDER else PICKER_ORDER

    fun toggle(enabled: List<HomeWidgetId>, id: HomeWidgetId): List<HomeWidgetId> =
        if (id in enabled) {
            enabled - id
        } else {
            reinsertWidget(enabled, id, canonicalOrderFor(id))
        }

    /**
     * Inserts [id] back into [current] at its canonical slot rather than blindly
     * appending to the end: finds the first widget after [id] in [canonicalOrder]
     * that is currently enabled and inserts right before it; appends to the end
     * when no such anchor exists. Idempotent when [id] is already present.
     */
    fun reinsertWidget(
        current: List<HomeWidgetId>,
        id: HomeWidgetId,
        canonicalOrder: List<HomeWidgetId>,
    ): List<HomeWidgetId> {
        if (id in current) return current
        val canonicalIndex = canonicalOrder.indexOf(id)
        val anchor = if (canonicalIndex >= 0) {
            canonicalOrder.subList(canonicalIndex + 1, canonicalOrder.size).firstOrNull { it in current }
        } else {
            null
        }
        return if (anchor != null) {
            val anchorIndex = current.indexOf(anchor)
            current.subList(0, anchorIndex) + listOf(id) + current.subList(anchorIndex, current.size)
        } else {
            current + id
        }
    }

    /** Swaps [id] with its immediate neighbor; no-op at list boundaries or when absent. */
    fun moveWidget(enabled: List<HomeWidgetId>, id: HomeWidgetId, up: Boolean): List<HomeWidgetId> {
        val index = enabled.indexOf(id)
        if (index < 0) return enabled
        val target = if (up) index - 1 else index + 1
        if (target !in enabled.indices) return enabled
        val out = enabled.toMutableList()
        val tmp = out[index]
        out[index] = out[target]
        out[target] = tmp
        return out
    }

    fun filterForCategory(enabled: List<HomeWidgetId>, category: HomeWidgetCategory?): List<HomeWidgetId> =
        PICKER_ORDER.filter { category == null || it.category == category }
}
