package com.koodoreader.reader.shell

import com.koodoreader.core.data.KoodoDatabase
import com.koodoreader.core.data.dao.BookDao
import com.koodoreader.core.data.dao.BookmarkDao
import com.koodoreader.core.data.dao.NoteDao
import com.koodoreader.core.data.entity.BookmarkEntity
import com.koodoreader.core.data.entity.NoteEntity
import com.koodoreader.core.sync.AnnotationSnapshot
import com.koodoreader.core.sync.BookSnapshot
import com.koodoreader.core.sync.BookmarkSnapshot
import com.koodoreader.core.sync.ProgressSnapshot
import com.koodoreader.core.sync.ReadingSessionSnapshot
import com.koodoreader.core.sync.SyncMerge
import com.koodoreader.core.sync.SyncSnapshot
import com.koodoreader.core.sync.SyncVersionException
import com.koodoreader.engine.annotate.JsonValue
import com.koodoreader.engine.annotate.asString
import com.koodoreader.engine.annotate.parseJson
import com.koodoreader.engine.annotate.toJsonString
import kotlinx.coroutines.flow.first

/** Room → [SyncSnapshot] for [com.koodoreader.core.sync.SyncCoordinator] transports. */
object SyncSnapshotBuilder {

    /** What a pull actually changed on this device. */
    data class ApplyReport(
        val progressApplied: Int = 0,
        val notesAdded: Int = 0,
        val notesKept: Int = 0,
        val bookmarksAdded: Int = 0,
        val bookmarksKept: Int = 0,
        val notesUpdated: Int = 0,
        val bookmarksUpdated: Int = 0,
        val notesDeleted: Int = 0,
        val bookmarksDeleted: Int = 0,
        val orphansSkipped: Int = 0,
        val statisticsAdded: Int = 0,
    )

    internal data class SnapshotMergeResult(
        val snapshot: SyncSnapshot,
        val noteTombstones: Map<String, Long>,
        val bookmarkTombstones: Map<String, Long>,
    )

    internal data class AnnotationCollectionResult(
        val rows: Map<String, AnnotationSnapshot>,
        val tombstones: Map<String, Long>,
        val deletedLocalKeys: Set<String>,
    )

    internal data class BookmarkCollectionResult(
        val rows: Map<String, BookmarkSnapshot>,
        val tombstones: Map<String, Long>,
        val deletedLocalKeys: Set<String>,
    )

    /** Progress write seam so applyCore is testable on a plain JVM. */
    internal interface ProgressWriteSink {
        fun save(bookKey: String, cfi: String, fraction: Double, updatedAt: Long)
        fun saveFractionOnly(bookKey: String, fraction: Double, updatedAt: Long)
        fun resetPositionOnly(bookKey: String, preserveTimestamp: Long)
    }

    /** Progress read seam for pure progress row building. */
    internal interface ProgressRowReader {
        fun cfiOf(bookKey: String): String?
        fun fractionOf(bookKey: String): Double
        fun updatedAtOf(bookKey: String): Long?
        fun hasFraction(bookKey: String): Boolean
        fun resetAtOf(bookKey: String): Long?
    }

    private fun progressSinkOf(p: ReaderProgressPrefs): ProgressWriteSink = object : ProgressWriteSink {
        override fun save(bookKey: String, cfi: String, fraction: Double, updatedAt: Long) {
            p.save(bookKey, cfi, fraction, updatedAt)
        }

        override fun saveFractionOnly(bookKey: String, fraction: Double, updatedAt: Long) {
            p.saveFractionOnly(bookKey, fraction, updatedAt)
        }

        override fun resetPositionOnly(bookKey: String, preserveTimestamp: Long) {
            p.resetPositionOnly(bookKey, preserveTimestamp)
        }
    }

    private fun progressReaderOf(p: ReaderProgressPrefs): ProgressRowReader = object : ProgressRowReader {
        override fun cfiOf(bookKey: String): String? = p.cfiOf(bookKey)
        override fun fractionOf(bookKey: String): Double = p.fractionOf(bookKey)
        override fun updatedAtOf(bookKey: String): Long? = p.updatedAtOf(bookKey)
        override fun hasFraction(bookKey: String): Boolean = p.hasFraction(bookKey)
        override fun resetAtOf(bookKey: String): Long? = p.resetAtOf(bookKey)
    }

    suspend fun build(
        db: KoodoDatabase,
        progress: ReaderProgressPrefs,
        settings: Map<String, String>,
        trashedKeys: Set<String> = emptySet(),
        tombstoneStore: SyncTombstoneStore? = null,
        statsProvider: (suspend () -> List<ReadingSessionSnapshot>)? = null,
        now: Long = System.currentTimeMillis(),
    ): SyncSnapshot = buildCore(
        bookDao = db.bookDao(),
        noteDao = db.noteDao(),
        bookmarkDao = db.bookmarkDao(),
        progress = progressReaderOf(progress),
        settings = settings,
        trashedKeys = trashedKeys,
        tombstones = tombstoneStore,
        statsProvider = statsProvider,
        now = now,
    )

