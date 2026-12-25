package com.koodoreader.core.sync

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SyncProgressResetFixTest {

    private fun resetRow(key: String, at: Long?) =
        ProgressSnapshot(bookKey = key, cfi = null, fraction = 0.0, updatedAt = at)

    private fun posRow(key: String, fraction: Double, at: Long?) =
        ProgressSnapshot(bookKey = key, cfi = "epubcfi(/6/2!/4/1:0)", fraction = fraction, updatedAt = at)

    @Test
    fun `local reset position is not rolled back by older remote 99 percent`() {
        val local = listOf(resetRow("b1", at = 1_000L))
        val remoteOld = listOf(posRow("b1", 0.99, at = 500L))
        val plan = SyncMerge.planProgress(local, remoteOld)

        assertTrue(plan.isClean, "reset with newer timestamp must not prompt a conflict")
        assertTrue(plan.applyRemote.isEmpty(), "old remote 99% must not overwrite reset")
        assertEquals(local, plan.keepLocal)
    }

    @Test
    fun `local reset position also survives unstamped legacy remote progress`() {
        val local = listOf(resetRow("b1", at = 1_000L))
        val remoteLegacy = listOf(ProgressSnapshot("b1", "epubcfi(/6/9)", 0.99, updatedAt = null))
        val plan = SyncMerge.planProgress(local, remoteLegacy)

        assertTrue(plan.isClean)
        assertTrue(plan.applyRemote.isEmpty(), "unstamped remote cannot prove it is newer than reset")
        assertEquals(local, plan.keepLocal)
    }

    @Test
    fun `remote genuinely reading again at newer timestamp merges normally after reset`() {
        val local = listOf(resetRow("b1", at = 1_000L))
        val remoteLaterRead = listOf(posRow("b1", 0.10, at = 2_000L))
        val plan = SyncMerge.planProgress(local, remoteLaterRead)

        assertTrue(plan.isClean)
        assertEquals(remoteLaterRead, plan.applyRemote, "later real reading session at 10% wins by timestamp")
    }

    @Test
    fun `remote reset row applies to local position and propagates to unstamped local`() {
        val remoteReset = listOf(resetRow("b1", at = 5_000L))
        val plan = SyncMerge.planProgress(listOf(posRow("b1", 0.5, at = 4_000L)), remoteReset)
        assertTrue(plan.isClean)
        assertEquals(remoteReset, plan.applyRemote)

        val unstampedLocal = listOf(ProgressSnapshot("b1", "epubcfi(/6/9)", 0.5, updatedAt = null))
        val plan2 = SyncMerge.planProgress(unstampedLocal, remoteReset)
        assertTrue(plan2.isClean)
        assertEquals(remoteReset, plan2.applyRemote)
    }

    @Test
    fun `chooseProgressWinner picks timestamp winner and reset over old position`() {
        val reset = resetRow("b", 200)
        val old = posRow("b", 0.99, 100)
        assertEquals(reset, SyncMerge.chooseProgressWinner(reset, old))
        assertEquals(reset, SyncMerge.chooseProgressWinner(old, reset))

        val laterRead = posRow("b", 0.1, 300)
        assertEquals(laterRead, SyncMerge.chooseProgressWinner(reset, laterRead))
    }

    @Test
    fun `legacy SyncSnapshotCodec ignores new wire fields and shared fields still round trip`() {
        // Simulate a JSON produced by a newer peer containing tombstones & annotation updatedAt.
        val newerJson = """
            {"version":1,
             "books":[{"bookKey":"k1","name":"Title"}],
             "progress":[{"bookKey":"k1","fraction":0.0,"updatedAt":12345}],
             "annotations":[{"key":"n1","bookKey":"k1","cfi":"c","percentage":"0.1","updatedAt":777,"tag":"[\"t\"]"}],
             "bookmarks":[{"key":"bm1","bookKey":"k1","label":"lbl","updatedAt":888}],
             "settings":{"theme":"dark"},
             "statistics":[{"key":"s1","bookKey":"k1","day":"2026-11-02","seconds":60}],
             "deletedAnnotationKeys":["n-del"],
             "deletedBookmarkKeys":["b-del"],
             "deletedAnnotations":{"n-del":999},
             "deletedBookmarks":{"b-del":888}}
        """.trimIndent()

        val decoded = SyncSnapshotCodec.decode(newerJson)
        assertEquals(1, decoded.books.size)
        assertEquals(0.0, decoded.progress.single().fraction)
        assertEquals(12345L, decoded.progress.single().updatedAt)
        assertEquals("c", decoded.annotations.single().cfi)
        assertEquals("bm1", decoded.bookmarks.single().key)
        assertTrue(decoded.deletedAnnotationKeys.isEmpty(), "legacy DTO has no tombstone field, defaults to empty")
        assertNull(decoded.annotations.single().updatedAt)
        assertEquals(1, decoded.version)
    }

    @Test
    fun `snapshot new fields default to empty and old positional constructor still works`() {
        val positional = SyncSnapshot(
            1,
            listOf(BookSnapshot("b", "n", "a", "m", "epub")),
            emptyList(),
            emptyList(),
            emptyList(),
            mapOf("k" to "v"),
            listOf(ReadingSessionSnapshot("s", "b", "2026-01-01", 10)),
        )
        assertTrue(positional.deletedAnnotationKeys.isEmpty())
        assertTrue(positional.deletedBookmarkKeys.isEmpty())
        assertTrue(positional.deletedAnnotations.isEmpty())
        assertTrue(positional.deletedBookmarks.isEmpty())
        assertEquals(positional, SyncSnapshotCodec.decode(SyncSnapshotCodec.encode(positional)))
    }
}
