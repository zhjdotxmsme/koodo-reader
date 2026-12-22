package com.koodoreader.engine.layout

/**
 * XHTML/HTML → [TextBlock] flattener (D0, ADR-007 — see
 * `docs/adr/ADR-007-textblock-flattener.md`).
 *
 * This is the "P2 后续卡" that [BlockModel]'s KDoc reserved: the EPUB parse
 * layer (and the future FB2/DOCX/HTML/MHTML converters, P5.5) run their
 * markup through here to get the flattened block model the layout engine
 * paginates — the DOM-equivalent layer the Kotlin side cannot get from a
 * browser.
 *
 * Semantics:
 *  - **Block elements** (`p div section article aside header footer main
 *    h1..h6 li blockquote pre dt dd td th figcaption hr br`) start a new
 *    [TextBlock]; nested/adjacent blocks each get their own.
 *  - **Inline elements** (`b strong i em u s span a sup sub small code mark
 *    cite q abbr kbd samp var del ins`) stay inside their block: markup is
 *    dropped, text content flows on (the flattened model is deliberately
 *    markup-free).
 *  - **Hidden content** (`script style head title template`, comments,
 *    doctype) is dropped.
 *  - **CFI fidelity**: `elementIndex` = the source element's 1-based index
 *    among its siblings (every element consumes a sibling slot, even the
 *    ones that produce no text); `elementId` comes from the `id` attribute;
 *    `sourceOffsets` (via [TextBlock.of]) map collapsed characters back to
 *    the block's raw source text.
 *  - **Tolerance**: malformed markup never throws — the tokenizer recovers
 *    (see [HtmlTokenizer]) and orphan text becomes its own block inheriting
 *    the enclosing block's index/id. Worst case is linear text, exactly the
 *    "降级到线性文本" the card requires.
 */
interface HtmlFlattener {

    /**
     * Flatten one spine item's markup.
     *
     * @param html the raw XHTML/HTML source of the spine item
     * @param spineIndex the spine position (becomes [SpineItem.index])
     * @param href the spine item's href (becomes [SpineItem.href])
     * @param title optional spine title (e.g. from the OPF manifest)
     * @param css author stylesheet text from outside the document
     * @param disableAuthorCss if true, ignore [css] and all inline `style`
     *   attributes; only structural tags (`h1..h6`, `p`, `li`, etc.) keep
     *   their preset paragraph styles. This lets a hostile or unreadable
     *   book fall back to plain text without losing headings/lists.
     */
    fun flatten(
        html: String,
        spineIndex: Int = 0,
        href: String = "",
        title: String? = null,
        css: String = "",
        disableAuthorCss: Boolean = false,
    ): SpineItem

    companion object {
        /** Shared default instance (stateless — the tokenizer is per-call). */
        val DEFAULT: HtmlFlattener = DefaultHtmlFlattener()
    }
}

/**
 * The stock implementation. Stateless; one [HtmlTokenizer] per [flatten] call.
 */
class DefaultHtmlFlattener : HtmlFlattener {

    override fun flatten(
        html: String,
        spineIndex: Int,
        href: String,
        title: String?,
        css: String,
        disableAuthorCss: Boolean,
    ): SpineItem =
        SpineItem(index = spineIndex, href = href, title = title, blocks = blocks(html, css, disableAuthorCss))

