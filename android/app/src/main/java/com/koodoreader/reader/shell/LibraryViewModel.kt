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
import com.koodoreader.reader.FolderEnumerator
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Counts of user annotations attached to one book (notes/bookmarks/words). */
data class AnnotationCounts(val notes: Long, val bookmarks: Long, val words: Long)

/** Progress/result of a SAF import (folder or multi-file; P1 acceptance case). */
sealed interface ImportState {
    data object Idle : ImportState
    data class Running(val done: Int, val total: Int) : ImportState
    data class Finished(
        val imported: Int,
        val duplicates: Int,
        val failed: Int,
        /** Non-null when the import died before processing (setup/enumeration). */
        val error: String? = null,
    ) : ImportState
}

/** Candidates produced by a SAF picker plus files dropped before processing. */
private class PendingBatch(
    val sources: List<BookSource>,
    val skipped: Int,
    val emptyCatalogKey: String = "No supported ebooks found",
)

/** Shelf UI state — the native mirror of the desktop config JSONs. */
data class ShelfUiState(
    val sort: SortSpec = SortSpec.DEFAULT,
    val viewGrid: Boolean = true,
    val favorites: Set<String> = emptySet(),
    val trashed: Set<String> = emptySet(),
    val manualOrder: List<String> = emptyList(),
    val favoritesOnly: Boolean = false,
    val searchQuery: String = "",
    val shelves: Map<String, List<String>> = emptyMap(),
    val activeShelf: String? = null,
)

class LibraryViewModel(app: Application) : AndroidViewModel(app) {

    private val db: KoodoDatabase = KoodoDatabaseProvider.get(app)
    private val prefs = LibraryPrefs(app)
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
            sort = SortSpec(prefs.sortField, prefs.sortAscending),
            viewGrid = prefs.viewGrid,
            favorites = prefs.favorites(),
            trashed = prefs.trashed(),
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

    /** Books the shelf shows (trashed excluded, sorted, optional favorites filter). */
    val libraryBooks: StateFlow<List<BookEntity>> =
        combine(books, _shelf, recentMillis, progressFractions) { list, s, recent, progress ->
            val byKey = list.associateBy { it.key }
            val sortable = list.map {
                SortableBook(
                    it.key, it.name, it.author, it.format, it.size,
                    progressFraction = progress[it.key]?.toFloat(),
                )
            }
            val visible = LibraryLogic.visibleKeys(sortable, s.trashed)
            var keys = LibraryLogic.sortedKeys(
                visible,
                s.sort,
                s.manualOrder,
                recent,
            )
            if (s.favoritesOnly) keys = keys.filter { it in s.favorites }
            val shelfKeys = s.activeShelf?.let { s.shelves[it]?.toSet() }
            if (shelfKeys != null) keys = keys.filter { it in shelfKeys }
            val entities = keys.mapNotNull { byKey[it] }
            val matched = LibraryLogic.filterByQuery(
                entities.map {
                    SortableBook(
                        it.key, it.name, it.author, it.format, it.size,
                        progressFraction = progress[it.key]?.toFloat(),
                    )
                },
                s.searchQuery,
            ).map { it.key }.toSet()
            entities.filter { it.key in matched }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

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

    fun selectAllVisible() {
        _selection.value = _selection.value.selectAll(libraryBooks.value.map { it.key })
    }

    fun clearSelection() {
        _selection.value = _selection.value.clear()
    }

    /** Keys soft-deleted but still undoable until [commitDelete] / next delete. */
    private val pendingTrash = mutableSetOf<String>()

    fun deleteSelected() {
        pendingTrash += _selection.value.selected
        _selection.value.selected.toList().forEach(::moveToTrash)
        clearSelection()
    }

    /** Undo a pending delete: restore every pending key, then drop the batch. */
    fun undoDelete() {
        pendingTrash.toList().forEach(::restoreFromTrash)
        pendingTrash.clear()
    }

    /** Confirm a pending delete: the trash write is already on disk. */
    fun commitDelete() {
        pendingTrash.clear()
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

    fun setSortField(field: SortField) {
        val cur = _shelf.value.sort
        if (cur.field == field) {
            toggleSortDirection()
            return
        }
        // Each field starts in the order a reader expects:
        //  - ADDED / SIZE / LAST_READ: newest / largest / most recently read
        //    first (the desktop's default order);
        //  - NAME / AUTHOR / FORMAT: A→Z.
        // "ascending" means the ascending order of the FIELD's natural key,
        // so "recently read" ascending is oldest-read-first, which is the
        // reverse of the default.
        val descendingFirst = field == SortField.ADDED ||
            field == SortField.SIZE ||
            field == SortField.LAST_READ
        updateShelf { it.copy(sort = SortSpec(field, ascending = !descendingFirst)) }
    }

    fun toggleSortDirection() = updateShelf {
        it.copy(sort = it.sort.copy(ascending = !it.sort.ascending))
    }

    fun setViewGrid(grid: Boolean) = updateShelf { it.copy(viewGrid = grid) }

    fun setFavoritesOnly(only: Boolean) = updateShelf { it.copy(favoritesOnly = only) }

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

    /** 收藏/取消收藏；收藏同时把书从回收站恢复（桌面 parity）。 */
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

    fun moveToTrash(key: String) = updateShelf {
        val t = LibraryLogic.softDelete(listOf(key), it.trashed, it.favorites)
        prefs.setFavorites(t.favorites)
        prefs.setTrashed(t.trashed)
        it.copy(favorites = t.favorites, trashed = t.trashed)
    }

    fun restoreFromTrash(key: String) = updateShelf {
        val t = LibraryLogic.restore(listOf(key), it.trashed)
        prefs.setTrashed(t.trashed)
        it.copy(trashed = t.trashed)
    }

    /** 彻底删除：仅允许回收站内的书；连带书籍文件与封面文件。 */
    fun purge(keys: List<String>) {
        val targets = LibraryLogic.purgeTargets(keys, _shelf.value.trashed)
        if (targets.isEmpty()) return
        val app = getApplication<Application>()
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val booksDir = File(app.filesDir, "books")
                val coverStore = CoverStore(app)
                for (k in targets) {
                    db.bookDao().deleteByKey(k)
                    booksDir.listFiles()?.forEach { f ->
                        if (f.name.startsWith("$k.")) f.delete()
                    }
                    runCatching { coverStore.fileFor(k)?.delete() }
                    progressPrefs.clear(k)
                    recentBooks.remove(k)
                }
            }
            _recentMillis.value = recentBooks.recentMillis()
            updateShelf {
                val t = LibraryLogic.restore(targets, it.trashed)
                prefs.setTrashed(t.trashed)
                it.copy(trashed = t.trashed)
            }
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
            s.copy(manualOrder = order, sort = SortSpec(SortField.MANUAL, ascending = true))
        }
    }

