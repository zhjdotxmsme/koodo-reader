package com.koodoreader.engine.mobi

/**
 * The table of contents of a MOBI / AZW / AZW3 book.
 *
 * ## Where a MOBI's directory comes from
 *
 * A MOBI is one long HTML stream plus a set of binary records, and its
 * directory can be stored in three different places. They are tried in this
 * order:
 *
 *  1. **The text stream's own anchors.** The body contains
 *     `<mbp:toc><a id="…"></a></mbp:toc>` markers and `<mbp:pagebreak>`
 *     tags. A book's own HTML often *is* its directory: each chapter
 *     heading is followed by a `toc` anchor.
 *  2. **A `<guide>` reference.** The body's `<guide>` element lists
 *     `type="toc"` — a pointer to a separate NCX or HTML document (either
 *     inside the text stream or in a separate record). This is the classic
 *     MOBI6 layout.
 *  3. **The KF8 INDX guide.** An AZW3 keeps its directory in an INDX record
 *     reached through the KF8 header. The index maps *tags* to byte offsets;
 *     the labels live in a parallel `cncx` NCX block.
 *
 * Only the first two are implemented here. The third needs the INDX table
 * format (a separate index-of-index structure) and is a follow-up; a book that
 * only has an INDX guide still yields a directory through route 1, because
 * KF8 books carry the same `mbp:toc` anchors in their text.
 *
 * ## Offsets
 *
 * The `<a filepos="…">` attribute is a **byte** offset into the book's
 * uncompressed text. The reader positions in **characters**, so the byte
 * offset has to be converted. That conversion needs the decoded text, which
 * is why the TOC is built from the text rather than from the raw records.
 */
object MobiToc {

    /** A guide reference: `type="toc"` pointing at a document. */
    private val GUIDE_REFERENCE = Regex(
        """<reference\b[^>]*type\s*=\s*["']toc["'][^>]*/?>""",
        RegexOption.IGNORE_CASE,
    )

    /** `<mbp:toc><a id="…"></a></mbp:toc>` — the anchor before a heading. */
    private val TOC_ANCHOR = Regex(
        """<mbp:toc>\s*<a\s+id\s*=\s*["']([^"']+)["'][^>]*>\s*</a>\s*</mbp:toc>""",
        RegexOption.IGNORE_CASE,
    )

    /** A bare `<a id="…">` anchor inside the text (the KF8 spelling). */
    private val PLAIN_ANCHOR = Regex(
        """<a\s+id\s*=\s*["']([^"']+)["'][^>]*>\s*</a>""",
        RegexOption.IGNORE_CASE,
    )

    /** A TOC entry that points into the text: `<a filepos="1234">Title</a>`. */
    private val FILEPOS_ENTRY = Regex(
        """<a\b[^>]*filepos\s*=\s*["']?(\d+)["']?[^>]*>(.*?)</a>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    /** An NCX entry: `<navPoint …><navLabel><text>Title</text>…`. */
    private val NCX_LABEL = Regex(
        """<text\b[^>]*>(.*?)</text>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    private val NCX_CONTENT = Regex(
        """<content\b[^>]*src\s*=\s*["']([^"']*)["']""",
        RegexOption.IGNORE_CASE,
    )

    /** A heading that a TOC entry can point at. */
    private val HEADING = Regex(
        """<h([1-6])\b[^>]*>(.*?)</h\1>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    /**
     * Build the directory of a book.
     *
     * @param text the book's decoded HTML text.
     * @param byteToChar maps a byte offset in the text to a character offset;
     *   supplied by the caller because only the parser knows how the text was
     *   decoded (and therefore where the byte boundaries fall).
     * @param ncx an NCX document, when the book has one as a separate record.
     * @return the directory, in reading order. Empty when the book has none.
     */
    fun parse(
        text: String,
        byteToChar: (Int) -> Int,
        ncx: String? = null,
    ): List<MobiTocEntry> {
        val fromNcx = ncx?.let { parseNcx(it, byteToChar) }.orEmpty()
        if (fromNcx.isNotEmpty()) return fromNcx

        val fromGuide = parseGuide(text, byteToChar)
        if (fromGuide.isNotEmpty()) return fromGuide

        return parseAnchors(text)
    }

    /**
     * The `<guide>` route: the body's guide points at a document, and that
     * document holds the entries.
     *
     * The guide's `href` is a relative path inside the book. In the common
     * case it is a *fragment* into the text stream itself (`#toc`), so the
     * referenced document is searched for in the text; a real separate
     * document is not reachable from the text alone, and the caller passes it
     * in as [parse]'s `ncx` argument.
     */
    private fun parseGuide(text: String, byteToChar: (Int) -> Int): List<MobiTocEntry> {
        val reference = GUIDE_REFERENCE.find(text) ?: return emptyList()
        val href = Regex("""href\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE)
            .find(reference.value)?.groupValues?.get(1) ?: return emptyList()

        // A fragment-only href points into the text stream: the entries are
        // there, in an NCX or an HTML list.
        val fragment = href.substringAfter('#', "")
        if (fragment.isNotEmpty()) {
            val anchorPos = text.indexOf("id=\"$fragment\"")
                .takeIf { it >= 0 }
                ?: text.indexOf("id='$fragment'").takeIf { it >= 0 }
            if (anchorPos != null && anchorPos >= 0) {
                val window = text.substring(anchorPos, minOf(text.length, anchorPos + 200_000))
                parseNcx(window, byteToChar).takeIf { it.isNotEmpty() }?.let { return it }
                parseFilePosEntries(window, byteToChar).takeIf { it.isNotEmpty() }?.let { return it }
            }
        }
        return emptyList()
    }

