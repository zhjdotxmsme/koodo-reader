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
}
