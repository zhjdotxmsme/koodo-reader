package com.koodoreader.reader.reader

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Single pointer-input gesture stream for native text pages: tap, double-tap,
 * long-press selection (with drag-to-extend) and horizontal swipe page turn.
 *
 * Why hand-written instead of stacked `detectTapGestures` + `detectDragGestures`:
 * stacking multiple `pointerInput` modifiers (or keying one on
 * `extendingSelection`) cancels and restarts the pointer coroutine mid-gesture
 * when long-press state changes, and lets the page-turn swipe steal selection
 * drags. Here ONE coroutine owns the touch from down to up.
 */
suspend fun PointerInputScope.detectReaderTextGestures(
    longPressTimeoutMs: Long = 420L,
    doubleTapTimeoutMs: Long = 280L,
    tapSlopPx: Float = 24f,
    doubleTapSlopPx: Float = 48f,
    selectionEnabled: () -> Boolean,
    hadOverlayOnDown: () -> Boolean,
    onDismissOverlays: () -> Unit,
    onLongPressStart: (Offset) -> Boolean,
    onLongPressExtend: (Offset) -> Unit,
    onLongPressEnd: () -> Unit,
    onDoubleTap: (Offset) -> Unit,
    onSingleTap: (Offset) -> Unit,
    onSwipe: (dx: Float, dy: Float) -> Unit,
) {
    val pointerScope = this
    coroutineScope {
        val scope = this
        var pendingTapJob: Job? = null
        var lastTapTime = 0L
        var lastTapPos = Offset.Zero

        with(pointerScope) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                pendingTapJob?.cancel()
                pendingTapJob = null

                val downPos = down.position
                val hadOverlay = hadOverlayOnDown()
                val slopSq = tapSlopPx * tapSlopPx

                // Phase 1: race long-press timeout against finger-up or slop escape.
                var lastPos = downPos
                var upTime = down.uptimeMillis
                val outcome: String = withTimeoutOrNull(longPressTimeoutMs) {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id }
                            ?: return@withTimeoutOrNull "cancel"
                        upTime = change.uptimeMillis
                        lastPos = change.position
                        if (!change.pressed) return@withTimeoutOrNull "up"
                        val dx = change.position.x - downPos.x
                        val dy = change.position.y - downPos.y
                        if (dx * dx + dy * dy > slopSq) return@withTimeoutOrNull "moved"
                    }
                    @Suppress("UNREACHABLE_CODE")
                    "up"
                } ?: "timeout"

                when (outcome) {
                    "timeout" -> {
                        val started = selectionEnabled() && onLongPressStart(downPos)
                        if (!started) {
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed) break
                            }
                            return@awaitEachGesture
                        }
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) {
                                ch.consume()
                                break
                            }
                            onLongPressExtend(ch.position)
                            ch.consume()
                        }
                        onLongPressEnd()
                    }

                    "moved" -> {
                        // Track net displacement from touch-down to finger-up (or end of gesture).
                        var trackPos = lastPos
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            trackPos = ch.position
                            if (!ch.pressed) break
                        }
                        onSwipe(trackPos.x - downPos.x, trackPos.y - downPos.y)
                    }

                    "up" -> {
                        if (hadOverlay) {
                            onDismissOverlays()
                            return@awaitEachGesture
                        }
                        val sinceLast = upTime - lastTapTime
                        val nearLast = (downPos - lastTapPos).getDistance() <= doubleTapSlopPx
                        if (selectionEnabled() && lastTapTime > 0L && sinceLast <= doubleTapTimeoutMs && nearLast) {
                            lastTapTime = 0L
                            onDoubleTap(downPos)
                        } else {
                            lastTapTime = upTime
                            lastTapPos = downPos
                            val pos = downPos
                            pendingTapJob = scope.launch {
                                delay(doubleTapTimeoutMs)
                                onSingleTap(pos)
                            }
                        }
                    }

                    else -> Unit
                }
            }
        }
    }
}
