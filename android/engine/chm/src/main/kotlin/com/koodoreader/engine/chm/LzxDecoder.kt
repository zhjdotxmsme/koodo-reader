package com.koodoreader.engine.chm

/**
 * LZX 解压器（Microsoft LZX，CHM/ITSF 的 MSCompressed 段使用）。
 *
 * 实现对照 [libmspack 的 lzxd.c](https://github.com/kyz/libmspack)（LGPL-2.1）
 * 的解码行为逐条移植为 Kotlin，位级语义以该实现为准（微软的 LZX 文档与
 * 其自家实现有多处不一致——pre-tree 长度编码、aligned 树的 extra_bits≥3
 * 分支、uncompressed 块对齐等，均以实现为准）：
 *
 *  - MSB-first 位流；window 2^15..2^21（CHM 固定 16 = 64 KB）；
 *  - verbatim / aligned / uncompressed 三种块；块头 = 3 bit 类型 + 24 bit 长度；
 *  - pre-tree（20 符号）携带主树/长度树/aligned 树的码长，码长为 **delta
 *    编码**（相对上一块同位置的码长，模 17），因此树状态在 reset 间隔内
 *    跨块保留；
 *  - 匹配偏移用 position slot 表（slot≥4 时 extra = slot/2 - 1，基值
 *    递推 `base[i] = base[i-1] + (1 << extra[i-1])`，解码时减 2 偏差）；
 *  - slot 0/1/2 是 R0/R1/R2 近端重复偏移队列；
 *  - 长度_footer：长度头的 3 bit 为 7 时读长度树符号累加（无 15-bit 扩展，
 *    那是旧文档的说法，libmspack 不做）；
 *  - E8（intel）转换：reset 后流首读 1 bit（+可选 32 bit 文件长度），仅当
 *    intel_filesize ≠ 0 时按 32 KB 帧对输出做 x86 call 地址修正。
 *
 * ## CHM 的使用方式（本类的调用约定）
 *
 * CHM 的压缩内容按 **reset 表驱动**：每块解压 `blockLen`（通常 0x8000）
 * 字节，每 `resetBlkCount` 块做一次 [reset]。解码状态（树码长、R0-R2、
 * intel 头）在 reset 间隔内跨块保留；位流在每块边界按字节对齐重新开始
 * （真实编码器如此产出）。
 *
 * 本类不读容器——[ChmArchive] 负责把块的压缩字节区间喂进来。
 */
class LzxDecoder(windowBits: Int = 16) {

    /** 流格式/数据错误（对应 libmspack 的 MSPACK_ERR_DECRUNCH）。 */
    class CorruptException(message: String) : Exception(message)

    private val windowSize = 1 shl windowBits
    private val window = ByteArray(windowSize)

    private var windowPos = 0
    private var frameStart = 0
    /** 本 reset 间隔内已产生的总字节数（跨块），窗口回绕后用于校验。 */
    private var producedInInterval = 0

    private var r0 = 1
    private var r1 = 1
    private var r2 = 1

    private val numPositionSlots = positionSlots(windowBits)
    private val mainTree = Huffman(0x100 + numPositionSlots * 8)
    private val lengthTree = Huffman(249)
    private val alignedTree = Huffman(8)
    private val preTree = Huffman(20)

    private var headerRead = false
    private var intelFileSize = 0
    private var intelStarted = false

    private var blockType = BLOCK_INVALID
    private var blockLength = 0
    private var blockRemaining = 0

    /** 每帧（32 KB）输出大小，对应 libmspack 的 LZX_FRAME_SIZE。 */
    private var frameIndex = 0L

    /** 重置解压状态（CHM 的 reset 边界）。码长表清零（delta 编码从头开始）。 */
    fun reset() {
        r0 = 1; r1 = 1; r2 = 1
        headerRead = false
        intelFileSize = 0
        intelStarted = false
        blockType = BLOCK_INVALID
        blockRemaining = 0
        blockLength = 0
        frameIndex = 0
        windowPos = 0
        producedInInterval = 0
        mainTree.clearLens()
        lengthTree.clearLens()
        // window 保留旧数据（与 libmspack 一致：reset 不清 window）。
    }

