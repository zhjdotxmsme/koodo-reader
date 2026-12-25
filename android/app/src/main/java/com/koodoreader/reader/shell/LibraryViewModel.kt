package com.koodoreader.reader.shell

import android.app.Application
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.koodoreader.core.common.ShelfLogic
import com.koodoreader.core.data.KoodoDatabase
import com.koodoreader.core.data.KoodoDatabaseProvider
import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.core.importer.AtomicBookStore
import com.koodoreader.core.importer.BookRecord
import com.koodoreader.core.importer.BookRules
import com.koodoreader.core.importer.BookSource
import com.koodoreader.core.importer.ImportPipeline
import com.koodoreader.core.importer.ImportStrategy
import com.koodoreader.core.importer.TitleMatcher
import com.koodoreader.feature.translate.AiAssistant
import com.koodoreader.feature.translate.AiOutcome
import com.koodoreader.reader.FolderEnumerator
import com.koodoreader.reader.translate.AppHttpTransport
import com.koodoreader.reader.translate.AppLogLogger
import java.io.File
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Counts of user annotations attached to one book (notes/bookmarks/words). */
data class AnnotationCounts(val notes: Long, val bookmarks: Long, val words: Long)

/** Progress/result of a SAF import (folder or multi-file; P1 acceptance case). */
sealed interface ImportState {
    data object Idle : ImportState

    data class Running(
        val done: Int,
        val total: Int,
        /** The file being processed right now, for the progress line. */
        val currentName: String? = null,
    ) : ImportState

    data class Finished(
        val imported: Int,
        val duplicates: Int,
        val failed: Int,
        /** Non-null when the import died before processing (setup/enumeration). */
        val error: String? = null,
        /**
         * The per-file failures, in the order they happened.
         *
         * The pipeline already produces these; before this they were reduced
         * to `failures.size` and dropped, so a batch that failed 30 books only
         * ever said "Import failed 30" with no way to learn WHICH 30 or why.
         */
        val failures: List<ImportFailure> = emptyList(),
        /** 同名覆盖导入成功的数量（导入记录显示“已覆盖”）。 */
        val overwritten: Int = 0,
        /** 被跳过的书及原因（内容重复/书名重复/字数更少）。 */
        val skipped: List<com.koodoreader.core.importer.SkippedBook> = emptyList(),
    ) : ImportState
}

/** AI 整理书架的状态机：Idle → Running → Proposal / Failed。 */
sealed interface AiOrganizeState {
    data object Idle : AiOrganizeState
    data object Running : AiOrganizeState
    data class Proposal(val suggestion: AiShelfOrganizer.Suggestion) : AiOrganizeState

    /** [reasonKey] 是 locale key（或已本地化的原始错误消息）。 */
    data class Failed(val reasonKey: String, val detail: String = "") : AiOrganizeState
}

/** One book that did not make it into the library, and why. */
data class ImportFailure(    /** The file's display name, so the user can find it again. */
    val name: String,
    /** Already-localised reason text. */
    val reason: String,
    /**
     * The typed cause, so the UI can explain *what* went wrong instead of
     * only quoting a message.
     *
     * Null for failures raised before the pipeline ran (enumeration, picker);
     * those have no format-specific cause.
     */
    val error: com.koodoreader.core.importer.ImportError? = null,
)

/** Candidates produced by a SAF picker plus files dropped before processing. */
private class PendingBatch(
    val sources: List<BookSource>,
    val skipped: Int,
    val emptyCatalogKey: String = "No supported ebooks found",
)

/** Shelf UI state — the native mirror of the desktop config JSONs. */
data class ShelfUiState(
    /**
     * The sort as a priority chain (readest's `librarySortOrder`). A one-key
     * chain is the old single-field sort; [SortOrder.single] recovers it.
     */
    val sort: SortOrder = SortOrder.of(SortSpec.DEFAULT),
    val viewGrid: Boolean = true,
    /** Grid shows covers alone, no title/author lines (readest parity). */
    val coverOnly: Boolean = false,
    /** "grid" | "minimal" | "list" — the shelf view (D-SHELF-02). */
    val viewMode: String = "grid",
    /** How the shelf is partitioned into sections (readest's group-by). */
    val groupBy: GroupBy = GroupBy.NONE,
    val favorites: Set<String> = emptySet(),
    val trashed: Set<String> = emptySet(),
    /** 置顶的书永远排最前。 */
    val pinned: Set<String> = emptySet(),
    val manualOrder: List<String> = emptyList(),
    val favoritesOnly: Boolean = false,
    val searchQuery: String = "",
    val shelves: Map<String, List<String>> = emptyMap(),
    val activeShelf: String? = null,
    /**
     * Reading-status filter. Session state, not persisted: it is a quick
     * "show me what I have not started" lens, not a shelf property.
     */
    val statusFilter: ReadingStatusFilter = ReadingStatusFilter.ALL,
)

/**
 * Which books the shelf shows by reading progress.
 *
 * Desktop parity is deliberately loose here — the desktop filters by tag, which
 * this schema has no column for, so the native shell offers the two things the
 * progress data actually supports.
 */
enum class ReadingStatusFilter(val labelKey: String) {
    ALL("All books"),
    UNREAD("Unread"),
    IN_PROGRESS("Reading"),
    FINISHED("Finished"),
    ;

    fun matches(fraction: Float?): Boolean {
        val f = fraction ?: 0f
        return when (this) {
            ALL -> true
            UNREAD -> f <= 0.01f
            IN_PROGRESS -> f > 0.01f && f < 0.99f
            FINISHED -> f >= 0.99f
        }
    }
}

/** One labelled section of the shelf; [label] is null when not grouping. */
data class ShelfGroup(
    val label: String?,
    val books: List<BookEntity>,
)

class LibraryViewModel(app: Application) : AndroidViewModel(app) {

    private val db: KoodoDatabase = KoodoDatabaseProvider.get(app)
    private val prefs = LibraryPrefs(app)

    // 导入比对设置（Reeden「导入书籍策略」）：
    private val _importStrategy = MutableStateFlow(prefs.importStrategy)
    val importStrategy: StateFlow<ImportStrategy> = _importStrategy
    private val _importIgnoreRules = MutableStateFlow(prefs.importIgnoreRules)
    val importIgnoreRules: StateFlow<String> = _importIgnoreRules

    fun setImportStrategy(value: ImportStrategy) {
        prefs.importStrategy = value
        _importStrategy.value = value
    }

    fun setImportIgnoreRules(value: String) {
        prefs.importIgnoreRules = value
        _importIgnoreRules.value = value
    }
    private val recentBooks = RecentBooks(SharedRecentPrefs(app))
    private val progressPrefs = ReaderProgressPrefs(app)

    /**
     * The recent-reading index as a flow.
     *
     * It has to be a flow, not a plain read: [libraryBooks] sorts by
     * "recently read", and opening a book changes that index. With a plain
     * read the list was never re-sorted — the shelf kept the order it had
     * before the book was opened, which read as "sorting does not work".
     */
    private val _recentMillis = MutableStateFlow(recentBooks.recentMillis())
    private val recentMillis: StateFlow<Map<String, Long>> = _recentMillis

    /**
     * P1-5：彻底删除事件流。LibraryScreen 收集后转发给共享 SyncAutoController
     * （`onBooksDeleted`）——删除同步不看 autoSync 开关，立即上传快照。
     */
    private val _bookDeletions = MutableSharedFlow<List<String>>(extraBufferCapacity = 4)
    val bookDeletions: MutableSharedFlow<List<String>> = _bookDeletions
    private val importReconciliation = viewModelScope.async(Dispatchers.IO) {
        val booksDir = File(app.filesDir, "books")
        val rows = db.bookDao().observeAll().first()
        val ownedPaths = ReaderFiles.resolvableBookPaths(booksDir, rows)
        AtomicBookStore(booksDir).reconcile(ownedPaths)
    }

