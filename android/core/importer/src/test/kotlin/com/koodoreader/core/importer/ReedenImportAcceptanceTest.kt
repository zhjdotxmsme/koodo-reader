package com.koodoreader.core.importer

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * The acceptance cases from `docs/Reeden对齐验收执行清单.xlsx`, module
 * "导入与格式" (D-IMP-01 … D-IMP-06).
 *
 * Each test names the case it covers, so a failure points at a row of the
 * checklist rather than at a method.
 */
class ReedenImportAcceptanceTest {

    @TempDir
    lateinit var workRoot: File

    private val booksOut get() = File(workRoot, "books")
    private val srcDir get() = File(workRoot, "src")

    private var seq = 0
    private fun tick(): Long {
        seq += 1
        return 1_700_000_000_000L + seq
    }

    private val pipeline = ImportPipeline(clock = { tick() }, random = { seq % 1000 })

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

    private fun src(name: String, bytes: ByteArray): File {
        srcDir.mkdirs()
        return File(srcDir, name).also { it.writeBytes(bytes) }
    }

    /** A minimal but valid EPUB: container → OPF with metadata + one chapter. */
    private fun epubBytes(
        title: String = "标准书名",
        creator: String = "作者甲",
        withCover: Boolean = false,
    ): ByteArray {
        val container =
            "<?xml version=\"1.0\"?><container version=\"1.0\"><rootfiles>" +
                "<rootfile full-path=\"content.opf\" media-type=\"application/oebps-package+xml\"/>" +
                "</rootfiles></container>"
        val opf =
            "<package xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><metadata>" +
                "<dc:title>$title</dc:title><dc:creator>$creator</dc:creator>" +
                "<dc:publisher>出版社</dc:publisher>" +
                "<dc:description>简介</dc:description>" +
                "</metadata><manifest>" +
                (if (withCover) "<item id=\"cover\" href=\"images/cover.jpg\" media-type=\"image/jpeg\"/>" else "") +
                "<item id=\"c1\" href=\"ch1.xhtml\" media-type=\"application/xhtml+xml\"/>" +
                "</manifest><spine><itemref idref=\"c1\"/></spine></package>"
        return zipOf(
            mapOf(
                "META-INF/container.xml" to container.toByteArray(),
                "content.opf" to opf.toByteArray(),
                "ch1.xhtml" to "<html><body><p>夜色渐深，他推开门。</p></body></html>".toByteArray(),
            ) + if (withCover) mapOf("images/cover.jpg" to byteArrayOf(1, 2, 3)) else emptyMap(),
        )
    }

    // ---- D-IMP-01 本机导入 ----------------------------------------------
    // 判定：书名/作者/封面提取结果与 Reeden 一致（测试书集：标准/含图/FXL漫画/
    // GBK-TXT/UTF8-TXT/PDF）

    @Test
    fun `D-IMP-01 epub metadata is extracted`() = runBlocking {
        val book = src("standard.epub", epubBytes(title = "标准书名", creator = "作者甲"))
        val result = pipeline.process(listOf(BookSource("standard.epub", { book.inputStream() })), booksOut)

        assertEquals(1, result.imported)
        val record = result.records.single()
        assertEquals("标准书名", record.name)
        assertEquals("作者甲", record.author)
        assertEquals("EPUB", record.format)
    }

    @Test
    fun `D-IMP-01 epub cover is extracted`() = runBlocking {
        val book = src("withcover.epub", epubBytes(withCover = true))
        val result = pipeline.process(listOf(BookSource("withcover.epub", { book.inputStream() })), booksOut)

        assertEquals(1, result.imported)
        // The cover bytes are handed to the host, which writes them into its
        // cover/ directory.
        assertNotNull(result.covers.values.firstOrNull())
    }

    @Test
    fun `D-IMP-01 a text book falls back to the file name`() = runBlocking {
        val book = src("gbk-notes.txt", "第一章".toByteArray(charset("GBK")))
        val result = pipeline.process(listOf(BookSource("gbk-notes.txt", { book.inputStream() })), booksOut)

        assertEquals(1, result.imported)
        // TXT has no metadata: the name is the title, and no author is guessed.
        assertEquals("gbk-notes", result.records.single().name)
        assertNull(result.records.single().author)
    }

