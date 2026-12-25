package com.koodoreader.reader.shell.org

import android.content.Context
import android.content.SharedPreferences
import com.koodoreader.reader.shell.ReaderProgressPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persistent store for book tags, reading-status overrides, booklists, tag
 * groups and profile nickname. Singleton per process so every tab observes the
 * same StateFlow and writes apply synchronously to memory + async to disk.
 */
class BookOrgStore private constructor(context: Context) {

    private val appContext: Context = context.applicationContext
    private val sp: SharedPreferences =
        appContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    private val _snapshot = MutableStateFlow(read())
    val snapshot: StateFlow<BookOrgSnapshot> = _snapshot.asStateFlow()

    @Synchronized
    private fun update(transform: (BookOrgSnapshot) -> BookOrgSnapshot) {
        val next = transform(_snapshot.value)
        val encoded = BookOrgCodec.encode(next)
        sp.edit().apply {
            for ((k, v) in encoded) putString(k, v)
        }.apply()
        _snapshot.value = next
    }

    private fun read(): BookOrgSnapshot = BookOrgCodec.decode(sp.all.mapValues { it.value as? String })

    // ── Book tags ────────────────────────────────────────────────────────────

    fun setBookTags(bookKey: String, tags: List<String>) {
        val clean = BookOrgLogic.normalizedTags(tags)
        update { s ->
            val map = LinkedHashMap(s.bookTags)
            if (clean.isEmpty()) map.remove(bookKey) else map[bookKey] = clean
            s.copy(bookTags = map, tagOrder = ensureTagsInOrder(s.tagOrder, clean))
        }
    }

    fun toggleTagForBook(bookKey: String, tag: String) {
        val t = tag.trim().removePrefix("#")
        if (t.isEmpty()) return
        update { s ->
            val current = s.bookTags[bookKey].orEmpty()
            val nextTags = if (t in current) current - t else current + t
            setBookTagsDirect(s, bookKey, nextTags)
        }
    }

    fun addTagToBooks(bookKeys: Collection<String>, tag: String) {
        val t = tag.trim().removePrefix("#")
        if (t.isEmpty() || bookKeys.isEmpty()) return
        update { s ->
            val map = LinkedHashMap(s.bookTags)
            for (k in bookKeys) {
                map[k] = BookOrgLogic.normalizedTags(map[k].orEmpty() + t)
            }
            s.copy(bookTags = map, tagOrder = ensureTagsInOrder(s.tagOrder, listOf(t)))
        }
    }

    fun removeTagFromBooks(bookKeys: Collection<String>, tag: String) {
        update { s ->
            val map = LinkedHashMap(s.bookTags)
            for (k in bookKeys) {
                val nextTags = map[k].orEmpty() - tag
                if (nextTags.isEmpty()) map.remove(k) else map[k] = nextTags
            }
            s.copy(bookTags = map)
        }
    }

    fun createTag(tag: String) {
        val t = tag.trim().removePrefix("#")
        if (t.isEmpty()) return
        update { s -> s.copy(tagOrder = ensureTagsInOrder(s.tagOrder, listOf(t))) }
    }

    fun renameTag(old: String, new: String) {
        val n = new.trim().removePrefix("#")
        if (n.isEmpty() || old == n) return
        update { s ->
            val map = LinkedHashMap<String, List<String>>()
            for ((k, tags) in s.bookTags) {
                val nextTags = BookOrgLogic.normalizedTags(tags.map { if (it == old) n else it })
                if (nextTags.isNotEmpty()) map[k] = nextTags
            }
            val order = s.tagOrder.map { if (it == old) n else it }.distinct()
            s.copy(bookTags = map, tagOrder = order)
        }
    }

    fun deleteTag(tag: String) {
        update { s ->
            val map = LinkedHashMap<String, List<String>>()
            for ((k, tags) in s.bookTags) {
                val nextTags = tags - tag
                if (nextTags.isNotEmpty()) map[k] = nextTags
            }
            s.copy(
                bookTags = map,
                tagOrder = s.tagOrder - tag,
                tagGroups = s.tagGroups.mapValues { (_, v) -> v - tag },
            )
        }
    }

