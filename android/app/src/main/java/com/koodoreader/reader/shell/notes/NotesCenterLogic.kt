package com.koodoreader.reader.shell.notes

import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.engine.annotate.AnnotationKind
import com.koodoreader.reader.shell.NoteKindSemantics
import com.koodoreader.reader.shell.NoteListItem

/**
 * 带「书评」系统标签的无原文笔记行（独立书评，或正文已清空的书评行）。
 * 笔记中心普通列表与导出用它把书评排除，避免书评同时计入笔记和「我的书评」；
 * `BookReviewsScreen` 不调用此过滤，书评仍完整出现在「我的书评」。
 */
internal fun isBookReviewListItem(item: NoteListItem): Boolean =
    item.kind != AnnotationKind.BOOKMARK &&
        item.selectedText.isBlank() &&
        BOOK_REVIEW_TAG in item.tags

/** Pure filtering/grouping/sorting rules for the Reeden-style Notes screens. */
enum class NoteKindFilter(val labelKey: String) {
    ALL("All"),
    HIGHLIGHT("Highlights"),
    NOTE("Notes"),
    BOOKMARK("Bookmarks"),
    ;

    /**
     * 「划线」= 纯划线及带原文的批注（排除无原文纯想法/书评），
     * 「笔记/想法」= 有想法正文的行，「书签」= bookmarks 表。
     * 口径统一委托给 [NoteKindSemantics]，避免给划线写了想法后它就从「划线」里消失。
     */
    fun matches(item: NoteListItem): Boolean = when (this) {
        ALL -> true
        HIGHLIGHT -> NoteKindSemantics.isHighlight(item)
        NOTE -> NoteKindSemantics.isThought(item)
        BOOKMARK -> item.kind == AnnotationKind.BOOKMARK
    }
}

enum class NoteOrderOption(val labelKey: String) {
    DEFAULT("Default order"),
    NEWEST("Newest first"),
    OLDEST("Oldest first"),
    POSITION("Book position"),
    ;

    fun apply(items: List<NoteListItem>): List<NoteListItem> = when (this) {
        // 书内位置混排：书签没有 chapterIndex，但有书籍级阅读进度 percentage，
        // 优先按 percentage 排序可让书签落回真实书内位置而不是整块沉到末尾；
        // percentage 缺失的行退到 chapterIndex，最后按时间保证稳定全序（避免比较器成环）。
        DEFAULT -> items.sortedWith(
            compareBy<NoteListItem>(
                { it.percentage.toDoubleOrNull() ?: Double.MAX_VALUE },
                { it.chapterIndex ?: Long.MAX_VALUE },
                { sortMillisOf(it) },
            ),
        )
        NEWEST -> items.sortedByDescending { sortMillisOf(it) }
        OLDEST -> items.sortedBy { sortMillisOf(it) }
        POSITION -> items.sortedWith(
            compareBy<NoteListItem>(
                { it.chapterIndex ?: Long.MAX_VALUE },
                { it.percentage.toDoubleOrNull() ?: 0.0 },
            ),
        )
    }

    companion object {
        fun sortMillisOf(item: NoteListItem): Long {
            item.key.toLongOrNull()?.let { if (it > 1_000_000_000_000L) return it }
            return item.date?.let { parseLooseMillis(it) } ?: 0L
        }

        private fun parseLooseMillis(s: String): Long? {
            for (p in listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy-MM-dd")) {
                runCatching {
                    val sdf = java.text.SimpleDateFormat(p, java.util.Locale.US)
                    sdf.isLenient = false
                    return sdf.parse(s.trim())?.time
                }
            }
            return null
        }
    }
}

data class BookNoteGroup(
    val bookKey: String,
    val bookTitle: String,
    val author: String?,
    val items: List<NoteListItem>,
) {
    val count: Int get() = items.size
}

object NotesCenterLogic {

    fun search(items: List<NoteListItem>, query: String, titles: Map<String, String> = emptyMap()): List<NoteListItem> {
        val terms = query.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (terms.isEmpty()) return items
        return items.filter { item ->
            val haystack = buildString {
                append(item.selectedText).append(' ')
                append(item.noteText).append(' ')
                append(item.label).append(' ')
                append(item.chapter).append(' ')
                append(item.tags.joinToString(" ")).append(' ')
                append(titles[item.bookKey].orEmpty())
            }.lowercase()
            terms.all { term -> haystack.contains(term.lowercase()) }
        }
    }

