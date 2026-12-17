package com.koodoreader.reader.reader

/**
 * Reader header/footer chrome (P0-5, Reeden alignment).
 *
 * ## Design
 *
 * The chrome is a data-driven bar: the user configures which [HeaderVar]s
 * appear on the left and on the right, in what order, plus a font size, a
 * vertical alignment and which edge (header top / footer bottom) it sits on.
 * [HeaderChrome.render] turns the configuration plus the current
 * [HeaderContext] into plain display strings — a pure function, so the
 * rendering rules (ordering, separators, graceful omission of unknown
 * values) are unit-tested without any Android API.
 *
 * ## Variables
 *
 * - [HeaderVar.BOOK_TITLE] / [HeaderVar.CHAPTER] — textual, always available.
 * - [HeaderVar.PAGE] / [HeaderVar.PAGES] — known for paged layouts; a
 *   scrolled reflow book may not know its total, in which case the variable
 *   silently drops out of the line (never a "–" placeholder).
 * - [HeaderVar.BATTERY] — live percent via the battery broadcast on device.
 * - [HeaderVar.CHAPTER_REMAINING] / [HeaderVar.BOOK_REMAINING] — remaining
 *   characters ÷ WPM (see [ReadingPace]); unknown → omitted.
 */
enum class HeaderVar(val key: String) {
    BOOK_TITLE("bookTitle"),
    CHAPTER("chapter"),
    PAGE("page"),
    PAGES("pages"),
    BATTERY("battery"),
    CHAPTER_REMAINING("chapterRemaining"),
    BOOK_REMAINING("bookRemaining"),
    ;

    /** i18n key for the settings picker (react-i18next parity keys). */
    fun labelKey(): String = when (this) {
        BOOK_TITLE -> "Book title"
        CHAPTER -> "Chapter"
        PAGE -> "Page number"
        PAGES -> "Total pages"
        BATTERY -> "Battery"
        CHAPTER_REMAINING -> "Time left in chapter"
        BOOK_REMAINING -> "Time left in book"
    }

    companion object {
        fun fromKey(key: String?): HeaderVar? = entries.firstOrNull { it.key == key }
    }
}

/** Vertical alignment of the bar content inside its height. */
enum class HeaderVerticalAlign(val key: String) {
    TOP("top"),
    CENTER("center"),
    BOTTOM("bottom"),
    ;

    companion object {
        fun fromKey(key: String?): HeaderVerticalAlign =
            entries.firstOrNull { it.key == key } ?: CENTER
    }
}

/** Which edge the bar sits on: the reader's header (top) or footer (bottom). */
enum class ChromePosition(val key: String) {
    TOP("top"),
    BOTTOM("bottom"),
    ;

    companion object {
        fun fromKey(key: String?): ChromePosition =
            entries.firstOrNull { it.key == key } ?: TOP
    }
}

/**
 * The reader's configurable header/footer.
 *
 * @param enabled show the bar at all.
 * @param position top (header) or bottom (footer) edge.
 * @param left variables on the left, in reading order.
 * @param right variables on the right, in reading order.
 * @param fontSizeSp text size; clamped by [HeaderChromeConfig.sanitized].
 * @param verticalAlign content alignment inside the bar.
 *
 * Defaults are intentionally off and empty: a user who did not ask for a
 * header gets the previous bare chrome, zero surprise area at the edge of
 * the page.
 */
data class HeaderChromeConfig(
    val enabled: Boolean = false,
    val position: ChromePosition = ChromePosition.TOP,
    val left: List<HeaderVar> = emptyList(),
    val right: List<HeaderVar> = emptyList(),
    val fontSizeSp: Int = 13,
    val verticalAlign: HeaderVerticalAlign = HeaderVerticalAlign.CENTER,
) {
    companion object {
        const val FONT_MIN_SP = 10
        const val FONT_MAX_SP = 22
        const val DEFAULT_FONT_SP = 13
    }

    /** Drop duplicate variables per side (keep first occurrence) and clamp font. */
    fun sanitized(): HeaderChromeConfig = copy(
        left = left.distinct(),
        right = right.distinct(),
        fontSizeSp = fontSizeSp.coerceIn(FONT_MIN_SP, FONT_MAX_SP),
    )
}

/**
 * Everything the chrome may display, at one instant.
 *
 * Nulls mean "not knowable in this book/state" and are omitted from the
 * rendered line rather than rendered as empty gaps.
 */
