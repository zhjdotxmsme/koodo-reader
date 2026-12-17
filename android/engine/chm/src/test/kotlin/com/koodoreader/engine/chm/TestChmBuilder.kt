package com.koodoreader.engine.chm

import java.io.ByteArrayOutputStream
import java.io.File

/**
 * 测试用合成 CHM 构造器：ITSF v3 + ITSP + PMGL 链 + 第 0 段（不压缩）
 * 内容，可选 LZX 压缩段（ControlData v2 + ResetTable + Content）。
 *
 * 布局与真实 hh.exe 产出一致（对照 CHMLib 的解析路径）：
 * `[ITSF 0x60][段 0：不压缩文件 + 控制文件 + LZX 流][ITSP 0x54][PMGL 链…]`，
 * `data_offset` 指向段 0 起点，`dir_offset` 指向 ITSP。
 *
 * 限制：LZX 段的 ResetTable 按 `stream.size / blockCount` 均分帧边界——
 * 测试请使用**单帧**流（uncompressedLen ≤ 0x8000），多帧边界由
 * LzxDecoderTest 直接覆盖。
 */
internal class TestChmBuilder {

    class FileSpec(
        /** 目录路径，如 `/topic1.htm`（`::` 开头 = 控制文件）。 */
        val path: String,
        val bytes: ByteArray,
        /** true = 放入 LZX 压缩段（space=1）。 */
        val compressed: Boolean = false,
    )

    private val files = ArrayList<FileSpec>()

    fun file(path: String, content: String, charset: java.nio.charset.Charset = Charsets.UTF_8) =
        apply { files.add(FileSpec(path, content.toByteArray(charset))) }

    fun file(path: String, bytes: ByteArray, compressed: Boolean = false) =
        apply { files.add(FileSpec(path, bytes, compressed)) }

    private var lzxStream: ByteArray? = null
    private var lzxUncompressedLen: Long = 0
    private var lzxBlockLen: Long = 0x8000

    /** 声明压缩段：[stream] 是 [compressed]=true 文件拼接流的 LZX 字节流。 */
    fun lzxSection(stream: ByteArray, uncompressedLen: Long, blockLen: Long = 0x8000) = apply {
        lzxStream = stream
        lzxUncompressedLen = uncompressedLen
        lzxBlockLen = blockLen
    }

    private val dirBlockLen = 0x1000

    fun build(dir: File, name: String = "test.chm"): File {
        val out = File(dir, name)
        out.writeBytes(buildBytes())
        return out
    }

