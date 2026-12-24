package com.koodoreader.engine.font

/**
 * Compact offline Unihan reading index (`KUH1` binary format).
 *
 * Layout (big-endian):
 *  - Header (16 bytes):
 *    - `0..3`   ASCII `'KUH1'`
 *    - `4..7`   version (`1`, uint32)
 *    - `8..11`  record count N (uint32)
 *    - `12..15` pool byte offset = `16 + 12*N` (uint32)
 *  - Records (`N` × 12 bytes starting at offset 16, sorted ascending by code point):
 *    - `+0`  code point (4B uint32)
 *    - `+4`  pinyin string offset inside pool (4B uint32, pool is NUL-terminated UTF-8 strings; `0` points at the first empty string)
 *    - `+8`  total strokes (uint8, 0 = unknown)
 *    - `+9`  Kangxi radical number 1..214 (uint8, 0 = unknown)
 *    - `+10` residual strokes (uint8, 0 = unknown/none)
 *    - `+11` flags (uint8, bit 0 = reading came from explicit `kMandarin`)
 *  - Pool: deduplicated NUL-terminated UTF-8 strings (first entry is always empty string at offset 0).
 *
 * Lookup is an O(log N) binary search over fixed 12-byte records, allocation-free
 * except for the single decoded pinyin string on a cache miss/hit.
 */
data class UnihanEntry(
    val codePoint: Int,
    val pinyin: String,
    val strokes: Int,
    val radical: Int,
    val residualStrokes: Int,
    val hasMandarin: Boolean = pinyin.isNotBlank(),
) {
    /** Kangxi radical Unicode character (U+2F00 + radical - 1), or empty when radical unknown. */
    val radicalGlyph: String
        get() = if (radical in 1..214) String(Character.toChars(0x2f00 + radical - 1)) else ""

    val hexLabel: String get() = "U+" + codePoint.toString(16).uppercase()
}

object UnihanIndexCodec {
    const val MAGIC_0: Byte = 'K'.code.toByte()
    const val MAGIC_1: Byte = 'U'.code.toByte()
    const val MAGIC_2: Byte = 'H'.code.toByte()
    const val MAGIC_3: Byte = '1'.code.toByte()
    const val VERSION = 1
    const val HEADER_SIZE = 16
    const val RECORD_SIZE = 12

    fun encode(entries: List<UnihanEntry>): ByteArray {
        val sorted = entries.distinctBy { it.codePoint }.sortedBy { it.codePoint }
        require(sorted.size < Int.MAX_VALUE / RECORD_SIZE) { "too many entries" }

        val poolOffsets = HashMap<String, Int>()
        val pool = ArrayList<Byte>()
        poolOffsets[""] = 0
        pool.add(0)

        fun poolOffsetOf(s: String): Int {
            poolOffsets[s]?.let { return it }
            val raw = s.toByteArray(Charsets.UTF_8)
            val off = pool.size
            poolOffsets[s] = off
            for (b in raw) pool.add(b)
            pool.add(0)
            return off
        }

        val count = sorted.size
        // Resolve every pinyin pool offset FIRST so `pool` has its final size before allocating `out`.
        val recordPoolOffsets = IntArray(count)
        for (i in 0 until count) recordPoolOffsets[i] = poolOffsetOf(sorted[i].pinyin)

        val poolOffset = HEADER_SIZE + count * RECORD_SIZE
        val out = ByteArray(poolOffset + pool.size)
        out[0] = MAGIC_0; out[1] = MAGIC_1; out[2] = MAGIC_2; out[3] = MAGIC_3
        putU32(out, 4, VERSION)
        putU32(out, 8, count)
        putU32(out, 12, poolOffset)

        for (i in 0 until count) {
            val e = sorted[i]
            require(e.codePoint in 0..0x10ffff) { "bad code point ${e.codePoint}" }
            val base = HEADER_SIZE + i * RECORD_SIZE
            putU32(out, base, e.codePoint)
            putU32(out, base + 4, recordPoolOffsets[i])
            out[base + 8] = e.strokes.coerceIn(0, 254).toByte()
            out[base + 9] = e.radical.coerceIn(0, 214).toByte()
            out[base + 10] = e.residualStrokes.coerceIn(0, 255).toByte()
            out[base + 11] = (if (e.hasMandarin) 1 else 0).toByte()
        }

        val poolArr = ByteArray(pool.size)
        for (i in pool.indices) poolArr[i] = pool[i]
        System.arraycopy(poolArr, 0, out, poolOffset, poolArr.size)
        return out
    }

