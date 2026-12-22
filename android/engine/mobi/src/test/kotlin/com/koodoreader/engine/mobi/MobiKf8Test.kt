package com.koodoreader.engine.mobi

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.Deflater

/**
 * Module ② KF8 / AZW3 coverage:
 *  - FDST flow splitting: HTML flows → `contentHtml`, CSS flows → `stylesheets`
 *  - trailing-entry stripping via the MOBI header's `trailingFlags`
 *  - `FONT` record decoding (obfuscated + zlib)
 *  - hybrid MOBI6/KF8 boundary switching
 *  - DRM → explicit `ENCRYPTED` typed error
 */
class MobiKf8Test {

    @TempDir
    lateinit var dir: File

    private fun fixture(name: String): File {
        val stream = javaClass.getResourceAsStream("/mobi/$name")
            ?: error("missing test resource /mobi/$name")
        val f = File(dir, name)
        stream.use { input -> f.outputStream().use { input.copyTo(it) } }
        return f
    }

    private val B = TestMobiBuilder

    @Test
    fun `real calibre azw3 splits html flows from css flows`() {
        val book = MobiParser.parse(fixture("sample.azw3"))
        assertNotNull(book)
        book!!
        assertTrue(book.kf8)
        // The raw text still holds everything (MJ/EPUB parity for callers that
        // want the original stream).
        assertTrue(book.text.contains("@page"), "raw text should keep the CSS flows")
        // contentHtml is the HTML-only reading content: markers present, CSS out.
        assertTrue(book.contentHtml.contains("KOODO_PARA_MARKER"))
        assertTrue(book.contentHtml.contains("KOODO_SECOND_MARKER"))
        assertFalse(book.contentHtml.contains("@page {"), "CSS flow leaked into contentHtml")
        assertFalse(book.contentHtml.contains(".calibre {"), "CSS flow leaked into contentHtml")
        // stylesheets carry the CSS flows from FDST.
        assertTrue(book.stylesheets.isNotEmpty(), "expected CSS flows from FDST")
        assertTrue(book.stylesheets.any { it.contains("@page") || it.contains(".calibre") })
    }

    @Test
    fun `mobi6 has no kf8 flows and content equals text`() {
        val book = MobiParser.parse(fixture("sample.mobi"))!!
        assertFalse(book.kf8)
        assertTrue(book.stylesheets.isEmpty())
        assertTrue(book.fonts.isEmpty())
        assertEquals(book.text, book.contentHtml)
    }

    @Test
    fun `trailing flags strip the trailing entries before decompression`() {
        // Payload "AB" + a 2-byte multibyte trailing sequence: trailingFlags
        // bit 0 = 1, last byte = 0x01 → length (0x01 & 3) + 1 = 2.
        val payload = B.bytes(0x41, 0x42)
        val record = payload + B.bytes(0xAA, 0x01)
        val stripped = PalmDoc.stripTrailingEntries(record, flags = 1)
        assertEquals("AB", stripped.decodeToString())

        // flags = 3 (bit 0 multibyte + bit 1 one VLQ trailing entry). The VLQ
        // reader reads the last four bytes; 0x80 resets the accumulator so the
        // final 0x04 makes the entry length 4. The next byte 0x01 then makes
        // the multibyte length (0x01 & 3) + 1 = 2, stripping "G".
        val record2 = B.ascii("ABCDEFG") + B.bytes(0x01, 0x80, 0x80, 0x80, 0x04)
        assertEquals("ABCDEF", PalmDoc.stripTrailingEntries(record2, flags = 3).decodeToString())
    }

    @Test
    fun `trailing flags zero keeps the record untouched`() {
        val record = B.bytes(0x41, 0x42, 0x00, 0x03)
        assertEquals(record, PalmDoc.stripTrailingEntries(record, 0))
    }

    @Test
    fun `font record is deobfuscated and inflated`() {
        // Small TTF-like payload: 4-byte sfnt header + body.
        val body = B.bytes(0x00, 0x01, 0x00, 0x00) + ByteArray(64) { (it * 3).toByte() }
        val key16 = ByteArray(16) { (0x30 + it).toByte() }
        val deflater = Deflater()
        deflater.setInput(body)
        deflater.finish()
        val compressedOut = ByteArrayOutputStream()
        val buffer = ByteArray(1024)
        while (!deflater.finished()) compressedOut.write(buffer, 0, deflater.deflate(buffer))
        deflater.end()
        val compressed = compressedOut.toByteArray()
        // Real FONT records are zlib-compressed FIRST and then the first 1024
        // bytes of the compressed payload are XOR-obfuscated (foliate order).
        val obfuscated = compressed.copyOf()
        for (i in 0 until minOf(1024, obfuscated.size)) {
            obfuscated[i] = (obfuscated[i].toInt() xor key16[i % 16].toInt()).toByte()
        }

        val dataStart = 24 + 16
        val keyStart = dataStart + compressed.size
        val record = ByteArray(keyStart + 16)
        B.ascii("FONT").copyInto(record, 0)
        B.u32(24).copyInto(record, 4) // length
        B.u32(0b11).copyInto(record, 8) // compressed + obfuscated
        B.u32(dataStart).copyInto(record, 12)
        B.u32(16).copyInto(record, 16)
        B.u32(keyStart).copyInto(record, 20)
        obfuscated.copyInto(record, dataStart)
        key16.copyInto(record, keyStart)

        val decoded = MobiFontDecoder.decode(Record(record, 0, record.size))
        assertNotNull(decoded)
        assertEquals("font/ttf", MobiFontDecoder.mediaType(decoded!!))
        assertEquals(body.decodeToString(), decoded.decodeToString())
    }

