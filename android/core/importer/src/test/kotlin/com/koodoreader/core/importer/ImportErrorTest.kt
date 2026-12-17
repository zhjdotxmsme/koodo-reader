package com.koodoreader.core.importer

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The public import contract: typed errors, the domain model, the preview and
 * the statistics.
 *
 * These are the parts the UI depends on. A regression here means the reader
 * shows "import failed" instead of telling the user what actually went wrong.
 */
class ImportErrorTest {

    // ---- ImportError mapping --------------------------------------------

    @Test
    fun `typed failures map to their public error`() {
        assertEquals(
            ImportError.DRM_ENCRYPTED,
            ImportFailure.DrmProtected(2).toImportError(),
        )
        assertEquals(
            ImportError.ENCODING_UNSUPPORTED,
            ImportFailure.EncodingUndecodable(listOf("GBK")).toImportError(),
        )
        assertEquals(
            ImportError.FILE_CORRUPTED,
            ImportFailure.Corrupted("truncated").toImportError(),
        )
        assertEquals(
            ImportError.PERMISSION_LOST,
            ImportFailure.PermissionLost("grant revoked").toImportError(),
        )
        assertEquals(
            ImportError.BROKEN_TOC,
            ImportFailure.BrokenToc("no nav").toImportError(),
        )
        assertEquals(
            ImportError.MEMORY_LIMIT,
            ImportFailure.InsufficientSpace(100, 10).toImportError(),
        )
    }

    @Test
    fun `a refused format is not reported as corruption`() {
        // CBR is recognised but unreadable: saying "corrupted" would send
        // the user hunting for a problem that does not exist.
        assertEquals(
            ImportError.FORMAT_NOT_SUPPORTED,
            ImportFailure.Unsupported("CBR", BookFormat.CBR).toImportError(),
        )
        assertEquals(ImportError.UNKNOWN_FORMAT, ImportFailure.Unknown.toImportError())
    }

    @Test
    fun `io failures are classified from the message`() {
        assertEquals(
            ImportError.PERMISSION_LOST,
            ImportFailure.Io("Permission denied by the system").toImportError(),
        )
        assertEquals(
            ImportError.FILE_CORRUPTED,
            ImportFailure.Io("not a readable EPUB zip").toImportError(),
        )
        // An unrecognised message must not be guessed at.
        assertEquals(ImportError.UNKNOWN, ImportFailure.Io("something odd").toImportError())
    }

    // ---- BookFormat ------------------------------------------------------

    @Test
    fun `cbr is recognised but not readable`() {
        assertNotNull(BookFormat.entries.firstOrNull { it.extension == "cbr" })
        assertNotNull(BookFormat.entries.firstOrNull { it.extension == "chm" })
        assertEquals(false, BookFormat.CBR.isNativelyReadable)
        assertEquals(true, BookFormat.CHM.isNativelyReadable)
        // Everything else is readable.
        for (format in BookFormat.entries) {
            if (format == BookFormat.CBR) continue
            assertTrue(format.isNativelyReadable, "${format.extension} should be readable")
        }
    }

    @Test
    fun `the import whitelist excludes only cbr`() {
        assertTrue("cbr" !in BookRules.BOOK_EXTENSIONS)
        assertTrue("chm" in BookRules.BOOK_EXTENSIONS)
        // …but the MIME map still knows CBR, so an OS intent can be accepted
        // and then refused with a reason.
        assertEquals("application/x-cbr", BookRules.RECOGNISED_MIME_BY_EXT["cbr"])
        assertEquals("application/vnd.ms-htmlhelp", BookRules.RECOGNISED_MIME_BY_EXT["chm"])
    }

    @Test
    fun `format lookup works by extension and by column value`() {
        assertEquals(BookFormat.EPUB, BookFormat.ofExtension("Book.EPUB"))
        assertEquals(BookFormat.EPUB, BookFormat.ofColumnValue("EPUB"))
        assertEquals(BookFormat.AZW3, BookFormat.ofColumnValue("azw3"))
        assertNull(BookFormat.ofExtension("readme"))
        assertNull(BookFormat.ofColumnValue(null))
    }

