package com.koodoreader.reader.shell

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ReadingClockLogicTest {

    @Test
    fun forward_progress_estimates_words_from_total_chars() {
        // 1% of 300,000 chars = 3,000 words -> capped by per-step max (4,000 here 3,000).
        assertEquals(3_000L, estimateWordsDelta(300_000L, 0.01))
        assertEquals(300L, estimateWordsDelta(300_000L, 0.001))
    }

    @Test
    fun backward_or_zero_delta_credits_no_words() {
        assertEquals(0L, estimateWordsDelta(300_000L, 0.0))
        assertEquals(0L, estimateWordsDelta(300_000L, -0.25))
    }

    @Test
    fun large_jump_is_capped_at_one_percent_not_full_book() {
        // Jumping 40% via TOC must not credit 40% of the book's words.
        assertEquals(estimateWordsDelta(200_000L, 0.01), estimateWordsDelta(200_000L, 0.40))
    }
}
