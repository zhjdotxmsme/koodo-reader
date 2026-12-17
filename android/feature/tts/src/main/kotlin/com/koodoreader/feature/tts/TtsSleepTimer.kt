package com.koodoreader.feature.tts

/**
 * Sleep timer + auto-stop at chapter end (P1-3 gap 5).
 *
 * The timer is driven by an injectable clock (milliseconds), so the decision
 * "should playback stop now?" is pure and unit-testable. The host schedules a
 * periodic check; when the deadline passes it calls [expire], and when the
 * chapter queue finishes it calls [onChapterFinished] with the configured
 * auto-stop flag.
 */
class TtsSleepTimer(private val clock: () -> Long = { System.currentTimeMillis() }) {

    /** Deadline in epoch ms, or null when no timer is armed. */
    var deadlineMs: Long? = null
        private set

    /** Whether playback stops when the current chapter finishes. */
    var stopAtChapterEnd: Boolean = false
        private set

    /** True once the timer expired (until re-armed). */
    var expired: Boolean = false
        private set

    /** Arm a countdown of [minutes] minutes; `<= 0` cancels. */
    fun armMinutes(minutes: Int) {
        if (minutes <= 0) {
            cancel()
            return
        }
        expired = false
        deadlineMs = clock() + minutes * 60_000L
    }

    /** Arm the "stop after N chapters" rule; `<= 0` disables it. */
    fun setStopAtChapterEnd(enabled: Boolean) {
        stopAtChapterEnd = enabled
    }

    /** Cancel the countdown but keep the chapter-end rule. */
    fun cancel() {
        deadlineMs = null
        expired = false
    }

    /** Returns true (and latches [expired]) once the deadline has passed. */
    fun checkExpired(): Boolean {
        val deadline = deadlineMs ?: return false
        if (expired) return true
        if (clock() >= deadline) {
            expired = true
            return true
        }
        return false
    }

    /**
     * The action to take when a chapter finishes, given the remaining chapters.
     * Stop when the timer is expired, when auto-stop is on, or when this was the
     * last chapter.
     */
    fun onChapterFinished(remainingChapters: Int): Action {
        if (checkExpired() || stopAtChapterEnd || remainingChapters <= 0) {
            cancel()
            return Action.STOP
        }
        return Action.NEXT_CHAPTER
    }

    /** Remaining milliseconds, clamped at 0; `-1` when no timer is armed. */
    fun remainingMs(): Long = deadlineMs?.let { (it - clock()).coerceAtLeast(0L) } ?: -1L

    enum class Action { STOP, NEXT_CHAPTER }
}
