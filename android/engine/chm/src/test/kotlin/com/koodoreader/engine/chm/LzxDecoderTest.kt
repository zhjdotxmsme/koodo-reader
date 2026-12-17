package com.koodoreader.engine.chm

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * [LzxDecoder] 的位级验证。编码侧用 [TestLzxEncoder]（扁平 canonical 树
 * 的 verbatim/uncompressed 块 + delta 码长），驱动解码器的 Huffman 构建、
 * delta 码长、position slot、R0/R1/R2 LRU、长度 footer、16-bit 对齐与
 * E8 翻译等全部真实代码路径。
 */
/** 编码并返回 (位流, 参考期望输出)。 */
internal fun TestLzxEncoder.encodeWithExpectation(): Pair<ByteArray, ByteArray> =
    encode() to expectedOutput()

class LzxDecoderTest {

    @Test
    fun `literals only round trip`() {
        val (enc, expect) = TestLzxEncoder().apply {
            verbatimBlock { text("Hello, CHM LZX! 你好。") }
        }.encodeWithExpectation()
        assertArrayEquals("Hello, CHM LZX! 你好。".toByteArray(), expect)
        assertArrayEquals(expect, decodeAll(enc, expect.size))
    }

    @Test
    fun `match with explicit slot round trip`() {
        // "abcdefgh" + 回指 8 拷贝 5（"abcde"）+ 回指 8 拷贝 3（offset 8
        // 仍是最近值 → 第二次命中 R0，slot 0）。
        val (enc, expect) = TestLzxEncoder().apply {
            verbatimBlock {
                text("abcdefgh")
                match(offset = 8, length = 5)
                match(offset = 8, length = 3)
            }
        }.encodeWithExpectation()
        // 手工核算（offset 是"距当前位置的距离"，带重叠复制）：
        // abcdefgh | abcde(src 0) | fgh(src 5)
        assertArrayEquals("abcdefghabcdefgh".toByteArray(), expect)
        assertArrayEquals(expect, decodeAll(enc, expect.size))
    }

    @Test
    fun `length footer path for long matches`() {
        // 100 字节填充：1 个 literal 'A' + offset=1 拷 100（带重叠复制）。
        val (enc, expect) = TestLzxEncoder().apply {
            verbatimBlock {
                lit('A'.code)
                match(offset = 1, length = 100)
            }
        }.encodeWithExpectation()
        assertArrayEquals(ByteArray(101) { 'A'.code.toByte() }, expect)
        assertArrayEquals(expect, decodeAll(enc, expect.size))
    }

    @Test
    fun `R1 R2 LRU rotation`() {
        // 构造序列驱动解码器的 R0/R1/R2 旋转路径（含 slot1/slot2 命中）。
        // token 序列的语义期望值由参考模拟器给出——若解码器的 LRU 更新
        // 与编码器失步，decodeAll 的输出会在首个失步 match 处分叉。
        val (enc, expect) = TestLzxEncoder().apply {
            verbatimBlock {
                text("abcdefgh")
                match(offset = 8, length = 4) // 显式 slot → R0=8, R1=1, R2=1
                match(offset = 8, length = 2) // slot 0（R0 命中，LRU 不变）
                match(offset = 1, length = 3) // slot 1 命中 R1=1 → R0=1, R1=8
                match(offset = 8, length = 3) // slot 1 命中 R1=8 → R0=8, R1=1
                match(offset = 1, length = 4) // slot 0 命中 R0=1
                match(offset = 8, length = 3) // slot 0 命中 R0=8
                match(offset = 1, length = 2) // slot 1 命中 R1=1
            }
        }.encodeWithExpectation()
        // 手工核算（offset 是"距当前位置的距离"，带重叠复制）：
        // abcdefgh | abcd | ef | fff | bcd | dddd | fbc | cc
        assertArrayEquals("abcdefghabcdeffffbcdddddfbccc".toByteArray(), expect)
        assertArrayEquals(expect, decodeAll(enc, expect.size))
    }

    @Test
    fun `two verbatim blocks in one stream`() {
        val (enc, expect) = TestLzxEncoder().apply {
            verbatimBlock { text("first-") }
            verbatimBlock { text("second") }
        }.encodeWithExpectation()
        assertArrayEquals("first-second".toByteArray(), expect)
        assertArrayEquals(expect, decodeAll(enc, expect.size))
    }

    @Test
    fun `uncompressed block round trip`() {
        val enc = TestLzxEncoder().apply {
            uncompressedBlock("RAW 原始字节 \u0001\u00FF".toByteArray(Charsets.ISO_8859_1))
        }.encode()
        val expect = "RAW 原始字节 \u0001\u00FF".toByteArray(Charsets.ISO_8859_1)
        assertArrayEquals(expect, decodeAll(enc, expect.size))
    }

