package com.koodoreader.reader.shell.shelf

import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.reader.shell.LibraryQuery
import com.koodoreader.reader.shell.org.BookOrgLogic
import com.koodoreader.reader.shell.org.BookOrgSnapshot
import com.koodoreader.reader.shell.org.ShelfBookStatus
import com.koodoreader.reader.shell.org.ShelfSettings
import kotlin.math.roundToInt

data class ShelfCategoryGroup(
    val name: String,
    val books: List<BookEntity>,
    val isSyntheticUncategorized: Boolean = false,
) {
    val count: Int get() = books.size
}

/** Pure filtering/grouping for the Reeden bookshelf. JVM-unit-testable. */
object ShelfFilterLogic {

    fun matchesSearch(
        book: BookEntity,
        query: String,
        searchAuthor: Boolean = true,
        searchFormat: Boolean = true,
        searchPublisher: Boolean = true,
    ): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        // Explicit Calibre field syntax (title:, author:, and/or/not, ...) keeps
        // full power through LibraryQuery; bare words respect 搜索范围 toggles.
        LibraryQuery.parse(q)?.let { predicate ->
            return runCatching {
                predicate(com.koodoreader.reader.shell.SortableBook(
                    key = book.key, name = book.name, author = book.author,
                    format = book.format, size = book.size, progressFraction = null,
                    publisher = book.publisher, description = book.description,
                ))
            }.getOrDefault(true)
        }
        val terms = q.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        val haystack = buildString {
            append(book.name.orEmpty()).append('\n')
            if (searchAuthor) append(book.author.orEmpty()).append('\n')
            if (searchFormat) append(book.format.orEmpty()).append('\n')
            if (searchPublisher) append(book.publisher.orEmpty()).append('\n')
        }.lowercase()
        return terms.all { it.lowercase() in haystack }
    }

    fun filterBooks(
        sortedBooks: List<BookEntity>,
        query: String,
        settings: com.koodoreader.reader.shell.org.ShelfSettings,
        org: BookOrgSnapshot,
        fractions: Map<String, Double>,
        selectedCategory: String?,
        selectedStatus: ShelfBookStatus?,
        selectedTag: String?,
        favoritesOnly: Boolean,
        favorites: Set<String>,
        formatFilter: Set<String> = emptySet(),
        categories: Map<String, List<String>> = emptyMap(),
    ): List<BookEntity> {
        val categoryKeys = selectedCategory?.let { categories[it]?.toSet() }
        return sortedBooks.filter { book ->
            when {
                categoryKeys != null && book.key !in categoryKeys -> false
                selectedTag != null && book.key !in BookOrgLogic.bookKeysWithTag(org, selectedTag) -> false
                selectedStatus != null && BookOrgLogic.effectiveStatus(book.key, org, fractions[book.key]) != selectedStatus -> false
                favoritesOnly && book.key !in favorites -> false
                formatFilter.isNotEmpty() && book.format.orEmpty().uppercase() !in formatFilter -> false
                else -> matchesSearch(book, query, settings.searchInAuthor, settings.searchInFormat, settings.searchInPublisher)
            }
        }
    }

    /** True when a filter other than "全部" is narrowing the shelf (so 分类总览切换为平铺书籍). */
    fun isNarrowed(
        query: String,
        selectedCategory: String?,
        selectedStatus: ShelfBookStatus?,
        selectedTag: String?,
        favoritesOnly: Boolean,
        formatFilter: Set<String>,
    ): Boolean = query.isNotBlank() || selectedCategory != null || selectedStatus != null ||
        selectedTag != null || favoritesOnly || formatFilter.isNotEmpty()

    /**
     * Category cards for the shelf overview: user categories (ordered) plus a
     * synthetic 未分组 card for books belonging to no category.
     */
    fun categoryOverview(
        visibleBooks: List<BookEntity>,
        categories: Map<String, List<String>>,
        org: BookOrgSnapshot,
        includeEmpty: Boolean = false,
        ungroupedLabel: String = "未分组",
    ): List<ShelfCategoryGroup> {
        val out = ArrayList<ShelfCategoryGroup>()
        for ((name, keys) in BookOrgLogic.orderedCategoryNames(categories, org, includeEmpty = true)) {
            // Preserve the multi-key sort order of visibleBooks rather than category membership array order.
            val keySet = keys.toSet()
            val books = visibleBooks.filter { it.key in keySet }
            if (books.isNotEmpty() || includeEmpty) {
                out.add(ShelfCategoryGroup(name, books))
            }
        }
        val groupedKeys = categories.values.flatten().toSet()
        val ungrouped = visibleBooks.filter { it.key !in groupedKeys }
        if (ungrouped.isNotEmpty()) {
            out.add(ShelfCategoryGroup(ungroupedLabel, ungrouped, isSyntheticUncategorized = true))
        }
        return out
    }

    /**
     * Collision-free Lazy item key for a [ShelfCategoryGroup].
     * Real categories get `"c|<name>"`, the synthetic 未分组 card gets `"u|<label>"`:
     * a real category named like the ungrouped label can never collide with the
     * synthetic card because the discriminator prefix sits before the name.
     */
    fun categoryGroupLazyKey(group: ShelfCategoryGroup): String =
        (if (group.isSyntheticUncategorized) "u|" else "c|") + group.name

    /** Manual drag-reorder is allowed only on a flat, ungrouped grid sorted manually outside multi-select. */
    fun isManualReorderAllowed(
        groupMode: String,
        flatList: Boolean,
        manualSort: Boolean,
        selectionMode: Boolean,
    ): Boolean = groupMode == "none" && flatList && manualSort && !selectionMode

    data class GridItemBounds(
        val key: String,
        val left: Float,
        val top: Float,
        val width: Float,
        val height: Float,
    ) {
        fun contains(x: Float, y: Float): Boolean =
            x >= left && x <= left + width && y >= top && y <= top + height
    }

    /** Key of the grid cell directly containing ([x], [y]), or null when in spacing/outside. */
    fun gridKeyAt(items: List<GridItemBounds>, x: Float, y: Float): String? =
        items.firstOrNull { it.contains(x, y) }?.key

    /** Bitmap source crop rectangle (`left, top` inclusive, `right, bottom` exclusive). */
    data class SpineCropRect(val left: Int, val top: Int, val right: Int, val bottom: Int)

    /**
     * Safe left-strip crop bounds for a standing spine cover; null when the bitmap
     * is too small (`< 2` px in either dimension) and callers must use cloth fallback.
     * Never returns min > max for coerceIn and never exceeds bitmap bounds.
     */
    fun standingSpineCrop(width: Int, height: Int): SpineCropRect? {
        if (width < 2 || height < 2) return null
        val maxW = width.coerceAtLeast(1)
        val srcW = (width * 0.14f).roundToInt().coerceIn(1, maxW)
        return SpineCropRect(0, 0, srcW, height.coerceAtLeast(1))
    }

    /** Safe top-band crop bounds for a horizontal stack book cover; null when too small to crop. */
    fun horizontalStackCrop(width: Int, height: Int): SpineCropRect? {
        if (width < 2 || height < 2) return null
        val maxW = width.coerceAtLeast(1)
        val maxH = height.coerceAtLeast(1)
        val srcH = (height * 0.13f).roundToInt().coerceIn(1, maxH)
        val srcW = (width * 0.86f).roundToInt().coerceIn(1, maxW)
        val srcY = (height * 0.04f).toInt().coerceIn(0, (height - srcH).coerceAtLeast(0))
        return SpineCropRect(0, srcY, srcW, srcY + srcH)
    }

    fun groupNonCategory(
        books: List<BookEntity>,
        groupMode: String,
        org: BookOrgSnapshot,
        fractions: Map<String, Double>,
        unknownAuthorLabel: String = "Unknown author",
        untaggedLabel: String = "Untagged",
    ): List<Pair<String, List<BookEntity>>> = when (groupMode) {
        "author" -> books.groupBy { it.author?.takeIf { a -> a.isNotBlank() } ?: unknownAuthorLabel }.toList()
        "status" -> ShelfBookStatus.entries.mapNotNull { status ->
            val list = books.filter { BookOrgLogic.effectiveStatus(it.key, org, fractions[it.key]) == status }
            if (list.isEmpty()) null else status.labelKey to list
        }
        "tag" -> {
            val tags = org.bookTags.values.flatten().toSet().sorted()
            val sections = tags.mapNotNull { tag ->
                val list = books.filter { tag in org.bookTags[it.key].orEmpty() }
                if (list.isEmpty()) null else tag to list
            }.toMutableList()
            val tagged = sections.flatMap { it.second }.map { it.key }.toSet()
            val rest = books.filter { it.key !in tagged }
            if (rest.isNotEmpty()) sections.add(untaggedLabel to rest)
            sections
        }
        else -> if (books.isEmpty()) emptyList() else listOf("" to books)
    }

    /** Effective plaintext export extension: book format first, else filename extension without `.enc`. */
    fun exportExtension(format: String?, sourceFileName: String, encryptedSuffix: String = ".enc"): String {
        val fromFormat = (format ?: "")
            .trim()
            .lowercase()
            .let { if (it.endsWith(encryptedSuffix)) it.removeSuffix(encryptedSuffix) else it }
            .ifBlank { null }
        if (fromFormat != null && fromFormat != encryptedSuffix.removePrefix(".")) return fromFormat
        val plainName = if (sourceFileName.endsWith(encryptedSuffix)) {
            sourceFileName.removeSuffix(encryptedSuffix)
        } else {
            sourceFileName
        }
        val fromName = plainName.substringAfterLast('.', "")
            .trim()
            .lowercase()
            .let { if (it.endsWith(encryptedSuffix)) it.removeSuffix(encryptedSuffix) else it }
            .ifBlank { null }
        return fromName ?: fromFormat ?: "bin"
    }

    /** Safe export/share filename ending in the plaintext format extension (never `.enc`). */
    fun exportFileName(
        bookName: String?,
        bookKey: String,
        format: String?,
        sourceFileName: String,
        encryptedSuffix: String = ".enc",
    ): String {
        val ext = exportExtension(format, sourceFileName, encryptedSuffix)
            .removeSuffix(encryptedSuffix)
            .ifBlank { "bin" }
        val base = bookName.orEmpty()
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
            .trim()
            .ifBlank { bookKey.ifBlank { "book" } }
            .let { if (it.endsWith(encryptedSuffix)) it.removeSuffix(encryptedSuffix) else it }
            .ifBlank { bookKey.ifBlank { "book" } }
        return "$base.$ext"
    }

    /** Visual parameters derived from ShelfSettings.spineDepth ("弱" | "中" | "强"). */
    data class SpineDepthSpec(
        val edgeWidthDp: Float,
        val shadeAlpha: Float,
        val highlightAlpha: Float,
        val shadowElevationDp: Float,
        val boardShadowAlpha: Float,
    )

    fun spineDepthSpec(spineDepth: String): SpineDepthSpec = when (spineDepth) {
        "强", "strong" -> SpineDepthSpec(
            edgeWidthDp = 7f,
            shadeAlpha = 0.36f,
            highlightAlpha = 0.30f,
            shadowElevationDp = 8f,
            boardShadowAlpha = 0.46f,
        )
        "中", "medium" -> SpineDepthSpec(
            edgeWidthDp = 5f,
            shadeAlpha = 0.25f,
            highlightAlpha = 0.22f,
            shadowElevationDp = 4f,
            boardShadowAlpha = 0.34f,
        )
        else -> SpineDepthSpec(
            edgeWidthDp = 3f,
            shadeAlpha = 0.16f,
            highlightAlpha = 0.12f,
            shadowElevationDp = 1.5f,
            boardShadowAlpha = 0.24f,
        )
    }

    /** Deterministic spine height in dp for jitter mode so heights never flicker. */
    fun spineHeightDp(book: BookEntity, sizeLabel: String, jitterMode: String): Int {
        val base = when (sizeLabel) {
            "小" -> 136
            "大" -> 182
            else -> 160
        }
        val mixed = ((book.key.hashCode() * 1103515245L) + 12345L).ushr(16)
        val offset = when (jitterMode) {
            "无" -> 0
            "错落" -> (mixed % 57L).toInt() - 28 // ±28dp 明显错落
            else -> (mixed % 27L).toInt() - 13 // ±13dp 自然起伏
        }
        return (base + offset).coerceIn(105, 204)
    }

    /** Spine thickness in dp estimated from character count (thicker book = wider spine). */
    fun spineWidthDp(book: BookEntity, sizeLabel: String): Int {
        val base = when (sizeLabel) {
            "小" -> 24
            "大" -> 32
            else -> 28
        }
        val chars = book.totalChars
        val thickness = when {
            chars == null -> ((book.key.hashCode() and 0x7FFFFFFF) % 12) - 2
            chars >= 500_000 -> 22
            chars >= 300_000 -> 16
            chars >= 200_000 -> 12
            chars >= 120_000 -> 8
            chars >= 60_000 -> 4
            else -> 0
        }
        return (base + thickness).coerceIn(20, 56)
    }

    /** One slot on a bookshelf row: a single standing book, or a stack of horizontal books. */
    data class SpineSlot(
        val books: List<BookEntity>,
        val widthDp: Float,
        val heightDp: Float,
        val tilt: Float = 0f,
        val isStack: Boolean = false,
    )

    /**
     * Pack books onto shelf rows by physical width, inserting occasional
     * horizontal stacks and slightly leaning books when [ShelfSettings.spineCasual]
     * is on. Pure & deterministic: every book appears in exactly one slot, and
     * no row exceeds [availWidthDp].
     */
    fun planSpineRows(books: List<BookEntity>, availWidthDp: Float, settings: ShelfSettings): List<List<SpineSlot>> {
        if (books.isEmpty() || availWidthDp <= 40f) return emptyList()
        val gap = settings.spineGapDp.toFloat().coerceIn(0f, 12f)
        val maxH = if (settings.spineSize == "大") 204f else if (settings.spineSize == "小") 156f else 186f

        val rows = ArrayList<List<SpineSlot>>()
        val current = ArrayList<SpineSlot>()
        var used = 0f
        var index = 0

        fun flushRow() {
            if (current.isNotEmpty()) rows.add(current.toList())
            current.clear()
            used = 0f
        }

        while (index < books.size) {
            val mixed = ((books[index].key.hashCode() * 1103515245L) + 12345L).ushr(16).toInt() and 0x7FFFFFFF
            // 18% chance to form a horizontal stack of 2..4 books (if space allows).
            if (settings.spineCasual && mixed % 100 < 18 && index + 1 < books.size) {
                val stackCount = (2 + (mixed % 3)).coerceAtMost(books.size - index)
                val stackBooks = books.subList(index, index + stackCount).toList()
                val w = stackBooks.maxOf { spineWidthDp(it, settings.spineSize) } * 3.1f
                val stackH = (stackCount * 17.5f).coerceAtMost(maxH - 24f)
                if (used + w + 6f <= availWidthDp) {
                    current.add(SpineSlot(stackBooks, w, stackH, isStack = true))
                    used += w + gap + 6f
                    index += stackCount
                    continue
                }
            }

            val b = books[index]
            val w = spineWidthDp(b, settings.spineSize).toFloat()
            val h = spineHeightDp(b, settings.spineSize, settings.spineHeightJitter).toFloat().coerceAtMost(maxH)
            if (used > 0f && used + w > availWidthDp) flushRow()
            val tilt = if (settings.spineCasual && mixed % 13 == 0) -(7f + (mixed % 6)) else 0f
            current.add(SpineSlot(listOf(b), w, h, tilt = tilt))
            used += w + gap + if (tilt != 0f) 10f else 0f
            index++
        }
        flushRow()
        return rows
    }
}