    /**
     * The anchor route: `<mbp:toc><a id="…"></a></mbp:toc>` before a heading.
     *
     * The heading that follows the anchor is the entry's title — that is how a
     * MOBI book encodes its own directory.
     */
    private fun parseAnchors(text: String): List<MobiTocEntry> {
        val anchors = ArrayList<MobiTocEntry>()
        for (match in TOC_ANCHOR.findAll(text)) {
            val anchor = match.groupValues[1]
            val position = match.range.last + 1
            val title = headingAfter(text, position)
            if (title.isNotBlank()) {
                anchors += MobiTocEntry(
                    title = title,
                    startOffset = position,
                    level = 1,
                    anchor = anchor,
                )
            }
        }
        if (anchors.isNotEmpty()) return withEnds(anchors)

        // KF8 spelling: a bare `<a id="…">` anchor. It carries no heading of
        // its own, so the title is the anchor's own id — better than nothing,
        // and it is what the KF8 guide's labels resolve to anyway.
        for (match in PLAIN_ANCHOR.findAll(text)) {
            val anchor = match.groupValues[1]
            val position = match.range.last + 1
            val title = headingAfter(text, position)
            anchors += MobiTocEntry(
                title = title.ifBlank { anchor },
                startOffset = position,
                level = 1,
                anchor = anchor,
            )
        }
        return withEnds(anchors)
    }

    /**
     * The NCX route: `<navPoint>` with a label and a content reference.
     *
     * The content's `src` carries a `filepos:` URI in MOBI books
     * (`filepos:0000000123`), which is the byte offset.
     *
     * ## Why the points are scanned, not matched
     *
     * `navPoint`s nest: a part contains its chapters. A regular expression
     * cannot express that, and the usual attempt — a non-greedy
     * `<navPoint>.*?</navPoint>` — stops at the *inner* point's closing tag,
     * which both loses the outer point's own label and swallows the inner
     * one.
     *
     * So every `<navPoint` start is visited, and each point takes its label
     * and content from **its own** children — the ones before any nested
     * point begins. The nesting depth comes from how many points are open at
     * that position.
     */
    private fun parseNcx(ncx: String, byteToChar: (Int) -> Int): List<MobiTocEntry> {
        val entries = ArrayList<MobiTocEntry>()
        var index = 0
        while (index < ncx.length) {
            val open = ncx.indexOf("<navPoint", index, ignoreCase = true)
            if (open < 0) break

            // The point's own children: everything up to the next nested
            // `<navPoint` (or the end of the document).
            val own = ownContent(ncx, open)

            val label = NCX_LABEL.find(own)?.groupValues?.get(1)?.let(::stripTags)
                ?.trim()
                .orEmpty()
            if (label.isNotEmpty()) {
                val src = NCX_CONTENT.find(own)?.groupValues?.get(1).orEmpty()
                val byteOffset = fileposOf(src)
                entries += MobiTocEntry(
                    title = label,
                    startOffset = if (byteOffset >= 0) byteToChar(byteOffset) else -1,
                    level = depthAt(ncx, open),
                )
            }
            // Continue after this point's own opening tag, so a nested point
            // is visited as its own entry.
            index = open + 1
        }
        return if (entries.isEmpty()) emptyList() else withEnds(entries)
    }

