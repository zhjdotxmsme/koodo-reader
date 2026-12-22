package com.koodoreader.core.importer

import java.io.File
import java.io.InputStream
import java.util.Locale

/**
 * Public entry point for book-format detection (module ①).
 *
 * ## Detection order
 *
 *  1. **Content magic** — never trust the file name: a `.epub` that is really
 *     a ZIP of Word XML is a DOCX, a `.bin` with a PalmDB `BOOKMOBI` header is
 *     a MOBI, and a ZIP with `META-INF/container.xml` or a `.opf` entry is an
 *     EPUB even when its `mimetype` entry is missing (broken packagers are
 *     common in the wild).
 *  2. **Extension / MIME** — only for containers whose content cannot be
 *     sniffed cheaply (and for plain text).
 *
 * The underlying detector is [FormatDetector]; this facade exists so callers
 * (and the [FormatParser] contract in the spec) do not reach into the
 * module-internal implementation.
 */
object BookFormatDetector {

    /**
     * Detect the format of a candidate book.
     *
     * The stream factory is called multiple times (header probe + ZIP walk),
     * so it must return a fresh stream on every call.
     */
    fun detect(
        name: String?,
        mime: String?,
        openStream: () -> InputStream,
    ): FormatDetection = FormatDetector.detect(name, mime, openStream)

    /** Detect a file on disk (extension + content). */
    fun detect(file: File): FormatDetection =
        FormatDetector.detect(file.name, null) { file.inputStream() }

    /**
     * Whether [extension] (with or without a leading dot) is a format this
     * build can read. Mirrors the importer whitelist: recognised-but-unreadable
     * formats such as CBR answer `false`.
     */
    fun supports(extension: String): Boolean {
        val ext = extension.trim().trimStart('.').lowercase(Locale.ROOT)
        if (ext.isEmpty()) return false
        return BookFormat.entries.firstOrNull { it.extension == ext }?.isNativelyReadable == true
    }
}

/**
 * Format-agnostic parser contract from the spec: a parser advertises which
 * extensions it handles and turns a file into a [ParsedBook].
 *
 * The importer's existing [BookParser] is the synchronous, typed-result
 * counterpart used by [BookParsers]; this interface is the small adapter
 * surface for callers that dispatch on extension. Implementations may throw
 * [IllegalArgumentException] for a file they cannot parse — [EpubBookParser]
 * itself reports failures through [ParseResult] and never throws.
 */
interface FormatParser {
    fun supports(ext: String): Boolean

    fun parse(file: File): ParsedBook
}

/**
 * [FormatParser] adapter over [EpubBookParser].
 *
 * Throws [IllegalArgumentException] with the failure reason when the book
 * cannot be parsed (callers of [FormatParser] expect a value or an exception;
 * callers that want the typed result use [EpubBookParser.parse]).
 */
object EpubFormatParser : FormatParser {

    private val extensions = setOf("epub")

    override fun supports(ext: String): Boolean =
        ext.trim().trimStart('.').lowercase(Locale.ROOT) in extensions

    override fun parse(file: File): ParsedBook = when (val result = EpubBookParser.parse(file)) {
        is ParseResult.Success -> result.book
        is ParseResult.Failure -> throw IllegalArgumentException(
            "EPUB parse failed: ${result.reason}",
        )
    }
}
