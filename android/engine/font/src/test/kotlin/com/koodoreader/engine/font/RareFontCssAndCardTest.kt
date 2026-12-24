package com.koodoreader.engine.font

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class RareFontCssAndCardTest {

    private fun slice(id: String, range: IntRange, format: String = "ttf") = RareFontSlice(
        id = id,
        path = "slices/$id.${if (format == "otf") "otf" else "ttf"}",
        bytes = 2048,
        sha256 = "b".repeat(64),
        format = format,
        unicodeRange = CoverageTable.fromRanges(listOf(range)).toCssUnicodeRange(),
        ranges = listOf(range),
    )

    @Test
    fun `CSS builder emits isolated font families, exact unicode-range and format hints`() {
        val s1 = slice("s0000", IntRange(0x31350, 0x3137f), "ttf")
        val s2 = slice("s0001", IntRange(0x30ede, 0x30ede), "otf")
        val r = RareFontCssBuilder.build(
            listOf(s1, s2),
            mapOf("s0000" to "http://127.0.0.1:38123/fonts/kf_s0000.ttf", "s0001" to "http://127.0.0.1:38123/fonts/kf_s0001.otf"),
        )
        assertEquals(listOf("KFRare_s0000", "KFRare_s0001"), r.familyNames)
        assertTrue(r.css.contains("@font-face{font-family:'KFRare_s0000';src:url('http://127.0.0.1:38123/fonts/kf_s0000.ttf') format('truetype');"))
        assertTrue(r.css.contains("unicode-range:U+31350-3137F;"))
        assertTrue(r.css.contains("format('opentype')"))
        assertFalse(r.css.contains("file://"))
        assertTrue(r.css.contains("font-display:block"))

        val stack = RareFontCssBuilder.fallbackFontFamilyValue("'LXGW', serif", r.familyNames, "serif")
        assertTrue(stack.startsWith("'LXGW'"))
        assertTrue(stack.endsWith("serif"))
        assertTrue(stack.contains("'KFRare_s0000'"))
    }

    @Test
    fun `Unihan card model labels explicit Mandarin, inherited reading and PUA`() {
        val explicit = UnihanCardModelBuilder.build(UnihanEntry(0x30ede, "biáng", 58, 162, 54, true))
        assertEquals("biáng", explicit.pinyinDisplay)
        assertEquals("", explicit.readingNote)
        assertEquals("58 画", explicit.strokesText)
        assertEquals("U+30EDE", explicit.hexLabel)
        assertTrue(explicit.radicalText.contains("162"))

        val pua = UnihanCardModelBuilder.build(UnihanEntry(0xe123, "", 5, 1, 4, false))
        assertTrue(pua.isPua)
        assertTrue(pua.readingNote.contains("PUA"))

        // Pick a compatibility char whose NFC folds to a different code point (if present in asset index)
        val compatEntry = UnihanEntry(0xfa10, "rén", 4, 9, 2, false)
        val info = UnihanCardModelBuilder.build(compatEntry)
        assertTrue(info.pinyinDisplay.isNotEmpty())
        assertTrue(info.readingNote.contains("参考读音") || info.readingNote.contains("折叠"))
    }

    @Test
    fun `synthetic multi-source manifest resolves block starts into distinct non-overlapping slices`() {
        // Self-contained synthetic manifest (no dependency on local gitignored build/ outputs).
        val srcA = slice("s0000", IntRange(0x3400, 0x34ff), "ttf")
        val srcB = slice("s0001", IntRange(0x20000, 0x200ff), "ttf")
        val srcG = slice("s0002", IntRange(0x30e00, 0x30eff), "ttf")
        val srcH = slice("s0003", IntRange(0x31350, 0x313ff), "ttf")
        val m = RareFontManifest(
            packId = "synthetic-pack",
            packVersion = "1",
            unicodeVersion = "18.0",
            slices = listOf(srcA, srcB, srcG, srcH),
        )
        val parsed = RareFontManifest.fromJsonString(m.toJsonString())
        assertEquals("synthetic-pack", parsed.packId)
        assertEquals(4, parsed.slices.size)
        val idx = RarePackIndex(parsed)
        val hSlice = idx.sliceForCodePoint(0x31350)
        assertNotNull(hSlice)
        assertTrue(hSlice!!.ranges.any { it.contains(0x31350) })
        assertTrue(hSlice.path.startsWith("slices/") && hSlice.path.endsWith(".ttf"))
        assertTrue(hSlice.sha256.length == 64)
        assertTrue(hSlice.bytes in 1024..1_000_000)

        val wanted = idx.sliceIdsForCodePoints(listOf(0x3400, 0x20000, 0x30ede, 0x31350))
        assertEquals(listOf("s0000", "s0001", "s0002", "s0003"), wanted)
    }
}
