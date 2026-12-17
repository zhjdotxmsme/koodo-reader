package com.koodoreader.feature.stats

/**
 * A daily reading target, expressed in minutes.
 *
 * The desktop has no equivalent: it shows totals, which tell a reader how much
 * they *have* read but never whether that is enough. A goal turns the stats
 * page into something worth opening daily, and it costs one subtraction.
 *
 * The goal is deliberately a **small closed set** rather than a free slider:
 * the useful answers are "none", "a quarter hour", "half an hour", "an hour" —
 * asking a reader to pick 37 minutes is a decision they do not want to make.
 */
/**
 * Reading goals, mirroring the desktop `ReadingGoals`
 * (src/utils/stats/statsUtil.ts): daily words / daily minutes / yearly
 * finished books. A value of 0 means "no goal" for that metric.
 *
 * The minutes side keeps the original [PRESETS] menu (a small closed set —
 * asking a reader to pick 37 minutes is a decision they do not want to make);
 * words and yearly books are free integers clamped to sane ranges.
 */
data class ReadingGoals(
    /** Daily word-count goal (0 = off). */
    val dailyWords: Int = 0,
    /** Daily reading-time goal in minutes (0 = off). */
    val dailyMinutes: Int = 0,
    /** Yearly finished-books goal (0 = off). */
    val yearlyBooks: Int = 0,
) {
    companion object {
        const val OFF_MINUTES: Int = 0
        const val MAX_DAILY_WORDS: Int = 100_000
        const val MAX_YEARLY_BOOKS: Int = 1_000

        /** Clamps every field into its supported range (garbage reads as 0). */
        fun of(dailyWords: Int, dailyMinutes: Int, yearlyBooks: Int): ReadingGoals = ReadingGoals(
            dailyWords = dailyWords.coerceIn(0, MAX_DAILY_WORDS),
            dailyMinutes = dailyMinutes.coerceIn(OFF_MINUTES, ReadingGoal.MAX_MINUTES),
            yearlyBooks = yearlyBooks.coerceIn(0, MAX_YEARLY_BOOKS),
        )
    }
}

/**
 * Today's standing against all three goal metrics (desktop `goalProgress`
 * parity: percentages clamp at 100, "no goal" reads as 0% / not reached).
 */
fun goalsProgress(
    goals: ReadingGoals,
    todaySeconds: Long,
    todayWords: Long,
    finishedBooksThisYear: Int,
): GoalProgressSet {
    val seconds = todaySeconds.coerceAtLeast(0L)
    val words = todayWords.coerceAtLeast(0L)
    val goalSeconds = goals.dailyMinutes * 60L
    val time = GoalProgress(
        goalMinutes = goals.dailyMinutes,
        todaySeconds = seconds,
        fraction = if (goalSeconds > 0) (seconds.toFloat() / goalSeconds).coerceIn(0f, 1f) else 0f,
        remainingSeconds = if (goalSeconds > 0) (goalSeconds - seconds).coerceAtLeast(0L) else 0L,
        met = goalSeconds > 0 && seconds >= goalSeconds,
        enabled = goalSeconds > 0,
    )
    val wordFraction = if (goals.dailyWords > 0) words.toFloat() / goals.dailyWords else 0f
    val books = finishedBooksThisYear.coerceAtLeast(0)
    val bookFraction = if (goals.yearlyBooks > 0) books.toFloat() / goals.yearlyBooks else 0f
    return GoalProgressSet(
        time = time,
        wordsFraction = wordFraction.coerceIn(0f, 1f),
        wordsMet = goals.dailyWords > 0 && words >= goals.dailyWords,
        todayWords = words,
        dailyWords = goals.dailyWords,
        booksFraction = bookFraction.coerceIn(0f, 1f),
        booksMet = goals.yearlyBooks > 0 && books >= goals.yearlyBooks,
        finishedBooks = books,
        yearlyBooks = goals.yearlyBooks,
    )
}

/** All three goal metrics' standing, for the stats screen + poster. */
data class GoalProgressSet(
    /** Daily time goal (the original [ReadingGoal.progress] semantics). */
    val time: GoalProgress,
    /** Daily words: 0f..1f (clamped), 0 when no goal. */
    val wordsFraction: Float,
    val wordsMet: Boolean,
    val todayWords: Long,
    val dailyWords: Int,
    /** Yearly finished books: 0f..1f (clamped), 0 when no goal. */
    val booksFraction: Float,
    val booksMet: Boolean,
    val finishedBooks: Int,
    val yearlyBooks: Int,
) {
    val enabled: Boolean
        get() = time.enabled || dailyWords > 0 || yearlyBooks > 0
}

object ReadingGoal {

    /** 0 means "no goal" — the card then invites the reader to set one. */
    const val OFF: Int = 0

    /** Selectable goals, in minutes, in menu order. */
    val PRESETS: List<Int> = listOf(0, 15, 30, 45, 60, 90)

    const val MAX_MINUTES: Int = 240

    /**
     * Today's standing against the goal.
     *
     * @param todaySeconds time read today; negative or garbage input reads as 0.
     * @param goalMinutes the configured goal; 0 (or out of range) means off.
     */
    fun progress(todaySeconds: Long, goalMinutes: Int): GoalProgress {
        val goal = goalMinutes.coerceIn(OFF, MAX_MINUTES)
        val read = todaySeconds.coerceAtLeast(0L)
        if (goal == OFF) {
            return GoalProgress(
                goalMinutes = OFF,
                todaySeconds = read,
                fraction = 0f,
                remainingSeconds = 0L,
                met = false,
                enabled = false,
            )
        }
        val target = goal * 60L
        return GoalProgress(
            goalMinutes = goal,
            todaySeconds = read,
            fraction = (read.toFloat() / target).coerceIn(0f, 1f),
            remainingSeconds = (target - read).coerceAtLeast(0L),
            met = read >= target,
            enabled = true,
        )
    }
}

/** The result of [ReadingGoal.progress]. */
data class GoalProgress(
    val goalMinutes: Int,
    val todaySeconds: Long,
    /** 0f..1f, already clamped — safe to feed straight to a progress bar. */
    val fraction: Float,
    val remainingSeconds: Long,
    val met: Boolean,
    val enabled: Boolean,
)
