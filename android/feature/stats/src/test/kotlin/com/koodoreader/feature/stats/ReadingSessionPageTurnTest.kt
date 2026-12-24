package com.koodoreader.feature.stats

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Covers page-turn anti-idle reset + words crediting ([ReadingSessionRepository.onPositionChanged]).
 * Uses JUnit4 to match this module's test suite.
 */
class ReadingSessionPageTurnTest {

    private val store = InMemoryReadingSessionStore()
    private var now = 1_000L

    private fun repo(maxPageSeconds: Long = 600L) = ReadingSessionRepository(
        store = store,
        zoneOffsetMinutes = { 0 },
        nowMillis = { now },
        maxPageSeconds = maxPageSeconds,
    )

    @Test
    fun `turning pages keeps crediting beyond the per-page anti-idle cap`() = runBlocking {
        val r = repo(maxPageSeconds = 60L)
        r.begin("b1")
        // Simulate 5 minutes of continuous reading with a page turn every 30s.
        repeat(10) {
            now += 30_000L
            r.tick()
            r.onPositionChanged(wordsDelta = 300L)
        }
        r.end()
        val row = r.loadSessionsForStats().filter { it.bookKey == "b1" }
        assertEquals(300L, row.sumOf { it.seconds })
        assertEquals(3_000L, row.sumOf { it.words })
    }

    @Test
    fun `staying idle on one page still stops after maxPageSeconds`() = runBlocking {
        val r = repo(maxPageSeconds = 60L)
        r.begin("b1")
        repeat(20) {
            now += 30_000L
            r.tick()
        }
        r.end()
        assertEquals(60L, r.loadSessionsForStats().sumOf { it.seconds })
    }

    @Test
    fun `position change after long background gap starts a fresh segment without crediting gap`() = runBlocking {
        val r = repo(maxPageSeconds = 600L)
        r.begin("b1")
        now += 10_000L
        r.tick()
        // 10 minutes in background (no ticks), then turns a page:
        now += 600_000L
        r.onPositionChanged(wordsDelta = 120L)
        now += 5_000L
        r.tick()
        r.end()
        val sessions = r.loadSessionsForStats()
        assertEquals(15L, sessions.sumOf { it.seconds })
        assertEquals(120L, sessions.sumOf { it.words })
    }

    @Test
    fun `updating maxPageSeconds live takes effect without recreating repository`() = runBlocking {
        val r = repo(maxPageSeconds = 10L)
        r.begin("b1")
        now += 20_000L
        r.tick()
        r.end()
        assertEquals(10L, r.loadSessionsForStats().sumOf { it.seconds })
        r.maxPageSeconds = 0L
        r.begin("b1")
        now += 50_000L
        r.tick()
        r.end()
        assertEquals(60L, r.loadSessionsForStats().sumOf { it.seconds })
    }
}