    fun setNewTagOnTop(enabled: Boolean) = update { it.copy(newTagOnTop = enabled) }

    // ── Tag groups ───────────────────────────────────────────────────────────

    fun createTagGroup(name: String, tags: List<String> = emptyList()) {
        val n = name.trim()
        if (n.isEmpty()) return
        update { s -> s.copy(tagGroups = LinkedHashMap(s.tagGroups).apply { put(n, BookOrgLogic.normalizedTags(tags)) }) }
    }

    fun renameTagGroup(old: String, new: String) {
        val n = new.trim()
        if (n.isEmpty() || old == n) return
        update { s ->
            val map = LinkedHashMap<String, List<String>>()
            for ((k, v) in s.tagGroups) map[if (k == old) n else k] = v
            s.copy(tagGroups = map)
        }
    }

    fun deleteTagGroup(name: String) = update { s -> s.copy(tagGroups = s.tagGroups - name) }

    // ── Reading status overrides ─────────────────────────────────────────────

    fun setReadingStatus(bookKey: String, status: ShelfBookStatus?) {
        val previousKey = _snapshot.value.statusOverrides[bookKey]
        val now = System.currentTimeMillis()
        update { s ->
            val map = LinkedHashMap(s.statusOverrides)
            if (status == null) map.remove(bookKey) else map[bookKey] = status.key
            s.copy(statusOverrides = map)
        }
        // 新设为「读完」（旧状态非 FINISHED）时记录完成时间；markFinishedNow 只在
        // `done:` 不存在时写入，已有进度完成时间不会被覆盖。
        if (status == ShelfBookStatus.FINISHED && previousKey != ShelfBookStatus.FINISHED.key) {
            ReaderProgressPrefs(appContext).markFinishedNow(bookKey, now)
        }
    }

    fun setReadingStatusForBooks(bookKeys: Collection<String>, status: ShelfBookStatus?) {
        val previousMap = _snapshot.value.statusOverrides
        val now = System.currentTimeMillis()
        update { s ->
            val map = LinkedHashMap(s.statusOverrides)
            for (k in bookKeys) {
                if (status == null) map.remove(k) else map[k] = status.key
            }
            s.copy(statusOverrides = map)
        }
        if (status == ShelfBookStatus.FINISHED && bookKeys.isNotEmpty()) {
            val progress = ReaderProgressPrefs(appContext)
            for (k in bookKeys.distinct()) {
                if (previousMap[k] != ShelfBookStatus.FINISHED.key) {
                    progress.markFinishedNow(k, now)
                }
            }
        }
    }

    // ── Booklists (书单) ─────────────────────────────────────────────────────

    fun createBooklist(name: String, initial: List<String> = emptyList()) {
        val n = name.trim()
        if (n.isEmpty()) return
        update { s ->
            val map = LinkedHashMap(s.booklists)
            if (!map.containsKey(n)) map[n] = emptyList()
            map[n] = (map[n].orEmpty() + initial).distinct()
            s.copy(booklists = map, booklistOrder = ensureInListOrder(s.booklistOrder, n))
        }
    }

    fun renameBooklist(old: String, new: String) {
        val n = new.trim()
        if (n.isEmpty() || old == n || !sContains(old)) return
        update { s ->
            val map = LinkedHashMap<String, List<String>>()
            for ((k, v) in s.booklists) map[if (k == old) n else k] = v
            s.copy(booklists = map, booklistOrder = s.booklistOrder.map { if (it == old) n else it }.distinct())
        }
    }

    fun deleteBooklist(name: String) = update { s ->
        s.copy(booklists = s.booklists - name, booklistOrder = s.booklistOrder - name)
    }

