package com.koodoreader.reader.reader

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Pure-JVM tests for the P0-5 header/footer model: render rules, WPM math
 * and the persistence codec. No Android APIs anywhere in this path — that
 * is deliberate, it is what lets these rules be pinned without a device.
 */
class HeaderChromeTest {

    // -------------------------------------------------------- rendering

    @Test
    fun disabledConfigRendersEmptyLine() {
        val config = HeaderChromeConfig(
            enabled = false,
            left = listOf(HeaderVar.BOOK_TITLE, HeaderVar.PAGE),
        )
        val line = HeaderChrome.render(config, fullContext())
        assertFalse(line.left.isNotBlank() || line.right.isNotBlank())
        assertTrue(line.isBlank)
    }

    @Test
    fun variablesRenderInConfiguredOrderWithSeparator() {
        val config = HeaderChromeConfig(
            enabled = true,
            left = listOf(HeaderVar.BOOK_TITLE, HeaderVar.PAGE),
            right = listOf(HeaderVar.PAGES, HeaderVar.BATTERY),
        )
        val line = HeaderChrome.render(config, fullContext())
        assertEquals(
            "测试之书${HeaderChrome.SEPARATOR}3",
            line.left,
        )
        assertEquals(
            "12${HeaderChrome.SEPARATOR}87%",
            line.right,
        )
    }

    @Test
    fun unknownValuesDropOutWithoutLeavingHoles() {
        val config = HeaderChromeConfig(
            enabled = true,
            left = listOf(HeaderVar.PAGE, HeaderVar.CHAPTER, HeaderVar.BATTERY),
        )
        // Battery is null (platform gave nothing), page is 0 (invalid) →
        // only the chapter remains, with no separator artifacts.
        val ctx = fullContext().copy(currentPage = 0, batteryPercent = null)
        val line = HeaderChrome.render(config, ctx)
        assertEquals("第三章", line.left)
        assertEquals("", line.right)
    }

    @Test
    fun batteryOutsideRangeIsOmitted() {
        val config = HeaderChromeConfig(enabled = true, right = listOf(HeaderVar.BATTERY))
        assertEquals("", HeaderChrome.render(config, fullContext().copy(batteryPercent = 101)).right)
        assertEquals("100%", HeaderChrome.render(config, fullContext().copy(batteryPercent = 100)).right)
    }

    @Test
    fun bothSidesMayCarryEveryVariableIndependently() {
        // Spec: variables may be combined on both sides in any arrangement.
        val config = HeaderChromeConfig(
            enabled = true,
            left = listOf(HeaderVar.BOOK_TITLE, HeaderVar.CHAPTER_REMAINING),
            right = listOf(HeaderVar.CHAPTER, HeaderVar.BOOK_REMAINING),
        )
        val line = HeaderChrome.render(config, fullContext())
        val bookRemaining = ReadingPace.formatMinutes(
            ReadingPace.remainingMinutes(640_000, 400) ?: -1,
        ) // 1600 min = 26 h 40 min
        assertEquals(
            "测试之书${HeaderChrome.SEPARATOR}${ReadingPace.formatMinutes((25_000 + 399) / 400)}",
            line.left,
        )
        assertEquals("第三章${HeaderChrome.SEPARATOR}$bookRemaining", line.right)
    }

    // ------------------------------------------------ remaining time / wpm

    @Test
    fun remainingMinutesRoundsUpToWholeMinutes() {
        // 799 chars at 400 cpm: 1.9975 min → 2 whole minutes.
        assertEquals(2, ReadingPace.remainingMinutes(799, 400))
        assertEquals(1, ReadingPace.remainingMinutes(400, 400))
        assertNull(ReadingPace.remainingMinutes(0, 400))
        assertNull(ReadingPace.remainingMinutes(100, 0))
    }

