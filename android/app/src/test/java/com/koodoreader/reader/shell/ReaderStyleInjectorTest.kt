package com.koodoreader.reader.shell

import com.koodoreader.core.designsystem.ReaderSettings
import com.koodoreader.core.designsystem.TextAlignMode
import com.koodoreader.core.designsystem.ThemeSpec
import com.koodoreader.engine.layout.TextAlign
import com.koodoreader.engine.layout.css.CssParser
import com.koodoreader.engine.layout.page.Viewport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private fun TextAlign.toTextAlignMode(): TextAlignMode = when (this) {
    TextAlign.LEFT -> TextAlignMode.LEFT
    TextAlign.RIGHT -> TextAlignMode.RIGHT
    TextAlign.CENTER -> TextAlignMode.CENTER
    TextAlign.JUSTIFY, TextAlign.DEFAULT -> TextAlignMode.JUSTIFY
}

class ReaderStyleInjectorTest {

    private val injector = ReaderStyleInjector()
    private val density = 2f

    private fun settings(
        fontSize: Float = 18f,
        lineHeight: Float = 1.7f,
        marginTop: Float = 12f,
        marginRight: Float = 16f,
        marginBottom: Float = 20f,
        marginLeft: Float = 24f,
        paragraphSpacing: Float = 8f,
        columnGap: Float = 16f,
        alignment: TextAlignMode = TextAlignMode.JUSTIFY,
        twoColumn: Boolean = false,
    ) = ReaderSettings(
        fontSize = fontSize,
        lineHeight = lineHeight,
        marginTop = marginTop,
        marginRight = marginRight,
        marginBottom = marginBottom,
        marginLeft = marginLeft,
        paragraphSpacing = paragraphSpacing,
        columnGap = columnGap,
        alignment = alignment,
        twoColumn = twoColumn,
    )

    @Test
    fun `four margins match between paginator options and css`() {
        val s = settings()
        val viewport = Viewport(800, 1200, density)

        val options = injector.paginatorOptions(s, viewport)
        val css = injector.css(s, theme = null, isFixedLayout = false)
        val html = css.rules("html").firstOrNull() ?: error("missing html rule")
        val padding = html["padding"] ?: error("missing padding")
        val parts = padding.split("\\s+".toRegex()).map { it.cssPxToFloat() }

        assertEquals(4, parts.size)
        // CSS carries dp values; the native engine carries physical pixels.
        // The same physical margin means: CSS(dp) * density == options(px).
        assertEquals(options.marginTopPx, parts[0] * density)
        assertEquals(options.marginRightPx, parts[1] * density)
        assertEquals(options.marginBottomPx, parts[2] * density)
        assertEquals(options.marginLeftPx, parts[3] * density)
    }

    @Test
    fun `font size and line height match between options and css`() {
        val s = settings(fontSize = 20f, lineHeight = 1.9f)
        val viewport = Viewport(400, 700, density)

        val options = injector.paginatorOptions(s, viewport)
        val css = injector.css(s, theme = null, isFixedLayout = false)
        val body = css.mergedRules("body")

        assertEquals(options.fontSizePx, body["font-size"]?.cssPxToFloat())
        assertEquals(options.lineHeightMultiple, body["line-height"]?.toFloat())
    }

    @Test
    fun `text align maps consistently`() {
        listOf(
            TextAlignMode.LEFT to "left",
            TextAlignMode.RIGHT to "right",
            TextAlignMode.CENTER to "center",
            TextAlignMode.JUSTIFY to "justify",
        ).forEach { (mode, cssValue) ->
            val s = settings(alignment = mode)
            val options = injector.paginatorOptions(s, Viewport(400, 700, density))
            val css = injector.css(s, theme = null, isFixedLayout = false)
            val body = css.mergedRules("body")

            assertEquals(cssValue, body["text-align"]) {
                "alignment $mode should map to $cssValue"
            }
            assertEquals(mode, options.textAlign.toTextAlignMode())
        }
    }

    @Test
    fun `two column mode is reflected in both options and css`() {
        val s = settings(twoColumn = true, columnGap = 12f)
        val viewport = Viewport(1200, 800, density)

        val options = injector.paginatorOptions(s, viewport)
        val css = injector.css(s, theme = null, isFixedLayout = false)
        val body = css.mergedRules("body")

        assertEquals(2, options.columnsPerPage)
        assertEquals("2", body["column-count"])
        assertEquals(options.columnGapPx, body["column-gap"]?.cssPxToFloat()?.times(density))
    }

    @Test
    fun `fixed layout suppresses user css`() {
        val s = settings()
        val css = injector.css(s, theme = ThemeSpec(), isFixedLayout = true)
        assertEquals("", css)
    }

    @Test
    fun `theme colors appear in css when provided`() {
        val s = settings()
        val theme = ThemeSpec(
            kind = com.koodoreader.core.designsystem.ThemeKind.NIGHT,
            backgroundColor = "#000000",
            foregroundColor = "#ffffff",
        )
        val css = injector.css(s, theme = theme, isFixedLayout = false)
        val html = css.mergedRules("html")

        assertEquals("dark", html["color-scheme"])
        assertEquals("#000000", html["background"])
        assertEquals("#ffffff", html["color"])
    }

    // ── helpers ─────────────────────────────────────────────────────────────

    private fun String.rules(selector: String): List<Map<String, String>> =
        CssParser.parse(this)
            .filter { it.selector == selector }
            .map { rule ->
                rule.declarations.mapValues { (_, v) ->
                    v.replace("!important", "").trim()
                }
            }

    /** Merge all declarations for a selector so later rules override earlier ones. */
    private fun String.mergedRules(selector: String): Map<String, String> =
        rules(selector).fold(emptyMap()) { acc, map -> acc + map }

    /** Strip `px`/`!important` and parse to float. */
    private fun String.cssPxToFloat(): Float =
        this.replace("!important", "")
            .replace("px", "")
            .trim()
            .toFloat()
}
