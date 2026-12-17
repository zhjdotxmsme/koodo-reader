package com.koodoreader.reader.epubhost

import com.koodoreader.core.designsystem.ThemeKind
import com.koodoreader.reader.shell.ReaderFeatureCodec
import com.koodoreader.reader.shell.ReaderFeatureState
import com.koodoreader.reader.shell.ReaderPerformancePolicy
import com.koodoreader.reader.shell.ReaderSpreadPolicy
import com.koodoreader.reader.shell.builtInPreset

object ReadestViewSettings {

    data class Snapshot(
        val bg: String,
        val fg: String,
        val defaultFontSize: Double,
        val lineHeight: Double,
        val marginPx: Int,
        val maxColumnCount: Int,
        val scrolled: Boolean,
        val overrideColor: Boolean,
        val isDarkMode: Boolean,
        val colorScheme: String,
        val defaultFont: String,
        val userStylesheet: String = "",
        val textRulesJson: String = "",
        val maxInlineSizePx: Int = 720,
        val letterSpacingPx: Double = 0.0,
        /**
         * The four page margins, in **CSS px**.
         *
         * The old `marginPx` is one value for all four sides, which is the
         * desktop's shape. The reader can now set each side, so the four are
         * carried separately and `marginPx` is kept for the callers that
         * only know about one margin.
         */
        val marginTopPx: Int = 0,
        val marginRightPx: Int = 0,
        val marginBottomPx: Int = 0,
        val marginLeftPx: Int = 0,
        /** The gap between two columns, in CSS px. */
        val columnGapPx: Double = 0.0,
        /** The CSS `text-align` value the reader chose. */
        val textAlign: String = "justify",
        /** Whether the book's own styling is ignored. */
        val disableAuthorCss: Boolean = false,
        /**
         * The page-turn animation, as a desktop-compatible value.
         *
         * The native track draws the turn itself; the WebView track passes this
         * through to foliate's `turn-style` attribute so both tracks honour the
         * same setting. See `engine.mjs` for the mapping.
         */
        val pageTransition: String = "none",
    )

    fun from(
        kind: ThemeKind,
        features: ReaderFeatureState,
        foliateFontFamily: String? = null,
        extraUserStylesheet: String = "",
        horizontalMarginPx: Int? = null,
        firstLineIndent: Boolean = false,
        density: Float = 1f,
    ): Snapshot {
        val preset = kind.builtInPreset()
        val dark = kind == ThemeKind.NIGHT
        val fontSizePx = ReaderFeatureCodec.fontSizePx(features).toDouble()
        val font = features.fontKey.lowercase()
        val defaultFont = when {
            font in setOf("sans-serif", "serif", "monospace") -> font
            !foliateFontFamily.isNullOrBlank() -> foliateFontFamily
            else -> "serif"
        }
        val userCss = listOf(
            ReaderFeatureCodec.userStylesheet(features, firstLineIndent, density),
            extraUserStylesheet.trim(),
        ).filter { it.isNotEmpty() }.joinToString("\n")
        return Snapshot(
            bg = preset.backgroundColor,
            fg = preset.foregroundColor,
            defaultFontSize = fontSizePx / 1.25,
            lineHeight = ReaderFeatureCodec.clampedLineHeight(features).toDouble(),
            marginPx = horizontalMarginPx
                ?: ReaderFeatureCodec.clampedMargin(features).toInt().coerceAtLeast(0),
            maxColumnCount = ReaderSpreadPolicy.foliateMaxColumnCount(features),
            maxInlineSizePx = ReaderPerformancePolicy.foliateMaxInlineSizePx(features),
            scrolled = ReaderSpreadPolicy.foliateScrolled(features),
            overrideColor = true,
            isDarkMode = dark,
            colorScheme = if (dark) "dark" else "light",
            defaultFont = defaultFont,
            userStylesheet = userCss,
            textRulesJson = features.textRulesJson,
            // Tracking in CSS px for the foliate column quantiser: a cell is
            // the body font size plus this value (see paginator.js
            // quantizeColumnMetrics). Signed, so the foliate side can quantise
            // tight tracking the same way the native engine does.
            letterSpacingPx = ReaderFeatureCodec.letterSpacingCssPx(features).toDouble(),
        )
    }