    /**
     * 从 [reader] 解压一块（[outLen] 字节，通常 0x8000）到 [out]。
     *
     * @param absoluteOffset 本块在解压后流中的起始偏移（E8 转换的 curpos
     *   基准；= 块序号 × blockLen）。
     * @throws CorruptException 位流或结构不合法。
     */
    fun decodeBlock(reader: MsbBitReader, out: ByteArray, outLen: Int, absoluteOffset: Long) {
        require(outLen <= out.size) { "outLen $outLen > out.size ${out.size}" }

        frameStart = windowPos

        // intel 头：每个 reset 间隔读一次。
        if (!headerRead) {
            val present = reader.bits(1)
            if (present != 0) {
                intelFileSize = (reader.bits(16) shl 16) or reader.bits(16)
            }
            headerRead = true
        }

        var produced = 0
        while (produced < outLen) {
            if (blockRemaining == 0) readBlockHeader(reader)

            var thisRun = minOf(blockRemaining, outLen - produced)
            when (blockType) {
                BLOCK_VERBATIM, BLOCK_ALIGNED -> {
                    val wanted = thisRun
                    while (thisRun > 0) {
                        val copied = decodeElement(reader)
                        thisRun -= copied
                        produced += copied
                    }
                    // 尾部匹配允许跨越块预算（libmspack 同样容忍）：实际
                    // 消耗 = wanted - thisRun（≥ wanted），多出的部分从
                    // 本块剩余量里扣；但不允许越过本帧末尾——帧末校验保证
                    // 精确落界。
                    blockRemaining -= (wanted - thisRun)
                    if (blockRemaining < 0) {
                        throw CorruptException("match overrun past block by ${-blockRemaining}")
                    }
                }
                BLOCK_UNCOMPRESSED -> {
                    reader.copyBytes(thisRun, window, windowPos)
                    windowPos += thisRun
                    produced += thisRun
                    blockRemaining -= thisRun
                }
                else -> throw CorruptException("bad block type $blockType")
            }
        }

        if (windowPos - frameStart != outLen) {
            throw CorruptException("frame size mismatch: ${windowPos - frameStart} != $outLen")
        }
        producedInInterval += outLen

        // 帧输出：copy 到 out 并按需 E8 修正（libmspack 的 e8_buf 语义）。
        // 帧不会回绕窗口（块 ≤ windowSize/2，帧起点在块边界）。
        if (frameStart + outLen > windowSize) {
            throw CorruptException("frame wraps window")
        }
        System.arraycopy(window, frameStart, out, 0, outLen)
        if (intelStarted && intelFileSize != 0 && frameIndex < 32768 && outLen > 10) {
            translateE8(out, outLen, absoluteOffset.toInt())
        }
        frameIndex++
    }

    /** 读一个新块的块头（类型 + 长度 + 各类型私有头）。 */
    private fun readBlockHeader(reader: MsbBitReader) {
        // 上一个块是奇数长度的 uncompressed 块时，流里多一个字节的填充。
        if (blockType == BLOCK_UNCOMPRESSED && (blockLength and 1) != 0) {
            reader.skipBytes(1)
        }
        blockType = reader.bits(3)
        blockLength = (reader.bits(16) shl 8) or reader.bits(8)
        blockRemaining = blockLength
        when (blockType) {
            BLOCK_ALIGNED -> {
                for (i in 0 until 8) alignedTree.lens[i] = reader.bits(3)
                alignedTree.build()
                readVerbatimTrees(reader)
            }
            BLOCK_VERBATIM -> readVerbatimTrees(reader)
            BLOCK_UNCOMPRESSED -> {
                intelStarted = true
                // libmspack（lzxd.c）：对齐到 **16-bit** 边界（相对流起点，
                // 对 CHM 即块起点），随后 12 字节 R0/R1/R2。
                reader.alignTo16()
                r0 = reader.bytes(4).le32()
                r1 = reader.bytes(4).le32()
                r2 = reader.bytes(4).le32()
            }
            else -> throw CorruptException("bad block type $blockType")
        }
    }

