package com.koodoreader.core.designsystem

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The settings codec.
 *
 * The round-trip has to survive an upgrade: a store written by an older build
 * is missing the keys that build did not have, and a store written by the
 * desktop carries that platform's spelling.
 */
class ReaderSettingsCodecTest {

    @Test
    fun `the defaults round-trip unchanged`() {
        val defaults = ReaderSettings()
        assertEquals(defaults, ReaderSettingsCodec.decode(ReaderSettingsCodec.encode(defaults)))
    }

    @Test
    fun `a fully customised settings object round-trips`() {
        val settings = ReaderSettings(
            fontFamily = "Source Han Serif",
            fontSize = 21f,
            letterSpacing = -0.05f,
            lineHeight = 1.8f,
            paragraphSpacing = 14f,
            textIndent = false,
            alignment = TextAlignMode.CENTER,
            marginTop = -20f,
            marginRight = 12f,
            marginBottom = -20f,
            marginLeft = 12f,
            twoColumn = true,
            columnGap = 28f,
            disableAuthorCss = true,
            fontScopedToTheme = true,
        )
        assertEquals(settings, ReaderSettingsCodec.decode(ReaderSettingsCodec.encode(settings)))
    }

    @Test
    fun `a store from an older build falls back to the defaults`() {
        // A build that only knew the font size.
        val decoded = ReaderSettingsCodec.decode(mapOf(ReaderSettingsCodec.KEY_FONT_SIZE to "20"))
        assertEquals(20f, decoded.fontSize)
        // Everything it did not know keeps its default.
        assertEquals(ReaderSettings().lineHeight, decoded.lineHeight)
        assertEquals(TextAlignMode.JUSTIFY, decoded.alignment)
        assertEquals(false, decoded.disableAuthorCss)
    }

    @Test
    fun `an empty store yields the defaults`() {
        assertEquals(ReaderSettings(), ReaderSettingsCodec.decode(emptyMap()))
    }

    @Test
    fun `a null font means the system font`() {
        val decoded = ReaderSettingsCodec.decode(
            ReaderSettingsCodec.encode(ReaderSettings(fontFamily = null)),
        )
        assertNull(decoded.fontFamily)
    }

    @Test
    fun `a blank font is treated as the system font`() {
        val decoded = ReaderSettingsCodec.decode(mapOf(ReaderSettingsCodec.KEY_FONT_FAMILY to "   "))
        assertNull(decoded.fontFamily)
    }

    @Test
    fun `the alignment accepts the desktop spelling and the lower-case form`() {
        assertEquals(
            TextAlignMode.CENTER,
            ReaderSettingsCodec.decode(mapOf(ReaderSettingsCodec.KEY_ALIGNMENT to "Center")).alignment,
        )
        assertEquals(
            TextAlignMode.CENTER,
            ReaderSettingsCodec.decode(mapOf(ReaderSettingsCodec.KEY_ALIGNMENT to "center")).alignment,
        )
        assertEquals(
            TextAlignMode.RIGHT,
            ReaderSettingsCodec.decode(mapOf(ReaderSettingsCodec.KEY_ALIGNMENT to "Right")).alignment,
        )
    }

    @Test
    fun `a corrupt value falls back to the default`() {
        val decoded = ReaderSettingsCodec.decode(
            mapOf(
                ReaderSettingsCodec.KEY_FONT_SIZE to "not-a-number",
                // A non-finite float must not reach the layout engine.
                ReaderSettingsCodec.KEY_LINE_HEIGHT to "NaN",
                ReaderSettingsCodec.KEY_TEXT_INDENT to "maybe",
            ),
        )
        assertEquals(ReaderSettings().fontSize, decoded.fontSize)
        assertEquals(ReaderSettings().lineHeight, decoded.lineHeight)
        assertEquals(ReaderSettings().textIndent, decoded.textIndent)
    }

    @Test
    fun `negative margins survive the round-trip`() {
        // A negative margin is what makes an edge-to-edge page; it must not be
        // clamped away on the way to storage.
        val settings = ReaderSettings(marginLeft = -40f, marginTop = -40f)
        val decoded = ReaderSettingsCodec.decode(ReaderSettingsCodec.encode(settings))
        assertEquals(-40f, decoded.marginLeft)
        assertEquals(-40f, decoded.marginTop)
        assertTrue(decoded.hasNegativeMargin)
    }

    @Test
    fun `encode writes every key decode reads`() {
        val written = ReaderSettingsCodec.encode(ReaderSettings()).keys
        assertEquals(ReaderSettingsCodec.KEYS, written)
    }
}
