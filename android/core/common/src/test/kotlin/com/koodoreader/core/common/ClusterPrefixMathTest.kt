package com.koodoreader.core.common

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ClusterPrefixMathTest {

    private fun cp(v: Int): String = String(Character.toChars(v))

    @Test
    fun `prefix at cluster boundaries is sum of cluster advances plus inter-cluster spacing`() {
        val text = "A" + cp(0x20000) + "B" // clusters: [0,1), [1,3), [3,4)
        // Per-position advances: surrogate pair splits equally across its 2 units, sum per cluster = advance.
        val posAdv = floatArrayOf(6f, 10f, 10f, 8f)
        val prefix = ClusterPrefixMath.buildPrefix(posAdv, text, letterSpacingPx = 2f)
        assertEquals(0f, prefix[0], 0.001f)
        assertEquals(6f, prefix[1], 0.001f, "after cluster A: 6, no trailing ls")
        assertEquals(6f + 20f + 2f, prefix[3], 0.001f, "after Ext B cluster: 6 + 20 + 2 ls")
        assertEquals(6f + 20f + 2f + 8f + 2f, prefix[4], 0.001f, "after B cluster: + 8 + 2 ls")
        for (i in 0 until text.length) {
            assertTrue(prefix[i + 1] >= prefix[i], "prefix monotonically non-decreasing at $i")
        }
    }

    @Test
    fun `zero letter spacing preserves whole shaped ligature advance`() {
        // Simulate ligature advance 12 across 2 positions (e.g. "fi") followed by space-free CJK 10:
        val posAdv = floatArrayOf(6f, 6f, 10f)
        val prefix = ClusterPrefixMath.buildPrefix(posAdv, "fi汉", 0f)
        assertEquals(22f, prefix[3], 0.001f, "total advance includes ligature 12 + Han 10")
    }
}
