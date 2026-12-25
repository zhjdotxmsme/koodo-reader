package com.koodoreader.core.ui.theme

import android.app.Activity
import android.graphics.drawable.ColorDrawable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.koodoreader.core.designsystem.ShellColorPalette

val LocalKoodoShellColorScheme = staticCompositionLocalOf<ColorScheme> { koodoLightScheme() }

/**
 * Shell theme: the koodo brand palette, the shared shape/space scales and the
 * UI type scale.
 *
 * Scope — this themes the CHROME (navigation, library, notes, stats, settings).
 * The reader page keeps its own colours from `ThemeSpec`, which mirrors the
 * desktop `themeList.tsx` values so the Room / backup-zip wire format stays
 * desktop-compatible. See [ThemeSpecBridge] for the reader-page mapping; do not
 * route book text through this theme.
 *
 * Replaces the previous `shell/Theme.kt`, which hardcoded four colours and was
 * explicitly documented as a placeholder.
 */
@Suppress("DEPRECATION")
@Composable
fun KoodoTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    palette: ShellColorPalette = ShellColorPalette.DEFAULT,
    applyToWindow: Boolean = false,
    content: @Composable () -> Unit,
) {
    val target = androidx.compose.runtime.remember(darkTheme, palette) { koodoScheme(darkTheme, palette) }
    val scheme = rememberAnimatedScheme(target)
    val view = LocalView.current
    val windowBgDrawable = androidx.compose.runtime.remember { ColorDrawable() }
    if (!view.isInEditMode && applyToWindow) {
        // Keep the window background and system-bar icon colour in lockstep
        // with the animated scheme, so the fade does not leave a stale
        // platform-coloured flash behind the Compose surface.
        // IMPORTANT: reuse ONE ColorDrawable and mutate its colour in place.
        // Calling window.setBackgroundDrawable(new ColorDrawable(...)) every
        // animation frame calls requestLayout() on DecorView -> window relayout
        // -> Compose recomposition -> another setBackgroundDrawable -> an
        // unbounded 80+/sec relayout loop that never lets the theme settle.
        androidx.compose.runtime.LaunchedEffect(windowBgDrawable) {
            (view.context as? Activity)?.window?.let { w ->
                w.setBackgroundDrawable(windowBgDrawable)
                if (w.statusBarColor != android.graphics.Color.TRANSPARENT) {
                    @Suppress("DEPRECATION") w.statusBarColor = android.graphics.Color.TRANSPARENT
                }
                if (w.navigationBarColor != android.graphics.Color.TRANSPARENT) {
                    @Suppress("DEPRECATION") w.navigationBarColor = android.graphics.Color.TRANSPARENT
                }
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    if (w.isStatusBarContrastEnforced) w.isStatusBarContrastEnforced = false
                    if (w.isNavigationBarContrastEnforced) w.isNavigationBarContrastEnforced = false
                }
            }
        }
        SideEffect {
            (view.context as? Activity)?.window?.let { w ->
                val bgArgb = scheme.background.toArgb()
                if (windowBgDrawable.color != bgArgb) {
                    // ColorDrawable.setColor only invalidates (draws), never requestLayout.
                    windowBgDrawable.color = bgArgb
                }
                val lightBackground = scheme.background.luminance() > 0.5f
                WindowCompat.getInsetsController(w, view).apply {
                    if (isAppearanceLightStatusBars != lightBackground) {
                        isAppearanceLightStatusBars = lightBackground
                    }
                    if (isAppearanceLightNavigationBars != lightBackground) {
                        isAppearanceLightNavigationBars = lightBackground
                    }
                }
            }
        }
    }
    CompositionLocalProvider(
        LocalKoodoChartColors provides if (darkTheme) KoodoChartColors.dark() else KoodoChartColors.light(),
        LocalKoodoShellColorScheme provides scheme,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            shapes = KoodoShapes,
            typography = KoodoTypography,
            content = content,
        )
    }
}
