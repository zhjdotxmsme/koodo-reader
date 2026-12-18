package com.koodoreader.reader.shell

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/** One row of the unified font picker. */
data class FontChoice(
    /** Persisted reader-settings key ("" = the platform default). */
    val key: String,
    /** Font name, shown as-is (font names are not translated). */
    val label: String,
    /** Localised section header the row belongs to. */
    val group: String,
)

/**
 * The one font list every picker shows: default, the system fonts, the fonts
 * bundled in the APK and the ones the reader imported.
 *
 * Before this, the in-reader picker listed only system fonts while Settings
 * listed only bundled + imported ones, so a font was reachable in one place or
 * the other, never both.
 */
@Composable
fun rememberFontChoices(context: Context): List<FontChoice> {
    val defaultGroup = t("Default")
    val systemGroup = t("System")
    val builtInGroup = t("Built-in")
    val importedGroup = t("Imported")
    return remember(context, defaultGroup, systemGroup, builtInGroup, importedGroup) {
        buildList {
            add(FontChoice("", defaultGroup, defaultGroup))
            FontManager.systemFonts(context).forEach {
                add(FontChoice(it.key, it.label, systemGroup))
            }
            FontCatalog.bundled.forEach {
                add(FontChoice(it.key, it.label, builtInGroup))
            }
            FontManager.installedCustom(context).forEach {
                add(FontChoice(it.id, it.label, importedGroup))
            }
        }
    }
}
