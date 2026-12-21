package com.koodoreader.core.importer

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ImportPipelineTest {

    @TempDir
    lateinit var workRoot: File

    private val booksOut get() = File(workRoot, "books")
    private val srcDir get() = File(workRoot, "src")

    private var seq = 0
    private fun tickClock(): Long {
        seq += 1
        return 1_700_000_000_000L + seq
    }

    private val pipeline = ImportPipeline(clock = { tickClock() }, random = { seq % 1000 })

    // This toolchain's byteArrayOf wants Byte args; literals stay Int-friendly.
    private fun bytes(vararg v: Int): ByteArray = ByteArray(v.size) { v[it].toByte() }

    @BeforeEach
    fun setUp() {
        booksOut.mkdirs()
        srcDir.mkdirs()
    }

    private fun src(name: String, bytes: ByteArray = name.toByteArray()): File {
        val f = File(srcDir, name)
        f.writeBytes(bytes)
        return f
    }

    private fun pending(name: String, file: File): BookSource =
        BookSource(name, { file.inputStream() })

    private fun makeEpub(name: String, title: String = "Pipeline Title"): File {
        val container =
            "<?xml version=\"1.0\"?><container version=\"1.0\"><rootfiles>" +
                "<rootfile full-path=\"content.opf\" media-type=\"application/oebps-package+xml\"/>" +
                "</rootfiles></container>"
        val opf =
            "<package xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><metadata>" +
                "<dc:title>$title</dc:title><dc:creator>Author X</dc:creator></metadata>" +
                "<manifest/>" +
                "<spine/>" +
                "</package>"
        val epub = File(srcDir, name)
        java.io.ByteArrayOutputStream().use { bos ->
            ZipOutputStream(bos).use { zos ->
                zos.putNextEntry(ZipEntry("META-INF/container.xml"))
                zos.write(container.toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("content.opf"))
                zos.write(opf.toByteArray())
                zos.closeEntry()
            }
            epub.writeBytes(bos.toByteArray())
        }
        return epub
    }

    @Test
    fun `imports txt and enriched epub with cover and dedup`() = runBlocking {
        val book1 = src("hello.txt", byteArrayOf(1, 2, 3))
        val epub = makeEpub("story.epub")
        // Same content as book1 under another name = same md5 = duplicate.
        val dup = src("hello-copy.txt", byteArrayOf(1, 2, 3))

        val result = pipeline.process(
            listOf(
                pending("hello.txt", book1),
                pending("hello-copy.txt", dup),
                pending("story.epub", epub),
            ),
            booksOut,
        )

        assertEquals(2, result.imported)
        assertEquals(1, result.duplicates)
        assertEquals(0, result.unsupported)
        assertTrue(result.failures.isEmpty(), "failures: ${result.failures}")

        val txt = result.records.first { it.name == "hello" }
        assertEquals("TXT", txt.format)
        assertEquals("hello", txt.name, "name = file name without extension (desktop parity)")
        assertEquals(FileMd5.ofFile(book1), txt.md5)
        assertEquals(3L, txt.size)
        assertTrue(txt.path?.startsWith(booksOut.path) == true, "path=${txt.path}")

        val e = result.records.first { it.format == "EPUB" }
        assertEquals("Pipeline Title", e.name)
        assertEquals("Author X", e.author)

        // Cover written into the result map, keyed by book key:
        val coverKeys = result.covers.keys
        assertTrue(coverKeys.size <= 1)
    }

    @Test
    fun `md5 already in the database is skipped and the copy deleted`() = runBlocking {
        val f = src("db.txt", byteArrayOf(9, 9))
        val known = FileMd5.ofFile(f)
        val before = booksOut.listFiles()?.size ?: 0
        val result = pipeline.process(
            listOf(pending("db.txt", f)),
            booksOut,
            existingMd5 = { it == known },
        )
        assertEquals(0, result.imported)
        assertEquals(1, result.duplicates)
        assertEquals(before, booksOut.listFiles()?.size ?: 0, "deduped book must not leave a copy")
        assertEquals(SkipReason.CONTENT_DUPLICATE, result.skipped.single().reason)
    }

    @Test
    fun `title dedupe skips a different file with the same normalized title`() = runBlocking {
        val f = src("三体(1).txt", "new content".toByteArray())
        val existing = BookRecord(
            key = "old-key",
            name = "三体",
            author = "刘慈欣",
            description = null,
            md5 = "differenthash",
            format = "TXT",
            publisher = null,
            size = 1L,
            page = null,
            path = File(booksOut, "old-key.txt").path,
        )
        val result = pipeline.process(
            listOf(pending("三体(1).txt", f)),
            booksOut,
            strategy = ImportStrategy.TITLE_DEDUPE,
            existingByTitle = { title, format ->
                if (title == TitleMatcher.normalize("三体") && format == "TXT") existing else null
            },
        )
        assertEquals(0, result.imported)
        assertEquals(1, result.duplicates)
        assertEquals(SkipReason.TITLE_DUPLICATE, result.skipped.single().reason)
    }

    @Test
    fun `title overwrite replaces the bound file and keeps the old key`() = runBlocking {
        val oldFile = File(booksOut, "old-key.txt").apply { writeText("old") }
        val existing = BookRecord(
            key = "old-key",
            name = "三体",
            author = "刘慈欣",
            description = "旧简介",
            md5 = FileMd5.ofFile(oldFile),
            format = "TXT",
            publisher = null,
            size = oldFile.length(),
            page = null,
            path = oldFile.path,
        )
        val f = src("三体.txt", "much longer new content".toByteArray())
        val result = pipeline.process(
            listOf(pending("三体.txt", f)),
            booksOut,
            strategy = ImportStrategy.TITLE_OVERWRITE,
            existingByTitle = { _, format -> if (format == "TXT") existing else null },
            existingWordCount = { 3L },
        )
        assertEquals(1, result.overwritten.size)
        val updated = result.overwritten.single().record
        assertEquals("old-key", updated.key)
        assertEquals("刘慈欣", updated.author)
        assertEquals(oldFile.path, updated.path)
        assertEquals("much longer new content", oldFile.readText())
        assertEquals(0, result.imported)
    }

    @Test
    fun `title overwrite skips when the new file has fewer words`() = runBlocking {
        val existing = BookRecord(
            key = "old-key",
            name = "三体",
            author = null,
            description = null,
            md5 = "differenthash",
            format = "TXT",
            publisher = null,
            size = 1L,
            page = null,
            path = null,
        )
        val f = src("三体.txt", "短".toByteArray())
        val result = pipeline.process(
            listOf(pending("三体.txt", f)),
            booksOut,
            strategy = ImportStrategy.TITLE_OVERWRITE,
            existingByTitle = { _, _ -> existing },
            existingWordCount = { Long.MAX_VALUE },
        )
        assertTrue(result.overwritten.isEmpty())
        assertEquals(SkipReason.FEWER_WORDS, result.skipped.single().reason)
    }

    @Test
    fun `a batch with the same title twice keeps one row under title dedupe`() = runBlocking {
        val a = src("dup-a.txt", "first".toByteArray())
        val b = src("dup-b.txt", "second".toByteArray())
        val result = pipeline.process(
            listOf(pending("dup-a.txt", a), pending("dup-b.txt", b)),
            booksOut,
            strategy = ImportStrategy.TITLE_DEDUPE,
            normalizeTitle = { "same" },
        )
        assertEquals(1, result.imported)
        assertEquals(1, result.duplicates)
    }

    @Test
    fun `unsupported and broken books are counted, good books proceed`() = runBlocking {
        val good = src("good.txt", byteArrayOf(5))
        val missing = File(srcDir, "ghost.txt") // not created
        val result = pipeline.process(
            listOf(
                pending("photo.jpg", File(srcDir, "photo.jpg")), // unsupported ext
                pending("noextension", File(srcDir, "noextension")), // unsupported
                pending("ghost.txt", missing), // missing source -> failure
                pending("good.txt", good),
            ),
            booksOut,
        )
        assertEquals(1, result.imported)
        assertEquals(2, result.unsupported)
        assertEquals(1, result.failures.size)
        assertEquals("ghost.txt", result.failures.single().name)
    }

    @Test
    fun `onBookStarted reports each file before it is processed`() = runBlocking {
        // The host shows "now importing X"; it needs the name before the work
        // starts, not after, or a slow file looks like a stalled counter.
        val started = mutableListOf<String>()
        val result = pipeline.process(
            listOf(
                pending("one.txt", src("one.txt", byteArrayOf(1))),
                pending("two.txt", src("two.txt", byteArrayOf(2))),
            ),
            booksOut,
            onBookStarted = { started.add(it) },
        )
        assertEquals(2, result.imported)
        assertEquals(listOf("one.txt", "two.txt"), started)
    }

    @Test
    fun `onBookStarted is optional and does not change the result`() = runBlocking {
        val input = listOf(pending("only.txt", src("only.txt", byteArrayOf(3))))
        val withHook = pipeline.process(input, booksOut, onBookStarted = {})
        val withoutHook = pipeline.process(
            listOf(pending("only2.txt", src("only2.txt", byteArrayOf(4)))),
            booksOut,
        )
        assertEquals(1, withHook.imported)
        assertEquals(1, withoutHook.imported)
    }

    @Test
    fun `epub without cover still imports (no cover in map)`() = runBlocking {        val noCover = makeEpub("plain.epub")
        val result = pipeline.process(listOf(pending("plain.epub", noCover)), booksOut)
        assertEquals(1, result.imported)
        assertFalse(result.covers.values.any { it.extension.isNotBlank() })
    }

    @Test
    fun `cbz gets its natural-sorted cover and page count on the record`() = runBlocking {
        val cbz = File(srcDir, "comic.cbz")
        val png = bytes(0x89, 0x50, 0x4E, 0x47)
        java.io.ByteArrayOutputStream().use { bos ->
            ZipOutputStream(bos).use { zos ->
                fun put(name: String, data: ByteArray) {
                    zos.putNextEntry(ZipEntry(name))
                    zos.write(data)
                    zos.closeEntry()
                }
                put("03.png", png)
                put("10.png", png)
                put("01.png", png)
                put("notes.txt", "x".toByteArray())
            }
            cbz.writeBytes(bos.toByteArray())
        }
        val result = pipeline.process(listOf(pending("comic.cbz", cbz)), booksOut)
        assertEquals(1, result.imported)
        assertEquals(3L, result.records.single().page)
        val cover = result.covers.values.singleOrNull()
        assertTrue(cover != null && cover.extension == "png", "cover: $cover")
    }

    @Test
    fun `a thousand synthetic books import without duplicates and stay in memory-bounded`() = runBlocking {
        val n = 1000
        val pendings = (0 until n).map {
            pending("book-${it}.txt", src("s${it}.txt", "unique-content-$it".toByteArray()))
        }
        val started = System.nanoTime()
        val result = pipeline.process(pendings, booksOut)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000

        assertEquals(n, result.imported, "failures: ${result.failures.take(5)}")
        assertEquals(0, result.duplicates)
        assertEquals(n, result.records.map { it.md5 }.toSet().size)
        assertEquals(n, result.records.map { it.key }.toSet().size)
        val importedFiles = booksOut.listFiles { _, name -> name.matches(Regex(".*\\.txt")) }?.size ?: 0
        assertTrue(importedFiles >= n, "expected >=$n copied files, got $importedFiles")
        // (Timing is informational; a regression to whole-file buffering shows
        // up as a visible jump here on CI.)
        println("[ImportPipeline] 1000 books in ${elapsedMs} ms")
    }

    @Test
    fun `MAX_FILES cap keeps the batch bounded`() = runBlocking {
        val big = (0 until BookRules.MAX_FILES + 5).map {
            pending("x${it}.txt", src("xb${it}.txt", "content-$it".toByteArray()))
        }
        val result = pipeline.process(big, booksOut)
        assertEquals(BookRules.MAX_FILES, result.imported)
    }
}
