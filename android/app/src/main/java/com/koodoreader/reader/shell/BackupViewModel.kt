package com.koodoreader.reader.shell

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.koodoreader.core.data.KoodoDatabase
import com.koodoreader.core.data.KoodoDatabaseProvider
import com.koodoreader.core.dbio.DataExport
import com.koodoreader.core.dbio.DataImport
import com.koodoreader.core.sync.ProgressChoice
import com.koodoreader.core.sync.ProgressConflict
import com.koodoreader.core.sync.ProgressMergePlan
import com.koodoreader.core.sync.SyncCoordinator
import com.koodoreader.core.sync.SyncMerge
import com.koodoreader.core.sync.SyncObfuscation
import com.koodoreader.core.sync.SyncSnapshot
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** UI state for the backup/restore screen (single message channel, P1 shell). */
sealed interface BackupUiState {
    data object Idle : BackupUiState
    data class Running(val label: String) : BackupUiState
    /**
     * @param report what the pull actually changed, when the message is a
     *   sync summary. The UI renders it through the catalogs; the ViewModel
     *   must not bake user-visible wording into a string (the app ships 41
     *   locales and every visible string goes through `t()`).
     */
    data class Finished(
        val message: String,
        val report: SyncSnapshotBuilder.ApplyReport? = null,
    ) : BackupUiState
    data class Errored(val message: String) : BackupUiState

    /**
     * A pull downloaded successfully but some books would move backwards, and
     * only the reader can decide. The snapshot is held in the ViewModel until
     * [BackupViewModel.resolveConflicts] or [BackupViewModel.cancelSyncPull].
     */
    data class Conflicts(
        val conflicts: List<ProgressConflict>,
        /** bookKey → display title, for the dialog. */
        val titles: Map<String, String>,
    ) : BackupUiState

    /**
     * 数据变少被检出（P1-6）：同步已自动暂停，提示用户从更完整的来源
     * （上次备份 / 远端快照）恢复。[missing] 各表差值、[reference] 参照侧
     * 记录数，供 UI 展示"那边还有什么"。
     */
    data class DataLossDetected(
        val missing: DataLossGuard.RecordCounts,
        val reference: DataLossGuard.RecordCounts,
        val richerSource: DataLossGuard.Source,
    ) : BackupUiState
}

class BackupViewModel(app: Application) : AndroidViewModel(app) {

    private val db = KoodoDatabaseProvider.get(app)
    private val coverDir = File(app.filesDir, "cover")
    private val booksDir = File(app.filesDir, "books")
    private val fontsDir = File(app.filesDir, "fonts")
    private val backupDir = File(app.cacheDir, "backup")
    private val exportDir = File(app.cacheDir, "data-export")
    private val syncPrefs = SyncPrefs(app)
    private val progressPrefs = ReaderProgressPrefs(app)

    /** 上传闸门用的网络探针（手动 Push 与自动同步共用）。 */
    private val networkProbe = SyncGate.defaultProbe(app)

    /** 自动同步策略层：进程级单例，书架/阅读器/备份页共用（见 SyncAutoHolder）。 */
    val syncAuto: SyncAutoController = SyncAutoHolder.get(app)

    private val _state = MutableStateFlow<BackupUiState>(BackupUiState.Idle)
    val state: StateFlow<BackupUiState> = _state

    /** A pull waiting on the reader's conflict decisions. */
    private data class PendingPull(
        val snapshot: SyncSnapshot,
        val plan: ProgressMergePlan,
    )

    private var pendingPull: PendingPull? = null

    /**
     * The fallback wording for a pull that changed nothing.
     *
     * A pull that DID change something is rendered by the screen from the
     * structured [SyncSnapshotBuilder.ApplyReport], so the wording lives in
     * the locale catalogs and not here.
     */
    private fun summarize(report: SyncSnapshotBuilder.ApplyReport): String =
        if (report.progressApplied == 0 && report.notesAdded == 0 && report.bookmarksAdded == 0) {
            "sync_no_changes"
        } else {
            "sync_applied"
        }

