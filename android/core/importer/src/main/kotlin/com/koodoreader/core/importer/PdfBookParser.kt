package com.koodoreader.core.importer

import java.io.File

/**
 * The PDF parser.
 *
 * ## Why PDF is not like the other formats
 *
 * A PDF is not a text document: it is a page tree with an outline, and the
 * text on a page is positioned rather than flowed. The reader renders it
 * through its own path (`engine/pdf` + the WebView host) and never lays it out
 * with the text engine — the specification says so explicitly ("PDF: 独立
 * 渲染路径，不进排版引擎"), and it is the right call: reflowing a PDF's text
 * loses the columns and the figures.
 *
 * So this parser does not read the PDF's bytes. It asks the **host** for the
 * two things a PDF can offer — its outline and its metadata — and turns them
 * into the common [ParsedBook] shape.
 *
 * The host is Android-side (the PDF engine lives in the WebView), so the
 * dependency is injected: the pure-JVM module cannot read a PDF on its own.
 */
class PdfBookParser(
    /** The document's metadata, read by the host. */
    private val metadataReader: (File) -> BookMetadata = { BookMetadata(null, null, null, null) },
    /**
     * The document's outline, read by the host.
     *
     * Each entry is (title, page number, nesting depth). The page number is
     * 1-based, as the PDF outline uses.
     */
    private val outlineReader: (File) -> List<OutlineEntry> = { emptyList() },
    /** The document's page count, read by the host. */
    private val pageCountReader: (File) -> Int = { 0 },
) : BookParser {

    /** One outline entry of a PDF. */
    data class OutlineEntry(
        val title: String,
        /** 1-based page number; 0 when the entry could not be resolved. */
        val page: Int,
        /** Nesting depth, 0 = root level. */
        val depth: Int = 0,
    )

    override fun supports(format: BookFormat): Boolean = format == BookFormat.PDF

    override fun parse(file: File): ParseResult {
        if (!file.isFile) return ParseResult.Failure(ParseError.CORRUPTED)
        return try {
            val metadata = metadataReader(file)
            val outline = outlineReader(file)
            val pages = pageCountReader(file)

            val toc = outline.mapIndexed { index, entry ->
                TocItem(
                    id = "outline-$index",
                    title = entry.title,
                    level = entry.depth + 1,
                    // The PDF outline is 1-based; the TocItem's page is 0-based
                    // so that "page 0" is the first page.
                    page = entry.page - 1,
                )
            }

            // A PDF without an outline still has pages, and the page list is
            // its directory: the reader's page slider needs the count.
            val chapterCount = if (toc.isNotEmpty()) toc.size else pages

            ParseResult.Success(
                ParsedBook(
                    metadata = metadata,
                    spine = if (toc.isNotEmpty()) toc.map { it.id } else (0 until pages).map { "page-$it" },
                    toc = toc,
                    resources = emptyMap(),
                    format = BookFormat.PDF,
                    chapterCount = chapterCount,
                ),
            )
        } catch (e: Exception) {
            ParseResult.Failure(ParseError.UNKNOWN)
        }
    }
}