/** Multi-select filter state for the Reeden 「筛选」 bottom sheet. */
data class ShelfFilterState(
    val tags: Set<String> = emptySet(),
    val untaggedOnly: Boolean = false,
    val statuses: Set<ShelfBookStatus> = emptySet(),
    val categories: Set<String> = emptySet(),
    val authors: Set<String> = emptySet(),
    val formats: Set<String> = emptySet(),
    /** Selected star values; 0 means 未评分. */
    val ratings: Set<Int> = emptySet(),
    val favoritesOnly: Boolean = false,
    /** "all" | "downloaded" | "not_downloaded" */
    val downloadState: String = "all",
) {
    val isEmpty: Boolean
        get() = tags.isEmpty() && !untaggedOnly && statuses.isEmpty() && categories.isEmpty() &&
            authors.isEmpty() && formats.isEmpty() && ratings.isEmpty() && !favoritesOnly &&
            downloadState == "all"

    fun clear(): ShelfFilterState = ShelfFilterState()
}

object ShelfMultiFilterLogic {

    fun matches(
        book: BookEntity,
        state: ShelfFilterState,
        org: BookOrgSnapshot,
        fraction: Double?,
        categories: Map<String, List<String>>,
        isDownloaded: (BookEntity) -> Boolean = { true },
    ): Boolean {
        if (state.isEmpty && !state.favoritesOnly) return true

        // 1) tag / untagged dimension (OR within dimension)
        val tagOrUntagged = state.tags.isNotEmpty() || state.untaggedOnly
        if (tagOrUntagged) {
            val bookTags = org.bookTags[book.key].orEmpty()
            val byTag = bookTags.any { it in state.tags }
            val byUntagged = state.untaggedOnly && bookTags.isEmpty()
            if (!byTag && !byUntagged) return false
        }

        // 2) reading status dimension
        if (state.statuses.isNotEmpty()) {
            val st = BookOrgLogic.effectiveStatus(book.key, org, fraction)
            if (st !in state.statuses) return false
        }

        // 3) category dimension (OR)
        if (state.categories.isNotEmpty()) {
            val inAny = state.categories.any { cat -> book.key in categories[cat].orEmpty() }
            if (!inAny) return false
        }

        // 4) author dimension (OR)
        if (state.authors.isNotEmpty()) {
            if (book.author.orEmpty() !in state.authors) return false
        }

        // 5) format dimension (case-insensitive uppercase)
        if (state.formats.isNotEmpty()) {
            if (book.format.orEmpty().uppercase() !in state.formats.map { it.uppercase() }) return false
        }

        // 6) rating dimension (0 = unrated)
        if (state.ratings.isNotEmpty()) {
            val r = org.bookRatings[book.key] ?: 0
            if (r !in state.ratings) return false
        }

        // 7) download dimension
        when (state.downloadState) {
            "downloaded" -> if (!isDownloaded(book)) return false
            "not_downloaded" -> if (isDownloaded(book)) return false
        }

        return true
    }

    fun filter(
        books: List<BookEntity>,
        state: ShelfFilterState,
        org: BookOrgSnapshot,
        fractions: Map<String, Double>,
        categories: Map<String, List<String>>,
        query: String = "",
        settings: com.koodoreader.reader.shell.org.ShelfSettings = com.koodoreader.reader.shell.org.ShelfSettings(),
        favoriteKeys: Set<String> = emptySet(),
        isDownloaded: (BookEntity) -> Boolean = { true },
    ): List<BookEntity> = books.filter { book ->
        (!state.favoritesOnly || book.key in favoriteKeys) &&
            matches(book, state, org, fractions[book.key], categories, isDownloaded) &&
            ShelfFilterLogic.matchesSearch(book, query, settings.searchInAuthor, settings.searchInFormat, settings.searchInPublisher)
    }
}
