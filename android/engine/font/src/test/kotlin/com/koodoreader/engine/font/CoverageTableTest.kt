package com.koodoreader.engine.font

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CoverageTableTest {

    @Test
    fun `fromRanges merges overlapping and adjacent intervals and binary searches`() {
        val cov = CoverageTable.fromRanges(
            listOf(
                IntRange(20, 30),
                IntRange(10, 15),
                IntRange(16, 19), // adjacent to [10,15] -> merges to [10,20]? 16 == 15+1, 20 == 19+1 -> merges all [10,30]
                IntRange(100, 100),
            ),
        )
        assertEquals(2, cov.intervalCount)
        assertEquals(listOf(IntRange(10, 30), IntRange(100, 100)), cov.toRangesList())
        assertEquals(22, cov.countCodePoints())
        assertFalse(cov.hasCodePoint(9))
        assertTrue(cov.hasCodePoint(10))
        assertTrue(cov.hasCodePoint(30))
        assertFalse(cov.hasCodePoint(31))
        assertFalse(cov.hasCodePoint(99))
        assertTrue(cov.hasCodePoint(100))
        assertFalse(cov.hasCodePoint(101))
        assertFalse(cov.hasCodePoint(-1))
        assertFalse(cov.hasCodePoint(0x110000))
    }

    @Test
    fun `collectRangesIntersecting clips intervals and appends to output`() {
        val cov = CoverageTable.fromRanges(listOf(IntRange(10, 20), IntRange(30, 50), IntRange(80, 90)))
        val out = mutableListOf(IntRange(1, 2))
        cov.collectRangesIntersecting(15, 82, out)
        assertEquals(listOf(IntRange(1, 2), IntRange(15, 20), IntRange(30, 50), IntRange(80, 82)), out)

        val none = mutableListOf<IntRange>()
        cov.collectRangesIntersecting(55, 70, none)
        assertTrue(none.isEmpty())
    }

    @Test
    fun `CSS unicode-range formats uppercase hex and omits singleton dash`() {
        val cov = CoverageTable.fromRanges(listOf(IntRange(0x20000, 0x20003), IntRange(0x20010, 0x20010), IntRange(0x61, 0x61)))
        assertEquals("U+61, U+20000-20003, U+20010", cov.toCssUnicodeRange())
    }

    @Test
    fun `codePointsSorted round-trips through build`() {
        val input = listOf(5, 1, 9, 3, 9, 0x20000)
        val cov = CoverageTable.build(input)
        assertTrue(cov.codePointsSorted().contentEquals(intArrayOf(1, 3, 5, 9, 0x20000)))
        val rebuilt = CoverageTable.fromRanges(cov.toRangesList())
        assertEquals(cov.codePointsSorted().toList(), rebuilt.codePointsSorted().toList())
    }
}