    @Test
    fun `a non font record decodes to null`() {
        val record = Record(B.PNG, 0, B.PNG.size)
        assertEquals(null, MobiFontDecoder.decode(record))
    }

    @Test
    fun `drm error carries the explicit encrypted code`() {
        val html = "<p>x</p>"
        val mobi = B.build(
            textRecords = listOf(B.palmDocRecord(literalRun(html.toByteArray()))),
            options = TestMobiBuilder.Options(
                encryptionType = MobiEncryption.MOBI,
                drmOffset = 9,
                drmRecordCount = 2,
            ),
            decompressedLength = html.toByteArray().size,
        )
        val ex = assertThrows(DrmProtectedException::class.java) { MobiParser.parseOrThrow(mobi) }
        assertEquals("ENCRYPTED", ex.errorCode)
        assertTrue(ex.message!!.startsWith("ENCRYPTED"), ex.message)
        assertEquals(2, ex.encryptionType)
    }

    @Test
    fun `hybrid mobi6 plus kf8 switches to the kf8 half`() {
        // A KF8 standalone image, whose record 0 becomes the boundary record.
        val kf8Html = "<html><body><p>KF8_ONLY_MARKER</p></body></html>"
        val kf8Bytes = B.build(
            textRecords = listOf(B.palmDocRecord(literalRun(kf8Html.toByteArray()))),
            options = TestMobiBuilder.Options(
                fileVersion = 8,
                firstImageRecord = 0,
                firstNonBookIndex = 0,
            ),
            decompressedLength = kf8Html.toByteArray().size,
        )
        val kf8Db = PalmDatabase.read(kf8Bytes)
        val kf8Record0 = kf8Db.records[0].bytes()
        val kf8TextRecord = kf8Db.records[1].bytes()

        val mobi6Html = "<html><body><p>MOBI6_ONLY_MARKER</p></body></html>"
        // The KF8 half starts at record 2: its header, then its text record.
        val hybrid = B.build(
            textRecords = listOf(B.palmDocRecord(literalRun(mobi6Html.toByteArray()))),
            trailingRecords = listOf(kf8Record0, kf8TextRecord),
            options = TestMobiBuilder.Options(
                fileVersion = 6,
                firstImageRecord = 0,
                firstNonBookIndex = 0,
                exthRecords = listOf(B.exthInt(ExthType.KF8_BOUNDARY, 2)),
            ),
            decompressedLength = mobi6Html.toByteArray().size,
        )
        val book = MobiParser.parse(hybrid)
        assertNotNull(book)
        book!!
        assertTrue(book.kf8)
        // Text comes from the KF8 half at the boundary, not the MOBI6 half.
        assertTrue(book.text.contains("KF8_ONLY_MARKER"), "got: ${book.text.take(120)}")
        assertFalse(book.text.contains("MOBI6_ONLY_MARKER"))
    }

    @Test
    fun `font record in the resource area is extracted into fonts`() {
        val html = "<p>x</p>"
        // Minimal FONT record: uncompressed, unobfuscated TTF payload.
        val fontBody = B.bytes(0x00, 0x01, 0x00, 0x00) + ByteArray(8) { 1 }
        val fontRecord = ByteArray(24) + fontBody
        B.ascii("FONT").copyInto(fontRecord, 0)
        B.u32(fontRecord.size).copyInto(fontRecord, 4)
        B.u32(0).copyInto(fontRecord, 8) // no flags
        B.u32(24).copyInto(fontRecord, 12)
        B.u32(0).copyInto(fontRecord, 16)
        B.u32(0).copyInto(fontRecord, 20)

        val mobi = B.build(
            textRecords = listOf(B.palmDocRecord(literalRun(html.toByteArray()))),
            trailingRecords = listOf(fontRecord),
            options = TestMobiBuilder.Options(
                fileVersion = 8,
                firstImageRecord = 2,
                firstNonBookIndex = 2,
            ),
            decompressedLength = html.toByteArray().size,
        )
        val book = MobiParser.parse(mobi)
        assertNotNull(book)
        assertEquals(1, book!!.fonts.size)
        assertEquals("font/ttf", book.fonts[0].mediaType)
        // The last record's view includes the PalmDB 2-byte gap; compare the
        // decoded prefix instead of the exact size.
        val decoded = book.fonts[0].data
        assertEquals(fontBody.decodeToString(), decoded.copyOf(fontBody.size).decodeToString())
    }

    private fun literalRun(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < bytes.size) {
            val run = minOf(8, bytes.size - i)
            out.write(run)
            out.write(bytes, i, run)
            i += run
        }
        return out.toByteArray()
    }
}
