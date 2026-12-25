package com.koodoreader.reader.shell

import com.koodoreader.core.data.dao.BookDao
import com.koodoreader.core.data.dao.BookmarkDao
import com.koodoreader.core.data.dao.NoteDao
import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.core.data.entity.BookmarkEntity
import com.koodoreader.core.data.entity.NoteEntity
import com.koodoreader.core.sync.AnnotationSnapshot
import com.koodoreader.core.sync.BookmarkSnapshot
import com.koodoreader.core.sync.ProgressSnapshot
import com.koodoreader.core.sync.ReadingSessionSnapshot
import com.koodoreader.core.sync.SyncMerge
import com.koodoreader.core.sync.SyncSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SyncApplyFixTest {

    private class FakeBookDao(initial: List<BookEntity>) : BookDao {
        private val state = MutableStateFlow(initial)
        override suspend fun upsert(book: BookEntity) {
            state.value = state.value.filterNot { it.key == book.key } + book
        }
        override suspend fun upsertAll(books: List<BookEntity>) {
            books.forEach { upsert(it) }
        }
        override fun observeAll(): Flow<List<BookEntity>> = state
        override suspend fun getByKey(key: String): BookEntity? = state.value.firstOrNull { it.key == key }
        override suspend fun getByMd5(md5: String): List<BookEntity> = state.value.filter { it.md5 == md5 }
        override suspend fun deleteByKey(key: String) {
            state.value = state.value.filterNot { it.key == key }
        }
        override suspend fun count(): Long = state.value.size.toLong()
        override suspend fun privateKeys(): List<String> = state.value.filter { it.isPrivate }.map { it.key }
        override suspend fun setPrivate(key: String, isPrivate: Boolean) {
            state.value = state.value.map { if (it.key == key) it.copy(isPrivate = isPrivate) else it }
        }
    }

    private class FakeNoteDao(initial: List<NoteEntity> = emptyList()) : NoteDao {
        private val state = MutableStateFlow(initial)
        val snapshotList: List<NoteEntity> get() = state.value
        override suspend fun upsert(note: NoteEntity) {
            state.value = state.value.filterNot { it.key == note.key } + note
        }
        override suspend fun upsertAll(notes: List<NoteEntity>) {
            notes.forEach { upsert(it) }
        }
        override fun observeForBook(bookKey: String): Flow<List<NoteEntity>> =
            state.map { l -> l.filter { it.bookKey == bookKey } }
        override fun observeAll(): Flow<List<NoteEntity>> = state
        override suspend fun getByKey(key: String): NoteEntity? = state.value.firstOrNull { it.key == key }
        override suspend fun getHighlightsForBook(bookKey: String): List<NoteEntity> =
            state.value.filter { it.bookKey == bookKey && it.notes.isNullOrEmpty() && it.cfi != null }
        override suspend fun deleteByKey(key: String) {
            state.value = state.value.filterNot { it.key == key }
        }
        override suspend fun deleteForBook(bookKey: String) {
            state.value = state.value.filterNot { it.bookKey == bookKey }
        }
        override suspend fun count(): Long = state.value.size.toLong()
        override fun observeCountForBook(bookKey: String): Flow<Long> =
            state.map { l -> l.count { it.bookKey == bookKey }.toLong() }
    }

    private class FakeBookmarkDao(initial: List<BookmarkEntity> = emptyList()) : BookmarkDao {
        private val state = MutableStateFlow(initial)
        val snapshotList: List<BookmarkEntity> get() = state.value
        override suspend fun upsert(bookmark: BookmarkEntity) {
            state.value = state.value.filterNot { it.key == bookmark.key } + bookmark
        }
        override suspend fun upsertAll(bookmarks: List<BookmarkEntity>) {
            bookmarks.forEach { upsert(it) }
        }
        override fun observeForBook(bookKey: String): Flow<List<BookmarkEntity>> =
            state.map { l -> l.filter { it.bookKey == bookKey } }
        override fun observeAll(): Flow<List<BookmarkEntity>> = state
        override suspend fun deleteByKey(key: String) {
            state.value = state.value.filterNot { it.key == key }
        }
        override suspend fun count(): Long = state.value.size.toLong()
        override fun observeCountForBook(bookKey: String): Flow<Long> =
            state.map { l -> l.count { it.bookKey == bookKey }.toLong() }
    }

    private class FakeProgress : SyncSnapshotBuilder.ProgressWriteSink, SyncSnapshotBuilder.ProgressRowReader {
        data class Entry(var cfi: String? = null, var fraction: Double = 0.0, var ts: Long? = null, var resetAt: Long? = null, var hasFrac: Boolean = false)
        val map = LinkedHashMap<String, Entry>()
        override fun save(bookKey: String, cfi: String, fraction: Double, updatedAt: Long) {
            val e = map.getOrPut(bookKey) { Entry() }
            e.cfi = cfi; e.fraction = fraction; e.ts = updatedAt; e.resetAt = null; e.hasFrac = true
        }
        override fun saveFractionOnly(bookKey: String, fraction: Double, updatedAt: Long) {
            val e = map.getOrPut(bookKey) { Entry() }
            e.fraction = fraction; e.ts = updatedAt; e.resetAt = null; e.hasFrac = true
        }
        override fun resetPositionOnly(bookKey: String, preserveTimestamp: Long) {
            val e = map.getOrPut(bookKey) { Entry() }
            e.cfi = null; e.ts = preserveTimestamp; e.resetAt = preserveTimestamp; e.hasFrac = false
        }
        override fun cfiOf(bookKey: String): String? = map[bookKey]?.cfi
        override fun fractionOf(bookKey: String): Double = map[bookKey]?.fraction ?: 0.0
        override fun updatedAtOf(bookKey: String): Long? = map[bookKey]?.ts
        override fun hasFraction(bookKey: String): Boolean = map[bookKey]?.hasFrac ?: false
        override fun resetAtOf(bookKey: String): Long? = map[bookKey]?.resetAt
    }

    private val T = 1_800_000_000_000L

    private fun ann(key: String, bookKey: String? = "b1", notes: String? = "body", at: Long? = null, tag: String? = null) =
        AnnotationSnapshot(key = key, bookKey = bookKey, chapter = "Ch", text = "sel", notes = notes, color = 1L, tag = tag, updatedAt = at)

    private suspend fun apply(
        books: FakeBookDao,
        notes: FakeNoteDao,
        bms: FakeBookmarkDao,
        progress: FakeProgress,
        snapshot: SyncSnapshot,
        rows: List<ProgressSnapshot> = emptyList(),
        store: InMemorySyncTombstoneStore,
        now: Long = T,
        applySettings: (Map<String, String>) -> Unit = {},
        statsWriter: (suspend (List<ReadingSessionSnapshot>) -> Int)? = null,
    ): SyncSnapshotBuilder.ApplyReport =
        SyncSnapshotBuilder.applyCore(
            bookDao = books,
            noteDao = notes,
            bookmarkDao = bms,
            snapshot = snapshot,
            progress = progress,
            rows = rows,
            now = now,
            tombstones = store,
            applySettings = applySettings,
            statsWriter = statsWriter,
        )

    @Test
    fun `remote tombstones delete local rows persist locally and prevent resurrection from stale pull`() = runBlocking {
        val books = FakeBookDao(listOf(BookEntity(key = "b1")))
        val notes = FakeNoteDao(listOf(NoteEntity(key = "n1", bookKey = "b1", date = "2026-01-01", notes = "body")))
        val bms = FakeBookmarkDao(listOf(BookmarkEntity(key = "bm1", bookKey = "b1", label = "lbl")))
        val store = InMemorySyncTombstoneStore(nowProvider = { T })
        val progress = FakeProgress()

        val remoteDelete = SyncSnapshot(
            deletedAnnotations = mapOf("n1" to T),
            deletedAnnotationKeys = listOf("n1"),
            deletedBookmarks = mapOf("bm1" to T),
            deletedBookmarkKeys = listOf("bm1"),
        )
        val report = apply(books, notes, bms, progress, remoteDelete, store = store)
        assertEquals(1, report.notesDeleted)
        assertEquals(1, report.bookmarksDeleted)
        assertTrue(notes.snapshotList.isEmpty(), "tombstone must delete local note")
        assertTrue(bms.snapshotList.isEmpty(), "tombstone must delete local bookmark")

        // Tombstones retained locally so our next push keeps advertising them to third devices.
        assertEquals(T, store.noteTombstones()["n1"])
        assertEquals(T, store.bookmarkTombstones()["bm1"])
        val localBuilt = SyncSnapshotBuilder.buildCore(
            books, notes, bms, progress, emptyMap(), tombstones = store, now = T,
        )
        assertTrue(localBuilt.deletedAnnotationKeys.contains("n1"))
        assertEquals(T, localBuilt.deletedAnnotations["n1"])

        // Now a stale peer's snapshot still holding old live n1 arrives -> must NOT resurrect.
        val stalePeer = SyncSnapshot(
            annotations = listOf(ann("n1", notes = "old body from B", at = T - 50_000L)),
            bookmarks = listOf(BookmarkSnapshot("bm1", "b1", "c", "old label", updatedAt = T - 50_000L)),
        )
        val report2 = apply(books, notes, bms, progress, stalePeer, store = store)
        assertEquals(0, report2.notesAdded)
        assertEquals(0, report2.bookmarksAdded)
        assertTrue(notes.snapshotList.isEmpty(), "stale remote live row must not resurrect deleted note")
        assertTrue(bms.snapshotList.isEmpty())

        // And push pre-merge also keeps it out of the uploaded snapshot.
        val pushMerged = SyncSnapshotBuilder.mergeSnapshots(
            local = SyncSnapshotBuilder.buildCore(books, notes, bms, progress, emptyMap(), tombstones = store, now = T),
            remote = stalePeer,
        ).snapshot
        assertTrue(pushMerged.annotations.isEmpty())
        assertTrue(pushMerged.deletedAnnotations.containsKey("n1"))
    }

    @Test
    fun `local edit newer than tombstone survives pull and clears tombstone`() = runBlocking {
        val original = NoteEntity(key = "n1", bookKey = "b1", date = "2026-01-01", notes = "v1")
        val notes = FakeNoteDao(listOf(original))
        val books = FakeBookDao(listOf(BookEntity(key = "b1")))
        val bms = FakeBookmarkDao()
        val store = InMemorySyncTombstoneStore(nowProvider = { T })
        val progress = FakeProgress()

        // Observe initial row before deletion.
        store.observeLocalNoteClocks(listOf(original), now = T - 20_000L)
        // Row edited locally after deletion time T -> clock bumps to T + 5000.
        val edited = original.copy(notes = "edited after remote delete")
        notes.upsert(edited)
        store.observeLocalNoteClocks(listOf(edited), now = T + 5_000L)
        store.recordNoteTombstones(mapOf("n1" to T))

        val remote = SyncSnapshot(
            annotations = listOf(ann("n1", notes = "deleted-elsewhere-version", at = T - 10_000L)),
            deletedAnnotations = mapOf("n1" to T),
            deletedAnnotationKeys = listOf("n1"),
        )
        val report = apply(books, notes, bms, progress, remote, store = store, now = T + 6_000L)
        assertEquals(0, report.notesDeleted)
        assertEquals("edited after remote delete", notes.snapshotList.single().notes, "newer local row must survive")
        assertFalse(store.noteTombstones().containsKey("n1"), "beaten tombstone must be cleared so push does not delete recreation")
    }

    @Test
    fun `applyCore LWW remote newer overwrites with explicit clears and local newer is kept`() = runBlocking {
        val date = "2026-06-01"
        val localAt = SyncTombstoneLogic.parseDateEpoch(date)!!
        val n1 = NoteEntity(key = "n1", bookKey = "b1", date = date, notes = "old body", color = 1L, tag = """["old"]""")
        val n2 = NoteEntity(key = "n2", bookKey = "b1", date = date, notes = "local newer", color = 2L)
        val books = FakeBookDao(listOf(BookEntity(key = "b1")))
        val notes = FakeNoteDao(listOf(n1, n2))
        val bms = FakeBookmarkDao()
        val store = InMemorySyncTombstoneStore(nowProvider = { localAt })
        val progress = FakeProgress()

        // Seed first-observation clocks from date epoch.
        store.observeLocalNoteClocks(listOf(n1, n2), now = localAt)

        val remote = SyncSnapshot(
            annotations = listOf(
                // Remote newer -> overwrites local fields and explicit empty notes/tag clear local.
                ann("n1", notes = "", at = localAt + 10_000L, tag = "[]").copy(color = 9L),
                ann("n2", notes = "stale remote body", at = localAt - 10_000L),
            ),
        )
        val report = apply(books, notes, bms, progress, remote, store = store, now = localAt + 20_000L)
        assertEquals(1, report.notesUpdated)
        val byKey = notes.snapshotList.associateBy { it.key }
        assertEquals("", byKey.getValue("n1").notes, "explicit empty string notes must clear local body")
        assertNull(byKey.getValue("n1").tag, "remote [] tag array clears local tag column")
        assertEquals(9L, byKey.getValue("n1").color)
        assertEquals("local newer", byKey.getValue("n2").notes, "local newer note is NOT overwritten by older remote")

        // Subsequent build emits matching clocks so push converges without ping-pong.
        val built = SyncSnapshotBuilder.buildCore(books, notes, bms, progress, emptyMap(), tombstones = store, now = localAt + 30_000L)
        val builtByKey = built.annotations.associateBy { it.key }
        assertEquals(localAt + 10_000L, builtByKey.getValue("n1").updatedAt)
        assertEquals(localAt, builtByKey.getValue("n2").updatedAt, "unmodified n2 keeps stable original clock")
    }

    @Test
    fun `applyCore skips orphan note and bookmark inserts for unknown books`() = runBlocking {
        val books = FakeBookDao(listOf(BookEntity(key = "b1")))
        val notes = FakeNoteDao()
        val bms = FakeBookmarkDao()
        val store = InMemorySyncTombstoneStore(nowProvider = { T })
        val progress = FakeProgress()

        val remote = SyncSnapshot(
            annotations = listOf(
                ann("ok1", bookKey = "b1"),
                ann("orphan1", bookKey = "ghost-book"),
                ann("nullBook", bookKey = null),
            ),
            bookmarks = listOf(
                BookmarkSnapshot("bm-orphan", "ghost-book", "c", "lbl", updatedAt = T),
                BookmarkSnapshot("bm-ok", "b1", "c", "lbl", updatedAt = T),
            ),
        )
        val report = apply(books, notes, bms, progress, remote, store = store)
        assertEquals(2, report.orphansSkipped)
        assertEquals(setOf("ok1", "nullBook"), notes.snapshotList.map { it.key }.toSet())
        assertEquals(setOf("bm-ok"), bms.snapshotList.map { it.key }.toSet())
    }

    @Test
    fun `reset progress rows apply with timestamp and block rollback to old 99 percent`() = runBlocking {
        val books = FakeBookDao(listOf(BookEntity(key = "b1"), BookEntity(key = "paper")))
        val notes = FakeNoteDao()
        val bms = FakeBookmarkDao()
        val store = InMemorySyncTombstoneStore(nowProvider = { T })
        val progress = FakeProgress()
        progress.save("b1", "epubcfi(/6/99)", 0.99, 1_000L)

        val remoteReset = listOf(ProgressSnapshot("b1", cfi = null, fraction = 0.0, updatedAt = 5_000L))
        apply(books, notes, bms, progress, SyncSnapshot(progress = remoteReset), rows = remoteReset, store = store)
        val e1 = progress.map.getValue("b1")
        assertNull(e1.cfi)
        assertEquals(5_000L, e1.ts)

        // Pull again from stale remote still holding 99% at older timestamp -> KEEP_LOCAL (no rollback).
        val localRows = SyncSnapshotBuilder.progressRowsFor(listOf("b1"), progress)
        assertEquals(1, localRows.size)
        assertNull(localRows.single().cfi)
        val plan = SyncMerge.planProgress(localRows, listOf(ProgressSnapshot("b1", "epubcfi(/6/99)", 0.99, updatedAt = 2_000L)))
        assertTrue(plan.isClean)
        assertTrue(plan.applyRemote.isEmpty(), "local reset must not be pulled back to 99%")

        // Later genuine reading at 10% with newer timestamp merges.
        val planLater = SyncMerge.planProgress(localRows, listOf(ProgressSnapshot("b1", "epubcfi(/6/5)", 0.10, updatedAt = 8_000L)))
        assertEquals(1, planLater.applyRemote.size)

        // Paper book fraction-only row applies with remote updatedAt and round-trips.
        val fracRow = listOf(ProgressSnapshot("paper", cfi = null, fraction = 0.35, updatedAt = 6_000L))
        val rep = apply(books, notes, bms, progress, SyncSnapshot(progress = fracRow), rows = fracRow, store = store)
        assertEquals(1, rep.progressApplied)
        assertEquals(0.35, progress.map.getValue("paper").fraction)
        assertEquals(6_000L, progress.map.getValue("paper").ts)
        val paperRow = SyncSnapshotBuilder.progressRowsFor(listOf("paper"), progress).single()
        assertEquals(0.35, paperRow.fraction)
        assertNull(paperRow.cfi)
        assertEquals(6_000L, paperRow.updatedAt)
    }

    @Test
    fun `settings callback fires when settings non-empty and stats writer is idempotent`() = runBlocking {
        val books = FakeBookDao(listOf(BookEntity(key = "b1")))
        val notes = FakeNoteDao()
        val bms = FakeBookmarkDao()
        val store = InMemorySyncTombstoneStore(nowProvider = { T })
        val progress = FakeProgress()
        val settingsCalls = mutableListOf<Map<String, String>>()
        val statKeys = mutableSetOf<String>()
        val writer: suspend (List<ReadingSessionSnapshot>) -> Int = { remote ->
            val fresh = SyncSnapshotBuilder.mergeSessionSnapshots(statKeys, remote)
            statKeys += fresh.map { it.key }
            fresh.size
        }
        val stats = listOf(ReadingSessionSnapshot("s1", "b1", "2026-01-01", 120), ReadingSessionSnapshot("s2", "b1", "2026-01-02", 60))
        val snap = SyncSnapshot(settings = mapOf("fontScale" to "1.1"), statistics = stats)

        val r1 = apply(books, notes, bms, progress, snap, store = store, applySettings = { settingsCalls += it }, statsWriter = writer)
        val r2 = apply(books, notes, bms, progress, snap, store = store, applySettings = { settingsCalls += it }, statsWriter = writer)
        assertEquals(2, settingsCalls.size)
        assertEquals(mapOf("fontScale" to "1.1"), settingsCalls.first())
        assertEquals(2, r1.statisticsAdded)
        assertEquals(0, r2.statisticsAdded, "second apply of same statistics adds nothing (no double counting)")
        assertEquals(2, statKeys.size)

        apply(books, notes, bms, progress, SyncSnapshot(settings = emptyMap()), store = store, applySettings = { settingsCalls += it })
        assertEquals(2, settingsCalls.size, "empty settings map must not trigger callback")
    }
}
