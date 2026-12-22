package com.koodoreader.reader.shell

/**
 * Pure tap/long-press gate for the Foliate WebView's host-side `OnTouchListener`.
 *
 * The WebView itself handles selection, links and scrolling. This gate decides
 * what a finished touch gesture may trigger on the native side so that:
 *  - a touch that started while the selection card was open ONLY dismisses the
 *    selection (the host consumes every event of that gesture, never turning
 *    the page, toggling chrome, or clicking a link);
 *  - a stationary press held past [longPressSuppressMs] never triggers a tap
 *    or swipe on finger release;
 *  - a clean short tap is scheduled with a small delay so a double-tap lookup
 *    (or a JS footnote/annotation click) can cancel it before it fires.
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
    private var tapGeneration = 0L

    /** Call on `MotionEvent.ACTION_DOWN`; returns whether to consume the whole gesture. */
    fun onDown(x: Float, y: Float, eventTimeMs: Long, selectionOpen: Boolean): Boolean {
        downX = x
        downY = y
        downTime = eventTimeMs
        dismissGesture = selectionOpen
        cancelPendingTap()
        return dismissGesture
    }

    /** Whether the host's touch listener must keep returning `true` for this gesture. */
    fun shouldConsumeMotionEvent(): Boolean = dismissGesture

    /** Call on `MotionEvent.ACTION_UP`. */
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
        val token = ++tapGeneration
        return UpDecision.ScheduleSingleTap(token, singleTapDelayMs)
    }

    /** Cancel any pending single tap (double-tap selection, footnote click, page turn, …). */
    fun cancelPendingTap() {
        tapGeneration++
    }

    /** Returns true once, for the latest still-valid tap token, if selection is closed. */
    fun tryConsumeTap(token: Long, selectionOpen: Boolean): Boolean {
        if (token != tapGeneration || selectionOpen) return false
        tapGeneration++
        return true
    }

    companion object {
        const val DEFAULT_LONG_PRESS_SUPPRESS_MS = 380L
        const val DEFAULT_SINGLE_TAP_DELAY_MS = 240L
    }
}
