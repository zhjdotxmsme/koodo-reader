package com.koodoreader.reader.shell

import android.content.Context

/**
 * The user's custom TXT chapter-title regex (D-EDIT-01).
 *
 * Deliberately a **global** rule on Android (the desktop stores it per book
 * in `Book.parserRegex`; the Android import flow has no per-book editor yet,
 * and a reader-level rule covers the overwhelmingly common case of a whole
 * library exported with the same heading style). Blank = built-in title
 * rules; the engine already tolerates an invalid regex by falling back.
 */
class TxtChapterRules(context: Context) {

    private val sp = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var parserRegex: String
        get() = sp.getString(KEY_PARSER_REGEX, null).orEmpty()
        set(value) = sp.edit().putString(KEY_PARSER_REGEX, value.trim()).apply()

    companion object {
        const val PREFS_NAME = "txt_chapter_rules"
        const val KEY_PARSER_REGEX = "parserRegex"
    }
}
