package com.koodoreader.engine.chm

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class ChmDocumentTest {

    @TempDir
    lateinit var dir: File

    private val tocHhc = """
        <UL>
          <LI><OBJECT type="text/sitemap">
            <param name="Name" value="简介">
            <param name="Local" value="intro.htm">
          </OBJECT>
          <LI><OBJECT type="text/sitemap">
            <param name="Name" value="正文">
            <param name="Local" value="body.htm">
          </OBJECT>
          <UL>
            <LI><OBJECT type="text/sitemap">
              <param name="Name" value="细节章节">
              <param name="Local" value="body.htm#detail">
            </OBJECT>
          </UL>
        </UL>
    """.trimIndent()

    @Test
    fun `chapters follow hhc order and titles come from names`() {
        // 目录枚举顺序与 hhc 顺序不同——应重排为 hhc 顺序。
        val f = TestChmBuilder()
            .file("/zzz_last.htm", "<html><body><p>最后</p></body></html>")
            .file("/body.htm", "<html><body><p>正文内容</p></body></html>")
            .file("/intro.htm", "<html><body><p>介绍内容</p></body></html>")
            .file("/toc.hhc", tocHhc)
            .build(dir)

        val result = ChmDocument.fromFile(f)
        // zzz_last.htm 不在 .hhc 里、也没有 <title> → 回退文件名。
        assertEquals(listOf("简介", "正文", "zzz_last"), result.chapters.map { it.title })
        // body.htm 被目录引用两次（正文 + 细节章节锚点）→ 一章，目录两条。
        assertEquals(3, result.chapters.size)
        assertEquals(listOf("简介", "正文", "细节章节"), result.toc.map { it.title })
        assertEquals(listOf(1, 1, 2), result.toc.map { it.level })
        assertEquals(listOf(0, 1, 1), result.toc.map { it.chapterIndex })
        assertEquals("简介", result.title)
        // 块确实扁平化了。
        assertTrue(result.chapters.all { it.blocks.isNotEmpty() })
        assertTrue(
            result.chapters[0].blocks.any { it.text.contains("介绍内容") },
            "intro blocks: ${result.chapters[0].blocks.map { it.text }}",
        )
    }

    @Test
    fun `missing hhc falls back to directory order and topic titles`() {
        val f = TestChmBuilder()
            .file("/b.htm", "<html><head><title>B 标题</title></head><body><p>b</p></body></html>")
            .file("/a.htm", "<html><body><p>a</p></body></html>")
            .build(dir)

        val result = ChmDocument.fromFile(f)
        assertEquals(2, result.chapters.size)
        assertTrue(result.toc.isEmpty())
        assertEquals(listOf("B 标题", "a"), result.chapters.map { it.title })
        assertEquals("B 标题", result.title)
    }

    @Test
    fun `gbk encoded topic decodes by charset detection`() {
        // 检测器需要 ≥ 20 个双字节对才敢判 GBK（MIN_LEGACY_PAIRS），夹具
        // 用足够长的中文正文；"结构 ASCII + GBK 中文" 与真实中文 CHM 相同。
        val paragraph = "这一章讲述中文帮助文档的编码探测与正文提取的实现细节。" +
            "检测器会在双字节序列足够多时给出可靠的判定结果，从而正确解码。"
        val gbkHtml = "<html><body><p>$paragraph</p><p>$paragraph</p></body></html>"
        val f = TestChmBuilder()
            .file("/gbk.htm", gbkHtml.toByteArray(java.nio.charset.Charset.forName("GBK")))
            .build(dir)

        val result = ChmDocument.fromFile(f)
        assertTrue(
            result.chapters[0].blocks.any { it.text.contains("编码探测") },
            "blocks: ${result.chapters[0].blocks.map { it.text }}",
        )
    }

    @Test
    fun `internal control entries are not chapters`() {
        val f = TestChmBuilder()
            .file("/::DataSpace/fake.htm", "not a chapter")
            .file("/#SYSTEM", "control")
            .file("/real.htm", "<html><body><p>real</p></body></html>")
            .build(dir)

        val result = ChmDocument.fromFile(f)
        assertEquals(listOf("real"), result.chapters.map { it.title })
    }

    @Test
    fun `empty archive yields no chapters`() {
        val f = TestChmBuilder().build(dir)
        val result = ChmDocument.fromFile(f)
        assertTrue(result.chapters.isEmpty())
    }
}
