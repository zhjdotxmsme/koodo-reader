package com.koodoreader.reader.shell

import android.content.Context
import android.content.SharedPreferences
import com.koodoreader.core.common.FontItem
import com.koodoreader.core.common.NativeFontKeys
import org.json.JSONArray

/**
 * Native font metadata store — desktop config-key parity
 * (`fontList` + `customFonts`), so a migrated desktop config keeps working.
 * Metadata only: font bytes live in filesDir/fonts (FontManager).
 */
class FontPrefs private constructor(context: Context) {

    private val sp: SharedPreferences =
        context.getSharedPreferences("font_prefs", Context.MODE_PRIVATE)

    fun installed(): List<FontItem> {
        val raw = sp.getString(NativeFontKeys.FONT_LIST_KEY, null) ?: return emptyList()
        val mapRaw = sp.getString(NativeFontKeys.CUSTOM_FONTS_MAP, "{}") ?: "{}"
        return runCatching {
            val ids = JSONArray(raw)
            val map = org.json.JSONObject(mapRaw)
            (0 until ids.length()).mapNotNull { i ->
                val id = ids.getString(i)
                val o = map.optJSONObject(id) ?: return@mapNotNull null
                FontItem(
                    id = o.optString("id", id),
                    label = o.optString("label", id),
                    value = o.optString("value", id),
                    type = o.optString("type", "ttf"),
                )
            }
        }.getOrDefault(emptyList()).distinctBy { it.id }
    }

    fun addFont(item: FontItem) = mutate { ids, map ->
        var exists = false
        for (i in 0 until ids.length()) {
            if (ids.getString(i) == item.id) {
                exists = true
                break
            }
        }
        if (!exists) ids.put(item.id)
        map.put(
            item.id,
            org.json.JSONObject()
                .put("id", item.id).put("label", item.label)
                .put("value", item.value).put("type", item.type),
        )
        ids
    }

    fun removeFont(key: String) = mutate { ids, map ->
        map.remove(key)
        removeString(ids, key)
    }

    /** Recorded file extension (`ttf` / `otf`) for [key] in `customFonts`, or null when unknown. */
    fun extensionFor(key: String): String? = runCatching {
        val mapRaw = sp.getString(NativeFontKeys.CUSTOM_FONTS_MAP, "{}") ?: "{}"
        val o = org.json.JSONObject(mapRaw).optJSONObject(key) ?: return@runCatching null
        o.optString("type").trim().lowercase().ifBlank { null }
    }.getOrNull()

    private fun mutate(block: (JSONArray, org.json.JSONObject) -> JSONArray) {
        val ids = JSONArray(sp.getString(NativeFontKeys.FONT_LIST_KEY, null) ?: "[]")
        val map = org.json.JSONObject(sp.getString(NativeFontKeys.CUSTOM_FONTS_MAP, "{}"))
        val updatedIds = block(ids, map)
        sp.edit()
            .putString(NativeFontKeys.FONT_LIST_KEY, updatedIds.toString())
            .putString(NativeFontKeys.CUSTOM_FONTS_MAP, map.toString())
            .apply()
    }

    private fun removeString(arr: JSONArray, value: String): JSONArray {
        val existing = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) existing.add(arr.getString(i))
        val out = JSONArray()
        removeFontIdFromList(existing, value).forEach { out.put(it) }
        return out
    }

    companion object {
        @Volatile private var instance: FontPrefs? = null

        fun get(context: Context): FontPrefs =
            instance ?: synchronized(this) {
                instance ?: FontPrefs(context.applicationContext).also { instance = it }
            }
    }
}

/** Pure list transform behind `fontList` id removal; JVM-testable without org.json / Android stubs. */
internal fun removeFontIdFromList(ids: List<String>, key: String): List<String> =
    ids.filterNot { it == key }
