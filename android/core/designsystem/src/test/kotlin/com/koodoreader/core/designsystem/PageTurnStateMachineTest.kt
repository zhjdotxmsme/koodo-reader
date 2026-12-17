package com.koodoreader.core.designsystem

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The page-turn state machine.
 *
 * The case that matters is the **quick tap**: three taps in a row must produce
 * two turns (not one, not three), and never more than one animation at a time
 * — that is what the acceptance case "不出现残影/错帧" means.
 */
class PageTurnStateMachineTest {

    @Test
    fun `a turn starts an animation`() {
        val machine = PageTurnStateMachine(PageTransition.SLIDE)
        val action = machine.request(1)

        assertTrue(action is PageTurnStateMachine.Action.StartAnimation, "action=$action")
        assertTrue(machine.isAnimating)
        assertEquals(1, (action as PageTurnStateMachine.Action.StartAnimation).direction)
    }

    @Test
    fun `a turn with no animation happens at once`() {
        val machine = PageTurnStateMachine(PageTransition.NONE)
        val action = machine.request(1)

        assertTrue(action is PageTurnStateMachine.Action.TurnNow, "action=$action")
        assertFalse(machine.isAnimating)
    }

    @Test
    fun `a tap during an animation is queued, not dropped`() {
        val machine = PageTurnStateMachine(PageTransition.SLIDE)
        machine.request(1)

        val action = machine.request(1)
        assertTrue(action is PageTurnStateMachine.Action.Queue, "action=$action")
        assertEquals(1, machine.pendingCount)
        // The running animation is still the only one in flight.
        assertTrue(machine.isAnimating)
    }

    @Test
    fun `three quick taps produce two turns`() {
        val machine = PageTurnStateMachine(PageTransition.SLIDE)
        machine.request(1)
        machine.request(1)
        machine.request(1)

        // Only one turn is queued, however many taps came in.
        assertEquals(1, machine.pendingCount)

        // The running animation finishes: the queued turn starts.
        val next = machine.finished()
        assertTrue(next is PageTurnStateMachine.Action.StartAnimation, "next=$next")

        // And that animation finishes too: nothing is left.
        assertEquals(null, machine.finished())
        assertFalse(machine.isAnimating)
        assertEquals(0, machine.pendingCount)
    }

    @Test
    fun `the queued turn keeps the first direction`() {
        val machine = PageTurnStateMachine(PageTransition.SLIDE)
        machine.request(1)
        machine.request(1)
        // The reader changed their mind and tapped back.
        machine.request(-1)

        val next = machine.finished()
        assertEquals(
            1,
            (next as PageTurnStateMachine.Action.StartAnimation).direction,
            "the first queued direction wins",
        )
    }

    @Test
    fun `a tap after the animation finished starts a new turn`() {
        val machine = PageTurnStateMachine(PageTransition.SLIDE)
        machine.request(1)
        machine.finished()

        val action = machine.request(-1)
        assertTrue(action is PageTurnStateMachine.Action.StartAnimation, "action=$action")
        assertEquals(-1, (action as PageTurnStateMachine.Action.StartAnimation).direction)
    }

    @Test
    fun `a cancelled animation drops the queued turn`() {
        val machine = PageTurnStateMachine(PageTransition.SLIDE)
        machine.request(1)
        machine.request(1)

        machine.cancelled()

        assertFalse(machine.isAnimating)
        assertEquals(0, machine.pendingCount)
        // The machine is ready for a fresh turn.
        assertTrue(machine.canTurn)
    }

    @Test
    fun `the direction is normalised`() {
        val machine = PageTurnStateMachine(PageTransition.SLIDE)
        val action = machine.request(0) as PageTurnStateMachine.Action.StartAnimation
        assertEquals(1, action.direction, "a zero direction means forward")
    }

    @Test
    fun `the desktop values map to the modes`() {
        assertEquals(PageTransition.NONE, PageTransition.fromDesktop("none"))
        assertEquals(PageTransition.SLIDE, PageTransition.fromDesktop("sliding"))
        assertEquals(PageTransition.CURVE, PageTransition.fromDesktop("mimical"))
        assertEquals(PageTransition.COVER, PageTransition.fromDesktop("cover"))
        assertEquals(PageTransition.NONE, PageTransition.fromDesktop(null))
        assertEquals(PageTransition.NONE, PageTransition.fromDesktop("nonsense"))
    }

    @Test
    fun `only the implemented modes claim to be implemented`() {
        assertTrue(PageTransition.NONE.isImplemented)
        assertTrue(PageTransition.SLIDE.isImplemented)
        assertTrue(PageTransition.COVER.isImplemented)
        assertTrue(PageTransition.CURVE.isImplemented)
        assertFalse(PageTransition.SCROLL.isImplemented)
    }

    @Test
    fun `no animation takes no time`() {
        assertEquals(0, PageTransition.NONE.durationMs)
        assertEquals(PageTransition.PAGE_TURN_DURATION_MS, PageTransition.SLIDE.durationMs)
    }
}
