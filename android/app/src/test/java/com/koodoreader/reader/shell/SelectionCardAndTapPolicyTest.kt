package com.koodoreader.reader.shell

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SelectionCardAndTapPolicyTest {

    @Test
    fun `card prefers below selection and arrow points to start handle`() {
        val p = SelectionCardGeometry.placeBelowOrAbove(
            anchorLeft = 40f, anchorTop = 300f, anchorRight = 360f, anchorBottom = 360f,
            preferredArrowX = 40f,
            cardWidth = 340f, cardHeight = 150f,
            viewportWidth = 400f, viewportHeight = 800f,
        )
        assertTrue(p.arrowOnTop)
        assertEquals(398f, p.y) // 360 + 18 gap + 20 handle clearance
        assertTrue(p.arrowX in 16f..50f)
        assertTrue(p.x >= 12f)
        assertTrue(p.x + 340f <= 388f)
    }

    @Test
    fun `card flips above selection when bottom does not fit`() {
        val p = SelectionCardGeometry.placeBelowOrAbove(
            anchorLeft = 40f, anchorTop = 620f, anchorRight = 360f, anchorBottom = 680f,
            preferredArrowX = 360f,
            cardWidth = 340f, cardHeight = 150f,
            viewportWidth = 400f, viewportHeight = 800f, safeBottomPx = 24f,
        )
        assertFalse(p.arrowOnTop)
        assertTrue(p.y + 150f < 620f)
        assertEquals(360f - p.x, p.arrowX, 30f)
    }

    @Test
    fun `lookup term accepts words and short terms and rejects sentences`() {
        assertTrue(SelectionLookupPolicy.isLookupTerm("吴三桂"))
        assertTrue(SelectionLookupPolicy.isLookupTerm("serendipity"))
        assertTrue(SelectionLookupPolicy.isLookupTerm("state of the art"))
        assertFalse(SelectionLookupPolicy.isLookupTerm("四月十三日晨，大顺军由北京向山海关进发，沿途百姓纷纷逃散"))
        assertFalse(SelectionLookupPolicy.isLookupTerm("This is a rather long sentence that has far too many words in it."))
        assertFalse(SelectionLookupPolicy.isLookupTerm("   "))
        assertFalse(SelectionLookupPolicy.isLookupTerm("line one\nline two"))
    }

    @Test
    fun `tap gate dismisses open selection without scheduling page turn`() {
        val gate = WebViewTapGate()
        val consumed = gate.onDown(100f, 200f, 1000L, selectionOpen = true)
        assertTrue(consumed)
        assertTrue(gate.shouldConsumeMotionEvent())
        val decision = gate.onUp(100f, 200f, 1010L, slopPx = 24f)
        assertEquals(WebViewTapGate.UpDecision.ConsumeDismiss, decision)
        assertFalse(gate.shouldConsumeMotionEvent())
    }

    @Test
    fun `long press release never schedules tap even without motion`() {
        val gate = WebViewTapGate()
        gate.onDown(100f, 200f, 1000L, selectionOpen = false)
        val d = gate.onUp(102f, 201f, 1600L, slopPx = 24f)
        assertEquals(WebViewTapGate.UpDecision.Ignore, d)
    }

    @Test
    fun `clean tap schedules once and double tap or page change invalidates it`() {
        val gate = WebViewTapGate()
        gate.onDown(100f, 200f, 1000L, selectionOpen = false)
        val d = gate.onUp(100f, 200f, 1080L, slopPx = 24f)
        assertTrue(d is WebViewTapGate.UpDecision.ScheduleSingleTap)
        val token = (d as WebViewTapGate.UpDecision.ScheduleSingleTap).token
        assertTrue(gate.tryConsumeTap(token, selectionOpen = false))
        assertFalse(gate.tryConsumeTap(token, selectionOpen = false), "token is single-use")

        // Second tap / selection before timer fires cancels first token.
        gate.onDown(100f, 200f, 1200L, selectionOpen = false)
        val d2 = gate.onUp(100f, 200f, 1250L, slopPx = 24f) as WebViewTapGate.UpDecision.ScheduleSingleTap
        gate.cancelPendingTap()
        assertFalse(gate.tryConsumeTap(d2.token, selectionOpen = false))
    }

    @Test
    fun `reader page info formats 8 of 10 and clamps bar inside band`() {
        assertEquals("8 / 10", ReaderPageInfoPolicy.rightProgressLabel(8, 10, 0.8f))
        assertEquals("3 / 10", ReaderPageInfoPolicy.rightProgressLabel(null, 0, 0.3f, "p 3/10"))
        assertEquals("42%", ReaderPageInfoPolicy.rightProgressLabel(null, -1, 0.42f))
        assertEquals(18, ReaderPageInfoPolicy.barHeightPx(32, 18))
        assertEquals(14, ReaderPageInfoPolicy.barHeightPx(14, 18))
        assertEquals(7, ReaderPageInfoPolicy.centredTopPaddingInBandPx(32, 18))
        assertEquals(0, ReaderPageInfoPolicy.centredTopPaddingInBandPx(14, 18))
    }
}
