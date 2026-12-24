package com.koodoreader.core.designsystem

/**
 * Selectable shell accent palettes (「我的 → 主题配色」).
 *
 * The reader's page colours live in `ThemeSpec` and are deliberately untouched;
 * these tokens only style the app chrome (bookshelf, home, notes, stats, mine).
 * Every palette declares its own [ColorTokens] (light + dark) so the token ramp
 * stays neutral-warm/paper-like per palette without leaking brand hue into body
 * surfaces too strongly.
 */
enum class ShellColorPalette(
    val labelKey: String,
    private val lightFactory: () -> ColorTokens,
    private val darkFactory: () -> ColorTokens,
) {
    REEDEN_PURPLE(
        labelKey = "Reeden Purple",
        lightFactory = ::purpleLight,
        darkFactory = ::purpleDark,
    ),
    BRAND_BLUE(
        labelKey = "Brand Blue",
        lightFactory = ::blueLight,
        darkFactory = { tintedDark(ColorTokens.DARK, 0xFFA9CBF2, 0xFF0E2846, 0xFF1F3E63, 0xFFD9E9FC) },
    ),
    FOREST_GREEN(
        labelKey = "Forest Green",
        lightFactory = ::greenLight,
        darkFactory = { tintedDark(ColorTokens.DARK, 0xFF9FD9B8, 0xFF103223, 0xFF234E3A, 0xFFDDF4E7) },
    ),
    WARM_SEPIA(
        labelKey = "Warm Sepia",
        lightFactory = ::sepiaLight,
        darkFactory = { tintedDark(ColorTokens.DARK, 0xFFF0C39E, 0xFF3B2110, 0xFF4E301B, 0xFFFBE5D3) },
    ),
    ROSE(
        labelKey = "Rose",
        lightFactory = ::roseLight,
        darkFactory = { tintedDark(ColorTokens.DARK, 0xFFF3B0C7, 0xFF3D1122, 0xFF562036, 0xFFFCDCE8) },
    );

    fun tokens(darkTheme: Boolean): ColorTokens =
        if (darkTheme) darkFactory() else lightFactory()

    companion object {
        val DEFAULT: ShellColorPalette = REEDEN_PURPLE

        fun fromNameOrDefault(name: String?): ShellColorPalette =
            entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

private fun tintedDark(
    base: ColorTokens,
    primary: Long,
    onPrimary: Long,
    primaryContainer: Long,
    onPrimaryContainer: Long,
): ColorTokens = base.copy(
    primary = primary,
    onPrimary = onPrimary,
    primaryContainer = primaryContainer,
    onPrimaryContainer = onPrimaryContainer,
)

private fun purpleLight(): ColorTokens = ColorTokens(
    primary = 0xFF6B2D90,
    onPrimary = 0xFFFFFFFF,
    primaryContainer = 0xFFF3EAF9,
    onPrimaryContainer = 0xFF2E1242,
    secondary = 0xFF6A527B,
    onSecondary = 0xFFFFFFFF,
    secondaryContainer = 0xFFEDE5F3,
    onSecondaryContainer = 0xFF2D1E38,
    background = 0xFFFFFFFF,
    onBackground = 0xFF1C1522,
    surface = 0xFFFFFFFF,
    onSurface = 0xFF1C1522,
    surfaceContainerLowest = 0xFFFFFFFF,
    surfaceContainerLow = 0xFFF4EEF8,
    surfaceContainer = 0xFFEFE8F4,
    surfaceContainerHigh = 0xFFE8DFF0,
    surfaceContainerHighest = 0xFFE0D4EA,
    surfaceDim = 0xFFE6DEEE,
    surfaceBright = 0xFFFFFFFF,
    surfaceVariant = 0xFFF1EBF6,
    onSurfaceVariant = 0xFF5B5168,
    outlineVariant = 0xFFE7E0ED,
    outline = 0xFF7B7287,
    error = 0xFFB3261E,
    onError = 0xFFFFFFFF,
    scrim = 0xFF000000,
)

private fun purpleDark(): ColorTokens = ColorTokens(
    primary = 0xFFD4AEF7,
    onPrimary = 0xFF3A1454,
    primaryContainer = 0xFF4B256E,
    onPrimaryContainer = 0xFFF3E2FF,
    secondary = 0xFFCBBBD6,
    onSecondary = 0xFF2E2438,
    secondaryContainer = 0xFF352B40,
    onSecondaryContainer = 0xFFEFE7F7,
    background = 0xFF151218,
    onBackground = 0xFFF0EAF5,
    surface = 0xFF151218,
    onSurface = 0xFFF0EAF5,
    surfaceContainerLowest = 0xFF1D1923,
    surfaceContainerLow = 0xFF231D2C,
    surfaceContainer = 0xFF2B2336,
    surfaceContainerHigh = 0xFF342B41,
    surfaceContainerHighest = 0xFF3E334D,
    surfaceDim = 0xFF151218,
    surfaceBright = 0xFF42374F,
    surfaceVariant = 0xFF2A2334,
    onSurfaceVariant = 0xFFCBBFD6,
    outlineVariant = 0xFF342C40,
    outline = 0xFF9D91AA,
    error = 0xFFF2B8B5,
    onError = 0xFF601410,
    scrim = 0xFF000000,
)

private fun blueLight(): ColorTokens = purpleLight().copy(
    primary = 0xFF2B5B91,
    primaryContainer = 0xFFE1ECFA,
    onPrimaryContainer = 0xFF102A47,
    secondary = 0xFF47617D,
    secondaryContainer = 0xFFE4ECF5,
    onSecondaryContainer = 0xFF18293B,
    surfaceContainerLow = 0xFFF0F5FB,
    surfaceContainer = 0xFFE8F0F9,
    surfaceContainerHigh = 0xFFDDE8F5,
    surfaceContainerHighest = 0xFFD3E1F1,
    surfaceVariant = 0xFFEDF3FA,
    outlineVariant = 0xFFE3E8EF,
)

private fun greenLight(): ColorTokens = purpleLight().copy(
    primary = 0xFF2E6B4E,
    primaryContainer = 0xFFE3F3E9,
    onPrimaryContainer = 0xFF0D2C1D,
    secondary = 0xFF4A6B58,
    secondaryContainer = 0xFFE5F0E9,
    onSecondaryContainer = 0xFF152B1F,
    surfaceContainerLow = 0xFFF1F8F3,
    surfaceContainer = 0xFFE9F4ED,
    surfaceContainerHigh = 0xFFDEECE3,
    surfaceContainerHighest = 0xFFD3E5DA,
    surfaceVariant = 0xFFEDF6F0,
    outlineVariant = 0xFFE2EBE5,
)

private fun sepiaLight(): ColorTokens = purpleLight().copy(
    primary = 0xFF8A4B2A,
    primaryContainer = 0xFFF8ECE3,
    onPrimaryContainer = 0xFF381B0D,
    secondary = 0xFF7A5B44,
    secondaryContainer = 0xFFF4EADF,
    onSecondaryContainer = 0xFF2F2015,
    surfaceContainerLow = 0xFFFBF5EE,
    surfaceContainer = 0xFFF7EFE5,
    surfaceContainerHigh = 0xFFF0E6DA,
    surfaceContainerHighest = 0xFFE9DCCB,
    surfaceVariant = 0xFFFAF3EB,
    outlineVariant = 0xFFEDE4DA,
)

private fun roseLight(): ColorTokens = purpleLight().copy(
    primary = 0xFF9C3B5A,
    primaryContainer = 0xFFFCEBF0,
    onPrimaryContainer = 0xFF3C0E1E,
    secondary = 0xFF845164,
    secondaryContainer = 0xFFF7E7EC,
    onSecondaryContainer = 0xFF331724,
    surfaceContainerLow = 0xFFFDF3F6,
    surfaceContainer = 0xFFFBECEF,
    surfaceContainerHigh = 0xFFF6E2E7,
    surfaceContainerHighest = 0xFFF0D7DF,
    surfaceVariant = 0xFFFCF1F4,
    outlineVariant = 0xFFF0E3E7,
)
