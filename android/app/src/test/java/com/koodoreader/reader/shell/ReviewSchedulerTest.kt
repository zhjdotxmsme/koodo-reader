package com.koodoreader.reader.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 间隔复习调度：三档评价推进/回退阶段，未复习视为到期。 */
class ReviewSchedulerTest {

    private val now = 1_700_000_000_000L
    private val day = 24 * 60 * 60 * 1000L

    @Test
    fun `got it advances one stage and schedules the base interval`() {
        val next = ReviewScheduler.next(ReviewState(), ReviewRating.GOT_IT, now)
        assertEquals(1, next.stage)
        assertEquals(now + day, next.dueMillis)
        assertEquals(1, next.reviews)
        val again = ReviewScheduler.next(next, ReviewRating.GOT_IT, now)
        assertEquals(2, again.stage)
        assertEquals(now + 3 * day, again.dueMillis)
    }

    @Test
    fun `know it well jumps two stages with the longer interval`() {
        val next = ReviewScheduler.next(ReviewState(), ReviewRating.KNOW_WELL, now)
        assertEquals(2, next.stage)
        assertEquals(now + 3 * day, next.dueMillis)
    }

    @Test
    fun `see soon steps back and retries in ten minutes`() {
        val next = ReviewScheduler.next(ReviewState(stage = 3), ReviewRating.SOON, now)
        assertEquals(2, next.stage)
        assertEquals(now + 10 * 60_000L, next.dueMillis)
        val floored = ReviewScheduler.next(ReviewState(stage = 0), ReviewRating.SOON, now)
        assertEquals(0, floored.stage)
    }

    @Test
    fun `stage is capped at the interval table`() {
        val max = ReviewScheduler.next(
            ReviewState(stage = ReviewScheduler.INTERVALS_DAYS.size),
            ReviewRating.GOT_IT,
            now,
        )
        assertEquals(ReviewScheduler.INTERVALS_DAYS.size, max.stage)
        assertEquals(now + 180 * day, max.dueMillis)
    }

    @Test
    fun `never-reviewed cards are due, scheduled ones only when expired`() {
        assertTrue(ReviewScheduler.isDue(null, now))
        assertFalse(ReviewScheduler.isDue(ReviewState(dueMillis = now + 1), now))
        assertTrue(ReviewScheduler.isDue(ReviewState(dueMillis = now), now))
    }

    @Test
    fun `dueKeys keeps the input order`() {
        val states = mapOf("b" to ReviewState(dueMillis = now + 1))
        assertEquals(
            listOf("a", "c"),
            ReviewScheduler.dueKeys(listOf("a", "b", "c"), states, now),
        )
    }

    @Test
    fun `review state storage round-trips and rejects junk`() {
        val state = ReviewState(stage = 2, dueMillis = 123L, reviews = 4)
        assertEquals(state, ReviewCodec.decode(ReviewCodec.encode(state)))
        assertEquals(null, ReviewCodec.decode(null))
        assertEquals(null, ReviewCodec.decode("2|oops|4"))
        assertEquals(null, ReviewCodec.decode("2|123"))
    }
}
