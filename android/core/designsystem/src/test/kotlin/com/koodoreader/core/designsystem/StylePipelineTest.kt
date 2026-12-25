package com.koodoreader.core.designsystem

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The reader's stylesheet pipeline.
 *
 * The cases mirror the "排版引擎" module of
 * `docs/Reeden对齐验收执行清单.xlsx`: the two-step pipeline, the
 * fixed-layout guard, the alignment, the negative margins, the indentation
 * and the author-CSS switch.
 */
class StylePipelineTest {

    private val pipeline = StylePipeline()

    // ---- step 1: transformStylesheet ------------------------------------

    @Test
    fun `a relative resource path is rewritten against the base`() {
        val css = "body { background: url(images/paper.png); }"
        val out = pipeline.transformStylesheet(css, resBase = "OEBPS/images")
        assertTrue(out.contains("url(OEBPS/images/images/paper.png)"), out)
    }

    @Test
    fun `a relative path with a leading dot-slash is rewritten`() {
        val css = "p { background: url('./x.png'); }"
        val out = pipeline.transformStylesheet(css, resBase = "OEBPS/")
        assertTrue(out.contains("OEBPS/x.png"), out)
    }

    @Test
    fun `an absolute path and a data uri are left alone`() {
        val css = "p { background: url(/abs/x.png); }" +
            " div { background: url(data:image/png;base64,AAA); }" +
            " a { background: url(https://example.com/x.png); }"
        val out = pipeline.transformStylesheet(css, resBase = "OEBPS/")
        assertTrue(out.contains("url(/abs/x.png)"), out)
        assertTrue(out.contains("url(data:image/png;base64,AAA)"), out)
        assertTrue(out.contains("url(https://example.com/x.png)"), out)
    }

    @Test
    fun `the book's own font faces are replaced by the reader's`() {
        val css = "@font-face { font-family: 'Book'; src: url(fonts/book.ttf); } p { color: red; }"
        val out = pipeline.transformStylesheet(
            css = css,
            resBase = "OEBPS/",
            fontFaces = "@font-face{font-family:'koodo-1';src:url('file:///fonts/x.ttf');}",
        )
        // The book's rule cannot resolve (its font is not served), so it goes.
        assertFalse(out.contains("fonts/book.ttf"), out)
        // The reader's rule is appended.
        assertTrue(out.contains("koodo-1"), out)
        // The author's other rules survive: only @font-face is replaced.
        assertTrue(out.contains("p { color: red; }"), out)
    }

    // ---- step 2: applyUserStyles ----------------------------------------

    @Test
    fun `a fixed-layout book keeps its stylesheet untouched`() {
        val css = "body { background: white; font-size: 40px; }"
        val out = pipeline.applyUserStyles(css, ReaderSettings(fontSize = 20f), isFixedLayout = true)
        assertEquals(css, out)
    }

    @Test
    fun `a fixed-layout book is not themed either`() {
        val css = "body { background: white; }"
        val out = pipeline.applyUserStyles(
            css,
            ReaderSettings(),
            isFixedLayout = true,
            theme = ThemeSpec.NIGHT_PRESET,
        )
        // The night theme must not reach a fixed-layout book.
        assertFalse(out.contains("color-scheme"), out)
        assertEquals(css, out)
    }

    @Test
    fun `a reflowable book gets the reader's typography`() {
        val out = pipeline.applyUserStyles("", ReaderSettings(fontSize = 20f), isFixedLayout = false)
        assertTrue(out.contains("font-size:20px"), out)
    }

    @Test
    fun `the alignment reaches the stylesheet`() {
        for ((mode, css) in mapOf(
            TextAlignMode.LEFT to "text-align:left",
            TextAlignMode.RIGHT to "text-align:right",
            TextAlignMode.CENTER to "text-align:center",
            TextAlignMode.JUSTIFY to "text-align:justify",
        )) {
            val out = pipeline.applyUserStyles("", ReaderSettings(alignment = mode), false)
            assertTrue(out.contains(css), "mode=$mode css=$css out=$out")
        }
    }

    @Test
    fun `a justified chinese column stretches between characters`() {
        val out = pipeline.applyUserStyles(
            "",
            ReaderSettings(alignment = TextAlignMode.JUSTIFY),
            isFixedLayout = false,
        )
        // Chinese has no word gaps, so the slack goes between characters.
        assertTrue(out.contains("text-justify:inter-character"), out)
    }

    @Test
    fun `a left-aligned column does not justify`() {
        val out = pipeline.applyUserStyles(
            "",
            ReaderSettings(alignment = TextAlignMode.LEFT),
            isFixedLayout = false,
        )
        assertFalse(out.contains("text-justify"), out)
    }

