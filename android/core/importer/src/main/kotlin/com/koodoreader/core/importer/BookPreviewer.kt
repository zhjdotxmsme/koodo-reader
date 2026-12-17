package com.koodoreader.core.importer

import com.koodoreader.core.archive.ZipArchives
import java.io.File
import java.io.InputStream

/**
 * A cheap look at a book **before** it is imported.
 *
 * Reads only what a preview needs — the format, and for EPUB the OPF metadata —
 * so a folder of 1000 candidates can be listed without copying or fully parsing
 * a single one. Every field except [format] may be absent: a preview that
 * cannot read metadata falls back to the file name, which is exactly what the
 * import itself does when metadata is missing.
 */
data class BookPreview(
    val name: String,
    val format: BookFormat?,
    val title: String?,
    val author: String?,
    val publisher: String?,
    val description: String?,
    val sizeBytes: Long?,
    /** False when metadata could not be read and the file name is the fallback. */
    val metadataResolved: Boolean,
) {
    /** Title to show: real metadata when available, else the file name. */
    val displayTitle: String
        get() = title?.takeIf { it.isNotBlank() } ?: BookRules.bookNameFromFile(name)
}

/**
 * Preview a candidate without importing it (the "smart import" entry point).
 *
 * ## Why this is not the import path
 *
 * Importing copies the file into private storage and commits a row. A preview
 * must do neither — the user is still deciding. So this reads the source stream
 * directly and only as far as it must:
 *
 *  - **EPUB**: opens the zip, reads `META-INF/container.xml` → the OPF, and
 *    takes `dc:title` / `dc:creator` / `dc:description` / `dc:publisher`. No
 *    cover, no spine, no chapter text. Metadata lives in the OPF's head, so the
 *    read stops there in practice.
 *  - **Everything else**: [FormatDetector] reads an 8 KiB header and nothing
 *    more. Title/author stay null and the UI shows the file name.
 *
 * A stream that cannot be opened (revoked grant, deleted document) yields a
 * preview with [BookPreview.metadataResolved] `false` rather than an exception:
 * a file that vanished between listing and previewing is a normal outcome when
 * scanning a folder, not a crash.
 */
object BookPreviewer {

    /** Bytes [FormatDetector] needs; kept in sync with the detector's own read. */
    private const val HEADER_BYTES = 8192

    /**
     * Preview [name] by reading from [openStream].
     *
     * @param size known file size, when the source can report it.
     * @param mime the source's declared MIME type, when it has one.
     */
    fun preview(
        name: String,
        openStream: () -> InputStream,
        size: Long? = null,
        mime: String? = null,
    ): BookPreview {
        val detection = runCatching { BookFormat.detect(name, mime, openStream) }.getOrNull()
        val format = when (detection) {
            is FormatDetection.Supported -> detection.format
            is FormatDetection.Unsupported -> detection.format
            else -> null
        }
        if (format == BookFormat.EPUB) {
            epubPreview(name, openStream, size)?.let { return it }
        }
        return BookPreview(
            name = name,
            format = format,
            title = null,
            author = null,
            publisher = null,
            description = null,
            sizeBytes = size,
            metadataResolved = false,
        )
    }

    /** Preview an already-copied file (Wi-Fi upload, cached intent). */
    fun preview(file: File): BookPreview = preview(
        name = file.name,
        openStream = { file.inputStream() },
        size = file.length().takeIf { it > 0 },
        mime = null,
    )

    /**
     * EPUB metadata without a full parse.
     *
     * The archive is opened twice at most (detection already consumed one
     * stream), and only the OPF is read. Failing to find one is not an error —
     * the caller falls back to the file name, same as the import path does.
     */
    private fun epubPreview(
        name: String,
        openStream: () -> InputStream,
        size: Long?,
    ): BookPreview? {
        val metadata = runCatching {
            // Spool to a temp file: the zip facade needs random access, and a
            // SAF stream is forward-only. The preview must not write into the
            // books directory — nothing is imported yet.
            val temp = File.createTempFile("koodo-preview-", ".epub")
            try {
                openStream().use { input ->
                    temp.outputStream().use { output -> input.copyTo(output) }
                }
                readOpfMetadata(temp)
            } finally {
                temp.delete()
            }
        }.getOrNull() ?: return null

        return BookPreview(
            name = name,
            format = BookFormat.EPUB,
            title = metadata.title,
            author = metadata.creator,
            publisher = metadata.publisher,
            description = metadata.description,
            sizeBytes = size,
            metadataResolved = metadata.title != null || metadata.creator != null,
        )
    }

    private fun readOpfMetadata(file: File): EpubMetadata {
        ZipArchives.open(file).use { archive ->
            val container = archive.entry("META-INF/container.xml")
                ?.let { archive.readBytes(it.name).toString(Charsets.UTF_8) }
            val opfPath = container
                ?.let { Regex("""full-path\s*=\s*["']([^"']+)["']""").find(it)?.groupValues?.get(1) }
                ?: archive.names().firstOrNull { it.endsWith(".opf", ignoreCase = true) }
                ?: throw IllegalArgumentException("EPUB without an OPF package document")
            val opfXml = archive.entry(opfPath)
                ?.let { archive.readBytes(it.name).toString(Charsets.UTF_8) }
                ?: throw IllegalArgumentException("OPF entry unreadable: $opfPath")
            return EpubMetadata(
                title = opfValue(opfXml, "title"),
                creator = opfValue(opfXml, "creator"),
                description = opfValue(opfXml, "description"),
                publisher = opfValue(opfXml, "publisher"),
            )
        }
    }

    /**
     * `dc:<tag>` element text, in either the element form or the EPUB2
     * `<meta name="dc:title" content="…">` form.
     */
    private fun opfValue(opfXml: String, tag: String): String? {
        val element = Regex("""(?is)<(?:[\w.-]+:)?$tag\b[^>]*>(.*?)</(?:[\w.-]+:)?$tag\s*>""")
            .find(opfXml)?.groupValues?.get(1)
        val meta = Regex("""(?is)<meta\b[^>]*name\s*=\s*["']dc:$tag["'][^>]*>""")
            .find(opfXml)
            ?.value
            ?.let { Regex("""content\s*=\s*["']([^"']*)["']""").find(it)?.groupValues?.get(1) }
        return (element ?: meta)
            ?.replace(Regex("(?s)<[^>]*>"), "")
            ?.replace(Regex("[\\s\\u00A0]+"), " ")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }
}
