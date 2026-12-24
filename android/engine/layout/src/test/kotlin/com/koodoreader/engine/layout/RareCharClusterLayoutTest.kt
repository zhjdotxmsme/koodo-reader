package com.koodoreader.engine.layout

import com.koodoreader.core.common.Utf16Clusters
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RareCharClusterLayoutTest {

    private fun cp(v: Int): String = String(Character.toChars(v))

    private val extB1 = cp(0x20000)
    private val extB2 = cp(0x20BB7)
    private val plane3 = cp(0x30EDE)
    private val ivsSeq = "葛" + cp(0xE0100)

    /** Measurers single cluster advance (1em per cluster) so surrogate pairs are one unit. */
    private open class ClusterWidthMeasurer(
        private val em: Float = 1f,
        private val batch: Boolean = false,
    ) : TextMeasurer {
        override fun width(text: String, fontSizePx: Float, letterSpacingPx: Float): Float {
            val parts = Utf16Clusters.splitClusters(text)
            if (parts.isEmpty()) return 0f
            return parts.size * em * fontSizePx + (parts.size - 1) * letterSpacingPx
        }

        override fun prefixWidth(text: String, endExclusive: Int, fontSizePx: Float, letterSpacingPx: Float): Float =
            width(Utf16Clusters.substringSafe(text, 0, endExclusive), fontSizePx, letterSpacingPx)

        override fun lineHeightPx(fontSizePx: Float): Float = fontSizePx * 1.5f
        override fun ascentPx(fontSizePx: Float): Float = fontSizePx * 1.2f

        override fun fillPrefixWidths(text: String, fontSizePx: Float, letterSpacingPx: Float, outPrefix: FloatArray): Boolean {
            if (!batch) return false
            outPrefix[0] = 0f
            var i = 0
            var k = 0
            var w = 0f
            while (i < text.length) {
                val next = Utf16Clusters.nextClusterEnd(text, i)
                val target = w + em * fontSizePx + if (k > 0) letterSpacingPx else 0f
                for (j in 1..(next - i)) {
                    outPrefix[i + j] = w + (target - w) * (j.toFloat() / (next - i))
                }
                w = target
                k++
                i = next
            }
            return true
        }
    }

    private fun tokens(width: Float, ls: Float = 0f) = LayoutTokens(
        viewportWidthPx = width + 20f,
        viewportHeightPx = 200f,
        marginHorizontalPx = 10f,
        marginVerticalPx = 10f,
        fontSizePx = 10f,
        lineHeightMultiple = 1.5f,
        wordBreak = WordBreak.NORMAL,
        overflowWrap = OverflowWrap.BREAK_WORD,
        letterSpacingPx = ls,
        firstLineIndentPx = 0f,
    )

    @Test
    fun `breakEnds NORMAL allows breaks between Ext B ideographs and never before VS`() {
        val s = "汉" + extB1 + plane3 + "后"
        val ends = breakEnds(s, WordBreak.NORMAL).toList()
        // Boundaries: after 汉 at 1, after extB1 at 3, after plane3 at 5; before VS none here.
        assertTrue(1 in ends && 3 in ends && 5 in ends, "Ext B & Ext G breaks must be legal in NORMAL mode: $ends")
        assertTrue(2 !in ends && 4 !in ends, "no break inside surrogate pairs: $ends")

        val withVs = "葛" + cp(0xFE00) + "后"
        val vsEnds = breakEnds(withVs, WordBreak.NORMAL).toList()
        assertTrue(1 !in vsEnds, "must never break between base char and VS1")
        assertTrue(2 in vsEnds, "break after base+VS cluster (UTF-16 boundary 2) is allowed, got $vsEnds")
    }

    @Test
    fun `countIdeographGaps includes supplementary ideographs`() {
        val s = "甲" + extB1 + "乙"
        assertEquals(2, countIdeographGaps(s, 0, s.length), "two gaps around Ext B char must be counted")
        val withVs = "葛" + cp(0xFE00) + "后"
        assertEquals(1, countIdeographGaps(withVs, 0, withVs.length), "base+VS counts as one ideograph unit")
    }

    @Test
    fun `MemoizingTextMeasurer never passes half surrogates and matches cluster contract`() {
        val seen = ArrayList<String>()
        val inner = object : TextMeasurer {
            override fun width(text: String, fontSizePx: Float, letterSpacingPx: Float): Float {
                seen.add(text)
                assertTrue(Utf16Clusters.hasOnlyWellFormedSurrogates(text), "inner.width received unpaired surrogate: $text")
                val n = Utf16Clusters.countClusters(text)
                return n * fontSizePx + (n - 1) * letterSpacingPx
            }
            override fun prefixWidth(text: String, endExclusive: Int, fontSizePx: Float, letterSpacingPx: Float) =
                width(text.substring(0, endExclusive), fontSizePx, letterSpacingPx)
            override fun lineHeightPx(fontSizePx: Float) = fontSizePx * 1.5f
            override fun ascentPx(fontSizePx: Float) = fontSizePx * 1.2f
        }
        val memo = MemoizingTextMeasurer(inner)
        val text = "A" + extB1 + ivsSeq + plane3 + "Z"
        val bounds = Utf16Clusters.clusterBoundaries(text)
        for (b in bounds) {
            val n = Utf16Clusters.countClusters(text.substring(0, b))
            val expected = n * 10f + (n - 1).coerceAtLeast(0) * 2f
            assertEquals(expected, memo.prefixWidth(text, b, 10f, 2f), 0.001f, "prefixWidth at cluster boundary $b")
        }
        assertTrue(seen.isNotEmpty() && seen.all { Utf16Clusters.hasOnlyWellFormedSurrogates(it) }, "all inner.width calls well formed")
    }

    @Test
    fun `MemoizingTextMeasurer batch fill path agrees with cluster boundaries`() {
        val memo = MemoizingTextMeasurer(ClusterWidthMeasurer(em = 1f, batch = true))
        val text = "中" + extB2 + plane3 + ivsSeq
        val bounds = Utf16Clusters.clusterBoundaries(text)
        for (b in bounds) {
            val k = Utf16Clusters.countClusters(text.substring(0, b))
            val expected = k * 10f + (k - 1).coerceAtLeast(0) * 3f
            assertEquals(expected, memo.prefixWidth(text, b, 10f, 3f), 0.01f, "batch prefixWidth at $b")
        }
    }

    @Test
    fun `LayoutEngine default NORMAL BREAK_WORD never splits surrogate pairs or base plus VS`() {
        val text = ("龍" + extB1 + ivsSeq + plane3 + "風" + extB2 + "雨" + extB1 + "後").repeat(6)
        val doc = EpubDocument(
            listOf(SpineItem(index = 0, href = "c0.xhtml", blocks = listOf(TextBlock.of(text, elementIndex = 0)))),
        )
        for (colWidth in listOf(25f, 35f, 42f, 55f, 73f)) {
            val layout = LayoutEngine(MemoizingTextMeasurer(ClusterWidthMeasurer(em = 1f))).layout(
                doc,
                tokens(colWidth),
            )
            val lines = layout.lines.filter { it.text.isNotEmpty() }
            assertTrue(lines.isNotEmpty(), "must shape lines for colWidth=$colWidth")
            for (line in lines) {
                assertTrue(Utf16Clusters.hasOnlyWellFormedSurrogates(line.text), "line has unpaired surrogate at width $colWidth: ${line.text}")
                assertEquals(Utf16Clusters.snapToClusterStart(text, line.start), line.start, "line start on cluster boundary")
                assertEquals(Utf16Clusters.snapToClusterStart(text, line.end), line.end, "line end on cluster boundary")
                assertEquals(countIdeographGaps(text, line.start, line.end), line.ideographGaps, "line ideographGaps matches range")
            }
            val nonWs = lines.joinToString("") { it.text }.filterNot { it.isWhitespace() }
            assertEquals(text.filterNot { it.isWhitespace() }, nonWs, "non-whitespace text order preserved for width $colWidth")
        }
    }

    @Test
    fun `initialWordRange selects full supplementary and IVS clusters`() {
        val s = "甲" + extB1 + cp(0xE0100) + "乙" // 甲[0,1) cluster[1,5) 乙[5,6)
        for (pos in 1..4) {
            val r = SelectionGeometry.initialWordRange(s, pos)
            assertEquals(1 to 5, r, "tapping offset $pos must select the full base+IVS cluster")
        }
        assertEquals(0 to 1, SelectionGeometry.initialWordRange(s, 0))
        assertEquals(5 to 6, SelectionGeometry.initialWordRange(s, 5))
        val clamped = SelectionGeometry.clampLocalRange(s, 2, 3)
        assertTrue(clamped.first == clamped.second || Utf16Clusters.hasOnlyWellFormedSurrogates(s.substring(clamped.first, clamped.second)))
    }

    @Test
    fun `visualsForRange respects document global lineStartOf mapping across blocks`() {
        val lineA = LayoutLine(
            page = 0, column = 0, position = LayoutPosition(0, 0, 0), blockIndex = 0,
            text = "abcd", start = 0, end = 4, fontSizePx = 10f, indentPx = 0f, x = 0f, y = 0f, width = 40f,
            height = 15f, baselineY = 12f, align = TextAlign.LEFT, justifyStretchPx = 0f, wordGaps = 0, forced = false,
        )
        val lineB = lineA.copy(blockIndex = 1, text = "efgh", start = 0, end = 4, y = 20f)
        val lines = listOf(lineA, lineB)
        val starts: (LayoutLine) -> Int = { l -> if (l.blockIndex == 0) 0 else 10 }
        val measure: (LayoutLine, String) -> Float = { _, t -> t.length * 10f }
        // Global range [10, 11) targets first char of block B only, not block A whose local [0..4) would otherwise collide.
        val vis = SelectionGeometry.visualsForRange(lines, 10, 11, measure, lineStartOf = starts)
        assertTrue(vis != null, "visuals must resolve global range")
        assertEquals(1, vis!!.rects.size, "only one line should be highlighted")
        assertEquals(20f, vis.rects[0].top, 0.001f, "highlight must be on block B's line, not block A")
    }
}
