package com.koodoreader.reader.shell

import android.content.Context
import android.content.SharedPreferences
import com.koodoreader.core.designsystem.ThemeKind
import com.koodoreader.core.designsystem.ThemeSpec
import com.koodoreader.core.designsystem.ShellColorPalette
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Appearance settings persistence (settings page, spec
 * `docs/superpowers/specs/2026-09-29-settings-page-design.md` §3.2/§3.3).
 *
 * Two independent knobs, stored as plain key/value:
 *  - [AppThemeMode]   — the CHROME theme (library/reader UI, KoodoTheme);
 *  - [ThemeKind]      — the READER PAGE theme (book background/text colours),
 *                       mirroring the desktop preset list; `CUSTOM` is
 *                       persisted when the desktop config says so but is not
 *                       offered by the selector yet.
 *
 * Live-switching: both values are exposed as [StateFlow]s backed by an
 * OnSharedPreferenceChangeListener, so the theme layers
 * (NativeShellActivity / ComicViewerActivity / NativeEpubScreen) recolor
 * the moment the settings page writes — no activity restart. Instances
 * share the same backing file, so a write from one is observed by all.
 *
 * Deliberately NOT Room (schema.lock stays clean) and deliberately a small
 * class like [LibraryPrefs]: parse errors degrade to the default instead of
 * ever throwing into the reader.
 */

/** App UI theme selection; `SYSTEM` = follow the platform (KoodoTheme default). */
enum class AppThemeMode { SYSTEM, LIGHT, DARK }

/** Resolves the mode to a [KoodoTheme](com.koodoreader.core.ui.theme.KoodoTheme) `darkTheme` flag. Pure, JVM-testable. */
fun AppThemeMode.darkThemeOf(systemDark: Boolean): Boolean = when (this) {
    AppThemeMode.LIGHT -> false
    AppThemeMode.DARK -> true
    AppThemeMode.SYSTEM -> systemDark
}

/** Tolerant parser: garbage/whitespace → [AppThemeMode.SYSTEM]. */
fun parseAppThemeMode(raw: String?): AppThemeMode =
    runCatching { AppThemeMode.valueOf(raw?.trim()?.uppercase().orEmpty()) }
        .getOrDefault(AppThemeMode.SYSTEM)

/** Tolerant parser: garbage/whitespace → [ThemeKind.DEFAULT]. */
fun parseReaderThemeKind(raw: String?): ThemeKind =
    runCatching { ThemeKind.valueOf(raw?.trim()?.uppercase().orEmpty()) }
        .getOrDefault(ThemeKind.DEFAULT)

/** The built-in colour preset for a selector kind (CUSTOM falls back to DEFAULT). */
fun ThemeKind.builtInPreset(): ThemeSpec = when (this) {
    ThemeKind.DEFAULT -> ThemeSpec.DEFAULT_PRESET
    ThemeKind.PROTECT_EYE -> ThemeSpec.PROTECT_EYE_PRESET
    ThemeKind.NIGHT -> ThemeSpec.NIGHT_PRESET
    ThemeKind.PAPER -> ThemeSpec.PAPER_PRESET
    ThemeKind.SEPIA -> ThemeSpec.SEPIA_PRESET
    ThemeKind.CUSTOM -> ThemeSpec.DEFAULT_PRESET
}

class ShellAppearancePrefs(context: Context) {

