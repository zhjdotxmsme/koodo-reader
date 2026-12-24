package com.koodoreader.engine.font

import java.io.File
import java.util.TreeSet

/** Result of parsing a font's `cmap` (plus glyph count from `maxp`). */
data class SfntCmapInfo(
    val codePoints: IntArray,
    val defaultUvs: LongArray,
    val nonDefaultUvs: LongArray,
    val glyphCount: Int,
) {
    fun coverage(): CoverageTable = CoverageTable.fromRanges(
        rangesFromCodePoints(codePoints),
        nonDefaultUvs,
        defaultUvs,
    )

    companion object {
        internal fun rangesFromCodePoints(cps: IntArray): List<IntRange> {
            if (cps.isEmpty()) return emptyList()
            val out = ArrayList<IntRange>()
            var s = cps[0]
            var prev = cps[0]
            for (i in 1 until cps.size) {
                val c = cps[i]
                if (c == prev + 1) {
                    prev = c
                } else {
                    out.add(IntRange(s, prev))
                    s = c
                    prev = c
                }
            }
            out.add(IntRange(s, prev))
            return out
        }
    }
}

/**
 * Pure-JVM SFNT / TTC `cmap` reader supporting format 4, format 12 and format 14
 * (Unicode variation sequences).
 *
 * All reads go through a bounds-checked cursor over the file byte array: any
 * out-of-bounds offset, truncated table or oversized declared length raises an
 * internal parse failure which [parse] catches and turns into `null` (never
 * crashes the caller, never reads out of bounds). `maxp.numGlyphs` is uint16,
 * guaranteeing the OpenType hard cap of 65,535 glyphs per font.
 */
object SfntCmapParser {

    fun parse(file: File, ttcIndex: Int = 0): SfntCmapInfo? =
        if (!file.isFile || file.length() <= 0 || file.length() > 512L * 1024L * 1024L) null
        else parse(file.readBytes(), ttcIndex)

    fun parse(bytes: ByteArray, ttcIndex: Int = 0): SfntCmapInfo? = try {
        parseInternal(bytes, ttcIndex)
    } catch (_: Throwable) {
        null
    }

    private class ParseFail : RuntimeException()

    private class Cursor(val b: ByteArray) {
        fun check(off: Long, len: Long) {
            if (off < 0 || len < 0 || off + len > b.size.toLong()) throw ParseFail()
        }
        fun u8(off: Long): Int {
            check(off, 1)
            return b[off.toInt()].toInt() and 0xFF
        }
        fun u16(off: Long): Int {
            check(off, 2)
            val i = off.toInt()
            return ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
        }
        fun u24(off: Long): Int {
            check(off, 3)
            val i = off.toInt()
            return ((b[i].toInt() and 0xFF) shl 16) or
                ((b[i + 1].toInt() and 0xFF) shl 8) or
                (b[i + 2].toInt() and 0xFF)
        }
        fun u32(off: Long): Long {
            check(off, 4)
            val i = off.toInt()
            return ((b[i].toLong() and 0xFF) shl 24) or
                ((b[i + 1].toLong() and 0xFF) shl 16) or
                ((b[i + 2].toLong() and 0xFF) shl 8) or
                (b[i + 3].toLong() and 0xFF)
        }
    }