    /**
     * The part of a point that belongs to the point itself.
     *
     * From its opening tag to the next nested point — a nested point's label
     * and content are the nested point's, not this one's.
     */
    private fun ownContent(ncx: String, open: Int): String {
        val nested = ncx.indexOf("<navPoint", open + 1, ignoreCase = true)
        val end = if (nested < 0) ncx.length else nested
        return ncx.substring(open, end)
    }

    /**
     * The nesting depth of the point that starts at [open].
     *
     * The depth is the number of points that are still open at that
     * position — an enclosing point counts, the point itself does not.
     */
    private fun depthAt(ncx: String, open: Int): Int {
        var depth = 1
        var index = 0
        while (index < open) {
            // Only the points that *enclose* this one count, so the search is
            // bounded by `open`: the point's own tag must not be counted.
            val nextOpen = ncx.indexOf("<navPoint", index, ignoreCase = true)
            if (nextOpen < 0 || nextOpen >= open) break
            val nextClose = ncx.indexOf("</navPoint", index, ignoreCase = true)
            if (nextClose in 0..nextOpen) {
                depth = (depth - 1).coerceAtLeast(1)
                index = nextClose + 1
                continue
            }
            depth++
            index = nextOpen + 1
        }
        return depth.coerceAtLeast(1)
    }

    /** The HTML route: `<a filepos="123">Title</a>` entries. */
    private fun parseFilePosEntries(html: String, byteToChar: (Int) -> Int): List<MobiTocEntry> {
        val entries = ArrayList<MobiTocEntry>()
        for (match in FILEPOS_ENTRY.findAll(html)) {
            val byteOffset = match.groupValues[1].toIntOrNull() ?: continue
            val title = stripTags(match.groupValues[2]).trim()
            if (title.isEmpty()) continue
            entries += MobiTocEntry(
                title = title,
                startOffset = byteToChar(byteOffset),
                level = 1,
            )
        }
        return if (entries.isEmpty()) emptyList() else withEnds(entries)
    }

    /** `filepos:0000000123` → 123. */
    private fun fileposOf(src: String): Int {
        val raw = src.substringAfter("filepos:", "")
        if (raw.isEmpty() || raw == src) {
            // A plain fragment id cannot be resolved to an offset here.
            return -1
        }
        return raw.toIntOrNull() ?: -1
    }

    /**
     * The nesting depth of an NCX point.
     *
     * NCX nests by *containing* `navPoint`s, so the depth is the number of
     * points that are still open when this one starts. The point's own
     * opening tag does not count, and a point that is closed before the next
     * one opens does not deepen the next one.
     */
    private fun depthOf(point: String): Int {
        var depth = 1
        var index = 0
        while (index < point.length) {
            val open = point.indexOf("<navPoint", index, ignoreCase = true)
            if (open < 0) break
            // The closing tag of a *previous* sibling does not deepen the
            // current one.
            val close = point.indexOf("</navPoint", index, ignoreCase = true)
            if (close in 0..open) {
                depth = (depth - 1).coerceAtLeast(1)
                index = close + 1
                continue
            }
            // The first tag is this point's own — it does not deepen it.
            if (open > 0) depth++
            index = open + 1
        }
        return depth.coerceAtLeast(1)
    }

    /** The text of the first heading after [position]. */
    private fun headingAfter(text: String, position: Int): String {
        val match = HEADING.find(text, position) ?: return ""
        // A heading far away belongs to a different section.
        if (match.range.first - position > 4000) return ""
        return stripTags(match.groupValues[2]).trim()
    }

    /** Strip tags and collapse whitespace. */
    private fun stripTags(html: String): String = html
        .replace(Regex("(?s)<[^>]*>"), " ")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace(Regex("[\\s\\u00A0]+"), " ")
        .trim()

    /**
     * Fill in each entry's end offset from the next entry's start.
     *
     * The last entry runs to the end of the text — the book has no explicit
     * "end of chapter" marker, and the reader needs a length to lay the
     * section out.
     */
    private fun withEnds(entries: List<MobiTocEntry>): List<MobiTocEntry> {
        if (entries.isEmpty()) return entries
        val sorted = entries.sortedBy { it.startOffset }
        return sorted.mapIndexed { index, entry ->
            val end = sorted.getOrNull(index + 1)?.startOffset ?: -1
            entry.copy(endOffset = end)
        }
    }
}
