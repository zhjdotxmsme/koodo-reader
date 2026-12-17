package com.koodoreader.core.designsystem

/**
 * How a line of text is aligned in its column.
 *
 * ## Why this is not `engine:layout`'s `TextAlign`
 *
 * The layout engine has its own `TextAlign`, which also carries a `DEFAULT`
 * value ("let the book's CSS decide"). This enum is the **user's** choice, so
 * it has no default: the settings panel always has a value to show.
 *
 * The two are kept apart on purpose — `engine:layout` depends on
 * `core:designsystem`, so the direction of the dependency only works one way.
 * [core.designsystem.ReaderSettings.toLayoutAlign] maps between them.
 */
enum class TextAlignMode {
    /** Flush left, ragged right — the browser default. */
    LEFT,

    /** Flush right, ragged left. */
    RIGHT,

    /** Centred; both edges ragged. */
    CENTER,

    /**
     * Both edges flush.
     *
     * The last line of a paragraph is excluded, exactly as CSS
     * `text-align: justify` does. For Chinese the slack is spread over the
     * gaps *between characters* (CSS `text-justify: inter-character`), because
     * Chinese has no word gaps to stretch — see the layout engine's
     * `TextJustify.INTER_IDEOGRAPH`.
     */
    JUSTIFY;

    /** The desktop config value for this mode. */
    val desktopConfigValue: String
        get() = when (this) {
            LEFT -> "Left"
            RIGHT -> "Right"
            CENTER -> "Center"
            JUSTIFY -> "Justify"
        }

    companion object {
        /** The mode stored in the settings, from a desktop config value. */
        fun fromDesktop(raw: String?): TextAlignMode = when (raw?.trim()?.lowercase()) {
            "left" -> LEFT
            "right" -> RIGHT
            "center", "centre" -> CENTER
            "justify" -> JUSTIFY
            else -> JUSTIFY
        }
    }
}

/**
 * The reader's typography settings — the single place every configurable
 * reading preference lives.
 *
 * ## Why one object
 *
 * The typography used to live in three places: the reader's feature state
 * (size, line height, tracking), the chrome state (first-line indent, page
 * margin) and the appearance config (theme, font). A setting that had to be
 * applied to the native track, the WebView track and the PDF track therefore
 * had to be *remembered in three places*, and the three drifted — the margin
 * was in one, the indent in another, and the column gap in none.
 *
 * This object is the one place a setting is defined. The tracks read it; they
 * do not keep their own copy of it.
 *
 * ## Units
 *
 * Everything is in **dp** (or in **sp** for the type sizes), never in physical
 * pixels: a setting must look the same on a 2.0-density phone and a 3.5-density
 * tablet. The tracks convert to their own units once, at the boundary.
 *
 * The margins may be **negative**, which is what makes an edge-to-edge
 * ("immersive") page possible: a negative margin *expands* the content box
 * beyond the screen, the same way CSS margins do.
 */
data class ReaderSettings(
    // ---- type ---------------------------------------------------------

    /**
     * The font's catalogue key; null = the system font.
     *
     * The key is [com.koodoreader.core.designsystem.FontCatalogEntry.key] for
     * a bundled font, or the normalised file name for an imported one.
     */
    val fontFamily: String? = null,

    /** The body size in **sp**. */
    val fontSize: Float = 17f,

    /** Extra tracking in **sp** (negative = tighter). */
    val letterSpacing: Float = 0f,

    /** The line height as a multiple of the font size. */
    val lineHeight: Float = 1.6f,

    /** The gap between paragraphs, in **dp**. */
    val paragraphSpacing: Float = 0f,

    /** Whether the first line of a paragraph is indented. */
    val textIndent: Boolean = true,

    /** How the lines are aligned. */
    val alignment: TextAlignMode = TextAlignMode.JUSTIFY,

    // ---- page geometry -------------------------------------------------

    /** The top margin, in **dp**; negative expands the page. */
    val marginTop: Float = 0f,

    /** The right margin, in **dp**; negative expands the page. */
    val marginRight: Float = 0f,

    /** The bottom margin, in **dp**; negative expands the page. */
    val marginBottom: Float = 0f,

    /** The left margin, in **dp**; negative expands the page. */
    val marginLeft: Float = 0f,

    /** Whether the page is laid out in two columns. */
    val twoColumn: Boolean = false,

    /** The gap between the columns, in **dp**. */
    val columnGap: Float = 0f,

    // ---- author styles -------------------------------------------------

    /**
     * Whether the book's own CSS is ignored.
     *
     * With this on, the book is laid out as plain text: the author's
     * stylesheets are stripped and only the reader's own typography applies.
     * A book with a hostile or unreadable layout becomes readable again.
     */
    val disableAuthorCss: Boolean = false,

    // ---- page turn ------------------------------------------------------

    /**
     * How a page turn is animated.
     *
     * It belongs here rather than in the feature state because it is one of
     * the settings the two render tracks must agree on — a book that slides
     * in the native track and fades in the WebView track reads as two
     * different apps.
     */
    val pageTransition: PageTransition = PageTransition.SLIDE,

    // ---- font scope ----------------------------------------------------

    /**
     * Whether the chosen font belongs to the current theme only.
     *
     * Off (the default), the font is a global reading preference that follows
     * the reader across themes. On, the font is bound to the theme it was
     * chosen in, so switching themes switches the font back.
     */
    val fontScopedToTheme: Boolean = false,
) {
    /** The margins as a list, top to bottom. */
    val margins: List<Float> get() = listOf(marginTop, marginRight, marginBottom, marginLeft)

    /** The horizontal margin (the average of the two sides). */
    val marginHorizontal: Float get() = (marginLeft + marginRight) / 2f

    /** The vertical margin (the average of the two sides). */
    val marginVertical: Float get() = (marginTop + marginBottom) / 2f

    /** Whether any margin is negative — i.e. the page bleeds past the screen. */
    val hasNegativeMargin: Boolean get() = margins.any { it < 0f }
}
