package com.koodoreader.core.designsystem

/**
 * The state of a page turn, and the rules for what may interrupt it.
 *
 * ## Why this is not a plain `Animatable`
 *
 * A Compose `Animatable` can be driven from any coroutine, which is exactly
 * the problem: a second tap during an animation restarts the animation from
 * wherever it happened to be, and the two pages end up drawn at once. That is
 * the "残影" (after-image) the acceptance case names.
 *
 * The desktop solves it by *throttling*: with an animation on, a page turn is
 * accepted at most once per second ([mouseEvent.ts]). That is simple and it
 * works, but it also throws away the user's intent — a reader who taps three
 * times quickly gets one turn.
 *
 * ## What this does instead
 *
 * The turn is a small state machine:
 *
 * ```
 *  Idle ──turn──▶ Animating ──finished──▶ Idle
 *                    │
 *                    └──another turn requested──▶ Pending
 * ```
 *
 * A turn requested **while** an animation runs is not dropped and not started
 * immediately: it is **queued** (at most one). When the running animation
 * finishes, the queued turn starts. So three quick taps produce two turns —
 * the reader's intent is preserved, and there is never more than one
 * animation in flight, which is what keeps the pages from being drawn twice.
 *
 * The pure functions here make that decidable without a Compose dependency, so
 * the rules are unit-tested on a JVM.
 */
class PageTurnStateMachine(
    /** The animation mode the reader chose. */
    private val transition: PageTransition = PageTransition.SLIDE,
) {

    /** What the machine is doing right now. */
    sealed interface State {
        /** No turn is running; a turn may start at any time. */
        data object Idle : State

        /** A turn is running. */
        data class Animating(val direction: Int) : State

        /** A turn was requested during an animation and will run next. */
        data class Pending(val direction: Int) : State
    }

    /** The current state. */
    var state: State = State.Idle
        private set

    /** How many turns were requested but not yet started. */
    val pendingCount: Int
        get() = if (state is State.Pending) 1 else 0

    /**
     * Request a turn.
     *
     * @param direction +1 for the next page, -1 for the previous one.
     * @return what the caller should do now.
     */
    fun request(direction: Int): Action {
        val normalized = if (direction >= 0) 1 else -1
        return when (val current = state) {
            is State.Idle -> {
                if (transition == PageTransition.NONE) {
                    // No animation: the turn happens at once, and there is
                    // nothing to wait for.
                    Action.TurnNow(normalized)
                } else {
                    state = State.Animating(normalized)
                    Action.StartAnimation(normalized)
                }
            }

            is State.Animating -> {
                // A turn is running. Queue this one — but only one: three
                // quick taps should mean two turns, not three.
                state = State.Pending(normalized)
                Action.Queue
            }

            is State.Pending -> {
                // Already queued. Keep the first queued direction: the reader
                // tapped again, which usually means "keep going that way".
                Action.Queue
            }
        }
    }

    /** What the caller should do after a [request]. */
    sealed interface Action {
        /** Turn the page now, with no animation. */
        data class TurnNow(val direction: Int) : Action

        /** Start an animation in this direction. */
        data class StartAnimation(val direction: Int) : Action

        /** Do nothing now; the queued turn will run. */
        data object Queue : Action
    }

    /**
     * The animation finished.
     *
     * @return the queued turn, if there was one.
     */
    fun finished(): Action? {
        val current = state
        return when (current) {
            is State.Animating -> {
                state = State.Idle
                null
            }
            is State.Pending -> {
                // The queued turn starts now.
                state = State.Animating(current.direction)
                Action.StartAnimation(current.direction)
            }
            is State.Idle -> null
        }
    }

    /**
     * The animation was cancelled (the reader left, the book closed).
     *
     * The queued turn is dropped with it: turning a page of a book that is no
     * longer open is not what the reader asked for.
     */
    fun cancelled() {
        state = State.Idle
    }

    /** Whether a turn may start right now. */
    val canTurn: Boolean
        get() = state is State.Idle

    /**
     * Whether a turn animation is in flight right now.
     *
     * A queued turn still has an animation running — the queue is what runs
     * *after* it — so [State.Pending] counts as animating too. Getting this
     * wrong would let a second animation start while the first is still on
     * screen, which is exactly the after-image the acceptance case forbids.
     */
    val isAnimating: Boolean
        get() = state is State.Animating || state is State.Pending
}
