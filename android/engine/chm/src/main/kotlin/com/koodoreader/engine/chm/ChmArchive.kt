package com.koodoreader.engine.chm

import java.io.File
import java.io.RandomAccessFile
import kotlin.math.log2

/**
 * CHM（Compiled HTML Help）容器读取：ITSF/ITSP 复合文档目录 + 内容段。
 *
 * 布局（对照 CHMLib 的 chm_lib.c，行为以该实现为准）：
 *
 *  - **ITSF 头**（文件头，0x60 字节 v3）：`dir_offset/dir_len`（0x48/0x50）
 *    指向目录段，`data_offset`（0x58）是第 0 内容段（不压缩）起点；
 *  - **ITSP 头**（目录段头，0x54 字节）：`block_len`（chunk 大小，通常
 *    0x1000）、`index_head`（首个 PMGL chunk 号）。chunk i 位于
 *    `dir_offset + 0x54 + i * block_len`；
 *  - **PMGL chunk**（目录列表）：`"PMGL"` + free_space + prev + next，条目
 *    区到 `block_len - free_space` 为止。条目 = 压缩 dword 名字长 + 名字 +
 *    压缩 dword 的 space/start/length。名字长为奇数时名字是 UTF-16LE
 *    （实际字节数 = 长 - 1，低位是标志）；为偶数时是 8 位字节（ANSI 代码页，
 *    常见为 ASCII）。chunk 间用 next 链成有序全量列表；
 *  - **PMGI chunk**（目录索引）：分支节点，`"PMGI"` + free_space，条目 =
 *    名字 + chunk 号，供 O(log n) 查找（本实现全量枚举，不用它）；
 *  - **内容**：space = 0 的条目存在第 0 段（`data_offset + start`，原始
 *    字节）；space = 1 的条目在 MSCompressed 段——一个由 ResetTable 分帧
 *    的 LZX 流（见 [LzxDecoder]）。
 *
 * 压缩段元数据（同 CHMLib）：
 *  - `::DataSpace/Storage/MSCompressed/ControlData`："LZXC" 控制块，给出
 *    windowSize / resetInterval / windowsPerReset（v2 的单位是 0x8000）；
 *  - `…/Transform/{7FC28940-…}/InstanceData/ResetTable`：version=2，
 *    `block_len`（每帧解压后字节数，通常 0x8000）、`block_count`、以及
 *    `table_offset` 处的 block_count+1 个 u64 压缩偏移（帧边界）。
 */