    private fun updateShelf(block: (ShelfUiState) -> ShelfUiState) {
        val next = block(_shelf.value)
        _shelf.value = next
        prefs.sortField = next.sort.field
        prefs.sortAscending = next.sort.ascending
        prefs.viewGrid = next.viewGrid
    }


    fun book(bookKey: String): Flow<BookEntity?> =
        flow { emit(db.bookDao().getByKey(bookKey)) }.flowOn(Dispatchers.IO)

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
        startImport { resolver ->
            persistReadPermission(resolver, treeUri)
            var skipped = 0
            val sources = FolderEnumerator
                .enumerate(resolver, treeUri, BookRules.FOLDER_DEPTH, BookRules.MAX_FILES)
                .mapNotNull { file ->
                    if (!BookRules.isLibraryImportName(file.name)) {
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
                    if (!BookRules.isLibraryImportName(name)) {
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

    private fun startImport(
        pendingFactory: (ContentResolver) -> PendingBatch,
    ) {
        if (_importState.value is ImportState.Running) return
        val app = getApplication<Application>()
        viewModelScope.launch {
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
                val progressHook: (Int, Int) -> Unit = { done, total ->
                    _importState.value = ImportState.Running(done, total)
                }
                val result = ImportPipeline(
                    extraCoverExtractors = mapOf(
                        // PDF page-1 render needs the framework PdfRenderer —
                        // not available to the pure-JVM importer module.
                        "pdf" to { file -> com.koodoreader.reader.PdfCoverExtractor.extract(file) },
                    ),
                ).process(
                    pending = pending,
                    booksOut = booksDir,
                    onProgress = progressHook,
                    existingRecord = { md5 -> dao.getByMd5(md5).firstOrNull()?.toRecord() },
                )

                // Cover images -> desktop-parity cover/ directory.
                var coverFailures = 0
                for ((key, cover) in result.covers) {
                    val ok = runCatching { coverStore.save(key, cover) }.isSuccess
                    if (!ok) coverFailures++
                }

                // Chunked upserts keep per-statement memory bounded.
                var upserted = 0
                result.records.chunked(BATCH_SIZE).forEach { chunk ->
                    dao.upsertAll(chunk.map { it.toEntity() })
                    upserted += chunk.size
                }

                _importState.value = ImportState.Finished(
                    imported = upserted,
                    duplicates = result.duplicates,
                    failed = result.failures.size + result.unsupported + coverFailures + batch.skipped,
                )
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

    private fun BookRecord.toEntity(): BookEntity = BookEntity(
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
    )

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
