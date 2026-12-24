package com.koodoreader.reader.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.core.content.FileProvider
import com.koodoreader.core.common.Utf16Clusters
import com.koodoreader.reader.epubhost.QuoteCardText
import com.koodoreader.reader.shell.ExternalBookOpener
import com.koodoreader.reader.shell.ExternalOpenState
import com.koodoreader.reader.shell.FontManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.Charset
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * In-process end-to-end preparation for P0 visual verification:
 *  1. Builds a rare-character EPUB (including &#x20000; numeric entity) and a GB18030 TXT,
 *     imports both through the real [ExternalBookOpener] into the real Room library,
 *     and reports their real `bookKey`s via instrumentation status stream.
 *  2. Renders a labelled glyph probe bitmap with [TextLineRenderer] into externalFilesDir
 *     so `adb pull` can inspect actual glyph shapes without UI automation ambiguity.
 */
@RunWith(AndroidJUnit4::class)
class RareCharBookImportProbeTest {

    private fun cp(v: Int): String = String(Character.toChars(v))

    private fun buildEpubBytes(): ByteArray {
        val rareA = "䶮㐂䨻"
        val rareB = cp(0x20BB7) + cp(0x20000) + cp(0x2A6A5)
        val rareGH = cp(0x30EDE) + cp(0x31350)
        val xhtml = """
            <?xml version="1.0" encoding="utf-8"?>
            <!DOCTYPE html>
            <html xmlns="http://www.w3.org/1999/xhtml" lang="zh-CN">
            <head><meta charset="utf-8"/><title>生僻字探针</title>
            <style>body { font-size: 20px; line-height: 1.9; } p { margin: 0.45em 0; } .r { font-size: 28px; }</style>
            </head>
            <body>
            <h1>P0 生僻字渲染探针（Foliate）</h1>
            <p>基准常用：汉字、骨、关、龍、鬱</p>
            <p class="r">Ext A：$rareA（䶮 yǎn、㐂、䨻 bèng）</p>
            <p class="r">Ext B：$rareB</p>
            <p class="r">Ext G / H：$rareGH</p>
            <p class="r">实体&#x20000;与&#x4DAE;</p>
            <p>混排：前后汉字 ${cp(0x20000)} 正常衔接，连续生僻字 $rareB 排版。</p>
            </body></html>
        """.trimIndent()

        val mimetype = "application/epub+zip".toByteArray(Charsets.US_ASCII)
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            fun putStored(name: String, bytes: ByteArray) {
                val crc = CRC32().apply { update(bytes) }.value
                val e = ZipEntry(name).apply {
                    method = ZipEntry.STORED
                    size = bytes.size.toLong()
                    compressedSize = bytes.size.toLong()
                    this.crc = crc
                }
                z.putNextEntry(e)
                z.write(bytes)
                z.closeEntry()
            }
            fun putDeflated(name: String, text: String) {
                z.putNextEntry(ZipEntry(name))
                z.write(text.toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
            putStored("mimetype", mimetype)
            putDeflated("META-INF/container.xml", """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
            putDeflated("OEBPS/content.opf", """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" unique-identifier="bookid" version="3.0">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="bookid">urn:uuid:p0-rare-epub-2026</dc:identifier><dc:title>P0生僻字渲染探针EPUB</dc:title><dc:language>zh-CN</dc:language></metadata>
<manifest><item id="ch1" href="ch1.xhtml" media-type="application/xhtml+xml"/><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/></manifest>
<spine><itemref idref="ch1"/></spine></package>""")
            putDeflated("OEBPS/nav.xhtml", """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>toc</title></head><body><nav epub:type="toc"><ol><li><a href="ch1.xhtml">生僻字探针页</a></li></ol></nav></body></html>""")
            putDeflated("OEBPS/ch1.xhtml", xhtml)
        }
        return bos.toByteArray()
    }

    private fun buildGb18030TextBytes(): ByteArray {
        val rareB = cp(0x20BB7) + cp(0x20000) + cp(0x2A6A5)
        val rareGH = cp(0x30EDE) + cp(0x31350)
        val text = """
            第一章 GB18030 生僻字测试
            以下正文使用 GB18030 四字节编码写入：
            Ext B：$rareB
            Ext G/H：$rareGH
            Ext A：䶮㐂䨻

            第二章 混排与折行验证
            普通汉字与 $rareB 连续混排时不应出现两个方框或半个字，后面再接一句普通中文检查排版宽度一致性。
        """.trimIndent()
        return text.toByteArray(Charset.forName("GB18030"))
    }

    @Test
    fun importBothBooksAndWriteGlyphProbeBitmap() = runBlocking {
        val app: android.app.Application = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as android.app.Application
        val dir = File(app.cacheDir, "quote-card").apply { mkdirs() }

        suspend fun importOne(name: String, bytes: ByteArray): Pair<String, String> {
            val f = File(dir, name)
            f.writeBytes(bytes)
            val uri = FileProvider.getUriForFile(app, "com.koodoreader.reader.fileprovider", f)
            var terminal: ExternalOpenState? = null
            ExternalBookOpener(app).open(uri).collect { s ->
                if (s is ExternalOpenState.Open || s is ExternalOpenState.Failed) terminal = s
            }
            val st = terminal
            assertTrue("Import of $name failed: $st", st is ExternalOpenState.Open)
            return (st as ExternalOpenState.Open).bookKey to f.absolutePath
        }

        val (epubKey, epubPath) = importOne("P0RareTest.epub", buildEpubBytes())
        val (txtKey, txtPath) = importOne("P0RareGB18030.txt", buildGb18030TextBytes())

        // Glyph probe bitmap (self-drawn TextLineRenderer path)
        val w = 1560
        val h = 1720
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(250, 248, 240))
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 30f; color = Color.rgb(60, 90, 70); typeface = Typeface.DEFAULT_BOLD
        }
        val panelA = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 58f; color = Color.BLACK; typeface = Typeface.create("serif", Typeface.NORMAL)
        }
        val lxgwTf = FontManager.typefaceFor(app, "bundled:lxgw_wenkai_lite")
        val panelB = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 58f; color = Color.BLACK; typeface = lxgwTf
        }

        val gbDecoded = String(buildGb18030TextBytes(), Charset.forName("GB18030"))
        val gbRareLine = gbDecoded.lines().first { it.startsWith("Ext B") }

        val rowsA = listOf(
            "A1 基准常用：汉字骨关龍鬱",
            "A2 Ext A：䶮㐂䨻",
            "A3 Ext B：${cp(0x20BB7)} ${cp(0x20000)} ${cp(0x2A6A5)}",
            "A4 $gbRareLine",
            "A5 Ext C-F：${cp(0x2A700)}${cp(0x2B740)} ${cp(0x2B820)}${cp(0x2CEB0)}",
            "A6 Ext I/G/H：${cp(0x2EBF0)} ${cp(0x30EDE)} ${cp(0x31350)}",
            "A7 兼容字/IVS：${cp(0xFA0C)} ${cp(0xF900)} 葛${cp(0xFE00)} 葛${cp(0xE0100)}",
            "A8 实体：${com.koodoreader.engine.layout.HtmlEntities.decode("&#x20000; &#x4DAE;")}",
        )

        canvas.drawText("Panel A — 系统 serif 链 + 我们的自绘 TextLineRenderer", 40f, 70f, labelPaint)
        var y = 150f
        for (line in rowsA) {
            TextLineRenderer.drawLine(canvas, line, 40f, y, panelA)
            y += 86f
        }

        canvas.drawText("Panel B — 内置霞鹜文楷（setFallback serif 链）", 40f, y + 40f, labelPaint)
        y += 120f
        for (line in rowsA) {
            TextLineRenderer.drawLine(canvas, line, 40f, y, panelB)
            y += 86f
        }

        val outFile = File(app.getExternalFilesDir(null), "p0_glyph_probe.png")
        FileOutputStream(outFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }

        val msg = "BOOK_KEY_EPUB=$epubKey\nBOOK_KEY_TXT=$txtKey\nEPUB_PATH=$epubPath\nTXT_PATH=$txtPath\nPROBE_PNG=${outFile.absolutePath}\nUTF8_WELLFORMED=${Utf16Clusters.hasOnlyWellFormedSurrogates(gbDecoded)}\nQUOTE_SANITY=${QuoteCardText.build(gbRareLine, "探针", null)?.quote?.take(12)}"
        InstrumentationRegistry.getInstrumentation().sendStatus(
            0, Bundle().apply { putString("stream", "\n$msg\n") },
        )
    }
}
