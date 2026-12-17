package com.koodoreader.engine.chm

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File

class ChmArchiveTest {

    @TempDir
    lateinit var dir: File

    @Test
    fun `open and enumerate uncompressed archive`() {
        val f = TestChmBuilder()
            .file("/index.htm", "<html>index</html>")
            .file("/chapter1.htm", "ch1 content 长一点以触发多字节 cword " + "x".repeat(200))
            .file("/images/pic.png", byteArrayOf(1, 2, 3, 4))
            .build(dir)

        ChmArchive.open(f).use { a ->
            assertEquals(setOf("/", "/index.htm", "/chapter1.htm", "/images/pic.png"), a.entries.keys)
            assertNotNull(a.entry("/INDEX.HTM")) // 大小写不敏感
            assertEquals("ch1 content 长一点以触发多字节 cword " + "x".repeat(200), String(a.read(a.entry("/chapter1.htm")!!)))
            assertArrayEquals(byteArrayOf(1, 2, 3, 4), a.read(a.entry("/images/pic.png")!!))
            assertNull(a.entry("/missing.htm"))
        }
    }

    @Test
    fun `directory spans multiple PMGL chunks`() {
        // 造出远超单块的目录（每条约 40 字节，0x1000 的块 ~100 条/块）。
        val b = TestChmBuilder()
        repeat(300) { b.file("/topic$it.htm", "t$it") }
        val f = b.build(dir)

        ChmArchive.open(f).use { a ->
            assertEquals(301, a.entries.size) // 300 文件 + "/"
            for (i in 0 until 300) {
                assertEquals("t$i", String(a.read(a.entry("/topic$i.htm")!!)))
            }
        }
    }

    @Test
    fun `utf8 entry names decode`() {
        // 真实 CHM 的中文路径就是 UTF-8 字节序列（无奇偶标志）。
        val f = TestChmBuilder()
            .file("/目录/第一章.htm", "utf8 name content")
            .build(dir)

        ChmArchive.open(f).use { a ->
            val e = a.entries.values.first { it.decodedPath().contains("第一章") }
            assertEquals("utf8 name content", String(a.read(e)))
        }
    }

    @Test
    fun `rejects non chm`() {
        val junk = File(dir, "junk.chm").apply { writeText("not a chm at all") }
        assertThrows<ChmFormatException> { ChmArchive.open(junk) }
    }

    @Test
    fun `rejects truncated chm`() {
        val f = TestChmBuilder().file("/a.htm", "hello").build(dir)
        val truncated = File(dir, "truncated.chm").apply {
            writeBytes(f.readBytes().copyOf(40))
        }
        assertThrows<ChmFormatException> { ChmArchive.open(truncated) }
    }

    @Test
    fun `reads compressed entry through lzx section`() {
        val topic = "<html><body><p>压缩段里的正文 " +
            "Repeat ".repeat(5) + "</p></body></html>"
        val topicBytes = topic.toByteArray(Charsets.UTF_8)
        // literal + 回指匹配（offset 7 = "Repeat "）混合的流。
        val lzx = TestLzxEncoder().apply {
            verbatimBlock {
                text("<html><body><p>压缩段里的正文 ")
                text("Repeat ")
                match(offset = 7, length = 28)
                text("</p></body></html>")
            }
        }.encode()

        val f = TestChmBuilder()
            .file("/uncompressed.htm", "plain")
            .file("/packed.htm", topicBytes, compressed = true)
            .lzxSection(lzx, uncompressedLen = topicBytes.size.toLong())
            .build(dir)

        ChmArchive.open(f).use { a ->
            val e = a.entry("/packed.htm")!!
            assertEquals(topicBytes.size.toLong(), e.length)
            assertArrayEquals(topicBytes, a.read(e))
            assertEquals("plain", String(a.read(a.entry("/uncompressed.htm")!!)))
        }
    }
}
