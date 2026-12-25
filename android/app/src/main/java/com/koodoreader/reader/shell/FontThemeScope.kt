package com.koodoreader.reader.shell

import android.content.Context
import com.koodoreader.core.designsystem.ThemeKind

/**
 * Per-theme font memory (D-LAY-07): with `ReaderSettings.fontScopedToTheme`
 * on, the chosen font belongs to the reader theme it was picked in, so
 * switching themes switches the font back.
 *
 * ## Stores involved
 *
 *  - the **mapping** `theme → fontKey` and the scope switch's synchronous
 *    mirror live in `shell_appearance` (SharedPreferences) — both are read
 *    on the theme-switch and font-save paths, which have no coroutine;
 *  - the switch's source of truth stays in the reader-settings DataStore
 *    ([ReaderSettingsStore.save] mirrors it here on every write);
 *  - restoring writes the feature prefs' `fontKey` key, which the reader
 *    already observes via its preference listener — no extra wiring to make
 *    an open reader pick the restored font up.
 *
 * All reads/writes are synchronous and cheap (one small SharedPreferences).
 */
object FontThemeScope {

    private const val PREFS = ShellAppearancePrefs.FILE_NAME
    private const val KEY_SCOPE_MIRROR = "readerFontScopedToTheme"
    private fun keyForTheme(kind: ThemeKind) = "fontForTheme.${kind.name}"

    /** Mirror hook: [ReaderSettingsStore.save] calls this with the flag it wrote. */
    fun mirrorScopeFlag(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SCOPE_MIRROR, enabled).apply()
    }

    /** Whether font-per-theme scoping is on (synchronous mirror of DataStore). */
    fun scopeEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_SCOPE_MIRROR, false)

    /**
     * Remembers [fontKey] as the font of the **current** reader theme.
     * Called by [ReaderFeaturePrefs.save] whenever typography is persisted.
     */
    fun recordFont(context: Context, fontKey: String) {
        if (!scopeEnabled(context)) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val kind = parseReaderThemeKind(prefs.getString(ShellAppearancePrefs.KEY_READER_THEME, null))
        prefs.edit().putString(keyForTheme(kind), fontKey).apply()
    }

    /**
     * Restores the font recorded for [kind]: writes it into the feature prefs
     * so the running reader (and every screen observing those prefs) picks it
     * up. A theme with no recorded font keeps the current one.
     */
    fun restoreForTheme(context: Context, kind: ThemeKind) {
        if (!scopeEnabled(context)) return
        val appearance = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val recorded = appearance.getString(keyForTheme(kind), null) ?: return
        val features = context.getSharedPreferences(ReaderFeaturePrefs.PREFS_NAME, Context.MODE_PRIVATE)
        if (features.getString(ReaderFeatureCodec.KEY_FONT, null) != recorded) {
            features.edit().putString(ReaderFeatureCodec.KEY_FONT, recorded).apply()
        }
    }

    /**
     * Applies an explicit reader-page theme pick from Settings → Appearance with
     * `fontScopedToTheme` (D-LAY-07) ordering preserved:
     *
     *  1. record/clear custom background and record the current font while the prefs
     *     still point at the **outgoing** theme (`KEY_READER_THEME` and
     *     `readerThemeFollowsApp` untouched), so neither the explicit
     *     [recordFont] call nor `featurePrefs.save`'s internal hook writes the old
     *     font into the incoming theme's bucket;
     *  2. flip `readerThemeFollowsApp` off and write the new `readerThemeKind`;
     *  3. restore the picked theme's remembered font (writes `KEY_FONT` directly,
     *     so it never re-triggers [recordFont]).
     */
    fun selectExplicitTheme(context: Context, kind: ThemeKind) {
        val prefs = ShellAppearancePrefs(context)
        try {
            val featurePrefs = ReaderFeaturePrefs(context)
            val features = featurePrefs.load()
            if (features.customBackgroundArgb != null) {
                featurePrefs.save(features.copy(customBackgroundArgb = null))
            }
            recordFont(context, features.fontKey)
            prefs.readerThemeFollowsApp = false
            prefs.readerThemeKind = kind
        } finally {
            prefs.close()
        }
        restoreForTheme(context, kind)
    }
}