    /** Push a JSON sync snapshot to the configured [SyncPrefs] target. */
    fun syncPush() {
        if (_state.value is BackupUiState.Running || _state.value is BackupUiState.Conflicts) return
        if (syncPrefs.syncPausedByDataLoss) {
            // P1-6：数据变少检出后禁止上传——坏状态不许上云。
            _state.value = BackupUiState.DataLossDetected(
                missing = DataLossGuard.RecordCounts(0, 0, 0, 0),
                reference = syncPrefs.lastHealthyCounts
                    ?: DataLossGuard.RecordCounts(0, 0, 0, 0),
                richerSource = DataLossGuard.Source.LAST_BACKUP,
            )
            return
        }
        viewModelScope.launch {
            _state.value = BackupUiState.Running("Uploading sync snapshot…")
            val report = runCatching {
                withContext(Dispatchers.IO) {
                    val settings = syncPrefs.settings
                    if (settings.wifiOnly && !SyncGate.canUpload(settings, networkProbe.current())) {
                        error("Sync is restricted to Wi-Fi")
                    }
                    val target = SyncTransportFactory.target(syncPrefs)
                        ?: error("Sync target is not configured")
                    val featureState = ReaderFeaturePrefs(getApplication()).load()
                    val snapshot = SyncSnapshotBuilder.build(
                        db,
                        progressPrefs,
                        ReaderFeatureCodec.toMap(featureState),
                        trashedKeys = LibraryPrefs(getApplication()).trashed(),
                        tombstoneStore = SyncTombstoneStore.get(getApplication()),
                    )
                    var bytes = SyncSnapshotBuilder.encode(snapshot)
                    if (settings.encryptBeforeUpload) {
                        bytes = SyncObfuscation.encode(bytes, syncPrefs.secret)
                    }
                    SyncCoordinator.export(target, bytes)
                    // 推送成功 = 本机是已知最新状态，更新健康基线。
                    syncPrefs.lastHealthyCounts = DataLossGuard.RecordCounts.of(snapshot)
                }
            }
            _state.value = report.fold(
                onSuccess = { BackupUiState.Finished("Sync snapshot uploaded") },
                onFailure = { BackupUiState.Errored(it.message ?: "sync push failed") },
            )
        }
    }

