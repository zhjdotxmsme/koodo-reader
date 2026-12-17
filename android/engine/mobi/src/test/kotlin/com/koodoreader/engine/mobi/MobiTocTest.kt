package com.koodoreader.engine.mobi

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The MOBI table of contents.
 *
 * A MOBI stores its directory in one of three places (see [MobiToc]); these
 * cases cover the two that are implemented, plus the byte→character offset
 * conversion they depend on.
 */
class MobiTocTest {

    /** A byte→character map for ASCII, where the two are the same. */
    private val identity: (Int) -> Int = { it }

    @Test
    fun `an anchor before a heading becomes a directory entry`() {
        val text = """
            <html><body>
            <mbp:toc><a id="ch1"></a></mbp:toc><h1>第一章 起点</h1><p>正文</p>
            <mbp:toc><a id="ch2"></a></mbp:toc><h1>第二章 继续</h1><p>正文</p>
            </body></html>
        """.trimIndent()

        val toc = MobiToc.parse(text, identity)

        assertEquals(2, toc.size)
        assertEquals("第一章 起点", toc[0].title)
        assertEquals("第二章 继续", toc[1].title)
        assertEquals("ch1", toc[0].anchor)
        assertEquals("ch2", toc[1].anchor)
    }

    @Test
    fun `the entries carry increasing character offsets`() {
        val text = """
            <mbp:toc><a id="a"></a></mbp:toc><h1>甲</h1>
            <mbp:toc><a id="b"></a></mbp:toc><h1>乙</h1>
        """.trimIndent()

        val toc = MobiToc.parse(text, identity)

        assertEquals(2, toc.size)
        assertTrue(toc[0].startOffset < toc[1].startOffset)
        // Each entry ends where the next one starts.
        assertEquals(toc[1].startOffset, toc[0].endOffset)
    }

    @Test
    fun `a filepos entry resolves through the byte map`() {
        // A guide pointing at an NCX whose entries carry filepos byte offsets.
        val ncx = """
            <ncx>
              <navMap>
                <navPoint id="n1">
                  <navLabel><text>序章</text></navLabel>
                  <content src="filepos:0000000100"/>
                </navPoint>
                <navPoint id="n2">
                  <navLabel><text>第一章</text></navLabel>
                  <content src="filepos:0000000200"/>
                </navPoint>
              </navMap>
            </ncx>
        """.trimIndent()

        // The map is deliberately not the identity: the byte offsets are
        // halved, standing in for a multi-byte charset.
        val half: (Int) -> Int = { it / 2 }
        val toc = MobiToc.parse(text = "", byteToChar = half, ncx = ncx)

        assertEquals(2, toc.size)
        assertEquals("序章", toc[0].title)
        assertEquals(50, toc[0].startOffset)
        assertEquals(100, toc[1].startOffset)
    }

    @Test
    fun `nested nav points get increasing levels`() {
        val ncx = """
            <ncx><navMap>
              <navPoint id="p1">
                <navLabel><text>第一部</text></navLabel>
                <content src="filepos:0000000010"/>
                <navPoint id="p1a">
                  <navLabel><text>第一章</text></navLabel>
                  <content src="filepos:0000000020"/>
                </navPoint>
              </navPoint>
            </navMap></ncx>
        """.trimIndent()

        val toc = MobiToc.parse("", identity, ncx)

        assertEquals(2, toc.size)
        assertEquals("第一部", toc[0].title)
        assertEquals(1, toc[0].level)
        assertEquals("第一章", toc[1].title)
        assertTrue(toc[1].level > toc[0].level, "levels=${toc.map { it.level }}")
    }

    @Test
    fun `a book without any directory yields nothing`() {
        val toc = MobiToc.parse("<html><body><p>只有正文</p></body></html>", identity)
        assertTrue(toc.isEmpty())
    }

    @Test
    fun `a heading without an anchor is not an entry`() {
        // Without the anchor there is nothing to jump to, so the heading is
        // just text.
        val toc = MobiToc.parse("<h1>第一章</h1><p>正文</p>", identity)
        assertTrue(toc.isEmpty())
    }

    @Test
    fun `the byte map converts a multibyte offset to a character offset`() {
        val raw = "第一章".toByteArray(Charsets.UTF_8)
        assertEquals(9, raw.size)

        val offsets = ByteToCharOffsets(raw, Charsets.UTF_8, trimmedStart = 0)

        // 3 bytes per Chinese character.
        assertEquals(0, offsets.charOffsetOf(0))
        assertEquals(1, offsets.charOffsetOf(3))
        assertEquals(2, offsets.charOffsetOf(6))
    }

    @Test
    fun `the byte map clamps an offset past the end`() {
        val raw = "abc".toByteArray(Charsets.UTF_8)
        val offsets = ByteToCharOffsets(raw, Charsets.UTF_8, trimmedStart = 0)

        // Past the end: the last character's offset.
        assertEquals(2, offsets.charOffsetOf(999))
        assertEquals(-1, offsets.charOffsetOf(-1))
    }

    @Test
    fun `the byte map accounts for trimmed leading nuls`() {
        val raw = byteArrayOf(0, 0, 0) + "abc".toByteArray(Charsets.UTF_8)
        // Three NULs trimmed: the first character now starts at byte 3.
        val offsets = ByteToCharOffsets(raw, Charsets.UTF_8, trimmedStart = 3)

        assertEquals(0, offsets.charOffsetOf(3))
    }
}
