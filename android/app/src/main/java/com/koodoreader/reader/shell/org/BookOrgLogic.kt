package com.koodoreader.reader.shell.org

/**
 * Pure-Kotlin organisation model & codecs for bookshelf metadata that does NOT
 * live in the Room schema (schema.lock keeps `books` frozen).
 *
 * Serialization uses percent-escaped control-character separators rather than
 * `org.json`, so every round-trip is unit-testable on a plain JVM (local unit
 * tests run with `returnDefaultValues=true`, which makes `org.json` stubs
 * silently return null/0).
 */
enum class ShelfBookStatus(val key: String, val labelKey: String) {
    UNREAD("UNREAD", "Unread"),
    READING("READING", "Reading"),
    PAUSED("PAUSED", "Paused"),
    FINISHED("FINISHED", "Finished"),
    ABANDONED("ABANDONED", "Abandoned"),
    WANT_TO_READ("WANT_TO_READ", "Want to read"),
    ;

    companion object {
        fun fromKey(raw: String?): ShelfBookStatus? =
            raw?.let { k -> entries.firstOrNull { it.key == k } }
    }
}

internal object KvCodec {
    private const val GROUP_SEP = "\u001D" // separates map entries / items
    private const val FIELD_SEP = "\u001F" // separates key from value
    private const val REC_SEP = "\u001E" // separates list items inside a value

    fun escape(s: String): String = buildString(s.length) {
        for (c in s) {
            when (c) {
                '%' -> append("%25")
                '\u001D' -> append("%1D")
                '\u001E' -> append("%1E")
                '\u001F' -> append("%1F")
                else -> append(c)
            }
        }
    }

    fun unescape(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            if (s[i] == '%' && i + 2 < s.length) {
                val hex = s.substring(i + 1, i + 3)
                val code = hex.toIntOrNull(16)
                if (code != null) {
                    sb.append(code.toChar())
                    i += 3
                    continue
                }
            }
            sb.append(s[i])
            i++
        }
        return sb.toString()
    }

    fun encodeList(list: List<String>): String =
        list.joinToString(REC_SEP) { escape(it) }

    fun decodeList(raw: String?): List<String> {
        if (raw.isNullOrEmpty()) return emptyList()
        return raw.split(REC_SEP).map { unescape(it) }.filter { it.isNotEmpty() }
    }

    fun encodeStringListMap(map: Map<String, List<String>>): String =
        map.entries.joinToString(GROUP_SEP) { (k, v) -> "${escape(k)}$FIELD_SEP${encodeList(v)}" }

    fun decodeStringListMap(raw: String?): Map<String, List<String>> {
        if (raw.isNullOrEmpty()) return emptyMap()
        val out = LinkedHashMap<String, List<String>>()
        for (entry in raw.split(GROUP_SEP)) {
            val idx = entry.indexOf(FIELD_SEP)
            if (idx <= 0) continue
            val k = unescape(entry.substring(0, idx))
            val v = decodeList(entry.substring(idx + FIELD_SEP.length))
            out[k] = v
        }
        return out
    }

    fun encodeStringMap(map: Map<String, String>): String =
        map.entries.joinToString(GROUP_SEP) { (k, v) -> "${escape(k)}$FIELD_SEP${escape(v)}" }

    fun decodeStringMap(raw: String?): Map<String, String> {
        if (raw.isNullOrEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (entry in raw.split(GROUP_SEP)) {
            val idx = entry.indexOf(FIELD_SEP)
            if (idx <= 0) continue
            out[unescape(entry.substring(0, idx))] = unescape(entry.substring(idx + FIELD_SEP.length))
        }
        return out
    }
}

data class BookOrgSnapshot(
    val bookTags: Map<String, List<String>> = emptyMap(),
    val tagOrder: List<String> = emptyList(),
    val newTagOnTop: Boolean = true,
    val tagGroups: Map<String, List<String>> = emptyMap(),
    val statusOverrides: Map<String, String> = emptyMap(),
    val booklists: Map<String, List<String>> = emptyMap(),
    val booklistOrder: List<String> = emptyList(),
    val categoryOrder: List<String> = emptyList(),
    val nickname: String = "Koodo Reader",
    /** bookKey -> 1..5 stars; missing key means unrated (未评分). */
    val bookRatings: Map<String, Int> = emptyMap(),
)

object BookOrgCodec {
    fun encode(s: BookOrgSnapshot): Map<String, String> = mapOf(
        "bookTags" to KvCodec.encodeStringListMap(s.bookTags),
        "tagOrder" to KvCodec.encodeList(s.tagOrder),
        "newTagOnTop" to s.newTagOnTop.toString(),
        "tagGroups" to KvCodec.encodeStringListMap(s.tagGroups),
        "statusOverrides" to KvCodec.encodeStringMap(s.statusOverrides),
        "booklists" to KvCodec.encodeStringListMap(s.booklists),
        "booklistOrder" to KvCodec.encodeList(s.booklistOrder),
        "categoryOrder" to KvCodec.encodeList(s.categoryOrder),
        "nickname" to KvCodec.escape(s.nickname),
        "bookRatings" to KvCodec.encodeStringMap(s.bookRatings.mapValues { it.value.toString() }),
    )