    /**
     * Flatten markup to blocks (no spine wrapper).
     *
     * @param css author stylesheet text from outside the document (e.g. the
     *   OPF manifest's `text/css` items). It is cascaded before the chapter's
     *   own `<style>` blocks, matching the usual `<link>`-then-`<style>` order.
     * @param disableAuthorCss see [HtmlFlattener.flatten].
     */
    fun blocks(html: String, css: String = "", disableAuthorCss: Boolean = false): List<TextBlock> {
        val cssRules = if (disableAuthorCss) {
            emptyList()
        } else {
            com.koodoreader.engine.layout.css.CssParser.parse(
                buildString {
                    if (css.isNotBlank()) append(css).append('\n')
                    append(extractEmbeddedCss(html))
                },
            )
        }
        val out = ArrayList<TextBlock>()
        val tokenizer = HtmlTokenizer(html)

        // The block under construction; null = between blocks (container
        // context). Orphan text after a stray close tag reuses the last
        // block's index/id ("linear degradation").
        var open: PendingBlock? = null
        var lastIndex = 0
        var lastId: String? = null
        var lastStyle = ParagraphStyle.DEFAULT
        var currentLinkHref: String? = null
        val tagStack = ArrayList<String>(16)
        var hidingBlock: String? = null

        fun flush() {
            val pending = open ?: return
            open = null
            // Whitespace-only raw text collapses to nothing — no line, no block.
            if (TextBlock.collapse(pending.raw.toString()).first.isEmpty()) return
            out.add(
                TextBlock.of(
                    text = pending.raw.toString(),
                    elementIndex = pending.elementIndex,
                    elementId = pending.elementId,
                    style = pending.style,
                    linkHref = pending.linkHref,
                ),
            )
        }

        fun startBlock(index: Int, id: String?, style: ParagraphStyle) {
            flush()
            open = PendingBlock(index, id, style)
        }

        // Sibling counter stack — every element consumes a slot in its
        // parent's child list (1-based), which is what CFI addressing uses.
        // Grown on demand: a decorative EPUB can nest deeper than any fixed
        // cap, and a capped counter silently reuses a slot, which would make
        // the CFI element index ambiguous past that depth.
        var siblingCounters = IntArray(16)
        var depth = 0

        // Elements whose ENTIRE subtree is hidden. `script`/`style` never
        // reach this loop (the tokenizer swallows content + close tag); for
        // `head`/`title`/`template` we skip tokens here until the matching
        // close tag.
        val dropWithContent: Set<String> = setOf("head", "title", "template")
        var skipping: String? = null

        while (tokenizer.hasNext()) {
            when (val token = tokenizer.next()) {
                is HtmlTokenizer.Token.Text -> {
                    if (skipping != null || hidingBlock != null) continue
                    val pending = open
                    if (pending != null) {
                        pending.raw.append(HtmlTokenizer.decodeEntities(token.raw))
                        if (pending.linkHref == null && currentLinkHref != null) {
                            pending.linkHref = currentLinkHref
                        }
                    } else if (token.raw.isNotBlank()) {
                        // Orphan text (before any block / after a stray
                        // close): degrade to a linear block with the last
                        // block element's identity.
                        startBlock(lastIndex, lastId, lastStyle)
                        open?.raw?.append(HtmlTokenizer.decodeEntities(token.raw))
                        if (open?.linkHref == null && currentLinkHref != null) {
                            open?.linkHref = currentLinkHref
                        }
                    }
                }

                is HtmlTokenizer.Token.Open -> {
                    val name = token.name
                    if (skipping != null) continue
                    if (!token.selfClosing && name in dropWithContent) {
                        skipping = name
                        continue
                    }

                    if (depth + 1 >= siblingCounters.size) {
                        siblingCounters = siblingCounters.copyOf(siblingCounters.size * 2)
                    }
                    depth++
                    val siblingIndex = ++siblingCounters[depth]

                    if (name in VOID_ELEMENTS) {
                        when (name) {
                            "br" -> flush() // hard line break = block boundary
                            "hr" -> flush() // thematic break: separator, no content
                            // <img>: capture src + alt so the renderer can draw
                            // the actual bitmap (NativeEpubScreen reads bytes
                            // from the EPUB zip and drawImages on canvas).
                            "img" -> {
                                flush()
                                val src = token.attrs["src"]
                                val alt = token.attrs["alt"].orEmpty()
                                if (src != null) {
                                    out.add(
                                        TextBlock.of(
                                            text = alt,
                                            elementIndex = siblingIndex,
                                            elementId = token.attrs["id"],
                                            style = ParagraphStyle.DEFAULT,
                                            imageSrc = src,
                                        ),
                                    )
                                }
                                // link / meta / input / area / base / … — no text
                            }
                        }
                        depth-- // void elements do not open a scope
                        continue
                    }

                    if (name in BLOCK_ELEMENTS) {
                        val id = token.attrs["id"]
                        val classNames = token.attrs["class"]
                            ?.split(Regex("""\s+"""))
                            ?.filter { it.isNotEmpty() }
                            ?.toSet()
                            ?: emptySet()
                        val style = if (cssRules.isEmpty()) {
                            styleFor(name)
                        } else {
                            val element = com.koodoreader.engine.layout.css.CssElement(
                                tag = name,
                                id = id,
                                classes = classNames,
                                inline = if (disableAuthorCss) null else token.attrs["style"],
                                parentTags = tagStack.toList(),
                            )
                            val cascaded = com.koodoreader.engine.layout.css.CssCascade.styleFor(element, cssRules)
                            if (cascaded.displayNone) {
                                hidingBlock = name
                                depth--
                                continue
                            }
                            com.koodoreader.engine.layout.css.CssCascade.paragraphStyleFor(
                                element,
                                cssRules,
                                tagPreset = styleFor(name),
                            )
                        }
                        startBlock(siblingIndex, id, style)
                        lastIndex = siblingIndex
                        lastId = id
                        lastStyle = style
                    }
                    if (name == "a") {
                        val href = token.attrs["href"]?.trim().orEmpty()
                        if (href.isNotEmpty()) currentLinkHref = href
                    }
                    // Inline / container elements: keep scanning; their text
                    // lands in the current (or next) block.
                    if (!token.selfClosing && name !in VOID_ELEMENTS) {
                        tagStack.add(name)
                    }
                    if (token.selfClosing) depth-- // <div/> — no scope held
                }

                is HtmlTokenizer.Token.Close -> {
                    val name = token.name
                    if (hidingBlock == name) {
                        hidingBlock = null
                        continue
                    }
                    if (skipping != null) {
                        if (name == skipping) skipping = null
                        continue
                    }
                    if (tagStack.lastOrNull() == name) {
                        tagStack.removeAt(tagStack.size - 1)
                    }
                    if (name == "a") currentLinkHref = null
                    if (name in BLOCK_ELEMENTS || name in CONTAINER_ELEMENTS) {
                        flush()
                    }
                    // Every non-void Open pushed one scope (inline included);
                    // match it on close so the sibling counters stay aligned.
                    // Extra/mismatched closes bottom out at the root.
                    if (depth > 0) depth--
                }

                null -> Unit // unreachable behind hasNext()
            }
        }
        flush()
        return out
    }

