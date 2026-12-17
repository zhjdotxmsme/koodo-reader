package com.koodoreader.core.importer

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * The P0-2 acceptance cases: every format yields a directory and a body.
 *
 * The cases mirror the "导入与格式" module of
 * `docs/Reeden对齐验收执行清单.xlsx`, whose judgement for this card is
 * "各格式均能出目录与正文".
 */
class BookParserAcceptanceTest {

    @TempDir
    lateinit var workRoot: File

    private fun src(name: String, bytes: ByteArray): File {
        val dir = File(workRoot, "src").apply { mkdirs() }
        return File(dir, name).also { it.writeBytes(bytes) }
    }

    private fun zipOf(entries: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            for ((name, content) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content)
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** A valid EPUB: container → OPF (metadata, manifest, spine) → chapter + NCX. */
    private fun epubBytes(withToc: Boolean = true): ByteArray {
        val container =
            "<?xml version=\"1.0\"?><container version=\"1.0\"><rootfiles>" +
                "<rootfile full-path=\"content.opf\" media-type=\"application/oebps-package+xml\"/>" +
                "</rootfiles></container>"
        val opf =
            "<package xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><metadata>" +
                "<dc:title>测试书名</dc:title><dc:creator>测试作者</dc:creator>" +
                "</metadata><manifest>" +
                "<item id=\"c1\" href=\"ch1.xhtml\" media-type=\"application/xhtml+xml\"/>" +
                "<item id=\"c2\" href=\"ch2.xhtml\" media-type=\"application/xhtml+xml\"/>" +
                (if (withToc) "<item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>" else "") +
                "</manifest><spine>" +
                "<itemref idref=\"c1\"/><itemref idref=\"c2\"/>" +
                "</spine></package>"
        val ncx =
            "<?xml version=\"1.0\"?><ncx><navMap>" +
                "<navPoint id=\"n1\"><navLabel><text>第一章</text></navLabel>" +
                "<content src=\"ch1.xhtml\"/></navPoint>" +
                "<navPoint id=\"n2\"><navLabel><text>第二章</text></navLabel>" +
                "<content src=\"ch2.xhtml\"/></navPoint>" +
                "</navMap></ncx>"
        return zipOf(
            mapOf(
                "META-INF/container.xml" to container.toByteArray(),
                "content.opf" to opf.toByteArray(),
                "ch1.xhtml" to "<html><body><p>第一章正文</p></body></html>".toByteArray(),
                "ch2.xhtml" to "<html><body><p>第二章正文</p></body></html>".toByteArray(),
            ) + if (withToc) mapOf("toc.ncx" to ncx.toByteArray()) else emptyMap(),
        )
    }

    // ---- EPUB ----------------------------------------------------------

    @Test
    fun `an epub yields its metadata, spine and directory`() {
        val file = src("book.epub", epubBytes())
        val result = BookParsers.parse(file, BookFormat.EPUB)

        assertTrue(result is ParseResult.Success, "result=$result")
        val book = (result as ParseResult.Success).book
        assertEquals("测试书名", book.metadata.name)
        assertEquals("测试作者", book.metadata.author)
        // The spine is the reading order: two chapters.
        assertEquals(2, book.spine.size)
        assertTrue(book.spine[0].endsWith("ch1.xhtml"))
        // The directory is the book's own TOC.
        assertEquals(2, book.toc.size)
        assertEquals("第一章", book.toc[0].title)
        assertEquals("第二章", book.toc[1].title)
    }

    @Test
    fun `an epub without a toc still has a spine to fall back on`() {
        val file = src("notoc.epub", epubBytes(withToc = false))
        val result = BookParsers.parse(file, BookFormat.EPUB)

        assertTrue(result is ParseResult.Success)
        val book = (result as ParseResult.Success).book
        assertEquals(2, book.spine.size)
        // The directory falls back to the spine, so it is never empty.
        assertTrue(book.directory.isNotEmpty())
        assertEquals(2, book.directory.size)
    }

    @Test
    fun `an epub manifest becomes typed resources`() {
        val file = src("res.epub", epubBytes())
        val result = BookParsers.parse(file, BookFormat.EPUB)

        val book = (result as ParseResult.Success).book
        assertEquals(ResourceKind.DOCUMENT, book.resources["ch1.xhtml"])
    }

    // ---- TXT ------------------------------------------------------------

    @Test
    fun `a gbk text book yields a directory of its headings`() {
        val text = buildString {
            append("第一章 起点\n")
            append("他推开门，夜色渐深。\n".repeat(30))
            append("第二章 继续\n")
            append("风停了。\n".repeat(30))
        }
        val file = src("gbk.txt", text.toByteArray(charset("GBK")))
        val result = BookParsers.parse(file, BookFormat.TXT)

        assertTrue(result is ParseResult.Success, "result=$result")
        val book = (result as ParseResult.Success).book
        assertEquals(2, book.toc.size)
        assertTrue(book.toc[0].title.contains("第一章"), "title=${book.toc[0].title}")
        assertTrue(book.toc[0].startOffset >= 0)
        assertTrue(book.toc[0].startOffset < book.toc[1].startOffset)
    }

    @Test
    fun `a utf8 text book yields the same directory`() {
        val text = buildString {
            append("第一章 起点\n")
            append("他推开门，夜色渐深。\n".repeat(30))
            append("第二章 继续\n")
            append("风停了。\n".repeat(30))
        }
        val file = src("utf8.txt", text.toByteArray(Charsets.UTF_8))
        val result = BookParsers.parse(file, BookFormat.TXT)

        assertTrue(result is ParseResult.Success)
        val book = (result as ParseResult.Success).book
        assertEquals(2, book.toc.size)
    }

    @Test
    fun `a text book without headings is still one chapter`() {
        val file = src("plain.txt", "只有正文，没有任何标题。".repeat(50).toByteArray())
        val result = BookParsers.parse(file, BookFormat.TXT)

        assertTrue(result is ParseResult.Success)
        val book = (result as ParseResult.Success).book
        assertEquals(1, book.toc.size)
    }

    @Test
    fun `a markdown book yields a directory of its headings`() {
        val md = buildString {
            append("# 标题一\n")
            append("正文\n".repeat(30))
            append("## 标题二\n")
            append("正文\n".repeat(30))
        }
        val file = src("doc.md", md.toByteArray(Charsets.UTF_8))
        val result = BookParsers.parse(file, BookFormat.MD)

        assertTrue(result is ParseResult.Success)
        val book = (result as ParseResult.Success).book
        assertEquals(2, book.toc.size)
    }

    // ---- MOBI ----------------------------------------------------------

    @Test
    fun `a mobi yields a directory of its anchors`() {
        // The body carries the book's own directory: a `toc` anchor before
        // each heading.
        val html = """
            <html><body>
            <mbp:toc><a id="ch1"></a></mbp:toc><h1>第一章 起点</h1><p>正文</p>
            <mbp:toc><a id="ch2"></a></mbp:toc><h1>第二章 继续</h1><p>正文</p>
            </body></html>
        """.trimIndent()
        // The TOC parser is exercised directly in MobiTocTest; here the point
        // is that the engine exposes it.
        val toc = com.koodoreader.engine.mobi.MobiToc.parse(html, byteToChar = { it })
        assertEquals(2, toc.size)
        assertEquals("第一章 起点", toc[0].title)
        assertTrue(toc[0].startOffset < toc[1].startOffset)
    }

    // ---- Comics --------------------------------------------------------

    @Test
    fun `a comic yields one directory entry per page in natural order`() {
        val entries = (1..12).associate { index -> "page-$index.jpg" to byteArrayOf(index.toByte()) }
        val file = src("comic.cbz", zipOf(entries))
        val result = BookParsers.parse(file, BookFormat.CBZ)

        assertTrue(result is ParseResult.Success, "result=$result")
        val book = (result as ParseResult.Success).book
        assertEquals(12, book.toc.size)
        // The natural order puts 2 before 10.
        val titles = book.toc.map { it.title }
        assertTrue(
            titles.indexOf("page-2.jpg") < titles.indexOf("page-10.jpg"),
            "titles=$titles",
        )
        // The pages are numbered as well as named.
        assertEquals(0, book.toc[0].page)
        assertEquals(11, book.toc[11].page)
    }

    @Test
    fun `a comic's pages are typed as images`() {
        val file = src("one.cbz", zipOf(mapOf("a.jpg" to byteArrayOf(1))))
        val result = BookParsers.parse(file, BookFormat.CBZ)

        val book = (result as ParseResult.Success).book
        assertEquals(ResourceKind.IMAGE, book.resources["a.jpg"])
    }

    // ---- Formats this build cannot read ---------------------------------

    @Test
    fun `a cbr is refused as unsupported, not as corrupted`() {
        val file = src("comic.cbr", byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x00))
        val result = BookParsers.parse(file, BookFormat.CBR)

        assertTrue(result is ParseResult.Failure)
        assertEquals(ParseError.FORMAT_NOT_SUPPORTED, (result as ParseResult.Failure).reason)
    }

