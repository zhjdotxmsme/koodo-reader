package com.koodoreader.reader.shell

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.koodoreader.core.data.KoodoDatabaseProvider
import com.koodoreader.core.data.entity.BookmarkEntity
import com.koodoreader.core.data.entity.NoteEntity
import com.koodoreader.core.dbio.DataExport
import com.koodoreader.engine.annotate.AnnotationCodec
import com.koodoreader.engine.annotate.AnnotationKind
import com.koodoreader.engine.annotate.BookmarkRow
import com.koodoreader.engine.annotate.JsonValue
import com.koodoreader.engine.annotate.NoteRow
import com.koodoreader.engine.annotate.asString
import com.koodoreader.engine.annotate.parseJson
import com.koodoreader.engine.annotate.toJsonString
import com.koodoreader.reader.shell.notes.BOOK_REVIEW_TAG
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Which slice of the annotation store the Notes tab shows. */
enum class NotesFilter(val labelKey: String) {
    ALL("All"),
    /** `notes` rows: highlights and notes both live there (see AnnotationKind). */
    HIGHLIGHTS("Highlights"),
    BOOKMARKS("Bookmarks"),
}

/**
 * One annotation, detached from storage so the list logic can be tested without
 * Room. Produced from [com.koodoreader.engine.annotate.Annotation], which is the
 * single owner of the three-state rule.
 */
data class NoteListItem(
    val key: String,
    val bookKey: String,
    val kind: AnnotationKind,
    val selectedText: String,
    val noteText: String,
    /** Bookmark label. Empty for `notes` rows — see [AnnotationCodec]. */
    val label: String = "",
    val chapter: String,
    val percentage: String,
    val cfi: String?,
    /** 记录时间（导入/桌面导出的字符串形式）；书签没有该字段。 */
    val date: String? = null,
    /** 笔记标签（`notes.tag` 列的 JSON 数组或逗号串解析结果）。 */
    val tags: List<String> = emptyList(),
    /** 原始颜色字段（用于笔记卡片下划线/色条着色；书签为空）。 */
    val color: Long? = null,
    /** 原始章节序号（用于「按书内位置」排序；书签无此列）。 */
    val chapterIndex: Long? = null,
) {
    /** 跨 notes / bookmarks 两表唯一 UI 键：两表都是毫秒时间戳 key，跨表可能撞 key。 */
    val uiKey: String get() = "${kind.name}:$bookKey:$key"
    /**
     * What the row shows: the highlight, else the note body, else the bookmark
     * label, else the chapter.
     *
     * The label step is load-bearing: a bookmark has no selected text and no note
     * body, so without it EVERY bookmark row would render blank. Caught by
     * `NotesAggregationTest`, which is why that test asserts the label survives
     * the mapping.
     */
    val displayText: String
        get() = selectedText.ifBlank { noteText }.ifBlank { label }.ifBlank { chapter }

    val hasNote: Boolean get() = noteText.isNotBlank()
}

/** All annotations of one book, in the order they were produced. */
data class NoteBookSection(
    val bookKey: String,
    val bookTitle: String,
    val items: List<NoteListItem>,
)

/** 笔记标签列（JSON 数组或逗号串）的解析与序列化。写入永远产出标准 JSON 数组（与桌面 JSON.parse 兼容）。 */
internal object NoteTags {
    fun parse(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        val trimmed = raw.trim()
        if (trimmed.startsWith("[")) {
            val parsed: List<String>? = runCatching {
                val arr = parseJson(trimmed) as? JsonValue.JsonArray
                arr?.items?.mapNotNull { it.asString() }
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() }
                    ?.distinct()
            }.getOrNull()
            if (parsed != null) return parsed
            // 畸形 JSON 数组串：去掉首尾方括号后按逗号回退，绝不崩溃也不把 "[]" 当标签。
            return trimmed.removePrefix("[").removeSuffix("]")
                .split(",")
                .map { it.trim().removeSurrounding("\"").trim() }
                .filter { it.isNotEmpty() && it != "[" && it != "]" }
                .distinct()
        }
        // Legacy plain comma-separated fallback (strip surrounding quotes per token).
        return trimmed.split(",")
            .map { it.trim().removeSurrounding("\"").trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    /**
     * 与桌面一致写成标准 JSON 数组（正确转义引号、反斜杠与控制字符）。
     * 空标签返回 `"[]"` 而非 null：同步合并用非空列区分「显式清空标签」与「未设置」。
     */
    fun serialize(tags: List<String>): String {
        val clean = tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return toJsonString(JsonValue.stringArray(clean))
    }
}

/** 笔记列表的排序方式（分组仍按书，排序作用于每组内的条目）。 */
enum class NotesSort(val labelKey: String) {
    DEFAULT("Default order"),
    DATE_DESC("Newest first"),
    DATE_ASC("Oldest first"),
}

/**
 * Pure list logic for the Notes tab.
 *
 * Split out from the ViewModel deliberately: this is the part with rules worth
 * asserting (what each filter means, how rows group, that nothing is dropped),
 * and it needs no Android, no Room and no coroutines to test.
 */
object NotesAggregation {

