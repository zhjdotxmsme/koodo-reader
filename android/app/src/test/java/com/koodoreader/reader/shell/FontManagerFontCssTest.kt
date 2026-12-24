package com.koodoreader.reader.shell

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FontManagerFontCssTest {

    @Test
    fun `font face css uses http url and correct format without file scheme`() {
        val ttf = FontManager.buildFontFaceCss("koodo_font_abc", "http://127.0.0.1:43210/fonts/koodo_font_abc.ttf", "ttf")
        assertFalse(ttf.contains("file://"), "WebView font CSS must never reference file:// URLs")
        assertTrue(ttf.contains("url('http://127.0.0.1:43210/fonts/koodo_font_abc.ttf')"))
        assertTrue(ttf.contains("format('truetype')"))
        assertTrue(ttf.contains("font-display:block"), "font-display block avoids font swap relayout jumps")
        assertFalse(ttf.contains("body, p"), "font-face helper only emits @font-face rule, not partial selectors")

        val otf = FontManager.buildFontFaceCss("koodo_font_def", "http://127.0.0.1:43210/fonts/koodo_font_def.otf", "otf")
        assertTrue(otf.contains("format('opentype')"), "OTF slices must declare opentype format rather than hardcoded truetype")
    }
}
