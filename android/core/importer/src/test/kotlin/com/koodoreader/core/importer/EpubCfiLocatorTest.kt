package com.koodoreader.core.importer

import com.koodoreader.engine.layout.CfiAddressing
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Module ① `CfiLocator` + the CFI-bearing TOC produced by `EpubBookParser`.
 *
 * The CFI shape must stay identical to `CfiAddressing` — the reader resolves
 * TOC positions through the same path as reading progress and annotations.
 */
class EpubCfiLocatorTest {

    @TempDir
    lateinit var dir: File

    private fun writeEpub(
        name: String,
        nav: String? = null,
        ncx: String? = null,
        chapters: Map<String, String>,
    ): File {
        val file = File(dir, name)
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
            val manifest = buildString {
                append("""<manifest>""")
                if (nav != null) {
                    append("""<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>""")
                }
                if (ncx != null) {
                    append("""<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>""")
                }
                chapters.keys.forEachIndexed { i, href ->
                    append("""<item id="c$i" href="${href.removePrefix("OEBPS/")}" media-type="application/xhtml+xml"/>""")
                }
                append("</manifest><spine>")
                chapters.keys.indices.forEach { i -> append("""<itemref idref="c$i"/>""") }
                append("</spine>")
            }
            put(
                "OEBPS/content.opf",
                """<package xmlns:dc="http://purl.org/dc/elements/1.1/" version="3.0"><metadata><dc:title>Locator</dc:title></metadata>$manifest</package>""",
            )
            nav?.let { put("OEBPS/nav.xhtml", it) }
            ncx?.let { put("OEBPS/toc.ncx", it) }
            chapters.forEach { (href, body) -> put(href, body) }
        }
        return file
    }

    @Test
    fun `locate returns chapter CFI using the CfiAddressing convention`() {
        val file = writeEpub(
            "chapter-cfi.epub",
            chapters = mapOf(
                "OEBPS/ch1.xhtml" to "<html><body><p>One</p></body></html>",
                "OEBPS/ch2.xhtml" to "<html><body><p>Two</p></body></html>",
            ),
        )
        EpubSpine.open(file).use { spine ->
            val locator = CfiLocator(spine)
            val cfi0 = locator.locate("OEBPS/ch1.xhtml")
            val cfi1 = locator.locate("OEBPS/ch2.xhtml")
            // spine step is 1-based; a chapter start matches what the layout
            // session emits for LayoutPosition.spineIndex = order + 1.
            assertEquals(
                CfiAddressing.toCfi(com.koodoreader.engine.layout.LayoutPosition(1, -1, 0)),
                cfi0,
            )
            assertEquals("epubcfi(/6/2!/2/0)", cfi1)
            assertNull(locator.locate("OEBPS/missing.xhtml"))
        }
    }

    @Test
    fun `anchor resolves to the element CFI of the flattened block`() {
        val file = writeEpub(
            "anchor-cfi.epub",
            chapters = mapOf(
                "OEBPS/ch1.xhtml" to
                    """<html><body><h1 id="sec0">Title</h1><p id="sec2">Body</p><p>Tail</p></body></html>""",
            ),
        )
        EpubSpine.open(file).use { spine ->
            val locator = CfiLocator(spine)
            val anchored = locator.locate("OEBPS/ch1.xhtml", "sec2")
            assertNotNull(anchored)
            // Element step = the block's elementIndex (2nd block → 2).
            assertEquals("epubcfi(/6/1!/2/0/2/1:0)", anchored)
            val decoded = locator.decode(anchored!!)
            assertEquals(0, decoded?.chapterOrder)
            assertEquals("OEBPS/ch1.xhtml", decoded?.chapterHref)
            assertEquals(2, decoded?.elementIndex)
        }
    }

    @Test
    fun `unknown anchor falls back to the chapter CFI instead of dropping`() {
        val file = writeEpub(
            "missing-anchor.epub",
            chapters = mapOf(
                "OEBPS/ch1.xhtml" to """<html><body><p id="real">Body</p></body></html>""",
            ),
        )
        EpubSpine.open(file).use { spine ->
            val locator = CfiLocator(spine)
            assertEquals("epubcfi(/6/1!/2/0)", locator.locate("OEBPS/ch1.xhtml", "ghost"))
        }
    }

    @Test
    fun `decode reconstructs the chapter from a CFI`() {
        val file = writeEpub(
            "decode.epub",
            chapters = mapOf(
                "OEBPS/ch1.xhtml" to "<html><body><p>One</p></body></html>",
                "OEBPS/ch2.xhtml" to "<html><body><p>Two</p></body></html>",
            ),
        )
        EpubSpine.open(file).use { spine ->
            val locator = CfiLocator(spine)
            val location = locator.decode("epubcfi(/6/2!/2/0/1/1:7)")
            assertEquals(1, location?.chapterOrder)
            assertEquals("OEBPS/ch2.xhtml", location?.chapterHref)
            assertEquals(1, location?.elementIndex)
            assertEquals(7, location?.charOffset)
            assertNull(locator.decode("not-a-cfi"))
            assertNull(locator.decode("epubcfi(/6/9!/2/0)"))
        }
    }

    @Test
    fun `parser fills toc cfi and keeps nesting`() {
        val nav = """
            <html><body><nav epub:type="toc"><ol>
              <li><span>Part One</span><ol>
                <li><a href="ch1.xhtml">Chapter 1</a></li>
                <li><a href="ch2.xhtml#sec2">Chapter 2</a>
                  <ol><li><a href="ch2.xhtml#sec3">Section 2.1</a></li></ol>
                </li>
              </ol></li>
            </ol></nav></body></html>
        """.trimIndent()
        val file = writeEpub(
            "toc-nested.epub",
            nav = nav,
            chapters = mapOf(
                "OEBPS/ch1.xhtml" to "<html><body><p>One</p></body></html>",
                "OEBPS/ch2.xhtml" to
                    """<html><body><h2 id="sec2">Two</h2><p id="sec3">Deep</p></body></html>""",
            ),
        )
        val result = EpubBookParser.parse(file)
        val book = (result as ParseResult.Success).book

        // Pre-order flat list: Part One (level 1) → Chapter 1 (2) →
        // Chapter 2 (2) → Section 2.1 (3).
        assertEquals(listOf("Part One", "Chapter 1", "Chapter 2", "Section 2.1"), book.toc.map { it.title })
        assertEquals(listOf(1, 2, 2, 3), book.toc.map { it.level })
        // The part heading has no target; chapter entries carry chapter CFIs.
        assertNull(book.toc[0].href)
        assertEquals("epubcfi(/6/1!/2/0)", book.toc[1].cfi)
        // Chapter 2 has two sub-entries under one TOC node: `#sec2` is the
        // heading block, `#sec3` is the paragraph block.
        assertEquals("epubcfi(/6/2!/2/0/1/1:0)", book.toc[2].cfi)
        assertEquals("epubcfi(/6/2!/2/0/2/1:0)", book.toc[3].cfi)
        assertEquals("OEBPS/ch2.xhtml", book.toc[2].href)
    }

    @Test
    fun `parser fills toc cfi for epubs with ncx only`() {
        val ncx = """
            <ncx><navMap>
              <navPoint id="n1"><navLabel><text>Chapter 1</text></navLabel><content src="ch1.xhtml"/></navPoint>
              <navPoint id="n2"><navLabel><text>Chapter 2</text></navLabel><content src="ch2.xhtml"/></navPoint>
            </navMap></ncx>
        """.trimIndent()
        val file = writeEpub(
            "ncx-cfi.epub",
            ncx = ncx,
            chapters = mapOf(
                "OEBPS/ch1.xhtml" to "<html><body><p>One</p></body></html>",
                "OEBPS/ch2.xhtml" to "<html><body><p>Two</p></body></html>",
            ),
        )
        val book = (EpubBookParser.parse(file) as ParseResult.Success).book
        assertEquals(2, book.toc.size)
        assertEquals("epubcfi(/6/1!/2/0)", book.toc[0].cfi)
        assertEquals("epubcfi(/6/2!/2/0)", book.toc[1].cfi)
        assertEquals("OEBPS/ch1.xhtml", book.toc[0].href)
    }
}
