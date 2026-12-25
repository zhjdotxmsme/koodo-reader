package com.koodoreader.core.designsystem

/**
 * The reader's stylesheet pipeline.
 *
 * ## Two steps, in this order
 *
 * 1. **[transformStylesheet]** — rewrite the book's own CSS so it works
 *    inside the reader: resource paths are resolved against the chapter's
 *    base, and the book's `@font-face` rules are replaced with the reader's
 *    font files. The author's intent is preserved.
 * 2. **[applyUserStyles]** — overlay what the reader wants: font, size,
 *    spacing, alignment, margins, columns. Here the reader's settings win.
 *
 * The order matters and cannot be swapped: a user's "font size 20" applied
 * before the book's own `p { font-size: 12px }` would be overwritten by the
 * book, which is the opposite of what a reader expects.
 *
 * ## Why this is a pure string pipeline
 *
 * Both steps are string transformations, so they live here — a JVM module with
 * no Android or WebView dependency — and are unit-tested without a browser.
 * The rendering tracks (native canvas and Foliate WebView) consume the result.
 *
 * ## Fixed layout
 *
 * A fixed-layout book (a comic, a picture book) is a set of images with the
 * author's own colours and geometry. Applying the reader's typography to it
 * would destroy the artwork, so [applyUserStyles] returns the stylesheet
 * unchanged for such a book — and the theme is not applied either (see the
 * Foliate host, which pins `color-scheme: light` for these books).
 */
class StylePipeline {

    /**
     * Step 1: make the book's own CSS usable inside the reader.
     *
     * @param css the chapter's stylesheet.
     * @param resBase the base the relative `url(…)` references resolve against
     *   (the chapter's directory inside the container, e.g. `OEBPS/images/`).
     * @param fontFaces the `@font-face` rules to inject, replacing the book's
     *   own ones. An imported font lives in the app's own storage, so the
     *   book's `src: url(fonts/x.ttf)` cannot resolve.
     * @param fontFamily the CSS family name that [fontFaces] registers.
     * @return the rewritten stylesheet.
     */
    fun transformStylesheet(
        css: String,
        resBase: String,
        fontFaces: String = "",
        fontFamily: String? = null,
    ): String {
        val withResources = rewriteUrls(css, resBase)
        val withFonts = if (fontFaces.isBlank()) {
            withResources
        } else {
            // The book's own @font-face rules are dropped: they point at files
            // inside the container, which the reader's font loader does not
            // serve. Keeping them would leave a rule that never matches.
            dropFontFaces(withResources) + "\n" + fontFaces
        }
        return withFonts
    }

    /**
     * Step 2: overlay the reader's typography.
     *
     * @param css the stylesheet from step 1.
     * @param cfg what the reader chose.
     * @param isFixedLayout true for a pre-paginated book — see the class doc.
     * @param theme the reader's colours, applied only for a reflowable book.
     * @return the stylesheet with the reader's settings applied.
     */
    fun applyUserStyles(
        css: String,
        cfg: ReaderSettings,
        isFixedLayout: Boolean,
        theme: ThemeSpec? = null,
    ): String {
        // A fixed-layout book keeps its author's presentation entirely.
        if (isFixedLayout) return css
        // The author's styles are stripped when the reader asked for plain text.
        // Both levels are handled: a stylesheet loses every rule, and chapter
        // HTML loses its <style>/<link>/inline-style carriers.
        val base = if (cfg.disableAuthorCss) stripAuthorCss(css) else css
        return base + "\n" + userCss(cfg, theme)
    }

    /**
     * Rewrite relative `url(…)` references against [resBase].
     *
     * Absolute references (a scheme, a leading `/`, a data URI) are left alone:
     * they already resolve, and rewriting a `data:` URI would corrupt it.
     */
    fun rewriteUrls(css: String, resBase: String): String {
        if (resBase.isBlank()) return css
        val base = resBase.trimEnd('/') + "/"
        return URL_PATTERN.replace(css) { match ->
            val whole = match.value
            val quote = match.groupValues[1]
            val target = match.groupValues[2].trim()
            when {
                // Already resolvable: a data URI, a fragment, a root-relative
                // path or a full URL. Rewriting any of these would break it.
                target.isEmpty() -> whole
                target.startsWith("data:") -> whole
                target.startsWith("#") -> whole
                target.startsWith("/") -> whole
                target.startsWith("//") -> whole
                target.contains("://") -> whole
                else -> {
                    val resolved = base + target.removePrefix("./")
                    "url(" + quote + resolved + quote + ")"
                }
            }
        }
    }

