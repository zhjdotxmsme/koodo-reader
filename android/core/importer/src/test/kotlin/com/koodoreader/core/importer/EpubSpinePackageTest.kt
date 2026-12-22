package com.koodoreader.core.importer

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Module ① package-level assertions: the OPF manifest is exposed with
 * zip-absolute hrefs, metadata is decoded, fixed-layout is recognised, and
 * the multi-level directory keeps nesting for both EPUB3 NAV and EPUB2 NCX.
 */
class EpubSpinePackageTest {

    @TempDir
    lateinit var dir: File

    private fun epub(name: String, entries: Map<String, String>): File {
        val file = File(dir, name)
        ZipOutputStream(file.outputStream()).use { zos ->
            for ((path, content) in entries) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return file
    }

    private fun container(opf: String) =
        """<container><rootfiles><rootfile full-path="$opf"/></rootfiles></container>"""

    @Test
    fun `manifest exposes zip-absolute hrefs and nav item`() {
        val file = epub(
            "manifest.epub",
            mapOf(
                "mimetype" to "application/epub+zip",
                "META-INF/container.xml" to container("OEBPS/content.opf"),
                "OEBPS/content.opf" to """
                    <package version="3.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                      <dc:title>Package &amp; Manifest</dc:title><dc:creator>Author</dc:creator>
                    </metadata><manifest>
                      <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                      <item id="c1" href="text/ch1.xhtml" media-type="application/xhtml+xml"/>
                      <item id="css" href="style.css" media-type="text/css"/>
                      <item id="img" href="images/cover.png" media-type="image/png"/>
                    </manifest><spine><itemref idref="c1"/></spine></package>
                """.trimIndent(),
                "OEBPS/nav.xhtml" to "<html><body><nav epub:type=\"toc\"><ol><li><a href=\"text/ch1.xhtml\">One</a></li></ol></nav></body></html>",
                "OEBPS/text/ch1.xhtml" to "<html><body><p>Body</p></body></html>",
            ),
        )
        EpubSpine.open(file).use { spine ->
            assertEquals("Package & Manifest", spine.metadata.title)
            assertEquals("Author", spine.metadata.creator)
            assertEquals(4, spine.manifest.size)
            assertEquals(
                listOf("OEBPS/nav.xhtml", "OEBPS/text/ch1.xhtml", "OEBPS/style.css", "OEBPS/images/cover.png"),
                spine.manifest.map { it.href },
            )
            assertNotNull(spine.navItem)
            assertEquals("nav", spine.navItem?.id)
            assertEquals(setOf("nav"), spine.navItem?.properties)
            assertTrue(spine.manifest.first { it.id == "img" }.mediaType == "image/png")
            assertNull(spine.ncxItem)
            assertEquals(false, spine.isFixedLayout)
        }
    }

    @Test
    fun `fixed layout is detected from the opf package property`() {
        val file = epub(
            "fxl.epub",
            mapOf(
                "mimetype" to "application/epub+zip",
                "META-INF/container.xml" to container("OEBPS/content.opf"),
                "OEBPS/content.opf" to """
                    <package version="3.0"><metadata>
                      <meta property="rendition:layout">pre-paginated</meta>
                    </metadata><manifest>
                      <item id="p1" href="page1.xhtml" media-type="application/xhtml+xml"/>
                    </manifest><spine><itemref idref="p1"/></spine></package>
                """.trimIndent(),
                "OEBPS/page1.xhtml" to "<html><body><img src=\"p1.png\"/></body></html>",
            ),
        )
        EpubSpine.open(file).use { spine ->
            assertTrue(spine.isFixedLayout)
            assertEquals("pre-paginated", spine.renditionLayout)
        }
        assertEquals(EpubLayoutKind.FIXED_LAYOUT, EpubChapterLoader.layoutKindOf(file))
    }

    @Test
    fun `nested epubs nav keeps the tree and pre-order levels`() {
        val file = epub(
            "nested-nav.epub",
            mapOf(
                "mimetype" to "application/epub+zip",
                "META-INF/container.xml" to container("OEBPS/content.opf"),
                "OEBPS/content.opf" to """
                    <package version="3.0"><manifest>
                      <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                      <item id="c1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
                      <item id="c2" href="ch2.xhtml" media-type="application/xhtml+xml"/>
                      <item id="c3" href="ch3.xhtml" media-type="application/xhtml+xml"/>
                    </manifest><spine><itemref idref="c1"/><itemref idref="c2"/><itemref idref="c3"/></spine></package>
                """.trimIndent(),
                "OEBPS/nav.xhtml" to """
                    <html><body><nav epub:type="toc"><ol>
                      <li><a href="ch1.xhtml">Part I</a>
                        <ol>
                          <li><a href="ch2.xhtml#s2">Chapter Two</a>
                            <ol><li><a href="ch2.xhtml#s3">Section 2.1</a></li></ol>
                          </li>
                          <li><a href="ch3.xhtml">Chapter Three</a></li>
                        </ol>
                      </li>
                    </ol></nav></body></html>
                """.trimIndent(),
                "OEBPS/ch1.xhtml" to "<html><body><p>1</p></body></html>",
                "OEBPS/ch2.xhtml" to "<html><body><h2 id=\"s2\">2</h2><p id=\"s3\">2.1</p></body></html>",
                "OEBPS/ch3.xhtml" to "<html><body><p>3</p></body></html>",
            ),
        )
        EpubSpine.open(file).use { spine ->
            val tree = EpubToc.parseTree(spine)
            assertEquals(1, tree.size)
            val part = tree[0]
            assertEquals("Part I", part.label)
            assertEquals(1, part.level)
            assertEquals(2, part.children.size)
            assertEquals(2, part.children[0].level)
            assertEquals("Chapter Two", part.children[0].label)
            assertEquals("s2", part.children[0].fragment)
            assertEquals(1, part.children[0].children.size)
            assertEquals("Section 2.1", part.children[0].children[0].label)
            assertEquals(3, part.children[0].children[0].level)
            assertEquals("s3", part.children[0].children[0].fragment)
            assertEquals("Chapter Three", part.children[1].label)
            assertEquals(2, part.children[1].level)

            val flat = EpubToc.parse(spine)
            assertEquals(listOf(1, 2, 3, 2), flat.map { it.level })
            assertEquals(listOf("Part I", "Chapter Two", "Section 2.1", "Chapter Three"), flat.map { it.label })
        }
    }

    @Test
    fun `nested ncx navpoints keep their own subtree`() {
        val file = epub(
            "nested-ncx.epub",
            mapOf(
                "mimetype" to "application/epub+zip",
                "META-INF/container.xml" to container("content.opf"),
                "content.opf" to """
                    <package version="2.0"><manifest>
                      <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
                      <item id="c1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
                      <item id="c2" href="ch2.xhtml" media-type="application/xhtml+xml"/>
                    </manifest><spine><itemref idref="c1"/><itemref idref="c2"/></spine></package>
                """.trimIndent(),
                "toc.ncx" to """
                    <ncx><navMap>
                      <navPoint id="p1"><navLabel><text>Part One</text></navLabel><content src="ch1.xhtml"/>
                        <navPoint id="c1"><navLabel><text>Chapter 1</text></navLabel><content src="ch1.xhtml#c1"/>
                          <navPoint id="s1"><navLabel><text>Section 1.1</text></navLabel><content src="ch1.xhtml#s1"/></navPoint>
                        </navPoint>
                      </navPoint>
                      <navPoint id="c2"><navLabel><text>Chapter 2</text></navLabel><content src="ch2.xhtml"/></navPoint>
                    </navMap></ncx>
                """.trimIndent(),
                "ch1.xhtml" to "<html><body><p>1</p></body></html>",
                "ch2.xhtml" to "<html><body><p>2</p></body></html>",
            ),
        )
        EpubSpine.open(file).use { spine ->
            val tree = EpubToc.parseTree(spine)
            assertEquals(2, tree.size)
            val part = tree[0]
            assertEquals("Part One", part.label)
            assertEquals("ch1.xhtml", part.href)
            assertEquals(1, part.children.size)
            val chapter = part.children[0]
            assertEquals("Chapter 1", chapter.label)
            assertEquals("c1", chapter.fragment)
            assertEquals(1, chapter.children.size)
            assertEquals("Section 1.1", chapter.children[0].label)
            assertEquals(3, chapter.children[0].level)

            val flat = EpubToc.parse(spine)
            assertEquals(listOf(1, 2, 3, 1), flat.map { it.level })
            assertEquals(listOf("Part One", "Chapter 1", "Section 1.1", "Chapter 2"), flat.map { it.label })
        }
    }
}
