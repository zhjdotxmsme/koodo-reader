package com.koodoreader.reader.shell.stats

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * JUnit5 pure-JVM tests for source-aware import planning (sessions -> reading_sessions,
 * manual -> manual_stats), primary/natural dedup, and zero-doubling roundtrips.
 */
class ReadingDataTransferImportFixTest {

    private val library = listOf(
        ImportBookItem("bk1", "Book One"),
        ImportBookItem("bk2", "Book Two"),
    )

    private val baseDayStart = 1_704_153_600_000L // 2024-01-01T00:00:00Z

    private fun sampleSessions(): List<ExportSessionRecord> = listOf(
        // Two REAL distinct sessions on the same day with identical seconds/words/bookKey!
        ExportSessionRecord("bk1", "2024-01-01", baseDayStart + 1_000L, baseDayStart + 61_000L, 60L, 500L, "Book One", key = "bk1|2024-01-01|${baseDayStart + 1_000L}", cfi = "epubcfi(/6/2)"),
        ExportSessionRecord("bk1", "2024-01-01", baseDayStart + 3_600_000L, baseDayStart + 3_660_000L, 60L, 500L, "Book One", key = "bk1|2024-01-01|${baseDayStart + 3_600_000L}"),
        ExportSessionRecord("bk2", "2024-01-02", baseDayStart + 86_400_000L, baseDayStart + 86_520_000L, 120L, 0L, "Book Two", key = "bk2|2024-01-02|${baseDayStart + 86_400_000L}"),
    )

    private fun sampleManual(): List<ExportManualRecord> = listOf(
        ExportManualRecord("2024-01-01", 30L, 100L, "bk1", "backfill", "Book One"),
    )

    private fun existingFromPlan(
        sessions: List<ImportSessionCandidate>,
    ): Pair<List<String>, List<ExistingSessionItem>> {
        val items = sessions.map { s ->
            ExistingSessionItem(s.key, s.day, s.seconds, s.words, s.bookKey, s.startMillis)
        }
        return sessions.map { it.key } to items
    }

    @Test
    fun `own JSON export reimported into DB with same sessions yields zero duplicates and no doubling`() {
        val json = buildExportJson(sampleSessions(), sampleManual())
        val parsed = parseImportText(json)

        // 1) Import into empty DB -> 3 session rows and 1 manual row, routed to their own tables.
        val first = planManualImport(
            rows = parsed.rows,
            books = library,
            existingManual = emptyList(),
            zoneOffsetMinutes = 0,
        )
        assertEquals(3, first.sessionsToImport.size)
        assertEquals(1, first.toImport.size)
        assertEquals(0, first.skippedTotal)

        // Original primary keys preserved and both identical-metric sessions survive.
        assertEquals(sampleSessions().mapNotNull { it.key }.toSet(), first.sessionsToImport.map { it.key }.toSet())
        assertEquals(2, first.sessionsToImport.filter { it.seconds == 60L }.distinctBy { it.startMillis }.size)
        assertEquals("epubcfi(/6/2)", first.sessionsToImport.first { it.cfi != null }.cfi)
        assertEquals("backfill", first.toImport.single().note)

        // Simulate persisted DB snapshot after first import.
        val (keys, existingSessions) = existingFromPlan(first.sessionsToImport)
        val existingManual = first.toImport.map { ExistingManualItem(it.day, it.seconds, it.words, it.bookKey) }

        // 2) Import the exact same file again -> 0 new rows, everything skipped as duplicate.
        val second = planManualImport(
            rows = parsed.rows,
            books = library,
            existingManual = existingManual,
            zoneOffsetMinutes = 0,
            existingSessionKeys = keys,
            existingSessions = existingSessions,
        )
        assertTrue(second.sessionsToImport.isEmpty())
        assertTrue(second.toImport.isEmpty())
        assertEquals(4, second.skippedDuplicate)
        assertEquals(4, second.skippedTotal)
        assertEquals(0, second.totalToImport)

        // 3) Partial DB (only the first session present) -> only the two missing rows imported.
        val partial = planManualImport(
            rows = parsed.rows,
            books = library,
            existingManual = emptyList(),
            zoneOffsetMinutes = 0,
            existingSessionKeys = listOf(keys.first()),
            existingSessions = listOf(existingSessions.first()),
        )
        assertEquals(2, partial.sessionsToImport.size)
        assertEquals(1, partial.toImport.size)
        assertEquals(1, partial.skippedDuplicate)
    }