    /**
     * Group [items] by book, sort both the groups and each group's items with [order].
     *
     * 组间口径（组内先各自用 [order] 排好）：
     * - `NEWEST` / `DEFAULT`：最近有笔记的书优先（组内最大 [NoteOrderOption.sortMillisOf] 降序）。
     * - `OLDEST`：组内最早条目时间（最小 `sortMillisOf`）升序。
     * - `POSITION`：按各组排序后第一个条目的书内位置（chapterIndex，再 percentage）升序；
     *   纯书签分组没有 chapterIndex，会退到 percentage 比较，不再被随意甩到最后。
     * 同序时按书名、bookKey 稳定决胜。`query` 非空时会在分组前再做一次搜索过滤。
     */
    fun groupByBook(
        items: List<NoteListItem>,
        books: List<BookEntity>,
        authors: Map<String, String?> = emptyMap(),
        query: String = "",
        order: NoteOrderOption = NoteOrderOption.NEWEST,
    ): List<BookNoteGroup> {
        val titles = books.associate { it.key to it.name.orEmpty() }
        val filtered = search(items, query, titles)
        val groups = filtered.groupBy { it.bookKey }.map { (key, groupItems) ->
            BookNoteGroup(
                bookKey = key,
                bookTitle = titles[key].orEmpty().ifBlank { key },
                author = authors[key],
                items = order.apply(groupItems),
            )
        }
        val groupComparator: Comparator<BookNoteGroup> = when (order) {
            NoteOrderOption.NEWEST, NoteOrderOption.DEFAULT ->
                compareByDescending<BookNoteGroup> { g -> g.items.maxOfOrNull { NoteOrderOption.sortMillisOf(it) } ?: 0L }
                    .thenBy { it.bookTitle }
                    .thenBy { it.bookKey }
            NoteOrderOption.OLDEST ->
                compareBy<BookNoteGroup> { g -> g.items.minOfOrNull { NoteOrderOption.sortMillisOf(it) } ?: 0L }
                    .thenBy { it.bookTitle }
                    .thenBy { it.bookKey }
            NoteOrderOption.POSITION ->
                compareBy<BookNoteGroup> { g -> g.items.firstOrNull()?.chapterIndex ?: Long.MAX_VALUE }
                    .thenBy { g -> g.items.firstOrNull()?.percentage?.toDoubleOrNull() ?: Double.MAX_VALUE }
                    .thenBy { it.bookTitle }
                    .thenBy { it.bookKey }
        }
        return groups.sortedWith(groupComparator)
    }

    /**
     * 多选集合一致性：始终从**未过滤全集** [allItems] 中取回选中的条目，
     * 保证顶部「已选 N 项」、批量删除/复制/导出针对的是完全同一批条目。
     */
    fun selectedFromAll(allItems: List<NoteListItem>, selectedKeys: Set<String>): List<NoteListItem> =
        if (selectedKeys.isEmpty()) emptyList() else allItems.filter { it.uiKey in selectedKeys }

    /** Plain-text export body for copying / sharing filtered notes. */
    fun plainText(items: List<NoteListItem>, bookTitle: String? = null, titles: Map<String, String> = emptyMap()): String {
        val sb = StringBuilder()
        if (!bookTitle.isNullOrBlank()) sb.append(bookTitle).append("\n\n")
        items.forEachIndexed { index, item ->
            if (index > 0) sb.append("\n\n")
            if (item.selectedText.isNotBlank()) sb.append(item.selectedText).append('\n')
            if (item.noteText.isNotBlank()) sb.append(item.noteText).append('\n')
            if (item.kind == AnnotationKind.BOOKMARK && item.label.isNotBlank()) sb.append(item.label).append('\n')
            val meta = listOfNotNull(
                item.chapter.takeIf { it.isNotBlank() },
                titles[item.bookKey]?.takeIf { bookTitle.isNullOrBlank() && it.isNotBlank() },
            ).joinToString(" · ")
            if (meta.isNotBlank()) sb.append("— ").append(meta)
        }
        return sb.toString().trim()
    }
}
