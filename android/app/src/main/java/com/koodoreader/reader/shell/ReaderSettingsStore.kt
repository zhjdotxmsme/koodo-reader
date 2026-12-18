package com.koodoreader.reader.shell

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.koodoreader.core.designsystem.ReaderSettings
import com.koodoreader.core.designsystem.ReaderSettingsCodec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * The reader's typography settings, persisted.
 *
 * ## Why DataStore and not SharedPreferences
 *
 * The specification asks for DataStore, and DataStore is the right store here:
 * reads are a `Flow`, so a setting changed on one screen reaches every reader
 * of it without a manual refresh; and writes are transactional, so a crash
 * mid-write cannot leave half a settings object behind.
 *
 * ## Why the codec is elsewhere
 *
 * [ReaderSettingsCodec] is pure JVM and unit-tested. This class only moves
 * values between it and the store — no decision logic lives here, so nothing
 * here needs a device to test.
 */
private val Context.readerSettingsDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "reader_settings")

class ReaderSettingsStore(private val context: Context) {

    /**
     * The current settings, re-emitted whenever any of them changes.
     *
     * A store that has never been written yields the defaults.
     */
    val settings: Flow<ReaderSettings> =
        context.readerSettingsDataStore.data.map { prefs ->
            val flat = HashMap<String, String?>(prefs.asMap().size)
            for ((key, value) in prefs.asMap()) {
                // Values of any other type can only come from a foreign
                // writer; they are ignored rather than crashing the reader.
                flat[key.name] = value as? String
            }
            ReaderSettingsCodec.decode(flat)
        }

    /** Read the settings once. */
    suspend fun load(): ReaderSettings = settings.first()

    /** Write the settings. */
    suspend fun save(settings: ReaderSettings) {
        val encoded = ReaderSettingsCodec.encode(settings)
        // D-LAY-07: keep the synchronous mirror of the font-scope switch in
        // sync — FontThemeScope reads it from the theme/font save paths.
        FontThemeScope.mirrorScopeFlag(
            context,
            settings.fontScopedToTheme,
        )
        context.readerSettingsDataStore.edit { prefs ->
            for ((key, value) in encoded) {
                prefs[stringPreferencesKey(key)] = value
            }
        }
    }

    /** Apply a change to the current settings and write the result. */
    suspend fun update(transform: (ReaderSettings) -> ReaderSettings): ReaderSettings {
        val next = transform(load())
        save(next)
        return next
    }
}
