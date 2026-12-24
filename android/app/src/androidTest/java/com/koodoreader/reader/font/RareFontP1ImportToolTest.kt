package com.koodoreader.reader.font

import android.content.Context
import android.os.Bundle
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.koodoreader.reader.shell.ExternalBookOpener
import com.koodoreader.reader.shell.ExternalOpenState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Explicit-run helpers (invoke by method name only, never in bulk suites to avoid
 * duplicate book imports).
 */
@RunWith(AndroidJUnit4::class)
class RareFontP1ImportToolTest {

    private fun cp(v: Int): String = String(Character.toChars(v))

    @Test
    fun importOneP1ProbeEpub() = runBlocking {
        val app: android.app.Application = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as android.app.Application
        val dir = File(app.cacheDir, "quote-card").apply { mkdirs() }
        val f = File(dir, "P1RareFontProbe.epub")
        f.writeBytes(buildEpub())
        val uri = FileProvider.getUriForFile(app, "com.koodoreader.reader.fileprovider", f)
        var terminal: ExternalOpenState? = null
        ExternalBookOpener(app).open(uri).collect { s ->
            if (s is ExternalOpenState.Open || s is ExternalOpenState.Failed) terminal = s
        }
        val st = terminal
        assertTrue("Import failed: $st", st is ExternalOpenState.Open)
        val key = (st as ExternalOpenState.Open).bookKey
        InstrumentationRegistry.getInstrumentation().sendStatus(
            0, Bundle().apply { putString("stream", "\nP1_BOOK_KEY=$key\n") },
        )
    }

    @Test
    fun resetStoreForOnDemand() = runBlocking {
        val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = RareFontPackStore.get(ctx)
        store.setBaseUrl("http://127.0.0.1:8765/")
        store.setEnabled(true)
        store.setAutoDownload(true)
        store.setWifiOnly(false)
        store.clearDownloaded()
        assertTrue(store.state.value.installedCount == 0)
    }

    @Test
    fun preloadAllFromLocalServerAndVerifyCount() = runBlocking {
        val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = RareFontPackStore.get(ctx)
        store.setBaseUrl("http://127.0.0.1:8765/")
        store.setEnabled(true)
        store.setWifiOnly(false)
        store.refreshManifest()
        val added = store.preloadAll()
        android.util.Log.i("RareFontPack", "preloadAll added=$added installed=${store.state.value.installedCount}/${store.state.value.totalSliceCount} bytes=${store.state.value.installedBytes}")
        assertTrue(store.state.value.installedCount >= 301)
        assertEqualsLocal(expected = store.state.value.totalSliceCount, actual = store.state.value.installedCount)
    }

    private fun assertEqualsLocal(expected: Int, actual: Int) {
        org.junit.Assert.assertEquals(expected, actual)
    }

    @Test
    fun setOfflineUnreachableBaseUrlAndEnable() {
        val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = RareFontPackStore.get(ctx)
        store.setEnabled(true)
        store.setAutoDownload(true)
        // Port 1 unreachable on loopback -> proves already-downloaded slices work with zero network.
        store.setBaseUrl("http://127.0.0.1:1/")
    }

    private fun buildEpub(): ByteArray {
        val xhtml = """
            <?xml version="1.0" encoding="utf-8"?>
            <!DOCTYPE html>
            <html xmlns="http://www.w3.org/1999/xhtml" lang="zh-CN">
            <head><meta charset="utf-8"/><title>P1 生僻字补全与注音验收</title>
            <style>body { font-size: 20px; line-height: 1.8; } p { margin: 0.4em 0; } .r { font-size: 28px; }</style>
            </head>
            <body>
            <h1>P1 生僻字分片补全与注音验收</h1>
            <p>常用对照：汉字骨关龙</p>
            <p class="r">Ext B：${cp(0x20BB7)}${cp(0x20000)}${cp(0x2A6A5)}</p>
            <p class="r">Ext G/H：${cp(0x30EDE)} ${cp(0x31350)}${cp(0x31351)}${cp(0x31360)}${cp(0x31370)}</p>
            <p class="r">Ext I：${cp(0x2EBF0)}${cp(0x2EBF1)}${cp(0x2EBF2)}${cp(0x2EC00)}</p>
            <p>长按 Ext H 的生僻字（第二行空格后那串）点「词典」，应弹出离线拼音、笔画和部首卡。</p>
            </body></html>
        """.trimIndent()

        val mimetype = "application/epub+zip".toByteArray(Charsets.US_ASCII)
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            fun putStored(name: String, bytes: ByteArray) {
                val crc = CRC32().apply { update(bytes) }.value
                z.putNextEntry(ZipEntry(name).apply {
                    method = ZipEntry.STORED
                    size = bytes.size.toLong()
                    compressedSize = bytes.size.toLong()
                    this.crc = crc
                })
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
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="bookid">urn:uuid:p1-rare-font-epub-2026</dc:identifier><dc:title>P1生僻字补全注音验收</dc:title><dc:language>zh-CN</dc:language></metadata>
<manifest><item id="ch1" href="ch1.xhtml" media-type="application/xhtml+xml"/><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/></manifest>
<spine><itemref idref="ch1"/></spine></package>""")
            putDeflated("OEBPS/nav.xhtml", """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>toc</title></head><body><nav epub:type="toc"><ol><li><a href="ch1.xhtml">P1 验收页</a></li></ol></nav></body></html>""")
            putDeflated("OEBPS/ch1.xhtml", xhtml)
        }
        return bos.toByteArray()
    }
}
