package com.koodoreader.reader.shell

import com.koodoreader.core.importer.ImportError

/**
 * The user-facing wording for each [ImportError].
 *
 * The point of the typed error is that the reader learns **what** went wrong,
 * not just that something did. "The file is DRM-protected" tells the user
 * nothing can be done; "the file is corrupted" tells them to try another copy;
 * "CBR is not supported by this build" tells them to unzip it first.
 *
 * Kept next to the UI (not in `core/importer`) so the importer stays free of
 * presentation concerns and the strings can be localised.
 *
 * The wording is looked up through a [translate] function rather than baked
 * in, so the message follows the app's language. The keys are the English
 * sentences themselves, which is the convention in this app's locale files.
 */
object ImportErrorMessages {

    /** The locale key for each error. */
    private fun keyOf(error: ImportError): String = when (error) {
        ImportError.ENCODING_UNSUPPORTED ->
            "The text encoding of this file could not be recognised"
        ImportError.FILE_CORRUPTED ->
            "This file is corrupted and cannot be read"
        ImportError.DRM_ENCRYPTED ->
            "This book is DRM-protected and cannot be read"
        ImportError.MEMORY_LIMIT ->
            "There is not enough free space to import this book"
        ImportError.PERMISSION_LOST ->
            "Access to this file was lost — it may have been moved or deleted"
        ImportError.BROKEN_TOC ->
            "This book's table of contents could not be read"
        ImportError.FORMAT_NOT_SUPPORTED ->
            "This format is not supported by this build"
        ImportError.UNKNOWN_FORMAT ->
            "This file is not a book format the app knows"
        ImportError.UNKNOWN ->
            "The book could not be imported"
    }

    /**
     * The message for [error].
     *
     * @param translate looks a locale key up in the current language.
     * @param detail an optional extra line (the pipeline's own wording), shown
     *   as secondary text when it adds something.
     */
    fun message(
        error: ImportError,
        translate: (String) -> String,
        detail: String = "",
    ): String {
        val head = translate(keyOf(error))
        return if (detail.isNotBlank() && detail != head) "$head\n$detail" else head
    }

    /**
     * A short label for a batch summary — "3 DRM-protected" rather than three
     * repetitions of the full sentence.
     *
     * These are short enough to read as a category, so they are kept as plain
     * strings rather than locale keys.
     */
    fun shortLabel(error: ImportError): String = when (error) {
        ImportError.ENCODING_UNSUPPORTED -> "unsupported encoding"
        ImportError.FILE_CORRUPTED -> "corrupted"
        ImportError.DRM_ENCRYPTED -> "DRM-protected"
        ImportError.MEMORY_LIMIT -> "not enough space"
        ImportError.PERMISSION_LOST -> "access lost"
        ImportError.BROKEN_TOC -> "broken contents"
        ImportError.FORMAT_NOT_SUPPORTED -> "unsupported format"
        ImportError.UNKNOWN_FORMAT -> "unknown format"
        ImportError.UNKNOWN -> "failed"
    }
}
