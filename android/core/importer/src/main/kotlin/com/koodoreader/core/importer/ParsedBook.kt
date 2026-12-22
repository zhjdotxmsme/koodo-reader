package com.koodoreader.core.importer

/**
 * One entry of a book's table of contents.
 *
 * ## Addressing
 *
 * A directory entry points at a **position**, and the way it is expressed
 * depends on the format:
 *
 *  - **EPUB** — [href] is the chapter file inside the package and [cfi] is the
 *    EPUB CFI of the exact position inside that chapter.
 *  - **MOBI / AZW / AZW3** — the book is one HTML stream, so [startOffset] /
 *    [endOffset] are **character offsets into that stream** and [href] is null.
 *  - **TXT / MD** — same: character offsets into the decoded text.
 *  - **PDF** — [page] is the page index (a PDF *has* pages; that is not a
 *    persistent reading position, it is the only address the format offers).
 *  - **Comics** — one entry per page.
 *
 * No format addresses anything by *rendered page number*: the page a chapter
 * lands on depends on the font, the screen and the user's settings, so it
 * changes the moment any of those change. Only PDF uses a page index, because
 * there the page is a property of the document, not of the rendering.
 */
data class TocItem(
    /** Stable id within the book (chapter id / page id / synthetic id). */
    val id: String,
    /** The label shown in the directory panel. */
    val title: String,
    /** Nesting depth, 1 = top level. */
    val level: Int = 1,
    /** The chapter file inside the container (EPUB); null for single-stream formats. */
    val href: String? = null,
    /** The EPUB CFI of the position; null for formats without CFIs. */
    val cfi: String? = null,
    /** Character offset into the book's text; -1 when the format has none. */
    val startOffset: Int = -1,
    /** End offset (exclusive) into the book's text; -1 when unknown. */
    val endOffset: Int = -1,
    /** Page index inside the document (PDF, comics); -1 otherwise. */
    val page: Int = -1,
    /**
     * Ordered sub-entries of a multi-level directory (EPUB NAV/NCX nesting).
     *
     * [ParsedBook.toc] is the pre-order flat list for panels that render by
     * [level]; this field preserves the tree for callers that want to collapse
     * or traverse sections.
     */
    val children: List<TocItem> = emptyList(),
)

/**
 * A book after parsing: what it is, how it is ordered, and where its parts are.
 *
 * ## Two views, on purpose
 *
 * [spine] is the **reading order** — the documents in the order they are read.
 * [toc] is the **directory** — the book's own table of contents, which may be
 * nested, may skip documents, and may point *inside* a document rather than at
 * its start. They are not the same list, and collapsing them is what makes a
 * reader's directory wrong for half the books in the world:
 *
 *  - an EPUB's spine has one entry per XHTML file, while its TOC has one entry
 *    per heading — often far more, sometimes far fewer;
 *  - a novel's TOC has three parts but its spine has forty chapters;
 *  - a TXT book has neither, so the directory is synthesised from headings.
 *
 * So both are carried, and the reader picks.
 */
data class ParsedBook(
    /** What the book is. */
    val metadata: BookMetadata,
    /** The reading order: one entry per document, in the order they are read. */
    val spine: List<String>,
    /** The table of contents. */
    val toc: List<TocItem>,
    /**
     * The book's resources, keyed by their path inside the container.
     *
     * The value is the resource's **kind**, not its bytes: the bytes can be
     * large (a cover image), and every consumer of this model wants to know
     * *what* a resource is, not to hold it in memory. The path is enough to
     * fetch it from the container.
     */
    val resources: Map<String, ResourceKind> = emptyMap(),
    /**
     * The format the book was parsed as.
     *
     * Null when the container was recognised but not parsed (a format this
     * build cannot read).
     */
    val format: BookFormat? = null,
    /**
     * The chapter count.
     *
     * From the directory when the book has one, from the spine otherwise, and
     * 0 when neither could be resolved — an unknown count is reported as
     * unknown, never invented.
     */
    val chapterCount: Int = 0,
) {
    /** The directory to show: the book's own TOC, or the spine as a fallback. */
    val directory: List<TocItem>
        get() = if (toc.isNotEmpty()) toc else spine.mapIndexed { index, href ->
            TocItem(id = href, title = href.substringAfterLast('/'), level = 1, href = href)
        }

    /** Whether the book produced anything a reader can open. */
    val isReadable: Boolean
        get() = spine.isNotEmpty() || toc.isNotEmpty()
}

/**
 * What a resource inside the container is.
 *
 * The distinction matters to the reader: an image is laid out as an image, a
 * stylesheet is applied, and a font is registered — all three live in the
 * same container namespace.
 */
enum class ResourceKind {
    IMAGE,
    STYLESHEET,
    FONT,
    SCRIPT,
    DOCUMENT,
    OTHER,
}
