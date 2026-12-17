package com.koodoreader.core.designsystem

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

/**
 * The geometry of the simulated page curl.
 *
 * The two cases that matter are the ones that would leave an after-image: the
 * sheet must reach a full 90° at the end (edge-on, nothing left on screen), and
 * the shadow must fade to zero at both ends (no band on the settled page).
 */
class PageCurlTest {

    private fun assertClose(expected: Float, actual: Float, what: String) {
        assertTrue(abs(expected - actual) < 0.0001f, "$what: expected $expected, got $actual")
    }

    @Test
    fun `the curl starts flat`() {
        assertClose(0f, PageCurl.rotationDegrees(0f, 1), "start/forward")
        assertClose(0f, PageCurl.rotationDegrees(0f, -1), "start/back")
    }

    @Test
    fun `the curl ends edge-on`() {
        // A short sheet at the end leaves a sliver of the old page on screen —
        // the after-image the acceptance case forbids.
        assertClose(90f, PageCurl.rotationDegrees(1f, 1), "end/forward")
        assertClose(-90f, PageCurl.rotationDegrees(1f, -1), "end/back")
    }

    @Test
    fun `the rotation is mirrored by direction`() {
        for (progress in listOf(0.1f, 0.25f, 0.5f, 0.75f, 0.9f)) {
            val forward = PageCurl.rotationDegrees(progress, 1)
            val back = PageCurl.rotationDegrees(progress, -1)
            assertClose(-forward, back, "mirror at $progress")
        }
    }

    @Test
    fun `the rotation grows monotonically`() {
        var previous = -1f
        for (step in 0..20) {
            val angle = PageCurl.rotationDegrees(step / 20f, 1)
            assertTrue(angle >= previous, "angle must not decrease at $step")
            previous = angle
        }
    }

    @Test
    fun `the progress is clamped`() {
        assertClose(90f, PageCurl.rotationDegrees(2f, 1), "clamped past end")
        assertClose(0f, PageCurl.rotationDegrees(-1f, 1), "clamped before start")
    }

    @Test
    fun `the shadow peaks mid curl and vanishes at both ends`() {
        assertClose(0f, PageCurl.shadowStrength(0f), "shadow at start")
        assertClose(0f, PageCurl.shadowStrength(1f), "shadow at end")
        val mid = PageCurl.shadowStrength(0.5f)
        assertTrue(mid > 0f, "shadow must be visible mid-curl")
        assertTrue(mid <= PageCurl.MAX_SHADOW_ALPHA + 0.0001f, "shadow must be capped")
        assertTrue(PageCurl.shadowStrength(0.25f) < mid, "shadow rises before the peak")
        assertTrue(PageCurl.shadowStrength(0.75f) < mid, "shadow falls after the peak")
    }
}