    fun addToBooklist(name: String, bookKeys: Collection<String>) {
        val n = name.trim()
        if (n.isEmpty() || bookKeys.isEmpty()) return
        update { s ->
            val map = LinkedHashMap(s.booklists)
            map[n] = (map[n].orEmpty() + bookKeys).distinct()
            s.copy(booklists = map, booklistOrder = ensureInListOrder(s.booklistOrder, n))
        }
    }

    fun removeFromBooklist(name: String, bookKeys: Collection<String>) = update { s ->
        val map = LinkedHashMap(s.booklists)
        if (map.containsKey(name)) map[name] = map[name].orEmpty() - bookKeys.toSet()
        s.copy(booklists = map)
    }

    // ── Categories ordering (category bodies live in LibraryPrefs.shelves) ───

    fun setCategoryOrder(names: List<String>) = update { it.copy(categoryOrder = names.distinct()) }

    fun moveCategory(name: String, up: Boolean, allCategoryNames: List<String>) {
        val current = orderedCategoryNamesInternal(allCategoryNames, _snapshot.value.categoryOrder)
        val idx = current.indexOf(name)
        if (idx < 0) return
        val target = if (up) idx - 1 else idx + 1
        if (target !in current.indices) return
        val mutable = current.toMutableList()
        val tmp = mutable[idx]
        mutable[idx] = mutable[target]
        mutable[target] = tmp
        setCategoryOrder(mutable)
    }

    fun setNickname(name: String) {
        val clean = name.trim().take(24).ifBlank { "Koodo Reader" }
        update { it.copy(nickname = clean) }
    }

    /** Set local 1..5 star rating; 0 clears it back to unrated. */
    fun setBookRating(bookKey: String, stars: Int) = update { s ->
        val map = LinkedHashMap(s.bookRatings)
        if (stars <= 0) map.remove(bookKey) else map[bookKey] = stars.coerceIn(1, 5)
        s.copy(bookRatings = map)
    }

    /**
     * Remove permanently deleted books from all per-book organisation metadata
     * (tags, status overrides, ratings) and booklist memberships in ONE write.
     * Leaves tags, tag groups and booklists themselves intact for other books.
     */
    @Synchronized
    fun pruneDeletedBooks(keys: Collection<String>) {
        if (keys.isEmpty()) return
        val removedKeys = HashSet(keys)
        update { s ->
            val bookTags = LinkedHashMap(s.bookTags).apply { removedKeys.forEach { remove(it) } }
            val statusOverrides = LinkedHashMap(s.statusOverrides).apply { removedKeys.forEach { remove(it) } }
            val bookRatings = LinkedHashMap(s.bookRatings).apply { removedKeys.forEach { remove(it) } }
            val booklists = LinkedHashMap<String, List<String>>()
            for ((name, list) in s.booklists) {
                val kept = list.filterNot { it in removedKeys }
                booklists[name] = if (kept.size == list.size) list else kept
            }
            s.copy(
                bookTags = bookTags,
                statusOverrides = statusOverrides,
                bookRatings = bookRatings,
                booklists = booklists,
            )
        }
    }

    /**
     * Merge imported tag associations and tag groups in a single prefs write so
     * importing thousands of entries never loops full-prefs encodes on callers.
     *
     * @return number of NEW book–tag associations added (previously absent).
     */
    fun importTagsBatch(tagsByBook: Map<String, List<String>>, groups: Map<String, List<String>>): Int =
        importTagsBatch(tagsByBook, emptyList(), groups)

