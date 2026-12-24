package com.koodoreader.engine.font

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RareFontManifestTest {

    private fun slice(id: String, path: String, ranges: List<IntRange>) = RareFontSlice(
        id = id,
        path = path,
        bytes = 12345L,
        sha256 = "a".repeat(64),
        format = "ttf",
        sourceFontId = "sim-test",
        unicodeRange = CoverageTable.fromRanges(ranges).toCssUnicodeRange(),
        ranges = ranges,
    )

    private fun manifest() = RareFontManifest(
        packId = "test-pack",
        packVersion = "2026a",
        unicodeVersion = "18.0",
        slices = listOf(
            slice("s0000", "slices/s0000.ttf", listOf(IntRange(0x3400, 0x3405), IntRange(0x4e00, 0x4e05))),
            slice("s0001", "slices/s0001.ttf", listOf(IntRange(0x20000, 0x2000f), IntRange(0x30ede, 0x30ede))),
            slice("s0002", "slices/s0002.ttf", listOf(IntRange(0x31350, 0x3135f))),
        ),
    )

    @Test
    fun `JSON round trip preserves fields and sha256 validation rejects bad hash`() {
        val m = manifest()
        val json = m.toJsonString()
        val back = RareFontManifest.fromJsonString(json)
        assertEquals(m, back)

        val bad = json.replace("a".repeat(64), "nothex")
        assertThrows(IllegalArgumentException::class.java) { RareFontManifest.fromJsonString(bad) }

        val badPath = json.replace("slices/s0000.ttf", "../evil.ttf")
        assertThrows(IllegalArgumentException::class.java) { RareFontManifest.fromJsonString(badPath) }

        assertThrows(IllegalArgumentException::class.java) { RareFontManifest.fromJsonString("not json") }
    }

    @Test
    fun `overlapping slices across manifest are rejected`() {
        val m = manifest()
        val bad = m.copy(slices = m.slices + slice("s0003", "slices/s0003.ttf", listOf(IntRange(0x20005, 0x20006))))
        assertThrows(IllegalArgumentException::class.java) { RareFontManifest.fromJsonString(bad.toJsonString()) }
    }

    @Test
    fun `index maps code points and text to minimal slices skipping installed`() {
        val idx = RarePackIndex(manifest())
        assertEquals("s0000", idx.sliceForCodePoint(0x3400)?.id)
        assertEquals("s0000", idx.sliceForCodePoint(0x3405)?.id)
        assertNull(idx.sliceForCodePoint(0x3406))
        assertEquals("s0001", idx.sliceForCodePoint(0x20005)?.id)
        assertNull(idx.sliceForCodePoint(0x20010))

        val extB = String(Character.toChars(0x20005))
        val extBNext = String(Character.toChars(0x20006)) // same slice s0001
        val gChar = String(Character.toChars(0x30ede))     // also s0001
        val hChar = String(Character.toChars(0x31350))     // s0002
        val text = "普通汉字 $extB$extBNext $gChar 后接 $hChar 结束 FE00：\uFE00"

        assertEquals(listOf("s0001", "s0002"), idx.missingSlicesForText(text))
        assertEquals(listOf("s0002"), idx.missingSlicesForText(text, installedIds = setOf("s0000", "s0001")))
        assertTrue(idx.missingSlicesForText(text, installedIds = setOf("s0000", "s0001", "s0002")).isEmpty())
    }
}
