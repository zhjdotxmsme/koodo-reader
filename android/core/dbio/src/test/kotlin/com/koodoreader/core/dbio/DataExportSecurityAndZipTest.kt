package com.koodoreader.core.dbio

import java.io.File
import java.util.Date
import java.util.zip.ZipFile
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class DataExportSecurityAndZipTest {

    @TempDir
    lateinit var dir: File

    private fun note(
        key: String = "n1",
        bookName: String = "Book",
        text: String = "t",
        notes: String? = "note",
        cfi: String? = null,
        range: String? = null,
    ) = DataExport.NoteRow(
        key = key,
        bookKey = "b1",
        bookName = bookName,
        bookAuthor = "Author",
        bookMd5 = "md5",
        chapter = "Ch 1",
        chapterIndex = 0L,
        text = text,
        notes = notes,
        percentage = "0.1",
        color = 0x10000000L or 0xFEF3CD,
        tag = listOf("a", "b"),
        date = Date(1_700_000_000_000L),
        exportType = DataExport.ExportType.NOTE,
        cfi = cfi,
        range = range,
    )

    @Test
    fun `jsonEncode escapes every C0 control char quote and backslash round-trip`() {
        val allControls = (0x00..0x1F).map { it.toChar() }.joinToString("")
        val payload = allControls + "\"\\/" + "中文"
        val json = DataExport.encode(listOf(note(text = payload, notes = payload)), DataExport.Format.JSON)

        // Compact single-row JSON must not contain ANY raw control characters.
        assertTrue(json.none { it.code < 0x20 }, "raw control char leaked into JSON")
        assertTrue(json.contains("\\u0000"), "NUL must be unicode-escaped")
        assertTrue(json.contains("\\u001f"), "0x1F must be unicode-escaped")
        assertTrue(json.contains("\\b") && json.contains("\\f"))

        val decoded = DataImport.decodeFile("notes.json", json)
        assertEquals(1, decoded.size)
        assertEquals(payload, decoded[0].raw["text"], "text did not round-trip")
        assertEquals(payload, decoded[0].raw["notes"], "notes did not round-trip")

        // Keys use the exact same escaper.
        val nastyKey = "k\"\n\u0001\\"
        val objJson = "[" + DataExport.jsonEncode(linkedMapOf(nastyKey to payload, "exportType" to "note")) + "]"
        val objDecoded = DataImport.decodeJson(objJson)
        assertEquals(1, objDecoded.size)
        assertEquals(payload, objDecoded[0].raw[nastyKey], "escaped key did not round-trip")
    }

    @Test
    fun `csv formula injection neutralized while numeric negatives preserved`() {
        val inputs = listOf(
            "=SUM(A1:A10)" to "'=SUM(A1:A10)",
            "  =SUM(1,2)" to "'  =SUM(1,2)",
            "@HYPERLINK(\"http://evil\")" to "'@HYPERLINK(\"http://evil\")",
            "+cmd" to "'+cmd",
            "-2+3" to "'-2+3",
            "\t=SUM(1)" to "'\t=SUM(1)",
            "\r=SUM(1)" to "'\r=SUM(1)",
            "-5" to "-5",
            "+5" to "+5",
            "-5.25" to "-5.25",
            "123" to "123",
            "plain text" to "plain text",
        )
        val csv = DataExport.encodeCsv(
            inputs.mapIndexed { idx, it -> mapOf("key" to "k$idx", "text" to it.first) },
        )
        val decoded = DataImport.decodeCsv(csv)
        assertEquals(inputs.size, decoded.size)
        inputs.forEachIndexed { idx, (raw, expected) ->
            assertEquals(expected, decoded[idx].raw["text"], "CSV neutralization mismatch for '$raw'")
        }
    }

    @Test
    fun `NoteRow exports cfi and range and wraps bare CFI for desktop import`() {
        val range = """{"characterRange":{"start":1,"end":2}}"""
        val row = note(cfi = "epubcfi(/6/4!/4/2/1:0)", range = range)
        val csv = DataExport.encode(listOf(row), DataExport.Format.CSV)
        val decoded = DataImport.decodeCsv(csv)
        assertEquals(1, decoded.size)
        assertEquals(range, decoded[0].raw["range"])
        val cfiField = decoded[0].raw["cfi"].orEmpty()
        assertTrue(cfiField.startsWith("{"), "bare CFI should be wrapped in recordLocation JSON: $cfiField")

        // Already-JSON recordLocation cfi passes through untouched.
        val locJson = """{"cfi":"epubcfi(/6/4!/4/2/1:0)","cfiEnd":"epubcfi(/6/4!/4/2/1:10)"}"""
        val jsonOut = DataExport.encode(listOf(note(cfi = locJson)), DataExport.Format.JSON)
        assertTrue(jsonOut.contains("\"range\":\"\""), "range default should be empty string")
        val parsed = DataImport.decodeJson(jsonOut)
        assertEquals(locJson, parsed[0].raw["cfi"])
    }

    @Test
    fun `multi book zip deduplicates all and sanitized names case insensitively and atomically`() {
        val names = listOf("all", "ALL", "A/B", "A:B", "A_B")
        val rows = names.mapIndexed { i, name ->
            note(key = "k$i", bookName = name, text = "content-$i")
        }
        val zipOut = DataExport.writeExport(dir, rows, DataExport.Format.CSV, "Note", now = 123456789L)
        assertTrue(zipOut.isFile, "zip must exist")

        val z = ZipFile(zipOut)
        try {
            val entries = z.entries().toList().map { it.name }
            assertEquals(6, entries.size, "expected all.csv plus 5 per-book entries: $entries")
            assertEquals(
                entries.size,
                entries.map { it.lowercase() }.toSet().size,
                "entry names must be unique case-insensitively: $entries",
            )
            assertTrue("all.csv" in entries)
            for (e in z.entries().toList()) {
                val content = z.getInputStream(e).use { it.readBytes().decodeToString() }
                assertTrue(content.isNotEmpty(), "entry ${e.name} must be non-empty")
            }
        } finally {
            z.close()
        }
        assertTrue(
            dir.listFiles().orEmpty().none { it.name.endsWith(".tmp") },
            "temporary .tmp files must be cleaned up",
        )
        assertFalse(entriesAnyPartialBak(dir))
    }

    @Test
    fun `html multi book zip uses all html without name collisions`() {
        val rows = listOf(
            note(key = "1", bookName = "all"),
            note(key = "2", bookName = "other"),
        )
        val zipOut = DataExport.writeExport(dir, rows, DataExport.Format.HTML, "Highlight", now = 42L)
        val z = ZipFile(zipOut)
        try {
            val names = z.entries().toList().map { it.name }
            assertEquals(3, names.size, "expected all.html plus 2 book entries: $names")
            assertTrue("all.html" in names)
        } finally {
            z.close()
        }
    }

    private fun entriesAnyPartialBak(d: File): Boolean =
        d.listFiles().orEmpty().any { it.name.endsWith(".part") || it.name.endsWith(".bak") }
}