    @Test
    fun `verbatim followed by odd uncompressed block`() {
        // 奇长 uncompressed 块后有 1 字节填充，再跟 verbatim 块。
        val (enc, expect) = TestLzxEncoder().apply {
            verbatimBlock { text("A") }
            uncompressedBlock("BCD".toByteArray()) // 长度 3 奇数 → 有填充
            verbatimBlock { text("E") }
        }.encodeWithExpectation()
        assertArrayEquals("ABCDE".toByteArray(), expect)
        assertArrayEquals(expect, decodeAll(enc, expect.size))
    }

    @Test
    fun `uncompressed block seeds repeat offsets`() {
        // uncompressed 头写 R0=5，其后 verbatim 的 slot 0 匹配使用 offset 5。
        val (enc, expect) = TestLzxEncoder().apply {
            verbatimBlock {
                text("abcde")
            }
            uncompressedBlock("XY".toByteArray(), r0 = 5, r1 = 1, r2 = 1)
            verbatimBlock {
                // 此时解码器 R0=5：offset 5 命中 slot 0 → 从流里回指 5 字节，
                // 即 "abcde"（带重叠复制也覆盖）。
                match(offset = 5, length = 7)
            }
        }.encodeWithExpectation()
        // 手工核算：abcde | XY | match(offset5,len7) 带重叠复制 →
        // c,d,e,X,Y,c,d → "abcdeXYcdeXYcd"
        assertArrayEquals("abcdeXYcdeXYcd".toByteArray(), expect)
        assertArrayEquals(expect, decodeAll(enc, expect.size))
    }

    @Test
    fun `truncated stream throws corrupt`() {
        val enc = TestLzxEncoder().apply {
            verbatimBlock { text("0123456789") }
        }.encode()
        val truncated = enc.copyOf(enc.size - 3)
        assertThrows<LzxDecoder.CorruptException> {
            decodeAll(truncated, 10)
        }
    }

    @Test
    fun `E8 translation applied when intel filesize set`() {
        // intel filesize = 1000；帧偏移 0。位置 5 放 E8 + le32(30) →
        // rel = 30 - 5 = 25；位置 12 放 E8 + le32(-5000) → 超出范围不改；
        // 位置 19 放 E8 + le32(2000) → ≥ filesize 不改。
        val payload = ByteArray(40)
        payload[5] = 0xE8.toByte()
        writeLe32(payload, 6, 30)
        payload[12] = 0xE8.toByte()
        writeLe32(payload, 13, -5000)
        payload[19] = 0xE8.toByte()
        writeLe32(payload, 20, 2000)

        val enc = TestLzxEncoder().apply {
            intelFileSize(1000)
            uncompressedBlock(payload.copyOf())
        }.encode()
        val out = decodeAll(enc, payload.size)
        assertArrayEquals(le32Bytes(25), out.copyOfRange(6, 10))
        assertArrayEquals(le32Bytes(-5000), out.copyOfRange(13, 17))
        assertArrayEquals(le32Bytes(2000), out.copyOfRange(20, 24))
    }

    @Test
    fun `E8 skipped when intel filesize zero`() {
        val payload = ByteArray(20)
        payload[3] = 0xE8.toByte()
        writeLe32(payload, 4, 100)
        val enc = TestLzxEncoder().apply {
            uncompressedBlock(payload.copyOf()) // 无 intel 头 → filesize 0
        }.encode()
        val out = decodeAll(enc, payload.size)
        assertArrayEquals(le32Bytes(100), out.copyOfRange(4, 8))
    }

    private fun writeLe32(buf: ByteArray, off: Int, v: Int) {
        buf[off] = v.toByte()
        buf[off + 1] = (v shr 8).toByte()
        buf[off + 2] = (v shr 16).toByte()
        buf[off + 3] = (v shr 24).toByte()
    }

    private fun le32Bytes(v: Int) = byteArrayOf(
        v.toByte(),
        (v shr 8).toByte(),
        (v shr 16).toByte(),
        (v shr 24).toByte(),
    )

    @Test
    fun `position slot table matches libmspack values`() {
        // 抽查 libmspack lzxd.c 静态表的已知值。
        assertEquals(0, LzxDecoder.POSITION_BASE[0])
        assertEquals(4, LzxDecoder.POSITION_BASE[4])
        assertEquals(6, LzxDecoder.POSITION_BASE[5])
        assertEquals(8, LzxDecoder.POSITION_BASE[6])
        assertEquals(12, LzxDecoder.POSITION_BASE[7])
        assertEquals(24576, LzxDecoder.POSITION_BASE[29])
        assertEquals(32768, LzxDecoder.POSITION_BASE[30])
        assertEquals(49152, LzxDecoder.POSITION_BASE[31])
        assertEquals(65536, LzxDecoder.POSITION_BASE[32])
        assertEquals(30, LzxDecoder.positionSlots(15))
        assertEquals(32, LzxDecoder.positionSlots(16))
        assertEquals(34, LzxDecoder.positionSlots(17))
        assertEquals(42, LzxDecoder.positionSlots(20))
        assertEquals(50, LzxDecoder.positionSlots(21))
    }
}
