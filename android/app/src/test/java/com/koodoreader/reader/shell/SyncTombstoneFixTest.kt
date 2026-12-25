package com.koodoreader.reader.shell

import com.koodoreader.core.data.entity.NoteEntity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.TimeZone

class SyncTombstoneFixTest {

    @Test
    fun `tombstone pruning drops expired entries and caps count`() {
        val now = 10_000_000L
        val old = now - SyncTombstoneLogic.TOMBSTONE_TTL_MS - 1_000L
        val map = mapOf("fresh" to now, "old" to old)
        val pruned = SyncTombstoneLogic.pruneTombstones(map, now)
        assertEquals(mapOf("fresh" to now), pruned)

        val many = (1..50).associate { "k$it" to (now - it) }
        val capped = SyncTombstoneLogic.pruneTombstones(many, now, maxEntries = 10)
        assertEquals(10, capped.size)
        assertTrue(capped.containsKey("k1"))
        assertFalse(capped.containsKey("k50"))
    }

    @Test
    fun `recordTombstones never moves timestamp backwards and ignores blank keys`() {
        val first = SyncTombstoneLogic.recordTombstones(emptyMap(), listOf("n1", " "), 5_000L)
        assertEquals(mapOf("n1" to 5_000L), first)
        val second = SyncTombstoneLogic.recordTombstones(first, listOf("n1"), 3_000L)
        assertEquals(5_000L, second["n1"], "tombstone timestamp must never regress on clock skew")
        val third = SyncTombstoneLogic.recordTombstones(second, listOf("n1"), 6_000L)
        assertEquals(6_000L, third["n1"])
    }

    @Test
    fun `mergeTombstoneMaps never clears a newer concurrent local deletion`() {
        // During push IO, local tombstone was at 1000; while IO ran a newer local
        // delete wrote 5000. Clearing observed 1000 must NOT wipe 5000.
        val current = mapOf("n1" to 5_000L, "n2" to 1_000L)
        val merged = SyncTombstoneLogic.mergeTombstoneMaps(
            current = current,
            keep = mapOf("n3" to 2_000L),
            clearIfNotNewer = mapOf("n1" to 1_000L, "n2" to 1_000L),
            now = 10_000L,
        )
        assertEquals(5_000L, merged["n1"])
        assertFalse(merged.containsKey("n2"))
        assertEquals(2_000L, merged["n3"])
    }

    @Test
    fun `content clock keeps unchanged hash timestamp and bumps only modified rows`() {
        val fallback = mapOf("n1" to 1_000L, "n2" to 2_000L)
        val first = SyncTombstoneLogic.trackContentClocks(
            previousUpdatedAt = emptyMap(),
            previousHashes = emptyMap(),
            currentHashes = mapOf("n1" to "h1", "n2" to "h2"),
            fallbackCreatedAt = fallback,
            now = 100_000L,
        )
        assertEquals(1_000L, first.updatedAt["n1"], "first observation uses stable date epoch")
        assertEquals(2_000L, first.updatedAt["n2"])

        // Unchanged build 1 hour later must NOT stamp `now` (which would make local always win).
        val second = SyncTombstoneLogic.trackContentClocks(
            previousUpdatedAt = first.updatedAt,
            previousHashes = first.hashes,
            currentHashes = mapOf("n1" to "h1", "n2" to "h2"),
            fallbackCreatedAt = fallback,
            now = 3_700_000L,
        )
        assertEquals(first.updatedAt, second.updatedAt, "unchanged content must keep stored updatedAt")

        // Modify only n2 -> only n2 timestamp advances.
        val third = SyncTombstoneLogic.trackContentClocks(
            previousUpdatedAt = second.updatedAt,
            previousHashes = second.hashes,
            currentHashes = mapOf("n1" to "h1", "n2" to "h2-edited"),
            fallbackCreatedAt = fallback,
            now = 4_000_000L,
        )
        assertEquals(1_000L, third.updatedAt["n1"])
        assertEquals(4_000_000L, third.updatedAt["n2"])
    }

