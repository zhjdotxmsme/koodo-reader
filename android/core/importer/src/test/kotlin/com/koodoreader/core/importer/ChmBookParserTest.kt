package com.koodoreader.core.importer

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * [ChmBookParser] 的导入管线验证：合成最小 CHM（未压缩段 0，夹具构造
 * 见 engine:chm 的 TestChmBuilder——这里内联一个未压缩子集，LZX 路径在
 * engine:chm 测试覆盖）。
 */
class ChmBookParserTest {

    @TempDir
    lateinit var dir: File

    @Test
    fun `parses chm into spine toc and metadata`() {
        val hhc = """
            <UL>
              <LI><OBJECT><param name="Name" value="开头">
                <param name="Local" value="intro.htm"></OBJECT>
              <LI><OBJECT><param name="Name" value="正文">
                <param name="Local" value="body.htm"></OBJECT>
            </UL>
        """.trimIndent()
        val f = chm(
            "/intro.htm" to "<html><body><p>介绍内容</p></body></html>",
            "/body.htm" to "<html><body><p>正文内容更长一些。</p></body></html>",
            "/toc.hhc" to hhc,
        )

        val result = BookParsers.parse(f, BookFormat.CHM)
        assertTrue(result is ParseResult.Success, result.toString())
        val book = (result as ParseResult.Success).book

        assertEquals(BookFormat.CHM, book.format)
        assertEquals("开头", book.metadata.name) // .hhc 首条 = 书名
        assertEquals(2, book.chapterCount)
        assertEquals(listOf("chapter-0", "chapter-1"), book.spine)

        val toc = book.toc
        assertEquals(listOf("开头", "正文"), toc.map { it.title })
        assertEquals(listOf(1, 1), toc.map { it.level })
        // 字符偏移跨章拼接文本。
        assertEquals(0, toc[0].startOffset)
        assertEquals("介绍内容".length, toc[1].startOffset)
        assertEquals(toc[0].endOffset, toc[1].startOffset)
    }

    @Test
    fun `chm without hhc falls back to one toc entry per chapter`() {
        val f = chm(
            "/a.htm" to "<html><body><p>甲</p></body></html>",
            "/b.htm" to "<html><body><p>乙</p></body></html>",
        )
        val result = BookParsers.parse(f, BookFormat.CHM)
        assertTrue(result is ParseResult.Success, result.toString())
        val book = (result as ParseResult.Success).book
        assertEquals(2, book.toc.size)
        assertEquals("a", book.toc[0].title) // 无 <title> → 文件名
        assertEquals("b", book.toc[1].title) // b.htm 也无 <title> → 文件名
    }

    @Test
    fun `empty chm reports empty`() {
        val f = chm()
        val result = BookParsers.parse(f, BookFormat.CHM)
        assertEquals(ParseResult.Failure(ParseError.EMPTY), result)
    }

    // ---- 最小合成 CHM（未压缩段 0；布局见 engine:chm TestChmBuilder） ----

    private fun chm(vararg files: Pair<String, String>): File {
        val out = ByteArrayOutputStream()
        val blockLen = 0x1000

        // 段 0：文件依次排列。
        val offsets = LinkedHashMap<String, Pair<Long, Long>>()
        var pos = 0L
        for ((path, content) in files) {
            offsets[path] = pos to content.toByteArray().size.toLong()
            pos += content.toByteArray().size
        }

        // 目录条目。
        val entries = ArrayList<Triple<String, Int, Pair<Long, Long>>>()
        entries.add(Triple("/", 0, 0L to 0L))
        for ((path, range) in offsets) entries.add(Triple(path, 0, range))
        val payload = ByteArrayOutputStream()
        for ((path, space, range) in entries) {
            val name = path.toByteArray(Charsets.ISO_8859_1)
            payload.write(cw(name.size.toLong())); payload.write(name)
            payload.write(cw(space.toLong())); payload.write(cw(range.first)); payload.write(cw(range.second))
        }
        require(payload.size() + 0x14 <= blockLen)
        val freeSpace = blockLen - 0x14 - payload.size()

        val dataOffset = 0x60L
        val dirOffset = dataOffset + pos

        fun le32(v: Int) = byteArrayOf(
            v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte(),
        )
        fun le64(v: Long): ByteArray = ByteArray(8) { i -> (v shr (8 * i)).toByte() }

        // ITSF v3。
        out.write("ITSF".toByteArray())
        out.write(le32(3)); out.write(le32(0x60)); out.write(le32(1)); out.write(le32(0))
        out.write(le32(0x409)); out.write(ByteArray(32))
        out.write(le64(0)); out.write(le64(0))
        out.write(le64(dirOffset)); out.write(le64(0x54L + blockLen)); out.write(le64(dataOffset))

        // 段 0 内容。
        for ((_, content) in files) out.write(content.toByteArray())

        // ITSP。
        out.write("ITSP".toByteArray())
        out.write(le32(1)); out.write(le32(0x54)); out.write(le32(0x0A))
        out.write(le32(blockLen)); out.write(le32(2)); out.write(le32(1))
        out.write(le32(-1)); out.write(le32(0)); out.write(le32(-1))
        out.write(le32(1)); out.write(le32(-1)); out.write(le32(0x409))
        out.write(ByteArray(32))

        // PMGL × 1。
        out.write("PMGL".toByteArray())
        out.write(le32(freeSpace)); out.write(le32(0)); out.write(le32(-1)); out.write(le32(-1))
        out.write(payload.toByteArray())
        out.write(ByteArray(freeSpace))

        return File(dir, "book.chm").apply { writeBytes(out.toByteArray()) }
    }

    /** 压缩 dword：7 bit/字节大端 varint。 */
    private fun cw(v: Long): ByteArray {
        val parts = ArrayList<Long>()
        var x = v
        parts.add(x and 0x7F)
        x = x ushr 7
        while (x > 0) {
            parts.add(x and 0x7F)
            x = x ushr 7
        }
        parts.reverse()
        return ByteArray(parts.size) { i ->
            (parts[i].toInt() or if (i < parts.size - 1) 0x80 else 0).toByte()
        }
    }
}