    internal suspend fun buildCore(
        bookDao: BookDao,
        noteDao: NoteDao,
        bookmarkDao: BookmarkDao,
        progress: ProgressRowReader,
        settings: Map<String, String>,
        trashedKeys: Set<String> = emptySet(),
        tombstones: SyncTombstoneBackend? = null,
        statsProvider: (suspend () -> List<ReadingSessionSnapshot>)? = null,
        now: Long = System.currentTimeMillis(),
    ): SyncSnapshot {
        val books = bookDao.observeAll().first().filter { it.key.isNotBlank() && it.key !in trashedKeys }
        val notes = noteDao.observeAll().first()
        val bookmarks = bookmarkDao.observeAll().first()

        val noteTombs = tombstones?.noteTombstones().orEmpty()
        val bmTombs = tombstones?.bookmarkTombstones().orEmpty()
        val noteClocks = if (tombstones != null) tombstones.observeLocalNoteClocks(notes, now) else emptyMap()
        val bmClocks = if (tombstones != null) tombstones.observeLocalBookmarkClocks(bookmarks, now) else emptyMap()

        return SyncSnapshot(
            books = books.map { BookSnapshot(it.key, it.name, it.author, it.md5, it.format) },
            progress = progressRowsFor(books.map { it.key }, progress, trashedKeys),
            annotations = notes.mapNotNull { n ->
                val at = noteClocks[n.key]
                val tombAt = noteTombs[n.key]
                if (tombAt != null && (at ?: 0L) <= tombAt) {
                    null
                } else {
                    noteToAnnotationSnapshot(n, at)
                }
            },
            bookmarks = bookmarks.mapNotNull { b ->
                val at = bmClocks[b.key]
                val tombAt = bmTombs[b.key]
                if (tombAt != null && (at ?: 0L) <= tombAt) {
                    null
                } else {
                    bookmarkToBookmarkSnapshot(b, at)
                }
            },
            settings = settings,
            statistics = statsProvider?.invoke().orEmpty(),
            deletedAnnotationKeys = noteTombs.keys.sorted(),
            deletedBookmarkKeys = bmTombs.keys.sorted(),
            deletedAnnotations = noteTombs.toSortedMap(),
            deletedBookmarks = bmTombs.toSortedMap(),
        )
    }

    /**
     * The device's reading positions, stamped with their last write time.
     *
     * Includes explicit fraction-only positions (paper books / manual fraction)
     * and position resets (cfi = null, fraction = 0.0) stamped at reset time so a
     * reset converges instead of being resurrected by an older remote position.
     */
    suspend fun progressRows(
        db: KoodoDatabase,
        progress: ReaderProgressPrefs,
        trashedKeys: Set<String> = emptySet(),
    ): List<ProgressSnapshot> =
        progressRowsFor(db.bookDao().observeAll().first().map { it.key }, progressReaderOf(progress), trashedKeys)

    internal fun progressRowsFor(
        bookKeys: List<String>,
        progress: ProgressRowReader,
        trashedKeys: Set<String> = emptySet(),
    ): List<ProgressSnapshot> =
        bookKeys.mapNotNull { key ->
            if (key.isBlank() || key in trashedKeys) return@mapNotNull null
            val cfi = progress.cfiOf(key)
            when {
                cfi != null -> ProgressSnapshot(
                    bookKey = key,
                    cfi = cfi,
                    fraction = progress.fractionOf(key),
                    updatedAt = progress.updatedAtOf(key),
                )
                progress.resetAtOf(key) != null -> ProgressSnapshot(
                    bookKey = key,
                    cfi = null,
                    fraction = 0.0,
                    updatedAt = maxOf(progress.resetAtOf(key) ?: 0L, progress.updatedAtOf(key) ?: 0L),
                )
                progress.hasFraction(key) -> ProgressSnapshot(
                    bookKey = key,
                    cfi = null,
                    fraction = progress.fractionOf(key),
                    updatedAt = progress.updatedAtOf(key),
                )
                else -> null
            }
        }

    /**
     * Encode a snapshot to the version-1 JSON wire format, including the
     * optional annotation/bookmark fields and tombstones added after the original codec.
     *
     * The app only encodes/decodes sync snapshots through this object (see
     * `BackupViewModel` and `SyncAutoController`); `core/sync`'s legacy
     * hand-written `SyncSnapshotCodec` is outside this change's file boundary
     * and would silently drop the newer DTO fields. Encoding here uses the
     * `engine.annotate` JSON writer and keeps `"version":1` first, so older
     * peers' `SyncSnapshotCodec.decode` still reads every shared field and
     * ignores the new keys.
     */
    fun encode(snapshot: SyncSnapshot): ByteArray =
        toJsonString(snapshotToJson(snapshot)).toByteArray(Charsets.UTF_8)

    /** Decode both current extended snapshots and legacy `SyncSnapshotCodec` JSON. */
    fun decode(bytes: ByteArray): SyncSnapshot =
        readSnapshotFromJson(bytes.decodeToString())

    suspend fun apply(
        db: KoodoDatabase,
        snapshot: SyncSnapshot,
        progress: ReaderProgressPrefs,
        rows: List<ProgressSnapshot>,
        now: Long = System.currentTimeMillis(),
        tombstoneStore: SyncTombstoneStore? = null,
        applySettings: (Map<String, String>) -> Unit = {},
        statsWriter: (suspend (List<ReadingSessionSnapshot>) -> Int)? = null,
    ): ApplyReport = applyCore(
        bookDao = db.bookDao(),
        noteDao = db.noteDao(),
        bookmarkDao = db.bookmarkDao(),
        snapshot = snapshot,
        progress = progressSinkOf(progress),
        rows = rows,
        now = now,
        tombstones = tombstoneStore,
        applySettings = applySettings,
        statsWriter = statsWriter,
    )

