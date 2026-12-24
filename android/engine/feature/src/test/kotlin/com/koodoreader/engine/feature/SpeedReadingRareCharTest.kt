package com.koodoreader.engine.feature

import com.koodoreader.core.common.Utf16Clusters
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SpeedReadingRareCharTest {

    private fun cp(v: Int): String = String(Character.toChars(v))

    @Test
    fun `single supplementary word pivot covers whole character`() {
        val word = cp(0x20000)
        val (before, pivot, after) = SpeedReading.splitAtPivot(word)
        assertEquals("", before)
        assertEquals(word, pivot, "pivot of a lone Ext B character must be the whole pair, not low surrogate")
        assertEquals("", after)
    }

    @Test
    fun `orpIndex and splitAtPivot align to cluster starts including IVS`() {
        val ivs = "葛" + cp(0xE0100)
        val s = "a" + cp(0x20000) + ivs + "bc"
        val idx = SpeedReading.orpIndex(s)
        assertTrue(idx in Utf16Clusters.clusterBoundaries(s).toList(), "orpIndex must be a cluster boundary")
        val (before, pivot, after) = SpeedReading.splitAtPivot(s, idx)
        assertEquals(before + pivot + after, s, "before+pivot+after must reconstruct original")
        assertTrue(Utf16Clusters.hasOnlyWellFormedSurrogates(pivot), "pivot segment must not hold unpaired surrogates")
    }

    @Test
    fun `long unbroken supplementary token is chunked without splitting surrogate pairs`() {
        val longToken = (1..20).map { cp(0x20000 + it) }.joinToString("")
        val sr = SpeedReading(maxChunkChars = 7) // odd UTF-16 size: forces boundary alignment work
        val chunks = sr.chunks(longToken)
        assertTrue(chunks.isNotEmpty())
        assertEquals(longToken, chunks.joinToString("") { it.text }, "concatenated RSVP chunks must equal original token")
        assertTrue(chunks.all { Utf16Clusters.hasOnlyWellFormedSurrogates(it.text) }, "no chunk may split a surrogate pair")
        assertTrue(chunks.all { Utf16Clusters.countClusters(it.text) <= 4 }, "each chunk at most 3 whole Ext B clusters (7 units fits 3)")
    }
}