    private fun parseInternal(bytes: ByteArray, ttcIndex: Int): SfntCmapInfo? {
        if (ttcIndex < 0) return null
        val c = Cursor(bytes)
        c.check(0, 4)
        val headTag = c.u32(0)
        val sfntOff: Long
        if (headTag == 0x74746366L) { // 'ttcf'
            val numFonts = c.u32(8)
            if (numFonts <= 0 || numFonts > 4096 || ttcIndex >= numFonts) return null
            c.check(12L, numFonts * 4L)
            sfntOff = c.u32(12L + ttcIndex * 4L)
        } else {
            if (ttcIndex != 0) return null
            sfntOff = 0L
        }

        val version = c.u32(sfntOff)
        val validSfnt = version == 0x00010000L || version == 0x4f54544fL || version == 0x74727565L || version == 0x74797031L
        if (!validSfnt) return null
        val numTables = c.u16(sfntOff + 4)
        c.check(sfntOff + 12, numTables.toLong() * 16L)

        var cmapOff = -1L
        var cmapLen = 0L
        var numGlyphs = 0
        for (i in 0 until numTables) {
            val rec = sfntOff + 12 + i * 16L
            val tag = c.u32(rec)
            val off = c.u32(rec + 8)
            val len = c.u32(rec + 12)
            if (off + len > bytes.size.toLong()) throw ParseFail()
            if (tag == 0x636d6170L) { // 'cmap'
                cmapOff = off
                cmapLen = len
            } else if (tag == 0x6d617870L && len >= 6) { // 'maxp'
                numGlyphs = c.u16(off + 4)
            }
        }
        if (cmapOff < 0 || cmapLen < 4 || cmapOff + cmapLen > bytes.size) return null
        val cmapEnd = cmapOff + cmapLen

        val numSub = c.u16(cmapOff + 2)
        c.check(cmapOff + 4, numSub.toLong() * 8L)

        var bestFmt12Sub = -1L
        var bestFmt12Score = Int.MIN_VALUE
        var bestFmt4Sub = -1L
        var bestFmt4Score = Int.MIN_VALUE
        val fmt14Subs = ArrayList<Long>()

        for (i in 0 until numSub) {
            val rec = cmapOff + 4 + i * 8L
            val platform = c.u16(rec)
            val encoding = c.u16(rec + 2)
            val relOff = c.u32(rec + 4)
            val sub = cmapOff + relOff
            if (sub < cmapOff || sub + 2 > cmapEnd) continue
            val fmt = try { c.u16(sub) } catch (_: Throwable) { continue }
            when (fmt) {
                12 -> {
                    var score = 100
                    if (platform == 3 && encoding == 10) score += 10
                    else if (platform == 0) score += 8
                    if (score > bestFmt12Score) { bestFmt12Score = score; bestFmt12Sub = sub }
                }
                4 -> {
                    var score = 50
                    if (platform == 3 && encoding == 1) score += 5
                    else if (platform == 0) score += 4
                    if (score > bestFmt4Score) { bestFmt4Score = score; bestFmt4Sub = sub }
                }
                14 -> fmt14Subs.add(sub)
            }
        }

        val cps = TreeSet<Int>()
        when {
            bestFmt12Sub >= 0 -> parseFormat12(c, bestFmt12Sub, cmapEnd, cps)
            bestFmt4Sub >= 0 -> parseFormat4(c, bestFmt4Sub, cmapEnd, cps)
            else -> return null
        }
        if (cps.isEmpty()) return null

        val defaultUvs = TreeSet<Long>()
        val nonDefaultUvs = TreeSet<Long>()
        for (sub in fmt14Subs) {
            parseFormat14(c, sub, cmapEnd, defaultUvs, nonDefaultUvs)
        }

        val cpArr = IntArray(cps.size)
        var idx = 0
        for (cp in cps) cpArr[idx++] = cp

        return SfntCmapInfo(
            codePoints = cpArr,
            defaultUvs = defaultUvs.toSortedLongArray(),
            nonDefaultUvs = nonDefaultUvs.toSortedLongArray(),
            glyphCount = numGlyphs,
        )
    }

    private fun parseFormat12(c: Cursor, sub: Long, cmapEnd: Long, out: MutableSet<Int>) {
        val end = minOf(sub + c.u32(sub + 4), cmapEnd)
        if (end < sub + 16) throw ParseFail()
        val numGroups = c.u32(sub + 12)
        if (16L + numGroups * 12L > end - sub) throw ParseFail()
        for (g in 0 until numGroups) {
            val rec = sub + 16 + g * 12L
            val s = c.u32(rec)
            val e = c.u32(rec + 4)
            val g0 = c.u32(rec + 8)
            if (s > e || e > 0x10ffffL || (e - s) >= 0x110000L) throw ParseFail()
            for (cp in s..e) {
                val gid = g0 + (cp - s)
                // Glyph 0 is .notdef (missing glyph): exclude so missing code points
                // are never reported as covered by a font mapping them to glyph 0.
                if (gid in 1L..0xffffL) out.add(cp.toInt())
            }
        }
    }