    @Test
    fun `sessions without key get stable generated keys and natural dedup keeps different startMillis`() {
        val json = """
            {
              "type": "koodo_reading_stats",
              "sessions": [
                {"day": "2024-01-01", "startMillis": ${baseDayStart + 1000L}, "seconds": 60, "words": 10, "bookKey": "bk1"},
                {"day": "2024-01-01", "startMillis": ${baseDayStart + 2000L}, "seconds": 60, "words": 10, "bookKey": "bk1"},
                {"day": "2024-01-01", "startMillis": ${baseDayStart + 2000L}, "seconds": 60, "words": 10, "bookKey": "bk1"}
              ],
              "manual": []
            }
        """.trimIndent()
        val plan = planManualImport(parseImportText(json).rows, library, emptyList(), zoneOffsetMinutes = 0)
        // Third row is exact duplicate of second in same file -> skipped; first two differ by startMillis -> kept.
        assertEquals(2, plan.sessionsToImport.size)
        assertEquals(1, plan.skippedDuplicate)
        assertEquals(2, plan.sessionsToImport.map { it.key }.toSet().size)
        assertTrue(plan.sessionsToImport.all { it.key.startsWith("is-") })

        val (keys, existingSessions) = existingFromPlan(plan.sessionsToImport)
        val reimport = planManualImport(
            parseImportText(json).rows, library, emptyList(),
            zoneOffsetMinutes = 0, existingSessionKeys = keys, existingSessions = existingSessions,
        )
        assertEquals(0, reimport.sessionsToImport.size)
        assertEquals(3, reimport.skippedDuplicate)
    }

    @Test
    fun `own CSV export roundtrip dedups sessions via coarse fallback when startMillis absent`() {
        // Use distinct per-session metrics since app CSV columns intentionally stay unchanged
        // (no startMillis column): identical no-startMillis rows dedup conservatively.
        val csvSessions = listOf(
            ExportSessionRecord("bk1", "2024-01-01", baseDayStart + 1_000L, baseDayStart + 61_000L, 60L, 500L, "Book One"),
            ExportSessionRecord("bk1", "2024-01-01", baseDayStart + 3_600_000L, baseDayStart + 3_690_000L, 90L, 700L, "Book One"),
            ExportSessionRecord("bk2", "2024-01-02", baseDayStart + 86_400_000L, baseDayStart + 86_520_000L, 120L, 0L, "Book Two"),
        )
        val csv = buildExportCsv(csvSessions, sampleManual())
        val parsed = parseImportText("\uFEFF$csv")
        assertEquals("csv", parsed.format)
        assertEquals(4, parsed.rows.size)
        assertEquals(3, parsed.rows.count { it.source == "session" })
        assertEquals(1, parsed.rows.count { it.source == "manual" })

        val first = planManualImport(parsed.rows, library, emptyList(), zoneOffsetMinutes = 0)
        assertEquals(3, first.sessionsToImport.size)
        assertEquals(1, first.toImport.size)
        assertEquals(0, first.skippedTotal)

        // Simulate DB holding these sessions (which DO have startMillis in DB) and manual entries.
        val existingSessions = first.sessionsToImport.map { s ->
            ExistingSessionItem(s.key, s.day, s.seconds, s.words, s.bookKey, s.startMillis)
        }
        val existingManual = first.toImport.map { ExistingManualItem(it.day, it.seconds, it.words, it.bookKey) }

        val second = planManualImport(
            rows = parsed.rows,
            books = library,
            existingManual = existingManual,
            zoneOffsetMinutes = 0,
            existingSessionKeys = existingSessions.mapNotNull { it.key },
            existingSessions = existingSessions,
        )
        assertEquals(0, second.sessionsToImport.size)
        assertEquals(0, second.toImport.size)
        assertEquals(4, second.skippedDuplicate)
    }

