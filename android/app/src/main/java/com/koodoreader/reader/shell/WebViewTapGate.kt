package com.koodoreader.reader.shell

/**
 * Pure tap/long-press gate for the Foliate WebView's host-side `OnTouchListener`.
 *
 * Each scheduled single tap gets its own token in [pendingTokens]:
 *  - a later clean tap does NOT invalidate an earlier tap that is still inside
 *    its delay window (two consecutive taps turn two pages);
 *  - [cancelPendingTap] (JS doubleTap, link click, selection, explicit dismiss)
 *    invalidates ALL pending tokens at once;
 *  - [tryConsumeTap] consumes a single token at most once and refuses while a
 *    selection/overlay is open.
 */
class WebViewTapGate(
    private val longPressSuppressMs: Long = DEFAULT_LONG_PRESS_SUPPRESS_MS,
    val singleTapDelayMs: Long = DEFAULT_SINGLE_TAP_DELAY_MS,
) {

    sealed interface UpDecision {
        /** Close selection/card; execute nothing else. */
        object ConsumeDismiss : UpDecision
        /** Stationary long press or cancelled touch: do nothing. */
        object Ignore : UpDecision
        /** Finger moved past slop: let the swipe detector decide. */
        object CheckSwipe : UpDecision
        /** Post a single-tap callback carrying [token] after [delayMs]. */
        data class ScheduleSingleTap(val token: Long, val delayMs: Long) : UpDecision
    }

    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var dismissGesture = false
    private var nextToken = 0L
    private val pendingTokens = LinkedHashSet<Long>()

    /** Call on `MotionEvent.ACTION_DOWN`; returns whether to consume the whole gesture. */
    @Synchronized
    fun onDown(x: Float, y: Float, eventTimeMs: Long, selectionOpen: Boolean): Boolean {
        downX = x
        downY = y
        downTime = eventTimeMs
        dismissGesture = selectionOpen
        // Only an overlay-dismissing press cancels an already scheduled tap.
        // A normal tap's DOWN must leave tap #1's delayed runnable alone.
        if (selectionOpen) cancelPendingTap()
        return dismissGesture
    }

    /** Whether the host's touch listener must keep returning `true` for this gesture. */
    @Synchronized
    fun shouldConsumeMotionEvent(): Boolean = dismissGesture

    /** Call on `MotionEvent.ACTION_UP`. */
    @Synchronized
    fun onUp(x: Float, y: Float, eventTimeMs: Long, slopPx: Float): UpDecision {
        val wasDismiss = dismissGesture
        dismissGesture = false
        if (wasDismiss) {
            cancelPendingTap()
            return UpDecision.ConsumeDismiss
        }
        val dx = kotlin.math.abs(x - downX)
        val dy = kotlin.math.abs(y - downY)
        val duration = (eventTimeMs - downTime).coerceAtLeast(0L)
        if (duration >= longPressSuppressMs) {
            cancelPendingTap()
            return UpDecision.Ignore
        }
        if (dx > slopPx || dy > slopPx) return UpDecision.CheckSwipe
        val token = ++nextToken
        pendingTokens.add(token)
        while (pendingTokens.size > MAX_TRACKED_TOKENS) {
            val it = pendingTokens.iterator()
            if (it.hasNext()) { it.next(); it.remove() } else break
        }
        return UpDecision.ScheduleSingleTap(token, singleTapDelayMs)
    }

    /** Call on `MotionEvent.ACTION_CANCEL`: end any dismiss gesture and drop pending taps. */
    @Synchronized
    fun onCancel() {
        dismissGesture = false
        cancelPendingTap()
    }

    /** Cancel ALL pending single taps (double-tap selection, footnote click, page turn, …). */
    @Synchronized
    fun cancelPendingTap() {
        pendingTokens.clear()
    }

    /** Returns true once for a still-valid unconsumed tap token if selection is closed. */
    @Synchronized
    fun tryConsumeTap(token: Long, selectionOpen: Boolean): Boolean {
        if (selectionOpen) return false
        return pendingTokens.remove(token)
    }

    companion object {
        const val DEFAULT_LONG_PRESS_SUPPRESS_MS = 380L
        const val DEFAULT_SINGLE_TAP_DELAY_MS = 300L
        private const val MAX_TRACKED_TOKENS = 16
    }
}
