package com.koodoreader.core.designsystem

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ThemeKindResolutionTest {

    @Test
    fun `default follows the app into dark mode`() {
        assertEquals(ThemeKind.NIGHT, ThemeKind.DEFAULT.resolvedForAppDark(appDark = true))
        assertEquals(ThemeKind.DEFAULT, ThemeKind.DEFAULT.resolvedForAppDark(appDark = false))
    }

    @Test
    fun `every preset follows the app into dark mode`() {
        for (kind in listOf(
            ThemeKind.DEFAULT, ThemeKind.PROTECT_EYE, ThemeKind.PAPER,
            ThemeKind.SEPIA, ThemeKind.NIGHT,
        )) {
            assertEquals(ThemeKind.NIGHT, kind.resolvedForAppDark(appDark = true), "$kind in dark")
            assertEquals(kind, kind.resolvedForAppDark(appDark = false), "$kind in light")
        }
    }

    @Test
    fun `custom keeps its explicit background in dark mode`() {
        assertEquals(ThemeKind.CUSTOM, ThemeKind.CUSTOM.resolvedForAppDark(appDark = true))
    }
}
