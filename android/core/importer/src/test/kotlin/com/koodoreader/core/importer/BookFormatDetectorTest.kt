package com.koodoreader.core.importer

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Module ① `BookFormatDetector`: content beats extension, broken EPUBs
 * (missing `mimetype`) are still recognised, and the [FormatParser] adapter
 * hands back a [ParsedBook] or throws with the typed failure reason.
 */
class BookFormatDetectorTest {

    @TempDir
    lateinit var dir: File

    private fun zip(entries: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            for ((name, content) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun `epub without a mimetype entry is still detected by its container`() {
        val bytes = zip(
            mapOf(
                "META-INF/container.xml" to
                    """<container><rootfiles><rootfile full-path="content.opf"/></rootfiles></container>""",
                "content.opf" to
                    """<package version="3.0"><manifest><item id="c" href="c.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="c"/></spine></package>""",
                "c.xhtml" to "<html><body><p>x</p></body></html>",
            ),
        )
        val detected = BookFormatDetector.detect("broken.epub", null) { bytes.inputStream() }
        assertEquals(FormatDetection.Supported(BookFormat.EPUB), detected)
    }

    @Test
    fun `epub with a misplaced mimetype and only an opf is detected`() {
        val bytes = zip(
            mapOf(
                "OEBPS/content.opf" to "<package><manifest/><spine/></package>",
            ),
        )
        val detected = BookFormatDetector.detect("book.zip", "application/zip") { bytes.inputStream() }
        assertEquals(FormatDetection.Supported(BookFormat.EPUB), detected)
    }

    @Test
    fun `content wins over a misleading extension`() {
        val pdf = "%PDF-1.7\n".toByteArray()
        val detected = BookFormatDetector.detect("book.epub", null) { pdf.inputStream() }
        assertEquals(FormatDetection.Supported(BookFormat.PDF), detected)
    }

    @Test
    fun `supports follows the natively readable whitelist`() {
        assertTrue(BookFormatDetector.supports("epub"))
        assertTrue(BookFormatDetector.supports(".EPUB"))
        assertTrue(BookFormatDetector.supports("azw3"))
        assertFalse(BookFormatDetector.supports("cbr"))
        assertFalse(BookFormatDetector.supports(""))
    }

    @Test
    fun `epub format parser adapter returns a parsed book`() {
        val file = File(dir, "adapter.epub")
        file.writeBytes(
            zip(
                mapOf(
                    "mimetype" to "application/epub+zip",
                    "META-INF/container.xml" to
                        """<container><rootfiles><rootfile full-path="content.opf"/></rootfiles></container>""",
                    "content.opf" to
                        """<package version="3.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Adapter</dc:title></metadata><manifest><item id="c1" href="ch1.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="c1"/></spine></package>""",
                    "ch1.xhtml" to "<html><body><p>One.</p></body></html>",
                ),
            ),
        )
        assertTrue(EpubFormatParser.supports("epub"))
        val book = EpubFormatParser.parse(file)
        assertEquals("Adapter", book.metadata.name)
        assertEquals(listOf("ch1.xhtml"), book.spine)
    }

    @Test
    fun `epub format parser adapter throws for a non-epub`() {
        val file = File(dir, "bad.epub").apply { writeText("plain text") }
        assertThrows<IllegalArgumentException> { EpubFormatParser.parse(file) }
    }
}
