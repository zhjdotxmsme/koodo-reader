package com.koodoreader.reader.shell

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WebViewTapGateTest {

    private fun schedule(gate: WebViewTapGate, tDown: Long, tUp: Long): Long {
        gate.onDown(100f, 200f, tDown, selectionOpen = false)
        val d = gate.onUp(100f, 200f, tUp, slopPx = 24f) as WebViewTapGate.UpDecision.ScheduleSingleTap
        assertEquals(gate.singleTapDelayMs, d.delayMs)
        return d.token
    }

    @Test
    fun `two consecutive taps keep both tokens and fire both pages`() {
        val gate = WebViewTapGate()
        assertEquals(300L, gate.singleTapDelayMs)
        val t1 = schedule(gate, 10L, 50L)
        // Tap 2 DOWN before tap 1's timer fires must NOT cancel tap 1.
        val t2 = schedule(gate, 100L, 140L)
        assertNotEquals(t1, t2)
        assertTrue(gate.tryConsumeTap(t1, selectionOpen = false))
        assertFalse(gate.tryConsumeTap(t1, selectionOpen = false), "token consumed once only")
        assertTrue(gate.tryConsumeTap(t2, selectionOpen = false))
    }

    @Test
    fun `close double-tap window cancel clears every pending token`() {
        val gate = WebViewTapGate()
        val t1 = schedule(gate, 10L, 50L)
        val t2 = schedule(gate, 100L, 140L)
        // JS doubleTap event arrives via mainHandler -> cancelPendingTap.
        gate.cancelPendingTap()
        assertFalse(gate.tryConsumeTap(t1, selectionOpen = false))
        assertFalse(gate.tryConsumeTap(t2, selectionOpen = false))
    }

    @Test
    fun `overlay dismiss gesture cancels prior taps and only dismisses`() {
        val gate = WebViewTapGate()
        val t1 = schedule(gate, 10L, 50L)
        assertTrue(gate.onDown(100f, 200f, 200L, selectionOpen = true))
        assertTrue(gate.shouldConsumeMotionEvent())
        assertEquals(WebViewTapGate.UpDecision.ConsumeDismiss, gate.onUp(100f, 200f, 210L, slopPx = 24f))
        assertFalse(gate.tryConsumeTap(t1, selectionOpen = false))
    }

    @Test
    fun `open selection blocks token consumption at execution time`() {
        val gate = WebViewTapGate()
        val t1 = schedule(gate, 10L, 50L)
        assertFalse(gate.tryConsumeTap(t1, selectionOpen = true))
    }

    @Test
    fun `onCancel clears dismiss consumption and pending taps`() {
        val gate = WebViewTapGate()
        val t1 = schedule(gate, 10L, 50L)
        gate.onDown(100f, 200f, 100L, selectionOpen = true)
        assertTrue(gate.shouldConsumeMotionEvent())
        gate.onCancel()
        assertFalse(gate.shouldConsumeMotionEvent())
        assertFalse(gate.tryConsumeTap(t1, selectionOpen = false))
    }
}