    @Test
    fun `D-IMP-01 the imported file lives in private storage`() = runBlocking {
        val book = src("stored.epub", epubBytes())
        val result = pipeline.process(listOf(BookSource("stored.epub", { book.inputStream() })), booksOut)

        val path = result.records.single().path
        assertNotNull(path)
        val stored = path!!
        // Not a content:// URI: the bytes were copied, so a revoked SAF grant
        // cannot break the book later.
        assertTrue(stored.startsWith(booksOut.absolutePath), "path=$stored")
        assertTrue(File(stored).isFile)
    }

    @Test
    fun `D-IMP-01 the measured size feeds the progress estimate`() = runBlocking {
        val book = src("measured.epub", epubBytes())
        val result = pipeline.process(listOf(BookSource("measured.epub", { book.inputStream() })), booksOut)

        val key = result.records.single().key
        val stats = result.stats[key]
        assertNotNull(stats, "the import must record the measured stats")
        assertTrue(stats!!.totalChars > 0, "chars=${stats.totalChars}")
        assertEquals(1, stats.totalChapters)
    }

    // ---- D-IMP-02 编码探测 ----------------------------------------------
    // 判定：GBK 与 UTF-8 两边均正常显示，无乱码

    @Test
    fun `D-IMP-02 a gbk text book is imported`() = runBlocking {
        val text = ("第一章 起点\n" +
            "他推开门，夜色渐深，屋内的灯火摇曳不定，像是随时会熄灭。\n").repeat(40)
        val book = src("gbk.txt", text.toByteArray(charset("GBK")))
        val result = pipeline.process(listOf(BookSource("gbk.txt", { book.inputStream() })), booksOut)

        assertEquals(1, result.imported)
        assertEquals(0, result.failures.size)
    }

    @Test
    fun `D-IMP-02 a utf8 text book is imported`() = runBlocking {
        val text = ("第一章 起点\n" +
            "他推开门，夜色渐深，屋内的灯火摇曳不定，像是随时会熄灭。\n").repeat(40)
        val book = src("utf8.txt", text.toByteArray(Charsets.UTF_8))
        val result = pipeline.process(listOf(BookSource("utf8.txt", { book.inputStream() })), booksOut)

        assertEquals(1, result.imported)
        assertEquals(0, result.failures.size)
    }

    @Test
    fun `D-IMP-02 a short gbk book is imported, not refused`() = runBlocking {
        // The detector needs 20 double-byte pairs to call GBK; below that it
        // falls back to UTF-8 like the desktop does. The book must still be
        // imported — refusing it would lose a readable book.
        val book = src("short.txt", "第一章 起点\n他推开门。\n".toByteArray(charset("GBK")))
        val result = pipeline.process(listOf(BookSource("short.txt", { book.inputStream() })), booksOut)

        assertEquals(1, result.imported)
        assertEquals(0, result.failures.size)
    }

    // ---- D-IMP-03 漫画自然排序 ------------------------------------------
    // 判定：1.jpg~12.jpg 的 CBZ，页序为自然排序（2 在 10 前）

    @Test
    fun `D-IMP-03 comic pages are counted in natural order`() {
        val entries = (1..12).associate { index ->
            "page-$index.jpg" to byteArrayOf(index.toByte())
        }
        val comic = src("comic.cbz", zipOf(entries))
        val extracted = ComicCover.extract(comic)
        assertNotNull(extracted)
        assertEquals(12, extracted!!.pageCount)
    }

    @Test
    fun `D-IMP-03 the natural order puts 2 before 10`() {
        val names = listOf("1.jpg", "2.jpg", "10.jpg", "11.jpg", "12.jpg")
        val sorted = names.sortedWith(ComicCover.naturalComparator())
        assertEquals(listOf("1.jpg", "2.jpg", "10.jpg", "11.jpg", "12.jpg"), sorted)
    }

    @Test
    fun `D-IMP-03 the comic page count reaches the library`() = runBlocking {
        val entries = (1..12).associate { index ->
            "page-$index.jpg" to byteArrayOf(index.toByte())
        }
        val comic = src("comic.cbz", zipOf(entries))
        val result = pipeline.process(listOf(BookSource("comic.cbz", { comic.inputStream() })), booksOut)

        assertEquals(1, result.imported)
        val record = result.records.single()
        assertEquals(12L, record.page)
        val stats = result.stats[record.key]
        assertNotNull(stats)
        assertEquals(12, stats!!.totalChapters)
    }

