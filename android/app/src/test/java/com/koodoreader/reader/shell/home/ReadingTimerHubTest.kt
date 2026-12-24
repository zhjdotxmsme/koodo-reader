package com.koodoreader.reader.shell.home

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class ReadingTimerHubTest {

    private var fakeNowMs: Long = 10_000L

    @BeforeEach
    fun setUp() {
        ReadingTimerHub.elapsedRealtimeOverride = { fakeNowMs }
        ReadingTimerHub.reset()
        ReadingTimerHub.selectBook(null)
    }

    @AfterEach
    fun tearDown() {
        ReadingTimerHub.reset()
        ReadingTimerHub.selectBook(null)
        ReadingTimerHub.elapsedRealtimeOverride = null
    }

    @Test
    fun `timer accumulates across pause and resume without counting paused gaps`() {
        fakeNowMs = 10_000L
        ReadingTimerHub.start("book-1")
        assertTrue(ReadingTimerHub.running.value)
        assertEquals("book-1", ReadingTimerHub.bookKey.value)

        fakeNowMs += 65_000L
        assertEquals(65_000L, ReadingTimerHub.tickIfRunning())
        assertEquals(65_000L, ReadingTimerHub.elapsedMs.value)

        ReadingTimerHub.pause()
        assertFalse(ReadingTimerHub.running.value)
        assertEquals(65_000L, ReadingTimerHub.elapsedMs.value)

        // Ten minutes pass while paused (or screen off after pause): never added.
        fakeNowMs += 600_000L
        assertEquals(65_000L, ReadingTimerHub.tickIfRunning())

        ReadingTimerHub.start("book-1")
        assertTrue(ReadingTimerHub.running.value)
        fakeNowMs += 5_000L
        assertEquals(70_000L, ReadingTimerHub.tickIfRunning())
    }

    @Test
    fun `start while already running never resets the running segment`() {
        ReadingTimerHub.start("book-1")
        fakeNowMs += 20_000L
        ReadingTimerHub.start("book-2")

        assertTrue(ReadingTimerHub.running.value)
        assertEquals(20_000L, ReadingTimerHub.tickIfRunning())
        assertEquals("book-1", ReadingTimerHub.bookKey.value)
    }

    @Test
    fun `app background pauses running timer and foreground never auto resumes`() {
        ReadingTimerHub.start("book-1")
        fakeNowMs += 30_000L
        ReadingTimerHub.onAppBackgrounded()

        assertFalse(ReadingTimerHub.running.value)
        assertTrue(ReadingTimerHub.wasRunningBeforeBg)
        assertEquals(30_000L, ReadingTimerHub.elapsedMs.value)

        // Background / screen-off duration is excluded.
        fakeNowMs += 1_800_000L
        assertEquals(30_000L, ReadingTimerHub.tickIfRunning())

        ReadingTimerHub.onAppForegrounded()
        assertFalse(ReadingTimerHub.wasRunningBeforeBg)
        assertFalse(ReadingTimerHub.running.value)
        assertEquals(30_000L, ReadingTimerHub.tickIfRunning())
    }

    @Test
    fun `pauseAndGetElapsedMs and reset clear total but keep selected book`() {
        ReadingTimerHub.selectBook("book-x")
        ReadingTimerHub.start()
        fakeNowMs += 12_345L
        assertEquals(12_345L, ReadingTimerHub.pauseAndGetElapsedMs())
        assertFalse(ReadingTimerHub.running.value)

        ReadingTimerHub.reset()
        assertEquals(0L, ReadingTimerHub.elapsedMs.value)
        assertEquals(0L, ReadingTimerHub.tickIfRunning())
        assertFalse(ReadingTimerHub.running.value)
        assertEquals("book-x", ReadingTimerHub.bookKey.value)
    }

    @Test
    fun `selectBook updates book flow independently of timer state`() {
        ReadingTimerHub.selectBook("alpha")
        assertEquals("alpha", ReadingTimerHub.bookKey.value)
        ReadingTimerHub.selectBook(null)
        assertEquals(null, ReadingTimerHub.bookKey.value)
    }
}