    fun buildBytes(): ByteArray {
        val lzx = lzxStream
        val dos = ByteArrayOutputStream()

        // ---- 段 0 布局：不压缩文件、控制文件、LZX 流。
        val uncompressedFiles = files.filter { !it.compressed }
        val compressedFiles = files.filter { it.compressed }
        val section0 = LinkedHashMap<String, Pair<Long, Long>>() // path → (offset, len)
        var sec0Pos = 0L
        for (spec in uncompressedFiles) {
            section0[spec.path] = sec0Pos to spec.bytes.size.toLong()
            sec0Pos += spec.bytes.size
        }

        var blockCount = 0
        if (lzx != null) {
            require(compressedFiles.isNotEmpty()) { "lzxSection without compressed files" }
            blockCount = ((lzxUncompressedLen + lzxBlockLen - 1) / lzxBlockLen).toInt()

            // ControlData v2：单位 0x8000。window=0x10000、reset=0x10000、
            // windowsPerReset=1 → reset_blkcount = 0x10000/(0x10000/2) = 2。
            val controlData = le32(0x1C) + "LZXC".toByteArray() + le32(2) +
                le32(2) + le32(2) + le32(1) + le32(0)
            section0[CONTROL_DATA_PATH] = sec0Pos to controlData.size.toLong()
            sec0Pos += controlData.size

            // ResetTable：version=2 + (blockCount+1) 个 u64 偏移。
            val tableOffset = 0x28
            val table = ByteArrayOutputStream()
            val perBlock = lzx.size / blockCount
            for (i in 0..blockCount) {
                table.write(le64(minOf(i * perBlock.toLong(), lzx.size.toLong())))
            }
            val resetTable = le32(2) + le32(blockCount) + le32(0) + le32(tableOffset) +
                le64(lzxUncompressedLen) + le64(lzx.size.toLong()) + le64(lzxBlockLen) +
                table.toByteArray()
            section0[RESET_TABLE_PATH] = sec0Pos to resetTable.size.toLong()
            sec0Pos += resetTable.size

            section0[CONTENT_PATH] = sec0Pos to lzx.size.toLong()
            sec0Pos += lzx.size
        }

        // ---- 目录条目（"/" 目录占位 + 段 0 文件 + 压缩文件）。
        val dirEntries = ArrayList<Triple<String, Int, Pair<Long, Long>>>()
        dirEntries.add(Triple("/", 0, 0L to 0L))
        for ((path, range) in section0) dirEntries.add(Triple(path, 0, range))
        var compPos = 0L
        for (spec in compressedFiles) {
            dirEntries.add(Triple(spec.path, 1, compPos to spec.bytes.size.toLong()))
            compPos += spec.bytes.size
        }

        // PMGL 链（条目超块时顺序分块，next/prev 链接）。
        val pmglPayloads = ArrayList<ByteArray>()
        run {
            val entries = dirEntries.map { (path, space, range) ->
                val nameBytes = encodeName(path)
                cword(nameBytes.size.toLong()) + nameBytes + cword(space.toLong()) +
                    cword(range.first) + cword(range.second)
            }
            var cur = ByteArrayOutputStream()
            for (e in entries) {
                if (cur.size() + 0x14 + e.size > dirBlockLen) {
                    pmglPayloads.add(cur.toByteArray())
                    cur = ByteArrayOutputStream()
                }
                cur.write(e)
            }
            pmglPayloads.add(cur.toByteArray())
        }

        // ---- 写出。
        val itsfLen = 0x60L
        val dataOffset = itsfLen
        val dirOffset = dataOffset + sec0Pos
        val dirLen = 0x54L + pmglPayloads.size.toLong() * dirBlockLen

        dos.write("ITSF".toByteArray())
        dos.write(le32(3))              // version
        dos.write(le32(0x60))           // header_len
        dos.write(le32(1))              // unknown
        dos.write(le32(0))              // last_modified
        dos.write(le32(0x409))          // lang
        dos.write(ByteArray(32))        // uuid × 2
        dos.write(le64(0)); dos.write(le64(0)) // unknown offset/len
        dos.write(le64(dirOffset))
        dos.write(le64(dirLen))
        dos.write(le64(dataOffset))

        for (spec in uncompressedFiles) dos.write(spec.bytes)
        if (lzx != null) {
            dos.write(section0Bytes(CONTROL_DATA_PATH))
            dos.write(section0Bytes(RESET_TABLE_PATH))
            dos.write(lzx)
        }

        dos.write("ITSP".toByteArray())
        dos.write(le32(1))              // version
        dos.write(le32(0x54))           // header_len
        dos.write(le32(0x0A))           // unknown（hh.exe 值）
        dos.write(le32(dirBlockLen))    // block_len
        dos.write(le32(2))              // quickref density
        dos.write(le32(1))              // index_depth（单链 PMGL）
        dos.write(le32(-1))             // index_root（无 PMGI）
        dos.write(le32(0))              // index_head = chunk 0
        dos.write(le32(-1))
        dos.write(le32(pmglPayloads.size)) // num_blocks
        dos.write(le32(-1))
        dos.write(le32(0x409))          // lang
        dos.write(ByteArray(32))        // system uuid + zeros

        for ((i, payload) in pmglPayloads.withIndex()) {
            require(payload.size + 0x14 <= dirBlockLen)
            val freeSpace = dirBlockLen - 0x14 - payload.size
            dos.write("PMGL".toByteArray())
            dos.write(le32(freeSpace))
            dos.write(le32(0))                       // unknown
            dos.write(le32(if (i == 0) -1 else i - 1))
            dos.write(le32(if (i == pmglPayloads.size - 1) -1 else i + 1))
            dos.write(payload)
            dos.write(ByteArray(freeSpace))
        }

        return dos.toByteArray()

        // 局部小工具：从 section0 map 里按路径找回控制文件字节。
        // （放在最后避免干扰主流程阅读。）
    }

    private fun section0Bytes(path: String): ByteArray {
        // 与 buildBytes 里写入的控制文件保持一致，这里按路径重建。
        return when (path) {
            CONTROL_DATA_PATH -> le32(0x1C) + "LZXC".toByteArray() + le32(2) +
                le32(2) + le32(2) + le32(1) + le32(0)
            RESET_TABLE_PATH -> {
                val lzx = lzxStream!!
                val blockCount = ((lzxUncompressedLen + lzxBlockLen - 1) / lzxBlockLen).toInt()
                val table = ByteArrayOutputStream()
                val perBlock = lzx.size / blockCount
                for (i in 0..blockCount) {
                    table.write(le64(minOf(i * perBlock.toLong(), lzx.size.toLong())))
                }
                le32(2) + le32(blockCount) + le32(0) + le32(0x28) +
                    le64(lzxUncompressedLen) + le64(lzx.size.toLong()) + le64(lzxBlockLen) +
                    table.toByteArray()
            }
            else -> throw IllegalArgumentException(path)
        }
    }

    companion object {
        const val CONTROL_DATA_PATH = "::DataSpace/Storage/MSCompressed/ControlData"
        const val RESET_TABLE_PATH =
            "::DataSpace/Storage/MSCompressed/Transform/{7FC28940-9D31-11D0-9B27-00A0C91E9C7C}/InstanceData/ResetTable"
        const val CONTENT_PATH = "::DataSpace/Storage/MSCompressed/Content"

        /** 名字按原始字节写（CHMLib/7-Zip 语义；UTF-8 字节流可无损往返）。 */
        fun encodeName(path: String): ByteArray = path.toByteArray(Charsets.UTF_8)

        fun cword(v: Long): ByteArray {
            // 7 bit/字节，高位继续（大端 varint）。
            val parts = ArrayList<Int>()
            var x = v
            parts.add((x and 0x7F).toInt())
            x = x ushr 7
            while (x > 0) {
                parts.add((x and 0x7F).toInt())
                x = x ushr 7
            }
            parts.reverse()
            return ByteArray(parts.size) { i ->
                (parts[i] or if (i < parts.size - 1) 0x80 else 0).toByte()
            }
        }

        fun le32(v: Int): ByteArray = byteArrayOf(
            v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte(),
        )

        fun le64(v: Long): ByteArray {
            val out = ByteArray(8)
            for (i in 0 until 8) out[i] = (v shr (8 * i)).toByte()
            return out
        }
    }
}
