package com.koodoreader.core.importer

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 解析健壮性回归：OPF 注释里的假标记不再被当成资源；容器 XML 按 BOM /
 * prolog 声明的编码解码（gb2312 等旧书不再乱码）。
 */
class EpubParserRobustnessTest {

    @TempDir
    lateinit var dir: File

    private fun put(zip: ZipOutputStream, entry: String, content: String, charset: Charset = Charsets.UTF_8) {
        zip.putNextEntry(ZipEntry(entry))
        zip.write(content.toByteArray(charset))
        zip.closeEntry()
    }

    private fun putBytes(zip: ZipOutputStream, entry: String, bytes: ByteArray) {
        zip.putNextEntry(ZipEntry(entry))
        zip.write(bytes)
        zip.closeEntry()
    }

    @Test
    fun `注释里的假 item 不再成为资源`() {
        val zip = File(dir, "commented.epub")
        ZipOutputStream(zip.outputStream()).use { zos ->
            put(zos, "mimetype", "application/epub+zip")
            put(
                zos, "META-INF/container.xml",
                """<?xml version="1.0"?><container xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                   <rootfiles><rootfile full-path="content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
            )
            put(
                zos, "content.opf",
                """<?xml version="1.0"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="uid">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:title>T</dc:title>
                    <!-- <dc:title>FAKE TITLE</dc:title> -->
                    <dc:identifier id="uid">u1</dc:identifier>
                  </metadata>
                  <manifest>
                    <item id="ch1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
                    <!-- <item id="fake" href="fake.png" media-type="image/png"/> -->
                  </manifest>
                  <spine><itemref idref="ch1"/></spine>
                </package>""",
            )
            put(zos, "ch1.xhtml", "<html><body><p>one</p></body></html>")
        }

        val result = EpubBookParser.parse(zip)
        assertTrue(result is ParseResult.Success)
        val book = (result as ParseResult.Success).book
        assertEquals("T", book.metadata.name)
        assertFalse(book.resources.containsKey("fake.png"), "commented-out item must not be a resource")
    }

    @Test
    fun `gb2312 声明的章节按声明编码解码`() {
        val prolog = "<?xml version=\"1.0\" encoding=\"gb2312\"?>"
        val zip = File(dir, "gb2312.epub")
        ZipOutputStream(zip.outputStream()).use { zos ->
            put(zos, "mimetype", "application/epub+zip")
            put(
                zos, "META-INF/container.xml",
                """<?xml version="1.0"?><container xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                   <rootfiles><rootfile full-path="content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
            )
            put(
                zos, "content.opf",
                """<?xml version="1.0"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="uid">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:title>中文书名</dc:title><dc:identifier id="uid">u1</dc:identifier>
                  </metadata>
                  <manifest>
                    <item id="ch1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine><itemref idref="ch1"/></spine>
                </package>""",
            )
            putBytes(
                zos, "ch1.xhtml",
                (prolog + "<html><body><p>第一章 正文</p></body></html>").toByteArray(charset("GB2312")),
            )
        }

        EpubSpine.open(zip).use { spine ->
            val chapter = spine.readChapter(0).orEmpty()
            assertTrue(chapter.contains("第一章 正文"), "gb2312 chapter must decode via its prolog, got: $chapter")
        }
    }
}
