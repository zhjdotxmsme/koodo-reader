package com.koodoreader.reader.shell

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PullBookmarkGateTest {

    private val density = 2f

    @Test
    fun horizontal_swipe_for_page_turn_never_starts_pull() {
        val g = PullBookmarkGate()
        g.onDown(true)
        assertFalse(g.onMove(dxPx = 180f, dyPx = 12f, density = density, atScrollTop = true))
        assertFalse(g.active)
        assertFalse(g.onUp())
    }

    @Test
    fun upward_drag_disables_pull_for_rest_of_gesture() {
        val g = PullBookmarkGate()
        g.onDown(true)
        assertFalse(g.onMove(dxPx = 0f, dyPx = -80f, density = density, atScrollTop = true))
        assertFalse(g.onMove(dxPx = 0f, dyPx = 200f, density = density, atScrollTop = true))
        assertFalse(g.onUp())
    }

    @Test
    fun short_vertical_pull_below_trigger_springs_back_without_bookmark() {
        val g = PullBookmarkGate()
        g.onDown(true)
        // rawDy = 40dp (80px at density 2) < trigger 86dp
        assertTrue(g.onMove(dxPx = 4f, dyPx = 80f, density = density, atScrollTop = true))
        assertTrue(g.active)
        assertFalse(g.armed)
        assertFalse(g.onUp())
        assertFalse(g.active)
        assertEquals(0f, g.progress)
    }

    @Test
    fun pull_past_threshold_arms_and_commits_on_release_only() {
        val g = PullBookmarkGate()
        g.onDown(true)
        assertTrue(g.onMove(dxPx = 6f, dyPx = 220f, density = density, atScrollTop = true)) // 110dp raw > 86dp
        assertTrue(g.active)
        assertTrue(g.armed)
        assertTrue(g.progress >= 1f)
        assertTrue(g.dampedDpNow() > 0f)
        assertTrue(g.onUp())
        assertFalse(g.active)
    }

    @Test
    fun scrolled_away_from_top_never_hijacks_vertical_scroll() {
        val g = PullBookmarkGate()
        g.onDown(true)
        assertFalse(g.onMove(dxPx = 0f, dyPx = 300f, density = density, atScrollTop = false))
        assertFalse(g.active)
        assertFalse(g.onUp())
    }

    @Test
    fun disabled_on_down_never_commits() {
        val g = PullBookmarkGate()
        g.onDown(false)
        assertFalse(g.onMove(dxPx = 0f, dyPx = 400f, density = density, atScrollTop = true))
        assertFalse(g.onUp())
    }

    @Test
    fun cancel_after_arming_does_not_commit() {
        val g = PullBookmarkGate()
        g.onDown(true)
        g.onMove(dxPx = 0f, dyPx = 220f, density = density, atScrollTop = true)
        assertTrue(g.armed)
        g.onCancel()
        assertFalse(g.active)
        assertFalse(g.armed)
        assertFalse(g.onUp())
    }

    @Test
    fun damped_curve_is_monotonic_and_bounded() {
        var prev = -1f
        for (raw in listOf(0f, 20f, 40f, 60f, 90f, 150f, 400f)) {
            val d = PullBookmarkGate.dampedPullDp(raw)
            assertTrue(d >= prev)
            assertTrue(d <= 108f)
            prev = d
        }
    }

    @Test
    fun committed_pull_toggles_bookmark_add_when_absent_remove_when_present() {
        assertEquals(BookmarkPullAction.ADD, BookmarkLogic.pullBookmarkAction(commit = true, alreadyBookmarked = false))
        assertEquals(BookmarkPullAction.REMOVE, BookmarkLogic.pullBookmarkAction(commit = true, alreadyBookmarked = true))
        assertEquals(BookmarkPullAction.NONE, BookmarkLogic.pullBookmarkAction(commit = false, alreadyBookmarked = false))
        assertEquals(BookmarkPullAction.NONE, BookmarkLogic.pullBookmarkAction(commit = false, alreadyBookmarked = true))
    }

    @Test
    fun foliate_bridge_22dp_slop_ignores_selection_tremor_and_checks_top_once() {
        val g = PullBookmarkGate(startSlopDp = 22f, triggerRawDp = 68f, directionRatio = 1.5f)
        g.onDown(true)
        // 15dp jitter (below 22dp bridge slop and above old 10dp slop) never starts pull.
        assertFalse(g.onMove(dxPx = 0f, dyPx = 15f, density = 1f, atScrollTop = true))
        assertFalse(g.active)
        // Even crossing slop away from real paginator top never starts pull.
        assertFalse(g.onMove(dxPx = 0f, dyPx = 80f, density = 1f, atScrollTop = false))
        assertFalse(g.active)
        // Fresh down at top starts cleanly and once active tolerates transient atScrollTop=false.
        g.onDown(true)
        assertFalse(g.onMove(dxPx = 0f, dyPx = 15f, density = 1f, atScrollTop = true))
        assertTrue(g.onMove(dxPx = 2f, dyPx = 60f, density = 1f, atScrollTop = true))
        assertTrue(g.active)
        assertTrue(g.onMove(dxPx = 0f, dyPx = 150f, density = 1f, atScrollTop = false))
        assertTrue(g.armed)
    }
}
