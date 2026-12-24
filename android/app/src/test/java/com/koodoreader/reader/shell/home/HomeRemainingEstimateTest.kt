package com.koodoreader.reader.shell.home

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class HomeRemainingEstimateTest {

    @Test
    fun `hours and minutes estimate splits at 60 minutes boundary`() {
        val e160 = HomeRemainingEstimate.from(progress = 0.783, remainingMinutes = 160)
        assertEquals(HomeRemainingEstimate.Label.HoursMinutes(2, 40), e160)

        val e60 = HomeRemainingEstimate.from(progress = 0.5, remainingMinutes = 60)
        assertEquals(HomeRemainingEstimate.Label.HoursMinutes(1, 0), e60)

        val e61 = HomeRemainingEstimate.from(progress = 0.5, remainingMinutes = 61)
        assertEquals(HomeRemainingEstimate.Label.HoursMinutes(1, 1), e61)
    }

    @Test
    fun `under one hour uses minutes only label`() {
        assertEquals(HomeRemainingEstimate.Label.MinutesOnly(1), HomeRemainingEstimate.from(0.1, 1))
        assertEquals(HomeRemainingEstimate.Label.MinutesOnly(59), HomeRemainingEstimate.from(0.5, 59))
        assertEquals(HomeRemainingEstimate.Label.MinutesOnly(45), HomeRemainingEstimate.from(0.9, 45))
    }

    @Test
    fun `unknown remaining minutes falls back to percentage without fake numbers`() {
        assertEquals(
            HomeRemainingEstimate.Label.ReadPercentFallback,
            HomeRemainingEstimate.from(progress = 0.064, remainingMinutes = null),
            "null remainingMinutes must fall back instead of showing 0 minutes",
        )
        assertEquals(
            HomeRemainingEstimate.Label.ReadPercentFallback,
            HomeRemainingEstimate.from(progress = 0.0, remainingMinutes = null),
        )
    }

    @Test
    fun `zero remaining and finished progress keep dedicated labels`() {
        assertEquals(HomeRemainingEstimate.Label.AlmostDone, HomeRemainingEstimate.from(0.98, 0))
        assertEquals(HomeRemainingEstimate.Label.Finished, HomeRemainingEstimate.from(0.995, 0))
        assertEquals(HomeRemainingEstimate.Label.Finished, HomeRemainingEstimate.from(1.0, null))
    }
}