    // ---- D-IMP-04 损坏文件容错 ------------------------------------------
    // 判定：不崩溃，展示具体失败原因枚举

    @Test
    fun `D-IMP-04 a truncated epub is refused with a typed reason`() = runBlocking {
        val full = epubBytes()
        val truncated = full.copyOf(full.size / 2)
        val book = src("truncated.epub", truncated)

        val result = pipeline.process(listOf(BookSource("truncated.epub", { book.inputStream() })), booksOut)

        assertEquals(0, result.imported)
        val failure = result.failures.single()
        assertEquals(ImportError.FILE_CORRUPTED, failure.error)
    }

    @Test
    fun `D-IMP-04 the refused book leaves no file behind`() = runBlocking {
        val full = epubBytes()
        val book = src("truncated2.epub", full.copyOf(full.size / 2))

        pipeline.process(listOf(BookSource("truncated2.epub", { book.inputStream() })), booksOut)

        // The partial copy is removed, so the books directory holds no orphans.
        val leftovers = booksOut.listFiles()?.filter { it.name.endsWith(".epub") } ?: emptyList()
        assertTrue(leftovers.isEmpty(), "orphans=${leftovers.map { it.name }}")
    }

    @Test
    fun `D-IMP-04 an unknown binary is refused with a typed reason`() = runBlocking {
        val book = src("garbage.bin", byteArrayOf(1, 2, 3, 4, 5))
        val result = pipeline.process(listOf(BookSource("garbage.bin", { book.inputStream() })), booksOut)

        assertEquals(0, result.imported)
        // Either "not a book we know" or "unsupported" — both are typed, and
        // neither is a bare "import failed".
        assertTrue(result.unsupported + result.failures.size > 0)
    }

    // ---- D-IMP-05 / D-IMP-06 入口 -----------------------------------------
    // 判定：WiFi 上传与系统分享都「走本机管线成功入库」

    @Test
    fun `D-IMP-05 an uploaded file is imported by the same pipeline`() = runBlocking {
        // The Wi-Fi server writes the bytes to a staging file; the importer
        // then treats it exactly like a picked file.
        val staged = src("upload-42.epub", epubBytes(title = "WiFi 书"))
        val importer = PipelineBookImporter(pipeline = pipeline)
        val result = importer.import(
            ImportRequest(
                uri = staged.absolutePath,
                displayName = "upload-42.epub",
                source = ImportSource.WIFI_UPLOAD,
                size = staged.length(),
                mime = null,
                openStream = { staged.inputStream() },
            ),
            booksOut,
        )

        assertTrue(result is ImportResult.Success, "result=$result")
        assertEquals("WiFi 书", (result as ImportResult.Success).book.title)
    }

    @Test
    fun `D-IMP-06 a shared file is imported by the same pipeline`() = runBlocking {
        // The share sheet hands over a content:// URI; the opener copies it
        // and imports it through the same pipeline.
        val shared = src("shared.epub", epubBytes(title = "分享书"))
        val importer = PipelineBookImporter(pipeline = pipeline)
        val result = importer.import(
            ImportRequest(
                uri = "content://com.android.providers/x/shared.epub",
                displayName = "shared.epub",
                source = ImportSource.EXTERNAL_INTENT,
                size = shared.length(),
                mime = "application/epub+zip",
                openStream = { shared.inputStream() },
            ),
            booksOut,
        )

        assertTrue(result is ImportResult.Success, "result=$result")
        assertEquals("分享书", (result as ImportResult.Success).book.title)
    }

    @Test
    fun `D-IMP-06 the imported file is a private copy, not the shared uri`() = runBlocking {
        val shared = src("shared2.epub", epubBytes())
        val importer = PipelineBookImporter(pipeline = pipeline)
        val result = importer.import(
            ImportRequest(
                uri = "content://com.android.providers/x/shared2.epub",
                displayName = "shared2.epub",
                source = ImportSource.EXTERNAL_INTENT,
                size = shared.length(),
                mime = "application/epub+zip",
                openStream = { shared.inputStream() },
            ),
            booksOut,
        )

        val book = (result as ImportResult.Success).book
        assertTrue(book.filePath.startsWith(booksOut.absolutePath), "path=${book.filePath}")
        assertTrue(!book.filePath.startsWith("content://"))
    }
}