    /**
     * Applies a snapshot (pull remote → local, or pre-merge union result → local).
     *
     * Order of operations:
     *  1. Progress rows chosen by the caller (CFI positions, fraction-only rows
     *     for paper books, and cfi-less 0% reset rows).
     *  2. Note & bookmark tombstones: remote tombstones are merged with local
     *     tombstones and applied to Room unless a local row's last-modified time
     *     is strictly newer than the tombstone. Surviving tombstones are persisted
     *     locally so subsequent pushes keep advertising them to other devices.
     *  3. LWW merge on `updatedAt` for surviving rows; legacy `updatedAt == null`
     *     remote rows use local-first field fill. New inserts whose `bookKey`
     *     does not exist in local `books` are skipped (orphan protection).
     *  4. Optional settings callback (only when `snapshot.settings` non-empty)
     *     and idempotent statistics writer.
     */
    internal suspend fun applyCore(
        bookDao: BookDao,
        noteDao: NoteDao,
        bookmarkDao: BookmarkDao,
        snapshot: SyncSnapshot,
        progress: ProgressWriteSink,
        rows: List<ProgressSnapshot>,
        now: Long = System.currentTimeMillis(),
        tombstones: SyncTombstoneBackend? = null,
        applySettings: (Map<String, String>) -> Unit = {},
        statsWriter: (suspend (List<ReadingSessionSnapshot>) -> Int)? = null,
    ): ApplyReport {
        var progressApplied = 0
        rows.distinctBy { it.bookKey }.forEach { row ->
            if (row.bookKey.isBlank()) return@forEach
            val ts = row.updatedAt ?: now
            val cfi = row.cfi
            when {
                cfi.isNullOrBlank() && (row.fraction ?: 0.0) <= 0.0 -> {
                    progress.resetPositionOnly(row.bookKey, ts)
                    progressApplied++
                }
                cfi.isNullOrBlank() -> {
                    // Clear any stale local CFI so fraction-only position is the truth.
                    progress.resetPositionOnly(row.bookKey, ts)
                    progress.saveFractionOnly(row.bookKey, row.fraction ?: 0.0, ts)
                    progressApplied++
                }
                else -> {
                    progress.save(row.bookKey, cfi, row.fraction ?: 0.0, ts)
                    progressApplied++
                }
            }
        }

        val localBookKeys = bookDao.observeAll().first().map { it.key }.toSet()

        // ── Notes ──────────────────────────────────────────────────────────
        val initialNotes = noteDao.observeAll().first().associateBy { it.key }
        val localNoteTombs = tombstones?.noteTombstones().orEmpty()
        val remoteNoteTombs = combineTombstones(
            maps = listOf(snapshot.deletedAnnotations),
            keyLists = listOf(snapshot.deletedAnnotationKeys),
            listFallbackAt = now,
        )
        val noteTombsInput = combineTombstones(maps = listOf(localNoteTombs, remoteNoteTombs))
        val localNoteClockMap = tombstones?.observeLocalNoteClocks(initialNotes.values.toList(), now).orEmpty()
        val storedNoteAt = tombstones?.noteUpdatedAt().orEmpty()
        val localNoteSnaps = initialNotes.values.map { n ->
            val at = localNoteClockMap[n.key] ?: storedNoteAt[n.key] ?: SyncTombstoneLogic.parseDateEpoch(n.date)
            noteToAnnotationSnapshot(n, at)
        }
        val noteMerge = mergeAnnotationCollection(
            local = localNoteSnaps,
            remote = snapshot.annotations,
            tombstones = noteTombsInput,
            localUpdatedAt = localNoteClockMap,
        )
        if (tombstones != null) {
            val clearedNoteTombs = LinkedHashMap<String, Long>()
            for ((k, ts) in noteTombsInput) {
                if (!noteMerge.tombstones.containsKey(k)) clearedNoteTombs[k] = ts
            }
            tombstones.mergeNoteTombstones(keep = noteMerge.tombstones, clearIfNotNewer = clearedNoteTombs)
        }

        var notesAdded = 0
        var notesKept = 0
        var notesUpdated = 0
        var notesDeleted = 0
        var orphansSkipped = 0
        val noteClockAt = LinkedHashMap<String, Long>()
        val noteClockHash = LinkedHashMap<String, String>()

        for (key in noteMerge.deletedLocalKeys) {
            if (initialNotes.containsKey(key)) {
                noteDao.deleteByKey(key)
                notesDeleted++
            }
        }

        for ((key, row) in noteMerge.rows) {
            val current = initialNotes[key]
            if (current == null && !row.bookKey.isNullOrBlank() && row.bookKey !in localBookKeys) {
                orphansSkipped++
                continue
            }
            val targetEntity = snapshotToNoteEntity(row)
            val writtenEntity: NoteEntity
            if (current == null) {
                noteDao.upsert(targetEntity)
                writtenEntity = targetEntity
                notesAdded++
            } else if (targetEntity != current) {
                noteDao.upsert(targetEntity)
                writtenEntity = targetEntity
                notesUpdated++
            } else {
                writtenEntity = current
                notesKept++
            }
            noteClockAt[key] = row.updatedAt
                ?: SyncTombstoneLogic.parseDateEpoch(writtenEntity.date)
                ?: now
            noteClockHash[key] = SyncTombstoneLogic.annotationHashOfEntity(writtenEntity)
        }
        if (tombstones != null && noteClockAt.isNotEmpty()) {
            tombstones.setNoteClocks(noteClockAt, noteClockHash)
        }

        // ── Bookmarks ──────────────────────────────────────────────────────
        val initialBookmarks = bookmarkDao.observeAll().first().associateBy { it.key }
        val localBmTombs = tombstones?.bookmarkTombstones().orEmpty()
        val remoteBmTombs = combineTombstones(
            maps = listOf(snapshot.deletedBookmarks),
            keyLists = listOf(snapshot.deletedBookmarkKeys),
            listFallbackAt = now,
        )
        val bmTombsInput = combineTombstones(maps = listOf(localBmTombs, remoteBmTombs))
        val localBmClockMap = tombstones?.observeLocalBookmarkClocks(initialBookmarks.values.toList(), now).orEmpty()
        val storedBmAt = tombstones?.bookmarkUpdatedAt().orEmpty()
        val localBmSnaps = initialBookmarks.values.map { b ->
            val at = localBmClockMap[b.key] ?: storedBmAt[b.key]
            bookmarkToBookmarkSnapshot(b, at)
        }
        val bmMerge = mergeBookmarkCollection(
            local = localBmSnaps,
            remote = snapshot.bookmarks,
            tombstones = bmTombsInput,
            localUpdatedAt = localBmClockMap,
        )
        if (tombstones != null) {
            val clearedBmTombs = LinkedHashMap<String, Long>()
            for ((k, ts) in bmTombsInput) {
                if (!bmMerge.tombstones.containsKey(k)) clearedBmTombs[k] = ts
            }
            tombstones.mergeBookmarkTombstones(keep = bmMerge.tombstones, clearIfNotNewer = clearedBmTombs)
        }

        var bookmarksAdded = 0
        var bookmarksKept = 0
        var bookmarksUpdated = 0
        var bookmarksDeleted = 0
        val bmClockAt = LinkedHashMap<String, Long>()
        val bmClockHash = LinkedHashMap<String, String>()

        for (key in bmMerge.deletedLocalKeys) {
            if (initialBookmarks.containsKey(key)) {
                bookmarkDao.deleteByKey(key)
                bookmarksDeleted++
            }
        }

        for ((key, row) in bmMerge.rows) {
            val current = initialBookmarks[key]
            if (current == null && !row.bookKey.isNullOrBlank() && row.bookKey !in localBookKeys) {
                orphansSkipped++
                continue
            }
            val targetEntity = snapshotToBookmarkEntity(row)
            val writtenEntity: BookmarkEntity
            if (current == null) {
                bookmarkDao.upsert(targetEntity)
                writtenEntity = targetEntity
                bookmarksAdded++
            } else if (targetEntity != current) {
                bookmarkDao.upsert(targetEntity)
                writtenEntity = targetEntity
                bookmarksUpdated++
            } else {
                writtenEntity = current
                bookmarksKept++
            }
            bmClockAt[key] = row.updatedAt ?: now
            bmClockHash[key] = SyncTombstoneLogic.bookmarkHashOfEntity(writtenEntity)
        }
        if (tombstones != null && bmClockAt.isNotEmpty()) {
            tombstones.setBookmarkClocks(bmClockAt, bmClockHash)
        }

        val statisticsAdded = if (statsWriter != null && snapshot.statistics.isNotEmpty()) {
            runCatching { statsWriter(snapshot.statistics) }.getOrDefault(0)
        } else {
            0
        }

        if (snapshot.settings.isNotEmpty()) {
            applySettings(snapshot.settings)
        }

        return ApplyReport(
            progressApplied = progressApplied,
            notesAdded = notesAdded,
            notesKept = notesKept,
            bookmarksAdded = bookmarksAdded,
            bookmarksKept = bookmarksKept,
            notesUpdated = notesUpdated,
            bookmarksUpdated = bookmarksUpdated,
            notesDeleted = notesDeleted,
            bookmarksDeleted = bookmarksDeleted,
            orphansSkipped = orphansSkipped,
            statisticsAdded = statisticsAdded,
        )
    }

