package com.koodoreader.core.common

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class Utf16ClustersTest {

    private fun cp(value: Int): String = String(Character.toChars(value))

    private val sample: String = buildString {
        append("A")
        append(cp(0x20000))          // Ext B, 2 UTF-16 units
        append("𰻞")                 // U+30EDE Ext G (Plane 3, high surrogate D880+), 2 units
        append("䶮")                 // Ext A BMP
        append(cp(0x4DAE))          // Ext A BMP duplicate-safe explicit
        append(cp(0xFA0C))          // CJK compatibility BMP
        append('e').append('\u0301') // base + combining accent
        append("辻").append('\uFE00')      // base + FE00
        append("葛").append(cp(0xE0100)) // base + IVS (U+E0100 is 2 UTF-16 units!)
        append("👩").append("‍").append("🔬") // emoji ZWJ sequence
        append("字")
    }

    @Test
    fun `variation selector code point U+E0100 takes two UTF-16 units`() {
        val s = cp(0x20000) + cp(0xE0100)
        assertEquals(4, s.length, "U+20000 (2) + U+E0100 (2) must be 4 UTF-16 units")
        assertEquals(4, Utf16Clusters.nextClusterEnd(s, 0), "base + IVS selector must stay one cluster")
    }

    @Test
    fun `clusters cover text with no gaps and well formed surrogates`() {
        val parts = Utf16Clusters.splitClusters(sample)
        assertEquals(sample, parts.joinToString(""), "joining clusters must reproduce original string")
        assertTrue(parts.all { Utf16Clusters.hasOnlyWellFormedSurrogates(it) }, "each cluster must not hold unpaired surrogates")
        assertTrue(parts.contains(cp(0x20000)), "Ext B char must be one whole cluster")
        assertTrue(parts.contains(cp(0x30EDE)), "Ext G char U+30EDE must be one whole cluster")
        assertTrue(parts.contains("葛" + cp(0xE0100)), "base + U+E0100 IVS pair must stay together")
        assertTrue(parts.any { it.contains('\uFE0F') || it.contains('\uFE00') }, "base + FE00 variant must stay together")
        assertTrue(parts.any { it.contains('‍') }, "ZWJ sequence must not split at ZWJ")
    }

    @Test
    fun `every index snaps to a valid cluster start and covers the index`() {
        val starts = Utf16Clusters.clusterBoundaries(sample).toSet()
        for (i in 0..sample.length) {
            val snapped = Utf16Clusters.snapToClusterStart(sample, i)
            assertTrue(snapped in starts, "snap($i)=$snapped must be one of cluster boundaries $starts")
            assertTrue(snapped <= i, "snap($i)=$snapped must not exceed index")
            val end = Utf16Clusters.nextClusterEnd(sample, snapped)
            assertTrue(i < end || i == sample.length, "index $i must lie inside cluster [$snapped,$end)")
        }
    }

    @Test
    fun `prevClusterStart and nextClusterEnd are mutually inverse on boundaries`() {
        val bounds = Utf16Clusters.clusterBoundaries(sample)
        for (k in bounds.indices) {
            val b = bounds[k]
            if (b > 0) {
                assertEquals(b, Utf16Clusters.nextClusterEnd(sample, bounds[k - 1]), "nextClusterEnd of previous boundary")
                assertEquals(bounds[k - 1], Utf16Clusters.prevClusterStart(sample, b), "prevClusterStart of boundary at index $k")
            } else {
                assertEquals(0, Utf16Clusters.prevClusterStart(sample, 0), "prevClusterStart at 0")
            }
        }
    }

    @Test
    fun `takeSafe never cuts surrogate pairs or VS sequences`() {
        for (n in -1..sample.length + 1) {
            val out = Utf16Clusters.takeSafe(sample, n)
            assertTrue(out.length <= n.coerceAtLeast(0), "takeSafe($n) length ${out.length} exceeds bound")
            assertTrue(Utf16Clusters.hasOnlyWellFormedSurrogates(out), "takeSafe($n) must keep surrogates paired")
            assertEquals(sample.startsWith(out), true, "takeSafe output must be a prefix")
        }
        assertEquals("", Utf16Clusters.takeSafe("𠀀", 1), "taking 1 unit of a 2-unit char must return empty string")
        assertEquals("𠀀", Utf16Clusters.takeSafe("𠀀b", 2), "taking 2 units must include the whole surrogate pair")
    }

    @Test
    fun `substringSafe never returns unpaired surrogates`() {
        for (a in -1..sample.length + 1) {
            for (b in -1..sample.length + 1) {
                val out = Utf16Clusters.substringSafe(sample, a, b)
                assertTrue(Utf16Clusters.hasOnlyWellFormedSurrogates(out), "substringSafe($a,$b) produced unpaired surrogate")
            }
        }
    }

    @Test
    fun `takeClusters counts code point clusters not UTF-16 length`() {
        val s = cp(0x20000) + "漢" + cp(0x30EDE) + "字"
        assertEquals(4, Utf16Clusters.countClusters(s), "4 ideographs must be 4 clusters even though 6 UTF-16 units")
        assertEquals(cp(0x20000) + "漢", Utf16Clusters.takeClusters(s, 2), "takeClusters(2) must keep first two whole ideographs")
        assertEquals(s, Utf16Clusters.takeClusters(s, 99), "large maxClusters returns full string")
    }

    @Test
    fun `isPua recognizes all three private use ranges and isIdeographic handles extensions`() {
        assertTrue(Utf16Clusters.isPua(0xE3EE), "BMP PUA must be detected")
        assertTrue(Utf16Clusters.isPua(0xF0100), "Plane 15 PUA must be detected")
        assertTrue(Utf16Clusters.isPua(0x100123), "Plane 16 PUA must be detected")
        assertFalse(Utf16Clusters.isPua(0x20000), "Ext B unified ideograph is not PUA")
        assertTrue(Utf16Clusters.isIdeographic(0x20000), "Ext B is ideographic")
        assertTrue(Utf16Clusters.isIdeographic(0x30EDE), "Ext G biang char is ideographic")
        assertFalse(Utf16Clusters.isIdeographic(0xD840), "single high surrogate value is not an ideographic code point")
    }
}