    private val sp: SharedPreferences =
        context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    private val modeChanges = MutableStateFlow(parseAppThemeMode(sp.getString(KEY_APP_THEME_MODE, null)))
    private val readerThemeChanges = MutableStateFlow(parseReaderThemeKind(sp.getString(KEY_READER_THEME, null)))
    private val followsAppChanges = MutableStateFlow(sp.getBoolean(KEY_READER_THEME_FOLLOWS_APP, true))
    private val accentPaletteChanges = MutableStateFlow(
        ShellColorPalette.fromNameOrDefault(sp.getString(KEY_ACCENT_PALETTE, null)),
    )

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        when (key) {
            KEY_APP_THEME_MODE -> modeChanges.value = parseAppThemeMode(prefs.getString(KEY_APP_THEME_MODE, null))
            KEY_READER_THEME -> readerThemeChanges.value =
                parseReaderThemeKind(prefs.getString(KEY_READER_THEME, null))
            KEY_READER_THEME_FOLLOWS_APP ->
                followsAppChanges.value = prefs.getBoolean(KEY_READER_THEME_FOLLOWS_APP, true)
            KEY_ACCENT_PALETTE -> accentPaletteChanges.value =
                ShellColorPalette.fromNameOrDefault(prefs.getString(KEY_ACCENT_PALETTE, null))
        }
    }

    init {
        sp.registerOnSharedPreferenceChangeListener(listener)
    }

    /** Live value for the theme layers; also the initial write-through source. */
    val appThemeModeFlow: StateFlow<AppThemeMode> = modeChanges.asStateFlow()

    /** Live value for the reader-page colour. */
    val readerThemeKindFlow: StateFlow<ThemeKind> = readerThemeChanges.asStateFlow()

    /** Live value for "reader page follows the app's light/dark mode". */
    val readerThemeFollowsAppFlow: StateFlow<Boolean> = followsAppChanges.asStateFlow()

    var appThemeMode: AppThemeMode
        get() = modeChanges.value
        set(value) = sp.edit().putString(KEY_APP_THEME_MODE, value.name).apply()

    var readerThemeKind: ThemeKind
        get() = readerThemeChanges.value
        set(value) = sp.edit().putString(KEY_READER_THEME, value.name).apply()

    /**
     * Whether the reader page follows the app's light/dark mode when the theme
     * is [ThemeKind.DEFAULT] (see [ThemeKind.resolvedForAppDark]). On by
     * default: a bright page inside a dark shell is the jarring case.
     */
    var readerThemeFollowsApp: Boolean
        get() = followsAppChanges.value
        set(value) = sp.edit().putBoolean(KEY_READER_THEME_FOLLOWS_APP, value).apply()

    /** Release the change listener (route-scoped instances). */
    fun close() {
        sp.unregisterOnSharedPreferenceChangeListener(listener)
    }

    /** Shell accent palette (「主题配色」), Reeden purple by default. */
    val accentPaletteFlow: StateFlow<ShellColorPalette> = accentPaletteChanges.asStateFlow()

    var accentPalette: ShellColorPalette
        get() = accentPaletteChanges.value
        set(value) = sp.edit().putString(KEY_ACCENT_PALETTE, value.name).apply()

    companion object {
        const val FILE_NAME = "shell_appearance"
        const val KEY_APP_THEME_MODE = "appThemeMode"
        const val KEY_READER_THEME = "readerThemeKind"
        const val KEY_READER_THEME_FOLLOWS_APP = "readerThemeFollowsApp"
        const val KEY_ACCENT_PALETTE = "accentPalette"

        /**
         * One-shot synchronous read for `attachBaseContext`, which runs before
         * any coroutine scope exists. Same file/key/tolerant parsing as the
         * instance API; no listener, no flow.
         */
        fun readAppThemeModeSync(context: Context): AppThemeMode =
            parseAppThemeMode(
                context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_APP_THEME_MODE, null),
            )

        /**
         * One-shot read of the theme inputs for render paths that must not
         * register a preference listener (they already observe the reader
         * theme flow elsewhere).
         */
        fun readReaderThemeSync(context: Context): Pair<ThemeKind, Boolean> {
            val prefs = context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            return parseReaderThemeKind(prefs.getString(KEY_READER_THEME, null)) to
                prefs.getBoolean(KEY_READER_THEME_FOLLOWS_APP, true)
        }
    }
}

/** Reader-page presets offered by the selector (CUSTOM is desktop-only for now). */
val READER_THEME_OPTIONS: List<ThemeKind> = listOf(
    ThemeKind.DEFAULT,
    ThemeKind.PROTECT_EYE,
    ThemeKind.PAPER,
    ThemeKind.SEPIA,
    ThemeKind.NIGHT,
)

/**
 * The theme actually rendered: the stored choice, resolved against the app's
 * dark mode only while [followsApp] is on.
 */
fun resolveReaderTheme(kind: ThemeKind, followsApp: Boolean, appDark: Boolean): ThemeKind =
    if (followsApp) kind.resolvedForAppDark(appDark) else kind