    @Test
    fun `a chm with only the magic is corrupted, not unsupported`() {
        // CHM became readable with the P0-2 补强 card (:engine:chm): the
        // parser exists now, so a truncated ITSF header is a corruption
        // verdict, not "format not supported".
        val file = src("help.chm", "ITSF".toByteArray())
        val result = BookParsers.parse(file, BookFormat.CHM)

        assertTrue(result is ParseResult.Failure)
        assertEquals(ParseError.CORRUPTED, (result as ParseResult.Failure).reason)
    }

    @Test
    fun `the registry has no parser for cbr only`() {
        assertEquals(null, BookParsers.parserFor(BookFormat.CBR))
        assertNotNull(BookParsers.parserFor(BookFormat.CHM))
        assertNotNull(BookParsers.parserFor(BookFormat.EPUB))
        assertNotNull(BookParsers.parserFor(BookFormat.TXT))
    }

    // ---- HTML ----------------------------------------------------------

    @Test
    fun `an html book yields a directory of its headings`() {
        val html = """
            <html><head><title>网页书</title></head><body>
            <h1>标题一</h1><p>正文</p>
            <h1>标题二</h1><p>正文</p>
            </body></html>
        """.trimIndent()
        val file = src("page.html", html.toByteArray(Charsets.UTF_8))
        val result = BookParsers.parse(file, BookFormat.HTML)

        assertTrue(result is ParseResult.Success, "result=$result")
        val book = (result as ParseResult.Success).book
        assertTrue(book.toc.isNotEmpty(), "toc=${book.toc}")
        assertEquals("网页书", book.metadata.name)
    }

