package com.koodoreader.reader.shell.stats

import com.koodoreader.feature.stats.IsoDay
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class ReadingDataTransferLogicTest {

    private val library = listOf(
        ImportBookItem("bk1", "三体, \"地球往事\""),
        ImportBookItem("bk2", "Android 进阶"),
    )

    @Test
    fun `JSON export builds expected schema and roundtrips special characters`() {
        val specialTitle = "深度学习 \"入门\"\n第二版 \\ 路径"
        val sessions = listOf(
            ExportSessionRecord(
                bookKey = "bk1",
                day = "2026-12-24",
                startMillis = 1_700_000_000_000L,
                endMillis = 1_700_000_600_000L,
                seconds = 600L,
                words = 1_200L,
                bookName = specialTitle,
            ),
            ExportSessionRecord(
                bookKey = "bk2",
                day = "2026-12-23",
                startMillis = 1_699_900_000_000L,
                endMillis = 1_699_900_300_000L,
                seconds = 300L,
                words = 400L,
                bookName = "Android 进阶",
            ),
        )
        val manual = listOf(
            ExportManualRecord(
                day = "2026-12-22",
                seconds = 0L,
                words = 500L,
                bookKey = null,
                note = "只补字数 \"备注\"",
                bookName = null,
            ),
        )

        val json = buildExportJson(sessions, manual)
        val root = parseJsonValue(json) as Map<*, *>
        assertEquals(READING_STATS_EXPORT_TYPE, root["type"])
        assertEquals(1L, root["version"])
        val rawSessions = root["sessions"] as List<*>
        assertEquals(2, rawSessions.size)
        val first = rawSessions.first { (it as Map<*, *>)["bookKey"] == "bk1" } as Map<*, *>
        assertEquals(specialTitle, first["bookName"])
        assertEquals(600L, first["seconds"])
        assertEquals(1_700_000_000_000L, first["startMillis"])

        val parsed = parseImportText(json)
        assertEquals("json", parsed.format)
        assertEquals(3, parsed.rows.size)

        val plan = planManualImport(parsed.rows, library, emptyList(), zoneOffsetMinutes = 0)
        // Session rows route to sessionsToImport (reading_sessions); manual rows to toImport (manual_stats).
        assertEquals(1, plan.toImport.size)
        assertEquals(2, plan.sessionsToImport.size)
        assertEquals(3, plan.totalToImport)
        assertEquals(0, plan.skippedTotal)

        val wordsOnly = plan.toImport.single { it.words == 500L }
        assertEquals(0L, wordsOnly.seconds)
        assertEquals("2026-12-22", wordsOnly.day)
        assertNull(wordsOnly.bookKey)
        assertEquals("只补字数 \"备注\"", wordsOnly.note)
    }

    @Test
    fun `JSON import derives day from startMillis timezone and unmatched book becomes null`() {
        val baseUtc = IsoDay(2026, 12, 24).epochDay * 86_400_000L // 2026-12-24T00:00:00Z
        val startUtc20h = baseUtc + 20L * 3_600_000L // 20:00 UTC -> next day 04:00 at UTC+8
        val json = """
            {
              "type": "koodo_reading_stats",
              "version": 1,
              "sessions": [
                {"bookKey": "foreign-key", "startMillis": $startUtc20h, "endMillis": ${startUtc20h + 900_000L}, "seconds": 900, "words": 0}
              ],
              "manual": [
                {"day": "2026/12/1", "seconds": 120, "words": 30, "bookName": "Android 进阶"}
              ]
            }
        """.trimIndent()

        val rows = parseImportText(json).rows
        val plan = planManualImport(rows, library, emptyList(), zoneOffsetMinutes = 480)
        assertEquals(1, plan.toImport.size)
        assertEquals(1, plan.sessionsToImport.size)
        assertEquals(0, plan.skippedTotal)

        val fromSession = plan.sessionsToImport.single { it.seconds == 900L }
        assertEquals("2026-12-25", fromSession.day) // UTC+8 crosses midnight
        assertEquals("foreign-key", fromSession.bookKey) // unmatched session keeps raw bookKey (non-null column)

        val fromManual = plan.toImport.single { it.seconds == 120L }
        assertEquals("2026-12-01", fromManual.day)
        assertEquals("bk2", fromManual.bookKey) // matched by title
    }

    @Test
    fun `resolveImportDay handles fixed timezone boundaries deterministically`() {
        val baseUtc = IsoDay(2026, 12, 24).epochDay * 86_400_000L
        val atUtc20 = baseUtc + 20L * 3_600_000L
        assertEquals("2026-12-24", resolveImportDay(null, atUtc20, zoneOffsetMinutes = 0))
        assertEquals("2026-12-25", resolveImportDay(null, atUtc20, zoneOffsetMinutes = 480))
        assertEquals("2026-12-24", resolveImportDay("2026-12-24 09:30:00", null))
        assertNull(resolveImportDay("2026-02-31", null))
        assertNull(resolveImportDay("", ""))
    }

    @Test
    fun `JSON import rejects wrong explicit type and malformed JSON`() {
        assertThrows(IllegalArgumentException::class.java) {
            parseImportText("""{"type":"koodo_full_backup","books":[1,2]}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            parseImportText("""{"foo":1}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            parseImportText("""{"type":"koodo_reading_stats","sessions":[{"seconds":10}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            parseImportText("not json or csv at all")
        }
    }

    @Test
    fun `CSV export roundtrips with BOM quotes commas and embedded newlines`() {
        val sessions = listOf(
            ExportSessionRecord(
                bookKey = "foreign-device-key",
                day = "2026-12-24",
                startMillis = 1_000L,
                endMillis = 601_000L,
                seconds = 600L,
                words = 800L,
                bookName = "三体, \"地球往事\"",
            ),
        )
        val manual = listOf(
            ExportManualRecord(
                day = "2026-12-23",
                seconds = 120L,
                words = 0L,
                bookKey = "bk2",
                note = "第一行\n第二行, \"引用\"",
                bookName = "Android 进阶",
            ),
        )
        val csv = buildExportCsv(sessions, manual)
        assertTrue(csv.startsWith("date,seconds,words,bookKey,bookName,source,note\n"))

        // Simulate file written with UTF-8 BOM (as Android exporter writes) or edited in Excel.
        val withBom = "\uFEFF$csv"
        val parsed = parseImportText(withBom)
        assertEquals("csv", parsed.format)
        assertEquals(2, parsed.rows.size)

        val plan = planManualImport(parsed.rows, library, emptyList(), zoneOffsetMinutes = 0)
        assertEquals(1, plan.toImport.size)
        assertEquals(1, plan.sessionsToImport.size)
        assertEquals(0, plan.skippedTotal)

        // Session bookKey was from another device (foreign-device-key) -> matched by bookName.
        val sRow = plan.sessionsToImport.single { it.seconds == 600L }
        assertEquals("bk1", sRow.bookKey)
        assertEquals("2026-12-24", sRow.day)
        assertEquals(800L, sRow.words)

        // Manual note keeps embedded newline, quotes and comma intact.
        val mRow = plan.toImport.single { it.seconds == 120L }
        assertEquals("bk2", mRow.bookKey)
        assertEquals("第一行\n第二行, \"引用\"", mRow.note)
    }

    @Test
    fun `CSV Chinese header aliases and headerless fallback and invalid header`() {
        val cnCsv = "日期,时长(秒),字数,书名\n2026-12-24,600,300,Android 进阶\n"
        val plan = planManualImport(parseImportText(cnCsv).rows, library, emptyList())
        assertEquals(1, plan.toImport.size)
        assertEquals("bk2", plan.toImport[0].bookKey)
        assertEquals(600L, plan.toImport[0].seconds)

        val headerless = "2026-12-24,600,0,bk1\n"
        val plan2 = planManualImport(parseImportText(headerless).rows, library, emptyList())
        assertEquals(1, plan2.toImport.size)
        assertEquals("bk1", plan2.toImport[0].bookKey)

        val startMillisCsv = "startMillis,seconds,words,bookKey\n${IsoDay(2026, 12, 24).epochDay * 86_400_000L},45,0,bk1\n"
        val plan3 = planManualImport(
            parseImportText(startMillisCsv).rows,
            library,
            emptyList(),
            zoneOffsetMinutes = 0,
        )
        assertEquals(1, plan3.toImport.size)
        assertEquals("2026-12-24", plan3.toImport[0].day)

        val headerOnly = "date,seconds,words,bookKey,bookName\n"
        val plan4 = planManualImport(parseImportText(headerOnly).rows, library, emptyList())
        assertEquals(0, plan4.toImport.size)
        assertEquals(0, plan4.skippedTotal)

        assertThrows(IllegalArgumentException::class.java) {
            parseImportText("foo,bar,baz\n1,2,3\n")
        }
    }

    @Test
    fun `dedup against existing and batch plus invalid row skipping and 5000 cap`() {
        val existing = listOf(
            ExistingManualItem("2026-12-24", 600L, 300L, "bk1"),
            ExistingManualItem("2026-12-24", 100L, 0L, null),
        )
        val rows = listOf(
            // 1: exact duplicate of existing -> duplicate
            RawImportRow(day = "2026-12-24", seconds = 600, words = 300, bookKey = "bk1"),
            // 2 & 3: two identical new rows -> first imported, second batch duplicate
            RawImportRow(day = "2026-12-25", seconds = 300, words = 50, bookKey = null),
            RawImportRow(day = "2026-12-25", seconds = 300, words = 50, bookKey = null),
            // 4: same numbers but different non-null bookKey -> NOT duplicate of null-bookKey existing
            RawImportRow(day = "2026-12-24", seconds = 100, words = 0, bookKey = "bk1"),
            // 5..8: invalid rows
            RawImportRow(day = "2026-12-24", seconds = 0, words = 0), // both zero
            RawImportRow(day = "2026-12-24", seconds = -10, words = 20), // negative seconds
            RawImportRow(day = "2026-12-24", seconds = 90_000, words = 0), // > 86400
            RawImportRow(day = "2026-02-30", seconds = 60, words = 0), // impossible date
            RawImportRow(day = "bad-date", seconds = 60, words = 0), // invalid date, no startMillis
            // 9: words-only valid row
            RawImportRow(day = "2026-12-26", seconds = 0, words = 1_500),
        )

        val plan = planManualImport(rows, library, existing)
        assertEquals(3, plan.toImport.size)
        assertEquals(2, plan.skippedDuplicate)
        assertEquals(5, plan.skippedInvalid)
        assertEquals(7, plan.skippedTotal)
        assertEquals(0, plan.skippedOverflow)
        assertTrue(plan.toImport.any { it.seconds == 0L && it.words == 1_500L })

        // Cap at maxRows
        val manyRows = (1..20).map { i ->
            RawImportRow(day = "2026-12-10", seconds = 100 + i, words = 0, bookKey = "bk1")
        }
        val capped = planManualImport(manyRows, library, emptyList(), maxRows = 6)
        assertEquals(6, capped.toImport.size)
        assertEquals(14, capped.skippedOverflow)
        assertEquals(14, capped.skippedTotal)
        assertEquals(0, capped.skippedInvalid)
    }

    @Test
    fun `JSON parser handles escapes numbers arrays booleans null and unicode`() {
        val text = """{"s":"a\"b\\c\u4e2d\u0001","n":-12,"f":1.5,"b":true,"nil":null,"arr":[1,2,{"k":"v"}]}"""
        val obj = parseJsonValue(text) as Map<*, *>
        assertEquals("a\"b\\c中\u0001", obj["s"])
        assertEquals(-12L, obj["n"])
        assertEquals(1.5, obj["f"])
        assertEquals(true, obj["b"])
        assertTrue(obj.containsKey("nil"))
        assertNull(obj["nil"])
        val arr = obj["arr"] as List<*>
        assertEquals(3, arr.size)
        assertEquals("v", (arr[2] as Map<*, *>)["k"])
    }
}