    /** Pull a remote snapshot and merge notes/bookmarks/progress. */
    fun syncPull() {
        if (_state.value !is BackupUiState.Idle && _state.value !is BackupUiState.Finished &&
            _state.value !is BackupUiState.Errored
        ) {
            return
        }
        viewModelScope.launch {
            _state.value = BackupUiState.Running("Downloading sync snapshot…")
            val report = runCatching {
                withContext(Dispatchers.IO) {
                    val target = SyncTransportFactory.target(syncPrefs)
                        ?: error("Sync target is not configured")
                    val bytes = SyncCoordinator.import(target)
                        ?: error("Remote snapshot missing")
                    // 混淆快照带 magic header；旧明文快照照常解码（向后兼容）。
                    val payload = if (SyncObfuscation.isObfuscated(bytes.toString(Charsets.UTF_8))) {
                        SyncObfuscation.decode(bytes, syncPrefs.secret)
                    } else {
                        bytes
                    }
                    val snapshot = SyncSnapshotBuilder.decode(payload)
                    val remoteCounts = DataLossGuard.RecordCounts.of(snapshot)
                    val currentCounts = DataLossGuard.RecordCounts(
                        books = db.bookDao().count().toInt(),
                        notes = db.noteDao().observeAll().first().size,
                        bookmarks = db.bookmarkDao().observeAll().first().size,
                        progress = SyncSnapshotBuilder.progressRows(db, progressPrefs).size,
                    )
                    // P1-6 数据变少检测：以「上次健康基线」为参照，本机任一表
                    // 比基线少 → 先停同步（坏状态不上云），再引导从最完整
                    // 来源恢复；远端快照明显更完整时也提示（此时不覆盖本地，
                    // 让用户走备份导入或冲突弹窗，绝不静默合并）。
                    val verdict = DataLossGuard.judge(
                        current = currentCounts,
                        reference = syncPrefs.lastHealthyCounts,
                        source = DataLossGuard.Source.LAST_BACKUP,
                    )
                    if (verdict is DataLossGuard.Verdict.Shrunk) {
                        syncPrefs.syncPausedByDataLoss = true
                        return@withContext BackupUiState.DataLossDetected(
                            missing = verdict.missing,
                            reference = verdict.reference,
                            richerSource = verdict.richerSource,
                        )
                    }
                    val plan = SyncMerge.planProgress(
                        local = SyncSnapshotBuilder.progressRows(db, progressPrefs),
                        remote = snapshot.progress,
                    )
                    if (plan.isClean) {
                        SyncSnapshotBuilder.apply(
                            db, snapshot, progressPrefs, plan.applyRemote,
                            tombstoneStore = SyncTombstoneStore.get(getApplication()),
                        )
                            .let {
                                // 合并是只增不减的（apply 语义），更新健康基线。
                                syncPrefs.lastHealthyCounts = currentCounts
                                BackupUiState.Finished(summarize(it), it)
                            }
                    } else {
                        pendingPull = PendingPull(snapshot, plan)
                        BackupUiState.Conflicts(
                            conflicts = plan.conflicts,
                            titles = snapshot.books
                                .mapNotNull { b -> b.name?.takeIf { it.isNotBlank() }?.let { b.bookKey to it } }
                                .toMap(),
                        )
                    }
                }
            }
            _state.value = report.fold(
                onSuccess = { it },
                onFailure = { BackupUiState.Errored(it.message ?: "sync pull failed") },
            )
        }
    }

    /**
     * Applies the pull that [syncPull] parked because of conflicts.
     *
     * @param choices bookKey → keep-local / take-remote. A book missing from the
     *   map falls back to "whichever side is further into the book", so the
     *   default can never discard progress.
     */
    fun resolveConflicts(choices: Map<String, ProgressChoice>) {
        val pending = pendingPull ?: return
        pendingPull = null
        viewModelScope.launch {
            _state.value = BackupUiState.Running("Applying sync snapshot…")
            val report = runCatching {
                withContext(Dispatchers.IO) {
                    val rows = SyncMerge.resolvedRows(pending.plan, choices)
                    SyncSnapshotBuilder.apply(db, pending.snapshot, progressPrefs, rows)
                }
            }
            _state.value = report.fold(
                onSuccess = { BackupUiState.Finished(summarize(it), it) },
                onFailure = { BackupUiState.Errored(it.message ?: "sync apply failed") },
            )
        }
    }

    /** Drops the parked pull — the device keeps its own reading positions. */
    fun cancelSyncPull() {
        pendingPull = null
        if (_state.value is BackupUiState.Conflicts) _state.value = BackupUiState.Idle
    }

    fun syncPrefs(): SyncPrefs = syncPrefs