    // ---- Book domain model ----------------------------------------------

    @Test
    fun `a row maps to a domain book`() {
        val record = BookRecord(
            key = "1700000000123",
            name = "My Book",
            author = "Author",
            description = null,
            md5 = "abc",
            format = "EPUB",
            publisher = null,
            size = 100L,
            page = null,
            path = "/data/books/1700000000123.epub",
        )
        val book = BookMapper.toBook(record, totalChars = 1234, totalChapters = 7, createdAt = 99L)
        assertEquals("1700000000123", book.id)
        assertEquals(BookFormat.EPUB, book.format)
        assertEquals("My Book", book.title)
        assertEquals("Author", book.author)
        assertEquals("/data/books/1700000000123.epub", book.filePath)
        assertEquals(1234, book.totalChars)
        assertEquals(7, book.totalChapters)
        assertEquals(99L, book.createdAt)
    }

    @Test
    fun `a row without the enrichment columns still maps`() {
        val record = BookRecord(
            key = "k", name = null, author = null, description = null, md5 = "m",
            format = "EPUB", publisher = null, size = null, page = null,
            path = "/data/books/k.epub",
        )
        val book = BookMapper.toBook(record)
        assertEquals(0, book.totalChars)
        assertEquals(0, book.totalChapters)
        assertEquals(0L, book.createdAt)
        assertTrue(book.title.isNotBlank())
    }

    @Test
    fun `the domain model maps back to a row keeping the desktop columns`() {
        val book = Book(
            id = "k1",
            filePath = "/data/books/k1.epub",
            format = BookFormat.EPUB,
            title = "Title",
            author = "Author",
            coverPath = null,
            totalChars = 10,
            totalChapters = 2,
            createdAt = 5L,
        )
        val record = BookMapper.toRecord(book)
        assertEquals("k1", record.key)
        assertEquals("Title", record.name)
        assertEquals("EPUB", record.format)
        assertEquals("/data/books/k1.epub", record.path)
    }

    // ---- BookStats -------------------------------------------------------

    @Test
    fun `visible characters ignore whitespace and count entities as one`() {
        assertEquals(2, BookStats.countVisibleChars("a  b"))
        // A newline and a tab are whitespace: not counted.
        assertEquals(2, BookStats.countVisibleChars("a\n\tb"))
        // "&nbsp;" renders as a space: not counted at all.
        assertEquals(2, BookStats.countVisibleChars("a&nbsp;b"))
        // A real entity is one visible character, not its spelling length.
        assertEquals(1, BookStats.countVisibleChars("&amp;"))
        // "&amp;" is the ampersand itself: one visible character.
        assertEquals(3, BookStats.countVisibleChars("a&amp;b"))
        // A bare "&" that starts no entity is a literal character.
        assertEquals(3, BookStats.countVisibleChars("a&b"))
    }

    @Test
    fun `surrogate pairs count as one character`() {
        assertEquals(1, BookStats.countVisibleChars("𝄞"))
        assertEquals(2, BookStats.countVisibleChars("a𝄞"))
    }

    @Test
    fun `markup is stripped before counting`() {
        val xhtml = "<html><body><p>Hello</p><script>var x=1</script><p>World</p></body></html>"
        val visible = BookStats.stripMarkup(xhtml)
        // "Hello" (5) + "World" (5); the script body is gone.
        assertEquals(10, BookStats.countVisibleChars(visible))
    }

    @Test
    fun `chapter headings are detected in plain text`() {
        val text = """
            第一章 开始
            正文内容
            第二章 继续
            正文
            Chapter 3
            More text
        """.trimIndent()
        assertEquals(3, BookStats.countTextChapters(text))
    }