    /**
     * A highlight and a note are the SAME storage row type (`notes`), separated
     * only by whether `notes` is blank — that rule belongs to
     * [AnnotationCodec.noteRowToAnnotation] and is not re-derived here. So the
     * "Highlights" filter means "everything in the notes table", which is how
     * the desktop groups them too.
     */
    fun matches(item: NoteListItem, filter: NotesFilter): Boolean = when (filter) {
        NotesFilter.ALL -> true
        NotesFilter.HIGHLIGHTS ->
            item.kind == AnnotationKind.HIGHLIGHT || item.kind == AnnotationKind.NOTE
        NotesFilter.BOOKMARKS -> item.kind == AnnotationKind.BOOKMARK
    }

    fun filter(items: List<NoteListItem>, filter: NotesFilter): List<NoteListItem> =
        items.filter { matches(it, filter) }

    /**
     * Cross-book text search over what the row actually shows.
     *
     * All whitespace-separated terms must match (AND, not OR): searching
     * "孔子 仁" should narrow to the passage containing both, which is what a
     * reader checking a citation expects. Matching is case-insensitive and
     * covers the highlight text, the note body, the bookmark label and the
     * chapter name — the four things visible on the row.
     */
    fun search(items: List<NoteListItem>, query: String): List<NoteListItem> {
        val terms = query.trim().lowercase()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
        if (terms.isEmpty()) return items
        return items.filter { item ->
            val haystack = buildString {
                append(item.selectedText).append('\n')
                append(item.noteText).append('\n')
                append(item.label).append('\n')
                append(item.chapter)
            }.lowercase()
            terms.all { haystack.contains(it) }
        }
    }

    /**
     * Group by book. Books are ordered by title (case-insensitive) so the list is
     * stable as annotations are added; items keep their incoming order.
     *
     * Books with no matching item are omitted rather than rendered as empty
     * headers — an empty section reads as "this book has nothing" when the truth
     * may be "the filter excludes it".
     */
    fun group(items: List<NoteListItem>, titles: Map<String, String>): List<NoteBookSection> =
        items.groupBy { it.bookKey }
            .map { (bookKey, list) ->
                NoteBookSection(
                    bookKey = bookKey,
                    // A deleted book can still own annotations; never render a
                    // blank header for it.
                    bookTitle = titles[bookKey]?.takeIf { it.isNotBlank() }
                        ?: bookKey.takeIf { it.isNotBlank() }
                        // `bookKey` is nullable in Room, so an imported row may
                        // have none. Dropping it would hide real data and
                        // printing the empty key would show a blank header, so
                        // use a neutral marker.
                        ?: "\u2014",
                    items = list,
                )
            }
            .sortedBy { it.bookTitle.lowercase() }

    /**
     * Totals for the reconciliation check: the number of rows the list is
     * showing, and how they split. Callers assert this equals the rows the DAOs
     * produced, so a bug that silently drops annotations cannot pass as "clean".
     */
    fun totalCount(sections: List<NoteBookSection>): Int = sections.sumOf { it.items.size }

    fun countOf(items: List<NoteListItem>, filter: NotesFilter): Int = items.count { matches(it, filter) }

    /** 列表里出现过的全部标签（去重、排序），驱动标签筛选 chip。 */
    fun allTags(items: List<NoteListItem>): List<String> =
        items.flatMap { it.tags }.distinct().sorted()

    fun filterByTag(items: List<NoteListItem>, tag: String?): List<NoteListItem> =
        if (tag == null) items else items.filter { tag in it.tags }

    /**
     * 组内排序。日期是字符串（ISO 形状排得对，脏值退化为空串排最后），
     * 分组仍按书，所以排序只影响每组里的条目顺序。
     */
    fun sort(items: List<NoteListItem>, sort: NotesSort): List<NoteListItem> = when (sort) {
        NotesSort.DEFAULT -> items
        NotesSort.DATE_DESC -> items.sortedByDescending { it.date.orEmpty() }
        NotesSort.DATE_ASC -> items.sortedBy { it.date.orEmpty() }
    }
}

/** State rendered by [NotesScreen]. */
data class NotesUiState(
    val items: List<NoteListItem> = emptyList(),
    val titles: Map<String, String> = emptyMap(),
    val loaded: Boolean = false,
)

/**
 * Cross-book aggregation of highlights, notes and bookmarks.
 *
 * NO schema change and no new DAO: `NoteDao.observeAll()`, `BookmarkDao.observeAll()`
 * and `BookDao.observeAll()` all already exist, so this is a `combine` plus a
 * title lookup. Rows go through `engine:annotate`'s codec so the three-state
 * rule and the CFI handling have exactly one owner.
 */
class NotesViewModel(app: Application) : AndroidViewModel(app) {