    // ---- PDF -----------------------------------------------------------

    @Test
    fun `a pdf takes its outline from the host`() {
        val file = src("doc.pdf", "%PDF-1.7\n".toByteArray())
        val parser = PdfBookParser(
            metadataReader = { BookMetadata("PDF 书名", "PDF 作者", null, null) },
            outlineReader = {
                listOf(
                    PdfBookParser.OutlineEntry("第一节", 1, 0),
                    PdfBookParser.OutlineEntry("第二节", 3, 0),
                    PdfBookParser.OutlineEntry("小节", 4, 1),
                )
            },
            pageCountReader = { 10 },
        )
        val result = BookParsers.parse(file, BookFormat.PDF, parser)

        assertTrue(result is ParseResult.Success, "result=$result")
        val book = (result as ParseResult.Success).book
        assertEquals("PDF 书名", book.metadata.name)
        assertEquals(3, book.toc.size)
        assertEquals("第一节", book.toc[0].title)
        // The PDF outline is 1-based; the entry's page is 0-based.
        assertEquals(0, book.toc[0].page)
        assertEquals(2, book.toc[1].page)
        // The nesting is kept.
        assertEquals(1, book.toc[0].level)
        assertEquals(2, book.toc[2].level)
    }

    @Test
    fun `a pdf without an outline falls back to its page count`() {
        val file = src("flat.pdf", "%PDF-1.7\n".toByteArray())
        val parser = PdfBookParser(pageCountReader = { 42 })
        val result = BookParsers.parse(file, BookFormat.PDF, parser)

        val book = (result as ParseResult.Success).book
        assertEquals(42, book.chapterCount)
        assertEquals(42, book.spine.size)
    }

    // ---- Corruption ----------------------------------------------------

    @Test
    fun `a corrupt archive is refused as corrupted`() {
        val file = src("broken.epub", byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00, 0x01))
        val result = BookParsers.parse(file, BookFormat.EPUB)

        assertTrue(result is ParseResult.Failure)
        assertEquals(ParseError.CORRUPTED, (result as ParseResult.Failure).reason)
    }

    @Test
    fun `an empty file is refused as empty`() {
        val file = src("empty.txt", ByteArray(0))
        val result = BookParsers.parse(file, BookFormat.TXT)

        assertTrue(result is ParseResult.Failure)
        assertEquals(ParseError.EMPTY, (result as ParseResult.Failure).reason)
    }
}
