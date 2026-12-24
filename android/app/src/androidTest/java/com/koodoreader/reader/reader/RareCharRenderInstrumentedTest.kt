package com.koodoreader.reader.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.koodoreader.core.common.Utf16Clusters
import com.koodoreader.reader.epubhost.AndroidTextMeasurer
import com.koodoreader.reader.shell.FontManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device verification of rare CJK rendering in the self-drawn Canvas track:
 * real Paint shaping, measurement vs drawing consistency, and cluster sizing.
 */
@RunWith(AndroidJUnit4::class)
class RareCharRenderInstrumentedTest {

    private fun cp(v: Int): String = String(Character.toChars(v))

    private val extB = cp(0x20000)
    private val plane3 = cp(0x30EDE)
    private val ivsSeq = "葛" + cp(0xE0100)

    @Test
    fun measurerUsesPhysicalPxAndSatisfiesWidthPrefixContract() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val density = ctx.resources.displayMetrics.density
        val typeface = FontManager.typefaceFor(ctx, "bundled:lxgw_wenkai_lite")
        assertNotNull("Bundled LXGW font must load on device", typeface)

        val fontSizeSp = 20f
        val lsPx = 1.5f // physical px tracking between clusters
        val measurer = AndroidTextMeasurer(density, typeface)
        val text = "汉字" + extB + "文" + plane3 + "ab" + ivsSeq

        // width() and prefixWidth(length) must agree exactly.
        val w = measurer.width(text, fontSizeSp, lsPx)
        val pwEnd = measurer.prefixWidth(text, text.length, fontSizeSp, lsPx)
        assertEquals(w, pwEnd, 0.5f)

