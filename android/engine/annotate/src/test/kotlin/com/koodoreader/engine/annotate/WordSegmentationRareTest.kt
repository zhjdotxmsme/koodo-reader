package com.koodoreader.engine.annotate

import com.koodoreader.core.common.Utf16Clusters
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WordSegmentationRareTest {

    private fun cp(v: Int): String = String(Character.toChars(v))

    @Test
    fun `supplementary CJK ideographs form one CJK run per cluster not split halves`() {
        val s = cp(0x20000) + cp(0x30EDE) + "汉" // Plane 2 (D840 lead), Plane 3 (D880 lead), BMP Han
        val words = WordSegmentation.segment(s)
        // All adjacent CJK runs merge by script so they form a single CJK run of length 6:
        assertEquals(1, words.size, "consecutive CJK code points share Script.CJK so they merge into one run of 5 UTF-16 units")
        assertEquals(0 to s.length, words[0].start to words[0].end)
        assertEquals(WordSegmentation.Script.CJK, words[0].script)
    }

    @Test
    fun `supplementary CJK separated by Latin stays intact in wordAt slices`() {
        val s = cp(0x30EDE) + "abc" + cp(0x20000)
        val first = WordSegmentation.wordAt(s, 1) // inside first surrogate pair's UTF-16 span
        assertTrue(first != null)
        assertEquals(cp(0x30EDE), s.substring(first!!.start, first.end), "wordAt slice must contain full Ext G char")
        val last = WordSegmentation.wordAt(s, s.length - 1) // inside trailing low surrogate
        assertTrue(last != null)
        assertEquals(cp(0x20000), s.substring(last!!.start, last.end), "wordAt on trailing low surrogate must still slice whole char")
    }
}
