package com.koodoreader.reader.shell

import android.content.Context
import android.content.SharedPreferences
import com.koodoreader.core.importer.ImportStrategy
import org.json.JSONArray
import org.json.JSONObject

/**
 * Bookshelf UI-state persistence — the native counterpart of the desktop
 * config JSONs (`favoriteBooks` / `deletedBooks` / `bookSortCode` / view
 * mode). Deliberately NOT Room: the five frozen `.db` tables stay
 * schema.lock-clean, exactly like the desktop stores these lists outside
 * its databases. Cleared only when the user deletes data.
 *
 * Manual (drag) order is a native extension; the desktop sorts by config
 * codes and drags books onto shelves instead.
 */
class LibraryPrefs(context: Context) {

    private val sp: SharedPreferences =
        context.getSharedPreferences("library_prefs", Context.MODE_PRIVATE)

    // --------------------------------------------------------- sort/view

    var sortField: SortField
        get() = runCatching {
            SortField.valueOf(sp.getString(KEY_SORT_FIELD, SortField.ADDED.name)!!)
        }.getOrDefault(SortField.ADDED)
        set(value) = sp.edit().putString(KEY_SORT_FIELD, value.name).apply()

    var sortAscending: Boolean
        get() = sp.getBoolean(KEY_SORT_ASC, false)
        set(value) = sp.edit().putBoolean(KEY_SORT_ASC, value).apply()

    /**
     * The full sort chain, "FIELD:asc|FIELD:desc" (highest priority first).
     *
     * Absent (older install) means "derive from [sortField]/[sortAscending]",
     * so an upgrade keeps the sort the reader had. A chain that has collapsed
     * back to one key clears this key again, keeping the prefs minimal.
     */
    var sortChain: List<SortKey>?
        get() = sp.getString(KEY_SORT_CHAIN, null)?.let(::parseChain)
        set(value) {
            if (value.isNullOrEmpty()) {
                sp.edit().remove(KEY_SORT_CHAIN).apply()
            } else {
                sp.edit().putString(KEY_SORT_CHAIN, encodeChain(value)).apply()
            }
        }

    /** How the shelf is partitioned into sections. */
    var groupBy: GroupBy
        get() = runCatching {
            GroupBy.valueOf(sp.getString(KEY_GROUP_BY, GroupBy.NONE.name)!!)
        }.getOrDefault(GroupBy.NONE)
        set(value) = sp.edit().putString(KEY_GROUP_BY, value.name).apply()

    /**
     * The SAF tree URI of the last folder import, so the folder can be scanned
     * again without picking it from the root every time. The read permission
     * is already persisted by the import path; this only remembers WHICH tree.
     */
    var lastImportTreeUri: String?
        get() = sp.getString(KEY_LAST_IMPORT_TREE, null)
        set(value) = sp.edit().putString(KEY_LAST_IMPORT_TREE, value).apply()

    private fun parseChain(raw: String): List<SortKey>? {
        val keys = raw.split('|').mapNotNull { part ->
            val idx = part.lastIndexOf(':')
            if (idx <= 0) return@mapNotNull null
            val field = runCatching { SortField.valueOf(part.substring(0, idx)) }.getOrNull()
                ?: return@mapNotNull null
            SortKey(field, ascending = part.substring(idx + 1) == "asc")
        }
        // An unreadable or empty chain is "no chain", not "empty sort".
        return keys.takeIf { it.isNotEmpty() }
    }

    private fun encodeChain(keys: List<SortKey>): String =
        keys.joinToString("|") { "${it.field.name}:${if (it.ascending) "asc" else "desc"}" }

    var viewGrid: Boolean
        get() = sp.getBoolean(KEY_VIEW_GRID, true)
        set(value) = sp.edit().putBoolean(KEY_VIEW_GRID, value).apply()

    /**
     * The shelf view: grid (cover tiles), minimal (small covers, no text) or
     * list (rows). Stored as a string; the legacy `viewGrid`/`coverOnly`
     * booleans are migrated on first read.
     */
    var viewMode: String
        get() {
            val stored = sp.getString(KEY_VIEW_MODE, null)
            if (stored != null) return stored
            // Legacy migration: grid + coverOnly == minimal.
            val legacy = if (sp.getBoolean(KEY_VIEW_GRID, true)) {
                if (sp.getBoolean(KEY_COVER_ONLY, false)) "minimal" else "grid"
            } else {
                "list"
            }
            sp.edit().putString(KEY_VIEW_MODE, legacy).apply()
            return legacy
        }
        set(value) = sp.edit().putString(KEY_VIEW_MODE, value).apply()

    /**
     * Grid shows covers alone, without the title/author lines below them.
     *
     * A separate flag rather than a third value of [viewGrid]: it only applies
     * to the grid, and folding it in would make "list" and "compact grid"
     * mutually exclusive when they are not. Defaults to off so an existing
     * install keeps the layout it had.
     */
    var coverOnly: Boolean
        get() = sp.getBoolean(KEY_COVER_ONLY, false)
        set(value) = sp.edit().putBoolean(KEY_COVER_ONLY, value).apply()

