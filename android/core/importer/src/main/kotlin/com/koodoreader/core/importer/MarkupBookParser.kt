package com.koodoreader.core.importer

import com.koodoreader.engine.docx.DocxDocument
import com.koodoreader.engine.fb2.Fb2Document
import com.koodoreader.engine.htmlbook.HtmlDocument
import com.koodoreader.engine.layout.TextBlock
import java.io.File

/**
 * The parsers for the formats that are converted into the EPUB-like internal
 * structure: FB2, DOCX and HTML/MHTML/XHTML.
 *
 * ## Why they share a shape
 *
 * Each of these formats is a single document (or a zip of one), so there is
 * no reading order to speak of and no directory to read. What they do have is
 * a **heading structure**: the FB2's `<section><title>`, the DOCX's heading
 * paragraphs, the HTML's `<h1>`…`<h6>`.
 *
 * So they are converted into one document plus a directory built from those
 * headings — the same shape an EPUB with a single chapter and a rich TOC has,
 * which means the reader lays them out through exactly the same code.
 */
object MarkupBookParser : BookParser {

    override fun supports(format: BookFormat): Boolean =
        format == BookFormat.FB2 ||
            format == BookFormat.DOCX ||
            format == BookFormat.HTML ||
            format == BookFormat.HTM ||
            format == BookFormat.XHTML ||
            format == BookFormat.XML ||
            format == BookFormat.MHTML

    override fun parse(file: File): ParseResult {
        if (!file.isFile) return ParseResult.Failure(ParseError.CORRUPTED)
        return try {
            when (BookFormat.ofExtension(file.name)) {
                BookFormat.FB2 -> parseFb2(file)
                BookFormat.DOCX -> parseDocx(file)
                else -> parseHtml(file)
            }
        } catch (e: Exception) {
            ParseResult.Failure(ParseError.CORRUPTED)
        }
    }

    private fun parseFb2(file: File): ParseResult {
        val result = Fb2Document.fromBytes(file.readBytes())
        if (result.blocks.isEmpty()) return ParseResult.Failure(ParseError.EMPTY)
        return build(
            format = BookFormat.FB2,
            title = result.title,
            author = result.author,
            blocks = result.blocks,
        )
    }

    private fun parseDocx(file: File): ParseResult {
        val result = DocxDocument.fromFile(file)
        if (result.blocks.isEmpty()) return ParseResult.Failure(ParseError.EMPTY)
        return build(
            format = BookFormat.DOCX,
            title = result.title,
            author = null,
            blocks = result.blocks,
        )
    }

    private fun parseHtml(file: File): ParseResult {
        val result = HtmlDocument.fromBytes(file.readBytes())
        if (result.blocks.isEmpty()) return ParseResult.Failure(ParseError.EMPTY)
        return build(
            format = BookFormat.HTML,
            title = result.title,
            author = null,
            blocks = result.blocks,
        )
    }

    /**
     * Build the book from the converted blocks.
     *
     * The directory is built from the **headings** among the blocks: a heading
     * starts a new directory entry, and the entries between two headings are
     * that heading's section.
     */
    private fun build(
        format: BookFormat,
        title: String?,
        author: String?,
        blocks: List<TextBlock>,
    ): ParseResult {
        val headings = blocks.withIndex().filter { (_, block) -> isHeading(block) }
        val toc = if (headings.isEmpty()) {
            // No headings: the whole document is one chapter.
            listOf(
                TocItem(
                    id = "chapter-0",
                    title = title?.takeIf { it.isNotBlank() } ?: "正文",
                    level = 1,
                    startOffset = 0,
                    endOffset = blocks.sumOf { it.text.length },
                ),
            )
        } else {
            headings.mapIndexed { index, heading ->
                val blockIndex = heading.index
                val block = heading.value
                val start = blocks.take(blockIndex).sumOf { it.text.length }
                // The section runs until the next heading.
                val nextBlockIndex = headings.getOrNull(index + 1)?.index ?: blocks.size
                val end = blocks.drop(blockIndex).take(nextBlockIndex - blockIndex)
                    .sumOf { it.text.length } + start
                TocItem(
                    id = "chapter-$index",
                    title = block.text.trim().ifEmpty { "第 ${index + 1} 节" },
                    level = 1,
                    startOffset = start,
                    endOffset = end,
                )
            }
        }
        return ParseResult.Success(
            ParsedBook(
                metadata = BookMetadata(
                    name = title,
                    author = author,
                    description = null,
                    publisher = null,
                ),
                spine = toc.map { it.id },
                toc = toc,
                resources = emptyMap(),
                format = format,
                chapterCount = toc.size,
            ),
        )
    }

    /**
     * Whether a block is a heading.
     *
     * The converted blocks keep the heading's level in their paragraph style
     * (the converters map `<h1>`…`<h6>` onto the style's font scale), so a
     * heading is a block whose style differs from the body text's.
     */
    private fun isHeading(block: TextBlock): Boolean =
        block.style.fontSizeScale > 1.0f
}