    private fun putU32(a: ByteArray, off: Int, v: Int) {
        a[off] = ((v ushr 24) and 0xff).toByte()
        a[off + 1] = ((v ushr 16) and 0xff).toByte()
        a[off + 2] = ((v ushr 8) and 0xff).toByte()
        a[off + 3] = (v and 0xff).toByte()
    }
}

/** Immutable random-access reader over a `KUH1` byte array. */
class UnihanIndex private constructor(
    private val bytes: ByteArray,
    private val recordCount: Int,
    private val poolOffset: Int,
) {
    val size: Int get() = recordCount

    fun lookup(codePoint: Int): UnihanEntry? {
        if (codePoint !in 0..0x10ffff || recordCount == 0) return null
        var lo = 0
        var hi = recordCount - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val base = UnihanIndexCodec.HEADER_SIZE + mid * UnihanIndexCodec.RECORD_SIZE
            val cp = u32s(base)
            if (cp < codePoint) lo = mid + 1
            else if (cp > codePoint) hi = mid - 1
            else return readRecord(base)
        }
        return null
    }

    private fun readRecord(base: Int): UnihanEntry {
        val cp = u32s(base)
        val strRel = u32s(base + 4)
        val strStart = poolOffset + strRel
        var end = strStart
        val fileEnd = bytes.size
        while (end < fileEnd && bytes[end] != 0.toByte()) end++
        val pinyin = if (strStart >= poolOffset && strStart < end) {
            String(bytes, strStart, end - strStart, Charsets.UTF_8)
        } else ""
        val strokes = bytes[base + 8].toInt() and 0xff
        val radical = bytes[base + 9].toInt() and 0xff
        val residual = bytes[base + 10].toInt() and 0xff
        val hasMandarin = (bytes[base + 11].toInt() and 1) != 0
        return UnihanEntry(cp, pinyin, strokes, radical, residual, hasMandarin)
    }

    private fun u32s(off: Int): Int =
        ((bytes[off].toInt() and 0xff) shl 24) or
            ((bytes[off + 1].toInt() and 0xff) shl 16) or
            ((bytes[off + 2].toInt() and 0xff) shl 8) or
            (bytes[off + 3].toInt() and 0xff)

    companion object {
        @Throws(IllegalArgumentException::class)
        fun fromByteArray(bytes: ByteArray): UnihanIndex {
            require(bytes.size >= UnihanIndexCodec.HEADER_SIZE) { "KUH1 buffer too short" }
            require(
                bytes[0] == UnihanIndexCodec.MAGIC_0 &&
                    bytes[1] == UnihanIndexCodec.MAGIC_1 &&
                    bytes[2] == UnihanIndexCodec.MAGIC_2 &&
                    bytes[3] == UnihanIndexCodec.MAGIC_3,
            ) { "bad KUH1 magic" }
            val version = ((bytes[4].toInt() and 0xff) shl 24) or ((bytes[5].toInt() and 0xff) shl 16) or
                ((bytes[6].toInt() and 0xff) shl 8) or (bytes[7].toInt() and 0xff)
            require(version == UnihanIndexCodec.VERSION) { "unsupported KUH1 version $version" }
            val count = ((bytes[8].toInt() and 0xff) shl 24) or ((bytes[9].toInt() and 0xff) shl 16) or
                ((bytes[10].toInt() and 0xff) shl 8) or (bytes[11].toInt() and 0xff)
            val poolOffset = ((bytes[12].toInt() and 0xff) shl 24) or ((bytes[13].toInt() and 0xff) shl 16) or
                ((bytes[14].toInt() and 0xff) shl 8) or (bytes[15].toInt() and 0xff)
            require(count >= 0 && poolOffset >= UnihanIndexCodec.HEADER_SIZE) { "bad KUH1 header fields" }
            require(poolOffset.toLong() == UnihanIndexCodec.HEADER_SIZE.toLong() + count.toLong() * UnihanIndexCodec.RECORD_SIZE) {
                "bad KUH1 pool offset"
            }
            require(poolOffset <= bytes.size) { "KUH1 pool offset past buffer" }
            return UnihanIndex(bytes, count, poolOffset)
        }
    }
}
