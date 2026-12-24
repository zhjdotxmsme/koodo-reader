package com.koodoreader.reader.font

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.koodoreader.engine.font.RarePackIndex
import com.koodoreader.engine.font.SfntCmapParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device P1 verification (requires `adb reverse tcp:8765 tcp:8765` and local
 * pack HTTP server on 127.0.0.1:8765 for the network test methods).
 */
@RunWith(AndroidJUnit4::class)
class RareFontP1OnDeviceTest {

    private fun cp(v: Int): String = String(Character.toChars(v))

    @Test
    fun unihanOfflineIndexWorksInsideInstalledApk() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val idx = UnihanLookup.index(ctx)
        assertNotNull("Unihan index asset must load from installed APK", idx)
        assertTrue(idx!!.size >= 100_000)

        val extH = UnihanLookup.lookupCard(ctx, cp(0x31350))
        assertNotNull(extH)
        assertEquals("qí", extH!!.pinyinDisplay)
        assertEquals("5 画", extH.strokesText)
        assertEquals(1, extH.radicalNumber)

        val biang = UnihanLookup.lookupCard(ctx, cp(0x30ede))
        assertNotNull(biang)
        assertTrue(biang!!.pinyinDisplay.contains("biáng"))
        assertEquals(162, biang.radicalNumber)
        assertEquals("58 画", biang.strokesText)
    }

    @Test
    fun downloadSlicesOverHttpAndRenderExactSliceGlyphsInChain() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val store = RareFontPackStore.get(ctx)
        store.setBaseUrl("http://127.0.0.1:8765/")
        store.setEnabled(true)
        store.setAutoDownload(true)
        store.setWifiOnly(false)
        store.clearDownloaded()

        val m = store.refreshManifest()
        assertEquals("simsun-han-v1", m.packId)
        assertEquals(301, m.slices.size)

        val targetCps = listOf(0x31350, 0x31351, 0x2ebf0, 0x30ede, 0x20bb7)
        val cpsSet = targetCps.map { cp(it) }.joinToString("")
        val idx = RarePackIndex(m)
        val wantedSliceIds = idx.missingSlicesForText(cpsSet)
        assertTrue("expected >=3 slices for 5 rare code points across sources, got $wantedSliceIds", wantedSliceIds.size >= 3)

        val installedNow = store.downloadSlices(wantedSliceIds)
        assertEquals("all wanted slices downloaded and hash-verified", wantedSliceIds.size, installedNow)

        // Parse downloaded slice files with our pure-JVM SfntCmapParser and verify coverage.
        for (sid in wantedSliceIds) {
            val slice = m.slices.first { it.id == sid }
            val f = store.sliceFile(slice)
            assertTrue("slice file exists locally at ${f.absolutePath} (len=${f.length()} expected=${slice.bytes})", f.isFile && f.length() == slice.bytes)
            val info = SfntCmapParser.parse(f)
            assertNotNull("downloaded slice must be valid SFNT parsed by SfntCmapParser", info)
            assertTrue("numGlyphs must be > 0", info!!.glyphCount > 0)
        }

        val active = store.activeInstalledSlicesForCodePoints(targetCps, Typeface.SERIF, limit = 60)
        assertTrue(active.isNotEmpty())
        val chained = RareFontTypefaceChain.build(ctx, Typeface.SERIF, "serif", "serif", active) { store.sliceFile(it) }
        assertNotNull(chained)
        assertTrue(chained !== Typeface.SERIF || Build.VERSION.SDK_INT < 29)

        // Pixel IoU proof: for Ext H codepoint 0x31350, drawing with the chain must match
        // drawing directly with its slice font, NOT the system placeholder (`?` in circle).
        val hSlice = idx.sliceForCodePoint(0x31350)!!
        assertTrue("slice for U+31350 must be installed locally", store.sliceFile(hSlice).isFile)
        val directTf = Typeface.createFromFile(store.sliceFile(hSlice))
        assertNotNull(directTf)

        val sample = cp(0x31350)
        val textPx = 120f
        val inkChain = inkSet(chained!!, sample, textPx)
        val inkDirect = inkSet(directTf!!, sample, textPx)
        val iou = jaccard(inkChain, inkDirect)
        android.util.Log.i("RareFontPack", "Ext H glyph IoU chain vs direct slice font = $iou (chainPixels=${inkChain.size}, directPixels=${inkDirect.size})")
        assertTrue("chain ink must be non-trivial (got ${inkChain.size} px)", inkChain.size > 200)
        assertTrue("chain glyph pixels must match direct slice glyph (IoU=$iou)", iou > 0.65f)
    }

    private fun inkSet(primary: Typeface, text: String, textPx: Float): Set<Pair<Int, Int>> {
        val bmp = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = textPx
            typeface = primary
        }
        canvas.drawText(text, 40f, 220f, p)
        val out = HashSet<Pair<Int, Int>>()
        for (y in 0 until 400) {
            for (x in 0 until 400) {
                if (bmp.getPixel(x, y) != Color.WHITE) out.add(Pair(x, y))
            }
        }
        return out
    }

    private fun jaccard(a: Set<Pair<Int, Int>>, b: Set<Pair<Int, Int>>): Float {
        if (a.isEmpty() && b.isEmpty()) return 0f
        val inter = a.count { it in b }
        val union = a.size + b.size - inter
        return if (union == 0) 0f else inter.toFloat() / union
    }
}
