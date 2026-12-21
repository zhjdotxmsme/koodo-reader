package com.koodoreader.reader.shell

/**
 * Pure bookshelf logic (no Android imports — covered by local JVM tests).
 *
 * Semantics mirror the desktop manager:
 *  - trash = the `deletedBooks` config list (SOFT delete; the books row stays
 *    in the DB until 彻底删除/purge), see src/utils/reader/bookDrag.ts;
 *  - favoriting a trashed book restores it (and trashing removes favorite);
 *  - `ADDED` order uses the book key: `buildBookKey` = timestamp + random, so
 *    lexicographic key order == chronological creation order.
 */
data class SortableBook(
    val key: String,
    val name: String?,
    val author: String?,
    val format: String?,
    val size: Long? = null,
    /** Reading progress 0..1, or null when the book was never opened. */
    val progressFraction: Float? = null,
    /** Only used by the fielded search (`publisher:`); not a sort key. */
    val publisher: String? = null,
    /** Only used by the fielded search (`description:`); not a sort key. */
    val description: String? = null,
)

/** [labelKey] is the desktop i18n key (react-i18next parity, see en.json). */
enum class SortField(val labelKey: String) {
    MANUAL("Manual"),
    NAME("Name"),
    AUTHOR("Author"),
    FORMAT("Format"),
    ADDED("Sort by Date"),
    LAST_READ("Recently read"),
    SIZE("File size"),
    PROGRESS("Reading progress"),
}

data class SortSpec(val field: SortField, val ascending: Boolean) {
    companion object {
        val DEFAULT = SortSpec(SortField.ADDED, ascending = false)
    }
}

/**
 * One key of a multi-key sort.
 *
 * The desktop and readest both let a reader say "sort by author, then by
 * title" — one field is never enough once a library has two books by the same
 * author. [SortSpec] stays as the single-key form (it is what the prefs layer
 * stores and what the flat sort sheet edits); this is the chain that runs when
 * the reader has built one up.
 */
data class SortKey(val field: SortField, val ascending: Boolean)

/**
 * A whole sort: an ordered list of keys, highest priority first.
 *
 * Mirrors readest's `librarySortOrder: LibrarySortCriterion[]`, where the
 * comparator walks the list and the first non-zero comparison wins
 * (`createBookSorter` in its `libraryUtils.ts`). A single-key chain is exactly
 * the old behaviour, so [SortOrder.of] converts a [SortSpec] losslessly.
 */
data class SortOrder(val keys: List<SortKey>) {
    /** True when this chain can be expressed as the single [SortSpec] the prefs store. */
    val single: SortSpec?
        get() = keys.singleOrNull()?.let { SortSpec(it.field, it.ascending) }

    companion object {
        fun of(spec: SortSpec): SortOrder = SortOrder(listOf(SortKey(spec.field, spec.ascending)))
    }
}

/**
 * How the shelf is partitioned into sections.
 *
 * readest offers group / series / author / tag / subject / status
 * (`LibraryGroupByType`). Only author and format are possible here: `books` is
 * frozen by schema.lock and carries no series, tag or subject column, so those
 * dimensions have nothing to read. Status is deliberately absent too — it is
 * already the reading-status filter, and doing it twice would leave two
 * controls that both partition the shelf.
 */
enum class GroupBy(val labelKey: String) {
    NONE("No grouping"),
    AUTHOR("Author"),
    FORMAT("Format"),
}

/** One labelled section of the shelf; [label] is null for the ungrouped bucket. */
data class BookGroup(
    val key: String,
    val label: String?,
    val books: List<SortableBook>,
)

/** Result of a trash/favorite transition (mirrors bookDrag.ts counters). */
data class ShelfTransition(
    val trashed: Set<String>,
    val favorites: Set<String>,
    val changed: Int,
)

object LibraryLogic {

    // ------------------------------------------------------------- sorting

    /**
     * Keys of [books] ordered by [spec]. `MANUAL` follows [manualOrder]
     * (unknown keys appended chronologically); every other field falls back
     * to the book key for stable ties.
     */
    fun sortedKeys(
        books: List<SortableBook>,
        spec: SortSpec,
        manualOrder: List<String> = emptyList(),
        recentMillis: Map<String, Long> = emptyMap(),
    ): List<String> = sortedKeysByOrder(
        books,
        SortOrder.of(spec),
        manualOrder,
        recentMillis,
    )

