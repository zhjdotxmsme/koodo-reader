package com.koodoreader.reader.shell

import com.koodoreader.core.designsystem.ReaderSettings
import com.koodoreader.core.designsystem.TextAlignMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The bridge between the reader's old feature state and [ReaderSettings].
 *
 * The old state stays authoritative for the values the desktop's wire format
 * carries; the new settings own the values it cannot express. Getting that
 * split wrong would either silently drop a setting or let a stale value
 * override a deliberate one.
 */
class ReaderSettingsAdapterTest {

    @Test
    fun `the feature state supplies the type settings`() {
        val features = ReaderFeatureState(
            fontScale = 1.2f,
            lineHeightRatio = 1.8f,
            letterSpacingSp = 0.05f,
            paragraphSpacingPx = 12f,
            fontKey = "MyFont",
        )
        val settings = ReaderSettingsAdapter.toSettings(features, firstLineIndent = true)

        assertEquals(ReaderFeatureCodec.fontSizePx(features), settings.fontSize)
        assertEquals(ReaderFeatureCodec.clampedLineHeight(features), settings.lineHeight)
        assertEquals(ReaderFeatureCodec.clampedLetterSpacing(features), settings.letterSpacing)
        assertEquals(ReaderFeatureCodec.clampedParagraphSpacing(features), settings.paragraphSpacing)
        assertEquals("MyFont", settings.fontFamily)
    }

    @Test
    fun `a blank font key means the system font`() {
        val settings = ReaderSettingsAdapter.toSettings(ReaderFeatureState(), false)
        assertNull(settings.fontFamily)
    }

    @Test
    fun `the first line indent comes from the chrome state`() {
        assertTrue(ReaderSettingsAdapter.toSettings(ReaderFeatureState(), true).textIndent)
        assertFalse(ReaderSettingsAdapter.toSettings(ReaderFeatureState(), false).textIndent)
    }

    @Test
    fun `the single margin fills the four sides while they are untouched`() {
        val features = ReaderFeatureState(marginHorizontalPx = 24f)
        val settings = ReaderSettingsAdapter.toSettings(features, false)
        // The old state has one margin; it fills all four sides.
        assertEquals(24f, settings.marginTop)
        assertEquals(24f, settings.marginRight)
        assertEquals(24f, settings.marginBottom)
        assertEquals(24f, settings.marginLeft)
    }

    @Test
    fun `a margin the reader set individually wins over the single one`() {
        val features = ReaderFeatureState(marginHorizontalPx = 24f)
        // Legacy stored negative margins are clamped to 0 (non-negative).
        val stored = ReaderSettings(marginLeft = -20f)
        val settings = ReaderSettingsAdapter.toSettings(features, false, stored)
        assertEquals(0f, settings.marginLeft)
        // The sides the reader did not touch still follow the old state.
        assertEquals(24f, settings.marginRight)
        assertEquals(24f, settings.marginTop)
    }

    @Test
    fun `the values the old state cannot express come from the store`() {
        val stored = ReaderSettings(
            alignment = TextAlignMode.CENTER,
            columnGap = 24f,
            disableAuthorCss = true,
            fontScopedToTheme = true,
            twoColumn = true,
        )
        val settings = ReaderSettingsAdapter.toSettings(ReaderFeatureState(), false, stored)
        assertEquals(TextAlignMode.CENTER, settings.alignment)
        assertEquals(24f, settings.columnGap)
        assertTrue(settings.disableAuthorCss)
        assertTrue(settings.fontScopedToTheme)
        assertTrue(settings.twoColumn)
    }

    @Test
    fun `two columns follow the old state's column count`() {
        val features = ReaderFeatureState(columnsPerPage = 2)
        assertTrue(ReaderSettingsAdapter.toSettings(features, false).twoColumn)
        assertFalse(
            ReaderSettingsAdapter.toSettings(ReaderFeatureState(columnsPerPage = 1), false).twoColumn,
        )
    }

    @Test
    fun `explicit zero margins are respected when margins are marked explicit`() {
        val features = ReaderFeatureState(marginHorizontalPx = 24f)
        val zero = ReaderSettings(marginTop = 0f, marginRight = 0f, marginBottom = 0f, marginLeft = 0f)
        val settings = ReaderSettingsAdapter.toSettings(features, false, zero, marginsExplicit = true)
        assertEquals(0f, settings.marginTop)
        assertEquals(0f, settings.marginRight)
        assertEquals(0f, settings.marginBottom)
        assertEquals(0f, settings.marginLeft)
    }

    @Test
    fun `mixed non-negative stored margins auto-detect explicit zeros`() {
        val features = ReaderFeatureState(marginHorizontalPx = 24f)
        val stored = ReaderSettings(marginTop = 0f, marginRight = 20f, marginBottom = 18f, marginLeft = 0f)
        val settings = ReaderSettingsAdapter.toSettings(features, false, stored)
        assertEquals(0f, settings.marginTop)
        assertEquals(20f, settings.marginRight)
        assertEquals(18f, settings.marginBottom)
        assertEquals(0f, settings.marginLeft)
    }

    @Test
    fun `the alignment maps onto the engine's enum`() {
        assertEquals(
            com.koodoreader.engine.layout.TextAlign.LEFT,
            ReaderSettingsAdapter.toLayoutAlign(ReaderSettings(alignment = TextAlignMode.LEFT)),
        )
        assertEquals(
            com.koodoreader.engine.layout.TextAlign.CENTER,
            ReaderSettingsAdapter.toLayoutAlign(ReaderSettings(alignment = TextAlignMode.CENTER)),
        )
        assertEquals(
            com.koodoreader.engine.layout.TextAlign.RIGHT,
            ReaderSettingsAdapter.toLayoutAlign(ReaderSettings(alignment = TextAlignMode.RIGHT)),
        )
        assertEquals(
            com.koodoreader.engine.layout.TextAlign.JUSTIFY,
            ReaderSettingsAdapter.toLayoutAlign(ReaderSettings(alignment = TextAlignMode.JUSTIFY)),
        )
    }
}
