// feature/stats — goal poster + yearly finished-books accounting (P1-8).
//
// Pure Kotlin: the poster is built as DATA LINES first (desktop
// `buildGoalPosterLines` parity), then a platform renderer (:app) turns the
// lines into a shareable image. Keeping the data build here means the whole
// poster decision path is JVM-unit-testable.
package com.koodoreader.feature.stats

/**
 * Books finished within a calendar year, for the yearly-books goal.
 *
 * Desktop counts "books read" as records with a non-empty `recordLocation`
 * (any progress); the yearly goal is stricter — a book counts when its
 * progress fraction reached [FINISHED_FRACTION] (99%) at some point during
 * [year]. The caller supplies per-book progress (0..1) and the set of book
 * keys that have sessions inside the year (books touched that year).
 */
object YearlyBooks {

    /** A book counts as "finished" at ≥ 99% progress (desktop ~1.0 with float slack). */
    const val FINISHED_FRACTION: Double = 0.99

    /**
     * @param progressByBook latest progress fraction (0..1) per book key
     * @param touchedInYear  book keys with any reading session inside the year
     */
    fun finishedInYear(
        progressByBook: Map<String, Double>,
        touchedInYear: Set<String>,
    ): Int = touchedInYear.count { key ->
        (progressByBook[key] ?: 0.0) >= FINISHED_FRACTION
    }
}

/**
 * The share-card poster: data lines first (desktop `buildGoalPosterLines`
 * parity), then an optional headline/footer. The renderer decides layout;
 * this object decides CONTENT.
 */
object GoalPoster {

    /**
     * @param goals        the configured goals (0 = metric omitted)
     * @param todaySeconds seconds read today
     * @param todayWords   words read today
     * @param finishedBooksThisYear books finished so far this year
     */
    fun buildLines(
        goals: ReadingGoals,
        todaySeconds: Long,
        todayWords: Long,
        finishedBooksThisYear: Int,
    ): List<String> {
        val lines = ArrayList<String>()
        lines.add("Reading goals")
        if (goals.dailyWords > 0) {
            val pct = Math.round(todayWords.coerceAtLeast(0L).toDouble() / goals.dailyWords * 100.0)
            lines.add("Daily words: $pct% ($todayWords/${goals.dailyWords})")
        }
        if (goals.dailyMinutes > 0) {
            val pct = Math.round(
                todaySeconds.coerceAtLeast(0L).toDouble() / (goals.dailyMinutes * 60L) * 100.0,
            )
            val minutes = Math.round(todaySeconds.coerceAtLeast(0L) / 60.0)
            lines.add("Daily time: $pct% (${minutes}min/${goals.dailyMinutes}min)")
        }
        if (goals.yearlyBooks > 0) {
            lines.add("Yearly books: $finishedBooksThisYear/${goals.yearlyBooks}")
        }
        return lines
    }
}
