package com.koodoreader.reader.shell

import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.w3c.dom.Element

class EpubZipEditorTest {

    private val ch1Html = """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml"><head><title>第一章</title></head>
<body><p>第一章独有原文样式 &amp; 标记</p><img src="../Images/pic.png" alt="图"/></body></html>""".trimIndent()

    private val ch2Html = """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml"><head><title>第二章</title><link rel="stylesheet" type="text/css" href="../style/main.css"/></head>
<body><p>第二章原段落<img src="../Images/pic.png"/></p></body></html>""".trimIndent()

    private val ch3Html = """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml"><head><title>第三章</title></head>
<body><p>第三章原字节内容绝不能变</p></body></html>""".trimIndent()

    private val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 1, -1, 42)
    private val cssText = "body { color: #123456; } p { line-height: 1.5; }"

    private fun writeZipEntry(zos: ZipOutputStream, name: String, bytes: ByteArray, stored: Boolean = false) {
        val entry = ZipEntry(name)
        if (stored) {
            entry.method = ZipEntry.STORED
            entry.size = bytes.size.toLong()
            entry.compressedSize = bytes.size.toLong()
            entry.crc = CRC32().apply { update(bytes) }.value
        }
        zos.putNextEntry(entry)
        zos.write(bytes)
        zos.closeEntry()
    }

    private fun createSampleEpub(dir: File): File {
        val epub = File(dir, "source-book.epub")
        ZipOutputStream(epub.outputStream()).use { zos ->
            writeZipEntry(
                zos,
                "mimetype",
                "application/epub+zip".toByteArray(Charsets.US_ASCII),
                stored = true,
            )
            writeZipEntry(
                zos,
                "META-INF/container.xml",
                """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
</container>""".trimIndent().toByteArray(Charsets.UTF_8),
            )
            writeZipEntry(
                zos,
                "OEBPS/content.opf",
                """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="bookid" xml:lang="zh-CN">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
    <dc:identifier id="bookid">urn:uuid:test-123</dc:identifier>
    <dc:title>原书名</dc:title>
    <dc:creator>原作者</dc:creator>
    <dc:language>zh-CN</dc:language>
  </metadata>
  <manifest>
    <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
    <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
    <item id="css" href="style/main.css" media-type="text/css"/>
    <item id="img" href="Images/pic.png" media-type="image/png"/>
    <item id="ch1" href="Text/ch1.xhtml" media-type="application/xhtml+xml"/>
    <item id="ch2" href="Text/ch2.xhtml" media-type="application/xhtml+xml"/>
    <item id="ch3" href="Text/ch3.xhtml" media-type="application/xhtml+xml"/>
  </manifest>
  <spine toc="ncx">
    <itemref idref="ch1"/>
    <itemref idref="ch2"/>
    <itemref idref="ch3"/>
  </spine>
</package>""".trimIndent().toByteArray(Charsets.UTF_8),
            )
            writeZipEntry(
                zos,
                "OEBPS/nav.xhtml",
                """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" xml:lang="zh-CN">
<head><title>目录</title></head>
<body><nav epub:type="toc"><ol>
<li><a href="Text/ch1.xhtml">第一章</a></li>
<li><a href="Text/ch2.xhtml">第二章</a></li>
<li><a href="Text/ch3.xhtml">第三章</a></li>
</ol></nav></body></html>""".trimIndent().toByteArray(Charsets.UTF_8),
            )
            writeZipEntry(
                zos,
                "OEBPS/toc.ncx",
                """<?xml version="1.0" encoding="UTF-8"?>
<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
<head><meta name="dtb:uid" content="urn:uuid:test-123"/></head>
<docTitle><text>原书名</text></docTitle>
<navMap>
<navPoint id="np1" playOrder="1"><navLabel><text>第一章</text></navLabel><content src="Text/ch1.xhtml"/></navPoint>
<navPoint id="np2" playOrder="2"><navLabel><text>第二章</text></navLabel><content src="Text/ch2.xhtml"/></navPoint>
<navPoint id="np3" playOrder="3"><navLabel><text>第三章</text></navLabel><content src="Text/ch3.xhtml"/></navPoint>
</navMap></ncx>""".trimIndent().toByteArray(Charsets.UTF_8),
            )
            writeZipEntry(zos, "OEBPS/Text/ch1.xhtml", ch1Html.toByteArray(Charsets.UTF_8))
            writeZipEntry(zos, "OEBPS/Text/ch2.xhtml", ch2Html.toByteArray(Charsets.UTF_8))
            writeZipEntry(zos, "OEBPS/Text/ch3.xhtml", ch3Html.toByteArray(Charsets.UTF_8))
            writeZipEntry(zos, "OEBPS/Images/pic.png", pngBytes)
            writeZipEntry(zos, "OEBPS/style/main.css", cssText.toByteArray(Charsets.UTF_8))
        }
        return epub
    }

    private fun ZipFile.read(name: String): ByteArray {
        val entry = getEntry(name) ?: throw AssertionError("missing zip entry: $name")
        return getInputStream(entry).use { it.readBytes() }
    }

    private fun parseXml(bytes: ByteArray) =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(ByteArrayInputStream(bytes))

    private fun directChildren(el: Element, tag: String): List<Element> {
        val out = ArrayList<Element>()
        val nodes = el.childNodes
        for (i in 0 until nodes.length) {
            val n = nodes.item(i)
            if (n is Element && (n.localName ?: n.tagName) == tag) out.add(n)
        }
        return out
    }

    private fun firstTag(root: Element, tag: String): Element? {
        val all = root.getElementsByTagName(tag)
        return if (all.length > 0) all.item(0) as Element else null
    }

    @Test
    fun `repack replaces and splits chapter 2 preserving original bytes mimetype spine nav and ncx`() {
        val dir = Files.createTempDirectory("epub-zip-editor-test").toFile()
        try {
            val src = createSampleEpub(dir)
            val out = File(dir, "out-edited.epub")
            EpubZipEditor.repack(
                sourceEpub = src,
                outFile = out,
                edits = listOf(
                    EpubZipEditor.ChapterEdit(
                        chapterId = "idref:ch2",
                        originalHref = "OEBPS/Text/ch2.xhtml",
                        newChapters = listOf(
                            EpubZipEditor.NewChapter(
                                title = "第二章 (上)",
                                bodyText = "第二章 (上)\n新正文 <b>&\"' 测试\n😀 表情段落",
                            ),
                            EpubZipEditor.NewChapter(
                                title = "第二章 (下)",
                                bodyText = "第二章 (下)\n拆出的下半章内容",
                            ),
                        ),
                    ),
                ),
                newBookTitle = "原书名 (edited)",
            )

            ZipFile(src).use { origZip ->
                ZipFile(out).use { outZip ->
                    // 1. mimetype first + STORED
                    val entries = outZip.entries().toList()
                    assertEquals("mimetype", entries.first().name)
                    assertEquals(ZipEntry.STORED, entries.first().method)
                    assertEquals("application/epub+zip", String(outZip.read("mimetype"), Charsets.US_ASCII))

                    // 2. Unmodified entries byte-for-byte identical
                    assertTrue(outZip.read("OEBPS/Text/ch1.xhtml").contentEquals(origZip.read("OEBPS/Text/ch1.xhtml")))
                    assertTrue(outZip.read("OEBPS/Text/ch3.xhtml").contentEquals(origZip.read("OEBPS/Text/ch3.xhtml")))
                    assertTrue(outZip.read("OEBPS/Images/pic.png").contentEquals(pngBytes))
                    assertTrue(outZip.read("OEBPS/style/main.css").contentEquals(cssText.toByteArray(Charsets.UTF_8)))
                    assertTrue(outZip.read("META-INF/container.xml").contentEquals(origZip.read("META-INF/container.xml")))

                    // 3. Replaced part 1 at ORIGINAL path (relative links & CSS preserved, title not duplicated)
                    val part1 = String(outZip.read("OEBPS/Text/ch2.xhtml"), Charsets.UTF_8)
                    assertTrue(part1.contains("新正文 &lt;b&gt;&amp;&quot;&apos; 测试"), "expected XML-escaped body: $part1")
                    assertTrue(part1.contains("😀"), "emoji must survive XML escaping: $part1")
                    assertEquals(1, Regex("<h1>第二章 \\(上\\)</h1>").findAll(part1).count(), "title h1 must not be duplicated")
                    assertFalse(part1.contains("<p>第二章 (上)</p>"), "first line title must not duplicate into a paragraph")
                    assertTrue(part1.contains("../style/main.css"), "original CSS link should be preserved")
                    assertNotNull(parseXml(part1.toByteArray(Charsets.UTF_8)))

                    // 4. Split part 2 in SAME directory so relative images (../Images/pic.png) still resolve
                    val part2Name = "OEBPS/Text/ch2__part2.xhtml"
                    val part2Bytes = outZip.read(part2Name)
                    val part2Str = String(part2Bytes, Charsets.UTF_8)
                    assertTrue(part2Str.contains("拆出的下半章内容"))
                    assertNotNull(parseXml(part2Bytes))
                    assertEquals("OEBPS/Images/pic.png", EpubZipEditor.resolveZipHref("OEBPS/Text", "../Images/pic.png"))

                    // 5. OPF manifest + spine order and ids
                    val opfDoc = parseXml(outZip.read("OEBPS/content.opf"))
                    val opfRoot = opfDoc.documentElement
                    val manifest = firstTag(opfRoot, "manifest")!!
                    val manifestItems = directChildren(manifest, "item")
                    val ch2Item = manifestItems.first { it.getAttribute("id") == "ch2" }
                    assertEquals("Text/ch2.xhtml", ch2Item.getAttribute("href"), "part 1 keeps original manifest href")

                    val newPartItems = manifestItems.filter { it.getAttribute("href").contains("ch2__part2") }
                    assertEquals(1, newPartItems.size)
                    val newPartItem = newPartItems.single()
                    assertEquals("application/xhtml+xml", newPartItem.getAttribute("media-type"))
                    assertTrue(newPartItem.getAttribute("id").isNotBlank())
                    assertEquals(newPartItems.map { it.getAttribute("href") }, listOf("Text/ch2__part2.xhtml"))
                    assertEquals(newPartItem.getAttribute("href"), relativeHrefCheck(opfDir = "OEBPS", zipPath = part2Name))

                    val spineEl = firstTag(opfRoot, "spine")!!
                    val idrefs = directChildren(spineEl, "itemref").map { it.getAttribute("idref") }
                    assertEquals(listOf("ch1", "ch2", newPartItem.getAttribute("id"), "ch3"), idrefs)

                    val dcTitle = opfDoc.getElementsByTagNameNS("*", "title").item(0)!!.textContent
                    assertEquals("原书名 (edited)", dcTitle)
                    assertTrue(String(outZip.read("OEBPS/content.opf"), Charsets.UTF_8).contains("原作者"))

                    // 6. nav.xhtml valid XML, 4 items, order preserved
                    val navBytes = outZip.read("OEBPS/nav.xhtml")
                    val navDoc = parseXml(navBytes)
                    assertEquals("http://www.idpf.org/2007/ops", navDoc.documentElement.getAttribute("xmlns:epub"))
                    val navAnchors = navDoc.getElementsByTagName("a")
                    val navHrefs = (0 until navAnchors.length).map { (navAnchors.item(it) as Element).getAttribute("href") }
                    assertEquals(
                        listOf("Text/ch1.xhtml", "Text/ch2.xhtml", "Text/ch2__part2.xhtml", "Text/ch3.xhtml"),
                        navHrefs,
                    )

                    // 7. toc.ncx valid XML, 4 navPoints, sequential playOrder
                    val ncxDoc = parseXml(outZip.read("OEBPS/toc.ncx"))
                    val navPoints = ncxDoc.getElementsByTagName("navPoint")
                    assertEquals(4, navPoints.length)
                    val ncxSrcs = (0 until navPoints.length).map { i ->
                        val np = navPoints.item(i) as Element
                        val content = np.getElementsByTagName("content").item(0) as Element
                        content.getAttribute("src")
                    }
                    assertEquals(
                        listOf("Text/ch1.xhtml", "Text/ch2.xhtml", "Text/ch2__part2.xhtml", "Text/ch3.xhtml"),
                        ncxSrcs,
                    )
                    val playOrders = (0 until navPoints.length).map { (navPoints.item(it) as Element).getAttribute("playOrder") }
                    assertEquals(listOf("1", "2", "3", "4"), playOrders)
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun relativeHrefCheck(opfDir: String, zipPath: String): String =
        EpubZipEditor.relativeHref(opfDir, zipPath)

    @Test
    fun `pure single chapter replacement keeps nav ncx and other chapters byte-identical`() {
        val dir = Files.createTempDirectory("epub-zip-editor-single").toFile()
        try {
            val src = createSampleEpub(dir)
            val out = File(dir, "single-edited.epub")
            EpubZipEditor.repack(
                sourceEpub = src,
                outFile = out,
                edits = listOf(
                    EpubZipEditor.ChapterEdit(
                        chapterId = "idref:ch1",
                        originalHref = "OEBPS/Text/ch1.xhtml",
                        newChapters = listOf(EpubZipEditor.NewChapter(title = "第一章改", bodyText = "只改了第一章的正文")),
                    ),
                ),
            )
            ZipFile(src).use { orig ->
                ZipFile(out).use { updated ->
                    assertTrue(updated.read("OEBPS/Text/ch2.xhtml").contentEquals(orig.read("OEBPS/Text/ch2.xhtml")))
                    assertTrue(updated.read("OEBPS/Text/ch3.xhtml").contentEquals(orig.read("OEBPS/Text/ch3.xhtml")))
                    assertTrue(updated.read("OEBPS/nav.xhtml").contentEquals(orig.read("OEBPS/nav.xhtml")))
                    assertTrue(updated.read("OEBPS/toc.ncx").contentEquals(orig.read("OEBPS/toc.ncx")))
                    val c1 = String(updated.read("OEBPS/Text/ch1.xhtml"), Charsets.UTF_8)
                    assertTrue(c1.contains("只改了第一章的正文"))
                    assertFalse(c1.contains("第一章独有原文样式"))
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `missing target chapter blank body or duplicate edits abort without writing output`() {
        val dir = Files.createTempDirectory("epub-zip-editor-fail").toFile()
        try {
            val src = createSampleEpub(dir)
            val outMissing = File(dir, "should-not-exist-1.epub")
            assertThrows(IllegalArgumentException::class.java) {
                EpubZipEditor.repack(
                    src,
                    outMissing,
                    listOf(
                        EpubZipEditor.ChapterEdit(
                            chapterId = "idref:missing",
                            originalHref = "OEBPS/Text/missing.xhtml",
                            newChapters = listOf(EpubZipEditor.NewChapter("X", "正文")),
                        ),
                    ),
                )
            }
            assertFalse(outMissing.exists(), "must abort before writing partial zip")

            val outBlank = File(dir, "should-not-exist-2.epub")
            assertThrows(IllegalArgumentException::class.java) {
                EpubZipEditor.repack(
                    src,
                    outBlank,
                    listOf(
                        EpubZipEditor.ChapterEdit(
                            chapterId = "idref:ch1",
                            newChapters = listOf(EpubZipEditor.NewChapter("空章", "   ")),
                        ),
                    ),
                )
            }
            assertFalse(outBlank.exists())

            val outDup = File(dir, "should-not-exist-3.epub")
            assertThrows(IllegalArgumentException::class.java) {
                EpubZipEditor.repack(
                    src,
                    outDup,
                    listOf(
                        EpubZipEditor.ChapterEdit(chapterId = "idref:ch1", newChapters = listOf(EpubZipEditor.NewChapter("A", "正文A"))),
                        EpubZipEditor.ChapterEdit(originalHref = "OEBPS/Text/ch1.xhtml", newChapters = listOf(EpubZipEditor.NewChapter("B", "正文B"))),
                    ),
                )
            }
            assertFalse(outDup.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `escapeXml strips invalid control characters and lone surrogates while keeping emoji`() {
        val raw = "a\u0000\u0008b😀c"
        assertEquals("ab😀c", EpubZipEditor.escapeXml(raw))
        assertEquals("&lt;tag&gt;", EpubZipEditor.escapeXml("<tag>"))
    }
}
