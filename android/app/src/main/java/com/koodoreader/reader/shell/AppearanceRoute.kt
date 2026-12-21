package com.koodoreader.reader.shell

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.koodoreader.core.designsystem.ColorTokens
import com.koodoreader.core.designsystem.CssColor
import com.koodoreader.core.designsystem.SpaceTokens
import com.koodoreader.core.designsystem.ThemeKind
import com.koodoreader.core.designsystem.ThemeSpec
import com.koodoreader.core.locale.ZhConvertMode
import com.koodoreader.reader.zhconvert.ZhConvertBridge
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Settings → Appearance (settings page 2026-09-29 spec §3.2).
 *
 * Two independent switches, both live: the app chrome theme (recolored by
 * NativeShellActivity / ComicViewerActivity from the same [ShellAppearancePrefs]
 * file) and the reader page theme (read by NativeEpubScreen through
 * ThemeSpecBridge). This screen only reads/writes the prefs; it owns no colour
 * logic of its own (parsing stays in `:core:designsystem`, Compose adaptation
 * stays in `:core:ui`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceRoute(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { ShellAppearancePrefs(context) }
    DisposableEffect(prefs) { onDispose { prefs.close() } }
    val appMode by prefs.appThemeModeFlow.collectAsStateWithLifecycle()
    val readerTheme by prefs.readerThemeKindFlow.collectAsStateWithLifecycle()
    val followsApp by prefs.readerThemeFollowsAppFlow.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(t("Appearance")) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = t("Back"))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = SpaceTokens.SCREEN_HORIZONTAL.dp),
        ) {
            Spacer(Modifier.height(SpaceTokens.sm.dp))

            Text(
                text = t("App theme"),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(SpaceTokens.xs.dp))
            ShellSettingsGroup {
                // The swatch on each row previews the palette that mode produces.
                // SYSTEM renders with the palette the OS currently resolves to,
                // so its preview uses the live scheme; LIGHT/DARK come straight
                // from the tokens.
                ThemeModeRow(
                    label = t("Follow OS"),
                    selected = appMode == AppThemeMode.SYSTEM,
                    background = MaterialTheme.colorScheme.background,
                    text = MaterialTheme.colorScheme.onSurface,
                    onClick = { prefs.appThemeMode = AppThemeMode.SYSTEM },
                )
                ThemeModeRow(
                    label = t("Light mode"),
                    selected = appMode == AppThemeMode.LIGHT,
                    background = Color(ColorTokens.LIGHT.background.toInt()),
                    text = Color(ColorTokens.LIGHT.onBackground.toInt()),
                    onClick = { prefs.appThemeMode = AppThemeMode.LIGHT },
                )
                ThemeModeRow(
                    label = t("Night mode"),
                    selected = appMode == AppThemeMode.DARK,
                    background = Color(ColorTokens.DARK.background.toInt()),
                    text = Color(ColorTokens.DARK.onBackground.toInt()),
                    onClick = { prefs.appThemeMode = AppThemeMode.DARK },
                )
            }

            Spacer(Modifier.height(SpaceTokens.lg.dp))

            Text(
                text = t("Reader page theme"),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(SpaceTokens.xs.dp))
            Text(
                text = t("Follows the app theme unless you pick one"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(SpaceTokens.xs.dp))
            ShellSettingsGroup {
                // The first row is "follow": in dark mode the page renders the
                // night preset, so the swatch previews exactly that.
                val followPreview = ThemeKind.DEFAULT.resolvedForAppDark(
                    appMode.darkThemeOf(androidx.compose.foundation.isSystemInDarkTheme()),
                )
                ReaderThemeRow(
                    label = t("Follow app theme"),
                    selected = followsApp,
                    preset = followPreview.builtInPreset(),
                    onClick = { prefs.readerThemeFollowsApp = true },
                )
                READER_THEME_OPTIONS.forEach { kind ->
                    ReaderThemeRow(
                        label = readerThemeLabel(kind),
                        selected = !followsApp && readerTheme == kind,
                        preset = kind.builtInPreset(),
                        onClick = {
                            // An explicit pick wins over following the app.
                            prefs.readerThemeFollowsApp = false
                            prefs.readerThemeKind = kind
                            // A custom page colour would keep overriding the
                            // picked theme on every track.
                            val featurePrefs = ReaderFeaturePrefs(context)
                            val features = featurePrefs.load()
                            if (features.customBackgroundArgb != null) {
                                featurePrefs.save(features.copy(customBackgroundArgb = null))
                            }
                            // D-LAY-07: with font-per-theme on, switch the
                            // font back to the one this theme remembers.
                            FontThemeScope.restoreForTheme(context, kind)
                        },
                    )
                }
                // OLED：纯黑页面（AMOLED 省电、对比更好）。复用已有的
                // customBackgroundArgb 覆盖机制，只在显式开启时生效。
                val featurePrefs = remember { ReaderFeaturePrefs(context) }
                var customBackground by remember {
                    mutableStateOf(featurePrefs.load().customBackgroundArgb)
                }
                ReaderThemeRow(
                    label = t("Pure black (OLED)"),
                    selected = customBackground == OLED_BLACK,
                    background = Color.Black,
                    text = Color(0xFFE3E2E6),
                    onClick = {
                        val next = if (customBackground == OLED_BLACK) null else OLED_BLACK
                        featurePrefs.save(featurePrefs.load().copy(customBackgroundArgb = next))
                        customBackground = next
                    },
                )
            }

            Spacer(Modifier.height(SpaceTokens.lg.dp))

            // ── P6 简繁转换 (t-mv0hf31y-u2jmbe) ──────────────────────────
            // Reads/writes the process-wide ZhConvertBridge (installed from
            // KoodoReaderApp.onCreate). Mode choice is persisted to DataStore
            // under the desktop-parity key `convertChinese` (see
            // com.koodoreader.core.locale.ZhConvertPrefsCodec); the layout
            // pipeline hook (PagedDocumentSession.textTransform) is re-armed
            // on every repository change by the bridge listener. While the
            // first DataStore load is still pending, the bridge reports the
            // desktop default (AUTO) — indistinguishable from "not configured".
            val zhMode = ZhConvertBridge.settings
                .collectAsStateWithLifecycle(
                    initialValue = null,
                ).value?.mode
                ?: ZhConvertMode.AUTO
            Text(
                text = t("Simplified / Traditional"),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(SpaceTokens.xs.dp))
            Text(
                text = t("Follow reader language"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(SpaceTokens.xs.dp))
            ShellSettingsGroup {
                ZhConvertMode.entries.forEach { mode ->
                    ModeRow(
                        label = zhModeLabel(mode),
                        selected = zhMode == mode,
                        onClick = { ZhConvertBridge.setMode(mode) },
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

/** 3-option mode row (selected dot), matching the reader-theme row styling. */
@Composable
private fun ModeRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = SpaceTokens.lg.dp, vertical = SpaceTokens.md.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.width(8.dp))
        androidx.compose.foundation.layout.Box(
            modifier = Modifier
                .size(12.dp)
                .background(
                    color = if (selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    shape = androidx.compose.foundation.shape.CircleShape,
                ),
        )
    }
}

@Composable
private fun zhModeLabel(mode: ZhConvertMode): String = when (mode) {
    ZhConvertMode.AUTO -> t("Auto (follow reader language)")
    ZhConvertMode.TRADITIONAL -> t("Simplified To Traditional")
    ZhConvertMode.SIMPLIFIED -> t("Traditional To Simplified")
}

/** Display name for a reader page preset; rendered through the catalogs. */
@Composable
private fun readerThemeLabel(kind: ThemeKind): String = when (kind) {
    ThemeKind.DEFAULT -> t("Default")
    ThemeKind.PROTECT_EYE -> t("Eye protection")
    ThemeKind.NIGHT -> t("Night")
    ThemeKind.PAPER -> t("Paper")
    ThemeKind.SEPIA -> t("Sepia")
    ThemeKind.CUSTOM -> t("Custom")
}

@Composable
private fun ThemeModeRow(
    label: String,
    selected: Boolean,
    background: Color,
    text: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = SpaceTokens.lg.dp, vertical = SpaceTokens.md.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemeSwatch(background = background, text = text)
        Spacer(Modifier.width(12.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.width(8.dp))
        androidx.compose.foundation.layout.Box(
            modifier = Modifier
                .size(12.dp)
                .background(
                    color = if (selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    shape = CircleShape,
                ),
        )
    }
}

@Composable
private fun ReaderThemeRow(
    label: String,
    selected: Boolean,
    preset: ThemeSpec,
    onClick: () -> Unit,
) {
    ReaderThemeRow(
        label = label,
        selected = selected,
        background = Color(CssColor.parse(preset.backgroundColor).toInt()),
        text = Color(CssColor.parse(preset.foregroundColor).toInt()),
        onClick = onClick,
    )
}

@Composable
private fun ReaderThemeRow(
    label: String,
    selected: Boolean,
    background: Color,
    text: Color,
    onClick: () -> Unit,
) {
    ThemeModeRow(label = label, selected = selected, background = background, text = text, onClick = onClick)
}

/** A little "book page" preview: background colour + two text lines. */
@Composable
private fun ThemeSwatch(background: Color, text: Color) {
    val cornerPx = with(LocalDensity.current) { 8.dp.toPx() }
    Canvas(modifier = Modifier.size(44.dp, 30.dp)) {
        drawRoundRect(color = background, size = size, cornerRadius = CornerRadius(cornerPx, cornerPx))
        drawRoundRect(
            color = text.copy(alpha = 0.75f),
            topLeft = Offset(8f, 9f),
            size = Size(28f, 3f),
            cornerRadius = CornerRadius(1.5f, 1.5f),
        )
        drawRoundRect(
            color = text.copy(alpha = 0.45f),
            topLeft = Offset(8f, 17f),
            size = Size(18f, 3f),
            cornerRadius = CornerRadius(1.5f, 1.5f),
        )
    }
}

/** OLED 纯黑页面背景（ARGB）。 */
private const val OLED_BLACK: Int = 0xFF000000.toInt()
