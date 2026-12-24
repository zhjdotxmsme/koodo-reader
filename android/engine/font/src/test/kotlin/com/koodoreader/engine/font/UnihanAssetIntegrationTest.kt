package com.koodoreader.engine.font

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Cross-language contract test: reads the real binary produced by
 * `scripts/build-unihan-index.py` with the Kotlin [UnihanIndex] reader.
 */
class UnihanAssetIntegrationTest {

    private fun assetFile(): File? {
        val candidates = listOf(
            File("../../app/src/main/assets/font/unihan_kuh1.bin"),
            File("../app/src/main/assets/font/unihan_kuh1.bin"),
            File("app/src/main/assets/font/unihan_kuh1.bin"),
            File("android/app/src/main/assets/font/unihan_kuh1.bin"),
        )
        return candidates.firstOrNull { it.isFile }
    }

    @Test
    fun `real generated Unihan binary loads and resolves rare and IVS-paired characters`() {
        val f = assetFile()
        assertNotNull(f, "expected unihan_kuh1.bin to exist at ${File("../app/src/main/assets/font/unihan_kuh1.bin").absolutePath}")
        val bytes = f!!.readBytes()
        val idx = UnihanIndex.fromByteArray(bytes)
        assertTrue(idx.size >= 100_000, "expected >=100k Unihan records, got ${idx.size}")

        val biang = idx.lookup(0x30ede)
        assertNotNull(biang)
        assertTrue(biang!!.pinyin.contains("biáng"), "biáng reading: ${biang.pinyin}")
        assertEquals(58, biang.strokes)
        assertEquals(162, biang.radical)
        assertEquals(54, biang.residualStrokes)

        val extH = idx.lookup(0x31350)
        assertNotNull(extH, "Ext H sample U+31350 must exist in Unihan")
        assertEquals("qí", extH!!.pinyin)
        assertEquals(5, extH.strokes)
        assertEquals(1, extH.radical)

        val extJ = idx.lookup(0x33479)
        assertNotNull(extJ, "Unicode 18 last Han code point U+33479 must exist")
    }
}
