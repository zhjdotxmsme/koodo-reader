package com.koodoreader.reader.shell

import com.koodoreader.core.designsystem.ReaderSettings
import com.koodoreader.core.designsystem.TextAlignMode

/**
 * The bridge between the reader's old feature state and [ReaderSettings].
 *
 * ## Why this exists
 *
 * The typography used to be spread over three objects — the feature state
 * (size, line height, tracking, columns), the chrome state (indent, page
 * margin) and the appearance config (theme, font) — and the two render tracks
 * each assembled their own subset of it. That is how the column gap, the
 * four independent margins, the alignment choice and the author-CSS switch
 * ended up with nowhere to live.
 *
 * [ReaderSettings] is now the one object both tracks read. The old state
 * objects still exist — they carry the desktop-compatible configuration, the
 * non-typography features (bionic reading, ruler, brightness) and the backup
 * wire format — so they are not removed; they are **translated**.
 *
 * ## The translation is one-way on purpose
 *
 * [toSettings] reads the old state and produces the settings. Nothing writes
 * back: the old state's fields are the desktop's wire format, and a value
 * that does not exist there (a negative right margin, the author-CSS switch)
 * has nowhere to go. Settings that the old state cannot express therefore
 * live only in [ReaderSettings], and the store holds them.
 */
object ReaderSettingsAdapter {

    /**
     * The typography described by the reader's current state.
     *
     * @param features the reader's feature state (size, spacing, columns, font).
     * @param firstLineIndent whether the first line of a paragraph is indented
     *   — it lives in the chrome state, because it is a reading preference
     *   rather than a typography token.
     * @param stored the settings that the old state cannot express (the four
     *   margins, the alignment, the column gap, the author-CSS switch); the
     *   values the old state does carry are taken from [features], so the
     *   old state stays authoritative for them.
     */
    fun toSettings(
        features: ReaderFeatureState,
        firstLineIndent: Boolean,
        stored: ReaderSettings = ReaderSettings(),
    ): ReaderSettings {
        val margin = ReaderFeatureCodec.clampedMargin(features)
        return ReaderSettings(
            fontFamily = features.fontKey.ifBlank { null },
            fontSize = ReaderFeatureCodec.fontSizePx(features),
            letterSpacing = ReaderFeatureCodec.clampedLetterSpacing(features),
            lineHeight = ReaderFeatureCodec.clampedLineHeight(features),
            paragraphSpacing = ReaderFeatureCodec.clampedParagraphSpacing(features),
            textIndent = firstLineIndent,
            // The old state has no alignment: the desktop default (justify) is
            // what the reader already gets, and the stored settings may
            // override it.
            alignment = stored.alignment,
            // The old state has ONE margin for all four sides. It fills the
            // stored four margins when they are still at their default, and
            // is ignored once the reader has set them individually.
            // Legacy negative margins in stored prefs are clamped non-negative
            // so page header/footer and chrome never overlap page text.
            marginTop = (stored.marginTop.takeIf { it != DEFAULT_MARGIN } ?: margin).coerceIn(0f, 48f),
            marginRight = (stored.marginRight.takeIf { it != DEFAULT_MARGIN } ?: margin).coerceIn(0f, 48f),
            marginBottom = (stored.marginBottom.takeIf { it != DEFAULT_MARGIN } ?: margin).coerceIn(0f, 48f),
            marginLeft = (stored.marginLeft.takeIf { it != DEFAULT_MARGIN } ?: margin).coerceIn(0f, 48f),
            // The column count is the old state's desktop-compatible value,
            // but the reader can also switch two columns on from the new
            // settings panel — so the stored value wins when it differs
            // from the default.
            twoColumn = if (stored.twoColumn != DEFAULT_TWO_COLUMN) {
                stored.twoColumn
            } else {
                ReaderFeatureCodec.clampedColumns(features) > 1
            },
            columnGap = stored.columnGap,
            disableAuthorCss = stored.disableAuthorCss,
            // The turn animation is one of the settings the old state cannot
            // express, so it comes from the stored half.
            pageTransition = stored.pageTransition,
            fontScopedToTheme = stored.fontScopedToTheme,
        )
    }

    /**
     * The typography for the WebView track.
     *
     * The same settings, with the values the track expresses in CSS units.
     */
    fun toCssSettings(settings: ReaderSettings): ReaderSettings = settings

    /**
     * The alignment as the layout engine's enum.
     *
     * The engine lives in `:engine:layout`, which depends on `:core:designsystem`
     * — so the mapping is written here, in the app layer, where both are
     * visible.
     */
    fun toLayoutAlign(settings: ReaderSettings): com.koodoreader.engine.layout.TextAlign =
        when (settings.alignment) {
            TextAlignMode.LEFT -> com.koodoreader.engine.layout.TextAlign.LEFT
            TextAlignMode.RIGHT -> com.koodoreader.engine.layout.TextAlign.RIGHT
            TextAlignMode.CENTER -> com.koodoreader.engine.layout.TextAlign.CENTER
            TextAlignMode.JUSTIFY -> com.koodoreader.engine.layout.TextAlign.JUSTIFY
        }

    /** The margin the old state uses as its single value. */
    private const val DEFAULT_MARGIN = 0f

    /** The two-column default: off, like the old state. */
    private const val DEFAULT_TWO_COLUMN = false
}
