package com.koodoreader.engine.layout

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Regression tests for clause-punctuation break ends (U+3001 `、`, U+3002 `。`)
 * and em-unit consistency in column/indent quantisation.
 */
class ClausePunctuationBreakTest {

    @Test
    fun `NORMAL allows break after ideographic comma and period`() {
        assertArrayEquals(intArrayOf(1, 3, 4), breakEnds("你好、世界", WordBreak.NORMAL))
        assertArrayEquals(intArrayOf(1, 3, 4), breakEnds("你好。世界", WordBreak.NORMAL))
    }

    @Test
    fun `kinsoku still prevents break before adjacent closing punctuation`() {
        // Between `。` and `）` must not break (`）` cannot start a line).
        assertArrayEquals(intArrayOf(3), breakEnds("好。）下", WordBreak.NORMAL))
        assertArrayEquals(intArrayOf(2), breakEnds("好。（世", WordBreak.NORMAL))
    }

    @Test
    fun `KEEP_ALL keeps clause punctuation glued and BREAK_ALL honours kinsoku`() {
        assertArrayEquals(IntArray(0), breakEnds("你好、世界", WordBreak.KEEP_ALL))
        val all = breakEnds("好。", WordBreak.BREAK_ALL)
        // End of text only: break between `好` and `。` would start `。` on a new line.
        assertArrayEquals(intArrayOf(2), all)
    }

    @Test
    fun `clause break after dunhao lets Latin mixed line fill column without huge space stretch`() {
        val cp = { v: Int -> String(Character.toChars(v)) }
        val text = "Ext A：䶮㐂䨻（䶮 yǎn、㐂、䨻 bèng）"
        val doc = EpubDocument(
            listOf(SpineItem(index = 0, href = "c.xhtml", blocks = listOf(TextBlock.of(text, elementIndex = 0)))),
        )
        // Measurer mimics AndroidTextMeasurer: Han em = fontSizePx * 3, Latin narrower.
        val measurer = object : TextMeasurer {
            override fun width(text: String, fontSizePx: Float, letterSpacingPx: Float): Float {
                var w = 0f
                var first = true
                for (ch in text) {
                    if (!first) w += letterSpacingPx
                    first = false
                    w += if (ch.code >= 0x2e80) fontSizePx * 3f else fontSizePx * 1.3f
                }
                return w
            }
            override fun prefixWidth(text: String, endExclusive: Int, fontSizePx: Float, letterSpacingPx: Float): Float =
                width(text.substring(0, endExclusive.coerceIn(0, text.length)), fontSizePx, letterSpacingPx)
            override fun emAdvancePx(fontSizePx: Float): Float = fontSizePx * 3f
            override fun lineHeightPx(fontSizePx: Float): Float = fontSizePx * 3.6f
            override fun ascentPx(fontSizePx: Float): Float = fontSizePx * 2.8f
        }
        val options = PaginatorOptions(fontSizePx = 24.5f)
        val tokens = LayoutTokens(
            viewportWidthPx = 1080f,
            viewportHeightPx = 1800f,
            marginLeftPx = 100f,
            marginRightPx = 100f,
            fontSizePx = 24.5f,
            emSizePx = measurer.emAdvancePx(24.5f),
            lineHeightMultiple = 1.6f,
            textAlign = TextAlign.JUSTIFY,
            textJustify = TextJustify.INTER_IDEOGRAPH,
            quantizeColumnToCells = true,
            firstLineIndentPx = 0f,
        )
        // Column width must be a whole number of physical em cells (73.5px), not sp cells (24.5px).
        val colW = tokens.columnWidthPx(1)
        val cells = colW / measurer.emAdvancePx(24.5f)
        assertTrue(kotlin.math.abs(cells - kotlin.math.round(cells)) < 0.01f, "colW $colW not multiple of em cell")

        val layout = LayoutEngine(measurer, options).layout(doc, tokens)
        val nonLast = layout.lines.dropLast(1)
        // Every non-last line must carry a reasonable slack-to-stretch ratio: with the
        // missing `、` break fixed, line 1 breaks after `yǎn、` instead of stretching `Ext `.
        assertTrue(layout.lines.first().text.contains("yǎn、"), "line 1 should reach yǎn、: " + layout.lines.map { it.text })
        for (l in nonLast) {
            assertTrue(l.justifyStretchPx <= l.width * 0.35f + 30f,
                "excessive justification stretch ${l.justifyStretchPx} on '${l.text}'")
        }
    }
}
