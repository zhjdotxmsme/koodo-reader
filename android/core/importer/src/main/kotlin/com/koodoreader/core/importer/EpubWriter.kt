package com.koodoreader.core.importer

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Writes a minimal but spec-valid EPUB (D-EDIT-03 repack).
 *
 * ## What it produces
 *
 *  - `mimetype` — FIRST entry, **STORED (uncompressed)**, as EPUB requires;
 *  - `META-INF/container.xml` → points at the OPF;
 *  - `OEBPS/content.opf` — metadata + manifest (cover, nav, every chapter, the NCX) +
 *    a linear spine in chapter order;
 *  - `OEBPS/nav.xhtml` — EPUB3 navigation document (`properties="nav"`);
 *  - `OEBPS/toc.ncx` — EPUB2 navigation, so the directory works everywhere;
 *  - `OEBPS/cover.{ext}` — cover image, when one is supplied;
 *  - `OEBPS/chapter-N.xhtml` — one minimal XHTML per chapter, paragraphs split
 *    on blank lines, XML-escaped.
 *
 * ## What it does NOT carry
 *
 * Author CSS, fonts and chapter images of a source book are not copied here:
 * the editor edits *text*, and the output is a clean text-only EPUB (the reader
 * renders it through the same text pipeline as any other book). Cover and core
 * metadata are preserved when supplied.
 *
 * The result re-opens through the normal import pipeline and [EpubSpine] —
 * that round-trip is the acceptance test ([EpubWriterTest]).
 */
object EpubWriter {

    /** One output chapter: its display title and plain-text body. */
    data class Chapter(val title: String, val body: String)

    /**
     * Writes [chapters] as a new EPUB to [out] (parents created).
     *
     * @param author optional creator; omitted from the OPF when null/blank.
     * @param language optional `dc:language` (e.g. "zh-CN"); defaults to "und".
     * @param identifier optional stable identifier (ISBN/UUID); a random UUID
     *   is generated when none is supplied.
     * @param cover optional cover image; written into the manifest with
     *   `properties="cover-image"`.
     */
    fun write(
        out: File,
        title: String,
        author: String?,
        chapters: List<Chapter>,
        language: String? = null,
        identifier: String? = null,
        cover: BookCover? = null,
    ) {
        require(chapters.isNotEmpty()) { "an EPUB needs at least one chapter" }
        out.parentFile?.mkdirs()

        val lang = language?.takeIf { it.isNotBlank() } ?: "und"
        val uid = identifier?.takeIf { it.isNotBlank() }
            ?: "urn:uuid:${UUID.randomUUID()}"
        val modified = utcNow()

        fun chapterHref(index: Int) = "chapter-${index + 1}.xhtml"
        val coverHref = cover?.let { "cover.${it.extension}" }

        val manifest = buildString {
            coverHref?.let {
                appendLine(
                    """    <item id="cover" href="$it" media-type="${mediaTypeOf(cover.extension)}" properties="cover-image"/>""",
                )
            }
            appendLine("""    <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>""")
            appendLine("""    <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>""")
            chapters.indices.forEach { i ->
                appendLine(
                    """    <item id="chapter${i + 1}" href="${chapterHref(i)}" media-type="application/xhtml+xml"/>""",
                )
            }
        }.trimEnd()

        val spine = chapters.indices.joinToString("\n") { i ->
            """    <itemref idref="chapter${i + 1}"/>"""
        }

        val ncxPoints = chapters.indices.joinToString("\n") { i ->
            """    <navPoint id="nav${i + 1}" playOrder="${i + 1}">
      <navLabel><text>${escape(chapters[i].title)}</text></navLabel>
      <content src="${chapterHref(i)}"/>
    </navPoint>"""
        }

        val navItems = chapters.indices.joinToString("\n") { i ->
            """        <li><a href="${chapterHref(i)}">${escape(chapters[i].title)}</a></li>"""
        }

        val creatorLine = author?.takeIf { it.isNotBlank() }
            ?.let { "\n    <dc:creator>${escape(it)}</dc:creator>" } ?: ""

        val container = """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles>
    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
  </rootfiles>
</container>"""

        val opf = """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="bookid" xml:lang="$lang">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
    <dc:identifier id="bookid">${escape(uid)}</dc:identifier>
    <dc:title>${escape(title)}</dc:title>$creatorLine
    <dc:language>$lang</dc:language>
    <meta property="dcterms:modified">$modified</meta>
  </metadata>
  <manifest>
$manifest
  </manifest>
  <spine toc="ncx">
$spine
  </spine>
</package>"""

        val ncx = """<?xml version="1.0" encoding="UTF-8"?>
<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
  <head><meta name="dtb:uid" content="${escape(uid)}"/></head>
  <docTitle><text>${escape(title)}</text></docTitle>
  <navMap>
$ncxPoints
  </navMap>
</ncx>"""

        val nav = """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" xml:lang="$lang">
<head><title>${escape(title)}</title></head>
<body>
  <nav epub:type="toc">
    <ol>
$navItems
    </ol>
  </nav>
</body>
</html>"""

        out.parentFile?.mkdirs()
        ZipOutputStream(out.outputStream()).use { zos ->
            // mimetype: first entry, STORED (uncompressed), per the EPUB spec.
            // STORED requires size, compressedSize AND crc up front.
            val mimeBody = "application/epub+zip".toByteArray(Charsets.US_ASCII)
            val mime = ZipEntry("mimetype").apply {
                method = ZipEntry.STORED
                size = mimeBody.size.toLong()
                compressedSize = mimeBody.size.toLong()
                crc = java.util.zip.CRC32().apply { update(mimeBody) }.value
            }
            zos.putNextEntry(mime)
            zos.write(mimeBody)
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("META-INF/container.xml"))
            zos.write(container.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("OEBPS/content.opf"))
            zos.write(opf.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("OEBPS/toc.ncx"))
            zos.write(ncx.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("OEBPS/nav.xhtml"))
            zos.write(nav.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            coverHref?.let {
                zos.putNextEntry(ZipEntry("OEBPS/$it"))
                zos.write(cover.bytes)
                zos.closeEntry()
            }

            chapters.forEachIndexed { i, chapter ->
                zos.putNextEntry(ZipEntry("OEBPS/${chapterHref(i)}"))
                zos.write(chapterXhtml(chapter.title, chapter.body, lang).toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
    }

    /** Minimal XHTML for one chapter: the title as an h1, paragraphs split on blank lines. */
    private fun chapterXhtml(title: String, body: String, language: String): String {
        val paragraphs = body.split(Regex("\n\r?\n"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n") { "  <p>${escape(it)}</p>" }
            .ifEmpty { "  <p></p>" }
        return """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xml:lang="$language">
<head><title>${escape(title)}</title></head>
<body>
  <h1>${escape(title)}</h1>
$paragraphs
</body>
</html>"""
    }

    /** Media type for a cover extension. */
    private fun mediaTypeOf(extension: String): String = when (extension.lowercase(Locale.ROOT)) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "svg" -> "image/svg+xml"
        "webp" -> "image/webp"
        else -> "image/jpeg"
    }

    /** Current UTC timestamp in EPUB `dcterms:modified` format. */
    private fun utcNow(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date())
    }

    /** XML escape for element text and attribute values. */
    private fun escape(s: String): String = buildString(s.length) {
        for (c in s) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(c)
            }
        }
    }
}