    @Test
    fun `negative margins are emitted as-is`() {
        val settings = ReaderSettings(
            marginTop = -20f,
            marginRight = -20f,
            marginBottom = -20f,
            marginLeft = -20f,
        )
        val out = pipeline.applyUserStyles("", settings, isFixedLayout = false)
        // A negative margin is what makes an edge-to-edge page; it must not be
        // clamped away.
        assertTrue(out.contains("padding:-20px -20px -20px -20px"), out)
        assertTrue(settings.hasNegativeMargin)
    }

    @Test
    fun `the four margins are independent`() {
        val settings = ReaderSettings(
            marginTop = 10f,
            marginRight = 20f,
            marginBottom = 30f,
            marginLeft = 40f,
        )
        val out = pipeline.applyUserStyles("", settings, isFixedLayout = false)
        assertTrue(out.contains("padding:10px 20px 30px 40px"), out)
    }

    @Test
    fun `the first line is indented by two characters`() {
        val out = pipeline.applyUserStyles("", ReaderSettings(textIndent = true), false)
        assertTrue(out.contains("text-indent:2em"), out)
    }

    @Test
    fun `the indent can be turned off`() {
        val out = pipeline.applyUserStyles("", ReaderSettings(textIndent = false), false)
        assertTrue(out.contains("text-indent:0"), out)
        assertFalse(out.contains("text-indent:2em"), out)
    }

    @Test
    fun `two columns carry the reader's gap`() {
        val out = pipeline.applyUserStyles(
            "",
            ReaderSettings(twoColumn = true, columnGap = 24f),
            isFixedLayout = false,
        )
        assertTrue(out.contains("column-count:2"), out)
        assertTrue(out.contains("column-gap:24px"), out)
    }

    @Test
    fun `pixel lengths are never suffixed with px twice`() {
        val settings = ReaderSettings(
            paragraphSpacing = 12f,
            twoColumn = true,
            columnGap = 24f,
        )
        val out = pipeline.userCss(settings)
        assertFalse(out.contains("pxpx"), out)
        assertTrue(out.contains("margin-bottom:12px !important;"), out)
        assertTrue(out.contains("column-gap:24px !important;"), out)
    }

    @Test
    fun `font family is quoted and escaped as a css string`() {
        val settings = ReaderSettings(
            fontFamily = "My \"Bold\" \\ Font; color:red",
            disableAuthorCss = true,
        )
        val out = pipeline.userCss(settings)
        assertTrue(
            out.contains("font-family:\"My \\\"Bold\\\" \\\\ Font; color:red\" !important;"),
            out,
        )
        // Without disableAuthorCss the reader font is not forced (unchanged rule).
        val authorKept = pipeline.userCss(settings.copy(disableAuthorCss = false))
        assertFalse(authorKept.contains("font-family:"), authorKept)
    }

    @Test
    fun `a single column page gets no column rule`() {
        val out = pipeline.applyUserStyles("", ReaderSettings(twoColumn = false), false)
        assertFalse(out.contains("column-count"), out)
    }

    // ---- author CSS (D-LAY-03) -------------------------------------------

    @Test
    fun `the author's stylesheet is dropped when the reader asked for plain text`() {
        val authorCss = "p { font-size: 12px !important; background: black; }"
        val out = pipeline.applyUserStyles(
            authorCss,
            ReaderSettings(disableAuthorCss = true, fontSize = 20f),
            isFixedLayout = false,
        )
        // Nothing of the author survives…
        assertFalse(out.contains("12px"), out)
        assertFalse(out.contains("background: black"), out)
        // …and the reader's typography is the whole stylesheet.
        assertTrue(out.contains("font-size:20px"), out)
    }

    @Test
    fun `the author's stylesheet is kept by default`() {
        val authorCss = "p { font-size: 12px; }"
        val out = pipeline.applyUserStyles(authorCss, ReaderSettings(), isFixedLayout = false)
        assertTrue(out.contains("font-size: 12px"), out)
    }

    @Test
    fun `style elements and stylesheet links are removed from the html`() {
        val html = """
            <html><head>
            <style>p { color: red; }</style>
            <link rel="stylesheet" href="book.css"/>
            <link rel="preload" href="x.js"/>
            </head><body><p style="font-size: 9px">正文</p></body></html>
        """.trimIndent()
        val out = pipeline.stripAuthorHtml(html)

        assertFalse(out.contains("<style"), out)
        assertFalse(out.contains("book.css"), out)
        // The inline style attribute goes too: it is just as author-controlled.
        assertFalse(out.contains("font-size: 9px"), out)
        // A link that is not a stylesheet survives.
        assertTrue(out.contains("x.js"), out)
        // The structure survives: the typography needs something to apply to.
        assertTrue(out.contains("正文"), out)
    }

    @Test
    fun `stripping html leaves a clean document`() {
        val html = "<html><body><h1>标题</h1><p>正文</p></body></html>"
        assertEquals(html, pipeline.stripAuthorHtml(html))
    }
}