    fun decode(raw: Map<String, String?>): BookOrgSnapshot = BookOrgSnapshot(
        bookTags = KvCodec.decodeStringListMap(raw["bookTags"]),
        tagOrder = KvCodec.decodeList(raw["tagOrder"]),
        newTagOnTop = raw["newTagOnTop"]?.toBooleanStrictOrNull() ?: true,
        tagGroups = KvCodec.decodeStringListMap(raw["tagGroups"]),
        statusOverrides = KvCodec.decodeStringMap(raw["statusOverrides"]),
        booklists = KvCodec.decodeStringListMap(raw["booklists"]),
        booklistOrder = KvCodec.decodeList(raw["booklistOrder"]),
        categoryOrder = KvCodec.decodeList(raw["categoryOrder"]),
        nickname = raw["nickname"]?.let { KvCodec.unescape(it) }?.ifBlank { "Koodo Reader" } ?: "Koodo Reader",
        bookRatings = KvCodec.decodeStringMap(raw["bookRatings"])
            .mapValues { (_, v) -> v.toIntOrNull() ?: 0 }
            .filterValues { it in 1..5 },
    )
}

object BookOrgLogic {

    fun effectiveStatus(bookKey: String, snapshot: BookOrgSnapshot, fraction: Double?): ShelfBookStatus {
        ShelfBookStatus.fromKey(snapshot.statusOverrides[bookKey])?.let { return it }
        val f = fraction ?: 0.0
        return when {
            f >= 0.99 -> ShelfBookStatus.FINISHED
            f > 0.01 -> ShelfBookStatus.READING
            else -> ShelfBookStatus.UNREAD
        }
    }

    fun normalizedTags(tags: Collection<String>): List<String> =
        tags.map { it.trim().removePrefix("#") }.filter { it.isNotEmpty() }.distinct()

    fun tagCounts(bookTags: Map<String, List<String>>): Map<String, Int> {
        val out = LinkedHashMap<String, Int>()
        for (tags in bookTags.values) {
            for (tag in tags.toSet()) {
                out[tag] = (out[tag] ?: 0) + 1
            }
        }
        return out
    }

    /**
     * Tags ordered for display. [BookOrgSnapshot.tagOrder] is append-only
     * (newest tags sit at the END with the largest index), so 「新标签置顶」
     * must read `tagOrder` in DESCENDING index order; unknown tags (e.g.
     * imported straight into bookTags) go after known ones alphabetically.
     */
    fun sortedUserTags(snapshot: BookOrgSnapshot): List<Pair<String, Int>> {
        val counts = tagCounts(snapshot.bookTags)
        val allNames = (counts.keys + snapshot.tagOrder).toSet().toList()
        val orderIndex = snapshot.tagOrder.withIndex().associate { (i, t) -> t to i }
        val ordered = if (snapshot.newTagOnTop) {
            allNames.sortedWith(
                compareByDescending<String> { orderIndex[it] ?: -1 }
                    .thenByDescending { counts[it] ?: 0 }
                    .thenBy { it.lowercase() },
            )
        } else {
            allNames.sortedWith(
                compareBy<String> { orderIndex[it] ?: Int.MAX_VALUE }.thenBy { it.lowercase() },
            )
        }
        return ordered.map { it to (counts[it] ?: 0) }
    }

    fun orderedBooklists(snapshot: BookOrgSnapshot): List<Pair<String, List<String>>> {
        val seen = LinkedHashSet<String>()
        val result = ArrayList<Pair<String, List<String>>>()
        for (name in snapshot.booklistOrder) {
            if (snapshot.booklists.containsKey(name) && seen.add(name)) {
                result.add(name to snapshot.booklists[name].orEmpty())
            }
        }
        for ((name, keys) in snapshot.booklists) {
            if (seen.add(name)) result.add(name to keys)
        }
        return result
    }

    fun orderedCategoryNames(
        categories: Map<String, List<String>>,
        snapshot: BookOrgSnapshot,
        includeEmpty: Boolean = false,
    ): List<Pair<String, List<String>>> {
        val out = ArrayList<Pair<String, List<String>>>()
        val seen = LinkedHashSet<String>()
        for (name in snapshot.categoryOrder) {
            val keys = categories[name]
            if (keys != null && seen.add(name) && (includeEmpty || keys.isNotEmpty())) {
                out.add(name to keys)
            }
        }
        for ((name, keys) in categories) {
            if (seen.add(name) && (includeEmpty || keys.isNotEmpty())) out.add(name to keys)
        }
        return out
    }

    fun bookKeysWithTag(snapshot: BookOrgSnapshot, tag: String): Set<String> =
        snapshot.bookTags.filterValues { tag in it }.keys

    fun bookKeysInStatus(snapshot: BookOrgSnapshot, books: List<BookMeta>, status: ShelfBookStatus): Set<String> =
        books.filter { effectiveStatus(it.key, snapshot, it.progressFraction) == status }.map { it.key }.toSet()
}

/** Minimal book metadata needed for pure status derivation / filtering. */
data class BookMeta(val key: String, val progressFraction: Double?)
