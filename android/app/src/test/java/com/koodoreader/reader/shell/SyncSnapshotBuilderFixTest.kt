package com.koodoreader.reader.shell

import com.koodoreader.core.data.entity.BookmarkEntity
import com.koodoreader.core.data.entity.NoteEntity
import com.koodoreader.core.sync.AnnotationSnapshot
import com.koodoreader.core.sync.BookmarkSnapshot
import com.koodoreader.core.sync.SyncSnapshot
import com.koodoreader.core.sync.SyncSnapshotCodec
import com.koodoreader.core.sync.SyncVersionException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

/**
 * Pure JVM tests for the snapshot mapping, merge rules and wire codec.
 *
 * `SyncSnapshotBuilder` is a stateless object and `encode`/`decode` plus the
 * `internal` row mappers touch neither Room nor Android APIs, so they run on
 * the JVM directly. The suspend `build(db, ...)` / `apply(db, ...)` entry points
 * themselves need a Room `KoodoDatabase` instance; they delegate the row-level
 * decisions tested here to these exact pure helpers.
 */
class SyncSnapshotBuilderFixTest {

    @Test
    fun `note and bookmark snapshots carry all fields and map back into Room entities`() {
        val note = NoteEntity(
            key = "1700000000001",
            bookKey = "b1",
            date = "2026-12-22",
            chapter = "Ch 1",
            chapterIndex = 7L,
            text = "sel",
            cfi = "epubcfi(/6/4!/4/2/1:0)",
            range = """{"characterRange":{"start":1,"end":4}}""",
            notes = "note body",
            percentage = "0.33",
            color = 3L,
            tag = """["a","b"]""",
        )
        val snap = SyncSnapshotBuilder.noteToAnnotationSnapshot(note)
        assertEquals("2026-12-22", snap.date)
        assertEquals(7L, snap.chapterIndex)
        assertEquals(note.range, snap.range)
        assertEquals("""["a","b"]""", snap.tag)
        assertEquals("0.33", snap.percentage)

        val back = SyncSnapshotBuilder.snapshotToNoteEntity(snap)
        assertEquals(note, back)

        // Legacy comma-list tags are normalized to a JSON array string for Room.
        val commaTagBack = SyncSnapshotBuilder.snapshotToNoteEntity(snap.copy(tag = "a,b"))
        assertEquals("""["a","b"]""", commaTagBack.tag)

        val bookmark = BookmarkEntity(
            key = "1700000000002",
            bookKey = "b1",
            cfi = "epubcfi(/6/4!/4/2/1:0)",
            label = "my caption",
            percentage = "0.5",
            chapter = "Chapter Title",
        )
        val bSnap = SyncSnapshotBuilder.bookmarkToBookmarkSnapshot(bookmark)
        assertEquals("Chapter Title", bSnap.chapter)
        assertEquals("my caption", bSnap.label)
        assertEquals("0.5", bSnap.percentage)
        assertEquals(bookmark, SyncSnapshotBuilder.snapshotToBookmarkEntity(bSnap))

        // Legacy snapshot without chapter falls back chapter to label on insert only.
        val legacyBookmark = SyncSnapshotBuilder.snapshotToBookmarkEntity(
            BookmarkSnapshot(key = "k", bookKey = "b1", cfi = "c", label = "Only Label"),
        )
        assertEquals("Only Label", legacyBookmark.chapter)
        assertEquals("Only Label", legacyBookmark.label)
    }

