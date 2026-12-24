package com.koodoreader.reader.epubhost

import kotlin.math.roundToInt

import androidx.compose.ui.graphics.luminance
import com.koodoreader.core.designsystem.ThemeKind
import com.koodoreader.core.designsystem.ThemeSpec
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
        /**
         * A reader-chosen page colour (the control center's swatches). It must
         * override the preset here too: the Compose chrome around the page
         * already honours it, and a page that ignores it shows the bright
         * preset inside a dark frame.
         */
        customBackgroundArgb: Int? = null,
    ): Snapshot {
        val preset = kind.builtInPreset()
        val colors = pageColors(preset, customBackgroundArgb)
        val dark = colors.dark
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
            bg = colors.background,
            fg = colors.foreground,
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
        /** See the features overload. */
        customBackgroundArgb: Int? = null,
    ): Snapshot {
        val preset = kind.builtInPreset()
        val colors = pageColors(preset, customBackgroundArgb)
        val dark = colors.dark && !isFixedLayout
        val font = settings.fontFamily?.lowercase().orEmpty()
        val defaultFont = when {
            font in setOf("sans-serif", "serif", "monospace") -> font
            !foliateFontFamily.isNullOrBlank() -> foliateFontFamily
            else -> "serif"
        }
        // The reader's own CSS: the generated rules first, then whatever the
        // reader typed, so their rules win. The generated rules must see the
        // SAME page colours the theme layer uses (custom background included):
        // otherwise their `html { background: <preset> !important }` wins over
        // the theme CSS and the page keeps the old preset inside the new frame.
        val effectivePreset = preset.copy(
            // The kind drives `color-scheme` in the generated CSS, so a dark
            // custom page must present as NIGHT there too.
            kind = if (colors.dark) ThemeKind.NIGHT else preset.kind,
            backgroundColor = colors.background,
            foregroundColor = colors.foreground,
        )
        val userCss = listOf(
            com.koodoreader.core.designsystem.StylePipeline().userCss(settings, effectivePreset, includeHtmlPadding = false),
            extraUserStylesheet.trim(),
        ).filter { it.isNotEmpty() }.joinToString("\n")

        // CSS px inside WebView == dp; do NOT multiply by display density.
        // Paginator margin-* attributes take these four values independently.
        val marginTop = settings.marginTop.roundToInt()
        val marginRight = settings.marginRight.roundToInt()
        val marginBottom = settings.marginBottom.roundToInt()
        val marginLeft = settings.marginLeft.roundToInt()

        return Snapshot(
            bg = colors.background,
            fg = colors.foreground,
            // CSS px inside WebView == dp (never multiply by display density):
            // readest-style multiplies defaultFontSize by 1.25 on mobile and
            // applies it to BOTH html and body. Multiplying by density here left
            // html root at 3x body font size while StylePipeline pinned body to
            // settings.fontSize, so every rem ladder rule (font[size="6"] = 1.4rem)
            // rendered ~3x too large (giant chapter titles).
            defaultFontSize = (settings.fontSize / 1.25).toDouble(),
            lineHeight = settings.lineHeight.toDouble(),
            // The one-margin field keeps the desktop's shape for the callers
            // that only know about one margin; the four below are what the
            // track actually applies.
            marginPx = marginLeft.coerceAtLeast(0),
            marginTopPx = marginTop,
            marginRightPx = marginRight,
            marginBottomPx = marginBottom,
            marginLeftPx = marginLeft,
            columnGapPx = settings.columnGap.toDouble(),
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
            letterSpacingPx = settings.letterSpacing.toDouble(),
        )
    }

    /** A page colour pair plus whether the page is dark. */
    private data class PageColors(val background: String, val foreground: String, val dark: Boolean)

    /**
     * The page colours actually rendered.
     *
     * A reader-chosen custom background (the control center's swatches) wins
     * over the preset, and the ink is picked for contrast. Every track must
     * agree: the Compose chrome already used the custom colour, so a page that
     * ignored it showed the bright preset inside a dark frame.
     */
    private fun pageColors(preset: ThemeSpec, customBackgroundArgb: Int?): PageColors {
        if (customBackgroundArgb == null) {
            return PageColors(
                background = preset.backgroundColor,
                foreground = preset.foregroundColor,
                dark = preset.kind == ThemeKind.NIGHT,
            )
        }
        val background = androidx.compose.ui.graphics.Color(customBackgroundArgb)
        val dark = background.luminance() < 0.5f
        return PageColors(
            background = cssHex(customBackgroundArgb),
            foreground = cssHex(if (dark) 0xFFE3E2E6.toInt() else 0xFF1A1C1E.toInt()),
            dark = dark,
        )
    }

    private fun cssHex(argb: Int): String = "#%06X".format(argb and 0xFFFFFF)
}

