package com.koodoreader.reader.epubhost

import com.koodoreader.core.designsystem.PageTransition
import com.koodoreader.core.designsystem.ReaderSettings
import com.koodoreader.core.designsystem.TextAlignMode
import com.koodoreader.core.designsystem.ThemeKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The WebView track's settings.
 *
 * The case that matters is the **negative margin**: the old code clamped the
 * margin to zero, which is exactly what made an edge-to-edge page
 * impossible — the reader could pull the margin negative and nothing
 * happened.
 */
class ReadestViewSettingsTest {

    @Test
    fun `a negative margin survives into the snapshot`() {
        val settings = ReaderSettings(marginLeft = -20f, marginTop = -20f)
        val snapshot = ReadestViewSettings.from(ThemeKind.DEFAULT, settings, density = 1f)

        assertEquals(-20, snapshot.marginLeftPx)
        assertEquals(-20, snapshot.marginTopPx)
    }

    @Test
    fun `the four margins stay independent`() {
        val settings = ReaderSettings(
            marginTop = 10f,
            marginRight = 20f,
            marginBottom = 30f,
            marginLeft = 40f,
        )
        val snapshot = ReadestViewSettings.from(ThemeKind.DEFAULT, settings, density = 1f)

        assertEquals(10, snapshot.marginTopPx)
        assertEquals(20, snapshot.marginRightPx)
        assertEquals(30, snapshot.marginBottomPx)
        assertEquals(40, snapshot.marginLeftPx)
    }

    @Test
    fun `margins are css pixels and are not multiplied by display density`() {
        val settings = ReaderSettings(marginLeft = 10f)
        val snapshot = ReadestViewSettings.from(ThemeKind.DEFAULT, settings, density = 2f)
        assertEquals(10, snapshot.marginLeftPx)
        assertFalse(snapshot.userStylesheet.contains("padding:"))
    }

    @Test
    fun `the alignment reaches the snapshot`() {
        for ((mode, css) in mapOf(
            TextAlignMode.LEFT to "left",
            TextAlignMode.RIGHT to "right",
            TextAlignMode.CENTER to "center",
            TextAlignMode.JUSTIFY to "justify",
        )) {
            val snapshot = ReadestViewSettings.from(
                ThemeKind.DEFAULT,
                ReaderSettings(alignment = mode),
            )
            assertEquals(css, snapshot.textAlign, "mode=$mode")
        }
    }

    @Test
    fun `the column gap reaches the snapshot`() {
        val settings = ReaderSettings(twoColumn = true, columnGap = 24f)
        val snapshot = ReadestViewSettings.from(ThemeKind.DEFAULT, settings, density = 1f)
        assertEquals(24.0, snapshot.columnGapPx, 0.001)
        assertEquals(2, snapshot.maxColumnCount)
    }

    @Test
    fun `the scroll flow follows the reader setting`() {
        // Regression guard: the scroll/paged switch reached the WebView track
        // as a hard-coded "true" once, so the reader could not turn pages at
        // all — every book scrolled no matter what the setting said.
        assertTrue(
            ReadestViewSettings.from(ThemeKind.DEFAULT, ReaderSettings(), scrolled = true).scrolled,
        )
        assertFalse(
            ReadestViewSettings.from(ThemeKind.DEFAULT, ReaderSettings(), scrolled = false).scrolled,
        )
    }

    @Test
    fun `a double page spread is never scrolled`() {
        // A double-page spread is a paginated layout with two columns, so the
        // scroll switch cannot win over it.
        val snapshot = ReadestViewSettings.from(
            ThemeKind.DEFAULT,
            ReaderSettings(),
            scrolled = true,
            doublePage = true,
        )
        assertFalse(snapshot.scrolled)
        assertEquals(2, snapshot.maxColumnCount)
    }

    @Test
    fun `the author css switch reaches the snapshot`() {
        val settings = ReaderSettings(disableAuthorCss = true)
        val snapshot = ReadestViewSettings.from(ThemeKind.DEFAULT, settings)
        assertTrue(snapshot.disableAuthorCss)
    }

    @Test
    fun `the page transition reaches the WebView snapshot`() {
        // The WebView track used to be stuck with foliate's own animation while
        // the native track honoured the reader's setting. The mode must reach
        // the snapshot so the bridge can set foliate's `turn-style`.
        for (mode in PageTransition.entries) {
            val snapshot = ReadestViewSettings.from(
                ThemeKind.DEFAULT,
                ReaderSettings(pageTransition = mode),
            )
            assertEquals(mode.desktopValue, snapshot.pageTransition, "mode=$mode")
        }
    }

    @Test
    fun `a fixed-layout book is not themed`() {
        val snapshot = ReadestViewSettings.from(
            ThemeKind.NIGHT,
            ReaderSettings(),
            isFixedLayout = true,
        )
        // The night theme must not reach a fixed-layout book.
        assertFalse(snapshot.isDarkMode)
        assertEquals("light", snapshot.colorScheme)
        assertFalse(snapshot.overrideColor)
    }

    @Test
    fun `a text book is themed`() {
        val snapshot = ReadestViewSettings.from(ThemeKind.NIGHT, ReaderSettings())
        assertTrue(snapshot.isDarkMode)
        assertEquals("dark", snapshot.colorScheme)
    }

    @Test
    fun `the reader's typography reaches the stylesheet`() {
        val settings = ReaderSettings(fontSize = 20f, lineHeight = 1.8f, textIndent = true)
        val snapshot = ReadestViewSettings.from(ThemeKind.DEFAULT, settings, density = 1f)

        assertTrue(snapshot.userStylesheet.contains("font-size:20px"), snapshot.userStylesheet)
        assertTrue(snapshot.userStylesheet.contains("line-height:1.8"), snapshot.userStylesheet)
        assertTrue(snapshot.userStylesheet.contains("text-indent:2em"), snapshot.userStylesheet)
    }

    @Test
    fun `defaultFontSize is independent of density so html root equals body font size`() {
        val settings = com.koodoreader.core.designsystem.ReaderSettings(fontSize = 14f, letterSpacing = 0.2f, columnGap = 24f)
        val s1 = ReadestViewSettings.from(ThemeKind.DEFAULT, settings, density = 1f)
        val s3 = ReadestViewSettings.from(ThemeKind.DEFAULT, settings, density = 3f)
        assertEquals(s1.defaultFontSize, s3.defaultFontSize, 0.0001)
        // readest-style mobile base size = defaultFontSize * 1.25 == body font-size
        assertEquals(settings.fontSize.toDouble(), s3.defaultFontSize * 1.25, 0.0001)
        assertEquals(settings.letterSpacing.toDouble(), s3.letterSpacingPx, 0.0001)
        assertEquals(settings.columnGap.toDouble(), s3.columnGapPx, 0.0001)
    }
}
