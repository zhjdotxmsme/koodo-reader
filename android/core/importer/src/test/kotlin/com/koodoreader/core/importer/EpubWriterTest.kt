package com.koodoreader.core.importer

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * The D-EDIT-03 acceptance, at JVM level: the written EPUB re-opens through
 * the SAME machinery the reader uses ([EpubSpine] → container → OPF → spine)
 * and the chapter text survives the round trip.
 */
class EpubWriterTest {

    @TempDir
    lateinit var dir: File

    private val chapters = listOf(
        EpubWriter.Chapter("第一章 起点", "第一段正文。\n第二段正文。"),
        EpubWriter.Chapter("第二章 转折", "转折段。"),
    )

    private fun write(): File {
        val out = File(dir, "edited.epub")
        EpubWriter.write(out, title = "测试书名", author = "测试作者", chapters = chapters)
        return out
    }

    @Test
    fun `mimetype is the first entry and stored uncompressed`() {
        ZipFile(write()).use { zip ->
            val entries = zip.entries().toList()
            assertEquals("mimetype", entries[0].name)
            assertEquals(ZipEntry.STORED, entries[0].method)
            assertEquals("application/epub+zip", zip.getInputStream(entries[0]).use {
                it.readBytes().toString(Charsets.US_ASCII)
            })
        }
    }

    @Test
    fun `container points at the opf`() {
        ZipFile(write()).use { zip ->
            val container = zip.getInputStream(zip.getEntry("META-INF/container.xml"))
                .use { it.readBytes().toString(Charsets.UTF_8) }
            assertTrue(container.contains("OEBPS/content.opf"))
        }
    }

    @Test
    fun `epub spine reopens the written file with the full chapter list`() {
        val spine = EpubSpine.open(write())
        spine.use {
            assertEquals(chapters.size, it.chapters.size)
            it.chapters.forEachIndexed { index, chapter ->
                val html = it.readChapter(index).orEmpty()
                assertTrue(html.contains(chapters[index].title), "chapter title in ${chapter.href}")
                assertTrue(html.contains(chapters[index].body.split('\n').first()))
            }
        }
    }

    @Test
    fun `import pipeline accepts the written epub and keeps the chapters`() {
        val file = write()
        val booksOut = File(dir, "books").apply { mkdirs() }
        val pipeline = ImportPipeline()
        var outcome: ImportOutcome? = null
        kotlinx.coroutines.test.runTest {
            outcome = pipeline.importBook(
                BookSource(name = file.name, openStream = { file.inputStream() }, size = file.length()),
                booksOut,
            )
        }
                val record = outcome as? ImportOutcome.Success
        assertTrue(record != null, "written epub must import cleanly")
        // record.path is the stored copy; on Windows it is an absolute path.
        val stored = File(record!!.record.path!!)
        assertTrue(stored.isFile)
        EpubSpine.open(stored).use { spine ->
            assertEquals(2, spine.chapters.size)
        }
    }
}