    private val db = KoodoDatabaseProvider.get(app)
    private val appContext: Application get() = getApplication()
    private val libraryPrefs by lazy { LibraryPrefs(app) }
    private val privateGate by lazy { PrivateBooksGate.shared(libraryPrefs) }

    val state: StateFlow<NotesUiState> = combine(
        db.noteDao().observeAll(),
        db.bookmarkDao().observeAll(),
        db.bookDao().observeAll(),
        privateGate.unlockedFlow,
    ) { notes, bookmarks, books, unlocked ->
        // 私密书未解锁（或未开启显示私密开关）时，笔记列表与书名映射双双剔除，
        // 防止笔记原文或书籍标题经笔记中心泄露。
        val showPrivate = runCatching { libraryPrefs.showPrivate }.getOrDefault(false)
        val privateAllowed = showPrivate && unlocked
        val lockedPrivateKeys = if (privateAllowed) {
            emptySet()
        } else {
            books.filter { it.isPrivate }.map { it.key }.toSet()
        }
        NotesUiState(
            items = noteRowsToItems(notes, bookmarks).filterNot { it.bookKey in lockedPrivateKeys },
            titles = books.filter { it.key !in lockedPrivateKeys }
                .associate { it.key to it.name.orEmpty() },
            loaded = true,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = NotesUiState(),
    )

    /**
     * Remove one annotation from the Notes list and record its local deletion
     * tombstone so sync does not pull the deleted row back.
     */
    fun delete(item: NoteListItem) {
        deleteAll(listOf(item))
    }

    /** Batch deletion variant that records tombstones in one call per table. */
    fun deleteAll(items: Collection<NoteListItem>) {
        if (items.isEmpty()) return
        val noteKeys = items.asSequence()
            .filter { it.kind != AnnotationKind.BOOKMARK }
            .map { it.key }
            .distinct()
            .toList()
        val bookmarkKeys = items.asSequence()
            .filter { it.kind == AnnotationKind.BOOKMARK }
            .map { it.key }
            .distinct()
            .toList()
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    val tombstones = SyncTombstoneStore.get(appContext)
                    if (noteKeys.isNotEmpty()) tombstones.recordDeletedNoteKeys(noteKeys)
                    if (bookmarkKeys.isNotEmpty()) tombstones.recordDeletedBookmarkKeys(bookmarkKeys)
                }
                for (key in noteKeys) db.noteDao().deleteByKey(key)
                for (key in bookmarkKeys) db.bookmarkDao().deleteByKey(key)
            }
        }
    }

    /**
     * 编辑一条笔记的“想法”正文与标签（高亮原文与位置不动）。
     * 书签没有这两列，调用方不提供编辑入口。
     * 系统保留标签 `"书评"` 不能被手动加给普通笔记，已有书评也不会因此丢失该标签。
     */
    fun updateNote(item: NoteListItem, noteText: String, tags: List<String>) {
        if (item.kind == AnnotationKind.BOOKMARK) return
        viewModelScope.launch {
            val entity = db.noteDao().getByKey(item.key) ?: return@launch
            val existingTags = NoteTags.parse(entity.tag)
            val safeTags = tags.map { it.trim() }
                .filter { it.isNotEmpty() && (it != BOOK_REVIEW_TAG || BOOK_REVIEW_TAG in existingTags) }
                .distinct()
                .let { filtered ->
                    if (BOOK_REVIEW_TAG in existingTags && BOOK_REVIEW_TAG !in filtered) {
                        filtered + BOOK_REVIEW_TAG
                    } else {
                        filtered
                    }
                }
            db.noteDao().upsert(
                entity.copy(
                    // 清空已有想法写 "" 而非 null："" 仍按空白判为 HIGHLIGHT，但云同步
                    // 拉取合并能区分「主动清空」与「从未写过（null）」，避免旧想法复活。
                    notes = noteText.trim().ifBlank { if (entity.notes != null) "" else null },
                    tag = NoteTags.serialize(safeTags),
                ),
            )
        }
    }

    // ------------------------------------------------------------- export

    /** Where an export goes; the screen turns [Done] into a share sheet. */
    sealed interface ExportState {
        data object Idle : ExportState
        data object Running : ExportState
        data class Done(val file: java.io.File) : ExportState
        data class Failed(val message: String) : ExportState
    }

    private val _exportState = MutableStateFlow<ExportState>(ExportState.Idle)
    val exportState: StateFlow<ExportState> = _exportState

    private val exportDir = java.io.File(app.cacheDir, "data-export")

    /**
     * Export every note and highlight through the same encoder Settings →
     * Backup uses (`DesktopBridge` rows + `DataExport.writeExport`), so a file
     * exported here is byte-identical to one exported there. Bookmarks are not
     * part of the desktop export format and are not included.
     */
    fun exportAnnotations(format: DataExport.Format) {
        if (_exportState.value is ExportState.Running) return
        viewModelScope.launch {
            _exportState.value = ExportState.Running
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val showPrivate = runCatching { libraryPrefs.showPrivate }.getOrDefault(false)
                    val privateAllowed = showPrivate && privateGate.unlocked
                    val booksList = db.bookDao().observeAll().first()
                    val lockedPrivateKeys = if (privateAllowed) {
                        emptySet()
                    } else {
                        booksList.filter { it.isPrivate }.map { it.key }.toSet()
                    }
                    val books = booksList.associateBy { it.key }
                    val notes = db.noteDao().observeAll().first().filter { note ->
                        note.bookKey !in lockedPrivateKeys && !(
                            note.text.isNullOrBlank() && note.cfi.isNullOrBlank() &&
                                BOOK_REVIEW_TAG in NoteTags.parse(note.tag)
                            )
                    }
                    val rows = notes.map { DesktopBridge.noteRowForExport(it, books) }
                    require(rows.isNotEmpty()) { "No notes or highlights to export" }
                    DataExport.writeExport(
                        outDir = exportDir,
                        records = rows,
                        format = format,
                        type = "Note",
                    )
                }
            }
            _exportState.value = result.fold(
                onSuccess = { ExportState.Done(it) },
                onFailure = { ExportState.Failed(it.message ?: "export failed") },
            )
        }
    }

    /** Reset after the share sheet has been shown (or the error dismissed). */
    fun consumeExportState() {
        _exportState.value = ExportState.Idle
    }
}