    @Test
    fun `merge keeps explicit empty notes clear fills missing fields and never clobbers chapter with label`() {
        val current = NoteEntity(
            key = "1",
            bookKey = "b",
            notes = "",
            chapter = "Local Ch",
            cfi = "cfi-local",
        )
        val remote = AnnotationSnapshot(
            key = "1",
            bookKey = "b",
            chapter = "Remote Ch",
            text = "remote text",
            notes = "stale remote note body",
            color = 5L,
            cfi = "cfi-remote",
            percentage = "0.2",
            date = "2025-01-02",
            chapterIndex = 3L,
            range = "range-json",
            tag = """["remote"]""",
        )
        val merged = SyncSnapshotBuilder.mergeNoteEntity(current, remote)
        assertEquals("", merged.notes, "explicit empty notes must not resurrect from remote")
        assertEquals("Local Ch", merged.chapter)
        assertEquals("cfi-local", merged.cfi)
        assertEquals("remote text", merged.text)
        assertEquals("2025-01-02", merged.date)
        assertEquals(3L, merged.chapterIndex)
        assertEquals("range-json", merged.range)
        assertEquals("""["remote"]""", merged.tag)

        // null local notes means "never had a body" -> fill from remote.
        val nullBody = SyncSnapshotBuilder.mergeNoteEntity(current.copy(notes = null), remote)
        assertEquals("stale remote note body", nullBody.notes)

        val bCurrent = BookmarkEntity(key = "bk1", bookKey = "b", chapter = "Ch Real", label = null)
        val bRemote = BookmarkSnapshot(
            key = "bk1",
            bookKey = "b",
            cfi = "cfi-b",
            label = "caption",
            percentage = "0.6",
            chapter = "Ch Real Remote",
        )
        val bMerged = SyncSnapshotBuilder.mergeBookmarkEntity(bCurrent, bRemote)
        assertEquals("Ch Real", bMerged.chapter, "existing chapter must not be overwritten by label")
        assertEquals("caption", bMerged.label)
        assertEquals("0.6", bMerged.percentage)
    }

    @Test
    fun `extended fields survive SyncSnapshotBuilder JSON round trip including escapes`() {
        val snapshot = SyncSnapshot(
            annotations = listOf(
                AnnotationSnapshot(
                    key = "n1",
                    bookKey = "b1",
                    chapter = "第 \"一\" 章\n行",
                    text = "选\\文 [1]",
                    notes = "想法",
                    color = 6L,
                    cfi = "epubcfi(/6/4[chap01]!/4/2/1:0)",
                    percentage = "0.12",
                    date = "2026-12-22",
                    chapterIndex = 12L,
                    range = """{"a":1}""",
                    tag = """["x","y"]""",
                ),
            ),
            bookmarks = listOf(
                BookmarkSnapshot(
                    key = "bm1",
                    bookKey = "b1",
                    cfi = "epubcfi(/6/4!/2:0)",
                    label = "书签",
                    percentage = "0.5",
                    chapter = "第一章",
                ),
            ),
            settings = mapOf("k\"1" to "v\n1"),
        )
        val encoded = SyncSnapshotBuilder.encode(snapshot)
        val decoded = SyncSnapshotBuilder.decode(encoded)
        assertEquals(snapshot, decoded)
    }

    @Test
    fun `legacy SyncSnapshotCodec JSON decodes and extended output remains readable by legacy codec`() {
        val legacy = SyncSnapshotCodec.encode(SyncSnapshot.fixture())
        val fromLegacy = SyncSnapshotBuilder.decode(legacy.toByteArray(Charsets.UTF_8))
        assertEquals(SyncSnapshot.fixture(), fromLegacy)
        assertNull(fromLegacy.annotations.single().tag)
        assertNull(fromLegacy.bookmarks.single().chapter)

        // Old peers using SyncSnapshotCodec.decode ignore unknown keys and read shared fields.
        val simple = SyncSnapshot.fixture().copy(
            annotations = listOf(
                AnnotationSnapshot("n1", "k1", "Ch1", "selected", "body", 0xFFFF00L).copy(
                    tag = """["t1"]""",
                    chapterIndex = 2L,
                    date = "2026-01-01",
                ),
            ),
            bookmarks = listOf(BookmarkSnapshot("b1", "k1", "epubcfi(/6/2!/4/1:0)", "lbl").copy(chapter = "Ch1")),
        )
        val ourJson = SyncSnapshotBuilder.encode(simple).toString(Charsets.UTF_8)
        val legacyRead = SyncSnapshotCodec.decode(ourJson)
        assertEquals(simple.books, legacyRead.books)
        assertEquals(simple.progress, legacyRead.progress)
        assertEquals(1, legacyRead.annotations.size)
        assertEquals(simple.annotations[0].cfi, legacyRead.annotations[0].cfi)
        assertEquals(simple.annotations[0].percentage, legacyRead.annotations[0].percentage)
        assertEquals(simple.bookmarks[0].label, legacyRead.bookmarks[0].label)
        assertEquals(simple.settings, legacyRead.settings)
        assertEquals(simple.statistics, legacyRead.statistics)

        assertEquals(simple, SyncSnapshotBuilder.decode(SyncSnapshotBuilder.encode(simple)))
    }

