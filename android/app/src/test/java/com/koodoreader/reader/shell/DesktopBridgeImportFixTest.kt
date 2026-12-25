package com.koodoreader.reader.shell

import com.koodoreader.core.data.entity.NoteEntity
import com.koodoreader.core.dbio.DataExport
import com.koodoreader.core.dbio.DataImport
import com.koodoreader.engine.annotate.CfiAnchor
import com.koodoreader.engine.annotate.HighlightColor
import com.koodoreader.engine.annotate.JsonValue
import com.koodoreader.engine.annotate.asString
import com.koodoreader.engine.annotate.parseJson
import com.koodoreader.engine.annotate.toJsonString
import java.util.Date
import java.util.TimeZone
import org.json.JSONArray
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DesktopBridgeImportFixTest {

    private val startCfi = "epubcfi(/6/4!/4/2/1:0)"
    private val endCfi = "epubcfi(/6/4!/4/2/1:10)"
    private val pointCfi = "epubcfi(/6/4!/4/2/1:0)"

    @Test
    fun `noteFromImport unwraps desktop recordLocation cfi JSON with cfiEnd into range CFI`() {
        val locJson = toJsonString(
            JsonValue.JsonObject(
                "cfi" to JsonValue.of(startCfi),
                "cfiEnd" to JsonValue.of(endCfi),
                "percentage" to JsonValue.of("0.3"),
                "chapterTitle" to JsonValue.of("Chapter 1"),
                "chapterDocIndex" to JsonValue.of(2),
            ),
        )
        val d = DataImport.DecodedRow(
            exportType = DataImport.ExportType.NOTE,
            raw = mapOf(
                "key" to "1700000000123",
                "bookKey" to "bk-1",
                "exportType" to "note",
                "date" to "2025-08-09",
                "chapter" to "Chapter 1",
                "chapterIndex" to "2",
                "text" to "selected",
                "cfi" to locJson,
                "range" to """{"characterRange":{"start":0,"end":10}}""",
                "notes" to "note body",
                "percentage" to "0.3",
                "color" to "background-#FF8AD1",
                "tag" to """["a","b"]""",
            ),
        )
        val entity = DesktopBridge.noteFromImport(d)
        assertEquals(CfiAnchor.rangeCfi(startCfi, endCfi), entity.cfi)
        assertFalse(entity.cfi.orEmpty().startsWith("{"), "Room cfi must be bare CFI, got ${entity.cfi}")
        assertEquals("""{"characterRange":{"start":0,"end":10}}""", entity.range)
        assertEquals(HighlightColor.PINK.code.toLong(), entity.color)
        assertEquals("2025-08-09", entity.date)
        assertEquals("""["a","b"]""", entity.tag)
    }

    @Test
    fun `noteFromImport accepts bare CFI string and color style pair`() {
        val d = DataImport.DecodedRow(
            exportType = DataImport.ExportType.HIGHLIGHT,
            raw = mapOf(
                "key" to "1700000000999",
                "bookKey" to "bk-2",
                "exportType" to "highlight",
                "date" to "2025-12-01",
                "chapter" to "C",
                "chapterIndex" to "0",
                "text" to "hi",
                "cfi" to pointCfi,
                "range" to "",
                "notes" to "",
                "percentage" to "0.1",
                "color" to "#7AB5FF",
                "styleType" to "underline",
                "tag" to "x,y",
            ),
        )
        val entity = DesktopBridge.noteFromImport(d)
        assertEquals(pointCfi, entity.cfi)
        assertEquals(null, entity.range)
        assertEquals(HighlightColor.BLUE.code.toLong(), entity.color)
        assertEquals("""["x","y"]""", entity.tag)
        assertEquals("2025-12-01", entity.date)
    }

    @Test
    fun `noteRowForExport round-trips cfi range and color through DataExport and DataImport`() {
        val prevTz = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("GMT-05:00"))
        try {
            val rangeCfi = CfiAnchor.rangeCfi(startCfi, endCfi)
            val note = NoteEntity(
                key = "1700000000555",
                bookKey = "b1",
                date = "2025-08-09",
                chapter = "Ch",
                chapterIndex = 3L,
                text = "marked",
                cfi = rangeCfi,
                range = """{"start":1}""",
                notes = "note",
                percentage = "0.5",
                color = HighlightColor.GREEN.code.toLong(),
                tag = """["tag1"]""",
            )
            val nr = DesktopBridge.noteRowForExport(note, emptyMap())
            assertNotNull(nr.cfi, "NoteRow.cfi must be populated")
            assertEquals("""{"start":1}""", nr.range)
            assertTrue(nr.cfi!!.startsWith("{"), "DesktopBridge supplies recordLocation JSON cfi")

            val encoded = DataExport.encode(listOf(nr), DataExport.Format.JSON)
            val decoded = DataImport.decodeFile("notes.json", encoded)
            assertEquals(1, decoded.size)
            val back = DesktopBridge.noteFromImport(decoded[0])
            assertEquals(rangeCfi, back.cfi, "range CFI must round-trip through export/import")
            assertEquals("""{"start":1}""", back.range)
            assertEquals(HighlightColor.GREEN.code.toLong(), back.color)
            assertEquals("2025-08-09", back.date)
        } finally {
            TimeZone.setDefault(prevTz)
        }
    }

    @Test
    fun `noteToDesktopRow preserves underline style prefix from packed color`() {
        val note = NoteEntity(
            key = "1700000000777",
            bookKey = "b1",
            date = "2025-01-02",
            text = "u",
            cfi = pointCfi,
            color = 0x20000000L, // packed underline style byte (2)
        )
        val row = DesktopBridge.noteToDesktopRow(note)
        val colorStr = row["color"] as String
        assertTrue(colorStr.startsWith("underline-"), "expected underline style prefix, got $colorStr")
        assertTrue(colorStr.substringAfter('-').startsWith("#"), "hex expected after dash: $colorStr")
        assertNotNull(DesktopBridge.parseColorToCode(colorStr))
    }

    @Test
    fun `DataExport control char JSON parses in strict engine and org json parsers`() {
        val controls = (0x00..0x1F).map { it.toChar() }.joinToString("")
        val text = controls + "\"\\"
        val row = DataExport.NoteRow(
            key = "ctrl-1",
            bookKey = "b",
            bookName = "B",
            bookAuthor = "A",
            bookMd5 = null,
            chapter = "C",
            chapterIndex = 0L,
            text = text,
            notes = text,
            percentage = "0",
            color = null,
            tag = emptyList(),
            date = Date(1_700_000_000_000L),
            exportType = DataExport.ExportType.NOTE,
            cfi = pointCfi,
            range = null,
        )
        val json = DataExport.encode(listOf(row), DataExport.Format.JSON)

        // Strict third-party org.json parser (real json jar on JVM test classpath):
        // rejects unescaped control characters inside strings.
        val arr = JSONArray(json)
        assertEquals(1, arr.length())
        assertEquals(text, arr.getJSONObject(0).getString("text"))

        // Strict Kotlin engine parser: same exact round-trip.
        val parsed = parseJson(json) as JsonValue.JsonArray
        val obj = parsed.items.single() as JsonValue.JsonObject
        assertEquals(text, obj["text"].asString())
        assertEquals(text, obj["notes"].asString())
    }

    @Test
    fun `desktop date epoch fallback uses local calendar day not UTC`() {
        val prevTz = TimeZone.getDefault()
        try {
            // 2025-08-08T20:30:00Z is Aug 9 in +08:00 and Aug 8 in -05:00.
            val instant = 1_754_685_000_000L
            TimeZone.setDefault(TimeZone.getTimeZone("GMT+08:00"))
            assertEquals("2025-08-09", DataExport.formatLocalDate(DesktopBridge.resolveExportDate(null, instant.toString())))
            TimeZone.setDefault(TimeZone.getTimeZone("GMT-05:00"))
            assertEquals("2025-08-08", DataExport.formatLocalDate(DesktopBridge.resolveExportDate(null, instant.toString())))
            // Pure calendar strings must NOT shift day in negative-offset time zones.
            assertEquals("2025-08-09", DataExport.formatLocalDate(DesktopBridge.resolveExportDate("2025-08-09", "uuid-key")))
            assertEquals("2025-08-09", DataExport.formatLocalDate(DesktopBridge.resolveExportDate("2025-08-09T23:59:58Z", "uuid-key")))
        } finally {
            TimeZone.setDefault(prevTz)
        }
    }

    @Test
    fun `mergeImportedBook never resets local isPrivate stats or createdAt`() {
        val tmpDir = java.io.File(System.getProperty("java.io.tmpdir"), "merge-${System.nanoTime()}").apply { mkdirs() }
        try {
            val encFile = java.io.File(tmpDir, "priv.epub.enc").apply { writeText("cipher") }
            val existing = com.koodoreader.core.data.entity.BookEntity(
                key = "k1",
                name = "Local private",
                path = encFile.absolutePath,
                isPrivate = true,
                totalChars = 1234,
                totalChapters = 12,
                createdAt = 111_111L,
            )
            val imported = com.koodoreader.core.data.entity.BookEntity(
                key = "k1",
                name = "Desktop title",
                path = "/desktop/old/path/k1.epub",
                isPrivate = false,
                totalChars = null,
                totalChapters = null,
                createdAt = null,
            )
            val merged = DesktopBridge.mergeImportedBook(imported, existing)
            assertTrue(merged.isPrivate, "existing private flag must never reset to false")
            assertEquals(1234, merged.totalChars)
            assertEquals(12, merged.totalChapters)
            assertEquals(111_111L, merged.createdAt)
            assertEquals(encFile.absolutePath, merged.path, "existing encrypted local path kept")
            assertEquals("Desktop title", merged.name, "desktop metadata columns still update")

            // Non-private existing row follows bundled local path from imported row.
            val normalExisting = existing.copy(isPrivate = false, totalChars = null)
            val bundledImported = imported.copy(path = "/local/books/k1.epub", totalChars = 500)
            val mergedNormal = DesktopBridge.mergeImportedBook(bundledImported, normalExisting)
            assertFalse(mergedNormal.isPrivate)
            assertEquals(500, mergedNormal.totalChars)
            assertEquals("/local/books/k1.epub", mergedNormal.path)

            // Fresh insert (no existing row) is kept as-is.
            assertEquals(imported, DesktopBridge.mergeImportedBook(imported, null))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `bundled book key derivation handles enc suffix and multi-dot names`() {        assertEquals("abc", DesktopBridge.bookKeyFromBundledName("abc.epub.enc"))
        assertEquals("abc", DesktopBridge.bookKeyFromBundledName("abc.epub"))
        assertEquals("a.b", DesktopBridge.bookKeyFromBundledName("a.b.txt"))
        assertEquals("plainkey", DesktopBridge.bookKeyFromBundledName("plainkey"))
    }
}