    // ---- BookPreviewer ---------------------------------------------------

    @Test
    fun `a plain text candidate previews with its format and no metadata`() {
        val preview = BookPreviewer.preview("notes.txt", { "hello".byteInputStream() }, size = 5)
        assertEquals(BookFormat.TXT, preview.format)
        assertEquals(false, preview.metadataResolved)
        assertEquals("notes", preview.displayTitle)
    }

    @Test
    fun `an epub candidate previews its opf metadata`() {
        val epub = epubBytes(
            title = "Preview Title",
            creator = "Preview Author",
            publisher = "Preview Press",
        )
        val preview = BookPreviewer.preview("book.epub", { epub.inputStream() }, size = epub.size.toLong())
        assertEquals(BookFormat.EPUB, preview.format)
        assertEquals("Preview Title", preview.title)
        assertEquals("Preview Author", preview.author)
        assertEquals("Preview Press", preview.publisher)
        assertTrue(preview.metadataResolved)
    }

    @Test
    fun `a preview of an unreadable source falls back to the file name`() {
        val preview = BookPreviewer.preview("gone.epub", { throw java.io.IOException("revoked") })
        assertEquals("gone", preview.displayTitle)
        assertEquals(false, preview.metadataResolved)
    }

    // ---- ImportDiagnostics ------------------------------------------------

    @Test
    fun `a drm protected mobi is detected from its header`() {
        // PalmDB header (78 bytes) + a record 0 whose MOBI header says
        // encryptionType = 2 at offset 12.
        val bytes = drmMobiBytes(encryptionType = 2)
        val failure = ImportDiagnostics.probeDrmBytes(bytes)
        assertNotNull(failure)
        assertEquals(ImportError.DRM_ENCRYPTED, failure!!.toImportError())
    }

    @Test
    fun `an unencrypted mobi is not flagged as drm`() {
        assertNull(ImportDiagnostics.probeDrmBytes(drmMobiBytes(encryptionType = 0)))
    }

    @Test
    fun `plain ascii text is decodable`() {
        val sample = "Hello world, this is a plain ASCII text file.".toByteArray()
        assertNull(ImportDiagnostics.probeEncodingBytes(sample))
    }

    @Test
    fun `a short gbk file is not refused over an uncertain charset`() {
        // The desktop falls back to UTF-8 when the detector is unsure and
        // imports the book anyway. Refusing here would lose a readable book
        // over a statistical wobble — a short Chinese file has fewer than the
        // 20 double-byte pairs the detector needs.
        val gbk = "第一章 起点\n他推开门。\n".toByteArray(charset("GBK"))
        assertNull(ImportDiagnostics.probeEncodingBytes(gbk))
        // …but the uncertainty is still reported, so the reader can re-detect.
        assertNotNull(ImportDiagnostics.probeEncodingWarningBytes(gbk))
    }

    @Test
    fun `a long gbk file is detected with confidence`() {
        val gbk = ("第一章 起点\n" +
            "他推开门，夜色渐深，屋内的灯火摇曳不定，像是随时会熄灭。\n").repeat(40)
            .toByteArray(charset("GBK"))
        assertNull(ImportDiagnostics.probeEncodingBytes(gbk))
        assertNull(ImportDiagnostics.probeEncodingWarningBytes(gbk))
    }

    @Test
    fun `utf8 chinese text is accepted`() {
        val utf8 = ("第一章 起点\n" +
            "他推开门，夜色渐深，屋内的灯火摇曳不定，像是随时会熄灭。\n").repeat(40)
            .toByteArray(Charsets.UTF_8)
        assertNull(ImportDiagnostics.probeEncodingBytes(utf8))
    }

    @Test
    fun `an empty file is not an encoding error`() {
        assertNull(ImportDiagnostics.probeEncodingBytes(ByteArray(0)))
    }