    private val _libraryLoading = MutableStateFlow(true)
    val libraryLoading: StateFlow<Boolean> = _libraryLoading

    /** Last failure from the books stream; null when healthy. Cleared by [retryLoad]. */
    private val _loadError = MutableStateFlow<Throwable?>(null)
    val loadError: StateFlow<Throwable?> = _loadError

    /** Re-emitted by [retryLoad] to restart the books stream after a failure. */
    private val retryTick = MutableStateFlow(0)

    @OptIn(ExperimentalCoroutinesApi::class)
    val books: StateFlow<List<BookEntity>> =
        retryTick.flatMapLatest {
            db.bookDao().observeAll()
                .onEach {
                    _libraryLoading.value = false
                    _loadError.value = null
                }
                .catch { e ->
                    _libraryLoading.value = false
                    _loadError.value = e
                }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // ── P1-7 私密书 ────────────────────────────────────────────────────────

    /** 私密书显示开关（默认隐藏；冷启动必须同时满足会话已解锁，防杀进程后绕过生物识别）。 */
    private val gate: PrivateBooksGate by lazy { PrivateBooksGate.shared(prefs) }
    private val _showPrivate = MutableStateFlow(prefs.showPrivate && gate.mayShowPrivate())
    val showPrivate: StateFlow<Boolean> = _showPrivate

    private val libraryPrefsSp = getApplication<Application>()
        .getSharedPreferences("library_prefs", android.content.Context.MODE_PRIVATE)
    private val privateSwitchListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == "showPrivateBooks") {
            _showPrivate.value = prefs.showPrivate && gate.mayShowPrivate()
        }
    }

    init {
        libraryPrefsSp.registerOnSharedPreferenceChangeListener(privateSwitchListener)
        viewModelScope.launch {
            gate.unlockedFlow.collect { unlocked ->
                _showPrivate.value = prefs.showPrivate && unlocked
            }
        }
        // Reclaim orphaned decrypted copies (comics/crashes) on cold start; active
        // files are newer than the cutoff so running readers are untouched.
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { ReaderFiles.cleanDecryptedCache(app.cacheDir) }
        }
    }

    override fun onCleared() {
        libraryPrefsSp.unregisterOnSharedPreferenceChangeListener(privateSwitchListener)
        super.onCleared()
    }

    /**
     * 解锁成功回调（LibraryScreen 收集后弹 BiometricPrompt）。
     * 非空 = 需要解锁才能显示私密书；解锁结果经 [onUnlockResult] 回来。
     */
    private val _unlockRequest = MutableStateFlow(false)
    val unlockRequest: StateFlow<Boolean> = _unlockRequest

    /** 解锁成功：开显示 + 记住会话级解锁。失败：保持隐藏。 */
    fun onUnlockResult(success: Boolean) {
        _unlockRequest.value = false
        if (success) {
            prefs.showPrivate = true
            _showPrivate.value = true
        } else {
            // 失败不泄露任何信息：保持隐藏，不开提示。
            prefs.showPrivate = false
            _showPrivate.value = false
        }
    }

    /**
     * 切换私密书显示。开启时需要生物识别（LibraryScreen 收到
     * [unlockRequest] 后弹 prompt 并调 [onUnlockResult]）；关闭直接生效。
     */
    fun toggleShowPrivate() {
        if (_showPrivate.value) {
            prefs.showPrivate = false
            _showPrivate.value = false
            PrivateBooksGate.shared(prefs).lock()
        } else {
            // 先开意图，锁由 UI 层的 prompt 把关；prompt 失败会关回去。
            _unlockRequest.value = true
        }
    }

    /** 导入时自动设为私密（可选开关）。 */
    val autoPrivateImport: Boolean get() = prefs.autoPrivateImport

    fun setAutoPrivateImport(enabled: Boolean) {
        prefs.autoPrivateImport = enabled
    }

    /** 私密标记切换（书架长按菜单）。私密书同时加密书籍文件（P1-7）。 */
    /**
     * Updates a book row after its file was replaced on disk (D-EDIT-03):
     * recomputes MD5 and size from the new bytes so dedupe/refresh see the
     * repacked package, not the original.
     */
    fun markRepacked(bookKey: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val book = db.bookDao().getByKey(bookKey) ?: return@launch
            val booksDir = File(getApplication<Application>().filesDir, "books")
            val rel = (book.path ?: "$bookKey.epub")
                .removePrefix(booksDir.absolutePath).removePrefix("/")
            val file = File(booksDir, rel).takeIf { it.isFile } ?: return@launch
            val digest = java.security.MessageDigest.getInstance("MD5")
            val size = runCatching {
                file.inputStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        digest.update(buffer, 0, read)
                        total += read
                    }
                    total
                }
            }.getOrDefault(file.length())
            val md5 = digest.digest().joinToString("") { "%02x".format(it) }
            db.bookDao().upsert(
                book.copy(md5 = md5, size = size).copy(path = book.path ?: "books/$rel"),
            )
        }
    }

    private val privateMutex = Mutex()

    /**
     * Toggle private flag + file encryption/decryption from shelf click callbacks.
     *
     * Non-suspend for source compatibility with existing `() -> Unit` and
     * `(String, Boolean) -> Unit` callbacks; returns `true` when the work was
     * accepted/scheduled. Call [setPrivateNow] from a coroutine when the real
     * completion result is needed. Failures always write [statusMessage] and
     * leave DB `isPrivate` unchanged (except auto-private import fallback).
     */
    fun setPrivate(key: String, private: Boolean): Boolean {
        if (key.isBlank()) return false
        viewModelScope.launch(Dispatchers.IO) {
            setPrivateNow(key, private)
        }
        return true
    }

    /** Suspends until encryption/decryption + Room update finish; returns true on success. */
    suspend fun setPrivateNow(key: String, private: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            privateMutex.withLock { setPrivateLocked(key, private) }
        }

    private suspend fun setPrivateLocked(key: String, private: Boolean): Boolean {
        val book = try {
            db.bookDao().getByKey(key)
        } catch (e: Exception) {
            _statusMessage.value = "Could not read book: ${e.message ?: e.javaClass.simpleName}"
            return false
        }
        if (book == null) {
            _statusMessage.value = "Book not found"
            return false
        }
        val appFiles = getApplication<Application>().filesDir
        val booksDir = File(appFiles, "books")
        try {
            val candidates = ReaderFiles.findBookFileCandidates(
                booksDir = booksDir,
                appFilesDir = appFiles,
                bookKey = key,
                format = book.format,
                recordedPath = book.path,
            )
            val plainCandidates = candidates.filter {
                !it.name.endsWith(BookCipher.SUFFIX, ignoreCase = true) && it.isFile
            }
            val encCandidates = candidates.filter {
                it.name.endsWith(BookCipher.SUFFIX, ignoreCase = true) && it.isFile
            }

            if (private) {
                val plain = plainCandidates.firstOrNull()
                val enc = encCandidates.firstOrNull()
                when {
                    plain != null -> {
                        val encrypted = try {
                            BookCipher.encryptFile(plain)
                        } catch (e: Exception) {
                            Result.failure(e)
                        }
                        val encFile = encrypted.getOrElse { e ->
                            _statusMessage.value = "Could not encrypt book: ${e.message ?: "encryption failed"}"
                            return false
                        }
                        db.bookDao().upsert(book.copy(isPrivate = true, path = encFile.absolutePath))
                        _statusMessage.value = "Marked as private"
                        return true
                    }
                    enc != null -> {
                        db.bookDao().upsert(book.copy(isPrivate = true, path = enc.absolutePath))
                        _statusMessage.value = "Marked as private"
                        return true
                    }
                    else -> {
                        // Physical book or missing local file: still flag isPrivate.
                        db.bookDao().upsert(book.copy(isPrivate = true))
                        _statusMessage.value = if (
                            book.format.equals("physical", ignoreCase = true) || book.path.isNullOrBlank()
                        ) {
                            "Marked as private"
                        } else {
                            "Marked as private (local book file not found to encrypt)"
                        }
                        return true
                    }
                }
            } else {
                val enc = encCandidates.firstOrNull()
                if (enc != null) {
                    val bytes = BookCipher.decryptFile(enc).getOrElse { e ->
                        _statusMessage.value = "Could not decrypt book: ${e.message ?: "decryption failed"}"
                        return false
                    }
                    val plainName = enc.name.removeSuffix(BookCipher.SUFFIX)
                    val plain = File(enc.parentFile ?: booksDir, plainName)
                    if (!ReaderFiles.atomicWriteBytes(plain, bytes)) {
                        _statusMessage.value = "Could not write decrypted book file"
                        return false
                    }
                    // Plaintext is durably on disk before removing `.enc` or updating Room.
                    if (!enc.delete() && enc.exists()) {
                        _statusMessage.value = "Could not remove encrypted book file"
                        return false
                    }
                    db.bookDao().upsert(book.copy(isPrivate = false, path = plain.absolutePath))
                } else {
                    val existingPlain = plainCandidates.firstOrNull()
                    db.bookDao().upsert(
                        book.copy(
                            isPrivate = false,
                            path = existingPlain?.absolutePath ?: book.path,
                        ),
                    )
                }
                _statusMessage.value = "Private status removed"
                return true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _statusMessage.value = "Private status change failed: ${e.message ?: e.javaClass.simpleName}"
            return false
        }
    }

    /** Clear the error and re-trigger the Room query (see [books]). */
    fun retryLoad() {
        _loadError.value = null
        retryTick.value++
    }

    // ------------------------------------------------------------------
    // Shelf (sort / view / favorites / trash / manual order) — persisted in
    // LibraryPrefs, semantics in LibraryLogic (desktop parity, bookDrag.ts).
    // ------------------------------------------------------------------

    private val _shelf = MutableStateFlow(
        ShelfUiState(
            // An install from before the chain existed has no chain pref: keep
            // the single-field sort it had.
            sort = prefs.sortChain?.let(::SortOrder)
                ?: SortOrder.of(SortSpec(prefs.sortField, prefs.sortAscending)),
            viewGrid = prefs.viewGrid,
            coverOnly = prefs.coverOnly,
            viewMode = prefs.viewMode,
            groupBy = prefs.groupBy,
            favorites = prefs.favorites(),
            trashed = prefs.trashed(),
            pinned = prefs.pinned(),
            manualOrder = prefs.manualOrder(),
            shelves = prefs.shelves(),
        ),
    )
    val shelf: StateFlow<ShelfUiState> = _shelf

    /**
     * Reading progress per book, as a flow.
     *
     * The progress is written when the reader saves a position, so it has to
     * be a flow for the "reading progress" sort to see it change.
     */
    private val _progressFractions = MutableStateFlow(progressPrefs.allFractions())
    private val progressFractions: StateFlow<Map<String, Double>> = _progressFractions

    /**
     * The shelf after every filter and the sort chain, as entities.
     *
     * Both the flat list and the grouped sections derive from this one flow so
     * the two can never disagree about which books are on the shelf.
     */
    private val visibleEntities: StateFlow<List<BookEntity>> =
        combine(
            books,
            _shelf,
            recentMillis,
            progressFractions,
            combine(_showPrivate, gate.unlockedFlow) { want, unlocked -> want && unlocked },
        ) { list, s, recent, progress, showPrivate ->
            val byKey = list.associateBy { it.key }
            // P1-7：私密书默认从书架隐藏（显式开关打开才显示）。
            val onShelf = if (showPrivate) list else list.filterNot { it.isPrivate }
            val sortable = onShelf.map { it.toSortable(progress) }
            val visible = LibraryLogic.visibleKeys(sortable, s.trashed)
            var keys = LibraryLogic.pinnedFirst(
                LibraryLogic.sortedKeysByOrder(
                    visible,
                    s.sort,
                    s.manualOrder,
                    recent,
                ),
                s.pinned,
            )
            // Reading-status lens: keep only the books whose progress falls in
            // the selected bucket.
            if (s.statusFilter != ReadingStatusFilter.ALL) {
                keys = keys.filter { key ->
                    s.statusFilter.matches(progress[key]?.toFloat())
                }
            }
            if (s.favoritesOnly) keys = keys.filter { it in s.favorites }
            val shelfKeys = s.activeShelf?.let { s.shelves[it]?.toSet() }
            if (shelfKeys != null) keys = keys.filter { it in shelfKeys }
            val entities = keys.mapNotNull { byKey[it] }
            val matched = LibraryLogic.filterByQuery(
                entities.map { it.toSortable(progress) },
                s.searchQuery,
            ).map { it.key }.toSet()
            entities.filter { it.key in matched }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Books the shelf shows (trashed excluded, sorted, filtered). */
    val libraryBooks: StateFlow<List<BookEntity>> = visibleEntities

    /**
     * The shelf partitioned into sections by [ShelfUiState.groupBy].
     *
     * Section order follows the first book of each section, so the sort chain
     * decides both the within-section order and the section order; a
     * [GroupBy.NONE] shelf is a single unlabelled section.
     */
    val libraryGroups: StateFlow<List<ShelfGroup>> =
        combine(visibleEntities, _shelf, progressFractions) { list, s, progress ->
            if (s.groupBy == GroupBy.NONE) {
                listOf(ShelfGroup(label = null, books = list))
            } else {
                val byKey = list.associateBy { it.key }
                LibraryLogic.groupBooks(list.map { it.toSortable(progress) }, s.groupBy)
                    .map { group ->
                        ShelfGroup(
                            label = group.label,
                            books = group.books.mapNotNull { byKey[it.key] },
                        )
                    }
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private fun BookEntity.toSortable(progress: Map<String, Double>) = SortableBook(
        key = key,
        name = name,
        author = author,
        format = format,
        size = size,
        progressFraction = progress[key]?.toFloat(),
        publisher = publisher,
        description = description,
    )

    /** 回收站视图：trashed 集合内的书（按加入时间倒序近似 = key 倒序）。 */
    val trashedBooks: StateFlow<List<BookEntity>> =
        combine(books, _shelf) { list, s ->
            list.filter { it.key in s.trashed }.sortedByDescending { it.key }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun markRecentOpened(bookKey: String) {
        recentBooks.markOpened(bookKey, System.currentTimeMillis())
        // Re-publish the index so a "recently read" shelf re-sorts right away.
        _recentMillis.value = recentBooks.recentMillis()
    }

    /**
     * Re-read the reading progress from the store.
     *
     * The reader writes the progress when it saves a position, which happens
     * in the reader screens — not here. So the shelf has to pull the values
     * again when it comes back to the foreground, otherwise a "reading
     * progress" sort would still show the values from the last visit.
     */
    fun refreshProgress() {
        _progressFractions.value = progressPrefs.allFractions()
    }

    // ------------------------------------------------------------------
    // Multi-select editing (domain plan T2): selection is session state,
    // delete reuses the trash flow, move goes through BookFileMover so a
    // failed Room write rolls the file back.
    // ------------------------------------------------------------------

    private val _selection = MutableStateFlow(LibrarySelection())
    val selection: StateFlow<LibrarySelection> = _selection

    fun toggleSelection(key: String) {
        _selection.value = _selection.value.toggle(key)
    }

    /** 长按另一本时从锚点扩选到该书（Reeden 的区间多选）。 */
    fun extendSelectionTo(key: String) {
        _selection.value = _selection.value.rangeTo(
            libraryBooks.value.map { it.key },
            key,
        )
    }

    fun selectAllVisible() {
        selectVisibleKeys(libraryBooks.value.map { it.key })
    }

    /** 只全选当前界面实际可见/过滤后的 key 集合（防止搜索后全选误伤整库）。 */
    fun selectVisibleKeys(keys: Collection<String>) {
        _selection.value = _selection.value.selectAll(keys)
    }

    fun clearSelection() {
        _selection.value = _selection.value.clear()
    }

    /** Keys soft-deleted but still undoable until [commitDelete] / next delete. */
    private val pendingTrash = mutableSetOf<String>()
    /** Batch set -> favorites that trashing that batch removed (restored on undo). */
    private val removedFavByBatch = mutableMapOf<Set<String>, Set<String>>()
    /** Keys removed from favorites by trashing (for legacy single-key restore/undoDelete). */
    private val legacyRemovedFavs = mutableSetOf<String>()

    fun deleteSelected() {
        trashBooks(_selection.value.selected)
    }

    /**
     * Soft-delete a batch of keys in ONE prefs write and return the immutable
     * batch. Callers undo/commit with [undoTrashBatch] / [commitTrashBatch]
     * passing their captured batch so concurrent snackbars never cross-undo
     * or clobber each other's pending sets.
     */
    fun trashBooks(keys: Collection<String>): Set<String> {
        val batch = keys.toSet()
        if (batch.isEmpty()) return emptySet()
        val before = _shelf.value
        val removedFavs = batch.filter { it in before.favorites }.toSet()
        pendingTrash += batch
        if (removedFavs.isNotEmpty()) {
            removedFavByBatch[batch] = removedFavByBatch[batch].orEmpty() + removedFavs
            legacyRemovedFavs += removedFavs
        }
        val t = LibraryLogic.softDelete(batch.toList(), before.trashed, before.favorites)
        prefs.setFavorites(t.favorites)
        prefs.setTrashed(t.trashed)
        updateShelf { it.copy(favorites = t.favorites, trashed = t.trashed) }
        clearSelection()
        notifyBooksDeletedSync()
        return batch
    }

    /** Restore exactly this batch from trash (independent of any other snackbar). */
    fun undoTrashBatch(batch: Set<String>) {
        if (batch.isEmpty()) return
        pendingTrash -= batch
        val batchFavs = removedFavByBatch.remove(batch).orEmpty()
        val t = LibraryLogic.restore(batch.toList(), _shelf.value.trashed)
        val restoreFavs = batchFavs.filter { it !in t.trashed }.toSet()
        val nextFavs = (_shelf.value.favorites + restoreFavs).toSet()
        legacyRemovedFavs -= restoreFavs
        prefs.setFavorites(nextFavs)
        prefs.setTrashed(t.trashed)
        updateShelf { it.copy(favorites = nextFavs, trashed = t.trashed) }
    }

    /** Confirm a batch: only drops that batch from the legacy pending set. */
    fun commitTrashBatch(batch: Set<String>) {
        pendingTrash -= batch
        removedFavByBatch.remove(batch)
    }

    /** Delete a named shelf without touching [ShelfUiState.activeShelf]. */
    fun deleteShelf(title: String) {
        if (title.isBlank() || title !in _shelf.value.shelves) return
        val c = ShelfLogic.delete(_shelf.value.shelves, title)
        prefs.setShelves(c.shelves)
        updateShelf {
            it.copy(shelves = c.shelves, activeShelf = it.activeShelf?.takeIf { name -> name != title })
        }
    }

    /** Replace the full shelf map (reordering categories / cover-priority edits). */
    fun replaceShelves(map: Map<String, List<String>>) {
        prefs.setShelves(map)
        updateShelf { it.copy(shelves = map) }
    }

    /** Re-read shelf prefs edited by other screens (分类管理 / 详情页) on return. */
    fun refreshShelfFromPrefs() {
        val sp = prefs.shelves()
        updateShelf {
            it.copy(
                shelves = sp,
                pinned = prefs.pinned(),
                trashed = prefs.trashed(),
                favorites = prefs.favorites(),
            )
        }
    }


    /** Undo a pending delete: restore every pending key, then drop the batch. */
    fun undoDelete() {
        pendingTrash.toList().forEach(::restoreFromTrash)
        pendingTrash.clear()
        removedFavByBatch.clear()
    }

    /** Confirm a pending delete: the trash write is already on disk. */
    fun commitDelete() {
        pendingTrash.clear()
        removedFavByBatch.clear()
    }

    fun moveSelectedTo(targetDir: File) {
        val keys = _selection.value.selected.toList()
        if (keys.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val booksDir = File(getApplication<Application>().filesDir, "books")
            val failures = ArrayList<String>()
            keys.forEach { key ->
                val book = db.bookDao().getByKey(key) ?: return@forEach
                val failure = runCatching {
                    BookFileMover.moveAndUpdate(book, targetDir, booksDir) { moved ->
                        kotlinx.coroutines.runBlocking { db.bookDao().upsert(moved) }
                    }
                }.exceptionOrNull()
                if (failure != null) failures += failure.message ?: "Cannot move book"
            }
            if (failures.isNotEmpty()) _statusMessage.value = failures.joinToString("\n")
            clearSelection()
        }
    }

    /** 批量归架：把选中的书全部加入 [title] 书架（一次写盘）。 */
    fun addSelectedToShelf(title: String) {
        val keys = _selection.value.selected.toList()
        if (keys.isEmpty()) return
        val created = ShelfLogic.create(_shelf.value.shelves, title)
        val c = ShelfLogic.addBooks(created.shelves, title, keys)
        prefs.setShelves(c.shelves)
        updateShelf { it.copy(shelves = c.shelves) }
        clearSelection()
    }

    /** 批量收藏：选中的书已全部收藏则取消，否则全部收藏。 */
    fun toggleFavoriteSelected() {
        val keys = _selection.value.selected
        if (keys.isEmpty()) return
        updateShelf { s ->
            val allFavorite = keys.all { it in s.favorites }
            val favs = if (allFavorite) s.favorites - keys else s.favorites + keys
            prefs.setFavorites(favs)
            s.copy(favorites = favs)
        }
        clearSelection()
    }

    // ------------------------------------------------------------------
    // AI 整理书架：AI 只给建议，用户在预览里逐项确认后才落库。
    // ------------------------------------------------------------------

    private val _aiOrganize =
        MutableStateFlow<AiOrganizeState>(AiOrganizeState.Idle)
    val aiOrganize: StateFlow<AiOrganizeState> = _aiOrganize
    private var aiOrganizeJob: Job? = null

    /**
     * 让 AI 基于当前书架视图的书目摘要提议分组/改名。
     * 未配置 AI、网络失败、回答不可解析都落到 [AiOrganizeState.Failed]（带 locale key）。
     */
    fun organizeWithAi() {
        if (_aiOrganize.value is AiOrganizeState.Running) return
        val config = AiModelPrefs(getApplication()).load()
        if (!config.isUsable()) {
            _aiOrganize.value = AiOrganizeState.Failed("Configure an AI model in Settings first")
            return
        }
        val books = libraryBooks.value
        if (books.isEmpty()) {
            _aiOrganize.value = AiOrganizeState.Failed("No books to organize")
            return
        }
        _aiOrganize.value = AiOrganizeState.Running
        aiOrganizeJob = viewModelScope.launch {
            val prompt = AiShelfOrganizer.buildPrompt(books, _shelf.value.shelves)
            val assistant = AiAssistant(
                config = config,
                transport = AppHttpTransport(connectTimeoutMs = 10_000, readTimeoutMs = 60_000),
                rawLogger = AppLogLogger("AiShelf"),
            )
            _aiOrganize.value = when (val outcome = assistant.complete(prompt)) {
                is AiOutcome.Success ->
                    AiShelfOrganizer.parse(outcome.text, books)
                        ?.let { AiOrganizeState.Proposal(it) }
                        ?: AiOrganizeState.Failed("AI returned an unusable answer")
                AiOutcome.NotConfigured ->
                    AiOrganizeState.Failed("Configure an AI model in Settings first")
                is AiOutcome.Failure ->
                    AiOrganizeState.Failed("AI request failed", outcome.detail)
            }
        }
    }

    fun dismissAiOrganize() {
        aiOrganizeJob?.cancel()
        aiOrganizeJob = null
        _aiOrganize.value = AiOrganizeState.Idle
    }

    /**
     * 应用用户勾选的建议：书架分组批量归架，改名逐条写库。
     * [shelfTitles] / [renameKeys] 是预览里仍然勾选的条目。
     */
    fun applyAiProposal(
        proposal: AiShelfOrganizer.Suggestion,
        shelfTitles: Set<String>,
        renameKeys: Set<String>,
    ) {
        val chosenShelves = proposal.shelves.filter { it.title in shelfTitles }
        if (chosenShelves.isNotEmpty()) {
            var current = _shelf.value.shelves
            for (suggestion in chosenShelves) {
                val created = ShelfLogic.create(current, suggestion.title)
                current = ShelfLogic.addBooks(
                    created.shelves,
                    suggestion.title,
                    suggestion.books.map { it.key },
                ).shelves
            }
            prefs.setShelves(current)
            updateShelf { it.copy(shelves = current) }
        }
        val chosenRenames = proposal.renames.filter { it.key in renameKeys }
        if (chosenRenames.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) {
                val dao = db.bookDao()
                for (rename in chosenRenames) {
                    val entity = dao.getByKey(rename.key) ?: continue
                    dao.upsert(entity.copy(name = rename.newName))
                }
            }
        }
        dismissAiOrganize()
    }

    /**
     * The direction a field starts in when it is added to the chain:
     * ADDED / SIZE / LAST_READ / PROGRESS read best newest-or-largest first;
     * text fields read A→Z. "ascending" is the ascending order of the field's
     * natural key, so "recently read" ascending is oldest-read-first.
     */
    private fun defaultAscending(field: SortField): Boolean = when (field) {
        SortField.ADDED, SortField.SIZE, SortField.LAST_READ, SortField.PROGRESS -> false
        else -> true
    }

    /**
     * Replace the whole chain with one field — the flat sheet's old tap
     * behaviour. Tapping the field that is already the only key flips its
     * direction instead.
     */
    fun setSortField(field: SortField) {
        val cur = _shelf.value.sort
        if (cur.keys.size == 1 && cur.keys[0].field == field) {
            toggleSortKeyDirection(field)
            return
        }
        updateShelf { it.copy(sort = SortOrder(listOf(SortKey(field, defaultAscending(field))))) }
    }

    /** Flip one key's direction, leaving its priority alone. */
    fun toggleSortKeyDirection(field: SortField) = updateShelf { s ->
        s.copy(
            sort = SortOrder(
                s.sort.keys.map {
                    if (it.field == field) it.copy(ascending = !it.ascending) else it
                },
            ),
        )
    }

    /** Append a field to the chain at the lowest priority. */
    fun addSortKey(field: SortField) = updateShelf { s ->
        if (s.sort.keys.any { it.field == field }) return@updateShelf s
        s.copy(sort = SortOrder(s.sort.keys + SortKey(field, defaultAscending(field))))
    }

    /** Drop a key; the chain may not become empty. */
    fun removeSortKey(field: SortField) = updateShelf { s ->
        val next = s.sort.keys.filterNot { it.field == field }
        if (next.isEmpty()) s else s.copy(sort = SortOrder(next))
    }

    /** Move a key one step up (true) or down (false) the priority order. */
    fun moveSortKey(field: SortField, up: Boolean) = updateShelf { s ->
        val keys = s.sort.keys.toMutableList()
        val i = keys.indexOfFirst { it.field == field }
        val j = if (up) i - 1 else i + 1
        if (i < 0 || j < 0 || j >= keys.size) return@updateShelf s
        keys.add(j, keys.removeAt(i))
        s.copy(sort = SortOrder(keys))
    }

    fun setGroupBy(groupBy: GroupBy) = updateShelf { it.copy(groupBy = groupBy) }

    fun setViewGrid(grid: Boolean) = updateShelf { it.copy(viewGrid = grid) }

    fun setViewMode(mode: String) = updateShelf { it.copy(viewMode = mode) }

    fun setCoverOnly(coverOnly: Boolean) = updateShelf { it.copy(coverOnly = coverOnly) }

    fun setFavoritesOnly(only: Boolean) = updateShelf { it.copy(favoritesOnly = only) }

    fun setStatusFilter(filter: ReadingStatusFilter) =
        updateShelf { it.copy(statusFilter = filter) }

    fun setSearchQuery(query: String) = updateShelf { it.copy(searchQuery = query) }

    fun setActiveShelf(title: String?) = updateShelf { it.copy(activeShelf = title) }

    fun createShelf(title: String) {
        val c = ShelfLogic.create(_shelf.value.shelves, title)
        prefs.setShelves(c.shelves)
        updateShelf { it.copy(shelves = c.shelves, activeShelf = title.trim().ifEmpty { it.activeShelf }) }
    }

    fun deleteActiveShelf() {
        val title = _shelf.value.activeShelf ?: return
        val c = ShelfLogic.delete(_shelf.value.shelves, title)
        prefs.setShelves(c.shelves)
        updateShelf { it.copy(shelves = c.shelves, activeShelf = null) }
    }

    fun addToShelf(title: String, bookKey: String) {
        val created = ShelfLogic.create(_shelf.value.shelves, title)
        val c = ShelfLogic.addBooks(created.shelves, title, listOf(bookKey))
        prefs.setShelves(c.shelves)
        updateShelf { it.copy(shelves = c.shelves) }
    }

    /**
     * Rename a shelf, keeping its book order.
     *
     * [ShelfLogic.rename] already existed but had no caller, so a shelf name
     * was permanent once created. A collision leaves everything untouched.
     */
    fun renameShelf(from: String, to: String): Boolean {
        val clean = to.trim()
        if (clean.isEmpty()) {
            _statusMessage.value = "Shelf name cannot be empty"
            return false
        }
        if (clean == from) {
            _statusMessage.value = "Shelf name is unchanged"
            return false
        }
        return try {
            val c = ShelfLogic.rename(_shelf.value.shelves, from, clean)
            if (c.changed == 0) {
                _statusMessage.value = if (_shelf.value.shelves.containsKey(clean)) {
                    "A shelf with that name already exists"
                } else {
                    "Shelf could not be renamed"
                }
                false
            } else {
                prefs.setShelves(c.shelves)
                updateShelf {
                    it.copy(
                        shelves = c.shelves,
                        activeShelf = if (it.activeShelf == from) clean else it.activeShelf,
                    )
                }
                _statusMessage.value = "Shelf renamed"
                true
            }
        } catch (e: Exception) {
            _statusMessage.value = "Shelf rename failed: ${e.message ?: e.javaClass.simpleName}"
            false
        }
    }

    /**
     * Remove books from the active shelf (they stay in the library).
     *
     * [ShelfLogic.removeBooks] existed with no caller either, so once a book
     * was on a shelf it could only leave by deleting the whole shelf.
     */
    fun removeFromShelf(title: String, bookKeys: List<String>) {
        if (title.isBlank() || bookKeys.isEmpty()) return
        val c = ShelfLogic.removeBooks(_shelf.value.shelves, title, bookKeys)
        if (c.changed == 0) return
        prefs.setShelves(c.shelves)
        updateShelf { it.copy(shelves = c.shelves) }
    }

    /** 收藏/取消收藏；收藏同时把书从回收站恢复（桌面 parity）。 */
    /** 置顶 / 取消置顶。 */
    fun togglePinned(key: String) = updateShelf {
        val pinned = if (key in it.pinned) it.pinned - key else it.pinned + key
        prefs.setPinned(pinned)
        it.copy(pinned = pinned)
    }

    fun toggleFavorite(key: String) = updateShelf {
        val t = if (key in it.favorites) {
            ShelfTransition(it.trashed, it.favorites - key, 1)
        } else {
            LibraryLogic.favorite(listOf(key), it.trashed, it.favorites)
        }
        prefs.setFavorites(t.favorites)
        prefs.setTrashed(t.trashed)
        it.copy(favorites = t.favorites, trashed = t.trashed)
    }

    fun moveToTrash(key: String) {
        if (key in _shelf.value.favorites) legacyRemovedFavs += key
        updateShelf {
            val t = LibraryLogic.softDelete(listOf(key), it.trashed, it.favorites)
            prefs.setFavorites(t.favorites)
            prefs.setTrashed(t.trashed)
            it.copy(favorites = t.favorites, trashed = t.trashed)
        }
        notifyBooksDeletedSync()
    }

    fun restoreFromTrash(key: String) {
        val refav = legacyRemovedFavs.remove(key)
        updateShelf {
            val t = LibraryLogic.restore(listOf(key), it.trashed)
            val nextFavs = if (refav) it.favorites + key else it.favorites
            prefs.setFavorites(nextFavs)
            prefs.setTrashed(t.trashed)
            it.copy(favorites = nextFavs, trashed = t.trashed)
        }
    }

    private fun notifyBooksDeletedSync() {
        runCatching {
            SyncAutoHolder.get(getApplication<Application>()).onBooksDeleted()
        }
    }

    /** 彻底删除：仅允许回收站内的书；连带书籍文件与封面文件。 */
    fun purge(keys: List<String>) {
        val targets = LibraryLogic.purgeTargets(keys, _shelf.value.trashed)
        if (targets.isEmpty()) return
        val app = getApplication<Application>()
        val targetSet = targets.toSet()
        viewModelScope.launch {
            val cleanupErrors = ArrayList<String>()
            withContext(Dispatchers.IO) {
                val booksDir = File(app.filesDir, "books")
                val coverStore = CoverStore(app)
                for (k in targets) {
                    val entity = runCatching { db.bookDao().getByKey(k) }.getOrNull()
                    // Remove real files (incl. moved/renamed and .enc) before dropping the row.
                    val files = ReaderFiles.filesForPurge(booksDir, k, entity?.path, entity?.format)
                    for (f in files) {
                        runCatching {
                            if (ReaderFiles.isInsideDir(booksDir, f) && f.exists() && !f.delete()) {
                                cleanupErrors.add("file ${f.name}")
                            }
                        }
                    }
                    runCatching { coverStore.fileFor(k)?.delete() }
                    progressPrefs.clear(k)
                    recentBooks.remove(k)

                    // Related annotations/vocabulary; frozen Room schema untouched.
                    runCatching { db.noteDao().deleteForBook(k) }
                        .onFailure { cleanupErrors.add("notes:$k") }
                    runCatching {
                        db.bookmarkDao().observeForBook(k).first().forEach { bm ->
                            db.bookmarkDao().deleteByKey(bm.key)
                        }
                    }.onFailure { cleanupErrors.add("bookmarks:$k") }
                    runCatching {
                        db.wordDao().observeForBook(k).first().forEach { w ->
                            db.wordDao().deleteByKey(w.key)
                        }
                    }.onFailure { cleanupErrors.add("words:$k") }

                    runCatching {
                        app.getSharedPreferences("book_characters_prefs", android.content.Context.MODE_PRIVATE)
                            .edit().remove("characters:" + URLEncoder.encode(k, "UTF-8")).apply()
                        app.getSharedPreferences("book_reread_prefs", android.content.Context.MODE_PRIVATE)
                            .edit().remove("rounds:" + URLEncoder.encode(k, "UTF-8")).apply()
                    }
                    runCatching { db.bookDao().deleteByKey(k) }
                        .onFailure { cleanupErrors.add("book:$k") }
                }
                ReaderFiles.removeEmptySubdirs(booksDir)
                com.koodoreader.reader.shell.org.BookOrgStore.get(app).pruneDeletedBooks(targets)

                // Prune dead keys from shelf groups, pinned, manual order, favorites and trash.
                val remainingKeys = runCatching {
                    db.bookDao().observeAll().first().map { it.key }.toSet()
                }.getOrNull()
                val prunedShelves = if (remainingKeys != null) {
                    ShelfLogic.pruneMissing(prefs.shelves(), remainingKeys).shelves
                } else {
                    ShelfLogic.pruneMissing(prefs.shelves(), emptySet()).shelves
                }
                prefs.setShelves(prunedShelves)
                prefs.setPinned(prefs.pinned() - targetSet)
                prefs.setManualOrder(prefs.manualOrder().filterNot { it in targetSet })
                prefs.setFavorites(prefs.favorites() - targetSet)
                prefs.setTrashed(prefs.trashed() - targetSet)
            }
            legacyRemovedFavs -= targetSet
            val favSnapshot = removedFavByBatch.toMap()
            removedFavByBatch.clear()
            favSnapshot.forEach { (b, favs) ->
                val keptBatch = b - targetSet
                val keptFavs = favs - targetSet
                if (keptBatch.isNotEmpty() && keptFavs.isNotEmpty()) {
                    removedFavByBatch[keptBatch] = keptFavs
                }
            }
            pendingTrash -= targetSet
            _recentMillis.value = recentBooks.recentMillis()
            _progressFractions.value = progressPrefs.allFractions()
            updateShelf {
                it.copy(
                    trashed = prefs.trashed(),
                    favorites = prefs.favorites(),
                    pinned = prefs.pinned(),
                    manualOrder = prefs.manualOrder(),
                    shelves = prefs.shelves(),
                )
            }
            if (cleanupErrors.isNotEmpty()) {
                _statusMessage.value = "Some items could not be fully deleted (${cleanupErrors.size})"
            }
            // D-SYN-03: direct deletion push (ignores autoSync), plus legacy flow for LibraryScreen.
            notifyBooksDeletedSync()
            _bookDeletions.emit(targets)
        }
    }

    /** 拖拽落点：更新手动顺序并切到 MANUAL 排序（拖拽即启用手动模式）。 */
    fun moveManual(fromKey: String, targetKey: String) {
        if (fromKey == targetKey) return
        updateShelf { s ->
            val visibleKeys = libraryBooks.value.map { it.key }
            // seed the manual order with the currently visible shelf once
            val base = s.manualOrder.ifEmpty { visibleKeys }
            val missing = visibleKeys.filter { it !in base }
            val order = LibraryLogic.moveInOrder(base + missing, fromKey, targetKey)
            prefs.setManualOrder(order)
            s.copy(
                manualOrder = order,
                sort = SortOrder(listOf(SortKey(SortField.MANUAL, ascending = true))),
            )
        }
    }

    private fun updateShelf(block: (ShelfUiState) -> ShelfUiState) {
        val next = block(_shelf.value)
        _shelf.value = next
        // The chain is the source of truth; the single-field keys stay in sync
        // so an older build reading these prefs still sorts by the primary key.
        val primary = next.sort.keys.firstOrNull()
        prefs.sortField = primary?.field ?: SortField.ADDED
        prefs.sortAscending = primary?.ascending ?: false
        prefs.sortChain = next.sort.keys.takeIf { it.size > 1 }
        prefs.groupBy = next.groupBy
        prefs.viewGrid = next.viewGrid
        prefs.coverOnly = next.coverOnly
        prefs.viewMode = next.viewMode
    }


    fun book(bookKey: String): Flow<BookEntity?> =
        db.bookDao().observeAll()
            .map { list -> list.firstOrNull { it.key == bookKey } }
            .flowOn(Dispatchers.IO)

    fun annotationCounts(bookKey: String): Flow<AnnotationCounts> =
        combine(
            db.noteDao().observeCountForBook(bookKey),
            db.bookmarkDao().observeCountForBook(bookKey),
            db.wordDao().observeCountForBook(bookKey),
        ) { notes, bookmarks, words -> AnnotationCounts(notes, bookmarks, words) }
            .flowOn(Dispatchers.IO)

    // ------------------------------------------------------------------
    // SAF import (P1): enumerate (folder tree / multi-file picker) ->
    // ImportPipeline (copy -> streaming-MD5 dedupe -> EPUB/CBZ enrichment)
    // -> CoverStore cover files + chunked Room upserts.
    // BookRules (Kotlin single source of truth) + the pipeline's streaming
    // IO keep the 1000-book acceptance case within memory limits.
    // ------------------------------------------------------------------

    private val _importState = MutableStateFlow<ImportState>(ImportState.Idle)
    val importState: StateFlow<ImportState> = _importState

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage

    fun consumeStatusMessage() {
        _statusMessage.value = null
    }

    /** Import every book file found under this SAF tree (depth-capped). */
    fun importFolder(treeUri: Uri) {
        // Remember the tree so the folder can be rescanned without picking it
        // again; the read permission is persisted by the import path itself.
        prefs.lastImportTreeUri = treeUri.toString()
        _lastImportFolder.value = treeUri.toString()
        startImport { resolver ->
            persistReadPermission(resolver, treeUri)
            var skipped = 0
            val sources = FolderEnumerator
                .enumerate(resolver, treeUri, BookRules.FOLDER_DEPTH, BookRules.MAX_FILES)
                .mapNotNull { file ->
                    if (BookRules.getExt(file.name) !in BookRules.LIBRARY_IMPORT_EXTENSIONS) {
                        skipped++
                        return@mapNotNull null
                    }
                    BookSource(
                        name = file.name,
                        openStream = {
                            resolver.openInputStream(file.uri)
                                ?: throw IllegalStateException("stream missing for ${file.name}")
                        },
                        size = file.size,
                        mime = file.mime,
                    )
                }
                .take(BookRules.MAX_FILES)
                .toList()
            PendingBatch(
                sources = sources,
                skipped = skipped,
                emptyCatalogKey = "No supported ebooks in this folder (EPUB · PDF · MOBI · AZW3)",
            )
        }
    }

    /** Import the individually picked book files (SAF multi-select). */
    fun importFiles(fileUris: List<Uri>) {
        startImport { resolver ->
            fileUris.forEach { persistReadPermission(resolver, it) }
            var skipped = 0
            val sources = fileUris
                .mapNotNull { uri ->
                    val name = displayName(resolver, uri)
                    if (name == null) {
                        skipped++ // reported in the result, never silently dropped
                        return@mapNotNull null
                    }
                    if (BookRules.getExt(name) !in BookRules.LIBRARY_IMPORT_EXTENSIONS) {
                        skipped++
                        return@mapNotNull null
                    }
                    BookSource(
                        name = name,
                        openStream = {
                            resolver.openInputStream(uri)
                                ?: throw IllegalStateException("stream missing for $name")
                        },
                    )
                }
                .take(BookRules.MAX_FILES)
            PendingBatch(
                sources = sources,
                skipped = skipped,
                emptyCatalogKey = "No supported ebook files selected",
            )
        }
    }

    /** The in-flight import, so the user can stop a large batch. */
    private var importJob: kotlinx.coroutines.Job? = null

    /** Last imported SAF tree (persisted), for the "scan again" menu item. */
    private val _lastImportFolder = MutableStateFlow(prefs.lastImportTreeUri)
    val lastImportFolder: StateFlow<String?> = _lastImportFolder

    /** Rescan the folder the last folder-import used. No-op when there is none. */
    fun rescanLastImportFolder() {
        val raw = _lastImportFolder.value ?: return
        if (_importState.value is ImportState.Running) return
        runCatching { importFolder(Uri.parse(raw)) }.onFailure {
            _statusMessage.value = "The previously imported folder is no longer available"
        }
    }

    /**
     * Stop the running import.
     *
     * The pipeline rolls back the in-flight book on cancellation; books that
     * finished copying before the cancel are NOT written to the database
     * (upserts happen only after the whole batch), so a cancelled batch imports
     * nothing — their files may remain on disk as orphans, the same state a
     * crash mid-import leaves, which the next import's reconciliation tolerates.
     */
    fun cancelImport() {
        importJob?.cancel()
    }

    private fun startImport(
        pendingFactory: (ContentResolver) -> PendingBatch,
    ) {
        if (_importState.value is ImportState.Running) return
        val app = getApplication<Application>()
        importJob = viewModelScope.launch {
            try {
            _importState.value = ImportState.Running(0, 0)
            withContext(Dispatchers.IO) {
                val batch = runCatching { pendingFactory(app.contentResolver) }.getOrElse {
                    // Distinguishable from a genuine "imported 0" (review fix).
                    _importState.value = ImportState.Finished(
                        imported = 0, duplicates = 0, failed = 0,
                        error = it.message ?: "cannot read the picked location",
                    )
                    return@withContext
                }
                val pending = batch.sources
                if (pending.isEmpty()) {
                    _importState.value = ImportState.Finished(0, 0, batch.skipped)
                    _statusMessage.value = if (batch.skipped > 0) {
                        "No supported ebooks found"
                    } else {
                        batch.emptyCatalogKey
                    }
                    return@withContext
                }
                _importState.value = ImportState.Running(0, pending.size)

                try {
                    importReconciliation.await()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _importState.value = ImportState.Finished(
                        imported = 0,
                        duplicates = 0,
                        failed = batch.skipped,
                        error = "cannot reconcile book files: ${e.message ?: "unknown error"}",
                    )
                    return@withContext
                }
                val dao = db.bookDao()
                val booksDir = File(app.filesDir, "books")
                val coverStore = CoverStore(app)
                // 导入比对（Reeden「导入书籍策略」）：同名判断用用户的自定义忽略规则，
                // 书名相同的已有书一次性载入内存索引（导入期间书库不会并发变化）。
                val strategy = prefs.importStrategy
                val customRules = TitleMatcher.parseCustomRules(prefs.importIgnoreRules)
                val existingByTitle: (suspend (String, String) -> com.koodoreader.core.importer.BookRecord?)? =
                    if (strategy == ImportStrategy.CONTENT_DEDUPE) {
                        null
                    } else {
                        val entities = dao.observeAll().first()
                        val index = HashMap<String, com.koodoreader.core.importer.BookRecord>()
                        for (entity in entities) {
                            val normalized = TitleMatcher.normalize(
                                entity.name.orEmpty(),
                                customRules,
                            )
                            if (normalized.isEmpty()) continue
                            index.putIfAbsent(
                                normalized + "|" + entity.format.orEmpty().uppercase(),
                                entity.toRecord(),
                            )
                        }
                        { title, format -> index[title + "|" + format.uppercase()] }
                    }
                val existingWordCount: (suspend (com.koodoreader.core.importer.BookRecord) -> Long?)? =
                    if (strategy == ImportStrategy.TITLE_OVERWRITE) {
                        { record -> dao.getByKey(record.key)?.totalChars?.toLong() }
                    } else {
                        null
                    }
                // Hoisted above the progress lambda so it can read the name the
                // started-hook recorded for the file now being processed.
                var currentName: String? = null
                val progressHook: (Int, Int) -> Unit = { done, total ->
                    _importState.value = ImportState.Running(done, total, currentName)
                }
                val startedHook: (String) -> Unit = { name ->
                    currentName = name
                    _importState.value = ImportState.Running(
                        (_importState.value as? ImportState.Running)?.done ?: 0,
                        pending.size,
                        name,
                    )
                }
                val result = ImportPipeline(
                    extraCoverExtractors = mapOf(
                        // PDF page-1 render needs the framework PdfRenderer —
                        // not available to the pure-JVM importer module.
                        "pdf" to { file -> com.koodoreader.reader.PdfCoverExtractor.extract(file) },
                    ),
                    privateFileEncryptor = { plainFile, encDest ->
                        encryptReplacementForPipeline(plainFile, encDest)
                    },
                ).process(
                    pending = pending,
                    booksOut = booksDir,
                    onProgress = progressHook,
                    onBookStarted = startedHook,
                    existingRecord = { md5 -> dao.getByMd5(md5).firstOrNull()?.toRecord() },
                    strategy = strategy,
                    normalizeTitle = { TitleMatcher.normalize(it, customRules) },
                    existingByTitle = existingByTitle,
                    existingWordCount = existingWordCount,
                )

                // Cover images -> desktop-parity cover/ directory.
                val coverFailureNames = ArrayList<String>()
                for ((key, cover) in result.covers) {
                    val ok = runCatching { coverStore.save(key, cover) }.isSuccess
                    if (!ok) {
                        coverFailureNames.add(
                            result.records.firstOrNull { it.key == key }?.name ?: key
                        )
                    }
                }

                // Chunked upserts keep per-statement memory bounded.
                val autoPrivate = prefs.autoPrivateImport
                val autoPrivateFailures = ArrayList<String>()
                var upserted = 0
                result.records.chunked(BATCH_SIZE).forEach { chunk ->
                    val rows = chunk.map { record ->
                        // The measurements the pipeline took travel with the
                        // record; the row's own columns (md5, publisher,
                        // size, …) stay exactly as the desktop writes them.
                        record.toEntity(isPrivate = autoPrivate).copy(
                            totalChars = result.stats[record.key]?.totalChars,
                            totalChapters = result.stats[record.key]?.totalChapters,
                            createdAt = result.createdAt[record.key],
                        )
                    }
                    dao.upsertAll(rows)
                    if (autoPrivate) {
                        // Auto-private import: flag isPrivate first so the row is hidden,
                        // then encrypt the stored plaintext file to `.enc` and update path.
                        for (row in rows) {
                            val plain = row.path?.let(::File)?.takeIf {
                                it.isFile && !it.name.endsWith(BookCipher.SUFFIX, ignoreCase = true)
                            }
                            val encFile = if (plain != null) {
                                try {
                                    BookCipher.encryptFile(plain).getOrNull()
                                } catch (e: Exception) {
                                    null
                                }
                            } else {
                                null
                            }
                            if (encFile != null) {
                                dao.upsert(row.copy(isPrivate = true, path = encFile.absolutePath))
                            } else {
                                dao.upsert(row.copy(isPrivate = true))
                                autoPrivateFailures.add(row.name ?: row.key)
                            }
                        }
                    }
                    upserted += chunk.size
                }

                // 同名覆盖导入：行沿用旧 key（进度/笔记/书架归属不丢），
                // 只更新文件相关字段与测量值。
                for (over in result.overwritten) {
                    val entity = dao.getByKey(over.existing.key) ?: continue
                    val updatedPath = over.record.path?.let { File(it).absolutePath } ?: entity.path
                    dao.upsert(
                        entity.copy(
                            name = over.record.name,
                            author = over.record.author,
                            description = over.record.description,
                            publisher = over.record.publisher,
                            md5 = over.record.md5,
                            size = over.record.size,
                            page = over.record.page,
                            path = updatedPath,
                            isPrivate = entity.isPrivate ||
                                updatedPath.orEmpty().endsWith(BookCipher.SUFFIX),
                            totalChars = over.stats.totalChars.takeIf { over.stats.isKnown }
                                ?: entity.totalChars,
                            totalChapters = over.stats.totalChapters.takeIf { over.stats.isKnown }
                                ?: entity.totalChapters,
                        ),
                    )
                }

                if (autoPrivateFailures.isNotEmpty()) {
                    _statusMessage.value = buildString {
                        append("Imported as private, but file encryption failed for ")
                        append(autoPrivateFailures.size).append(" book(s): ")
                        append(autoPrivateFailures.take(3).joinToString(", "))
                    }
                }

                // Failures reach the UI instead of being reduced to a count:
                // the pipeline already knows which file and why.
                val failures = result.failures.map {
                    ImportFailure(it.name, it.reason, it.error)
                } + coverFailureNames.map {
                    ImportFailure(it, "cover image could not be written")
                }

                _importState.value = ImportState.Finished(
                    imported = upserted,
                    duplicates = result.duplicates,
                    failed = failures.size + result.unsupported + batch.skipped,
                    failures = failures,
                    overwritten = result.overwritten.size,
                    skipped = result.skipped,
                )
            }
            } finally {
                // A cancel leaves the state Running (the coroutine died before
                // the Finished write); reset so the shelf is usable again and
                // the progress row disappears.
                if (_importState.value is ImportState.Running) {
                    _importState.value = ImportState.Idle
                }
                importJob = null
            }
        }
    }

    private fun persistReadPermission(resolver: ContentResolver, uri: Uri) {
        // Re-imports must survive process restarts (WebView-track parity).
        runCatching {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun displayName(resolver: ContentResolver, uri: Uri): String? =
        runCatching {
            resolver.query(uri, null, null, null, null)?.use { c ->
                if (!c.moveToFirst()) return@use null
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) c.getString(idx) else null
            }
        }.getOrNull()

    private fun BookRecord.toEntity(isPrivate: Boolean = false): BookEntity = BookEntity(
        key = key,
        name = name,
        author = author,
        description = description,
        md5 = md5,
        cover = cover,
        format = format,
        publisher = publisher,
        size = size,
        page = page,
        path = path,
        charset = charset,
        isPrivate = isPrivate,
    )

    /**
     * Callback for [ImportPipeline]'s TITLE_OVERWRITE on `.enc` targets: encrypt a
     * staging copy via [BookCipher] (which writes `<stage>.enc` and deletes its input)
     * and place the ciphertext at [encDest]. Never touches `plainFile` and never
     * writes plaintext into the destination.
     */
    private suspend fun encryptReplacementForPipeline(plainFile: File, encDest: File): Boolean =
        withContext(Dispatchers.IO) {
            if (!plainFile.isFile) return@withContext false
            val parent = plainFile.parentFile ?: return@withContext false
            val stagePlain = File(parent, ".stage-${UUID.randomUUID()}-${plainFile.name}")
            val stageEnc = File(parent, BookCipher.encryptedName(stagePlain.name))
            val stageTmpEnc = File(parent, "${stagePlain.name}.tmp.enc")
            try {
                plainFile.copyTo(stagePlain, overwrite = true)
                val encFile = BookCipher.encryptFile(stagePlain).getOrNull()
                    ?: return@withContext false
                ReaderFiles.moveReplacing(encFile, encDest) &&
                    encDest.isFile && BookCipher.isEncrypted(encDest)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            } finally {
                runCatching { if (stagePlain.exists()) stagePlain.delete() }
                runCatching { if (stageTmpEnc.exists()) stageTmpEnc.delete() }
                runCatching { if (stageEnc.exists()) stageEnc.delete() }
            }
        }

    private fun BookEntity.toRecord(): BookRecord = BookRecord(
        key = key,
        name = name,
        author = author,
        description = description,
        md5 = checkNotNull(md5) { "MD5 query returned a row without MD5" },
        cover = cover,
        format = format,
        publisher = publisher,
        size = size,
        page = page,
        path = path,
        charset = charset,
    )

    private companion object {
        const val BATCH_SIZE = 50
    }
}