    @Test
    fun formatMinutesReadsNaturally() {
        assertEquals("0 min", ReadingPace.formatMinutes(0))
        assertEquals("37 min", ReadingPace.formatMinutes(37))
        assertEquals("1 h", ReadingPace.formatMinutes(60))
        assertEquals("1 h 05 min", ReadingPace.formatMinutes(65))
        assertEquals("26 h 40 min", ReadingPace.formatMinutes(1600))
    }

    @Test
    fun defaultWpmIs400() {
        assertEquals(400, ReadingPace.DEFAULT_WPM)
        assertEquals(400, ReadingPace.DEFAULT_SOURCE.wpm())
    }

    @Test
    fun historyCorrectionAveragesAndClamps() {
        val samples = listOf(
            ReadingPace.ReadingSample(charsRead = 12_000, durationMs = 3 * 60_000L), // 4000 cpm
            ReadingPace.ReadingSample(charsRead = 1_000, durationMs = 10 * 60_000L), // 100 cpm
        )
        // (4000 + 100) / 2 = 2050 → clamped to MAX_WPM 2000.
        assertEquals(ReadingPace.MAX_WPM, ReadingPace.correctFromHistory(samples))

        val slow = listOf(
            ReadingPace.ReadingSample(charsRead = 100, durationMs = 10 * 60_000L), // 10 cpm
        )
        assertEquals(ReadingPace.MIN_WPM, ReadingPace.correctFromHistory(slow))
    }

    @Test
    fun historyCorrectionFallsBackWhenNothingUsable() {
        val garbage = listOf(
            ReadingPace.ReadingSample(0, 60_000L),
            ReadingPace.ReadingSample(500, 0L),
        )
        assertEquals(400, ReadingPace.correctFromHistory(garbage))
        assertEquals(400, ReadingPace.correctFromHistory(emptyList()))
        assertEquals(500, ReadingPace.correctFromHistory(garbage, fallback = 500))
    }

    @Test
    fun historyCorrectionMatchesTheSpecExample() {
        // 8,000 chars in 4 minutes is a 2000 cpm reader.
        val samples = listOf(ReadingPace.ReadingSample(8_000, 4 * 60_000L))
        assertEquals(2000, ReadingPace.correctFromHistory(samples))
    }

    // ------------------------------------------- remaining chars (spec item 5)

    @Test
    fun chapterRemainingShrinksWithProgress() {
        // 10,000 chars over 10 pages: every page read removes 1,000 chars.
        assertEquals(10_000, ReadingPace.charsRemainingInChapter(10_000, 0, 10))
        assertEquals(5_000, ReadingPace.charsRemainingInChapter(10_000, 5, 10))
        assertEquals(1_000, ReadingPace.charsRemainingInChapter(10_000, 9, 10))
        // Stepping a page strictly decreases the remaining chars.
        val values = (0 until 10).mapNotNull { ReadingPace.charsRemainingInChapter(10_000, it, 10) }
        assertEquals(10, values.size)
        assertEquals(values.sortedDescending(), values)
        assertTrue(values.zipWithNext().all { (a, b) -> a > b })
    }

    @Test
    fun chapterRemainingIsNullForUnusableInput() {
        assertNull(ReadingPace.charsRemainingInChapter(0, 0, 10))
        assertNull(ReadingPace.charsRemainingInChapter(10_000, 0, 0))
        assertNull(ReadingPace.charsRemainingInChapter(10_000, -1, 10))
        assertNull(ReadingPace.charsRemainingInChapter(10_000, 10, 10))
    }

    @Test
    fun bookRemainingShrinksWithProgress() {
        assertEquals(200_000, ReadingPace.charsRemainingInBook(200_000, 0, 100))
        assertEquals(100_000, ReadingPace.charsRemainingInBook(200_000, 50, 100))
        assertEquals(2_000, ReadingPace.charsRemainingInBook(200_000, 99, 100))
        assertNull(ReadingPace.charsRemainingInBook(0, 0, 100))
        assertNull(ReadingPace.charsRemainingInBook(200_000, 0, 0))
        assertNull(ReadingPace.charsRemainingInBook(200_000, 100, 100))
    }