    @Test
    fun `a truncated archive is reported as corrupted`() {
        val file = File.createTempFile("koodo-broken", ".epub")
        try {
            file.writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00, 0x01))
            val failure = ImportDiagnostics.probeCorrupted(file, BookFormat.EPUB)
            assertNotNull(failure)
            assertEquals(ImportError.FILE_CORRUPTED, failure!!.toImportError())
        } finally {
            file.delete()
        }
    }

    // ---- helpers ----------------------------------------------------------

    private fun epubBytes(title: String, creator: String, publisher: String = ""): ByteArray {
        val container =
            "<?xml version=\"1.0\"?><container version=\"1.0\"><rootfiles>" +
                "<rootfile full-path=\"content.opf\" media-type=\"application/oebps-package+xml\"/>" +
                "</rootfiles></container>"
        val opf =
            "<package xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><metadata>" +
                "<dc:title>$title</dc:title><dc:creator>$creator</dc:creator>" +
                "<dc:publisher>$publisher</dc:publisher>" +
                "</metadata><manifest/><spine/></package>"
        return ByteArrayOutputStream().use { bos ->
            ZipOutputStream(bos).use { zos ->
                zos.putNextEntry(ZipEntry("META-INF/container.xml"))
                zos.write(container.toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("content.opf"))
                zos.write(opf.toByteArray())
                zos.closeEntry()
            }
            bos.toByteArray()
        }
    }

    /**
     * A minimal PalmDB container whose record 0 carries a MOBI header with the
     * given `encryptionType` (offset 12, u16).
     *
     * Layout the parser requires (see `PalmDatabase.read`):
     *  - bytes 0..31  : database name (NUL padded)
     *  - bytes 60..63 : type, must be `BOOK`
     *  - bytes 64..67 : creator, must be `MOBI`
     *  - bytes 76..77 : record count (u16)
     *  - bytes 78..   : record table, 8 bytes per entry (u32 offset + u32 id)
     *  - then the record payload.
     */
    private fun drmMobiBytes(encryptionType: Int): ByteArray {
        val headerSize = 78
        val recordEntrySize = 8
        val recordCount = 1
        val record0Offset = headerSize + recordCount * recordEntrySize
        // The MOBI header must be at least 132 bytes long (MobiHeader.read
        // rejects a shorter headerLength), so record 0 carries 16 + 132 bytes.
        val headerLength = 132
        val record0Size = 16 + headerLength
        val bytes = ByteArray(record0Offset + record0Size)

        "book".toByteArray(Charsets.US_ASCII).copyInto(bytes, 0)
        "BOOK".toByteArray(Charsets.US_ASCII).copyInto(bytes, 60)
        "MOBI".toByteArray(Charsets.US_ASCII).copyInto(bytes, 64)
        // Record count (u16 at offset 76, big endian): high byte first.
        bytes[76] = 0x00
        bytes[77] = 0x01
        // Record table: u32 big-endian offset of record 0.
        bytes[headerSize] = 0x00
        bytes[headerSize + 1] = 0x00
        bytes[headerSize + 2] = ((record0Offset shr 8) and 0xFF).toByte()
        bytes[headerSize + 3] = (record0Offset and 0xFF).toByte()

        val record0 = record0Offset
        // text record size (u16 at record0+10).
        bytes[record0 + 10] = 0x00
        bytes[record0 + 11] = 0x10
        // encryptionType (u16 at record0+12), big endian.
        bytes[record0 + 12] = ((encryptionType shr 8) and 0xFF).toByte()
        bytes[record0 + 13] = (encryptionType and 0xFF).toByte()
        // "MOBI" magic at record0+16.
        "MOBI".toByteArray(Charsets.US_ASCII).copyInto(bytes, record0 + 16)
        // headerLength (u32 at record0+20) = 132, big endian.
        bytes[record0 + 20] = 0x00
        bytes[record0 + 21] = 0x00
        bytes[record0 + 22] = 0x00
        bytes[record0 + 23] = headerLength.toByte()
        return bytes
    }
}