    private fun readVerbatimTrees(reader: MsbBitReader) {
        // pre-tree：20 个码长，定长 4 bit。
        for (i in 0 until 20) preTree.lens[i] = reader.bits(4)
        preTree.build()

        readTreeLens(reader, mainTree, 0, 0x100)
        readTreeLens(reader, mainTree, 0x100, mainTree.symbols)
        if (!mainTree.build()) throw CorruptException("bad main tree")
        if (mainTree.lens[0xE8] != 0) intelStarted = true

        readTreeLens(reader, lengthTree, 0, lengthTree.symbols)
        lengthTree.buildAllowEmpty()
    }

    /**
     * LZX 码长读取（libmspack lzxd_read_lens 的移植）。
     *
     * 码长以 pre-tree 符号给出：0..16 是 **delta**（相对 [Huffman.lens]
     * 中上一块的值，模 17——所以 lens 必须跨块保留）；17/18 是 0 游程；
     * 19 是先读 1 bit 游程长度、再读一个 pre-tree 符号做 delta 后重复。
     */
    private fun readTreeLens(reader: MsbBitReader, tree: Huffman, first: Int, last: Int) {
        var x = first
        while (x < last) {
            val z = preTree.decode(reader)
            when {
                z == 17 -> {
                    var y = reader.bits(4) + 4
                    while (y-- > 0) {
                        if (x >= last) throw CorruptException("lens run past end")
                        tree.lens[x++] = 0
                    }
                }
                z == 18 -> {
                    var y = reader.bits(5) + 20
                    while (y-- > 0) {
                        if (x >= last) throw CorruptException("lens run past end")
                        tree.lens[x++] = 0
                    }
                }
                z == 19 -> {
                    var y = reader.bits(1) + 4
                    val d = preTree.decode(reader)
                    var v = tree.lens[x] - d
                    if (v < 0) v += 17
                    while (y-- > 0) {
                        if (x >= last) throw CorruptException("lens run past end")
                        tree.lens[x++] = v
                    }
                }
                z <= 16 -> {
                    var v = tree.lens[x] - z
                    if (v < 0) v += 17
                    tree.lens[x++] = v
                }
                else -> throw CorruptException("bad pretree symbol $z")
            }
        }
    }

    /**
     * 解一个主树元素（literal 或 match），返回写入的字节数。
     */
    private fun decodeElement(reader: MsbBitReader): Int {
        val element = mainTree.decode(reader)
        if (element < 0x100) {
            window[windowPos++] = element.toByte()
            return 1
        }

        val el = element - 0x100
        var matchLength = el and 7
        if (matchLength == 7) {
            if (lengthTree.empty) throw CorruptException("length symbol but empty tree")
            matchLength += lengthTree.decode(reader)
        }
        matchLength += MIN_MATCH

        val slot = el shr 3
        val matchOffset: Int = when (slot) {
            0 -> r0
            1 -> {
                val o = r1; r1 = r0; r0 = o; o
            }
            2 -> {
                val o = r2; r2 = r0; r0 = o; o
            }
            else -> {
                val extra = if (slot >= 36) 17 else EXTRA_BITS[slot]
                var offset = POSITION_BASE[slot] - 2
                if (extra >= 3 && blockType == BLOCK_ALIGNED) {
                    if (extra > 3) offset += reader.bits(extra - 3) shl 3
                    offset += alignedTree.decode(reader)
                } else if (extra > 0) {
                    offset += reader.bits(extra)
                }
                r2 = r1; r1 = r0; r0 = offset
                offset
            }
        }

        if (matchOffset <= 0 || matchOffset > windowSize) {
            throw CorruptException("bad match offset $matchOffset")
        }
        copyMatch(matchOffset, matchLength)
        return matchLength
    }