    private fun parseFormat4(c: Cursor, sub: Long, cmapEnd: Long, out: MutableSet<Int>) {
        val subLen = c.u16(sub + 2).toLong()
        val end = minOf(sub + subLen, cmapEnd)
        if (subLen < 16 || sub + subLen > cmapEnd) throw ParseFail()
        val segCount = c.u16(sub + 6) / 2
        if (segCount <= 0 || 16L + 8L * segCount > subLen) throw ParseFail()

        val endOff = sub + 14
        val startOff = endOff + 2 * segCount + 2 // skip reservedPad
        val deltaOff = startOff + 2 * segCount
        val roOff = deltaOff + 2 * segCount

        for (i in 0 until segCount) {
            val start = c.u16(startOff + 2 * i)
            val e = c.u16(endOff + 2 * i)
            val delta = c.u16(deltaOff + 2 * i)
            val ro = c.u16(roOff + 2 * i)
            if (start > e) throw ParseFail()
            for (cp in start..e) {
                if (cp == 0xffff) continue
                val gid = if (ro == 0) {
                    (cp + delta) and 0xffff
                } else {
                    // idRangeOffset address is relative to its own position inside subtable.
                    val addr = (roOff + 2L * i) + ro.toLong() + 2L * (cp - start)
                    if (addr < sub || addr + 2 > end) throw ParseFail()
                    val g = c.u16(addr)
                    if (g == 0) 0 else (g + delta) and 0xffff
                }
                if (gid != 0) out.add(cp)
            }
        }
    }

    private fun parseFormat14(
        c: Cursor,
        sub: Long,
        cmapEnd: Long,
        defaultPairs: MutableSet<Long>,
        nonDefaultPairs: MutableSet<Long>,
    ) {
        val subLen = c.u32(sub + 2)
        if (subLen < 10 || sub + subLen > cmapEnd) return
        val subEnd = sub + subLen
        val numRecords = c.u32(sub + 6)
        if (10L + numRecords * 11L > subLen) return

        for (i in 0 until numRecords) {
            val rec = sub + 10 + i * 11L
            val vs = c.u24(rec)
            val defRel = c.u32(rec + 3)
            val nonDefRel = c.u32(rec + 7)

            if (defRel != 0L) {
                val dStart = sub + defRel
                if (dStart >= sub && dStart + 4 <= subEnd) {
                    val rangesCount = c.u32(dStart)
                    if (4L + rangesCount * 4L <= subEnd - dStart) {
                        for (r in 0 until rangesCount) {
                            val ro = dStart + 4 + r * 4L
                            val u0 = c.u24(ro)
                            val addCount = c.u8(ro + 3)
                            if (u0.toLong() + addCount <= 0x10ffffL) {
                                for (k in 0..addCount) {
                                    val base = u0 + k
                                    defaultPairs.add((base.toLong() shl 32) or (vs.toLong() and 0xffffffffL))
                                }
                            }
                        }
                    }
                }
            }

            if (nonDefRel != 0L) {
                val nStart = sub + nonDefRel
                if (nStart >= sub && nStart + 4 <= subEnd) {
                    val mapCount = c.u32(nStart)
                    if (4L + mapCount * 5L <= subEnd - nStart) {
                        for (m in 0 until mapCount) {
                            val mo = nStart + 4 + m * 5L
                            val u = c.u24(mo)
                            val gid = c.u16(mo + 3)
                            if (u <= 0x10ffff && gid != 0) {
                                nonDefaultPairs.add((u.toLong() shl 32) or (vs.toLong() and 0xffffffffL))
                            }
                        }
                    }
                }
            }
        }
    }

    private fun TreeSet<Long>.toSortedLongArray(): LongArray {
        val arr = LongArray(size)
        var i = 0
        for (v in this) arr[i++] = v
        return arr
    }
}
