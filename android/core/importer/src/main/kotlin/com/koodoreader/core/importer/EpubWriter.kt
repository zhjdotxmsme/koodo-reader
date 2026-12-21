package com.koodoreader.core.importer

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Writes a minimal but spec-valid EPUB (D-EDIT-03 repack).
 *
 * ## What it produces
 *
 *  - `mimetype` — FIRST entry, **STORED (uncompressed)**, as EPUB requires;
 *  - `META-INF/container.xml` → points at the OPF;
 *  - `OEBPS/content.opf` — metadata + manifest (every chapter, the NCX) +
 *    a linear spine in chapter order;
 *  - `OEBPS/toc.ncx` — EPUB2 navigation, so the directory works everywhere;
 *  - `OEBPS/chapter-N.xhtml` — one minimal XHTML per chapter, paragraphs split
 *    on newlines, XML-escaped.
 *
 * ## What it does NOT carry
 *
 * Images, stylesheets and fonts of a source book are not copied here: the
 * editor edits *text*, and the output is a clean text-only EPUB (the reader
 * renders it through the same text pipeline as any other book). Cover and
 * metadata are taken from the arguments.
 *
 * The result re-opens through the normal import pipeline and [EpubSpine] —
 * that round-trip is the acceptance test ([EpubWriterTest]).
 */
object EpubWriter {

    /** One output chapter: its display title and plain-text body. */
    data class Chapter(val title: String, val body: String)

    /**
     * Writes [chapters] as a new EPUB to [out] (parents created).
     * @param author optional creator; omitted from the OPF when null/blank.
     */
    fun write(out: File, title: String, author: String?, chapters: List<Chapter>) {
        require(chapters.isNotEmpty()) { "an EPUB needs at least one chapter" }
        out.parentFile?.mkdirs()

        fun chapterHref(index: Int) = "chapter-${index + 1}.xhtml"

        val manifest = chapters.indices.joinToString("\n") { i ->
            """    <item id="chapter${i + 1}" href="${chapterHref(i)}" media-type="application/xhtml+xml"/>"""
        }
        val spine = chapters.indices.joinToString("\n") { i ->
            """    <itemref idref="chapter${i + 1}"/>"""
        }
        val ncxPoints = chapters.indices.joinToString("\n") { i ->
            """    <navPoint id="nav${i + 1}" playOrder="${i + 1}">
      <navLabel><text>${escape(chapters[i].title)}</text></navLabel>
      <content src="${chapterHref(i)}"/>
    </navPoint>"""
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
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="bookid" xml:lang="und">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
    <dc:identifier id="bookid">urn:koodo:${escape(title)}-${chapters.size}</dc:identifier>
    <dc:title>${escape(title)}</dc:title>$creatorLine
    <meta property="dcterms:modified">2026-01-01T00:00:00Z</meta>
  </metadata>
  <manifest>
    <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
$manifest
  </manifest>
  <spine toc="ncx">
$spine
  </spine>
</package>"""

        val ncx = """<?xml version="1.0" encoding="UTF-8"?>
<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
  <head><meta name="dtb:uid" content="urn:koodo:${escape(title)}-${chapters.size}"/></head>
  <docTitle><text>${escape(title)}</text></docTitle>
  <navMap>
$ncxPoints
  </navMap>
</ncx>"""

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

            chapters.forEachIndexed { i, chapter ->
                zos.putNextEntry(ZipEntry("OEBPS/${chapterHref(i)}"))
                zos.write(chapterXhtml(chapter.title, chapter.body).toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
    }

    /** Minimal XHTML for one chapter: the title as an h1, paragraphs from lines. */
    private fun chapterXhtml(title: String, body: String): String {
        val paragraphs = body.split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n") { "  <p>${escape(it)}</p>" }
            .ifEmpty { "  <p></p>" }
        return """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xml:lang="und">
<head><title>${escape(title)}</title></head>
<body>
  <h1>${escape(title)}</h1>
$paragraphs
</body>
</html>"""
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
