package com.koodoreader.core.importer

import java.io.InputStream
import java.util.Locale

/**
 * A book container format the importer *recognises*.
 *
 * ## Recognition is not support
 *
 * [CBR] is a recognised format this app cannot natively read yet.
 * It stays out of [BookRules.BOOK_EXTENSIONS] (the import whitelist) and
 * [FormatDetector] still refuses it, so no existing behaviour changes — the
 * difference is that the refusal now carries a *typed* [ImportError] instead of
 * a bare string, and the UI can tell the user what to do about it.
 *
 *  - **CBR** (RAR): native decompression needs unrar / libunrar / the RAR half
 *    of 7-Zip-JBinding, all under the UnRAR restriction (not OSI-approved, and
 *    it forbids using the code to build a RAR compressor). Shipping it inside an
 *    AGPL-3.0 app needs a separate legal decision, plus an NDK r27+ build with
 *    16 KB page alignment. See `engine/image/RarExtractor.kt` for the full
 *    reasoning and the hand-off checklist.
 *  - **CHM**: readable since the P0-2 补强 card — `engine/chm` parses the
 *    ITSF/ITSP directory and decompresses the LZX section in pure Kotlin
 *    (no 7-Zip-JBinding, no 16 KB-page `.so`). The desktop app has no CHM
 *    parser, so `.chm` stays out of the *desktop* import list on purpose
 *    (see `scripts/check-import-rules.js`, NATIVE_ONLY).
 */
enum class BookFormat(val extension: String, val mime: String) {
    EPUB("epub", "application/epub+zip"),
    PDF("pdf", "application/pdf"),
    TXT("txt", "text/plain"),
    MOBI("mobi", "application/x-mobipocket-ebook"),
    AZW3("azw3", "application/vnd.amazon.ebook"),
    AZW("azw", "application/vnd.amazon.ebook"),
    HTM("htm", "text/html"),
    HTML("html", "text/html"),
    XML("xml", "application/xml"),
    XHTML("xhtml", "application/xhtml+xml"),
    MHTML("mhtml", "message/rfc822"),
    DOCX("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    MD("md", "text/markdown"),
    FB2("fb2", "application/x-fictionbook+xml"),
    CBZ("cbz", "application/x-cbz"),
    CBT("cbt", "application/x-cbt"),
    CB7("cb7", "application/x-cb7"),

    /** Recognised, not natively readable — see the class doc. */
    CBR("cbr", "application/x-cbr"),

    /** Natively readable via `:engine:chm` (ITSF/ITSP + LZX, pure Kotlin). */
    CHM("chm", "application/vnd.ms-htmlhelp");

    /**
     * Whether this build can actually read the format.
     *
     * `false` means "the importer recognises it and can tell the user why it is
     * refused"; it does **not** mean "unknown file".
     */
    val isNativelyReadable: Boolean
        get() = this != CBR

    companion object {
        fun detect(name: String?, mime: String?, openStream: () -> InputStream): FormatDetection =
            FormatDetector.detect(name, mime, openStream)

        /** Format for a file extension, or null when the extension is unknown. */
        fun ofExtension(name: String?): BookFormat? {
            val ext = name?.substringAfterLast('.', "")?.lowercase(Locale.ROOT).orEmpty()
            if (ext.isEmpty()) return null
            return entries.firstOrNull { it.extension == ext }
        }

        /** Format for the desktop `books.format` column value ("EPUB"), or null. */
        fun ofColumnValue(value: String?): BookFormat? {
            val normalized = value?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (normalized.isEmpty()) return null
            return entries.firstOrNull { it.extension == normalized }
        }
    }
}

sealed interface FormatDetection {
    data class Supported(val format: BookFormat) : FormatDetection

    /**
     * A format the importer recognises but this build cannot read.
     *
     * [format] is set whenever the format is identifiable (so the caller can
     * offer a concrete suggestion), and null only for a genuinely foreign
     * container.
     */
    data class Unsupported(val reason: String, val format: BookFormat? = null) : FormatDetection

    data object Unknown : FormatDetection
}
