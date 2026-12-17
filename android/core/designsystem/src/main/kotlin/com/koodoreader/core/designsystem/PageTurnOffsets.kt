package com.koodoreader.core.designsystem

/**
 * Where the two pages sit during a turn.
 *
 * ## Why this is a pure function
 *
 * The offsets decide what the reader sees, and they are the part that can go
 * wrong in a way that is hard to see on a screen: a cover whose old page
 * drifts, a slide whose two pages overlap. So they are computed here, with no
 * Compose dependency, and unit-tested.
 *
 * ## The three modes
 *
 * | Mode | The old page | The new page |
 * |---|---|---|
 * | [PageTransition.NONE] | not drawn | in place |
 * | [PageTransition.SLIDE] | slides out to the opposite side | slides in from the edge |
 * | [PageTransition.COVER] | **stays where it is** | slides over it from the edge |
 *
 * In every mode the new page ends up exactly in place, so the animation always
 * settles on the same page — there is no half-turned state left behind.
 */
object PageTurnOffsets {

    /**
     * The horizontal offset of the page being turned, as a fraction of the
     * view's width.
     *
     * @param progress how far the turn has gone, 0 = the old page fills the
     *   view, 1 = the new page does.
     * @param direction +1 for the next page, -1 for the previous one.
     * @param transition the animation mode.
     * @param forNewPage true for the page coming in, false for the page
     *   being left.
     * @return the offset as a fraction of the width; positive is to the right.
     */
    fun offsetFraction(
        progress: Float,
        direction: Int,
        transition: PageTransition,
        forNewPage: Boolean,
    ): Float {
        val clamped = progress.coerceIn(0f, 1f)
        val sign = if (direction >= 0) 1f else -1f
        return when (transition) {
            PageTransition.NONE -> 0f

            PageTransition.SLIDE ->
                if (forNewPage) {
                    // The new page comes in from the edge it enters from.
                    (1f - clamped) * sign
                } else {
                    // The old page leaves to the opposite side.
                    -clamped * sign
                }

            PageTransition.COVER ->
                if (forNewPage) {
                    // The new page slides over the old one, which stays put.
                    (1f - clamped) * sign
                } else {
                    // The old page does not move at all.
                    0f
                }

            PageTransition.CURVE ->
                // The curl rotates the old page around the spine in place;
                // neither page translates, so no after-image can be left by a
                // stale offset when the animation ends.
                0f

            PageTransition.SCROLL ->
                // A flow, not a turn: no motion here.
                0f
        }
    }

    /**
     * Whether the old page has to be drawn at all.
     *
     * With no animation there is only one page on screen, and drawing the old
     * one would flash it.
     */
    fun drawsPreviousPage(transition: PageTransition): Boolean =
        transition != PageTransition.NONE

    /**
     * Whether the new page has to be drawn at all.
     *
     * The new page is always drawn: it is the page the reader ends up on.
     */
    fun drawsNextPage(transition: PageTransition): Boolean = true
}
