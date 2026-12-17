package com.koodoreader.core.importer

import com.koodoreader.core.archive.ZipArchives
import java.io.File

/**
 * The comic (CBZ / CBT / CB7) parser.
 *
 * ## The directory of a comic
 *
 * A comic has no directory: its pages **are** the directory. One entry per
 * page, in the order the reader turns them, with the page index as the
 * position.
 *
 * The order is the **natural** (numeric-aware) one — `2.jpg` before `10.jpg` —
 * and it comes from [ComicCover], the same code that extracts the cover, so
 * "page 0" and "the cover" are the same page by construction.
 *
 * ## CBR
 *
 * A CBR (RAR) cannot be read natively (the UnRAR licence and the 16 KB page
 * alignment rule; see `engine/image/RarExtractor`), so it is refused with
 * [ParseError.FORMAT_NOT_SUPPORTED] rather than half-parsed.
 */
object ComicBookParser : BookParser {

    override fun supports(format: BookFormat): Boolean =
        format == BookFormat.CBZ || format == BookFormat.CBT || format == BookFormat.CB7

    override fun parse(file: File): ParseResult {
        if (!file.isFile) return ParseResult.Failure(ParseError.CORRUPTED)
        return try {
            when (BookFormat.ofExtension(file.name)) {
                BookFormat.CBR -> return ParseResult.Failure(ParseError.FORMAT_NOT_SUPPORTED)
                else -> Unit
            }
            val pages = pageNames(file)
            if (pages.isEmpty()) return ParseResult.Failure(ParseError.EMPTY)

            val toc = pages.mapIndexed { index, name ->
                TocItem(
                    id = "page-$index",
                    title = name.substringAfterLast('/'),
                    level = 1,
                    page = index,
                )
            }
            ParseResult.Success(
                ParsedBook(
                    metadata = BookMetadata(
                        name = file.nameWithoutExtension,
                        author = null,
                        description = null,
                        publisher = null,
                    ),
                    spine = toc.map { it.id },
                    toc = toc,
                    resources = pages.associateWith { ResourceKind.IMAGE },
                    format = BookFormat.CBZ,
                    chapterCount = toc.size,
                ),
            )
        } catch (e: Exception) {
            ParseResult.Failure(ParseError.CORRUPTED)
        }
    }

    /**
     * The page names, in natural order.
     *
     * Only the zip-based containers are read here: CB7 needs the 7z decoder
     * (which lives in `engine:image` and is wired there), and a CBR cannot
     * be read at all. The comic viewer opens those through their own path.
     */
    private fun pageNames(file: File): List<String> = runCatching {
        ZipArchives.openOrNull(file)?.use { archive ->
            archive.names()
                .filter { name ->
                    val base = name.substringAfterLast('/')
                    !name.endsWith("/") && base.substringAfterLast('.', "").lowercase() in ComicCover.IMAGE_EXTS
                }
                .sortedWith(ComicCover.naturalComparator())
                .toList()
        }
    }.getOrNull().orEmpty()
}