    /**
     * The WebView track's settings, built from [ReaderSettings].
     *
     * The WebView track lays the book out in a real browser, so the same
     * intent the native engine expresses in pixels has to be expressed here
     * as CSS. Keeping the two in one object is what stops the tracks from
     * showing the same book with different line breaks.
     *
     * @param kind the reader's theme.
     * @param settings the reader's typography.
     * @param foliateFontFamily the CSS family of the reader's font, when it
     *   is not a generic one.
     * @param extraUserStylesheet the reader's own CSS, appended after the
     *   generated rules.
     * @param density display density — the settings are in dp and CSS px are
     *   dp inside a WebView, so the conversion happens once.
     * @param isFixedLayout true for a pre-paginated book: the theme is not
     *   applied to it (see the Foliate host).
     */
    fun from(
        kind: ThemeKind,
        settings: com.koodoreader.core.designsystem.ReaderSettings,
        foliateFontFamily: String? = null,
        extraUserStylesheet: String = "",
        density: Float = 1f,
        isFixedLayout: Boolean = false,
        /**
         * Whether the book flows continuously instead of turning page by page.
         *
         * It is not part of [com.koodoreader.core.designsystem.ReaderSettings]
         * because it is a *flow*, not typography — but it reaches the track
         * through the same payload, so it travels with it.
         */
        scrolled: Boolean = false,
        /**
         * Whether the page shows two pages side by side.
         *
         * A double-page spread is never scrolled — it is a paginated layout
         * with two columns — so it overrides [scrolled].
         */
        doublePage: Boolean = false,
    ): Snapshot {
        val preset = kind.builtInPreset()
        val dark = kind == ThemeKind.NIGHT && !isFixedLayout
        val font = settings.fontFamily?.lowercase().orEmpty()
        val defaultFont = when {
            font in setOf("sans-serif", "serif", "monospace") -> font
            !foliateFontFamily.isNullOrBlank() -> foliateFontFamily
            else -> "serif"
        }
        // The reader's own CSS: the generated rules first, then whatever the
        // reader typed, so their rules win.
        val userCss = listOf(
            com.koodoreader.core.designsystem.StylePipeline().userCss(settings, preset),
            extraUserStylesheet.trim(),
        ).filter { it.isNotEmpty() }.joinToString("\n")

        // A negative margin is what makes an edge-to-edge page, so the value
        // is carried as it is — the old code clamped it to 0, which is exactly
        // what made an immersive page impossible.
        val marginTop = (settings.marginTop * density).toInt()
        val marginRight = (settings.marginRight * density).toInt()
        val marginBottom = (settings.marginBottom * density).toInt()
        val marginLeft = (settings.marginLeft * density).toInt()

        return Snapshot(
            bg = preset.backgroundColor,
            fg = preset.foregroundColor,
            defaultFontSize = (settings.fontSize * density / 1.25),
            lineHeight = settings.lineHeight.toDouble(),
            // The one-margin field keeps the desktop's shape for the callers
            // that only know about one margin; the four below are what the
            // track actually applies.
            marginPx = marginLeft.coerceAtLeast(0),
            marginTopPx = marginTop,
            marginRightPx = marginRight,
            marginBottomPx = marginBottom,
            marginLeftPx = marginLeft,
            columnGapPx = (settings.columnGap * density).toDouble(),
            textAlign = when (settings.alignment) {
                com.koodoreader.core.designsystem.TextAlignMode.LEFT -> "left"
                com.koodoreader.core.designsystem.TextAlignMode.RIGHT -> "right"
                com.koodoreader.core.designsystem.TextAlignMode.CENTER -> "center"
                com.koodoreader.core.designsystem.TextAlignMode.JUSTIFY -> "justify"
            },
            disableAuthorCss = settings.disableAuthorCss,
            pageTransition = settings.pageTransition.desktopValue,
            maxColumnCount = when {
                doublePage -> 2
                settings.twoColumn -> 2
                else -> 1
            },
            maxInlineSizePx = 720,
            // A double-page spread is paginated by definition.
            scrolled = if (doublePage) false else scrolled,
            overrideColor = !isFixedLayout,
            isDarkMode = dark,
            colorScheme = if (dark) "dark" else "light",
            defaultFont = defaultFont,
            userStylesheet = userCss,
            textRulesJson = "",
            letterSpacingPx = (settings.letterSpacing * density).toDouble(),
        )
    }
}
