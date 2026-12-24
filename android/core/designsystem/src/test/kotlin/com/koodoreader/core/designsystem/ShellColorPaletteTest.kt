package com.koodoreader.core.designsystem

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ShellColorPaletteTest {

    @Test
    fun `every palette passes opacity and WCAG contrast checks in light and dark`() {
        for (palette in ShellColorPalette.entries) {
            for (dark in listOf(false, true)) {
                val t = palette.tokens(dark)
                val label = "${palette.name}(dark=$dark)"
                assertTrue(t.requireOpaque().isEmpty(), "$label non-opaque: ${t.requireOpaque()}")
                for ((name, fg, bg) in ColorTokens.textPairs(t)) {
                    val ratio = Contrast.ratio(fg, bg)
                    assertTrue(
                        ratio >= Contrast.TEXT_MIN_RATIO,
                        "$label $name contrast $ratio < ${Contrast.TEXT_MIN_RATIO}",
                    )
                }
                for ((name, fg, bg) in ColorTokens.accentPairs(t)) {
                    val ratio = Contrast.ratio(fg, bg)
                    assertTrue(
                        ratio >= Contrast.ACCENT_MIN_RATIO,
                        "$label $name contrast $ratio < ${Contrast.ACCENT_MIN_RATIO}",
                    )
                }
            }
        }
    }

    @Test
    fun `purple is the default palette`() {
        assertTrue(ShellColorPalette.DEFAULT == ShellColorPalette.REEDEN_PURPLE)
        assertTrue(ShellColorPalette.fromNameOrDefault("garbage") == ShellColorPalette.REEDEN_PURPLE)
    }
}