data class HeaderContext(
    val bookTitle: String? = null,
    val chapterTitle: String? = null,
    val currentPage: Int? = null,
    val totalPages: Int? = null,
    val batteryPercent: Int? = null,
    val chapterCharsRemaining: Int? = null,
    val bookCharsRemaining: Int? = null,
    /** Words (chars) per minute; see [ReadingPace]. */
    val wordsPerMinute: Int = ReadingPace.DEFAULT_WPM,
)

/** The rendered bar: two plain strings, ready for Compose `Text`. */
data class HeaderLine(val left: String, val right: String) {
    val isBlank: Boolean get() = left.isBlank() && right.isBlank()
}

object HeaderChrome {

    /** Separator between variables on one side — narrow, keeps the bar slim. */
    const val SEPARATOR = "  ·  "

    /** Render [config] against [context]; disabled → [HeaderLine] of blanks. */
    fun render(config: HeaderChromeConfig, context: HeaderContext): HeaderLine {
        if (!config.enabled) return HeaderLine("", "")
        return HeaderLine(
            left = renderSide(config.left, context),
            right = renderSide(config.right, context),
        )
    }

    /** Render one side; unknown values drop out so the line never shows holes. */
    fun renderSide(vars: List<HeaderVar>, ctx: HeaderContext): String =
        vars.mapNotNull { renderOne(it, ctx) }.joinToString(SEPARATOR)

    private fun renderOne(variant: HeaderVar, ctx: HeaderContext): String? = when (variant) {
        HeaderVar.BOOK_TITLE -> ctx.bookTitle?.takeIf { it.isBlank().not() }
        HeaderVar.CHAPTER -> ctx.chapterTitle?.takeIf { it.isBlank().not() }
        HeaderVar.PAGE -> ctx.currentPage?.takeIf { it > 0 }?.toString()
        HeaderVar.PAGES -> ctx.totalPages?.takeIf { it > 0 }?.toString()
        HeaderVar.BATTERY -> ctx.batteryPercent?.takeIf { it in 0..100 }?.let { "$it%" }
        HeaderVar.CHAPTER_REMAINING -> ctx.chapterCharsRemaining
            ?.takeIf { it > 0 }
            ?.let { ReadingPace.remainingMinutes(it, ctx.wordsPerMinute) }
            ?.let { ReadingPace.formatMinutes(it) }
        HeaderVar.BOOK_REMAINING -> ctx.bookCharsRemaining
            ?.takeIf { it > 0 }
            ?.let { ReadingPace.remainingMinutes(it, ctx.wordsPerMinute) }
            ?.let { ReadingPace.formatMinutes(it) }
    }

    /**
     * Persistence codec (the SharedPrefs store keeps the config as one
     * string). Format: `on;position;leftVars;rightVars;fontSp;alignKey`.
     * Unknown tokens are dropped, so an older/foreign config reads cleanly.
     */
    object Codec {
        private const val SEP = ";"

        fun encode(config: HeaderChromeConfig): String = buildList {
            add(if (config.enabled) "1" else "0")
            add(config.position.key)
            add(config.left.joinToString(",") { it.key })
            add(config.right.joinToString(",") { it.key })
            add(config.fontSizeSp.toString())
            add(config.verticalAlign.key)
        }.joinToString(SEP)

        fun decode(raw: String?): HeaderChromeConfig {
            if (raw.isNullOrBlank()) return HeaderChromeConfig()
            val parts = raw.split(SEP)
            if (parts.size < 5) return HeaderChromeConfig()
            return HeaderChromeConfig(
                enabled = parts[0] == "1",
                position = ChromePosition.fromKey(parts.getOrNull(1)),
                left = parseVars(parts.getOrNull(2)),
                right = parseVars(parts.getOrNull(3)),
                fontSizeSp = (if (parts.size > 4) parts[4].trim() else null)
                    ?.let { s -> runCatching { s.toInt() }.getOrNull() }
                    ?: HeaderChromeConfig.DEFAULT_FONT_SP,
                verticalAlign = HeaderVerticalAlign.fromKey(parts.getOrNull(5)),
            ).sanitized()
        }

        private fun parseVars(raw: String?): List<HeaderVar> =
            if (raw.isNullOrBlank()) {
                emptyList()
            } else {
                raw.split(",").mapNotNull { HeaderVar.fromKey(it) }
            }
    }
}
