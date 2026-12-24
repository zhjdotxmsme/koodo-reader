package com.koodoreader.engine.font

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class SfntCmapParserTest {

    private fun resourceBytes(name: String): ByteArray {
        val stream = javaClass.getResourceAsStream("/fonts/$name")
            ?: error("missing test resource /fonts/$name")
        return stream.use { it.readBytes() }
    }

    private fun pairKey(base: Int, vs: Int): Long = (base.toLong() shl 32) or (vs.toLong() and 0xffffffffL)

    @Test
    fun `parses TTF format 12 BMP and supplementary code points and excludes unmapped`() {
        val info = SfntCmapParser.parse(resourceBytes("tiny-face0.ttf"))
        assertNotNull(info)
        val cps = info!!.codePoints.toSet()
        assertEquals(setOf(0x61, 0x845b, 0x6f22, 0x9aa8, 0x20bb7, 0x20000), cps)
        assertFalse(0x62 in cps)
        assertFalse(0xffff in cps, "sentinel U+FFFF must never be reported as covered")
        assertEquals(7, info.glyphCount)
    }

    @Test
    fun `TTC selects face by ttcIndex and rejects out of range index`() {
        val ttc = resourceBytes("tiny-cjk.ttc")
        val face0 = SfntCmapParser.parse(ttc, ttcIndex = 0)
        val face1 = SfntCmapParser.parse(ttc, ttcIndex = 1)
        assertNotNull(face0)
        assertNotNull(face1)
        assertFalse(face0!!.codePoints.contains(0x30ede))
        assertTrue(face1!!.codePoints.contains(0x30ede))
        assertTrue(face1.codePoints.contains(0x20bb7))
        assertNull(SfntCmapParser.parse(ttc, ttcIndex = 2))
        assertNull(SfntCmapParser.parse(ttc, ttcIndex = -1))
        // Non-TTC font with ttcIndex != 0 rejected
        assertNull(SfntCmapParser.parse(resourceBytes("tiny-face0.ttf"), ttcIndex = 1))
    }

    @Test
    fun `format 14 default and non-default UVS mappings are parsed and used by CoverageTable`() {
        val info = SfntCmapParser.parse(resourceBytes("tiny-face0.ttf"))!!
        assertTrue(info.defaultUvs.contains(pairKey(0x845b, 0xfe00)), "defaultUvs keys=${info.defaultUvs.toList()}")
        assertTrue(info.defaultUvs.contains(pairKey(0x6f22, 0xfe00)))
        assertTrue(info.nonDefaultUvs.contains(pairKey(0x845b, 0xe0101)))

        val cov = info.coverage()
        assertTrue(cov.hasCluster(0x845b, intArrayOf(0xfe00)), "default UVS pair supported")
        assertTrue(cov.hasCluster(0x845b, intArrayOf(0xe0101)), "non-default UVS pair supported")
        assertFalse(cov.hasCluster(0x845b, intArrayOf(0xe0102)), "unlisted non-default VS must not be reported supported")
        assertTrue(cov.hasCluster(0x845b), "base without VS supported")
        assertFalse(cov.hasCluster(0x9999, intArrayOf(0xfe00)), "missing base never UVS supported")
    }

    @Test
    fun `fromFile works and malformed or truncated files return null without throwing`() {
        val tmp = File.createTempFile("tiny-rare", ".ttf").apply { deleteOnExit() }
        tmp.writeBytes(resourceBytes("tiny-face0.ttf"))
        assertNotNull(SfntCmapParser.parse(tmp))

        val raw = resourceBytes("tiny-face0.ttf")
        val numTables = ((raw[4].toInt() and 0xff) shl 8) or (raw[5].toInt() and 0xff)
        var cmapOff = -1
        for (i in 0 until numTables) {
            val rec = 12 + i * 16
            val tag = String(raw, rec, 4, Charsets.US_ASCII)
            if (tag == "cmap") {
                cmapOff = ((raw[rec + 8].toInt() and 0xff) shl 24) or ((raw[rec + 9].toInt() and 0xff) shl 16) or
                    ((raw[rec + 10].toInt() and 0xff) shl 8) or (raw[rec + 11].toInt() and 0xff)
            }
        }
        assertTrue(cmapOff > 12, "fixture must have cmap table")
        for (cut in listOf(0, 1, 3, 4, 10, 12, 40, raw.size / 2, cmapOff + 2, cmapOff + 4)) {
            assertNull(SfntCmapParser.parse(raw.copyOf(cut)), "truncated at $cut must return null")
        }
        // Random bytes
        val noise = ByteArray(4096) { ((it * 31 + 17) and 0xff).toByte() }
        assertNull(SfntCmapParser.parse(noise))

        // Corrupt numTables to huge value
        val corruptDir = raw.clone()
        corruptDir[4] = 0x7f
        corruptDir[5] = 0x7f
        assertNull(SfntCmapParser.parse(corruptDir))

        // Bad ttcTag magic path
        val badTtcTag = raw.clone()
        badTtcTag[0] = 't'.code.toByte(); badTtcTag[1] = 't'.code.toByte(); badTtcTag[2] = 'c'.code.toByte(); badTtcTag[3] = 'f'.code.toByte()
        assertNull(SfntCmapParser.parse(badTtcTag, ttcIndex = 0))
        assertNull(SfntCmapParser.parse(ByteArray(64) { 0x30 }, ttcIndex = 0))
    }
}
