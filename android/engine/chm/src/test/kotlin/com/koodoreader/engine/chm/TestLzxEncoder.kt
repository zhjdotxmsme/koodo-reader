package com.koodoreader.engine.chm

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * 测试用 LZX 编码器：只实现解码器测试需要的子集——
 *
 *  - 单/多 verbatim 块，**扁平 canonical 树**（主树 512 符号定长 9 bit、
 *    长度树 249 符号定长 8 bit、pre-tree 20 符号定长 5 bit），码长以
 *    delta 编码发出（与解码器的 readTreeLens 规则一致）；
 *  - literal、普通 slot 匹配（slot≥3）、R0/R1/R2 近端匹配、长度树 footer；
 *  - uncompressed 块（16-bit 对齐 + 12 字节 R0/R1/R2 + 原始字节 + 奇长填充）；
 *  - 可选 intel 头（E8 翻译用）。
 *
 * 编码器与解码器共享 canonical 码分配规则，因此能真实驱动解码器的
 * Huffman/delta/对齐代码路径，而不是只测"自己与自己一致"的空转。
 */
internal class TestLzxEncoder {

    /** MSB-first 位写出器。 */
    private class BitWriter {
        private val out = ByteArrayOutputStream()
        private var buffer = 0
        private var bits = 0
        var bitsWritten = 0
            private set

        fun bits(value: Int, n: Int) {
            require(n in 1..24)
            buffer = (buffer shl n) or (value and ((1 shl n) - 1))
            bits += n
            bitsWritten += n
            while (bits >= 8) {
                out.write((buffer ushr (bits - 8)) and 0xFF)
                bits -= 8
            }
            buffer = buffer and ((1 shl bits) - 1)
        }

        /** 对齐到 16-bit 边界（与解码器的 alignTo16 一致）。 */
        fun align16() {
            val pad = (16 - bitsWritten % 16) % 16
            if (pad > 0) bits(0, pad)
        }

        fun rawByte(b: Int) {
            require(bits == 0) { "must be byte-aligned" }
            out.write(b and 0xFF)
            bitsWritten += 8
        }

        fun raw(bytes: ByteArray) {
            require(bits == 0) { "must be byte-aligned" }
            out.write(bytes)
            bitsWritten += bytes.size * 8
        }

        fun toByteArray(): ByteArray {
            val result = out.toByteArray()
            // 补齐最后一个不满 8 bit 的残余（补 0），否则位流的最后若干位
            // 会静默丢失，解码器在流末尾误报 EOF。
            if (bits > 0) {
                return result + ((buffer shl (8 - bits)) and 0xFF).toByte()
            }
            return result
        }
    }

    sealed interface Token {
        /** 一个 literal 字节。 */
        data class Lit(val byte: Int) : Token

        /** 一次匹配：offset 从 1 开始，length ≥ 2。 */
        data class Match(val offset: Int, val length: Int) : Token
    }

    internal class BlockBuilder {
        val tokens = ArrayList<Token>()
        var outputSize = 0

        fun lit(byte: Int) = apply {
            tokens.add(Token.Lit(byte and 0xFF))
            outputSize++
        }

        fun text(s: String, charset: java.nio.charset.Charset = Charsets.UTF_8) = apply {
            s.toByteArray(charset).forEach { lit(it.toInt() and 0xFF) }
        }

        fun match(offset: Int, length: Int) = apply {
            tokens.add(Token.Match(offset, length))
            outputSize += length
        }
    }

    private val blocks = ArrayList<Pair<BlockBuilder, Boolean>>() // block to isUncompressed
    private var intelFileSize: Int? = null

    fun intelFileSize(size: Int) = apply { intelFileSize = size }

    fun verbatimBlock(build: BlockBuilder.() -> Unit) = apply {
        blocks.add(BlockBuilder().apply(build) to false)
    }

    fun uncompressedBlock(bytes: ByteArray, r0: Int = 1, r1: Int = 1, r2: Int = 1) = apply {
        val b = BlockBuilder()
        b.outputSize = bytes.size
        blocks.add(b to true)
        pendingUncompressed.add(Triple(bytes, r0, r1) to r2)
    }

    private val pendingUncompressed = ArrayList<Pair<Triple<ByteArray, Int, Int>, Int>>()

    /**
     * 参考解压模型：按 token 语义直接模拟（literal 追加、match 从
     * `size-offset` 带重叠复制），得到期望输出。独立于位流编码，用于
     * 验证解码器；offset/length 语义错误、LRU 失步都会在此暴露。
     */
    fun expectedOutput(): ByteArray {
        // 用可增长缓冲模拟：match 允许重叠复制（offset < length 时逐字节
        // 扩展，与 LZX 解压语义一致），所以读索引必须落在"当前已写入"
        // 的数据上，而不是 match 开始时的快照。
        val data = ArrayList<Byte>()
        var uncompIdx = 0
        for ((block, isUncomp) in blocks) {
            if (isUncomp) {
                for (b in pendingUncompressed[uncompIdx].first.first) data.add(b)
                uncompIdx++
                continue
            }
            for (token in block.tokens) {
                when (token) {
                    is Token.Lit -> data.add(token.byte.toByte())
                    is Token.Match -> {
                        val start = data.size - token.offset
                        require(start >= 0) { "match before stream start" }
                        for (i in 0 until token.length) data.add(data[start + i])
                    }
                }
            }
        }
        return data.toByteArray()
    }