    /**
     * P1-6：数据变少检出后的手动恢复入口。用户从备份导入（[importBackup]
     * 成功也会清标记）或确认当前状态后调用——清掉暂停标记并刷新健康基线。
     */
    fun resumeSyncAfterDataLoss() {
        syncPrefs.syncPausedByDataLoss = false
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                syncPrefs.lastHealthyCounts = DataLossGuard.RecordCounts(
                    books = db.bookDao().count().toInt(),
                    notes = db.noteDao().observeAll().first().size,
                    bookmarks = db.bookmarkDao().observeAll().first().size,
                    progress = SyncSnapshotBuilder.progressRows(db, progressPrefs).size,
                )
            }
            if (_state.value is BackupUiState.DataLossDetected) _state.value = BackupUiState.Idle
        }
    }

    /** Import desktop → native from a SAF-picked zip (or unpacked tree uri). */
    fun importBackup(uri: Uri) {
        if (_state.value is BackupUiState.Running) return
        viewModelScope.launch {
            _state.value = BackupUiState.Running("Reading backup bundle…")
            val workDir = File(getApplication<Application>().cacheDir, "import-backup")
            val local = runCatching {
                withContext(Dispatchers.IO) {
                    workDir.deleteRecursively()
                    workDir.mkdirs()
                    val src = File(workDir, "bundle.zip")
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use { input ->
                        src.outputStream().use { input.copyTo(it) }
                    } ?: run {
                        workDir.deleteRecursively()
                        throw IllegalStateException("cannot open $uri")
                    }
                    src
                }
            }
            if (local.isFailure) {
                _state.value = BackupUiState.Errored(local.exceptionOrNull()?.message ?: "open failed")
                return@launch
            }
            val file = local.getOrThrow()
            val preferenceWarnings = mutableListOf<String>()
            val report = runCatching {
                DesktopBridge.importBackup(
                    source = file,
                    db = db,
                    booksDir = booksDir,
                    coverDir = coverDir,
                    fontsDir = fontsDir,
                    onConfigJson = { json ->
                        if (json != null) {
                            val prefs = ReaderFeaturePrefs(getApplication<Application>())
                            val restored = DesktopPrefsBridge.applyDesktopConfigWithWarnings(json, prefs.load())
                            prefs.save(restored.state)
                            preferenceWarnings += restored.warnings
                        }
                    },
                    onAndroidPrefsJson = { json ->
                        val featurePrefs = ReaderFeaturePrefs(getApplication<Application>())
                        val gesturePrefs = ReaderGesturePrefs(getApplication<Application>())
                        val restored = DesktopPrefsBridge.restoreAndroidPrefs(
                            json,
                            featurePrefs.load(),
                            gesturePrefs.load(),
                        )
                        if (restored.accepted) {
                            featurePrefs.save(restored.feature)
                            gesturePrefs.save(restored.gestures)
                        }
                        preferenceWarnings += restored.warnings
                    },
                )
            }
            withContext(Dispatchers.IO) { file.parentFile?.deleteRecursively() }
            if (report.isFailure) {
                _state.value = BackupUiState.Errored(report.exceptionOrNull()?.message ?: "import failed")
                return@launch
            }
            val imported = report.getOrThrow()
            // 备份导入成功 = 数据已从更完整来源恢复（P1-6）：清暂停标记，
            // 以导入后的状态为新的健康基线。
            syncPrefs.syncPausedByDataLoss = false
            _state.value = BackupUiState.Finished(
                formatImportReport(imported, preferenceWarnings),
            )
        }
    }

    /** Native → desktop: writes a desktop-readable zip under cache/backup. */
    fun exportBackup() {
        if (_state.value is BackupUiState.Running) return
        viewModelScope.launch {
            _state.value = BackupUiState.Running("Building desktop backup…")
            val report = runCatching {
                val featureState = ReaderFeaturePrefs(getApplication<Application>()).load()
                val gestureConfig = ReaderGesturePrefs(getApplication<Application>()).load()
                DesktopBridge.exportBackup(
                    outDir = backupDir,
                    db = db,
                    coverDir = coverDir,
                    booksDir = booksDir, // P7: bundle books/ entries under <filesDir>/books
                    timestamp = System.currentTimeMillis(),
                    configJson = DesktopPrefsBridge.exportConfigJson(featureState),
                    androidPrefsJson = DesktopPrefsBridge.exportAndroidPrefsJson(
                        feature = ReaderFeatureCodec.toMap(featureState),
                        gestures = ReaderGestureCodec.toMap(gestureConfig),
                    ),
                )
            }
            if (report.isFailure) {
                _state.value = BackupUiState.Errored(report.exceptionOrNull()?.message ?: "export failed")
            } else {
                val r = report.getOrThrow()
                // 导出成功 = 产生了一份可恢复的完整备份（P1-6）：把导出时刻
                // 的记录数写为健康基线（r.tables 有 books/notes/bookmarks/
                // plugins/words；进度不在备份表里，用当前行数）。
                withContext(Dispatchers.IO) {
                    syncPrefs.lastHealthyCounts = DataLossGuard.RecordCounts(
                        books = r.tables["books"] ?: 0,
                        notes = r.tables["notes"] ?: 0,
                        bookmarks = r.tables["bookmarks"] ?: 0,
                        progress = SyncSnapshotBuilder.progressRows(db, progressPrefs).size,
                    )
                }
                _state.value = BackupUiState.Finished(
                    buildString {
                        append("Wrote ").append(r.file.name)
                            .append(" (").append(r.file.absolutePath).append(")\n")
                        r.tables.entries.forEach { (t, n) -> append(t).append(": ").append(n).append("  ") }
                        append("\ncovers: ").append(r.covers)
                        append("  books: ").append(r.books)
                    },
                )
            }
        }
    }

    // ----------------------------------------------- per-data export/import

    /**
     * Native → desktop CSV/JSON for notes/highlights/dictionary history.
     * Mirrors the desktop `export.ts` per-book zip layout when the data
     * spans more than one book; single-book output is one bare file.
     */
    fun exportData(type: BackupDataExportType, format: BackupDataExportFormat) {
        if (_state.value is BackupUiState.Running) return
        viewModelScope.launch {
            _state.value = BackupUiState.Running("Exporting ${type.wire}…")
            val report = runCatching {
                withContext(Dispatchers.IO) {
                    val now = System.currentTimeMillis()
                    when (type) {
                        BackupDataExportType.NOTES,
                        BackupDataExportType.HIGHLIGHTS -> {
                            val all = db.noteDao().observeAll().first()
                            val books = db.bookDao().observeAll().first().associate { it.key to it }
                            val wantType = if (type == BackupDataExportType.NOTES) "note" else "highlight"
                            val rows = all.filter { !it.notes.isNullOrEmpty() == (type == BackupDataExportType.NOTES) }
                                .map { n -> DesktopBridge.noteRowForExport(n, books) }
                            require(rows.isNotEmpty()) { "No ${type.wire} to export" }
                            DataExport.writeExport(
                                outDir = exportDir,
                                records = rows,
                                format = format.toCore(),
                                type = if (type == BackupDataExportType.NOTES) "Note" else "Highlight",
                                now = now,
                            )
                        }
                        BackupDataExportType.DICTIONARY -> {
                            val words = db.wordDao().observeAll().first()
                            val books = db.bookDao().observeAll().first().associate { it.key to it }
                            val rows = words.map { w -> DesktopBridge.wordRowForExport(w, books) }
                            require(rows.isNotEmpty()) { "No dictionary history to export" }
                            val name = "KoodoReader-Dictionary-History-${DataExport.fileTimestamp(now)}.${format.toCore().extension}"
                            val out = File(exportDir, name)
                            exportDir.mkdirs()
                            out.writeText(
                                DataExport.encodeWords(rows, format.toCore()),
                                Charsets.UTF_8,
                            )
                            out
                        }
                    }
                }
            }
            if (report.isFailure) {
                _state.value = BackupUiState.Errored(report.exceptionOrNull()?.message ?: "export failed")
            } else {
                _state.value = BackupUiState.Finished(
                    "Wrote ${report.getOrThrow().absolutePath}",
                )
            }
        }
    }

    /** Native ← desktop CSV/JSON: same flow as desktop `importNotesData`. */
    fun importData(uri: Uri) {
        if (_state.value is BackupUiState.Running) return
        viewModelScope.launch {
            _state.value = BackupUiState.Running("Reading data file…")
            val workDir = File(getApplication<Application>().cacheDir, "import-data")
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    workDir.deleteRecursively()
                    workDir.mkdirs()
                    // 保留原始文件名：扩展名决定解析器（.csv/.json/.txt → Kindle 剪贴）。
                    val originalName = runCatching {
                        getApplication<Application>().contentResolver
                            .query(uri, null, null, null, null)?.use { cursor ->
                                val idx = cursor.getColumnIndex(
                                    android.provider.OpenableColumns.DISPLAY_NAME,
                                )
                                if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
                            }
                    }.getOrNull()?.let { File(it).name }?.takeIf { it.isNotBlank() } ?: "data.csv"
                    val src = File(workDir, originalName)
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use { input ->
                        src.outputStream().use { input.copyTo(it) }
                    } ?: run {
                        workDir.deleteRecursively()
                        throw IllegalStateException("cannot open $uri")
                    }
                    val content = src.readText(Charsets.UTF_8)
                    val decoded = DataImport.decodeFile(src.name, content)
                    require(decoded.isNotEmpty()) { "Invalid data" }
                    val books = db.bookDao().observeAll().first()
                    val bookIndex = DesktopBridge.buildBookIndex(books)
                    val (resolved, missing) = DataImport.resolveBooks(decoded, bookIndex)
                    // Kindle 剪贴常含库里没有的书：跳过它们继续导入，而不是整体中止。
                    val matched = resolved.filter {
                        it.raw["bookKey"].orEmpty() in bookIndex.byKey
                    }
                    if (matched.isEmpty()) {
                        workDir.deleteRecursively()
                        throw IllegalStateException(
                            "Book(s) missing: ${missing.joinToString(", ")}",
                        )
                    }
                    val existing = db.noteDao().observeAll().first().map { it.key }.toHashSet() +
                        db.wordDao().observeAll().first().map { it.key }.toHashSet()
                    val (fresh, skipped) = DataImport.dedupe(matched, existing)
                    DesktopBridge.applyImport(fresh, db)
                    Triple(fresh.size, skipped, missing.size)
                }
            }
            withContext(Dispatchers.IO) { workDir.deleteRecursively() }
            if (result.isFailure) {
                _state.value = BackupUiState.Errored(result.exceptionOrNull()?.message ?: "import failed")
                return@launch
            }
            val (imported, skipped, unmatched) = result.getOrThrow()
            _state.value = BackupUiState.Finished(
                buildString {
                    append("Imported ").append(imported).append(" records")
                    append(", skipped ").append(skipped).append(" existing records")
                    if (unmatched > 0) append(", ").append(unmatched).append(" unmatched books")
                },
            )
        }
    }

    companion object {
        fun formatImportReport(
            r: ImportReport,
            preferenceWarnings: List<String> = emptyList(),
        ): String = buildString {
            r.tables.forEach { (t, tr) ->
                append(t).append("[").append(tr.source).append("] ")
                    .append(tr.imported).append("/").append(tr.rows)
                append("   ")
            }
            append("\ncovers: ").append(r.coversImported)
            append("  books: ").append(r.booksImported)
            val failures = r.failures + preferenceWarnings
            if (failures.isNotEmpty()) {
                append("\nwarnings:\n")
                failures.forEach { append(" - ").append(it).append('\n') }
            }
        }
    }
}

/** P7 data-export type — mirrors desktop `exportType` (`note|highlight|dictionaryHistory`). */
enum class BackupDataExportType(val wire: String) {
    NOTES("note"),
    HIGHLIGHTS("highlight"),
    DICTIONARY("dictionaryHistory");
}

/** Export format choices; desktop uses CSV/JSON/MD/TXT/HTML. */
enum class BackupDataExportFormat(val extension: String) {
    CSV("csv"), JSON("json"), MD("md"), TXT("txt"), HTML("html");

    fun toCore(): DataExport.Format = when (this) {
        CSV -> DataExport.Format.CSV
        JSON -> DataExport.Format.JSON
        MD -> DataExport.Format.MD
        TXT -> DataExport.Format.TXT
        HTML -> DataExport.Format.HTML
    }
}
