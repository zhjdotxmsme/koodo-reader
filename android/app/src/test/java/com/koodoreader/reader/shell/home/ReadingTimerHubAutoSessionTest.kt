package com.koodoreader.reader.shell.home

import com.koodoreader.feature.stats.IsoDay
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * JUnit5 pure-JVM tests for ReadingTimerHub auto-session dedup, epoch segments,
 * startedAtEpochMillis and midnight splitting. Never touches Android SystemClock.
 */
class ReadingTimerHubAutoSessionTest {

    private var fakeMonoMs = 10_000L
    private var fakeWallMs = 1_700_000_000_000L
    private var autoActive = false

    @BeforeEach
    fun setUp() {
        fakeMonoMs = 10_000L
        fakeWallMs = 1_700_000_000_000L
        autoActive = false
        ReadingTimerHub.elapsedRealtimeOverride = { fakeMonoMs }
        ReadingTimerHub.wallClockMillis = { fakeWallMs }
        ReadingTimerHub.autoSessionActiveProvider = { autoActive }
        ReadingTimerHub.reset()
        ReadingTimerHub.selectBook(null)
    }

    @AfterEach
    fun tearDown() {
        ReadingTimerHub.reset()
        ReadingTimerHub.selectBook(null)
        ReadingTimerHub.elapsedRealtimeOverride = null
        ReadingTimerHub.wallClockMillis = { System.currentTimeMillis() }
        ReadingTimerHub.autoSessionActiveProvider = null
    }

    private fun advanceBoth(deltaMs: Long) {
        fakeMonoMs += deltaMs
        fakeWallMs += deltaMs
    }

    @Test
    fun `running timer auto suspends when auto session starts and stays paused afterwards`() {
        ReadingTimerHub.start("book-1")
        advanceBoth(20_000L)
        assertEquals(20_000L, ReadingTimerHub.tickIfRunning())

        // Reader's automatic session starts while Home timer was running.
        autoActive = true
        assertEquals(20_000L, ReadingTimerHub.tickIfRunning())
        assertFalse(ReadingTimerHub.running.value)
        assertTrue(ReadingTimerHub.pausedForAutoSession)
        assertEquals(20_000L, ReadingTimerHub.elapsedMs.value)

        // 10 minutes of reading via the auto session must not also accumulate in manual timer.
        advanceBoth(600_000L)
        assertEquals(20_000L, ReadingTimerHub.tickIfRunning())

        // Auto session ends; timer remains paused so overlapping time cannot double count.
        autoActive = false
        ReadingTimerHub.onAppForegrounded()
        assertFalse(ReadingTimerHub.running.value)
        assertTrue(ReadingTimerHub.pausedForAutoSession)
        assertEquals(20_000L, ReadingTimerHub.tickIfRunning())

        // Explicit user resume starts a disjoint segment.
        ReadingTimerHub.start("book-1")
        assertTrue(ReadingTimerHub.running.value)
        assertFalse(ReadingTimerHub.pausedForAutoSession)
        advanceBoth(5_000L)
        assertEquals(25_000L, ReadingTimerHub.tickIfRunning())

        val segments = ReadingTimerHub.consumeSegmentsForSave()
        assertEquals(2, segments.size)
        assertEquals(25_000L, segments.sumOf { it.second - it.first })
        // Disjoint and ordered.
        assertTrue(segments[0].second <= segments[1].first)
        assertFalse(ReadingTimerHub.running.value)
        // Non-destructive until caller resets after save.
        assertEquals(25_000L, ReadingTimerHub.elapsedMs.value)
    }

    @Test
    fun `start while auto session is active refuses to double count`() {
        autoActive = true
        ReadingTimerHub.start("book-9")
        assertFalse(ReadingTimerHub.running.value)
        assertTrue(ReadingTimerHub.pausedForAutoSession)
        assertNull(ReadingTimerHub.startedAtEpochMillis)
        advanceBoth(30_000L)
        assertEquals(0L, ReadingTimerHub.tickIfRunning())

        autoActive = false
        ReadingTimerHub.start("book-9")
        assertTrue(ReadingTimerHub.running.value)
        assertFalse(ReadingTimerHub.pausedForAutoSession)
    }

    @Test
    fun `startedAtEpochMillis and snapshot segments track earliest start and clear on reset`() {
        val baseWall = fakeWallMs
        ReadingTimerHub.selectBook("book-x")
        ReadingTimerHub.start()
        assertEquals(baseWall, ReadingTimerHub.startedAtEpochMillis)

        advanceBoth(5_000L)
        ReadingTimerHub.pause()
        assertEquals(baseWall, ReadingTimerHub.startedAtEpochMillis)

        advanceBoth(60_000L) // paused wall gap must not appear in segments
        ReadingTimerHub.start()
        assertEquals(baseWall, ReadingTimerHub.startedAtEpochMillis, "start keeps earliest segment start")

        advanceBoth(3_000L)
        val snap = ReadingTimerHub.snapshotSegmentsForSave()
        assertTrue(ReadingTimerHub.running.value, "snapshot must not pause timer")
        assertEquals(
            listOf(baseWall to (baseWall + 5_000L), (baseWall + 65_000L) to (baseWall + 68_000L)),
            snap,
        )

        ReadingTimerHub.reset()
        assertNull(ReadingTimerHub.startedAtEpochMillis)
        assertTrue(ReadingTimerHub.snapshotSegmentsForSave().isEmpty())
        assertFalse(ReadingTimerHub.pausedForAutoSession)
        assertEquals("book-x", ReadingTimerHub.bookKey.value)
    }

    @Test
    fun `splitTimerSegmentsAcrossDays splits at local midnight and handles timezone offset`() {
        val utcMidnight = IsoDay(2026, 12, 24).epochDay * 86_400_000L
        val cross = listOf((utcMidnight - 2_000L) to (utcMidnight + 3_000L))

        val utcSlices = splitTimerSegmentsAcrossDays(cross) { 0 }
        assertEquals(2, utcSlices.size)
        assertEquals("2026-12-23", utcSlices[0].day)
        assertEquals(2_000L, utcSlices[0].durationMillis)
        assertEquals("2026-12-24", utcSlices[1].day)
        assertEquals(3_000L, utcSlices[1].durationMillis)
        assertEquals(5_000L, utcSlices.sumOf { it.durationMillis })

        // UTC+8 local midnight is 16:00Z of previous day.
        val tzSlices = splitTimerSegmentsAcrossDays(cross, zoneOffsetMinutes = { 480 })
        assertEquals(1, tzSlices.size)
        assertEquals("2026-12-24", tzSlices[0].day)

        // Local midnight in UTC+8 for interval around 16:00Z.
        val slicesShifted = splitTimerSegmentsAcrossDays(
            listOf((utcMidnight + 16L * 3_600_000L - 1_000L) to (utcMidnight + 16L * 3_600_000L + 1_000L)),
            zoneOffsetMinutes = { 480 },
        )
        assertEquals(listOf("2026-12-24", "2026-12-25"), slicesShifted.map { it.day })
    }
}