    /** UI language: I18nState.SYSTEM or a locale code (e.g. "en", "zh-CN"). */
    var language: String
        get() = sp.getString(KEY_LANGUAGE, I18nState.SYSTEM) ?: I18nState.SYSTEM
        set(value) = sp.edit().putString(KEY_LANGUAGE, value).apply()

    // ------------------------------------------------- favorites / trash

    fun favorites(): Set<String> = stringSet(KEY_FAVORITES)
    fun setFavorites(keys: Set<String>) = sp.edit().putStringSet(KEY_FAVORITES, keys).apply()

    fun trashed(): Set<String> = stringSet(KEY_TRASHED)
    fun setTrashed(keys: Set<String>) = sp.edit().putStringSet(KEY_TRASHED, keys).apply()

    /** 置顶的书：永远排在书架最前（Reeden 的 pinned）。 */
    fun pinned(): Set<String> = stringSet(KEY_PINNED)
    fun setPinned(keys: Set<String>) = sp.edit().putStringSet(KEY_PINNED, keys).apply()

    // ── P1-7 私密书 ────────────────────────────────────────────────────────

    /** 私密书当前是否显示（默认隐藏；下拉隐藏手势/开关切换）。 */
    var showPrivate: Boolean
        get() = sp.getBoolean(KEY_SHOW_PRIVATE, false)
        set(v) = sp.edit().putBoolean(KEY_SHOW_PRIVATE, v).apply()

    /** 导入时自动设为私密（可选开关，默认关）。 */
    var autoPrivateImport: Boolean
        get() = sp.getBoolean(KEY_AUTO_PRIVATE, false)
        set(v) = sp.edit().putBoolean(KEY_AUTO_PRIVATE, v).apply()

    // ── 导入比对（对照 Reeden「导入书籍策略」）───────────────────────────

    /** 导入比对策略：内容去重（默认）/ 书名去重 / 书名覆盖。 */
    var importStrategy: ImportStrategy
        get() = runCatching {
            ImportStrategy.valueOf(
                sp.getString(KEY_IMPORT_STRATEGY, ImportStrategy.CONTENT_DEDUPE.name)!!,
            )
        }.getOrDefault(ImportStrategy.CONTENT_DEDUPE)
        set(v) = sp.edit().putString(KEY_IMPORT_STRATEGY, v.name).apply()

    /** 同名判断的自定义忽略规则（每行一个正则）。 */
    var importIgnoreRules: String
        get() = sp.getString(KEY_IMPORT_IGNORE_RULES, "").orEmpty()
        set(v) = sp.edit().putString(KEY_IMPORT_IGNORE_RULES, v).apply()

    // ------------------------------------------------------ manual order

    fun manualOrder(): List<String> {
        val raw = sp.getString(KEY_MANUAL_ORDER, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { arr.getString(it) }
        }.getOrDefault(emptyList())
    }

    fun setManualOrder(keys: List<String>) {
        val arr = JSONArray()
        keys.forEach { arr.put(it) }
        sp.edit().putString(KEY_MANUAL_ORDER, arr.toString()).apply()
    }

    // ---------------------------------------------------------- shelf groups

    /** Desktop `shelfList`: title → ordered book keys. */
    fun shelves(): Map<String, List<String>> {
        val raw = sp.getString(KEY_SHELVES, null) ?: return emptyMap()
        return runCatching {
            val o = JSONObject(raw)
            val out = LinkedHashMap<String, List<String>>()
            o.keys().forEach { title ->
                val arr = o.optJSONArray(title) ?: return@forEach
                out[title] = List(arr.length()) { i -> arr.getString(i) }
            }
            out
        }.getOrDefault(emptyMap())
    }

    fun setShelves(shelves: Map<String, List<String>>) {
        val o = JSONObject()
        shelves.forEach { (title, keys) ->
            val arr = JSONArray()
            keys.forEach { arr.put(it) }
            o.put(title, arr)
        }
        sp.edit().putString(KEY_SHELVES, o.toString()).apply()
    }

    private fun stringSet(key: String): Set<String> =
        sp.getStringSet(key, emptySet()).orEmpty().toSet()

    private companion object {
        const val KEY_SORT_FIELD = "sortField"
        const val KEY_SORT_ASC = "sortAscending"
        const val KEY_VIEW_GRID = "viewGrid"
        const val KEY_VIEW_MODE = "viewMode"
        const val KEY_COVER_ONLY = "coverOnly"
        const val KEY_SORT_CHAIN = "sortChain"
        const val KEY_GROUP_BY = "groupBy"
        const val KEY_LAST_IMPORT_TREE = "lastImportTreeUri"
        const val KEY_LANGUAGE = "language"
        const val KEY_FAVORITES = "favoriteBooks" // desktop config key parity
        const val KEY_TRASHED = "deletedBooks" // desktop config key parity
        const val KEY_PINNED = "pinnedBooks"
        const val KEY_SHOW_PRIVATE = "showPrivateBooks"
        const val KEY_AUTO_PRIVATE = "autoPrivateImport"
        const val KEY_IMPORT_STRATEGY = "importStrategy"
        const val KEY_IMPORT_IGNORE_RULES = "importIgnoreRules"
        const val KEY_MANUAL_ORDER = "manualOrder"
        const val KEY_SHELVES = "shelfList"
    }
}