    /**
     * Same single-write batch import as [importTagsBatch] with [extraTagNames]
     * (standalone tag names that may not be attached to any book yet) included
     * in `tagOrder`.
     */
    @Synchronized
    fun importTagsBatch(
        tagsByBook: Map<String, List<String>>,
        extraTagNames: List<String>,
        groups: Map<String, List<String>>,
    ): Int {
        var addedAssociations = 0
        update { s ->
            val bookTags = LinkedHashMap(s.bookTags)
            val tagGroupMap = LinkedHashMap(s.tagGroups)
            val mergedTagNames = LinkedHashSet<String>()
            mergedTagNames.addAll(s.tagOrder)

            for ((bookKey, rawTags) in tagsByBook) {
                if (bookKey.isBlank()) continue
                val cleanTags = BookOrgLogic.normalizedTags(rawTags).filterNot { isReservedTagName(it) }
                if (cleanTags.isEmpty()) continue
                mergedTagNames.addAll(cleanTags)
                val current = bookTags[bookKey].orEmpty()
                val currentSet = HashSet(current)
                val nextList = ArrayList<String>(current.size + cleanTags.size)
                nextList.addAll(current)
                for (t in cleanTags) {
                    if (currentSet.add(t)) {
                        nextList.add(t)
                        addedAssociations++
                    }
                }
                bookTags[bookKey] = nextList
            }

            val cleanExtra = BookOrgLogic.normalizedTags(extraTagNames).filterNot { isReservedTagName(it) }
            mergedTagNames.addAll(cleanExtra)

            for ((rawGroup, rawTags) in groups) {
                val groupName = rawGroup.trim()
                if (groupName.isEmpty()) continue
                val cleanMembers = BookOrgLogic.normalizedTags(rawTags).filterNot { isReservedTagName(it) }
                mergedTagNames.addAll(cleanMembers)
                val existingMembers = tagGroupMap[groupName].orEmpty()
                val memberSet = HashSet(existingMembers)
                val nextMembers = ArrayList<String>(existingMembers.size + cleanMembers.size)
                nextMembers.addAll(existingMembers)
                for (t in cleanMembers) {
                    if (memberSet.add(t)) nextMembers.add(t)
                }
                tagGroupMap[groupName] = nextMembers
            }

            // HashSet-backed membership checks keep tagOrder merging O(N), not O(N²).
            val nextOrder = ArrayList<String>(mergedTagNames.size)
            val orderSeen = HashSet<String>(mergedTagNames.size * 2 + 1)
            for (t in s.tagOrder) if (orderSeen.add(t)) nextOrder.add(t)
            for (t in mergedTagNames) if (orderSeen.add(t)) nextOrder.add(t)

            s.copy(
                bookTags = bookTags,
                tagOrder = nextOrder,
                tagGroups = tagGroupMap,
            )
        }
        return addedAssociations
    }

    private fun sContains(name: String) = _snapshot.value.booklists.containsKey(name)

    private fun setBookTagsDirect(s: BookOrgSnapshot, bookKey: String, tags: List<String>): BookOrgSnapshot {
        val map = LinkedHashMap(s.bookTags)
        if (tags.isEmpty()) map.remove(bookKey) else map[bookKey] = tags
        return s.copy(bookTags = map, tagOrder = ensureTagsInOrder(s.tagOrder, tags))
    }

    private fun ensureTagsInOrder(order: List<String>, tags: List<String>): List<String> {
        val out = order.toMutableList()
        for (t in tags) if (t !in out) out.add(t)
        return out
    }

    private fun ensureInListOrder(order: List<String>, name: String): List<String> =
        if (name in order) order else order + name

    private fun orderedCategoryNamesInternal(categories: List<String>, savedOrder: List<String>): List<String> {
        val out = mutableListOf<String>()
        for (n in savedOrder) if (n in categories && n !in out) out.add(n)
        for (n in categories) if (n !in out) out.add(n)
        return out
    }

    companion object {
        private const val FILE_NAME = "book_org_prefs"
        @Volatile private var instance: BookOrgStore? = null

        /** Pseudo-filter names used by the UI that must never become real user tags. */
        fun isReservedTagName(name: String): Boolean =
            name == "__untagged__" || name.startsWith("__status__:")

        fun get(context: Context): BookOrgStore =
            instance ?: synchronized(this) {
                instance ?: BookOrgStore(context.applicationContext).also { instance = it }
            }
    }
}