/**
 * Room rows → list items, via `engine:annotate`'s codec so the three-state rule
 * (a `notes` row is a HIGHLIGHT when its `notes` column is blank, a NOTE
 * otherwise) and the CFI handling keep exactly one owner.
 *
 * Top-level and pure on purpose: constructing [NoteEntity]/[BookmarkEntity] in a
 * JVM test needs no Android, so "N note rows + M bookmark rows produce exactly
 * N + M items with the right kinds" is directly assertable — which is the
 * reconciliation the card asks for.
 */
internal fun noteRowsToItems(
    notes: List<NoteEntity>,
    bookmarks: List<BookmarkEntity>,
): List<NoteListItem> = notes.map { note ->
    val a = AnnotationCodec.noteRowToAnnotation(
        NoteRow(
            key = note.key,
            bookKey = note.bookKey,
            date = note.date,
            chapter = note.chapter,
            chapterIndex = note.chapterIndex,
            text = note.text,
            cfi = note.cfi,
            range = note.range,
            notes = note.notes,
            percentage = note.percentage,
            color = note.color,
            tag = note.tag,
        ),
    )
    NoteListItem(
        key = a.key,
        bookKey = a.bookKey,
        kind = a.kind,
        selectedText = a.selectedText,
        noteText = a.noteText,
        label = a.label,
        chapter = a.chapter,
        percentage = a.percentage,
        cfi = a.cfiStart.takeIf { it.isNotBlank() },
        date = note.date,
        // 统一用 NoteTags.parse：兼容 JSON 数组、旧逗号串与 "[]"，避免旧逗号标签
        // 在卡片/筛选/导出里丢失或被单条编辑覆盖抹掉。
        tags = NoteTags.parse(note.tag),
        color = note.color,
        chapterIndex = note.chapterIndex,
    )
} + bookmarks.map { bookmark ->
    val a = AnnotationCodec.bookmarkRowToAnnotation(
        BookmarkRow(
            key = bookmark.key,
            bookKey = bookmark.bookKey,
            cfi = bookmark.cfi,
            label = bookmark.label,
            percentage = bookmark.percentage,
            chapter = bookmark.chapter,
        ),
    )
    NoteListItem(
        key = a.key,
        bookKey = a.bookKey,
        kind = a.kind,
        selectedText = a.selectedText,
        noteText = a.noteText,
        label = a.label,
        chapter = a.chapter,
        percentage = a.percentage,
        cfi = a.cfiStart.takeIf { it.isNotBlank() },
    )
}
