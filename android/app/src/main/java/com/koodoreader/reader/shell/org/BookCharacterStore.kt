package com.koodoreader.reader.shell.org

import android.content.Context
import android.content.SharedPreferences
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.UUID

/** One character / person entry attached to a book (stored in prefs, not Room). */
data class BookCharacter(
    val id: String,
    val name: String,
    val role: String = "",
    val note: String = "",
    val relations: String = "",
)

/**
 * Pure URL-encoded row codec (`id|name|role|note|relations` per line, `\n` between rows).
 *
 * URLEncoder percent-encodes `|`, `\n` and `%` themselves, so arbitrary user text
 * (including line breaks and delimiters) round-trips without `org.json` and can
 * be unit-tested on a plain JVM. Malformed rows are skipped individually.
 */
fun encodeCharacters(characters: List<BookCharacter>): String =
    characters.joinToString("\n") { c ->
        listOf(c.id, c.name, c.role, c.note, c.relations)
            .joinToString("|") { URLEncoder.encode(it, "UTF-8") }
    }

fun decodeCharacters(raw: String?): List<BookCharacter> {
    if (raw.isNullOrBlank()) return emptyList()
    val out = ArrayList<BookCharacter>()
    val seenIds = HashSet<String>()
    for (line in raw.lineSequence()) {
        if (line.isBlank()) continue
        val parts = line.split("|")
        if (parts.size != 5) continue
        val decoded = parts.map { token ->
            runCatching { URLDecoder.decode(token, "UTF-8") }.getOrNull() ?: return@map null
        }
        if (decoded.any { it == null }) continue
        val values = decoded.filterNotNull()
        val id = values[0]
        if (id.isBlank() || !seenIds.add(id)) continue
        out.add(
            BookCharacter(
                id = id,
                name = values[1],
                role = values[2],
                note = values[3],
                relations = values[4],
            ),
        )
    }
    return out
}

/**
 * Per-book character list persistence in SharedPreferences (`book_characters_prefs`).
 */
class BookCharacterStore(context: Context) {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun list(bookKey: String): List<BookCharacter> =
        decodeCharacters(sp.getString(prefsKey(bookKey), null))

    /**
     * Insert a new character (when [BookCharacter.id] is blank or unknown to the
     * list, generating an id if needed) or replace the existing entry with the
     * same id, preserving list position on update.
     */
    fun upsert(bookKey: String, c: BookCharacter) {
        if (bookKey.isBlank()) return
        val current = list(bookKey)
        val targetId = c.id.ifBlank { UUID.randomUUID().toString() }
        val value = c.copy(id = targetId)
        val index = current.indexOfFirst { it.id == targetId }
        val next = if (index >= 0) {
            current.toMutableList().apply { set(index, value) }
        } else {
            current + value
        }
        sp.edit().putString(prefsKey(bookKey), encodeCharacters(next)).apply()
    }

    /** Convenience insert with a fresh UUID; returns the stored character. */
    fun add(
        bookKey: String,
        name: String,
        role: String = "",
        note: String = "",
        relations: String = "",
    ): BookCharacter {
        val created = BookCharacter(
            id = UUID.randomUUID().toString(),
            name = name.trim(),
            role = role.trim(),
            note = note,
            relations = relations,
        )
        if (bookKey.isNotBlank() && created.name.isNotEmpty()) upsert(bookKey, created)
        return created
    }

    fun remove(bookKey: String, id: String) {
        if (bookKey.isBlank()) return
        val next = list(bookKey).filterNot { it.id == id }
        if (next.isEmpty()) {
            sp.edit().remove(prefsKey(bookKey)).apply()
        } else {
            sp.edit().putString(prefsKey(bookKey), encodeCharacters(next)).apply()
        }
    }

    private fun prefsKey(bookKey: String): String =
        "characters:" + URLEncoder.encode(bookKey, "UTF-8")

    private companion object {
        const val PREFS_NAME = "book_characters_prefs"
    }
}
