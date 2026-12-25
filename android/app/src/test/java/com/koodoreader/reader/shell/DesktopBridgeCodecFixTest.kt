package com.koodoreader.reader.shell

import com.koodoreader.core.data.dao.NoteDao
import com.koodoreader.core.data.entity.NoteEntity
import com.koodoreader.core.data.entity.WordEntity
import com.koodoreader.core.dbio.DataExport
import com.koodoreader.engine.annotate.AnnotationCodec
import com.koodoreader.engine.annotate.CfiAnchor
import com.koodoreader.engine.annotate.HighlightColor
import com.koodoreader.engine.annotate.JsonValue
import com.koodoreader.engine.annotate.NoteRow as AnnotateNoteRow
import com.koodoreader.engine.annotate.asLong
import com.koodoreader.engine.annotate.asString
import com.koodoreader.engine.annotate.parseJson
import com.koodoreader.engine.annotate.toJsonString
import com.koodoreader.feature.stats.IsoDay
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DesktopBridgeCodecFixTest {

    private val startCfi = "epubcfi(/6/4!/4/2/1:0)"
    private val endCfi = "epubcfi(/6/4!/4/2/1:10)"
    private val pointCfi = "epubcfi(/6/4!/4/2/1:0)"

    @Test
    fun `noteRowForExport never falls back to 1970 for null kindle or json dates`() {
        val prevTz = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("GMT+08:00"))
        try {
            val dayMs = utcMillis(2026, 12, 22)
            val localNote = NoteEntity(
                key = dayMs.toString(),
                bookKey = "b1",
                date = null,
                text = "t",
                cfi = pointCfi,
                color = HighlightColor.GREEN.code.toLong(),
            )
            val exported = DesktopBridge.noteRowForExport(localNote, emptyMap())
            assertEquals(Date(dayMs), exported.date)
            val json = DataExport.encode(listOf(exported), DataExport.Format.JSON)
            assertTrue(json.contains("\"date\":\"2026-12-22\""), "unexpected export json: $json")
            assertFalse(json.contains("1970-01-01"))

            // Room 1..8 color codes are packed so DataExport emits the palette hex, not #000002.
            val (styleType, hex) = DataExport.splitColor(exported.color)
            assertEquals("background", styleType)
            assertEquals(HighlightColor.GREEN.hex, hex)

            val kindle = localNote.copy(key = "999999", date = "2025-08-09 10:00:00")
            assertEquals("2025-08-09", exportDateOnly(DesktopBridge.noteRowForExport(kindle, emptyMap()).date))

            val jsonDate = localNote.copy(key = "not-a-number", date = """{"year":2024,"month":3,"day":7}""")
            assertEquals("2024-03-07", exportDateOnly(DesktopBridge.noteRowForExport(jsonDate, emptyMap()).date))

            // Last-resort fallback is `now`, never epoch 0.
            val nowMs = 1_700_000_000_000L
            assertEquals(Date(nowMs), DesktopBridge.resolveExportDate(null, "non-numeric-key", nowMs))

            val word = WordEntity(key = dayMs.toString(), date = null)
            assertEquals(Date(dayMs), DesktopBridge.wordRowForExport(word, emptyMap()).date)
        } finally {
            TimeZone.setDefault(prevTz)
        }
    }

    @Test
    fun `desktop backup export writes recordLocation JSON hex color date object and JSON tags`() {
        val prevTz = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("GMT+08:00"))
        try {
            val dayMs = utcMillis(2026, 12, 22)
            val rangeCfi = CfiAnchor.rangeCfi(startCfi, endCfi)
            val note = NoteEntity(
                key = dayMs.toString(),
                bookKey = "bk-1",
                date = null,
                chapter = "Chapter 1",
                chapterIndex = 4L,
                text = "marked text",
                cfi = rangeCfi,
                range = """{"characterRange":{"start":0,"end":10}}""",
                notes = "我的想法",
                percentage = "0.42",
                color = HighlightColor.PURPLE.code.toLong(),
                tag = """["sci-fi","quote,with comma"]""",
            )
            val row = DesktopBridge.noteToDesktopRow(note, nowMillis = dayMs)

            // Desktop SQLite writer compatibility: only String/Long/Double/null values.
            assertTrue(row.values.all { it == null || it is String || it is Long || it is Double })

            val cfiText = row["cfi"] as String
            val cfiJson = parseJson(cfiText) as JsonValue.JsonObject
            assertEquals(startCfi, cfiJson["cfi"].asString())
            assertNotNull(cfiJson["cfiEnd"].asString())

            // Desktop `export.ts` splits `styleType-color` on "-".
            assertEquals("background-${HighlightColor.PURPLE.hex}", row["color"])
            assertEquals(
                HighlightColor.PURPLE.code.toLong(),
                DesktopBridge.parseColorToCode(row["color"]),
            )
            assertTrue(row["date"] is String, "desktop sqliteToJson.notes JSON.parses date column")
            val dateObj = parseJson(row["date"] as String) as JsonValue.JsonObject
            assertEquals(2026L, dateObj["year"].asLong())
            assertEquals(12L, dateObj["month"].asLong()) // 1-based month
            assertEquals(22L, dateObj["day"].asLong())

            assertTrue(row["tag"] is String, "desktop sqliteToJson.notes JSON.parses tag column")
            val tags = parseJson(row["tag"] as String) as JsonValue.JsonArray
            assertEquals(listOf("sci-fi", "quote,with comma"), tags.items.mapNotNull { it.asString() })
            assertEquals(4L, row["chapterIndex"])

            // Re-importing our own export yields the same range CFI and color in Room.
            val backToRoom = DesktopBridge.noteFromDesktopRow(row)
            assertEquals(rangeCfi, backToRoom.cfi)
            assertEquals(HighlightColor.PURPLE.code.toLong(), backToRoom.color)
        } finally {
            TimeZone.setDefault(prevTz)
        }
    }

    @Test
    fun `desktop note import unwraps recordLocation converts color and normalizes date`() {
        val location = linkedMapOf<String, JsonValue>(
            "cfi" to JsonValue.of(startCfi),
            "cfiEnd" to JsonValue.of(endCfi),
            "percentage" to JsonValue.of("0.37"),
            "chapterTitle" to JsonValue.of("Chapter 1"),
            "chapterDocIndex" to JsonValue.of(2),
            "text" to JsonValue.of("selected"),
        )
        val desktopRow = mapOf<String, Any?>(
            "key" to "1700000000000",
            "bookKey" to "bk-9",
            "date" to """{"year":2023,"month":11,"day":14}""",
            "chapter" to "Chapter 1",
            "chapterIndex" to 2L,
            "text" to "selected",
            "cfi" to toJsonString(JsonValue.JsonObject(location)),
            "range" to """{"characterRange":{"start":1,"end":12}}""",
            "notes" to "note body",
            "percentage" to "0.37",
            "color" to "background-#FF8AD1",
            "tag" to """["a","b"]""",
        )

        val entity = DesktopBridge.noteFromDesktopRow(desktopRow)
        assertFalse(entity.cfi.orEmpty().startsWith("{"), "Room cfi must be a bare canonical CFI, got ${entity.cfi}")
        val rebuilt = AnnotationCodec.noteRowToAnnotation(
            AnnotateNoteRow(
                key = entity.key,
                bookKey = entity.bookKey,
                date = entity.date,
                chapter = entity.chapter,
                chapterIndex = entity.chapterIndex,
                text = entity.text,
                cfi = entity.cfi,
                range = entity.range,
                notes = entity.notes,
                percentage = entity.percentage,
                color = entity.color,
                tag = entity.tag,
            ),
        )
        assertEquals(startCfi, rebuilt.cfiStart)
        assertEquals(endCfi, rebuilt.cfiEnd)
        assertEquals(HighlightColor.PINK, rebuilt.color)
        assertEquals(HighlightColor.PINK.code.toLong(), entity.color)
        assertEquals("2023-11-14", entity.date)
        assertEquals("note body", entity.notes)
        assertEquals("""["a","b"]""", entity.tag)

        // Round-trip back to desktop and into Room again: full entity equality.
        val reExported = DesktopBridge.noteToDesktopRow(entity, nowMillis = 1_700_000_000_000L)
        val roundTrip = DesktopBridge.noteFromDesktopRow(reExported)
        assertEquals(entity, roundTrip)
        assertFalse(
            DataExport.encode(
                listOf(DesktopBridge.noteRowForExport(roundTrip, emptyMap())),
                DataExport.Format.JSON,
            ).contains("1970-01-01"),
        )
    }

    @Test
    fun `desktop authentic point-only location without cfiEnd imports as bare point CFI`() {
        val authenticCfi = """{"cfi":"$pointCfi","percentage":"0.12","chapterTitle":"Ch 2","chapterDocIndex":1,"text":"hello"}"""
        val row = mapOf<String, Any?>(
            "key" to "1700000000000",
            "bookKey" to "b",
            "date" to "2023-11-14 08:30:00",
            "chapter" to "Ch 2",
            "chapterIndex" to 1L,
            "text" to "hello",
            "cfi" to authenticCfi,
            "color" to "#7AB5FF",
            "tag" to null,
        )
        val entity = DesktopBridge.noteFromDesktopRow(row)
        assertEquals(pointCfi, entity.cfi)
        assertEquals(HighlightColor.BLUE.code.toLong(), entity.color)
        assertEquals("2023-11-14", entity.date)
        assertNull(entity.tag)
    }

    @Test
    fun `color parser maps hex style-prefixed packed and numeric inputs to codes 1 to 8`() {
        assertEquals(HighlightColor.GREEN.code.toLong(), DesktopBridge.parseColorToCode("#6FFB6B"))
        assertEquals(HighlightColor.GREEN.code.toLong(), DesktopBridge.parseColorToCode("#6ffb6b"))
        assertEquals(HighlightColor.PINK.code.toLong(), DesktopBridge.parseColorToCode("background-#FF8AD1"))
        assertEquals(HighlightColor.BLUE.code.toLong(), DesktopBridge.parseColorToCode("#7AB5FF"))
        assertEquals(HighlightColor.PURPLE.code.toLong(), DesktopBridge.parseColorToCode(6L))
        assertEquals(HighlightColor.RED.code.toLong(), DesktopBridge.parseColorToCode(0x10000000L or 0xFF8A8AL))
        assertEquals(HighlightColor.ORANGE.code.toLong(), DesktopBridge.parseColorToCode("4"))
        assertEquals(HighlightColor.DEFAULT.code.toLong(), DesktopBridge.parseColorToCode(null))
        assertEquals(HighlightColor.DEFAULT.code.toLong(), DesktopBridge.parseColorToCode("garbage"))
    }

    @Test
    fun `legacy bare CFI and non-epoch key dates survive import without fabricating today`() {
        val row = mapOf<String, Any?>(
            "key" to "legacy-note-uuid",
            "bookKey" to "b",
            "date" to """{"year":2024,"month":2,"day":29}""",
            "chapter" to "Ch",
            "chapterIndex" to 0L,
            "text" to "hi",
            "cfi" to pointCfi,
            "notes" to "",
            "percentage" to "0.1",
            "color" to (0x20000000L or 0x000080L),
            "tag" to "plain,comma",
        )
        val entity = DesktopBridge.noteFromDesktopRow(row)
        assertEquals(pointCfi, entity.cfi)
        assertEquals("2024-02-29", entity.date) // valid leap day, 1-based month 2
        assertEquals(HighlightColor.BLUE.code.toLong(), entity.color)
        assertEquals("""["plain","comma"]""", entity.tag)
    }

    @Test
    fun `bookmark desktop round-trip preserves point CFI label chapter and percentage`() {
        val desktopRow = mapOf<String, Any?>(
            "key" to "1710000000000",
            "bookKey" to "bk",
            "cfi" to toJsonString(
                JsonValue.JsonObject(
                    "cfi" to JsonValue.of(pointCfi),
                    "percentage" to JsonValue.of("0.25"),
                    "chapterTitle" to JsonValue.of("Ch 3"),
                ),
            ),
            "label" to "重要页",
            "percentage" to "0.25",
            "chapter" to "Ch 3",
        )
        val first = DesktopBridge.bookmarkFromDesktopRow(desktopRow)
        assertEquals(pointCfi, first.cfi)
        assertEquals("重要页", first.label)
        assertEquals("Ch 3", first.chapter)
        assertEquals("0.25", first.percentage)

        val exported = DesktopBridge.bookmarkToDesktopRow(first)
        val cfiObj = parseJson(exported["cfi"] as String) as JsonValue.JsonObject
        assertEquals(pointCfi, cfiObj["cfi"].asString())
        val second = DesktopBridge.bookmarkFromDesktopRow(exported)
        assertEquals(first, second)
    }

    @Test
    fun `stats millis helper and store skip unparseable rows instead of counting them today`() {
        val dayMs = utcMillis(2024, 5, 6)
        assertEquals(dayMs, RoomAnnotationStatsStore.annotationEventMillisOrNull(null, dayMs.toString()))

        val negOffsetMs = RoomAnnotationStatsStore.annotationEventMillisOrNull(
            "2024-05-06 10:30:00",
            "not-a-millis-key",
            zoneOffsetMinutes = -300,
        )
        assertNotNull(negOffsetMs)
        assertEquals(IsoDay(2024, 5, 6), IsoDay.ofMillis(negOffsetMs!!, -300))

        assertNull(RoomAnnotationStatsStore.annotationEventMillisOrNull("garbage", "not-a-key"))

        val todayMs = utcMillis(2026, 12, 23)
        val dao = FakeNoteDao(
            listOf(
                NoteEntity(key = dayMs.toString(), bookKey = "b", notes = "one", date = null),
                NoteEntity(key = "uuid-2", bookKey = "b", notes = "two", date = "2024-05-06"),
                NoteEntity(key = "uuid-3", bookKey = "b", notes = "three", date = "broken-date"),
            ),
        )
        val store = RoomAnnotationStatsStore(noteDao = dao, nowMillis = { todayMs })
        val events = runBlocking { store.events() }
        assertEquals(2, events.size)
        assertTrue(events.none { it.day == IsoDay(2026, 12, 23) })
    }

    private class FakeNoteDao(private val rows: List<NoteEntity>) : NoteDao {
        override fun observeForBook(bookKey: String): Flow<List<NoteEntity>> = flowOf(emptyList())
        override fun observeAll(): Flow<List<NoteEntity>> = flowOf(rows)
        override suspend fun upsert(note: NoteEntity) = Unit
        override suspend fun upsertAll(notes: List<NoteEntity>) = Unit
        override suspend fun getByKey(key: String): NoteEntity? = null
        override suspend fun getHighlightsForBook(bookKey: String): List<NoteEntity> =
            rows.filter { it.bookKey == bookKey && it.notes.isNullOrEmpty() }
        override suspend fun deleteByKey(key: String) = Unit
        override suspend fun deleteForBook(bookKey: String) = Unit
        override suspend fun count(): Long = rows.size.toLong()
        override fun observeCountForBook(bookKey: String): Flow<Long> = flowOf(0)
    }

    private fun utcMillis(y: Int, m: Int, d: Int): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.clear()
        cal.set(y, m - 1, d, 0, 0, 0)
        return cal.timeInMillis
    }

    private fun exportDateOnly(date: Date): String = DataExport.formatLocalDate(date)
}