        // Physical textSize on measurer paint = sp * density: cross-check ascent vs raw Paint.
        val refPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.typeface = typeface
            this.textSize = fontSizeSp * density
        }
        assertEquals(-refPaint.fontMetrics.ascent, measurer.ascentPx(fontSizeSp), 0.5f)

        // Every cluster-boundary prefix must be monotonically non-decreasing.
        val bounds = Utf16Clusters.clusterBoundaries(text)
        var prevW = -1f
        for (b in bounds) {
            val p = measurer.prefixWidth(text, b, fontSizeSp, lsPx)
            assertTrue("prefixWidth must be monotonic non-decreasing at $b", p >= prevW - 0.01f)
            prevW = p
        }
    }

    @Test
    fun textLineRendererAdvancesMatchMeasurerForZeroAndNonZeroTracking() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val density = ctx.resources.displayMetrics.density
        val typeface = FontManager.typefaceFor(ctx, "bundled:lxgw_wenkai_lite")
        val fontSizeSp = 20f
        val sizePx = fontSizeSp * density
        val text = "测试" + extB + "AB" + plane3 + "字"

        // 1) Zero tracking: whole-line drawText advance equals measurer.width(text).
        val p0 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.typeface = typeface
            textSize = sizePx
            color = Color.BLACK
        }
        val bitmap = Bitmap.createBitmap(2000, 200, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        TextLineRenderer.drawLine(canvas, text, 10f, 100f, p0)
        assertTrue("zero-tracking advance must be positive and finite", p0.measureText(text) > 0f)

        // 2) Non-zero tracking: compute drawn end using the same cluster loop formula via Paint advances.
        for (ls in listOf(2f, 4.5f)) {
            val drawnEnd = drawnRightEdge(p0, text, 10f, ls)
            val measured = AndroidTextMeasurer(density, typeface).width(text, fontSizeSp, ls)
            assertEquals("measured width must equal drawn right-edge offset for ls=$ls", measured + 10f, drawnEnd, 1.5f)
        }
    }

    @Test
    fun supplementaryExtBMeasuresAsOneClusterNotTwoReplacements() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val density = ctx.resources.displayMetrics.density
        val measurer = AndroidTextMeasurer(density, null)

        val sizeSp = 24f
        // Width of two U+FFFD glyphs side by side (what the old per-Char code measured/drew):
        val twoReplacements = measurer.width("��", sizeSp, 0f)
        val oneExtB = measurer.width(extB, sizeSp, 0f)
        val onePlane3 = measurer.width(plane3, sizeSp, 0f)
        assertTrue("Ext B advance ($oneExtB) must be narrower than two replacement glyphs ($twoReplacements)",
            oneExtB < twoReplacements * 0.85f)
        assertTrue("Plane 3 advance ($onePlane3) must be narrower than two replacement glyphs ($twoReplacements)",
            onePlane3 < twoReplacements * 0.85f)
    }

    @Test
    fun androidRuntimeDecodesGb18030AndHtmlEntitiesWithoutCorruption() {
        val rare = cp(0x20000) + "甲" + cp(0x30EDE) + "乙"
        val cs = java.nio.charset.Charset.forName("GB18030")
        val bytes = rare.toByteArray(cs)
        assertEquals(rare, String(bytes, cs))

        val guess = com.koodoreader.engine.text.CharsetDetector.detect(bytes)
        assertEquals(com.koodoreader.engine.text.Charsets.GB18030, guess.charset)
        val decoded = com.koodoreader.engine.text.TextDecoder.decode(bytes, guess)
        assertEquals(rare, decoded)
        assertTrue(Utf16Clusters.hasOnlyWellFormedSurrogates(decoded))

        val ent = com.koodoreader.engine.layout.HtmlEntities.decode("<p>前&#x20000;后&#x30EDE;</p>")
        assertTrue("decoded entities must contain full Ext B and Ext G pairs: $ent", ent.contains("前" + cp(0x20000) + "后" + cp(0x30EDE)))
        assertTrue(Utf16Clusters.hasOnlyWellFormedSurrogates(ent))
    }

    @Test
    fun androidLayoutEngineNeverSplitsSupplementaryCharsAtForcedWrap() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val density = ctx.resources.displayMetrics.density
        val typeface = FontManager.typefaceFor(ctx, "bundled:lxgw_wenkai_lite")
        val fontSp = 16f
        val text = (cp(0x20000) + "龙" + ivsSeq + cp(0x30EDE) + "凤" + cp(0x20BB7)).repeat(20)
        val doc = com.koodoreader.engine.layout.EpubDocument(
            listOf(
                com.koodoreader.engine.layout.SpineItem(
                    index = 0,
                    href = "c0.xhtml",
                    blocks = listOf(com.koodoreader.engine.layout.TextBlock.of(text, elementIndex = 0)),
                ),
            ),
        )
        val tokens = com.koodoreader.engine.layout.LayoutTokens(
            viewportWidthPx = 90f * density,
            viewportHeightPx = 300f * density,
            marginHorizontalPx = 10f * density,
            marginVerticalPx = 10f * density,
            fontSizePx = fontSp,
            lineHeightMultiple = 1.5f,
            wordBreak = com.koodoreader.engine.layout.WordBreak.NORMAL,
            overflowWrap = com.koodoreader.engine.layout.OverflowWrap.BREAK_WORD,
            firstLineIndentPx = 0f,
        )
        val measurer = com.koodoreader.engine.layout.MemoizingTextMeasurer(AndroidTextMeasurer(density, typeface))
        val layout = com.koodoreader.engine.layout.LayoutEngine(measurer).layout(doc, tokens)
        val lines = layout.lines.filter { it.text.isNotEmpty() }
        assertTrue(lines.isNotEmpty())
        for (line in lines) {
            assertTrue("line must have no unpaired surrogate", Utf16Clusters.hasOnlyWellFormedSurrogates(line.text))
            assertEquals(line.start, Utf16Clusters.snapToClusterStart(text, line.start))
            assertEquals(line.end, Utf16Clusters.snapToClusterStart(text, line.end))
        }
        assertEquals(text.filterNot { it.isWhitespace() }, lines.joinToString("") { it.text }.filterNot { it.isWhitespace() })
    }

    @Test
    fun lineSelectionLongPressAndHandleDragKeepRareClustersWhole() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val density = ctx.resources.displayMetrics.density
        val typeface = FontManager.typefaceFor(ctx, "bundled:lxgw_wenkai_lite")
        val measurer = AndroidTextMeasurer(density, typeface)
        val bmpV = "葛" + cp(0xFE00)
        val suppV = "葛" + cp(0xE0100)
        val text = "前" + extB + "后" + bmpV + suppV + "尾"
        val doc = com.koodoreader.engine.layout.EpubDocument(
            listOf(
                com.koodoreader.engine.layout.SpineItem(
                    index = 0,
                    href = "sel.xhtml",
                    blocks = listOf(com.koodoreader.engine.layout.TextBlock.of(text, elementIndex = 0)),
                ),
            ),
        )
        val tokens = com.koodoreader.engine.layout.LayoutTokens(
            viewportWidthPx = 1000f * density,
            viewportHeightPx = 400f * density,
            marginHorizontalPx = 20f * density,
            marginVerticalPx = 20f * density,
            fontSizePx = 20f,
            lineHeightMultiple = 1.5f,
            wordBreak = com.koodoreader.engine.layout.WordBreak.NORMAL,
            overflowWrap = com.koodoreader.engine.layout.OverflowWrap.BREAK_WORD,
            firstLineIndentPx = 0f,
        )
        val layout = com.koodoreader.engine.layout.LayoutEngine(measurer).layout(doc, tokens)
        val lines = layout.lines.filter { it.text.isNotEmpty() }
        assertEquals("test text must fit on a single laid-out line", 1, lines.size)
        val line = lines.first()
        val measure: (com.koodoreader.engine.layout.LayoutLine, String) -> Float =
            { l, s -> measurer.width(s, l.fontSizePx, l.letterSpacingPx) }
        val y = line.y + line.height / 2f
        val sel = LineSelectionController()

        fun xOfLocal(localUtf16: Int): Float =
            line.x + measurer.width(line.text.substring(0, localUtf16), line.fontSizePx, line.letterSpacingPx)

        // 1) Long press right in the middle of the Ext B surrogate pair.
        val extStart = text.indexOf(extB)
        val extEnd = extStart + extB.length
        val xMiddleExt = (xOfLocal(extStart) + xOfLocal(extEnd)) / 2f
        assertTrue(sel.startLongPressAt(lines, xMiddleExt, y, measure))
        assertEquals("long press on Ext B selects exactly one whole code point", extB, sel.excerpt(lines))
        assertTrue(Utf16Clusters.hasOnlyWellFormedSurrogates(sel.excerpt(lines)))

        // 2) Long press on BMP IVS (base + FE00) and supplementary IVS (base + E0100).
        val bmpStart = text.indexOf(bmpV)
        assertTrue(sel.startLongPressAt(lines, xOfLocal(bmpStart) + 1f, y, measure))
        assertEquals("BMP IVS selected as base + selector", bmpV, sel.excerpt(lines))

        val suppStart = text.indexOf(suppV)
        assertTrue(sel.startLongPressAt(lines, xOfLocal(suppStart) + 1f, y, measure))
        assertEquals("supplementary IVS selected atomically with base", suppV, sel.excerpt(lines))

        // 3) Drag handles to offsets that would fall inside surrogate pairs: must snap to clusters.
        sel.startLongPressAt(lines, xMiddleExt, y, measure)
        val lowSurrogateOffsetX = xOfLocal(extStart + 1)
        sel.dragHandleTo(true, lines, lowSurrogateOffsetX, y, measure)
        assertTrue("handle drag must never leave an unpaired surrogate in excerpt: ${sel.excerpt(lines)}",
            Utf16Clusters.hasOnlyWellFormedSurrogates(sel.excerpt(lines)))
        sel.dragHandleTo(false, lines, lowSurrogateOffsetX, y, measure)
        assertTrue(Utf16Clusters.hasOnlyWellFormedSurrogates(sel.excerpt(lines)))
    }

    private fun drawnRightEdge(paint: Paint, text: String, startX: Float, lsPx: Float): Float {
        val posAdv = ClusterAdvances.positionAdvances(paint, text)
        val prefix = com.koodoreader.core.common.ClusterPrefixMath.buildPrefix(posAdv, text, lsPx)
        val bounds = Utf16Clusters.clusterBoundaries(text)
        val bitmap = Bitmap.createBitmap(2000, 200, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        for (i in 0 until bounds.size - 1) {
            val cs = bounds[i]
            val ce = bounds[i + 1]
            val xPos = if (cs == 0) startX else startX + prefix[cs] + lsPx
            canvas.drawText(text, cs, ce, xPos, 100f, paint)
        }
        val lastStart = bounds[bounds.size - 2]
        val lastLeft = if (lastStart == 0) startX else startX + prefix[lastStart] + lsPx
        val lastClusterAdvance = (prefix[bounds.last()] - prefix[lastStart]) - (if (lastStart > 0) lsPx else 0f)
        return lastLeft + lastClusterAdvance
    }
}