    @Test
    fun bookRemainingOverflowIsSafe() {
        // 2,000,000 chars x a page index near the end: the product is a Long,
        // so the intermediate multiplication must not wrap.
        val remaining = ReadingPace.charsRemainingInBook(2_000_000, 1, 2)
        assertEquals(1_000_000, remaining)
    }

    @Test
    fun remainingTimeTracksProgressThroughTheHeader() {
        // End-to-end: the rendered "time left" must drop as the page advances.
        val config = HeaderChromeConfig(
            enabled = true,
            right = listOf(HeaderVar.BOOK_REMAINING),
        )
        fun render(page: Int): String {
            val ctx = fullContext().copy(
                bookCharsRemaining = ReadingPace.charsRemainingInBook(200_000, page, 100),
            )
            return HeaderChrome.render(config, ctx).right
        }
        assertEquals("8 h 20 min", render(0))   // 200,000 / 400
        assertEquals("4 h 10 min", render(50))  // 100,000 / 400
        assertEquals("5 min", render(99))       // 2,000 / 400
    }

    // ---------------------------------------------------- config + codec

    @Test
    fun sanitizedDeduplicatesAndClampsFont() {
        val config = HeaderChromeConfig(
            enabled = true,
            left = listOf(HeaderVar.PAGE, HeaderVar.PAGE, HeaderVar.BATTERY),
            right = listOf(HeaderVar.PAGES, HeaderVar.PAGES),
            fontSizeSp = 99,
        )
        val clean = config.sanitized()
        assertEquals(listOf(HeaderVar.PAGE, HeaderVar.BATTERY), clean.left)
        assertEquals(listOf(HeaderVar.PAGES), clean.right)
        assertEquals(HeaderChromeConfig.FONT_MAX_SP, clean.fontSizeSp)
    }

    @Test
    fun codecRoundTrips() {
        val config = HeaderChromeConfig(
            enabled = true,
            position = ChromePosition.BOTTOM,
            left = listOf(HeaderVar.BOOK_TITLE, HeaderVar.CHAPTER),
            right = listOf(HeaderVar.BATTERY, HeaderVar.BOOK_REMAINING),
            fontSizeSp = 15,
            verticalAlign = HeaderVerticalAlign.TOP,
        )
        assertEquals(config, HeaderChrome.Codec.decode(HeaderChrome.Codec.encode(config)))
    }

    @Test
    fun codecDropsUnknownTokensAndBadSizes() {
        // 1; top; page,notAVar,battery; 999; notAnAlign
        val decoded = HeaderChrome.Codec.decode(
            "1;top;page,notAVar,battery;;999;notAnAlign",
        )
        assertTrue(decoded.enabled)
        assertEquals(listOf(HeaderVar.PAGE, HeaderVar.BATTERY), decoded.left)
        // 999 is out of range; the codec clamps to the max instead of keeping a broken font size.
        assertEquals(HeaderChromeConfig.FONT_MAX_SP, decoded.fontSizeSp)
        assertEquals(HeaderVerticalAlign.CENTER, decoded.verticalAlign)
    }

    @Test
    fun codecToleratesLegacyAndGarbage() {
        assertEquals(HeaderChromeConfig(), HeaderChrome.Codec.decode(null))
        assertEquals(HeaderChromeConfig(), HeaderChrome.Codec.decode(""))
        assertEquals(HeaderChromeConfig(), HeaderChrome.Codec.decode("1;page"))
    }
}

private fun fullContext(): HeaderContext = HeaderContext(
    bookTitle = "测试之书",
    chapterTitle = "第三章",
    currentPage = 3,
    totalPages = 12,
    batteryPercent = 87,
    chapterCharsRemaining = 25_000,
    bookCharsRemaining = 640_000,
)
