package com.koodoreader.reader.shell

import android.content.Context
import android.content.SharedPreferences

/**
 * 复习状态的持久化：每条笔记 key → `stage|dueMillis|reviews`。
 * 与阅读进度一样放 SharedPreferences，books/notes 表保持 schema.lock 冻结。
 */
class ReviewPrefs(context: Context) {

    private val sp: SharedPreferences =
        context.getSharedPreferences("review_prefs", Context.MODE_PRIVATE)

    fun loadAll(): Map<String, ReviewState> {
        val out = LinkedHashMap<String, ReviewState>()
        for ((key, raw) in sp.all) {
            if (!key.startsWith(PREFIX)) continue
            val state = ReviewCodec.decode(raw as? String) ?: continue
            out[key.removePrefix(PREFIX)] = state
        }
        return out
    }

    fun save(noteKey: String, state: ReviewState) {
        sp.edit().putString(PREFIX + noteKey, ReviewCodec.encode(state)).apply()
    }

    fun clear(noteKey: String) {
        sp.edit().remove(PREFIX + noteKey).apply()
    }

    private companion object {
        const val PREFIX = "review:"
    }
}
