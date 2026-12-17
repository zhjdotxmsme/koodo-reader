package com.koodoreader.reader.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.koodoreader.core.designsystem.PageTransition

/**
 * The reader's handle on the page-turn animation.
 *
 * ## Why the page asks the host, rather than turning the page itself
 *
 * A page that turns itself has no way to know that an animation is already
 * running, so a second tap starts a second animation and the two pages end up
 * drawn together — the after-image the acceptance case forbids.
 *
 * With this handle, the page says "I want to turn" and the host decides:
 * turn now, or queue it until the running animation finishes. The page never
 * has to know which happened.
 *
 * @param transition the animation mode.
 * @param onTurnState the callback that actually turns the page.
 */
@Stable
class PageTurnController internal constructor(
    val transition: PageTransition,
    private val onTurnState: androidx.compose.runtime.State<(Boolean) -> Unit>,
) {
    /** Whether an animation is running right now. */
    var isRunning: Boolean = false
        internal set

    /** A turn that was requested during an animation. */
    internal var queuedForward: Boolean? = null

    /**
     * The animation that was running has ended.
     *
     * A turn that was queued during it starts now; the reader's intent is not
     * lost, and only one animation is ever in flight.
     */
    fun animationFinished() {
        isRunning = false
        val queued = queuedForward ?: return
        queuedForward = null
        isRunning = true
        onTurnState.value(queued)
    }

    /**
     * Request a turn.
     *
     * @param forward true for the next page.
     * @return true when the turn was accepted at once, false when it was
     *   queued behind a running animation.
     */
    fun request(forward: Boolean): Boolean {
        if (transition == PageTransition.NONE) {
            onTurnState.value(forward)
            return true
        }
        if (isRunning) {
            // Queue it: one at a time. The reader's intent is kept, and the
            // animation that is running is not disturbed.
            queuedForward = forward
            return false
        }
        isRunning = true
        onTurnState.value(forward)
        return true
    }
}

/**
 * The controller for the current page turn.
 *
 * The host creates it and hands it to the page; the page uses it to ask for
 * turns, and the host decides what a turn means while an animation runs.
 *
 * The turn callback is kept in a [rememberUpdatedState] so a stale closure
 * cannot turn a page: the callback usually closes over the current page index,
 * which changes on every turn.
 */
@Composable
fun rememberPageTurnController(
    transition: PageTransition,
    onTurn: (forward: Boolean) -> Unit,
): PageTurnController {
    val onTurnState = rememberUpdatedState(onTurn)
    return remember(transition) { PageTurnController(transition, onTurnState) }
}