    // ----------------------------------------------- pure merge algorithms

    /** Combines timestamp maps and optional key-only lists into one key → deletedAt map. */
    internal fun combineTombstones(
        maps: List<Map<String, Long>>,
        keyLists: List<List<String>> = emptyList(),
        listFallbackAt: Long = 0L,
    ): Map<String, Long> {
        val out = LinkedHashMap<String, Long>()
        for (m in maps) {
            for ((k, v) in m) {
                if (k.isBlank()) continue
                out[k] = maxOf(out[k] ?: Long.MIN_VALUE, v)
            }
        }
        for (keys in keyLists) {
            for (k in keys) {
                if (k.isBlank()) continue
                if (!out.containsKey(k)) out[k] = listFallbackAt
            }
        }
        return out
    }

    internal fun noteTombstonesOf(snapshot: SyncSnapshot, listFallbackAt: Long = 0L): Map<String, Long> =
        combineTombstones(listOf(snapshot.deletedAnnotations), listOf(snapshot.deletedAnnotationKeys), listFallbackAt)

    internal fun bookmarkTombstonesOf(snapshot: SyncSnapshot, listFallbackAt: Long = 0L): Map<String, Long> =
        combineTombstones(listOf(snapshot.deletedBookmarks), listOf(snapshot.deletedBookmarkKeys), listFallbackAt)

    /**
     * Tombstone-first + `updatedAt` LWW merge for note/highlight rows.
     *
     * - Union of keys from local and remote (neither side's unsynced new notes are lost).
     * - Tombstone wins over a live row unless the row's effective `updatedAt` is
     *   strictly greater than `deletedAt` (re-created after deletion); when a live
     *   row beats a tombstone the tombstone is dropped so it cannot re-delete peers.
     * - Both rows live: larger `updatedAt` wins; equal non-null `updatedAt` with
     *   differing content uses a symmetric canonical-content tie-break so every
     *   device picks the SAME winner (converges, never ping-pongs). Remote rows
     *   with `updatedAt == null` (legacy peers) keep local-first field fill.
     */
    internal fun mergeAnnotationCollection(
        local: List<AnnotationSnapshot>,
        remote: List<AnnotationSnapshot>,
        tombstones: Map<String, Long>,
        localUpdatedAt: Map<String, Long> = emptyMap(),
    ): AnnotationCollectionResult {
        val localByKey = LinkedHashMap<String, AnnotationSnapshot>()
        local.forEach { if (it.key.isNotBlank()) localByKey[it.key] = it }
        val remoteByKey = LinkedHashMap<String, AnnotationSnapshot>()
        remote.forEach { if (it.key.isNotBlank()) remoteByKey[it.key] = it }
        val tomb = LinkedHashMap(tombstones.filterKeys { it.isNotBlank() })

        val keys = LinkedHashSet<String>()
        keys.addAll(localByKey.keys)
        keys.addAll(remoteByKey.keys)

        val outRows = LinkedHashMap<String, AnnotationSnapshot>()
        val deletedLocalKeys = LinkedHashSet<String>()

        for (key in keys) {
            val l = localByKey[key]
            val r = remoteByKey[key]
            val w: AnnotationSnapshot
            val survAt: Long
            when {
                l == null && r != null -> {
                    w = r
                    survAt = r.updatedAt ?: 0L
                }
                l != null && r == null -> {
                    val at = l.updatedAt ?: localUpdatedAt[key]
                    w = l.copy(updatedAt = at)
                    survAt = at ?: SyncTombstoneLogic.parseDateEpoch(l.date) ?: 0L
                }
                l != null && r != null -> {
                    val la = l.updatedAt ?: localUpdatedAt[key]
                    val ra = r.updatedAt
                    if (ra != null) {
                        val laEff = la ?: SyncTombstoneLogic.parseDateEpoch(l.date) ?: 0L
                        when {
                            ra > laEff -> {
                                w = r
                                survAt = ra
                            }
                            ra < laEff -> {
                                w = if (l.updatedAt != null) l else l.copy(updatedAt = laEff)
                                survAt = laEff
                            }
                            else -> {
                                // Deterministic symmetric tie-break on equal timestamps.
                                val rStr = SyncTombstoneLogic.annotationContentString(r)
                                val lStr = SyncTombstoneLogic.annotationContentString(l)
                                w = if (rStr > lStr) r else (if (l.updatedAt != null) l else l.copy(updatedAt = laEff))
                                survAt = laEff
                            }
                        }
                    } else {
                        // Legacy remote row without updatedAt: local-first field fill.
                        w = fillMissingNoteFields(l, r).copy(updatedAt = la)
                        survAt = la ?: SyncTombstoneLogic.parseDateEpoch(l.date) ?: 0L
                    }
                }
                else -> continue
            }

            val tombAt = tomb[key]
            if (tombAt != null && survAt <= tombAt) {
                // Tombstone wins: exclude row, keep tombstone, and delete local row if present.
                if (l != null) deletedLocalKeys.add(key)
            } else {
                if (tombAt != null) tomb.remove(key) // live row is newer than deletion
                outRows[key] = w
            }
        }

        return AnnotationCollectionResult(outRows, tomb, deletedLocalKeys)
    }