    /**
     * 复制一次匹配。偏移可以越过当前窗口位置回绕到上一帧（libmspack
     * 的 "match wraps window" 情形），但不得超过本 reset 间隔已产生的
     * 数据起点。
     */
    private fun copyMatch(offset: Int, length: Int) {
        var src: Int
        if (offset > windowPos) {
            val back = offset - windowPos
            if (back > windowSize || offset > producedInInterval) {
                throw CorruptException("match offset $offset before interval start")
            }
            src = windowSize - back
        } else {
            src = windowPos - offset
        }
        var dest = windowPos
        var remaining = length
        while (remaining-- > 0) {
            if (src == windowSize) src = 0
            if (dest == windowSize) dest = 0
            window[dest++] = window[src++]
        }
        windowPos = dest
    }

    /**
     * E8 转换（libmspack intel 修正的移植）：对一帧输出中的每个 0xE8，
     * 若其后跟的 int32 值落在 [-curpos, filesize) 内，改写为相对偏移。
     */
    private fun translateE8(out: ByteArray, len: Int, absoluteOffset: Int) {
        val dataEnd = len - 10
        var i = 0
        var curpos = absoluteOffset
        while (i < dataEnd) {
            // ByteArray 是有符号的：0xE8 字节的 toInt() 是 -24，必须按字节比。
            if (out[i++] != 0xE8.toByte()) {
                curpos++
                continue
            }
            val absOff = out.le32s(i)
            if (absOff >= -curpos && absOff < intelFileSize) {
                val rel = if (absOff >= 0) absOff - curpos else absOff + intelFileSize
                out[i] = rel.toByte()
                out[i + 1] = (rel shr 8).toByte()
                out[i + 2] = (rel shr 16).toByte()
                out[i + 3] = (rel shr 24).toByte()
            }
            i += 4
            curpos += 5
        }
    }

    companion object {
        private const val BLOCK_VERBATIM = 1
        private const val BLOCK_ALIGNED = 2
        private const val BLOCK_UNCOMPRESSED = 3
        private const val BLOCK_INVALID = 0
        private const val MIN_MATCH = 2

        /**
         * 窗口大小（2^bits）所需的 position slot 数。
         * libmspack `position_slots[bits-15]`（以实现为准）：
         *   15→30, 16→32, 17→34, 18→36, 19→38, 20→42, 21→50。
         */
        fun positionSlots(bits: Int): Int = when (bits) {
            15 -> 30
            16 -> 32
            17 -> 34
            18 -> 36
            19 -> 38
            20 -> 42
            21 -> 50
            else -> throw IllegalArgumentException("window bits $bits")
        }

        private val EXTRA_BITS = IntArray(36) { i -> if (i < 4) 0 else (i shr 1) - 1 }

        /** position_base：base[0]=0，base[i]=base[i-1]+(1<<extra[i-1])。 */
        val POSITION_BASE: IntArray = run {
            val base = IntArray(290)
            for (i in 1 until base.size) base[i] = base[i - 1] + (1 shl EXTRA_BITS.getOrElse(i - 1) { 17 })
            base
        }
    }
}

/** canonical Huffman 解码器：由码长表构建，逐位解码。 */
internal class Huffman(val symbols: Int) {
    val lens = IntArray(symbols)
    var empty = true
        private set

    private val counts = IntArray(17)
    private val firstCode = LongArray(17)
    private val firstIndex = IntArray(17)
    private val sorted = IntArray(symbols)

    fun clearLens() {
        lens.fill(0)
        empty = true
    }

    /** 构建解码表；返回 false 表示非空但码长不合法（过订阅/欠订阅）。 */
    fun build(): Boolean {
        counts.fill(0)
        var any = false
        for (i in 0 until symbols) {
            val l = lens[i]
            if (l < 0 || l > 16) return false
            if (l > 0) {
                counts[l]++
                any = true
            }
        }
        if (!any) {
            empty = true
            return true
        }
        // canonical 码分配（与 deflate/libmspack make_decode_table 相同规则：
        // 同码长按符号序连续编号）。
        var code = 0L
        var idx = 0
        for (l in 1..16) {
            code = (code + counts[l - 1]) shl 1
            firstCode[l] = code
            firstIndex[l] = idx
            idx += counts[l]
            if (code + counts[l] > (1L shl l)) return false // over-subscribed
        }
        var pos = 0
        for (i in 0 until symbols) if (lens[i] > 0) sorted[pos++] = i
        empty = false
        return true
    }

