package com.koodoreader.core.importer

import com.koodoreader.engine.mobi.DrmProtectedException
import com.koodoreader.engine.mobi.MobiParser
import java.io.File

/**
 * The MOBI / AZW / AZW3 parser.
 *
 * ## The directory
 *
 * A MOBI is one HTML stream, so its directory entries carry **character
 * offsets** into that stream — the same addressing a TXT book uses. The
 * entries themselves come from [com.koodoreader.engine.mobi.MobiToc], which
 * reads the book's own anchors (see its documentation for the three places a
 * MOBI can keep its directory).
 *
 * ## DRM
 *
 * A DRM-protected book is refused with [ParseError.DRM_PROTECTED] rather than
 * being read as garbage: the text records are encrypted, and "decrypting"
 * them would produce a book full of noise.
 */
object MobiBookParser : BookParser {

    override fun supports(format: BookFormat): Boolean =
        format == BookFormat.MOBI || format == BookFormat.AZW || format == BookFormat.AZW3

    override fun parse(file: File): ParseResult {
        if (!file.isFile) return ParseResult.Failure(ParseError.CORRUPTED)
        return try {
            val book = MobiParser.parseOrThrow(file)
            val toc = book.toc.mapIndexed { index, entry ->
                TocItem(
                    id = "toc-$index",
                    title = entry.title,
                    level = entry.level,
                    startOffset = entry.startOffset,
                    endOffset = entry.endOffset,
                )
            }
            ParseResult.Success(
                ParsedBook(
                    metadata = BookMetadata(
                        name = book.metadata.title,
                        author = book.metadata.author,
                        description = book.metadata.description,
                        publisher = book.metadata.publisher,
                    ),
                    spine = toc.map { it.id },
                    toc = toc,
                    resources = emptyMap(),
                    format = BookFormat.MOBI,
                    chapterCount = toc.size,
                ),
            )
        } catch (e: DrmProtectedException) {
            ParseResult.Failure(ParseError.DRM_PROTECTED)
        } catch (e: Exception) {
            ParseResult.Failure(ParseError.CORRUPTED)
        }
    }
}