    @Test
    fun `unsupported snapshot version is rejected`() {
        assertThrows(SyncVersionException::class.java) {
            SyncSnapshotBuilder.decode(
                """{"version":2,"books":[],"progress":[],"annotations":[],"bookmarks":[],"settings":{},"statistics":[]}"""
                    .toByteArray(Charsets.UTF_8),
            )
        }
    }

    // ── Tombstone + updatedAt LWW / mergeSnapshots pure tests ──────────────

    private fun noteRow(key: String, notes: String?, at: Long?, bookKey: String = "b1") =
        AnnotationSnapshot(key = key, bookKey = bookKey, chapter = "Ch", text = "t", notes = notes, color = 1L, updatedAt = at)

    @Test
    fun `updatedAt and tombstones survive encode decode and legacy codec still reads shared fields`() {
        val snapshot = SyncSnapshot(
            books = listOf(com.koodoreader.core.sync.BookSnapshot("b1", "Title", "A", "m", "epub")),
            annotations = listOf(noteRow("n1", "body", at = 123_456L)),
            bookmarks = listOf(BookmarkSnapshot("bm1", "b1", "cfi", "cap", updatedAt = 456_789L)),
            settings = mapOf("k" to "v"),
            deletedAnnotationKeys = listOf("gone1"),
            deletedAnnotations = mapOf("gone1" to 500L, "gone2" to 600L),
            deletedBookmarkKeys = listOf("bgone"),
            deletedBookmarks = mapOf("bgone" to 700L),
        )
        val bytes = SyncSnapshotBuilder.encode(snapshot)
        val decoded = SyncSnapshotBuilder.decode(bytes)

        assertEquals(123_456L, decoded.annotations.single().updatedAt)
        assertEquals(456_789L, decoded.bookmarks.single().updatedAt)
        assertEquals(setOf("gone1", "gone2"), decoded.deletedAnnotationKeys.toSet())
        assertEquals(mapOf("gone1" to 500L, "gone2" to 600L), decoded.deletedAnnotations)
        assertEquals(setOf("bgone"), decoded.deletedBookmarkKeys.toSet())
        assertEquals(mapOf("bgone" to 700L), decoded.deletedBookmarks)

        // Legacy codec ignores new keys without crashing and still reads shared fields.
        val legacy = SyncSnapshotCodec.decode(bytes.toString(Charsets.UTF_8))
        assertEquals(snapshot.books, legacy.books)
        assertEquals("body", legacy.annotations.single().notes)
        assertEquals("cap", legacy.bookmarks.single().label)
        assertEquals(snapshot.settings, legacy.settings)
    }

    @Test
    fun `mergeSnapshots tombstone beats older remote live note and both new notes survive`() {
        val aLocal = SyncSnapshot(
            annotations = listOf(noteRow("na", "from-A", at = 1_500L)),
            deletedAnnotations = mapOf("n1" to 2_000L),
            deletedAnnotationKeys = listOf("n1"),
        )
        val bRemote = SyncSnapshot(
            annotations = listOf(
                noteRow("n1", "stale-on-B", at = 1_000L),
                noteRow("nb", "from-B", at = 1_200L),
            ),
        )
        val m = SyncSnapshotBuilder.mergeSnapshots(local = aLocal, remote = bRemote).snapshot
        val keys = m.annotations.map { it.key }.toSet()
        assertEquals(setOf("na", "nb"), keys, "deleted n1 excluded; both sides' new notes survive union")
        assertEquals(mapOf("n1" to 2_000L), m.deletedAnnotations)
        assertEquals(listOf("n1"), m.deletedAnnotationKeys)

        // Symmetric check: merging from B's side with A's snapshot yields same live set & tombstones.
        val mRev = SyncSnapshotBuilder.mergeSnapshots(local = bRemote, remote = aLocal).snapshot
        assertEquals(keys, mRev.annotations.map { it.key }.toSet())
        assertEquals(m.deletedAnnotations, mRev.deletedAnnotations)

        // Re-decoding + re-merging must not resurrect the deleted note.
        val wireRoundTrip = SyncSnapshotBuilder.decode(SyncSnapshotBuilder.encode(m))
        val mAgain = SyncSnapshotBuilder.mergeSnapshots(local = wireRoundTrip, remote = bRemote).snapshot
        assertEquals(keys, mAgain.annotations.map { it.key }.toSet())
    }

