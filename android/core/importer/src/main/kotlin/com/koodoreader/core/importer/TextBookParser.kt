package com.koodoreader.core.importer

import com.koodoreader.engine.text.Chapter
import com.koodoreader.engine.text.ChapterSplitter
import com.koodoreader.engine.text.CharsetDetector
import java.io.File
import java.nio.charset.Charset

/**
 * The plain-text (TXT) and Markdown (MD) parser.
 *
 * ## The directory of a text book
 *
 * A TXT file has no directory of its own — the chapters are implied by the
 * lines that look like headings ("第三章", "Chapter 4", "楔子"). The reader's
 * chapter splitter already knows those rules, so it is used here rather than a
 * second, slightly different set.
 *
 * The entries carry **character offsets** into the decoded text, which is the
 * addressing the reader uses for text books (a page number would change the
 * moment the font or the screen changed).
 *
 * ## Encoding
 *
 * The charset is detected from the head of the file (BOM, strict UTF-8, then
 * byte statistics). The same guess is used for the decoding, so the directory
 * and the text agree on where a chapter starts.
 */
object TextBookParser : BookParser {

    override fun supports(format: BookFormat): Boolean =
        format == BookFormat.TXT || format == BookFormat.MD

    override fun parse(file: File): ParseResult {
        if (!file.isFile) return ParseResult.Failure(ParseError.CORRUPTED)
        return try {
            val bytes = file.readBytes()
            val guess = CharsetDetector.detect(bytes)
            val charset = runCatching { Charset.forName(guess.charset) }.getOrElse { Charsets.UTF_8 }
            val text = String(bytes, charset)

            if (text.isBlank()) return ParseResult.Failure(ParseError.EMPTY)

            val chapters = ChapterSplitter.split(text, ChapterSplitter.Options.Default)
            if (chapters.isEmpty()) return ParseResult.Failure(ParseError.EMPTY)

            val toc = chapters.mapIndexed { index, chapter ->
                TocItem(
                    id = chapter.id(),
                    title = chapter.title.ifEmpty { "第 ${index + 1} 节" },
                    level = chapter.level,
                    startOffset = chapter.startOffset,
                    endOffset = chapter.endOffset,
                )
            }
            ParseResult.Success(
                ParsedBook(
                    metadata = BookMetadata(
                        name = null,
                        author = null,
                        description = null,
                        publisher = null,
                    ),
                    // A text book has one "document": the whole file. The
                    // reading order is the chapter list, which the directory
                    // already carries.
                    spine = toc.map { it.id },
                    toc = toc,
                    resources = emptyMap(),
                    format = null,
                    chapterCount = toc.size,
                ),
            )
        } catch (e: Exception) {
            ParseResult.Failure(ParseError.UNKNOWN)
        }
    }

    /** The id of a chapter: its index, so it is stable across runs. */
    private fun Chapter.id(): String = "chapter-${index}"
}
