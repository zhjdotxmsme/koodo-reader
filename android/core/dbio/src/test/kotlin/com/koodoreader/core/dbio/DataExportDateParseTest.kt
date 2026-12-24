package com.koodoreader.core.dbio

import java.util.Calendar
import java.util.Date
import java.util.TimeZone
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DataExportDateParseTest {

    @Test
    fun `plain yyyy-MM-dd parses to UTC midnight and round-trips`() {
        val date = DataExport.parseDate("2026-12-22")
        assertNotNull(date)
        assertEquals(utcMillis(2026, 12, 22), date!!.time)
        assertTrue(encodeJsonDate(date).contains("\"date\":\"2026-12-22\""))
    }

    @Test
    fun `Kindle datetime and ISO and minute forms keep their calendar day`() {
        val cases = mapOf(
            "2025-08-09 10:00:00" to "2025-08-09",
            "2025-08-09 23:59:59" to "2025-08-09",
            "2025-08-09T23:59:58" to "2025-08-09",
            "2025-08-09T10:20:30.456Z" to "2025-08-09",
            "2025-08-09 07:05" to "2025-08-09",
            "2025-8-9" to "2025-08-09",
            "2025/8/9 07:05" to "2025-08-09",
        )
        for ((raw, expected) in cases) {
            val parsed = DataExport.parseDate(raw)
            assertNotNull(parsed, "expected date for $raw")
            assertTrue(encodeJsonDate(parsed!!).contains("\"date\":\"$expected\""), "unexpected export date for $raw")
        }
    }

    @Test
    fun `epoch millisecond strings parse as instants while small numbers do not`() {
        val ms = 1_766_360_400_000L
        assertEquals(Date(ms), DataExport.parseDate(" $ms "))
        assertNull(DataExport.parseDate("1700000000")) // seconds, below ms threshold
        assertNull(DataExport.parseDate("12345"))
        assertNull(DataExport.parseDate("0"))
    }

    @Test
    fun `desktop date JSON uses one-based month`() {
        val dec = DataExport.parseDate("""{"year":2026,"month":12,"day":22,"hour":9}""")
        assertNotNull(dec)
        assertTrue(encodeJsonDate(dec!!).contains("\"date\":\"2026-12-22\""))

        val jan = DataExport.parseDate("""{ "year" : 2026, "month" : 1, "day" : 5 }""")
        assertNotNull(jan)
        assertTrue(encodeJsonDate(jan!!).contains("\"date\":\"2026-01-05\""))

        assertNull(DataExport.parseDate("""{"year":2026,"month":0,"day":5}"""))
        assertNull(DataExport.parseDate("""{"year":2026,"month":13,"day":5}"""))
        assertNull(DataExport.parseDate("""{"year":2026,"month":3}"""))
    }

    @Test
    fun `invalid or non-lenient dates return null`() {
        val invalid = listOf(
            "",
            "   ",
            "-",
            "not-a-date",
            "2026-13-01",
            "2026-00-10",
            "2026-02-30",
            "2026-12-22garbage",
            "2026-12-22 99:99",
        )
        for (raw in invalid) {
            assertNull(DataExport.parseDate(raw), "expected null for '$raw'")
        }
    }

    private fun utcMillis(year: Int, month: Int, day: Int): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.clear()
        cal.set(year, month - 1, day, 0, 0, 0)
        return cal.timeInMillis
    }

    private fun encodeJsonDate(date: Date): String {
        val row = DataExport.NoteRow(
            key = "n1",
            bookKey = "b1",
            bookName = "Book",
            bookAuthor = "Author",
            bookMd5 = null,
            chapter = "Ch1",
            chapterIndex = 0L,
            text = "text",
            notes = "note",
            percentage = "0.1",
            color = null,
            tag = emptyList(),
            date = date,
            exportType = DataExport.ExportType.NOTE,
        )
        return DataExport.encode(listOf(row), DataExport.Format.JSON)
    }
}