    /**
     * Keys of [books] ordered by a chain of keys, first key highest priority.
     *
     * This is readest's `createBookSorter` rule: walk the criteria in order and
     * let the FIRST non-zero comparison decide, falling through to the next key
     * only on a tie. A one-key chain therefore behaves exactly like the old
     * single-field sort, which is what makes the change safe for every existing
     * caller and test.
     */
    /**
     * 置顶优先：把 [pinned] 中的 key 提到最前，两组内部各自保持原顺序。
     * 置顶是“位置”语义，不参与排序字段的比较。
     */
    fun pinnedFirst(keys: List<String>, pinned: Set<String>): List<String> {
        if (pinned.isEmpty()) return keys
        val top = keys.filter { it in pinned }
        val rest = keys.filterNot { it in pinned }
        return top + rest
    }

    fun sortedKeysByOrder(
        books: List<SortableBook>,
        order: SortOrder,
        manualOrder: List<String> = emptyList(),
        recentMillis: Map<String, Long> = emptyMap(),
    ): List<String> {
        if (order.keys.isEmpty()) return books.asSortingBase().map { it.key }
        val base = books.asSortingBase()
        val byCriterion = order.keys
            .map { keyComparator(it, manualOrder, recentMillis) }
            .reduceOrNull { acc, next -> acc.then(next) }
        // The book key is the final, always-decidable tiebreak, appended LAST so
        // the chain's own keys keep priority. Without it a chain that ties on
        // every key would inherit whatever order the upstream list happened to
        // be in, so two runs could disagree.
        val chain = byCriterion
            ?.then(compareBy<SortableBook> { it.key })
            ?: compareBy<SortableBook> { it.key }
        return base.sortedWith(chain).map { it.key }
    }

    /**
     * The comparator for one sort key, ignoring ties.
     *
     * `MANUAL` is not a comparison of a book property but of a stored position,
     * so it needs the order list; everything else reads a property.
     */
    private fun keyComparator(
        key: SortKey,
        manualOrder: List<String>,
        recentMillis: Map<String, Long>,
    ): Comparator<SortableBook> = when (key.field) {
        SortField.MANUAL -> {
            val index = manualOrder.withIndex().associate { (i, k) -> k to i }
            Comparator { a, b ->
                // Unknown keys go last; equal positions then rely on the chain's
                // final book-key tiebreak.
                (index[a.key] ?: Int.MAX_VALUE).compareTo(index[b.key] ?: Int.MAX_VALUE)
            }
        }
        SortField.NAME -> textComparator(key.ascending) { it.name }
        SortField.AUTHOR -> textComparator(key.ascending) { it.author }
        SortField.FORMAT -> textComparator(key.ascending) { it.format?.lowercase() }
        SortField.ADDED -> {
            // key starts with the creation timestamp → lexicographic works
            val c = compareBy<SortableBook> { it.key }
            if (key.ascending) c else c.reversed()
        }
        SortField.LAST_READ -> {
            // Desktop parity (`handleFetchBooks`, sortField "recentRead"):
            // the most recently read book comes FIRST, and a book that was
            // never opened goes LAST. `ascending` reverses that whole list,
            // which is what the desktop's "Ascend" toggle does.
            //
            // Never-read books get Long.MIN_VALUE so they share a bucket and
            // land at the end; they must not be mixed in with the books that
            // were read long ago, or the order reads as random.
            val c = compareByDescending<SortableBook> {
                recentMillis[it.key] ?: Long.MIN_VALUE
            }
            if (key.ascending) c.reversed() else c
        }
        SortField.SIZE -> longComparator(key.ascending) { it.size }
        SortField.PROGRESS -> {
            // Progress is a fraction; a book never opened counts as 0, the same
            // as the desktop (`locationObj[obj].percentage || 0`).
            Comparator { a, b ->
                val pa = a.progressFraction ?: 0f
                val pb = b.progressFraction ?: 0f
                val c = pa.compareTo(pb)
                if (key.ascending) c else -c
            }
        }
    }

    /** Ordered [books] according to [orderedKeys] (unknown keys keep list order at the end). */
    fun applyOrder(books: List<SortableBook>, orderedKeys: List<String>): List<SortableBook> {
        val byKey = books.associateBy { it.key }
        val seen = HashSet<String>()
        val out = ArrayList<SortableBook>(books.size)
        for (k in orderedKeys) {
            val b = byKey[k]
            if (b != null && seen.add(k)) out.add(b)
        }
        for (b in books) if (seen.add(b.key)) out.add(b)
        return out
    }

