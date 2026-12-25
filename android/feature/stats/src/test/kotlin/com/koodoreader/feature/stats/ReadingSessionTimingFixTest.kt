package com.koodoreader.feature.stats

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * JUnit5 pure-JVM regression tests for interval settlement on position change,
 * exact millisecond anti-idle cap accounting, and session sub-second isolation.
 */
class ReadingSessionTimingFixTest {

    private val store = InMemoryReadingSessionStore()
    private var now = 100_000L

    private fun repo(
        maxPageSeconds: Long = 600L,
        idleTimeoutMillis: Long = ReadingSessionRepository.DEFAULT_IDLE_TIMEOUT_MILLIS,
    ) = ReadingSessionRepository(
        store = store,
        zoneOffsetMinutes = { 0 },
        nowMillis = { now },
        idleTimeoutMillis = idleTimeoutMillis,
        maxPageSeconds = maxPageSeconds,
    )

    @Test
    fun `position change without prior tick settles wall interval and credits words once`() = runBlocking {
        val r = repo(maxPageSeconds = 600L)
        now = 100_000L
        r.begin("b1")

        now += 45_000L
        r.onPositionChanged(wordsDelta = 120L) // no tick() called before this callback
        now += 10_000L
        r.tick()
        r.end()

        val sessions = r.loadSessionsForStats()
        assertEquals(55L, sessions.sumOf { it.seconds })
        assertEquals(120L, sessions.sumOf { it.words })
    }

    @Test
    fun `position change settles old page budget before resetting cap for new page`() = runBlocking {
        val r = repo(maxPageSeconds = 60L, idleTimeoutMillis = 120_000L)
        r.begin("b1")

        now += 50_000L
        r.onPositionChanged() // old page used 50s of its 60s budget; new page gets fresh 60s
        now += 50_000L
        r.tick() // new page gets 50s (not capped by old page's 50s)
        r.end()

        assertEquals(100L, r.loadSessionsForStats().sumOf { it.seconds })
    }

    @Test
    fun `non integral 5400ms ticks never exceed 600s cap`() = runBlocking {
        val r = repo(maxPageSeconds = 600L)
        r.begin("b1")
        repeat(200) {
            now += 5_400L
            r.tick()
        }
        r.end()

        val total = r.loadSessionsForStats().sumOf { it.seconds }
        assertTrue(total <= 600L, "expected <= 600s but got $total")
        assertEquals(600L, total)
    }

    @Test
    fun `non integral 5900ms ticks never exceed 600s cap`() = runBlocking {
        val r = repo(maxPageSeconds = 600L)
        r.begin("b1")
        repeat(150) {
            now += 5_900L
            r.tick()
        }
        r.end()

        val total = r.loadSessionsForStats().sumOf { it.seconds }
        assertTrue(total <= 600L, "expected <= 600s but got $total")
        assertEquals(600L, total)
    }

    @Test
    fun `varied non integral tick intervals respect cap`() = runBlocking {
        val r = repo(maxPageSeconds = 600L)
        val gaps = longArrayOf(5_400L, 5_900L, 4_100L, 6_700L, 5_300L, 6_300L, 4_900L, 5_800L)
        r.begin("b1")
        repeat(40) {
            for (g in gaps) {
                now += g
                r.tick()
            }
        }
        r.end()

        val total = r.loadSessionsForStats().sumOf { it.seconds }
        assertTrue(total <= 600L, "expected <= 600s but got $total")
        assertEquals(600L, total)
    }

    @Test
    fun `mixed non integral ticks and page callbacks credit exact words and wall time when uncapped`() = runBlocking {
        val r = repo(maxPageSeconds = 0L)
        r.begin("b1")
        var expectedWords = 0L
        var totalMs = 0L
        repeat(20) {
            now += 5_400L
            totalMs += 5_400L
            r.tick(wordsDelta = 7L)
            expectedWords += 7L
            now += 4_900L
            totalMs += 4_900L
            r.onPositionChanged(wordsDelta = 5L)
            expectedWords += 5L
        }
        r.end()

        val sessions = r.loadSessionsForStats()
        assertEquals(totalMs / 1000L, sessions.sumOf { it.seconds })
        assertEquals(expectedWords, sessions.sumOf { it.words })
    }

    @Test
    fun `backward page turn with zero words still settles real wall interval`() = runBlocking {
        val r = repo(maxPageSeconds = 600L)
        r.begin("b1")
        now += 12_500L
        r.onPositionChanged(wordsDelta = 0L) // e.g. backward flip triggers callback
        now += 2_500L
        r.tick()
        r.end()

        assertEquals(15L, r.loadSessionsForStats().sumOf { it.seconds })
    }

    @Test
    fun `position change across midnight splits days without tick`() = runBlocking {
        val r = repo()
        now = 1_704_153_598_000L // 2024-01-01T23:59:58Z
        r.begin("b1")
        now += 4_000L // 2024-01-02T00:00:02Z
        r.onPositionChanged()
        r.end()

        val byDay = r.loadSessionsForStats().associate { it.day.toString() to it.seconds }
        assertEquals(2L, byDay["2024-01-01"])
        assertEquals(2L, byDay["2024-01-02"])
    }

    @Test
    fun `idle position change drops gap resets cap and credits words once`() = runBlocking {
        val r = repo(maxPageSeconds = 60L, idleTimeoutMillis = 120_000L)
        r.begin("b1")
        now += 50_000L
        r.tick() // 50s on old page
        now += 600_000L
        r.onPositionChanged(wordsDelta = 200L) // 10 min background dropped, fresh page budget
        now += 40_000L
        r.tick() // fresh 40s not swallowed by old 50s cap usage
        r.end()

        val sessions = r.loadSessionsForStats()
        assertEquals(90L, sessions.sumOf { it.seconds })
        assertEquals(200L, sessions.sumOf { it.words })
    }

    @Test
    fun `sub second carry from closed book does not leak into next book`() = runBlocking {
        val r = repo()
        now = 100_000L
        r.begin("book-a")
        now += 400L
        r.tick() // 400ms stays in pendingMillis of book A
        r.begin("book-b") // closes A, resets pendingMillis
        now += 700L
        r.tick() // 700ms alone is < 1000ms
        r.end()

        assertEquals(0L, r.totalSecondsFor("book-b"))
    }
}