    private class PendingBlock(
        val elementIndex: Int,
        val elementId: String?,
        val style: ParagraphStyle,
    ) {
        val raw = StringBuilder()
        var linkHref: String? = null
    }

    companion object {

        /** Elements that start a text block (own [TextBlock]). */
        val BLOCK_ELEMENTS: Set<String> = setOf(
            "p", "h1", "h2", "h3", "h4", "h5", "h6",
            "blockquote", "pre", "li", "dt", "dd",
            "td", "th", "figcaption",
            // Sectioning/div elements start blocks only when they carry
            // direct text; they are listed here so `<div>a</div>` yields a
            // block, while pure wrappers produce nothing (empty blocks are
            // dropped).
            "div", "section", "article", "aside", "header", "footer", "main", "caption",
        )

        /** Elements that only group children (no block of their own). */
        val CONTAINER_ELEMENTS: Set<String> = setOf(
            "html", "body", "ul", "ol", "dl", "table", "thead", "tbody", "tfoot", "tr", "figure",
        )

        /** No closing tag, no scope. */
        private val VOID_ELEMENTS: Set<String> = setOf(
            "br", "hr", "img", "area", "base", "col", "embed", "input",
            "link", "meta", "source", "track", "wbr",
        )

        /**
         * Paragraph-style presets per block tag — the same approximations the
         * desktop stylesheet applies for a paginated view.
         */
        private fun extractEmbeddedCss(html: String): String {
            val out = StringBuilder()
            Regex("""(?is)<style\b[^>]*>(.*?)</style>""").findAll(html).forEach { match ->
                out.append(match.groupValues[1]).append('\n')
            }
            return out.toString()
        }

        private fun styleFor(tag: String): ParagraphStyle = when (tag) {
            "h1" -> ParagraphStyle(fontSizeScale = 1.5f, spaceBeforePx = 12f, spaceAfterPx = 8f)
            "h2" -> ParagraphStyle(fontSizeScale = 1.35f, spaceBeforePx = 10f, spaceAfterPx = 6f)
            "h3" -> ParagraphStyle(fontSizeScale = 1.2f, spaceBeforePx = 10f, spaceAfterPx = 6f)
            "h4" -> ParagraphStyle(fontSizeScale = 1.1f, spaceBeforePx = 8f, spaceAfterPx = 4f)
            "h5" -> ParagraphStyle(fontSizeScale = 1.0f, spaceBeforePx = 8f, spaceAfterPx = 4f)
            "h6" -> ParagraphStyle(fontSizeScale = 0.95f, spaceBeforePx = 8f, spaceAfterPx = 4f)
            "blockquote" -> ParagraphStyle(textIndentEm = 1f, spaceBeforePx = 6f, spaceAfterPx = 6f)
            "pre" -> ParagraphStyle(fontSizeScale = 0.9f, lineHeightMultiple = 1.2f)
            "li" -> ParagraphStyle(textIndentEm = 0.5f)
            "dd" -> ParagraphStyle(textIndentEm = 1f)
            "figcaption" -> ParagraphStyle(fontSizeScale = 0.9f, spaceBeforePx = 2f)
            "th" -> ParagraphStyle(spaceAfterPx = 2f)
            "td" -> ParagraphStyle(spaceAfterPx = 2f)
            else -> ParagraphStyle.DEFAULT
        }
    }
}