    /**
     * Manual-order list after dragging [key] onto [targetKey]'s slot: the
     * dragged key TAKES the target slot (others shift), which resolves the
     * before/after ambiguity naturally for both drag directions.
     */
    fun moveInOrder(order: List<String>, key: String, targetKey: String): List<String> {
        if (key == targetKey || key !in order) return order
        val to = order.indexOf(targetKey)
        if (to < 0) return order
        val rest = order.filter { it != key }
        return rest.toMutableList().apply { add(to, key) }
    }

    // ---------------------------------------------------------- trash flow

    /** 桌面 `moveBooksToTrash`：加入 deletedBooks，同时移出收藏；幂等。 */
    fun softDelete(keys: List<String>, trashed: Set<String>, favorites: Set<String>): ShelfTransition {
        var changed = 0
        val newTrashed = trashed.toMutableSet()
        val newFav = favorites.toMutableSet()
        for (k in keys) {
            if (newTrashed.add(k)) changed++
            newFav.remove(k)
        }
        return ShelfTransition(newTrashed, newFav, changed)
    }

    /** 桌面 `addBooksToFavorite`：加入收藏并从回收站恢复；幂等。 */
    fun favorite(keys: List<String>, trashed: Set<String>, favorites: Set<String>): ShelfTransition {
        var changed = 0
        val newFav = favorites.toMutableSet()
        val newTrashed = trashed.toMutableSet()
        for (k in keys) {
            if (newFav.add(k)) changed++
            newTrashed.remove(k)
        }
        return ShelfTransition(newTrashed, newFav, changed)
    }

    /** 回收站恢复（移出 deletedBooks，不动收藏）。 */
    fun restore(keys: List<String>, trashed: Set<String>): ShelfTransition {
        var changed = 0
        val newTrashed = trashed.toMutableSet()
        for (k in keys) if (newTrashed.remove(k)) changed++
        return ShelfTransition(newTrashed, emptySet(), changed)
    }

    /** 彻底删除只允许对已在回收站的书执行（防误删）。 */
    fun purgeTargets(keys: List<String>, trashed: Set<String>): List<String> =
        keys.filter { it in trashed }

    /** 书架视图 = 全部书 - 回收站中的书。 */
    fun visibleKeys(books: List<SortableBook>, trashed: Set<String>): List<SortableBook> =
        books.filter { it.key !in trashed }

    /** Title / author / format contains [query] (blank query = keep all). */
    fun matchesQuery(book: SortableBook, query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        val needle = q.lowercase()
        return listOfNotNull(book.name, book.author, book.format).any {
            it.lowercase().contains(needle)
        }
    }

    /**
     * Search predicate. A query that names a known field (`author:herbert`) is
     * parsed as a fielded query; everything else keeps the plain
     * title/author/format substring match, so a colon in a title or an old
     * search still behaves exactly as before.
     */
    fun filterByQuery(books: List<SortableBook>, query: String): List<SortableBook> {
        val q = query.trim()
        if (q.isEmpty()) return books
        val fielded = LibraryQuery.parse(q)
        return if (fielded != null) books.filter(fielded) else books.filter { matchesQuery(it, q) }
    }

    // ------------------------------------------------------------ grouping

    /**
     * Partition ordered [books] into labelled sections.
     *
     * readest's `createBookGroups` lets a reader collapse the shelf into
     * author / series / tag / status buckets. This schema has no tag or series
     * column (`books` is frozen by schema.lock), so only the two dimensions the
     * data actually supports are offered: author and format. Grouping by
     * anything else would need a derived value the DB cannot answer.
     *
     * The input order is preserved inside each group, so the caller's sort still
     * decides the within-group order — and the sections themselves are ordered
     * by their first book, so the shelf's sort also decides the group order.
     */
    fun groupBooks(
        books: List<SortableBook>,
        groupBy: GroupBy,
    ): List<BookGroup> {
        if (groupBy == GroupBy.NONE) {
            return listOf(BookGroup(key = "", label = null, books = books))
        }
        val buckets = LinkedHashMap<String, MutableList<SortableBook>>()
        val ungrouped = ArrayList<SortableBook>()
        for (book in books) {
            val raw = when (groupBy) {
                GroupBy.AUTHOR -> book.author
                GroupBy.FORMAT -> book.format?.uppercase()
                GroupBy.NONE -> null
            }?.trim()
            if (raw.isNullOrEmpty()) {
                // A book with no author still has to appear somewhere; dropping
                // it would silently shrink the shelf. It goes into a trailing
                // "unknown" bucket rather than inventing a fake group name.
                ungrouped.add(book)
            } else {
                buckets.getOrPut(raw) { mutableListOf() }.add(book)
            }
        }
        val groups = buckets.map { (label, list) ->
            BookGroup(key = label.lowercase(), label = label, books = list)
        }
        if (ungrouped.isEmpty()) return groups
        return groups + BookGroup(key = UNGROUPED_KEY, label = null, books = ungrouped)
    }

