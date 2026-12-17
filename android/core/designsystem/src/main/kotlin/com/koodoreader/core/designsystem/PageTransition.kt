package com.koodoreader.core.designsystem

/**
 * How a page turn is animated.
 *
 * ## The three that are implemented
 *
 * - [NONE] — the new page simply replaces the old one. The fastest, and the
 *   one to use for long books on a slow device.
 * - [SLIDE] — the new page slides in over the old one. What the desktop calls
 *   "Slide".
 * - [COVER] — the old page stays put and the new one slides over it, like
 *   turning a sheet of paper. Reeden has this; the desktop does not.
 *
 * ## The one that is reserved
 *
 * - [SCROLL] — continuous scrolling instead of discrete pages. Not an
 *   animation but a different flow, so it lives in the same enum.
 *
 * [CURVE] is the simulated page curl: the outgoing page rotates around the
 * spine with a lifted-page shadow, revealing the stationary page beneath. It
 * is a `graphicsLayer` approximation of the desktop's shader-based "Flip",
 * not a true cylinder mesh, but it honours the same reader setting on both
 * render tracks.
 */
enum class PageTransition(val desktopValue: String) {
    /** No animation: the page changes instantly. */
    NONE("none"),

    /** The new page slides in over the old one. */
    SLIDE("sliding"),

    /** The old page stays; the new one slides over it. */
    COVER("cover"),

    /** The page curls around the spine like a lifted sheet of paper. */
    CURVE("mimical"),

    /** Continuous scrolling — a flow, not an animation. */
    SCROLL("scroll");

    /** Whether this build can actually animate a turn this way. */
    val isImplemented: Boolean
        get() = this == NONE || this == SLIDE || this == COVER || this == CURVE

    /**
     * How long a turn takes, in **ms**.
     *
     * None is instant by definition. The others share one duration so that a
     * reader who switches modes does not perceive a change in speed — only in
     * style.
     */
    val durationMs: Int
        get() = if (this == NONE) 0 else PAGE_TURN_DURATION_MS

    companion object {
        /** The duration of a page turn, in ms. */
        const val PAGE_TURN_DURATION_MS = 250

        /** The mode stored in the settings, from a desktop config value. */
        fun fromDesktop(raw: String?): PageTransition = when (raw?.trim()?.lowercase()) {
            "none", "" -> NONE
            "sliding", "slide" -> SLIDE
            "cover" -> COVER
            "mimical", "flip", "curve" -> CURVE
            "scroll", "scrolled" -> SCROLL
            else -> NONE
        }
    }
}