    @Test
    fun `content clock timestamps strictly increase on same millisecond edits`() {
        val first = SyncTombstoneLogic.trackContentClocks(
            previousUpdatedAt = mapOf("n" to 10_000L),
            previousHashes = mapOf("n" to "a"),
            currentHashes = mapOf("n" to "b"),
            now = 5_000L, // clock skew backwards
        )
        assertEquals(10_001L, first.updatedAt["n"])
        val second = SyncTombstoneLogic.trackContentClocks(
            previousUpdatedAt = first.updatedAt,
            previousHashes = first.hashes,
            currentHashes = mapOf("n" to "c"),
            now = 5_000L,
        )
        assertEquals(10_002L, second.updatedAt["n"])
    }

    @Test
    fun `timestamps and strings codec round trips special keys and corrupted input`() {
        val map = mapOf("key\u001Dwith%sep\u001Fand\nnewline\"引号" to 123_456L, "k2" to 0L)
        val encoded = SyncTombstoneLogic.encodeTimestamps(map)
        assertEquals(map, SyncTombstoneLogic.decodeTimestamps(encoded))
        assertEquals(emptyMap<String, Long>(), SyncTombstoneLogic.decodeTimestamps("garbage\u001D\u001F\u001F\u001D"))
        assertEquals(emptyMap<String, Long>(), SyncTombstoneLogic.decodeTimestamps(null))
    }

    @Test
    fun `parseDateEpoch is timezone independent and handles ISO and epoch strings`() {
        val original = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Kiritimati")) // UTC+14
            val east = SyncTombstoneLogic.parseDateEpoch("2026-05-01")
            TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles")) // UTC-7
            val west = SyncTombstoneLogic.parseDateEpoch("2026-05-01")
            assertNotNull(east)
            assertEquals(east, west, "same date string must yield same epoch regardless of timezone")
        } finally {
            TimeZone.setDefault(original)
        }
        assertEquals(SyncTombstoneLogic.parseDateEpoch("2026-05-01T00:00:00Z"), SyncTombstoneLogic.parseDateEpoch("2026-05-01"))
        assertEquals(1_700_000_000_000L, SyncTombstoneLogic.parseDateEpoch("1700000000000"))
        assertEquals(1_700_000_000_000L, SyncTombstoneLogic.parseDateEpoch("1700000000"))
        assertNull(SyncTombstoneLogic.parseDateEpoch(null))
        assertNull(SyncTombstoneLogic.parseDateEpoch("not a date"))
    }

    @Test
    fun `in memory store tracks note clock changes and tombstone lifecycle`() {
        var fakeNow = 1_800_000_000_000L
        val store = InMemorySyncTombstoneStore(nowProvider = { fakeNow })
        val n1 = NoteEntity(key = "n1", bookKey = "b1", date = "2026-01-01", notes = "v1")

        val at1 = store.observeLocalNoteClocks(listOf(n1), now = fakeNow)
        fakeNow += 5_000L
        val at2 = store.observeLocalNoteClocks(listOf(n1), now = fakeNow)
        assertEquals(at1, at2, "re-observing unmodified row keeps timestamp")

        fakeNow += 5_000L
        val edited = n1.copy(notes = "v2")
        val at3 = store.observeLocalNoteClocks(listOf(edited), now = fakeNow)
        assertEquals(fakeNow, at3["n1"], "edited content bumps updatedAt to edit observation time")
        assertTrue(at3.getValue("n1") > at2.getValue("n1"))

        store.recordDeletedNoteKeys(listOf("n1"))
        assertEquals(fakeNow, store.noteTombstones()["n1"])
        store.clearNoteTombstones(listOf("n1"))
        assertTrue(store.noteTombstones().isEmpty())
    }
}