    /** 编码全部块，返回完整 LZX 字节流（含 intel 头）。 */
    fun encode(): ByteArray {
        val w = BitWriter()
        // intel 头。
        if (intelFileSize != null) {
            w.bits(1, 1)
            w.bits((intelFileSize!! ushr 16) and 0xFFFF, 16)
            w.bits(intelFileSize!! and 0xFFFF, 16)
        } else {
            w.bits(0, 1)
        }

        var r0 = 1
        var r1 = 1
        var r2 = 1
        var uncompIdx = 0

        // 扁平树：主树全 9 bit（512 符号恰好 Kraft=1），长度树全 8 bit。
        // pre-tree 符号写出器先声明（局部函数不可前向引用）。
        fun writePretreeSymbol(sym: Int) = w.bits(sym, 5) // 扁平 pre-tree：全 5 bit

        // delta 语义（libmspack）：新码长 = (旧码长 - z) mod 17，旧码长是
        // **该符号自己**在上一块（或 reset 后的 0）的码长。所有符号旧码长
        // 相同（扁平树），故整树共用一个 z。
        var prevMainLen = 0
        var prevLengthLen = 0
        fun writeTreeLens(symbolCount: Int, targetLen: Int, oldLen: Int) {
            val z = ((oldLen - targetLen) % 17 + 17) % 17
            repeat(symbolCount) { writePretreeSymbol(z) }
        }

        for ((block, isUncomp) in blocks) {
            val length = block.outputSize
            if (isUncomp) {
                val (payload, ur0, ur1) = pendingUncompressed[uncompIdx].first
                val ur2 = pendingUncompressed[uncompIdx].second
                uncompIdx++
                require(length == payload.size)
                w.bits(3, 3)
                w.bits((length ushr 8) and 0xFFFF, 16)
                w.bits(length and 0xFF, 8)
                w.align16()
                fun le32(v: Int) {
                    w.rawByte(v and 0xFF); w.rawByte((v ushr 8) and 0xFF)
                    w.rawByte((v ushr 16) and 0xFF); w.rawByte((v ushr 24) and 0xFF)
                }
                le32(ur0); le32(ur1); le32(ur2)
                w.raw(payload)
                if (length and 1 != 0) w.rawByte(0) // 奇长填充（16-bit 网格）
                r0 = ur0; r1 = ur1; r2 = ur2
                continue
            }

            // verbatim 块头。
            w.bits(1, 3)
            w.bits((length ushr 8) and 0xFFFF, 16)
            w.bits(length and 0xFF, 8)
            // pre-tree 码长：20 × 4 bit，全 5。
            repeat(20) { w.bits(5, 4) }
            // 主树码长（512 个，delta 到全 9）。
            writeTreeLens(512, 9, prevMainLen)
            prevMainLen = 9
            // 长度树码长（249 个，delta 到全 8）。
            writeTreeLens(249, 8, prevLengthLen)
            prevLengthLen = 8

            fun mainCode(sym: Int) = w.bits(sym, 9)
            fun lenCode(sym: Int) = w.bits(sym, 8)

            for (token in block.tokens) {
                when (token) {
                    is Token.Lit -> mainCode(token.byte)
                    is Token.Match -> {
                        val slot: Int
                        val extraBits: Int
                        val extraValue: Int
                        when {
                            token.offset == r0 -> {
                                slot = 0; extraBits = 0; extraValue = 0
                            }
                            token.offset == r1 -> {
                                slot = 1; extraBits = 0; extraValue = 0
                            }
                            token.offset == r2 -> {
                                slot = 2; extraBits = 0; extraValue = 0
                            }
                            else -> {
                                slot = slotFor(token.offset)
                                val base = baseOf(slot) - 2
                                extraBits = extraOf(slot)
                                extraValue = token.offset - base
                                require(extraValue in 0 until (1 shl extraBits)) {
                                    "offset ${token.offset} not representable by slot $slot"
                                }
                            }
                        }
                        var lenHeader = token.length - 2
                        var footer = -1
                        if (lenHeader >= 7) {
                            lenHeader = 7
                            footer = token.length - 9
                            require(footer in 0 until 249) { "length ${token.length}" }
                        }
                        mainCode(0x100 + slot * 8 + lenHeader)
                        if (footer >= 0) lenCode(footer)
                        if (extraBits > 0) w.bits(extraValue, extraBits)
                        // LRU 更新（与解码器一致）。
                        when (slot) {
                            0 -> {}
                            1 -> {
                                val o = r1; r1 = r0; r0 = o
                            }
                            2 -> {
                                val o = r2; r2 = r0; r0 = o
                            }
                            else -> {
                                r2 = r1; r1 = r0; r0 = token.offset
                            }
                        }
                    }
                }
            }
        }
        return w.toByteArray()
    }

    companion object {
        fun slotFor(offset: Int): Int {
            for (slot in 3 until 36) {
                val lo = baseOf(slot) - 2
                val hi = lo + (1 shl extraOf(slot)) - 1
                if (offset in lo..hi) return slot
            }
            throw IllegalArgumentException("no slot for offset $offset")
        }

        private fun extraOf(slot: Int): Int = if (slot < 4) 0 else (slot shr 1) - 1

        fun baseOf(slot: Int): Int = LzxDecoder.POSITION_BASE[slot]
    }
}

internal fun decodeAll(encoded: ByteArray, outLen: Int): ByteArray {
    val decoder = LzxDecoder(16)
    decoder.reset()
    val out = ByteArray(outLen)
    decoder.decodeBlock(MsbBitReader(ByteArrayInputStream(encoded)), out, outLen, 0)
    return out
}