class ChmArchive private constructor(
    private val file: RandomAccessFile,
    private val dataOffset: Long,
    private val dirBase: Long,
    private val blockLen: Int,
    /** 规范化路径（小写、`\`→`/`）→ 条目。保序（PMGL 链顺序）。 */
    val entries: Map<String, Entry>,
    private val compressed: CompressedSection?,
) : AutoCloseable {

    /** 目录中的一个文件/目录条目。 [offset]/[length] 相对所在内容段。 */
    class Entry(
        val path: String,
        /** false = 第 0 段原始字节；true = MSCompressed LZX 段。 */
        val compressed: Boolean,
        val offset: Long,
        val length: Long,
    ) {
        /**
         * 是否是内部控制路径（`::DataSpace…`、`/#…`、`/$…`；有些编译器
         * 会给 `::` 前缀再加一个前导斜杠）。只看 ASCII 前缀，与名字的
         * 字节级解码方式无关。
         */
        val isInternal: Boolean
            get() {
                val p = if (path.startsWith("/")) path.substring(1) else path
                return p.startsWith("::") || p.startsWith("#") || p.startsWith("$")
            }

        /**
         * 路径的字节级还原：PMGL 名字解析时按 ISO-8859-1 无损保存了原始
         * 字节；真实 CHM 的非 ASCII 路径多为 UTF-8（实测 7-zip.chm 等），
         * 少数旧编译器用本地代码页。这里先按 UTF-8 重解，失败时回退
         * ISO-8859-1 原样。
         */
        fun decodedPath(): String {
            val bytes = ByteArray(path.length) { (path[it].code and 0xFF).toByte() }
            return try {
                String(bytes, Charsets.UTF_8)
            } catch (e: Exception) {
                path
            }
        }
    }

    /** 压缩段的帧参数与偏移表。 */
    private class CompressedSection(
        val contentStart: Long,
        val windowBits: Int,
        val resetBlkCount: Int,
        val blockLen: Long,
        val blockCount: Int,
        /** 解压后总字节数（ResetTable 记录，用于最后一帧截断）。 */
        val uncompressedLen: Long,
        /** blockCount+1 个压缩偏移（相对段起点）。 */
        val table: LongArray,
    )

    fun entry(path: String): Entry? = entries[normalize(path)]

    /** 列出 [prefix] 下的全部条目（prefix 形如 `/dir/`，大小写不敏感）。 */
    fun list(prefix: String = "/"): List<Entry> {
        val p = normalize(if (prefix.endsWith("/")) prefix else "$prefix/")
        return entries.values.filter { it.path.startsWith(p) }
    }

    /**
     * 读出 [entry] 的全部字节。
     *
     * @throws ChmFormatException 容器损坏或压缩段不可用。
     */
    fun read(entry: Entry): ByteArray {
        if (entry.length > Int.MAX_VALUE) throw ChmFormatException("entry too large: ${entry.path}")
        val out = ByteArray(entry.length.toInt())
        readInto(entry, out, 0, entry.length)
        return out
    }

    /**
     * 读 [entry] 中 [offset, offset+len) 到 [out] 的 [destOff] 处。
     * 压缩条目按 reset 帧组解码（最多多解 resetBlkCount-1 个前置帧）。
     */
    fun readInto(entry: Entry, out: ByteArray, destOff: Int, len: Long, offset: Long = 0) {
        if (!entry.compressed) {
            file.seek(dataOffset + entry.offset + offset)
            readExact(file, out, destOff, len.toInt())
            return
        }
        val cs = compressed ?: throw ChmFormatException(
            "compressed entry ${entry.path} but no reset table",
        )
        val pos0 = entry.offset + offset
        val firstBlock = (pos0 / cs.blockLen).toInt()
        val lastBlock = ((pos0 + len - 1) / cs.blockLen).toInt()
        if (lastBlock >= cs.blockCount) throw ChmFormatException("block index out of range")
        // reset 边界：本组第一帧。
        val resetStart = firstBlock - (firstBlock % cs.resetBlkCount)
        val frameSize = cs.blockLen.toInt()

        val decoder = LzxDecoder(cs.windowBits)
        var dest = destOff
        var block = resetStart
        file.channel.position(cs.contentStart + cs.table[block])
        val input = java.io.BufferedInputStream(
            java.nio.channels.Channels.newInputStream(file.channel),
        )
        val reader = MsbBitReader(input)
        val frame = ByteArray(frameSize)
        try {
            while (block <= lastBlock && dest - destOff < len) {
                if (block % cs.resetBlkCount == 0) decoder.reset()
                // 最后一帧可能不满 blockLen（ResetTable 的未压缩总长决定）。
                val frameOut = minOf(
                    frameSize,
                    (cs.uncompressedLen - block * cs.blockLen).toInt(),
                )
                if (frameOut <= 0) break
                decoder.decodeBlock(reader, frame, frameOut, block * cs.blockLen)
                // 与本请求的重叠区拷出。
                val frameStart = block.toLong() * cs.blockLen
                val remaining = len - (dest - destOff)
                val from = maxOf(pos0, frameStart)
                val to = minOf(pos0 + remaining, frameStart + cs.blockLen)
                if (to > from) {
                    System.arraycopy(frame, (from - frameStart).toInt(), out, dest, (to - from).toInt())
                    dest += (to - from).toInt()
                }
                block++
            }
        } catch (e: LzxDecoder.CorruptException) {
            throw ChmFormatException("LZX decode failed for ${entry.path}: ${e.message}")
        }
        if (dest - destOff < len) throw ChmFormatException("short read on ${entry.path}")
    }

    override fun close() = file.close()

    companion object {
        private const val ITSF_V3_LEN = 0x60
        private const val ITSP_LEN = 0x54
        private const val RESET_TABLE_PATH =
            "::DataSpace/Storage/MSCompressed/Transform/" +
                "{7FC28940-9D31-11D0-9B27-00A0C91E9C7C}/InstanceData/ResetTable"
        private const val CONTROL_DATA_PATH = "::DataSpace/Storage/MSCompressed/ControlData"
        private const val CONTENT_PATH = "::DataSpace/Storage/MSCompressed/Content"

        /** 规范化目录路径：小写、`\`→`/`。 */
        fun normalize(path: String): String = path.replace('\\', '/').lowercase()

        /**
         * 打开 [file] 并枚举目录。
         *
         * @throws ChmFormatException 不是 ITSF v2/v3、目录损坏或压缩段
         *   元数据缺失（当目录里存在压缩条目时）。
         */
        fun open(file: File): ChmArchive {
            val raf = RandomAccessFile(file, "r")
            try {
                val head = ByteArray(ITSF_V3_LEN)
                raf.seek(0)
                readExact(raf, head, 0, ITSF_V3_LEN)
                if (!head.usAscii(0, "ITSF")) throw ChmFormatException("not an ITSF file")

                val version = head.le32(4)
                if (version != 2 && version != 3) {
                    throw ChmFormatException("unsupported ITSF version $version")
                }
                val dirOffset = head.le64(0x48)
                val dirLen = head.le64(0x50)
                val dataOffset = if (version == 3) head.le64(0x58) else dirOffset + dirLen
                if (dirOffset <= 0 || dirLen < ITSP_LEN) throw truncated()

                // ITSP 头。
                val itsp = ByteArray(ITSP_LEN)
                raf.seek(dirOffset)
                readExact(raf, itsp, 0, ITSP_LEN)
                if (!itsp.usAscii(0, "ITSP")) throw ChmFormatException("bad ITSP header")
                if (itsp.le32(4) != 1 || itsp.le32(8) != ITSP_LEN) {
                    throw ChmFormatException("unsupported ITSP version")
                }
                val blockLen = itsp.le32(0x10)
                val indexHead = itsp.le32(0x20)
                if (blockLen <= 0x20) throw ChmFormatException("bad directory block size")
                val dirBase = dirOffset + ITSP_LEN

                // 枚举 PMGL 链。
                val entries = LinkedHashMap<String, Entry>()
                val chunk = ByteArray(blockLen)
                var cur = indexHead
                var guard = 0
                while (cur >= 0) {
                    if (++guard > 100_000) throw ChmFormatException("PMGL chain loop")
                    raf.seek(dirBase + cur.toLong() * blockLen)
                    readExact(raf, chunk, 0, blockLen)
                    if (!chunk.usAscii(0, "PMGL")) {
                        throw ChmFormatException("directory chunk $cur is not PMGL")
                    }
                    val freeSpace = chunk.le32(4)
                    val next = chunk.le32(0x10)
                    val end = blockLen - freeSpace
                    var p = 0x14
                    while (p < end) {
                        val parsed = parseEntry(chunk, p, end) ?: throw truncated()
                        p = parsed.next
                        entries.putIfAbsent(normalize(parsed.entry.path), parsed.entry)
                    }
                    cur = next
                }

                // 压缩段元数据（有压缩条目才必需）。
                val hasCompressed = entries.values.any { it.compressed }
                val compressed = if (hasCompressed) readCompressedSection(raf, dataOffset, entries)
                    else null

                return ChmArchive(raf, dataOffset, dirBase, blockLen, entries, compressed)
            } catch (e: Exception) {
                raf.close()
                throw e
            }
        }

        private fun readCompressedSection(
            raf: RandomAccessFile,
            dataOffset: Long,
            entries: Map<String, Entry>,
        ): CompressedSection {
            val content = entries[normalize(CONTENT_PATH)]
                ?: throw ChmFormatException("missing MSCompressed/Content")
            if (content.compressed) throw ChmFormatException("Content entry is compressed")

            // ControlData（LZXC）。
            val ctlEntry = entries[normalize(CONTROL_DATA_PATH)]
                ?: throw ChmFormatException("missing LZXC ControlData")
            val ctl = ByteArray(ctlEntry.length.toInt())
            raf.seek(dataOffset + ctlEntry.offset)
            raf.readFully(ctl)
            if (ctl.size < 0x18 || !ctl.usAscii(4, "LZXC")) {
                throw ChmFormatException("bad LZXC ControlData")
            }
            var resetInterval = ctl.le32(0x0C)
            var windowSize = ctl.le32(0x10)
            val windowsPerReset = ctl.le32(0x14)
            if (ctl.le32(8) /* version */ == 2) {
                resetInterval *= 0x8000
                windowSize *= 0x8000
            }
            if (windowSize <= 1 || resetInterval <= 0 || resetInterval % (windowSize / 2) != 0) {
                throw ChmFormatException("unsupported LZXC reset geometry")
            }
            val windowBits = log2(windowSize.toDouble()).toInt()
            if (windowBits !in 15..21) throw ChmFormatException("bad LZX window size")
            val resetBlkCount = resetInterval / (windowSize / 2) * windowsPerReset
            if (resetBlkCount <= 0) throw ChmFormatException("bad reset block count")

            // ResetTable。
            val rtEntry = entries[normalize(RESET_TABLE_PATH)]
                ?: throw ChmFormatException("missing LZX ResetTable")
            val rt = ByteArray(rtEntry.length.toInt())
            raf.seek(dataOffset + rtEntry.offset)
            raf.readFully(rt)
            if (rt.size < 0x28 || rt.le32(0) != 2) throw ChmFormatException("bad ResetTable")
            val blockCount = rt.le32(4)
            val tableOffset = rt.le32(0x0C)
            val blockLen = rt.le64(0x20)
            if (blockCount <= 0 || blockLen <= 0 || blockLen > Int.MAX_VALUE / 2) {
                throw ChmFormatException("bad ResetTable geometry")
            }
            if (tableOffset + (blockCount + 1) * 8L > rt.size) throw truncated()
            val table = LongArray(blockCount + 1) { rt.le64(tableOffset + it * 8) }

            return CompressedSection(
                contentStart = dataOffset + content.offset,
                windowBits = windowBits,
                resetBlkCount = resetBlkCount,
                blockLen = blockLen,
                blockCount = blockCount,
                uncompressedLen = rt.le64(0x10),
                table = table,
            )
        }

        private class ParsedEntry(val entry: Entry, val next: Int)

        /** 解析一个 PMGL 条目，返回条目与下一偏移；损坏返回 null。 */
        private fun parseEntry(chunk: ByteArray, start: Int, end: Int): ParsedEntry? {
            var p = start
            val nameLen = parseCword(chunk, p, end) ?: return null
            p = nameLen.next
            val nameBytes = nameLen.value.toInt()
            if (nameBytes > end - p || nameBytes > 1_024) return null
            // 名字按原始字节解码（CHMLib _chm_parse_UTF8 与 7-Zip 的做法）：
            // 实测真实 CHM 中奇数长度的 ASCII 名（如 "/#STRINGS"）大量存在，
            // "奇数长度 = UTF-16LE 标志" 的说法不成立——路径就是 UTF-8/8-bit
            // 字节序列，解码为拉丁-1 保证字节无损（路径匹配只依赖 ASCII）。
            val path = String(chunk, p, nameBytes, Charsets.ISO_8859_1)
            p += nameBytes
            val space = parseCword(chunk, p, end) ?: return null
            p = space.next
            val off = parseCword(chunk, p, end) ?: return null
            p = off.next
            val len = parseCword(chunk, p, end) ?: return null
            p = len.next
            return ParsedEntry(
                Entry(
                    path = path,
                    compressed = space.value != 0L,
                    offset = off.value,
                    length = len.value,
                ),
                next = p,
            )
        }

        /** CHM 压缩 dword：7 bit/字节，高位继续（大端序 varint）。 */
        private class Cword(val value: Long, val next: Int)

        private fun parseCword(buf: ByteArray, start: Int, end: Int): Cword? {
            var accum = 0L
            var p = start
            while (p < end) {
                val temp = buf[p++].toInt() and 0xFF
                if (temp >= 0x80) {
                    accum = (accum shl 7) + (temp and 0x7F)
                    if (accum > 1L shl 56) return null
                } else {
                    return Cword((accum shl 7) + temp, p)
                }
            }
            return null
        }

        private fun truncated() = ChmFormatException("truncated CHM file")

        /** 精确读取 n 字节（RandomAccessFile.read 可能短读）。 */
        private fun readExact(raf: RandomAccessFile, buf: ByteArray, off: Int, len: Int) {
            var o = off
            var remaining = len
            while (remaining > 0) {
                val r = raf.read(buf, o, remaining)
                if (r < 0) throw truncated()
                o += r
                remaining -= r
            }
        }

        private fun ByteArray.usAscii(offset: Int, value: String): Boolean {
            if (size < offset + value.length) return false
            return value.indices.all { this[offset + it] == value[it].code.toByte() }
        }

        private fun ByteArray.le32(offset: Int): Int =
            (this[offset].toInt() and 0xFF) or
                ((this[offset + 1].toInt() and 0xFF) shl 8) or
                ((this[offset + 2].toInt() and 0xFF) shl 16) or
                ((this[offset + 3].toInt() and 0xFF) shl 24)

        private fun ByteArray.le64(offset: Int): Long =
            (le32(offset).toLong() and 0xFFFFFFFFL) or
                ((le32(offset + 4).toLong()) shl 32)
    }
}

/** CHM 容器损坏或不受支持的变体。 */
class ChmFormatException(message: String) : Exception(message)
