package com.koodoreader.reader.reader

import com.koodoreader.core.importer.TocItem

/**
 * The one directory shape the reader's panel consumes.
 *
 * ## Why the mapping lives here
 *
 * Three render tracks produce a directory in three different shapes:
 *
 *  - the native track produces `ChapterDescriptor`s (id, title, level, size),
 *  - the Foliate (WebView) track produces `FoliateHostBridge.TocItem`s
 *    (label, href, cfi, depth),
 *  - PDF produces an outline tree with page numbers.
 *
 * The panel used to take a different list from each, which is why the panel
 * code grew a branch per format. These mappers put them all into the same
 * [TocItem] — the same one the importer's parsers produce — so the panel has
 * exactly one shape to render.
 *
 * ## Positioning
 *
 * No entry is addressed by a rendered page number. EPUB entries carry a CFI,
 * text entries carry character offsets, PDF entries carry a page index (the
 * format's own unit — a PDF *is* a sequence of pages).
 */
object TocMappings {

    /** The native track's chapter descriptors. */
    fun fromChapterDescriptors(
        descriptors: List<com.koodoreader.engine.layout.reader.ChapterDescriptor>,
    ): List<TocItem> = descriptors.map { descriptor ->
        TocItem(
            id = descriptor.id,
            title = descriptor.title ?: descriptor.id,
            level = descriptor.level,
        )
    }

    /** The Foliate (WebView) track's directory. */
    fun fromFoliate(
        items: List<com.koodoreader.reader.epubhost.FoliateHostBridge.TocItem>,
    ): List<TocItem> = items.mapIndexed { index, item ->
        TocItem(
            // Several entries commonly point at the same href; the index suffix
            // keeps the panel's lazy-list keys unique (duplicate keys crash it).
            id = "${item.href.ifEmpty { "toc" }}#$index",
            title = item.label.ifEmpty { item.href }.ifEmpty { "·" },
            level = item.depth + 1,
            href = item.href,
            cfi = item.cfi.ifEmpty { null },
        )
    }

    /**
     * A [ReaderSession]'s flat chapter list.
     *
     * [ReaderSession] only exposes a count and a label per chapter, so the id is
     * the chapter order as a string; the caller maps it back with
     * `pageOfChapter(id.toInt())`.
     */
    fun fromSessionChapters(
        chapterCount: Int,
        label: (Int) -> String,
    ): List<TocItem> = (0 until chapterCount).map { order ->
        TocItem(
            id = order.toString(),
            title = label(order).ifEmpty { "${order + 1}" },
            level = 1,
        )
    }

    /**
     * The parsed book's directory.
     *
     * The parsed entries already carry their own addressing (CFI, character
     * offset, page), so they are taken as they are.
     */
    fun fromParsed(items: List<TocItem>): List<TocItem> = items

    /**
     * A PDF's outline.
     *
     * The outline is 1-based; the entry's page is 0-based, so "page 0" is the
     * first page.
     */
    fun fromPdfOutline(
        entries: List<com.koodoreader.core.importer.PdfBookParser.OutlineEntry>,
    ): List<TocItem> = entries.mapIndexed { index, entry ->
        TocItem(
            id = "outline-$index",
            title = entry.title,
            level = entry.depth + 1,
            page = entry.page - 1,
        )
    }
}