    internal fun mergeBookmarkCollection(
        local: List<BookmarkSnapshot>,
        remote: List<BookmarkSnapshot>,
        tombstones: Map<String, Long>,
        localUpdatedAt: Map<String, Long> = emptyMap(),
    ): BookmarkCollectionResult {
        val localByKey = LinkedHashMap<String, BookmarkSnapshot>()
        local.forEach { if (it.key.isNotBlank()) localByKey[it.key] = it }
        val remoteByKey = LinkedHashMap<String, BookmarkSnapshot>()
        remote.forEach { if (it.key.isNotBlank()) remoteByKey[it.key] = it }
        val tomb = LinkedHashMap(tombstones.filterKeys { it.isNotBlank() })

        val keys = LinkedHashSet<String>()
        keys.addAll(localByKey.keys)
        keys.addAll(remoteByKey.keys)

        val outRows = LinkedHashMap<String, BookmarkSnapshot>()
        val deletedLocalKeys = LinkedHashSet<String>()

        for (key in keys) {
            val l = localByKey[key]
            val r = remoteByKey[key]
            val w: BookmarkSnapshot
            val survAt: Long
            when {
                l == null && r != null -> {
                    w = r
                    survAt = r.updatedAt ?: 0L
                }
                l != null && r == null -> {
                    val at = l.updatedAt ?: localUpdatedAt[key]
                    w = l.copy(updatedAt = at)
                    survAt = at ?: 0L
                }
                l != null && r != null -> {
                    val la = l.updatedAt ?: localUpdatedAt[key]
                    val ra = r.updatedAt
                    if (ra != null) {
                        val laEff = la ?: 0L
                        when {
                            ra > laEff -> {
                                w = r
                                survAt = ra
                            }
                            ra < laEff -> {
                                w = if (l.updatedAt != null) l else l.copy(updatedAt = laEff)
                                survAt = laEff
                            }
                            else -> {
                                val rStr = SyncTombstoneLogic.bookmarkContentString(r)
                                val lStr = SyncTombstoneLogic.bookmarkContentString(l)
                                w = if (rStr > lStr) r else (if (l.updatedAt != null) l else l.copy(updatedAt = laEff))
                                survAt = laEff
                            }
                        }
                    } else {
                        w = fillMissingBookmarkFields(l, r).copy(updatedAt = la)
                        survAt = la ?: 0L
                    }
                }
                else -> continue
            }

            val tombAt = tomb[key]
            if (tombAt != null && survAt <= tombAt) {
                if (l != null) deletedLocalKeys.add(key)
            } else {
                if (tombAt != null) tomb.remove(key)
                outRows[key] = w
            }
        }

        return BookmarkCollectionResult(outRows, tomb, deletedLocalKeys)
    }

    /**
     * Pure snapshot union merge used before push writes to the cloud target.
     * Local and remote annotations/bookmarks are LWW-merged under tombstones;
     * books/progress exclude trashed books; statistics are deduplicated by
     * primary `key` (never summed twice).
     */
    internal fun mergeSnapshots(
        local: SyncSnapshot,
        remote: SyncSnapshot,
        localNoteUpdatedAt: Map<String, Long> = emptyMap(),
        localBookmarkUpdatedAt: Map<String, Long> = emptyMap(),
        localNoteTombstones: Map<String, Long> = emptyMap(),
        localBookmarkTombstones: Map<String, Long> = emptyMap(),
        trashedBookKeys: Set<String> = emptySet(),
        unknownTombstoneAt: Long = 0L,
    ): SnapshotMergeResult {
        val noteTombsIn = combineTombstones(
            maps = listOf(localNoteTombstones, local.deletedAnnotations, remote.deletedAnnotations),
            keyLists = listOf(local.deletedAnnotationKeys, remote.deletedAnnotationKeys),
            listFallbackAt = unknownTombstoneAt,
        )
        val bmTombsIn = combineTombstones(
            maps = listOf(localBookmarkTombstones, local.deletedBookmarks, remote.deletedBookmarks),
            keyLists = listOf(local.deletedBookmarkKeys, remote.deletedBookmarkKeys),
            listFallbackAt = unknownTombstoneAt,
        )

        val notes = mergeAnnotationCollection(local.annotations, remote.annotations, noteTombsIn, localNoteUpdatedAt)
        val bms = mergeBookmarkCollection(local.bookmarks, remote.bookmarks, bmTombsIn, localBookmarkUpdatedAt)

        val bookMap = LinkedHashMap<String, BookSnapshot>()
        remote.books.forEach { if (it.bookKey.isNotBlank() && it.bookKey !in trashedBookKeys) bookMap[it.bookKey] = it }
        local.books.forEach { if (it.bookKey.isNotBlank() && it.bookKey !in trashedBookKeys) bookMap[it.bookKey] = it }

        val localP = LinkedHashMap<String, ProgressSnapshot>()
        local.progress.forEach { if (it.bookKey.isNotBlank() && it.bookKey !in trashedBookKeys) localP[it.bookKey] = it }
        val remoteP = LinkedHashMap<String, ProgressSnapshot>()
        remote.progress.forEach { if (it.bookKey.isNotBlank() && it.bookKey !in trashedBookKeys) remoteP[it.bookKey] = it }
        val pKeys = LinkedHashSet<String>()
        pKeys.addAll(localP.keys)
        pKeys.addAll(remoteP.keys)
        val mergedProgress = pKeys.mapNotNull { k ->
            val l = localP[k]
            val r = remoteP[k]
            when {
                l == null -> r
                r == null -> l
                else -> SyncMerge.chooseProgressWinner(l, r)
            }
        }

        val mergedSettings = LinkedHashMap(remote.settings).apply { putAll(local.settings) }
        val mergedStats = (remote.statistics + local.statistics)
            .filter { it.key.isNotBlank() }
            .distinctBy { it.key }

        val merged = SyncSnapshot(
            version = 1,
            books = bookMap.values.toList(),
            progress = mergedProgress,
            annotations = notes.rows.values.toList(),
            bookmarks = bms.rows.values.toList(),
            settings = mergedSettings,
            statistics = mergedStats,
            deletedAnnotationKeys = notes.tombstones.keys.sorted(),
            deletedBookmarkKeys = bms.tombstones.keys.sorted(),
            deletedAnnotations = notes.tombstones.toSortedMap(),
            deletedBookmarks = bms.tombstones.toSortedMap(),
        )
        return SnapshotMergeResult(merged, notes.tombstones, bms.tombstones)
    }

