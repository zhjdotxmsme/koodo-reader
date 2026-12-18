package com.koodoreader.engine.layout

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The prefix memo must be **invisible**: every value it returns equals what
 * the wrapped measurer would have returned, in any call order (that is what
 * lets `LayoutEngine` keep its exact break decisions).
 */
class MemoizingTextMeasurerTest {

    private val inner = TextMeasurers.MIXED

    @Test
    fun `prefix widths match the inner measurer in every order`() {
        val text = "一b一 cd 一bcd eff"
        val memo = MemoizingTextMeasurer(inner)
        val ends = listOf(1, 3, 5, 8, 11, 15, text.length, 0, 2)

        for (fontSize in listOf(17f, 23.5f)) {
            for (tracking in listOf(0f, 0.75f)) {
                // Increasing, then re-asking earlier prefixes (the engine's
                // per-line pattern: base at start, probes forward, next line).
                for (end in ends + ends) {
                    assertEquals(
                        inner.prefixWidth(text, end, fontSize, tracking),
                        memo.prefixWidth(text, end, fontSize, tracking),
                        0.0001f,
                    )
                }
            }
        }
    }

    @Test
    fun `a new string resets the memo`() {
        val memo = MemoizingTextMeasurer(inner)
        val a = "一bc d"
        val b = "different text 一"

        assertEquals(inner.prefixWidth(a, a.length, 17f, 0f), memo.prefixWidth(a, a.length, 17f, 0f), 0.0001f)
        assertEquals(inner.prefixWidth(b, 4, 17f, 0f), memo.prefixWidth(b, 4, 17f, 0f), 0.0001f)
        // Back to the first string: the memo rebuilds, still exact.
        assertEquals(inner.prefixWidth(a, 3, 17f, 0f), memo.prefixWidth(a, 3, 17f, 0f), 0.0001f)
    }

    @Test
    fun `out-of-range ends are coerced like the contract demands`() {
        val memo = MemoizingTextMeasurer(inner)
        val text = "abc 一"
        assertEquals(0f, memo.prefixWidth(text, -5, 17f, 0f), 0.0001f)
        assertEquals(
            inner.prefixWidth(text, text.length + 9, 17f, 0f),
            memo.prefixWidth(text, text.length + 9, 17f, 0f),
            0.0001f,
        )
    }

    @Test
    fun `line metrics and width delegate unchanged`() {
        val memo = MemoizingTextMeasurer(inner)
        assertEquals(inner.width("一b一", 19f, 0.5f), memo.width("一b一", 19f, 0.5f), 0.0001f)
        assertEquals(inner.lineHeightPx(19f), memo.lineHeightPx(19f), 0.0001f)
        assertEquals(inner.ascentPx(19f), memo.ascentPx(19f), 0.0001f)
    }

    @Test
    fun `memo actually skips re-measurement (probe counter)`() {
        var widthCalls = 0
        val counting = object : TextMeasurer {
            override fun width(t: String, fontSizePx: Float, letterSpacingPx: Float): Float {
                widthCalls++
                return t.length * 10f
            }

            override fun prefixWidth(t: String, endExclusive: Int, fontSizePx: Float, letterSpacingPx: Float): Float {
                // Deliberately quadratic on the inner side, like the real
                // Android measurer: every prefix call re-measures from 0.
                widthCalls += endExclusive
                return endExclusive * 10f + letterSpacingPx * (endExclusive - 1).coerceAtLeast(0)
            }

            override fun lineHeightPx(fontSizePx: Float): Float = 20f
            override fun ascentPx(fontSizePx: Float): Float = 16f
        }
        val memo = MemoizingTextMeasurer(counting)
        val text = "0123456789"

        // Warm the full prefix once...
        memo.prefixWidth(text, text.length, 17f, 1f)
        val afterWarm = widthCalls
        // ...then probe every prefix — the memo must serve them from the table.
        for (end in 0..text.length) memo.prefixWidth(text, end, 17f, 1f)
        assertEquals(afterWarm, widthCalls)
    }
}