    /** 全零码长表合法（长度树允许为空），构建空树。 */
    fun buildAllowEmpty() {
        if (!build() && !empty) throw LzxDecoder.CorruptException("bad huffman tree")
    }

    fun decode(reader: MsbBitReader): Int {
        if (empty) throw LzxDecoder.CorruptException("decode on empty tree")
        var code = 0L
        var len = 0
        while (len < 16) {
            code = (code shl 1) or reader.bits(1).toLong()
            len++
            val c = counts[len]
            if (c > 0 && code >= firstCode[len] && code - firstCode[len] < c) {
                return sorted[firstIndex[len] + (code - firstCode[len]).toInt()]
            }
        }
        throw LzxDecoder.CorruptException("no huffman code matched")
    }
}

/** MSB-first 位读取器，从字节流顺序取位。 */
class MsbBitReader(private val input: java.io.InputStream) {

    private var buffer = 0L
    private var bitsLeft = 0
    private var bytesIn = 0L

    fun bits(n: Int): Int {
        require(n in 0..24) { "bits($n)" }
        while (bitsLeft < n) {
            val b = input.read()
            if (b < 0) throw LzxDecoder.CorruptException("unexpected end of LZX stream")
            buffer = (buffer shl 8) or b.toLong()
            bitsLeft += 8
            bytesIn++
        }
        bitsLeft -= n
        val v = (buffer ushr bitsLeft) and ((1L shl n) - 1)
        buffer = buffer and ((1L shl bitsLeft) - 1)
        return v.toInt()
    }

    /**
     * 丢弃已缓冲的位，使已消费位数对齐到 16-bit 边界（相对流起点）。
     * libmspack 对 uncompressed 块的对齐语义（其读取器按 2 字节粒度前进，
     * 丢弃全部缓冲位等价于 16-bit 对齐）。
     */
    fun alignTo16() {
        val consumed = ((bytesIn * 8 - bitsLeft) % 16).toInt()
        var drop = (16 - consumed) % 16
        while (drop-- > 0) bits(1)
    }

    /** 丢弃已缓冲的不足一字节的部分，回到字节边界。 */
    fun alignToByte() {
        val drop = bitsLeft and 7
        bitsLeft -= drop
        buffer = buffer and ((1L shl bitsLeft) - 1)
    }

    /** 直接读 n 个原始字节（须在字节边界）。 */
    fun bytes(n: Int): ByteArray {
        require(bitsLeft == 0) { "bytes() requires byte alignment (bitsLeft=$bitsLeft)" }
        val out = ByteArray(n)
        var off = 0
        while (off < n) {
            val r = input.read(out, off, n - off)
            if (r < 0) throw LzxDecoder.CorruptException("unexpected end of LZX stream")
            off += r
        }
        return out
    }

    fun skipBytes(n: Int) {
        require(bitsLeft == 0) { "skipBytes() requires byte alignment (bitsLeft=$bitsLeft)" }
        var remaining = n
        val scratch = ByteArray(minOf(remaining, 4096))
        while (remaining > 0) {
            val r = input.read(scratch, 0, minOf(remaining, scratch.size))
            if (r < 0) throw LzxDecoder.CorruptException("unexpected end of LZX stream")
            remaining -= r
        }
    }

    fun copyBytes(n: Int, dest: ByteArray, destOff: Int) {
        require(bitsLeft == 0) { "copyBytes() requires byte alignment (bitsLeft=$bitsLeft)" }
        var off = destOff
        var remaining = n
        while (remaining > 0) {
            val r = input.read(dest, off, remaining)
            if (r < 0) throw LzxDecoder.CorruptException("unexpected end of LZX stream")
            off += r
            remaining -= r
        }
    }
}

internal fun ByteArray.le32(offset: Int = 0): Int =
    (this[offset].toInt() and 0xFF) or
        ((this[offset + 1].toInt() and 0xFF) shl 8) or
        ((this[offset + 2].toInt() and 0xFF) shl 16) or
        ((this[offset + 3].toInt() and 0xFF) shl 24)

internal fun ByteArray.le32s(offset: Int): Int = le32(offset)
