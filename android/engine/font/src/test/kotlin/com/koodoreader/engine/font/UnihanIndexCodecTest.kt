package com.koodoreader.engine.font

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class UnihanIndexCodecTest {

    @Test
    fun `round trip preserves multibyte UTF-8 pinyin strings and radicals with byte-exact pool offsets`() {
        val entries = listOf(
            UnihanEntry(0x3400, "qiū", 5, 1, 4, hasMandarin = true),
            UnihanEntry(0x20bb7, "yǎn", 6, 30, 3, hasMandarin = true),
            UnihanEntry(0x30ede, "biáng", 58, 162, 54, hasMandarin = true),
            UnihanEntry(0xf900, "", 10, 151, 3, hasMandarin = false), // empty pinyin at pool offset 0
            UnihanEntry(0x4e2d, "zhōng zhòng", 4, 2, 3, hasMandarin = true), // polyphonic with non-ASCII tones
            UnihanEntry(0x31350, "qí", 5, 1, 4, hasMandarin = true),
        )
        val bytes = UnihanIndexCodec.encode(entries)
        val idx = UnihanIndex.fromByteArray(bytes)
        assertEquals(entries.size, idx.size)

        // Entries were stored sorted by codePoint
        val expectedSorted = entries.sortedBy { it.codePoint }
        for (e in expectedSorted) {
            assertEquals(e, idx.lookup(e.codePoint), "mismatch for U+${e.codePoint.toString(16)}")
        }
        assertNull(idx.lookup(0x3401))
        assertNull(idx.lookup(-1))
        assertNull(idx.lookup(0x110000))

        val grass = idx.lookup(0x3400)!!
        assertEquals(String(Character.toChars(0x2F00)), grass.radicalGlyph)
        assertEquals(162, idx.lookup(0x30ede)!!.radical)
        assertTrue(idx.lookup(0x30ede)!!.radicalGlyph.isNotEmpty())
        assertFalse(idx.lookup(0xf900)!!.hasMandarin)
    }

    @Test
    fun `binary search finds first and last records and dedupes duplicate code points`() {
        val entries = (0 until 200).map { UnihanEntry(0x3400 + it * 2, "p$it", it % 50, (it % 214) + 1, 1) }
        val idx = UnihanIndex.fromByteArray(UnihanIndexCodec.encode(entries.reversed()))
        for (e in entries) assertEquals(e, idx.lookup(e.codePoint))
        assertEquals(200, idx.size)
        assertNull(idx.lookup(0x3401))

        // Duplicate codePoint in encode is collapsed deterministically (first occurrence wins after distinctBy)
        val dup = UnihanIndex.fromByteArray(
            UnihanIndexCodec.encode(listOf(UnihanEntry(100, "first", 1, 1, 0), UnihanEntry(100, "second", 2, 2, 0))),
        )
        assertEquals(1, dup.size)
        assertEquals("first", dup.lookup(100)?.pinyin)
    }

    @Test
    fun `corrupt magic version or truncated buffers rejected with IllegalArgumentException`() {
        val good = UnihanIndexCodec.encode(listOf(UnihanEntry(0x3400, "qiū", 5, 1, 4)))
        assertThrows(IllegalArgumentException::class.java) { UnihanIndex.fromByteArray(good.copyOf(10)) }
        val badMagic = good.clone().apply { this[0] = 'X'.code.toByte() }
        assertThrows(IllegalArgumentException::class.java) { UnihanIndex.fromByteArray(badMagic) }
        val badVer = good.clone().apply { this[7] = 2 }
        assertThrows(IllegalArgumentException::class.java) { UnihanIndex.fromByteArray(badVer) }
        val badPool = good.clone().apply { this[15] = (this[15].toInt() + 1).toByte() }
        assertThrows(IllegalArgumentException::class.java) { UnihanIndex.fromByteArray(badPool) }
    }
}
