package com.koodoreader.core.ui.component

import org.junit.Assert.assertEquals
import org.junit.Test

class BookCardTierTest {

    @Test
    fun `narrow tiles are compact`() {
        // The library grid asks for columns of at least 104dp, so a tile below
        // that is the compact tier.
        assertEquals(BookCardTier.COMPACT, BookCardTier.forWidthDp(80f))
        assertEquals(BookCardTier.COMPACT, BookCardTier.forWidthDp(99.9f))
    }

    @Test
    fun `wide tiles are regular`() {
        // A phone tile lands at ~104dp and must get the full treatment; the
        // old 140dp threshold made every phone tile compact.
        assertEquals(BookCardTier.REGULAR, BookCardTier.forWidthDp(100f))
        assertEquals(BookCardTier.REGULAR, BookCardTier.forWidthDp(104f))
        assertEquals(BookCardTier.REGULAR, BookCardTier.forWidthDp(400f))
    }

    @Test
    fun `degenerate widths stay compact instead of throwing`() {
        assertEquals(BookCardTier.COMPACT, BookCardTier.forWidthDp(0f))
        assertEquals(BookCardTier.COMPACT, BookCardTier.forWidthDp(-1f))
        assertEquals(BookCardTier.COMPACT, BookCardTier.forWidthDp(Float.NaN))
    }
}