    @Test
    fun `mergeSnapshots updatedAt LWW picks winner on either side and bookmarks too`() {
        val local = SyncSnapshot(
            annotations = listOf(noteRow("old-loses", "old-local", 100L), noteRow("new-local", "wins-local", 300L)),
            bookmarks = listOf(BookmarkSnapshot("bm", "b1", "c", "local-old", updatedAt = 100L)),
        )
        val remote = SyncSnapshot(
            annotations = listOf(noteRow("old-loses", "remote-newer", 200L), noteRow("new-local", "remote-older", 200L)),
            bookmarks = listOf(BookmarkSnapshot("bm", "b1", "c", "remote-newer", updatedAt = 500L)),
        )
        val merged = SyncSnapshotBuilder.mergeSnapshots(local, remote).snapshot
        val byKey = merged.annotations.associateBy { it.key }
        assertEquals("remote-newer", byKey.getValue("old-loses").notes)
        assertEquals(200L, byKey.getValue("old-loses").updatedAt)
        assertEquals("wins-local", byKey.getValue("new-local").notes)
        assertEquals(300L, byKey.getValue("new-local").updatedAt)
        assertEquals("remote-newer", merged.bookmarks.single().label)
    }

    @Test
    fun `mergeSnapshots re-created row newer than tombstone survives and clears tombstone`() {
        val local = SyncSnapshot(
            annotations = listOf(noteRow("n1", "recreated", at = 2_000L)),
            deletedAnnotations = mapOf("n1" to 1_000L),
            deletedAnnotationKeys = listOf("n1"),
        )
        val remote = SyncSnapshot()
        val merged = SyncSnapshotBuilder.mergeSnapshots(local, remote).snapshot
        assertEquals(listOf("n1"), merged.annotations.map { it.key })
        assertEquals("recreated", merged.annotations.single().notes)
        assertEquals(emptyMap<String, Long>(), merged.deletedAnnotations)
        assertEquals(emptyList<String>(), merged.deletedAnnotationKeys)
    }

    @Test
    fun `equal updatedAt differing content tie-break is symmetric across both merge directions`() {
        val a = SyncSnapshot(annotations = listOf(noteRow("n1", "alpha", 500L)))
        val b = SyncSnapshot(annotations = listOf(noteRow("n1", "beta", 500L)))
        val ab = SyncSnapshotBuilder.mergeSnapshots(a, b).snapshot.annotations.single().notes
        val ba = SyncSnapshotBuilder.mergeSnapshots(b, a).snapshot.annotations.single().notes
        assertEquals(ab, ba, "symmetric tie-break must pick same winner on both devices")
    }

    @Test
    fun `legacy remote row without updatedAt keeps local clear and fills missing fields`() {
        val local = SyncSnapshot(annotations = listOf(noteRow("n1", notes = "", at = null).copy(text = null)))
        val remote = SyncSnapshot(
            annotations = listOf(noteRow("n1", notes = "stale remote", at = null).copy(text = "remote text")),
        )
        val merged = SyncSnapshotBuilder.mergeSnapshots(local, remote).snapshot.annotations.single()
        assertEquals("", merged.notes)
        assertEquals("remote text", merged.text)
    }

    @Test
    fun `mergeSnapshots excludes trashed books and never duplicates statistics rows`() {
        val local = SyncSnapshot(
            books = listOf(com.koodoreader.core.sync.BookSnapshot("b1", "B1", null, null, null), com.koodoreader.core.sync.BookSnapshot("tr", "Trash", null, null, null)),
            progress = listOf(
                com.koodoreader.core.sync.ProgressSnapshot("b1", "cfi1", 0.2, 100L),
                com.koodoreader.core.sync.ProgressSnapshot("tr", "cfi-tr", 0.9, 999L),
            ),
            statistics = listOf(com.koodoreader.core.sync.ReadingSessionSnapshot("s1", "b1", "2026-01-01", 100)),
        )
        val remote = SyncSnapshot(
            books = listOf(com.koodoreader.core.sync.BookSnapshot("b2", "B2", null, null, null), com.koodoreader.core.sync.BookSnapshot("tr", "Trash", null, null, null)),
            progress = listOf(
                com.koodoreader.core.sync.ProgressSnapshot("b2", "cfi2", 0.3, 110L),
                com.koodoreader.core.sync.ProgressSnapshot("tr", "cfi-tr-r", 0.95, 1000L),
            ),
            statistics = listOf(
                com.koodoreader.core.sync.ReadingSessionSnapshot("s1", "b1", "2026-01-01", 100),
                com.koodoreader.core.sync.ReadingSessionSnapshot("s2", "b2", "2026-01-02", 50),
            ),
        )
        val m = SyncSnapshotBuilder.mergeSnapshots(local, remote, trashedBookKeys = setOf("tr")).snapshot
        assertEquals(setOf("b1", "b2"), m.books.map { it.bookKey }.toSet())
        assertEquals(setOf("b1", "b2"), m.progress.map { it.bookKey }.toSet())
        assertEquals(2, m.statistics.size, "same session key must never be duplicated/summed")
        assertEquals(1, m.statistics.count { it.key == "s1" })
    }

