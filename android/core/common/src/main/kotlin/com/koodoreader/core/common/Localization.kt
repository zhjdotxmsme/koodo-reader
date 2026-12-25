package com.koodoreader.core.common

/**
 * Desktop-parity translation lookup. Keys are the react-i18next keys used by
 * the desktop app ("key 与桌面一致"); the lookup chain is
 * selected language → English → the key itself (desktop parity for missing
 * keys, which render as their English source text there).
 *
 * Pure JVM: catalogs are supplied by the caller (Android loads the bundled
 * asset JSONs via [FlatJson]; JVM tests build maps inline).
 */
class Localization(
    catalogs: Map<String, Map<String, String>>,
    language: String,
) {
    private val catalogs: Map<String, Map<String, String>> = catalogs
        .mapValues { it.value.toMap() }
        .toMap()

    var language: String = language
        set(value) {
            field = normalize(value)
        }

    init {
        require(catalogs.containsKey(FALLBACK_LANGUAGE) || catalogs.isNotEmpty()) {
            "catalogs must contain at least one language"
        }
        this.language = normalize(language)
    }

    /** Translate [key]; falls back to base language (e.g. `fr-FR` → `fr`), then English, then the key itself. */
    fun t(key: String): String {
        val direct = catalogs[language]?.get(key)
        if (direct != null) return direct
        val baseLanguage = language.substringBefore('-')
        if (baseLanguage != language) {
            val baseHit = catalogs[baseLanguage]?.get(key)
            if (baseHit != null) return baseHit
        }
        if (language != FALLBACK_LANGUAGE) {
            val en = catalogs[FALLBACK_LANGUAGE]?.get(key)
            if (en != null) return en
        }
        return key
    }

    /** Supported language codes present in the catalog set (e.g. "en", "zh-CN"). */
    fun availableLanguages(): List<String> = catalogs.keys.sorted()

    companion object {
        const val FALLBACK_LANGUAGE = "en"

        /**
         * BCP-47 style normalization: `"zh-cn"` / `"ZH_hant_tw"` → `"zh-CN"` / `"zh-Hant-TW"`;
         * primary subtag lowercase, 4-letter script title-cased (`Hant`/`Hans`),
         * 2-letter alpha region uppercase (`CN`/`TW`), remaining subtags lowercase.
         */
        fun normalize(raw: String): String {
            if (raw.isBlank()) return FALLBACK_LANGUAGE
            val parts = raw.trim().replace('_', '-').split('-').filter { it.isNotBlank() }
            if (parts.isEmpty()) return FALLBACK_LANGUAGE
            return parts[0].lowercase() + parts.drop(1).joinToString("") { p ->
                "-" + when {
                    p.length == 4 -> p.lowercase().replaceFirstChar { it.uppercaseChar() }
                    p.length == 2 -> p.uppercase()
                    else -> p.lowercase()
                }
            }
        }
    }
}
