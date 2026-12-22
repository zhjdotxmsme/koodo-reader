package com.koodoreader.reader.epubhost

import com.koodoreader.engine.layout.TextMeasurers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Module ① end-to-end: the native session exposes the EPUB's multi-level TOC
 * with CFIs, and each TOC CFI lands on the page that shows the target block.
 */
class EpubBookSessionTocTest {

    @TempDir
    lateinit var dir: File

    private fun epubWithNav(): File {
        val file = File(dir, "toc-session.epub")
        ZipOutputStream(file.outputStream()).use { zos ->
            fun put(entry: String, content: String) {
                zos.putNextEntry(ZipEntry(entry))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            put("mimetype", "application/epub+zip")
            put(
                "META-INF/container.xml",
                """<container><rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles></container>""",
            )
            put(
                "OEBPS/content.opf",
                """<package version="3.0"><manifest>
                   <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                   <item id="c1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
                   <item id="c2" href="ch2.xhtml" media-type="application/xhtml+xml"/>
                   </manifest><spine><itemref idref="c1"/><itemref idref="c2"/></spine></package>""",
            )
            put(
                "OEBPS/nav.xhtml",
                """<html><body><nav epub:type="toc"><ol>
                   <li><a href="ch1.xhtml">Chapter One</a></li>
                   <li><a href="ch2.xhtml#sec2">Chapter Two</a>
                     <ol><li><a href="ch2.xhtml#sec3">Section 2.1</a></li></ol>
                   </li>
                   </ol></nav></body></html>""",
            )
            put("OEBPS/ch1.xhtml", "<html><body><p>One.</p></body></html>")
            put(
                "OEBPS/ch2.xhtml",
                """<html><body>${"<p>Filler paragraph that takes room on the page.</p>".repeat(12)}<h2 id="sec2">Two</h2><p id="sec3">Deep.</p></body></html>""",
            )
        }
        return file
    }

    @Test
    fun `toc items carry levels and resolve to pages`() {
        val file = epubWithNav()
        EpubBookSession.open(
            file,
            viewportWidthPx = 400f,
            viewportHeightPx = 700f,
            measurer = TextMeasurers.mono(),
        ).use { session ->
            val flat = session.tocFlatItems()
            assertEquals(listOf(1, 1, 2), flat.map { it.level })
            assertEquals(listOf("Chapter One", "Chapter Two", "Section 2.1"), flat.map { it.title })

            // Every TOC entry with a CFI must resolve back to a page inside the book.
            for (item in flat) {
                val cfi = item.cfi
                assertTrue(!cfi.isNullOrBlank(), "missing CFI for ${item.title}")
                val page = session.pageForCfi(cfi!!)
                assertTrue(page != null && page in 0 until session.pageCount, "${item.title} → $page")
            }

            // Chapter One is on page 0; the chapter-two anchor is after it.
            val pageOne = session.pageForCfi(flat[0].cfi!!)!!
            val pageTwo = session.pageForCfi(flat[1].cfi!!)!!
            assertTrue(pageTwo >= pageOne)
            assertEquals(0, pageOne)
        }
    }

    @Test
    fun `nested toc preserves children in the tree view`() {
        val file = epubWithNav()
        EpubBookSession.open(
            file,
            viewportWidthPx = 400f,
            viewportHeightPx = 700f,
            measurer = TextMeasurers.mono(),
        ).use { session ->
            val tree = session.tocItems()
            assertEquals(2, tree.size)
            assertEquals("Chapter One", tree[0].title)
            assertTrue(tree[0].children.isEmpty())
            assertEquals("Chapter Two", tree[1].title)
            assertEquals(1, tree[1].children.size)
            assertEquals("Section 2.1", tree[1].children[0].title)
            assertNull(tree[1].children[0].children.firstOrNull())
        }
    }
}