    /**
     * New session rows from [remote] that do not already exist in [existingKeys]
     * (local primary keys) and are not duplicated inside [remote]. Inserting only
     * these rows with primary-key conflict replacement is idempotent — re-pulling
     * the same snapshot never adds seconds twice.
     */
    internal fun mergeSessionSnapshots(
        existingKeys: Set<String>,
        remote: List<ReadingSessionSnapshot>,
    ): List<ReadingSessionSnapshot> {
        val seen = HashSet<String>(existingKeys)
        val out = ArrayList<ReadingSessionSnapshot>()
        for (r in remote) {
            if (r.key.isBlank() || !seen.add(r.key)) continue
            out += r.copy(seconds = r.seconds.coerceAtLeast(0L))
        }
        return out
    }

    /**
     * Merges remote reader settings onto [localMap]: only keys in [allowedKeys]
     * that are present in [remoteMap] override local values, so settings local
     * had that remote never mentioned are NOT reset to defaults.
     */
    internal fun mergeReaderSettings(
        localMap: Map<String, String>,
        remoteMap: Map<String, String>,
        allowedKeys: Set<String>,
    ): Map<String, String> {
        val out = LinkedHashMap(localMap)
        for ((k, v) in remoteMap) {
            if (k in allowedKeys) out[k] = v
        }
        return out
    }

    // ----------------------------------------------------- pure row mappers

    internal fun noteToAnnotationSnapshot(n: NoteEntity, updatedAt: Long? = null): AnnotationSnapshot = AnnotationSnapshot(
        key = n.key,
        bookKey = n.bookKey,
        chapter = n.chapter,
        text = n.text,
        notes = n.notes,
        color = n.color,
        cfi = n.cfi,
        percentage = n.percentage,
        date = n.date,
        chapterIndex = n.chapterIndex,
        range = n.range,
        tag = n.tag,
        updatedAt = updatedAt,
    )

    internal fun bookmarkToBookmarkSnapshot(b: BookmarkEntity, updatedAt: Long? = null): BookmarkSnapshot = BookmarkSnapshot(
        key = b.key,
        bookKey = b.bookKey,
        cfi = b.cfi,
        label = b.label,
        percentage = b.percentage,
        chapter = b.chapter,
        updatedAt = updatedAt,
    )

    internal fun snapshotToNoteEntity(row: AnnotationSnapshot): NoteEntity = NoteEntity(
        key = row.key,
        bookKey = row.bookKey,
        date = row.date,
        chapter = row.chapter,
        chapterIndex = row.chapterIndex,
        text = row.text,
        cfi = row.cfi,
        range = row.range,
        notes = row.notes,
        percentage = row.percentage,
        color = row.color,
        tag = normalizeTagColumn(row.tag),
    )

    internal fun snapshotToBookmarkEntity(row: BookmarkSnapshot): BookmarkEntity = BookmarkEntity(
        key = row.key,
        bookKey = row.bookKey,
        chapter = row.chapter ?: row.label,
        cfi = row.cfi,
        label = row.label,
        percentage = row.percentage,
    )

    internal fun mergeNoteEntity(current: NoteEntity, row: AnnotationSnapshot): NoteEntity = current.copy(
        chapter = current.chapter?.takeIf { it.isNotBlank() } ?: row.chapter,
        text = current.text?.takeIf { it.isNotBlank() } ?: row.text,
        cfi = current.cfi?.takeIf { it.isNotBlank() } ?: row.cfi,
        // `""` is an explicit clear; only fill when local never had a body (`null`).
        notes = current.notes ?: row.notes,
        percentage = current.percentage?.takeIf { it.isNotBlank() } ?: row.percentage,
        color = current.color ?: row.color,
        date = current.date?.takeIf { it.isNotBlank() } ?: row.date,
        chapterIndex = current.chapterIndex ?: row.chapterIndex,
        range = current.range?.takeIf { it.isNotBlank() } ?: row.range,
        tag = current.tag?.takeIf { it.isNotBlank() } ?: row.tag,
    )

    internal fun mergeBookmarkEntity(current: BookmarkEntity, row: BookmarkSnapshot): BookmarkEntity = current.copy(
        label = current.label ?: row.label,
        cfi = current.cfi?.takeIf { it.isNotBlank() } ?: row.cfi,
        chapter = current.chapter?.takeIf { it.isNotBlank() } ?: row.chapter,
        percentage = current.percentage?.takeIf { it.isNotBlank() } ?: row.percentage,
    )