    @Test
    fun `CSV session rows without startMillis dedup conservatively while startMillis distinguishes sessions`() {
        val noStart = listOf(
            RawImportRow(day = "2024-01-01", seconds = 60, words = 10, bookKey = "bk1", source = "session"),
            RawImportRow(day = "2024-01-01", seconds = 60, words = 10, bookKey = "bk1", source = "session"),
        )
        val conservative = planManualImport(noStart, library, emptyList(), zoneOffsetMinutes = 0)
        assertEquals(1, conservative.sessionsToImport.size)
        assertEquals(1, conservative.skippedDuplicate)

        val withStart = listOf(
            noStart[0].copy(startMillis = baseDayStart + 1_000L),
            noStart[1].copy(startMillis = baseDayStart + 500_000L),
        )
        val fine = planManualImport(withStart, library, emptyList(), zoneOffsetMinutes = 0)
        assertEquals(2, fine.sessionsToImport.size)
        assertEquals(0, fine.skippedDuplicate)
    }

    @Test
    fun `external CSV with source and startMillis columns keeps distinct sessions and shares maxRows cap`() {
        val csv = buildString {
            append("date,seconds,words,bookKey,source,startMillis,key\n")
            append("2024-01-01,60,10,bk1,session,${baseDayStart + 1000L},k-a\n")
            append("2024-01-01,60,10,bk1,session,${baseDayStart + 2000L},k-b\n")
            append("2024-01-01,20,0,bk1,manual,,m-note-1\n")
            append("2024-01-01,21,0,bk1,manual,,m-note-2\n")
        }
        val parsed = parseImportText(csv)
        val uncapped = planManualImport(parsed.rows, library, emptyList(), zoneOffsetMinutes = 0)
        assertEquals(2, uncapped.sessionsToImport.size)
        assertEquals(2, uncapped.toImport.size)
        assertEquals(setOf("k-a", "k-b"), uncapped.sessionsToImport.map { it.key }.toSet())

        val capped = planManualImport(parsed.rows, library, emptyList(), maxRows = 3, zoneOffsetMinutes = 0)
        assertEquals(3, capped.totalToImport)
        assertEquals(2, capped.sessionsToImport.size)
        assertEquals(1, capped.toImport.size)
        assertEquals(1, capped.skippedOverflow)
        assertEquals(1, capped.skippedTotal)
    }

    @Test
    fun `existing session keys alone prevent key collisions and cross table rows are independent`() {
        val rows = listOf(
            RawImportRow(day = "2024-01-01", startMillis = baseDayStart, seconds = 60, words = 10, bookKey = "bk1", source = "session", key = "dup-pk"),
            RawImportRow(day = "2024-01-01", startMillis = baseDayStart + 999_999L, seconds = 90, words = 10, bookKey = "bk1", source = "session", key = "dup-pk"),
            // Same metrics as session row, but manual source -> separate table, must NOT cross-dedup.
            RawImportRow(day = "2024-01-01", seconds = 60, words = 10, bookKey = "bk1", source = "manual"),
        )
        val plan = planManualImport(
            rows, library, emptyList(),
            zoneOffsetMinutes = 0,
            existingSessionKeys = listOf("dup-pk"),
        )
        // Both session rows have primary key already in DB -> skipped as duplicates (never REPLACE old data).
        assertEquals(0, plan.sessionsToImport.size)
        // Manual row still imports into manual_stats.
        assertEquals(1, plan.toImport.size)
        assertEquals(2, plan.skippedDuplicate)

        val onlyFirstFileCollision = planManualImport(rows.drop(1).take(1) + rows.take(1).map { it.copy(key = "dup-pk") }, library, emptyList())
        assertEquals(1, onlyFirstFileCollision.sessionsToImport.size)
        assertEquals(1, onlyFirstFileCollision.skippedDuplicate)
        assertNotEquals("", onlyFirstFileCollision.sessionsToImport[0].key)
    }
}
