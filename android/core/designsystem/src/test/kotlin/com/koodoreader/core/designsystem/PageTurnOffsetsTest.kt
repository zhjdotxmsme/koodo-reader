package com.koodoreader.core.designsystem

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Where the two pages sit during a turn.
 *
 * These offsets are what the reader sees, and the cases that matter are the
 * ones that are easy to get wrong: the cover's old page must not drift, and
 * every mode must settle on the same page.
 *
 * The comparisons use a delta because the arithmetic can produce `-0.0`, which
 * is not `0.0` to `assertEquals`. A helper keeps that in one place.
 */
class PageTurnOffsetsTest {

    /** The offsets are fractions of a page width; a millionth is far below a pixel. */
    private fun assertOffset(expected: Float, actual: Float, what: String) {
        assertTrue(
            kotlin.math.abs(expected - actual) < 0.0001f,
            "$what: expected $expected, got $actual",
        )
    }

    @Test
    fun `no animation draws only the new page`() {
        assertTrue(!PageTurnOffsets.drawsPreviousPage(PageTransition.NONE))
        assertTrue(PageTurnOffsets.drawsNextPage(PageTransition.NONE))
        assertOffset(0f, PageTurnOffsets.offsetFraction(0.5f, 1, PageTransition.NONE, true), "none/new")
        assertOffset(0f, PageTurnOffsets.offsetFraction(0.5f, 1, PageTransition.NONE, false), "none/old")
    }

    @Test
    fun `a cover keeps the old page exactly where it is`() {
        for (progress in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
            assertOffset(
                0f,
                PageTurnOffsets.offsetFraction(progress, 1, PageTransition.COVER, false),
                "cover/old at $progress",
            )
        }
    }

    @Test
    fun `a cover slides the new page in from the edge`() {
        // At the start the new page is a whole width away.
        assertOffset(1f, PageTurnOffsets.offsetFraction(0f, 1, PageTransition.COVER, true), "cover/new at 0")
        // At the end it is in place.
        assertOffset(0f, PageTurnOffsets.offsetFraction(1f, 1, PageTransition.COVER, true), "cover/new at 1")
        // Halfway it is half a width away.
        assertOffset(0.5f, PageTurnOffsets.offsetFraction(0.5f, 1, PageTransition.COVER, true), "cover/new at 0.5")
    }

    @Test
    fun `a slide moves both pages`() {
        // The new page comes in, the old one goes out.
        assertOffset(1f, PageTurnOffsets.offsetFraction(0f, 1, PageTransition.SLIDE, true), "slide/new at 0")
        assertOffset(0f, PageTurnOffsets.offsetFraction(0f, 1, PageTransition.SLIDE, false), "slide/old at 0")
        assertOffset(0.5f, PageTurnOffsets.offsetFraction(0.5f, 1, PageTransition.SLIDE, true), "slide/new at 0.5")
        assertOffset(-0.5f, PageTurnOffsets.offsetFraction(0.5f, 1, PageTransition.SLIDE, false), "slide/old at 0.5")
    }

    @Test
    fun `the direction mirrors the animation`() {
        // Turning back: the new page comes in from the left.
        assertOffset(-1f, PageTurnOffsets.offsetFraction(0f, -1, PageTransition.COVER, true), "back/new")
        // …and the old page leaves to the right once the turn is over.
        assertOffset(1f, PageTurnOffsets.offsetFraction(1f, -1, PageTransition.SLIDE, false), "back/old")
        // At the start of the turn the old page is still where it was.
        assertOffset(0f, PageTurnOffsets.offsetFraction(0f, -1, PageTransition.SLIDE, false), "back/old at 0")
    }

    @Test
    fun `every mode settles on the new page`() {
        for (transition in PageTransition.entries) {
            assertOffset(
                0f,
                PageTurnOffsets.offsetFraction(1f, 1, transition, true),
                "settle/$transition",
            )
        }
    }

    @Test
    fun `the progress is clamped`() {
        // Past the end: the turn is over, so the new page is in place.
        assertOffset(
            0f,
            PageTurnOffsets.offsetFraction(2f, 1, PageTransition.COVER, true),
            "clamped past the end",
        )
        // Before the start: the new page is still a whole width away.
        assertOffset(
            1f,
            PageTurnOffsets.offsetFraction(-1f, 1, PageTransition.COVER, true),
            "clamped before the start",
        )
    }

    @Test
    fun `the curl keeps both pages in place`() {
        // The curl rotates the outgoing page in graphicsLayer; translating it
        // as well would leave a stale offset when the animation ends.
        for (progress in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
            assertOffset(
                0f,
                PageTurnOffsets.offsetFraction(progress, 1, PageTransition.CURVE, false),
                "curve/old at $progress",
            )
            assertOffset(
                0f,
                PageTurnOffsets.offsetFraction(progress, 1, PageTransition.CURVE, true),
                "curve/new at $progress",
            )
        }
    }

    @Test
    fun `the scroll flow does not move anything`() {
        assertOffset(
            0f,
            PageTurnOffsets.offsetFraction(0.5f, 1, PageTransition.SCROLL, true),
            "scroll/new",
        )
    }

    @Test
    fun `the implemented modes are selectable`() {
        assertTrue(PageTransition.CURVE.isImplemented, "curve is now implemented")
        assertTrue(!PageTransition.SCROLL.isImplemented, "scroll is a flow, not a turn")
    }
}