    // ------------------------------------------------------------ internal

    /**
     * Key of the trailing bucket that holds books with no value for the
     * grouping field. Not a user-visible name — [BookGroup.label] is null there
     * and the UI renders its own localised "Ungrouped" heading.
     */
    private const val UNGROUPED_KEY = "\u0000ungrouped"

    private fun List<SortableBook>.asSortingBase(): List<SortableBook> =
        sortedBy { it.key } // stable chronological base for every comparator

    /** Numeric field compare with nulls LAST in both directions. */
    private inline fun longComparator(
        ascending: Boolean,
        crossinline selector: (SortableBook) -> Long?,
    ): Comparator<SortableBook> = Comparator { a, b ->
        val va = selector(a)
        val vb = selector(b)
        when {
            va == null && vb == null -> 0
            va == null -> 1
            vb == null -> -1
            else -> if (ascending) va.compareTo(vb) else vb.compareTo(va)
        }
    }

    /**
     * Text field compare with nulls LAST in both directions; direction inside.
     *
     * The comparison is a NATURAL order: digit runs compare by value, so
     * "Book 2" sorts before "Book 10". The desktop compares with
     * `localeCompare(..., { numeric: true })`; a plain lexicographic compare
     * put "Book 10" first, which read as "the sort is broken".
     *
     * Case and accents are ignored for the ordering (the desktop uses
     * `sensitivity: "base"`), so equal names fall back to the key tiebreak.
     */
    private inline fun textComparator(
        ascending: Boolean,
        crossinline selector: (SortableBook) -> String?,
    ): Comparator<SortableBook> = Comparator { a, b ->
        val va = selector(a)
        val vb = selector(b)
        when {
            va == null && vb == null -> 0
            va == null -> 1
            vb == null -> -1
            else -> {
                val c = compareNatural(va, vb)
                if (ascending) c else -c
            }
        }
    }

    /**
     * Compare two strings in natural order: digit runs compare by value, the
     * rest compares case- and accent-insensitively.
     *
     * Implemented here rather than with `java.text.Collator` because the
     * numeric collation needs a `RuleBasedCollator` rule string, which the
     * platform does not expose in a usable form — and because the rule has
     * to behave the same on every device locale.
     */
    private fun compareNatural(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                // Compare the whole digit run by value; leading zeros do not
                // change the value ("01" == "1"), so they only matter for the
                // tiebreak.
                val startA = i
                val startB = j
                while (i < a.length && a[i].isDigit()) i++
                while (j < b.length && b[j].isDigit()) j++
                val numA = a.substring(startA, i).trimStart('0')
                val numB = b.substring(startB, j).trimStart('0')
                val lenA = if (numA.isEmpty()) 0 else numA.length
                val lenB = if (numB.isEmpty()) 0 else numB.length
                if (lenA != lenB) return lenA - lenB
                if (numA != numB) return numA.compareTo(numB)
                continue
            }
            val la = lowerCaseOf(ca)
            val lb = lowerCaseOf(cb)
            if (la != lb) return la.compareTo(lb)
            i++
            j++
        }
        // One string ran out: the shorter one comes first.
        return (a.length - i) - (b.length - j)
    }

    /** Case-insensitive, accent-insensitive fold of one character. */
    private fun lowerCaseOf(c: Char): String =
        java.text.Normalizer.normalize(c.toString(), java.text.Normalizer.Form.NFD)
            .replace("\\p{InCombiningDiacriticalMarks}+".toRegex(), "")
            .lowercase()
}