    private fun fillMissingNoteFields(l: AnnotationSnapshot, r: AnnotationSnapshot): AnnotationSnapshot = l.copy(
        bookKey = l.bookKey ?: r.bookKey,
        chapter = l.chapter?.takeIf { it.isNotBlank() } ?: r.chapter,
        text = l.text?.takeIf { it.isNotBlank() } ?: r.text,
        notes = l.notes ?: r.notes,
        color = l.color ?: r.color,
        cfi = l.cfi?.takeIf { it.isNotBlank() } ?: r.cfi,
        percentage = l.percentage?.takeIf { it.isNotBlank() } ?: r.percentage,
        date = l.date?.takeIf { it.isNotBlank() } ?: r.date,
        chapterIndex = l.chapterIndex ?: r.chapterIndex,
        range = l.range?.takeIf { it.isNotBlank() } ?: r.range,
        tag = l.tag?.takeIf { it.isNotBlank() } ?: r.tag,
    )

    private fun fillMissingBookmarkFields(l: BookmarkSnapshot, r: BookmarkSnapshot): BookmarkSnapshot = l.copy(
        bookKey = l.bookKey ?: r.bookKey,
        cfi = l.cfi?.takeIf { it.isNotBlank() } ?: r.cfi,
        label = l.label ?: r.label,
        percentage = l.percentage?.takeIf { it.isNotBlank() } ?: r.percentage,
        chapter = l.chapter?.takeIf { it.isNotBlank() } ?: r.chapter,
    )