    @Test
    fun `mergeSessionSnapshots only adds unseen primary keys idempotently`() {
        val remote = listOf(
            com.koodoreader.core.sync.ReadingSessionSnapshot("s1", "b1", "2026-01-01", 120),
            com.koodoreader.core.sync.ReadingSessionSnapshot("s1", "b1", "2026-01-01", 999),
            com.koodoreader.core.sync.ReadingSessionSnapshot("s2", "b1", "2026-01-01", 30),
        )
        val first = SyncSnapshotBuilder.mergeSessionSnapshots(existingKeys = setOf("s1"), remote)
        assertEquals(1, first.size)
        assertEquals("s2", first.single().key)
        val existingAfter = setOf("s1", "s2")
        assertEquals(0, SyncSnapshotBuilder.mergeSessionSnapshots(existingAfter, remote).size)
    }

    @Test
    fun `mergeReaderSettings overrides only present allowed keys and preserves other local settings`() {
        val local = mapOf("fontSize" to "18", "theme" to "local-theme", "other" to "keep")
        val remote = mapOf("fontSize" to "20", "unknownRemoteKey" to "x")
        val merged = SyncSnapshotBuilder.mergeReaderSettings(local, remote, allowedKeys = setOf("fontSize", "theme"))
        assertEquals("20", merged["fontSize"])
        assertEquals("local-theme", merged["theme"], "local setting absent from remote must not reset")
        assertEquals("keep", merged["other"])
        assertEquals(false, merged.containsKey("unknownRemoteKey"), "keys outside allowedKeys are not imported")
    }

    @Test
    fun `progressRowsFor emits fraction-only reset and cfi rows and skips trashed books`() {
        val fake = object : SyncSnapshotBuilder.ProgressRowReader {
            override fun cfiOf(bookKey: String): String? = when (bookKey) {
                "b-cfi", "b-tr" -> "epubcfi(/6/4)"
                else -> null
            }
            override fun fractionOf(bookKey: String): Double = when (bookKey) {
                "b-cfi" -> 0.55
                "b-paper" -> 0.42
                else -> 0.0
            }
            override fun updatedAtOf(bookKey: String): Long? = when (bookKey) {
                "b-cfi" -> 100L
                "b-paper" -> 200L
                "b-reset" -> 300L
                "b-tr" -> 50L
                else -> null
            }
            override fun hasFraction(bookKey: String): Boolean = bookKey == "b-paper" || bookKey == "b-cfi"
            override fun resetAtOf(bookKey: String): Long? = if (bookKey == "b-reset") 300L else null
        }
        val rows = SyncSnapshotBuilder.progressRowsFor(
            listOf("b-cfi", "b-paper", "b-reset", "b-tr", "b-none"),
            fake,
            trashedKeys = setOf("b-tr"),
        ).associateBy { it.bookKey }

        assertEquals(setOf("b-cfi", "b-paper", "b-reset"), rows.keys)
        assertEquals("epubcfi(/6/4)", rows.getValue("b-cfi").cfi)
        assertEquals(0.55, rows.getValue("b-cfi").fraction)
        assertEquals(null, rows.getValue("b-paper").cfi)
        assertEquals(0.42, rows.getValue("b-paper").fraction)
        assertEquals(200L, rows.getValue("b-paper").updatedAt)
        assertEquals(null, rows.getValue("b-reset").cfi)
        assertEquals(0.0, rows.getValue("b-reset").fraction)
        assertEquals(300L, rows.getValue("b-reset").updatedAt)
    }
}
