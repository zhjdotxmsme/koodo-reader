package com.koodoreader.core.importer

import java.io.File

/**
 * The registry of book parsers.
 *
 * ## One place to ask "can you read this?"
 *
 * The reader does not know what an EPUB is; it asks for a [ParsedBook] and
 * gets one. The format decides the parser, and this object is where that
 * decision lives — so a new format is one registration, not a switch in
 * every caller.
 *
 * ## Formats this build cannot read
 *
 * [BookFormat.CBR] is recognised but not readable, and gets its own answer
 * ([ParseError.FORMAT_NOT_SUPPORTED]) rather than being mistaken for a corrupt
 * file:
 *
 *  - **CBR** needs a RAR decompressor; every implementation of one is under
 *    the UnRAR restriction, and the native ones also need a 16 KB-aligned
 *    build (see `engine/image/RarExtractor`).
 *  - **CHM** is readable since the P0-2 补强 card: `engine/chm` implements
 *    the ITSF/ITSP directory and the LZX decompressor in pure Kotlin, so
 *    [ChmBookParser] handles it like the other markup formats.
 */
object BookParsers {

    /** The parsers, in the order they are consulted. */
    private val parsers: List<BookParser> = listOf(
        EpubBookParser,
        MobiBookParser,
        TextBookParser,
        ComicBookParser,
        MarkupBookParser,
        ChmBookParser,
    )

    /**
     * The parser for [format], or null when this build cannot read it.
     *
     * @param pdfParser the host-injected PDF parser; PDF needs the platform
     *   to read it, so it cannot be one of the built-in ones.
     */
    fun parserFor(format: BookFormat, pdfParser: BookParser? = null): BookParser? {
        // PDF first: it is the only format whose parser is host-supplied.
        if (format == BookFormat.PDF) return pdfParser
        if (!format.isNativelyReadable) return null
        return parsers.firstOrNull { it.supports(format) }
    }

    /**
     * Parse [file] as [format].
     *
     * @param pdfParser the host-injected PDF parser (see [parserFor]).
     */
    fun parse(
        file: File,
        format: BookFormat,
        pdfParser: BookParser? = null,
    ): ParseResult {
        val parser = parserFor(format, pdfParser)
            ?: return ParseResult.Failure(ParseError.FORMAT_NOT_SUPPORTED)
        return parser.parse(file)
    }

    /**
     * Parse [file], detecting the format first.
     *
     * The detection reads only the head of the file, so a folder of
     * candidates can be classified without copying any of them.
     */
    fun parseDetected(
        file: File,
        pdfParser: BookParser? = null,
    ): ParseResult {
        val detection = BookFormat.detect(file.name, null) { file.inputStream() }
        val format = when (detection) {
            is FormatDetection.Supported -> detection.format
            is FormatDetection.Unsupported -> return ParseResult.Failure(ParseError.FORMAT_NOT_SUPPORTED)
            FormatDetection.Unknown -> return ParseResult.Failure(ParseError.UNKNOWN)
        }
        return parse(file, format, pdfParser)
    }
}
