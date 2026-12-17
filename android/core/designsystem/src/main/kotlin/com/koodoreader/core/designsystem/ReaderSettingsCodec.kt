package com.koodoreader.core.designsystem

/**
 * Encodes [ReaderSettings] to and from the flat string map a key-value store
 * holds.
 *
 * ## Why a flat map
 *
 * The store is a `Map<String, String>` (DataStore Preferences on Android, the
 * desktop's ConfigService on the desktop). Keeping the codec in this pure-JVM
 * module means the round-trip is unit-tested without a device, and the same
 * map can be written by either platform.
 *
 * ## Missing keys
 *
 * A map written by an older build is missing the keys that build did not
 * have. Every key falls back to the default of [ReaderSettings], so an
 * upgrade never loses the settings it did know and never crashes on the ones
 * it did not.
 */
object ReaderSettingsCodec {

    const val KEY_FONT_FAMILY = "readerFontFamily"
    const val KEY_FONT_SIZE = "readerFontSize"
    const val KEY_LETTER_SPACING = "readerLetterSpacing"
    const val KEY_LINE_HEIGHT = "readerLineHeight"
    const val KEY_PARAGRAPH_SPACING = "readerParagraphSpacing"
    const val KEY_TEXT_INDENT = "readerTextIndent"
    const val KEY_ALIGNMENT = "readerAlignment"
    const val KEY_MARGIN_TOP = "readerMarginTop"
    const val KEY_MARGIN_RIGHT = "readerMarginRight"
    const val KEY_MARGIN_BOTTOM = "readerMarginBottom"
    const val KEY_MARGIN_LEFT = "readerMarginLeft"
    const val KEY_TWO_COLUMN = "readerTwoColumn"
    const val KEY_COLUMN_GAP = "readerColumnGap"
    const val KEY_DISABLE_AUTHOR_CSS = "readerDisableAuthorCss"
    const val KEY_PAGE_TRANSITION = "readerPageTransition"
    const val KEY_FONT_SCOPED_TO_THEME = "readerFontScopedToTheme"

    /** Every key [encode] writes; the store reads exactly these. */
    val KEYS: Set<String> = setOf(
        KEY_FONT_FAMILY,
        KEY_FONT_SIZE,
        KEY_LETTER_SPACING,
        KEY_LINE_HEIGHT,
        KEY_PARAGRAPH_SPACING,
        KEY_TEXT_INDENT,
        KEY_ALIGNMENT,
        KEY_MARGIN_TOP,
        KEY_MARGIN_RIGHT,
        KEY_MARGIN_BOTTOM,
        KEY_MARGIN_LEFT,
        KEY_TWO_COLUMN,
        KEY_COLUMN_GAP,
        KEY_DISABLE_AUTHOR_CSS,
        KEY_PAGE_TRANSITION,
        KEY_FONT_SCOPED_TO_THEME,
    )

    /** Build settings from a store's contents; a missing key keeps its default. */
    fun decode(map: Map<String, String?>): ReaderSettings {
        val defaults = ReaderSettings()
        return ReaderSettings(
            fontFamily = map[KEY_FONT_FAMILY]?.takeIf { it.isNotBlank() },
            fontSize = floatOf(map[KEY_FONT_SIZE], defaults.fontSize),
            letterSpacing = floatOf(map[KEY_LETTER_SPACING], defaults.letterSpacing),
            lineHeight = floatOf(map[KEY_LINE_HEIGHT], defaults.lineHeight),
            paragraphSpacing = floatOf(map[KEY_PARAGRAPH_SPACING], defaults.paragraphSpacing),
            textIndent = boolOf(map[KEY_TEXT_INDENT], defaults.textIndent),
            alignment = alignmentOf(map[KEY_ALIGNMENT], defaults.alignment),
            marginTop = floatOf(map[KEY_MARGIN_TOP], defaults.marginTop),
            marginRight = floatOf(map[KEY_MARGIN_RIGHT], defaults.marginRight),
            marginBottom = floatOf(map[KEY_MARGIN_BOTTOM], defaults.marginBottom),
            marginLeft = floatOf(map[KEY_MARGIN_LEFT], defaults.marginLeft),
            twoColumn = boolOf(map[KEY_TWO_COLUMN], defaults.twoColumn),
            columnGap = floatOf(map[KEY_COLUMN_GAP], defaults.columnGap),
            disableAuthorCss = boolOf(map[KEY_DISABLE_AUTHOR_CSS], defaults.disableAuthorCss),
            pageTransition = transitionOf(map[KEY_PAGE_TRANSITION], defaults.pageTransition),
            fontScopedToTheme = boolOf(map[KEY_FONT_SCOPED_TO_THEME], defaults.fontScopedToTheme),
        )
    }

    /** Flatten settings for the store. */
    fun encode(settings: ReaderSettings): Map<String, String> = mapOf(
        KEY_FONT_FAMILY to settings.fontFamily.orEmpty(),
        KEY_FONT_SIZE to settings.fontSize.toString(),
        KEY_LETTER_SPACING to settings.letterSpacing.toString(),
        KEY_LINE_HEIGHT to settings.lineHeight.toString(),
        KEY_PARAGRAPH_SPACING to settings.paragraphSpacing.toString(),
        KEY_TEXT_INDENT to settings.textIndent.toString(),
        KEY_ALIGNMENT to settings.alignment.desktopConfigValue,
        KEY_MARGIN_TOP to settings.marginTop.toString(),
        KEY_MARGIN_RIGHT to settings.marginRight.toString(),
        KEY_MARGIN_BOTTOM to settings.marginBottom.toString(),
        KEY_MARGIN_LEFT to settings.marginLeft.toString(),
        KEY_TWO_COLUMN to settings.twoColumn.toString(),
        KEY_COLUMN_GAP to settings.columnGap.toString(),
        KEY_DISABLE_AUTHOR_CSS to settings.disableAuthorCss.toString(),
        KEY_PAGE_TRANSITION to settings.pageTransition.desktopValue,
        KEY_FONT_SCOPED_TO_THEME to settings.fontScopedToTheme.toString(),
    )

    private fun floatOf(raw: String?, default: Float): Float =
        raw?.toFloatOrNull()?.takeIf { it.isFinite() } ?: default

    private fun boolOf(raw: String?, default: Boolean): Boolean = when {
        raw == null -> default
        raw.equals("true", ignoreCase = true) || raw == "1" -> true
        raw.equals("false", ignoreCase = true) || raw == "0" -> false
        else -> default
    }

    private fun transitionOf(raw: String?, default: PageTransition): PageTransition {
        if (raw.isNullOrBlank()) return default
        return PageTransition.fromDesktop(raw)
    }

    private fun alignmentOf(raw: String?, default: TextAlignMode): TextAlignMode {
        if (raw.isNullOrBlank()) return default
        // Accept both the desktop value ("Center") and the lower-case form.
        return TextAlignMode.fromDesktop(raw)
    }
}
