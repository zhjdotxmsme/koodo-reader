package com.koodoreader.reader.shell.stats

/** Statistic modules on the 阅读统计 tab (组件管理) — pure catalog. */
enum class StatsModuleId(val labelKey: String) {
    SUMMARY_CARDS("Stat cards"),
    TIME_TREND("Reading time trend"),
    HOURLY_PATTERN("24-hour reading habit"),
    PERIOD_SHARE("Time-of-day share"),
    RANKING("Reading duration leaderboard"),
    PREFERENCES("Reading preferences"),
    TAG_CLOUD("Tag cloud"),
    AUTHOR_CLOUD("Author cloud"),
    WEEKDAY_SHARE("Weekday distribution"),
    FINISHED_BOOKS("Finished books"),
    HEATMAP("Reading heatmap"),
    ACHIEVEMENTS_CARD("Reading achievements"),
    ;

    companion object {
        val ALL_IDS: List<String> = entries.map { it.name }
    }
}

/** Individual metrics inside the top stat cards grid (配置指标). */
enum class StatMetricId(val labelKey: String) {
    DURATION("Time read"),
    DAILY_AVG("Daily average reading time"),
    ACTIVE_DAYS("Reading days"),
    MAX_DAY_DURATION("Longest single day reading"),
    WORDS("Words read"),
    BOOKS_TOUCHED("Cumulative books read"),
    BOOKS_FINISHED("Completed books"),
    BOOKS_READING("Books in progress"),
    NOTES_ADDED("Recorded notes"),
    AVG_SPEED("Reading speed"),
    HIGHLIGHTS_ADDED("Highlights added"),
    COMPARE("Peak time slot"),
    ;

    companion object {
        /** Reeden 10-metric overview order (rendered 2 columns × 5 rows by default). */
        val DEFAULT_IDS: List<String> = listOf(
            DURATION.name,
            ACTIVE_DAYS.name,
            DAILY_AVG.name,
            MAX_DAY_DURATION.name,
            BOOKS_TOUCHED.name,
            BOOKS_FINISHED.name,
            BOOKS_READING.name,
            NOTES_ADDED.name,
            WORDS.name,
            AVG_SPEED.name,
        )
        val ALL_IDS: List<String> = entries.map { it.name }
    }
}

object StatsViewPrefsLogic {
    fun encodeList(list: List<String>): String = list.joinToString(",")

    fun decodeList(raw: String?, fallback: List<String>): List<String> {
        if (raw == null) return fallback
        if (raw.isBlank()) return emptyList()
        val valid = ALL_VALID
        val out = raw.split(',').map { it.trim() }.filter { it in valid }.distinct()
        return out
    }

    private val ALL_VALID: Set<String> = (StatsModuleId.ALL_IDS + StatMetricId.ALL_IDS).toSet()

    /**
     * Re-inserts a previously removed [id] at its canonical slot among the items
     * already present (relative order of existing items is preserved). If [id] is
     * not in [canonicalOrder], appends at the end; if already present, returns [current].
     */
    fun reinsertOrdered(current: List<String>, id: String, canonicalOrder: List<String>): List<String> {
        if (id in current) return current
        val idIndex = canonicalOrder.indexOf(id)
        if (idIndex < 0) return current + id
        val predecessors = canonicalOrder.take(idIndex).toSet()
        val insertAt = current.count { it in predecessors }.coerceIn(0, current.size)
        return current.toMutableList().apply { add(insertAt, id) }
    }

    /**
     * One-time default upgrade for users whose stored metric list is still the
     * untouched legacy 6-metric default (any ordering): upgrades them to the
     * Reeden 10-metric default. Customized lists are returned as null (never
     * overwrite a user's explicit choices). Returns null when no migration needed.
     */
    fun migrateDefaultMetrics(storedRaw: String?, oldDefaultSet: Set<String>, newDefault: List<String>): List<String>? {
        if (storedRaw == null) return null
        val current = decodeList(storedRaw, emptyList())
        if (current.size != oldDefaultSet.size) return null
        if (current.toSet() != oldDefaultSet) return null
        return newDefault
    }

    /** Moves [id] by one slot ([up] = true moves toward index 0); no-op at boundaries. */
    fun moveItem(current: List<String>, id: String, up: Boolean): List<String> {
        val from = current.indexOf(id)
        if (from < 0) return current
        val to = from + (if (up) -1 else 1)
        if (to !in current.indices) return current
        return current.toMutableList().apply {
            removeAt(from)
            add(to, id)
        }
    }
}