    /** Canonical Room tag column: JSON array string, or null when empty (NoteTags parity). */
    internal fun normalizeTagColumn(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        val fromJson: List<String>? = if (trimmed.startsWith("[")) {
            val arr = runCatching { parseJson(trimmed) as? JsonValue.JsonArray }.getOrNull()
            arr?.items?.mapNotNull { it.asString() }
        } else {
            null
        }
        val tags = (fromJson ?: trimmed.split(","))
            .map { it.trim().removeSurrounding("\"").trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        return if (tags.isEmpty()) null else toJsonString(JsonValue.stringArray(tags))
    }

    // ------------------------------------------------------- JSON wire codec

    private fun snapshotToJson(snapshot: SyncSnapshot): JsonValue.JsonObject {
        val root = LinkedHashMap<String, JsonValue>()
        root["version"] = JsonValue.of(snapshot.version)
        root["books"] = JsonValue.JsonArray(snapshot.books.map { b ->
            val m = LinkedHashMap<String, JsonValue>()
            m["bookKey"] = JsonValue.of(b.bookKey)
            m.optStr("name", b.name)
            m.optStr("author", b.author)
            m.optStr("md5", b.md5)
            m.optStr("format", b.format)
            JsonValue.JsonObject(m)
        })
        root["progress"] = JsonValue.JsonArray(snapshot.progress.map { p ->
            val m = LinkedHashMap<String, JsonValue>()
            m["bookKey"] = JsonValue.of(p.bookKey)
            m.optStr("cfi", p.cfi)
            m.optDouble("fraction", p.fraction)
            m.optLong("updatedAt", p.updatedAt)
            JsonValue.JsonObject(m)
        })
        root["annotations"] = JsonValue.JsonArray(snapshot.annotations.map { a ->
            val m = LinkedHashMap<String, JsonValue>()
            m["key"] = JsonValue.of(a.key)
            m.optStr("bookKey", a.bookKey)
            m.optStr("chapter", a.chapter)
            m.optStr("text", a.text)
            m.optStr("notes", a.notes)
            m.optLong("color", a.color)
            m.optStr("cfi", a.cfi)
            m.optStr("percentage", a.percentage)
            m.optStr("date", a.date)
            m.optLong("chapterIndex", a.chapterIndex)
            m.optStr("range", a.range)
            m.optStr("tag", a.tag)
            m.optLong("updatedAt", a.updatedAt)
            JsonValue.JsonObject(m)
        })
        root["bookmarks"] = JsonValue.JsonArray(snapshot.bookmarks.map { b ->
            val m = LinkedHashMap<String, JsonValue>()
            m["key"] = JsonValue.of(b.key)
            m.optStr("bookKey", b.bookKey)
            m.optStr("cfi", b.cfi)
            m.optStr("label", b.label)
            m.optStr("percentage", b.percentage)
            m.optStr("chapter", b.chapter)
            m.optLong("updatedAt", b.updatedAt)
            JsonValue.JsonObject(m)
        })
        val settings = LinkedHashMap<String, JsonValue>()
        snapshot.settings.forEach { (k, v) -> settings[k] = JsonValue.of(v) }
        root["settings"] = JsonValue.JsonObject(settings)
        root["statistics"] = JsonValue.JsonArray(snapshot.statistics.map { s ->
            val m = LinkedHashMap<String, JsonValue>()
            m["key"] = JsonValue.of(s.key)
            m["bookKey"] = JsonValue.of(s.bookKey)
            m["day"] = JsonValue.of(s.day)
            m["seconds"] = JsonValue.of(s.seconds)
            JsonValue.JsonObject(m)
        })

        val noteTombMap = LinkedHashMap(snapshot.deletedAnnotations).apply {
            snapshot.deletedAnnotationKeys.forEach { if (it.isNotBlank() && !containsKey(it)) put(it, 0L) }
        }.toSortedMap()
        val bmTombMap = LinkedHashMap(snapshot.deletedBookmarks).apply {
            snapshot.deletedBookmarkKeys.forEach { if (it.isNotBlank() && !containsKey(it)) put(it, 0L) }
        }.toSortedMap()

        root["deletedAnnotationKeys"] = JsonValue.JsonArray(noteTombMap.keys.map { JsonValue.of(it) })
        root["deletedBookmarkKeys"] = JsonValue.JsonArray(bmTombMap.keys.map { JsonValue.of(it) })
        root["deletedAnnotations"] = JsonValue.JsonObject(LinkedHashMap<String, JsonValue>().apply {
            noteTombMap.forEach { (k, v) -> put(k, JsonValue.of(v)) }
        })
        root["deletedBookmarks"] = JsonValue.JsonObject(LinkedHashMap<String, JsonValue>().apply {
            bmTombMap.forEach { (k, v) -> put(k, JsonValue.of(v)) }
        })
        return JsonValue.JsonObject(root)
    }

    private fun readSnapshotFromJson(text: String): SyncSnapshot {
        val root = parseJson(text) as? JsonValue.JsonObject
            ?: throw IllegalArgumentException("snapshot must be a JSON object")
        val version = jsonLong(root["version"])?.toInt()
            ?: throw IllegalArgumentException("missing version")
        if (version != 1) throw SyncVersionException(version)

        val books = jsonItems(root["books"]).mapNotNull { item ->
            val o = item as? JsonValue.JsonObject ?: return@mapNotNull null
            BookSnapshot(
                bookKey = o["bookKey"].asString() ?: "",
                name = o["name"].asString(),
                author = o["author"].asString(),
                md5 = o["md5"].asString(),
                format = o["format"].asString(),
            )
        }
        val progress = jsonItems(root["progress"]).mapNotNull { item ->
            val o = item as? JsonValue.JsonObject ?: return@mapNotNull null
            ProgressSnapshot(
                bookKey = o["bookKey"].asString() ?: "",
                cfi = o["cfi"].asString(),
                fraction = jsonDouble(o["fraction"]),
                updatedAt = jsonLong(o["updatedAt"]),
            )
        }
        val annotations = jsonItems(root["annotations"]).mapNotNull { item ->
            val o = item as? JsonValue.JsonObject ?: return@mapNotNull null
            AnnotationSnapshot(
                key = o["key"].asString() ?: "",
                bookKey = o["bookKey"].asString(),
                chapter = o["chapter"].asString(),
                text = o["text"].asString(),
                notes = o["notes"].asString(),
                color = jsonLong(o["color"]),
                cfi = o["cfi"].asString(),
                percentage = o["percentage"].asString(),
                date = o["date"].asString(),
                chapterIndex = jsonLong(o["chapterIndex"]),
                range = o["range"].asString(),
                tag = o["tag"].asString(),
                updatedAt = jsonLong(o["updatedAt"]),
            )
        }
        val bookmarks = jsonItems(root["bookmarks"]).mapNotNull { item ->
            val o = item as? JsonValue.JsonObject ?: return@mapNotNull null
            BookmarkSnapshot(
                key = o["key"].asString() ?: "",
                bookKey = o["bookKey"].asString(),
                cfi = o["cfi"].asString(),
                label = o["label"].asString(),
                percentage = o["percentage"].asString(),
                chapter = o["chapter"].asString(),
                updatedAt = jsonLong(o["updatedAt"]),
            )
        }
        val settings = LinkedHashMap<String, String>()
        (root["settings"] as? JsonValue.JsonObject)?.entries?.forEach { (k, v) ->
            v.asString()?.let { settings[k] = it }
        }
        val statistics = jsonItems(root["statistics"]).mapNotNull { item ->
            val o = item as? JsonValue.JsonObject ?: return@mapNotNull null
            ReadingSessionSnapshot(
                key = o["key"].asString() ?: "",
                bookKey = o["bookKey"].asString() ?: "",
                day = o["day"].asString() ?: "",
                seconds = jsonLong(o["seconds"]) ?: 0L,
            )
        }

        val deletedAnnotationKeys = jsonItems(root["deletedAnnotationKeys"])
            .mapNotNull { it.asString() }.filter { it.isNotBlank() }.distinct()
        val deletedBookmarkKeys = jsonItems(root["deletedBookmarkKeys"])
            .mapNotNull { it.asString() }.filter { it.isNotBlank() }.distinct()
        val deletedAnnotations = LinkedHashMap<String, Long>()
        (root["deletedAnnotations"] as? JsonValue.JsonObject)?.entries?.forEach { (k, v) ->
            val ts = jsonLong(v)
            if (k.isNotBlank() && ts != null) deletedAnnotations[k] = ts
        }
        val deletedBookmarks = LinkedHashMap<String, Long>()
        (root["deletedBookmarks"] as? JsonValue.JsonObject)?.entries?.forEach { (k, v) ->
            val ts = jsonLong(v)
            if (k.isNotBlank() && ts != null) deletedBookmarks[k] = ts
        }

        return SyncSnapshot(
            version = 1,
            books = books,
            progress = progress,
            annotations = annotations,
            bookmarks = bookmarks,
            settings = settings,
            statistics = statistics,
            deletedAnnotationKeys = (deletedAnnotationKeys + deletedAnnotations.keys).distinct().sorted(),
            deletedBookmarkKeys = (deletedBookmarkKeys + deletedBookmarks.keys).distinct().sorted(),
            deletedAnnotations = deletedAnnotations.toSortedMap(),
            deletedBookmarks = deletedBookmarks.toSortedMap(),
        )
    }

    private fun MutableMap<String, JsonValue>.optStr(key: String, value: String?) {
        if (value != null) put(key, JsonValue.of(value))
    }

    private fun MutableMap<String, JsonValue>.optLong(key: String, value: Long?) {
        if (value != null) put(key, JsonValue.of(value))
    }

    private fun MutableMap<String, JsonValue>.optDouble(key: String, value: Double?) {
        if (value != null) put(key, JsonValue.of(value))
    }

    private fun jsonItems(v: JsonValue?): List<JsonValue> =
        (v as? JsonValue.JsonArray)?.items.orEmpty()

    private fun jsonLong(v: JsonValue?): Long? = when (v) {
        is JsonValue.JsonNum -> if (v.isIntegral) v.value.toLong() else null
        is JsonValue.JsonStr -> v.value.toLongOrNull()
        else -> null
    }

    private fun jsonDouble(v: JsonValue?): Double? = when (v) {
        is JsonValue.JsonNum -> v.value
        is JsonValue.JsonStr -> v.value.toDoubleOrNull()
        else -> null
    }
}
