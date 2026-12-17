package com.koodoreader.core.designsystem

/**
 * Spacing scale, in dp.
 *
 * Material 3 has no spacing token, which is why the previous shell accumulated
 * hand-tuned padding values. Every gap in the app should come from here.
 *
 * The reader-specific entries live alongside the shell ones because the two
 * live in the same visual system: a reader page margin and a library card
 * padding must agree, or the app stops feeling like one product.
 */
object SpaceTokens {
    const val xs = 4
    const val sm = 8
    const val md = 16
    const val lg = 24
    const val xl = 32
    val ALL = listOf(xs, sm, md, lg, xl)

    const val SCREEN_HORIZONTAL = md
    const val LIST_ITEM_HORIZONTAL = md
    const val LIST_ITEM_VERTICAL = 12

    /**
     * Horizontal gap between book covers in the library grid.
     *
     * 12dp is the iReader / Google Books grid value: wide enough that two
     * neighbouring covers read as separate objects, narrow enough that a
     * 4-column phone grid still fits.
     */
    const val GRID_GAP_HORIZONTAL = 12

    /**
     * Vertical gap between cover rows.
     *
     * 16dp — larger than the horizontal gap, because a cover is a tall block:
     * the eye needs more separation between rows than between columns to pick
     * out a single book.
     */
    const val GRID_GAP_VERTICAL = md

    /** Gap between a cover and its title text. */
    const val COVER_TO_TEXT = sm

    /** Gap between text lines. */
    const val TEXT_LINE_GAP = xs

    const val GROUP_TITLE_GAP = sm
    const val GROUP_GAP = lg

    /**
     * Default horizontal reader inset, in dp.
     *
     * 12dp keeps body text off the screen edge while letting the page fill the
     * viewport naturally (用户真机反馈"内容区四面空隙太大"). On a 360dp-wide
     * phone this leaves a 336dp column — roughly 19 CJK glyphs per line at the
     * default 17sp size, still inside the classic Chinese book measure (15–20).
     */
    const val READER_HORIZONTAL_DEFAULT = 12

    /**
     * Extra space between the status bar and the first line of body text, in dp.
     *
     * 4dp keeps the text clear of the clock/battery row without wasting a
     * whole line of the page or leaving a visible band above the text.
     */
    const val READER_TOP_EXTRA = xs

    /**
     * Extra space between the last line of body text and the navigation bar, in dp.
     *
     * 8dp — enough clearance for the gesture bar without leaving a visible
     * empty band below the last line (用户真机反馈"上下大黑边/留白").
     */
    const val READER_BOTTOM_EXTRA = sm

    const val TOP_BAR_HEIGHT = 56

    /** The horizontal reader margins the settings page offers. */
    val READER_HORIZONTAL_OPTIONS = listOf(12, 16, 20, 24)

    /**
     * Gap between the reader page and the navigation-bar inset, in dp.
     *
     * Kept separate from [READER_BOTTOM_EXTRA] so the two can move
     * independently: the gesture bar is a *system* inset (it varies by
     * device), while this is our own breathing room.
     */
    const val READER_NAV_BAR_CLEARANCE = 4

    /**
     * Corner radius of the small format badge drawn on a book cover, in dp.
     *
     * 4dp: the badge is a 10dp-tall pill, and a larger radius would eat the
     * glyphs.
     */
    const val BADGE_RADIUS = 4

    /** Horizontal padding inside a format/progress badge, in dp. */
    const val BADGE_HORIZONTAL_PADDING = 4

    /** Vertical padding inside a format/progress badge, in dp. */
    const val BADGE_VERTICAL_PADDING = 2

    /** Gap between a badge and the cover edge, in dp. */
    const val BADGE_EDGE_INSET = 6
}