    /** Remove every `@font-face` rule from [css]. */
    fun dropFontFaces(css: String): String = FONT_FACE_PATTERN.replace(css, "")

    /**
     * Strip the author's styling from a chapter's **HTML**.
     *
     * A book whose own CSS is hostile — a fixed 12px size, a black page, a
     * centred column, `!important` on everything — cannot be made readable by
     * overriding it rule by rule: every reader setting would have to win a
     * specificity fight the author rigged. Stripping is the only honest
     * answer.
     *
     * Removed: `<style>` elements, `<link rel=stylesheet>` elements, and
     * inline `style` attributes (they are just as author-controlled).
     *
     * Kept: the document structure — headings, paragraphs, images, links —
     * because the reader's typography needs something to apply to.
     *
     * @param html the chapter's XHTML.
     * @return the HTML without the author's styling.
     */
    fun stripAuthorHtml(html: String): String {
        var out = html
        // <style>…</style> — the element AND its content.
        out = STYLE_ELEMENT.replace(out, "")
        // <link rel="stylesheet" …> — an empty element, with or without a slash.
        out = STYLESHEET_LINK.replace(out, "")
        // style="…" attributes, in either quote style.
        out = INLINE_STYLE_ATTRIBUTE.replace(out, "")
        return out
    }

    /**
     * Strip the author's styling from a stylesheet.
     *
     * A stylesheet carries no marker that says which rules are the reader's
     * own, so this removes everything; the caller then applies the reader's
     * typography, which becomes the whole stylesheet.
     */
    fun stripAuthorCss(css: String): String = ""

    /**
     * The reader's own CSS for [cfg].
     *
     * `!important` is deliberate: these are user-visible settings, and a
     * publisher's `p { margin: 0 }` must not silently win.
     */
    fun userCss(cfg: ReaderSettings, theme: ThemeSpec? = null, includeHtmlPadding: Boolean = true): String {
        val out = StringBuilder(1024)

        out.append("html{")
        // The theme's colours: only for a reflowable book (the caller skips a
        // fixed-layout book entirely).
        if (theme != null) {
            out.append("color-scheme:").append(if (theme.kind == ThemeKind.NIGHT) "dark" else "light").append(';')
            out.append("background:").append(theme.backgroundColor).append(" !important;")
            out.append("background-color:").append(theme.backgroundColor).append(" !important;")
            out.append("color:").append(theme.foregroundColor).append(" !important;")
        }
        // Foliate owns page margins via paginator margin-* attributes; native
        // CSS tracks still emit html padding here.
        if (includeHtmlPadding) {
            out.append("padding:").append(px(cfg.marginTop)).append(' ')
                .append(px(cfg.marginRight)).append(' ')
                .append(px(cfg.marginBottom)).append(' ')
                .append(px(cfg.marginLeft)).append(" !important;")
        }
        out.append("-webkit-user-select:text;user-select:text;")
        out.append("}\n")

        // The body typography. Only the reader's font is forced when the
        // author CSS is off; otherwise the book's own family is left alone so
        // a heading in a display face stays in it.
        out.append("body{")
        out.append("font-size:").append(px(cfg.fontSize)).append(" !important;")
        out.append("line-height:").append(num(cfg.lineHeight)).append(" !important;")
        if (cfg.letterSpacing != 0f) {
            out.append("letter-spacing:").append(px(cfg.letterSpacing)).append(" !important;")
        }
        out.append("text-align:").append(cssAlign(cfg.alignment)).append(" !important;")
        if (cfg.fontFamily != null && cfg.disableAuthorCss) {
            out.append("font-family:").append(cssQuotedString(cfg.fontFamily)).append(" !important;")
        }
        out.append("}\n")

        // Paragraphs: the reader owns the gap and the indent.
        val indent = if (cfg.textIndent) {
            "text-indent:" + num(CjkTypography.FIRST_LINE_INDENT_EM) + "em !important;"
        } else {
            "text-indent:0 !important;"
        }
        val gap = "margin-top:0 !important;margin-bottom:" + px(cfg.paragraphSpacing) + " !important;"
        out.append("p,blockquote,dd{").append(gap).append(indent)
            .append("widows:2;orphans:2;}\n")

        // A div whose descendants are all inline is a paragraph too — many
        // publishers wrap body text in <div>. The rule is emitted separately
        // because `:has()` is unsupported on old WebViews, where an invalid
        // selector drops only its own rule.
        out.append("div:not(:has(*:not(").append(INLINE).append("))){")
            .append(gap).append(indent).append("}\n")

        // Structural blocks must not be indented or gapped.
        out.append(STRUCTURAL_EXCEPTIONS)
            .append("{text-indent:0 !important;margin:0 !important;widows:1;orphans:1;}\n")

        // CJK: no hyphenation, and no orphan/widow control — a Chinese
        // paragraph ends with a single line as a matter of course.
        out.append(":lang(zh),:lang(ja),:lang(ko){widows:1;orphans:1;hyphens:none;}\n")

        // Justification: Chinese has no word gaps, so the slack is spread over
        // the gaps between characters instead.
        if (cfg.alignment == TextAlignMode.JUSTIFY) {
            out.append("body{text-justify:inter-character;}\n")
        }

        // Two columns, with the reader's gap between them.
        if (cfg.twoColumn) {
            out.append("body{column-count:2 !important;")
            out.append("column-gap:").append(px(cfg.columnGap)).append(" !important;}\n")
        }

        return out.toString()
    }

