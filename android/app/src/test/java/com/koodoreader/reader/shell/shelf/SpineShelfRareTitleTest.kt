package com.koodoreader.reader.shell.shelf

import com.koodoreader.core.common.Utf16Clusters
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SpineShelfRareTitleTest {

    private fun cp(v: Int): String = String(Character.toChars(v))

    @Test
    fun `vertical spine lines keep supplementary book title chars intact`() {
        val raw = cp(0x20000) + cp(0x30EDE) + "藏书楼" + cp(0x20BB7)
        val clean = SpineShelfLogic.cleanSpineTitle(raw, maxChars = 4)
        val lines = Utf16Clusters.splitClusters(clean)
        val verticalText = lines.joinToString("\n")
        val splitByNewline = verticalText.split("\n")
        assertEquals(4, splitByNewline.size, "4 characters must produce exactly 4 vertical lines")
        assertTrue(splitByNewline.all { Utf16Clusters.hasOnlyWellFormedSurrogates(it) }, "no vertical line may contain half a surrogate")
        assertEquals(cp(0x20000), splitByNewline[0], "first vertical line is the first whole Ext B character")
        assertEquals(cp(0x30EDE), splitByNewline[1], "second vertical line is the whole Plane 3 character")
    }

    @Test
    fun `cleanSpineTitle limits by character clusters not UTF-16 code units`() {
        val s = cp(0x20000).repeat(5)
        val clean = SpineShelfLogic.cleanSpineTitle(s, maxChars = 2)
        assertEquals(2, Utf16Clusters.countClusters(clean), "maxChars=2 must keep 2 ideographs even though that is 4 UTF-16 units")
    }
}
