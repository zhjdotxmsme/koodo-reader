package com.koodoreader.core.importer

import java.io.File

/**
 * Parses a book file into the common [ParsedBook] shape.
 *
 * ## Why a parser and not a switch
 *
 * Every format needs its own knowledge — how a ZIP is laid out, how a PalmDB
 * is sliced, how a charset is guessed. The point of this interface is that
 * **none of that knowledge leaks into the reader**: the reader asks for a
 * directory and gets one, whatever the book is.
 *
 * Implementations are registered in [BookParsers], which picks one by format.
 *
 * ## Failure
 *
 * A parser never throws for a book it cannot read. It returns
 * [ParseResult.Failure] with the reason, so the caller can tell the user
 * *why* the book did not open instead of "could not parse".
 */
interface BookParser {

    /** Whether this parser handles [format]. */
    fun supports(format: BookFormat): Boolean

    /**
     * Parse [file].
     *
     * @return the parsed book, or the reason it could not be parsed.
     */
    fun parse(file: File): ParseResult
}

/** The outcome of parsing a book. */
sealed interface ParseResult {
    data class Success(val book: ParsedBook) : ParseResult

    data class Failure(val reason: ParseError) : ParseResult
}

/** Why a book could not be parsed. */
enum class ParseError {
    /** The container is not readable at all (truncated, not an archive). */
    CORRUPTED,

    /** The book is DRM-protected. */
    DRM_PROTECTED,

    /** The format is recognised but this build cannot read it. */
    FORMAT_NOT_SUPPORTED,

    /** The text could not be decoded with any candidate charset. */
    ENCODING_UNSUPPORTED,

    /** The book parsed, but it has no readable content. */
    EMPTY,

    /** Anything not classified above. */
    UNKNOWN,
}