    /** The CSS `text-align` value for [mode]. */
    private fun cssAlign(mode: TextAlignMode): String = when (mode) {
        TextAlignMode.LEFT -> "left"
        TextAlignMode.RIGHT -> "right"
        TextAlignMode.CENTER -> "center"
        TextAlignMode.JUSTIFY -> "justify"
    }

    /** `10` / `10.5` — no trailing zeros, and locale-proof. */
    private fun num(value: Float): String =
        if (value % 1f == 0f) value.toInt().toString()
        else String.format(java.util.Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')

    /** A CSS pixel length: the number followed by `px`. */
    private fun px(value: Float): String = num(value) + "px"

    /** A CSS double-quoted string literal with `\` and `"` escaped. */
    private fun cssQuotedString(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    private companion object {
        /** `url(…)`, capturing the reference inside the parentheses. */
        private val URL_PATTERN = Regex("""url\(\s*(['"]?)([^'")]+)\1\s*\)""")

        /** A `<style>` element with its content. */
        private val STYLE_ELEMENT =
            Regex("""(?is)<style\b[^>]*>.*?</style\s*>""")

        /** A `<link rel=stylesheet>` element (empty, with or without a slash). */
        private val STYLESHEET_LINK = Regex(
            """(?i)<link\b[^>]*rel\s*=\s*["'][^"']*stylesheet[^"']*["'][^>]*>""",
        )

        /** A `style="…"` / `style='…'` attribute. */
        private val INLINE_STYLE_ATTRIBUTE =
            Regex("""(?i)\sstyle\s*=\s*(?:"[^"]*"|'[^']*')""")

        /** An `@font-face` rule, including its block. */
        private val FONT_FACE_PATTERN =
            Regex("""@font-face\s*\{[^}]*\}""", RegexOption.IGNORE_CASE)

        /** Tags that can appear inside a paragraph without making it a wrapper. */
        private const val INLINE =
            "a,abbr,b,bdi,bdo,br,cite,code,data,dfn,em,i,kbd,mark,q,rp,rt,ruby,s,samp,small,span,strong,sub,sup,time,u,var"

        /** Blocks that must not receive body-text indentation or gap. */
        private const val STRUCTURAL_EXCEPTIONS =
            "hgroup p,header p,li p,ol p,ul p,td p,th p,p.leading-image"
    }
}
