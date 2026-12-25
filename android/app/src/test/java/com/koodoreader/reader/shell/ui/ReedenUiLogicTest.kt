package com.koodoreader.reader.shell.ui

import androidx.compose.ui.graphics.Color
import com.koodoreader.core.designsystem.ColorTokens
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Pure-JVM tests for ReedenUi non-Composable helpers: compact counts, note
 * excerpt fold convergence, and cover placeholder text contrast.
 */
class ReedenUiLogicTest {

    @Test
    fun `formatCompactCount uses wan and yi for Chinese`() {
        assertEquals("6216", formatCompactCount(6216L, isChinese = true))
        assertEquals("2.0万", formatCompactCount(20_000L, isChinese = true))
        assertEquals("1.2万", formatCompactCount(12_345L, isChinese = true))
        assertEquals("2.0亿", formatCompactCount(200_000_000L, isChinese = true))
        // Backward-compatible single-argument call still compiles and returns a string.
        assertTrue(formatCompactCount(123L).isNotEmpty())
    }

    @Test
    fun `formatCompactCount uses K M B for non Chinese without trailing zero`() {
        assertEquals("621", formatCompactCount(621L, isChinese = false))
        assertEquals("1K", formatCompactCount(1_000L, isChinese = false))
        assertEquals("1.2K", formatCompactCount(1_234L, isChinese = false))
        assertEquals("12.3K", formatCompactCount(12_345L, isChinese = false))
        assertEquals("1.2M", formatCompactCount(1_234_567L, isChinese = false))
        assertEquals("2M", formatCompactCount(2_000_000L, isChinese = false))
        assertEquals("3.4B", formatCompactCount(3_400_000_000L, isChinese = false))
        // No 万/亿 leaks into non-Chinese output.
        assertTrue(!formatCompactCount(12_345_678L, isChinese = false).contains("万"))
    }

    @Test
    fun `nextCollapsedLen converges monotonically and stops once fitting`() {
        // Simulated narrow column: 30 chars per line, suffix "… Expand" = 9 chars,
        // maxLines = 3 -> total budget 90 chars including suffix.
        val suffixLen = 9
        fun linesAt(len: Int): Int {
            val total = len + suffixLen
            return (total + 29) / 30
        }

        var current = 200
        var steps = 0
        val minLen = 1
        while (linesAt(current) > 3 && steps < 1000) {
            val next = nextCollapsedLen(current, linesAt(current), 3, minLen)
            assertTrue(next < current, "must strictly shrink while overflowing: current=$current next=$next")
            assertTrue(next >= minLen)
            current = next
            steps++
        }
        assertTrue(steps < 1000, "must terminate")
        assertTrue(linesAt(current) <= 3, "final candidate must fit in 3 lines (got ${linesAt(current)})")
        // Stable: once fitting, further calls do not change the value (no state loop).
        assertEquals(current, nextCollapsedLen(current, linesAt(current), 3, minLen))

        // Width change simulation: with a narrower budget the converged length must shrink
        // (monotonically further down from the previous fit), and a wider budget fits more.
        var narrow = current
        var narrowSteps = 0
        fun narrowLines(len: Int) = ((len + suffixLen) + 19) / 20
        while (narrowLines(narrow) > 3 && narrowSteps < 100) {
            narrow = nextCollapsedLen(narrow, narrowLines(narrow), 3, minLen)
            narrowSteps++
        }
        assertTrue(narrow < current, "narrower width must shrink collapsed length")
        assertTrue(narrowLines(narrow) <= 3)
        assertTrue(linesAt(current) <= 3 && narrowLines(current) > 3)
    }

    @Test
    fun `nextCollapsedLen terminates even when floor itself overflows`() {
        var current = 10
        var steps = 0
        while (steps < 50) {
            val next = nextCollapsedLen(current, lineCount = 5, maxLines = 3, minLen = 4)
            if (next == current) break
            current = next
            steps++
        }
        assertEquals(4, current)
        assertTrue(steps < 20)
    }

    @Test
    fun `initialCollapsedLenForLine reserves suffix room and stays positive`() {
        val init = initialCollapsedLenForLine(textLength = 500, lineEnd = 90, expandLabelLength = 6)
        assertTrue(init in 1..90)
        assertEquals(1, initialCollapsedLenForLine(textLength = 500, lineEnd = 2, expandLabelLength = 10))
        assertEquals(0, initialCollapsedLenForLine(textLength = 0, lineEnd = 0, expandLabelLength = 6))
    }

    @Test
    fun `all cover placeholder swatches reach WCAG AA contrast for their picked text colour`() {
        assertEquals(6, ColorTokens.COVER_PLACEHOLDERS.size)
        for (argb in ColorTokens.COVER_PLACEHOLDERS) {
            val bg = Color(argb.toInt())
            val fg = coverPlaceholderTextColor(bg)
            val ratio = contrastRatioOf(fg, bg)
            assertTrue(ratio >= 4.5f, "swatch #${argb.toString(16)} contrast was $ratio (<4.5)")
        }
        // Specific known checks: blue uses white, green uses dark ink (white was 3.81 on #6B8E23).
        assertEquals(Color.White, coverPlaceholderTextColor(Color(0xFF3A6EA5.toInt())))
        assertEquals(COVER_PLACEHOLDER_DARK_INK, coverPlaceholderTextColor(Color(0xFF6B8E23.toInt())))
        assertTrue(contrastRatioOf(Color.White, Color(0xFF6B8E23.toInt())) < 4.5f)
    }
}
