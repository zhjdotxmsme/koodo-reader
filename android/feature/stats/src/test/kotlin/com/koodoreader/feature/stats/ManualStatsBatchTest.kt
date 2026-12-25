package com.koodoreader.feature.stats

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * JUnit5 pure-JVM tests for ManualStats batch insert, single-pass trimming, and
 * primary-key probing without full-table scans.
 */
class ManualStatsBatchTest {

    private class CountingManualStore : ManualStatsStore {
        val inner = InMemoryManualStatsStore()
        var loadAllCalls = 0
        var upsertCalls = 0
        var upsertAllCalls = 0

        override suspend fun upsert(row: ManualStatsEntity) {
            upsertCalls++
            inner.upsert(row)
        }

        override suspend fun upsertAll(rows: List<ManualStatsEntity>) {
            upsertAllCalls++
            inner.upsertAll(rows)
        }

        override suspend fun loadAll(): List<ManualStatsEntity> {
            loadAllCalls++
            return inner.loadAll()
        }

        override suspend fun deleteByKey(key: String) = inner.deleteByKey(key)
        override suspend fun count(): Long = inner.count()
        override suspend fun existsByKey(key: String): Boolean = inner.existsByKey(key)
    }

    private fun entity(key: String, day: String, seconds: Long) = ManualStatsEntity(
        key = key,
        day = day,
        seconds = seconds,
        words = 0L,
    )

    private fun entry(key: String, day: String, seconds: Long) = ManualStatEntry(
        key = key,
        day = day,
        seconds = seconds,
        words = 0L,
    )

    @Test
    fun `addBatch uses single upsertAll and one trim reporting true retained count for old rows`() = runBlocking {
        val store = CountingManualStore()
        // 1995 newer rows already exist; importing 50 older rows overflows 2000 -> 45 oldest dropped.
        store.upsertAll((1..1995).map { entity("pre-$it", "2026-12-20", 30L) })
        store.loadAllCalls = 0
        store.upsertAllCalls = 0

        val repo = ManualStatsRepository(store)
        val batch = (1..50).map { entry("new-$it", "2026-12-01", 10L) }
        val result = repo.addBatch(batch)

        assertEquals(1, store.upsertAllCalls, "batch must upsert via one store.upsertAll call")
        assertEquals(1, store.loadAllCalls, "trim may load all at most once per batch")
        assertEquals(5, result.retainedFromBatch)
        assertEquals(45, result.droppedFromBatch)
        assertEquals(45, result.trimmedTotal)
        assertEquals(2_000, result.totalAfterTrim)
        assertEquals(result.retainedFromBatch, result.first)
        assertEquals(result.droppedFromBatch, result.second)

        val rows = repo.all()
        assertEquals(2_000, rows.size)
        // Exactly 5 of our 50 old-date rows survived, never over-reported as 50 or 2000.
        assertEquals(5, rows.count { it.day == "2026-12-01" })
        assertEquals(50L, rows.filter { it.day == "2026-12-01" }.sumOf { it.seconds })
    }

    @Test
    fun `addBatch of recent rows into full table drops preexisting oldest and retains all new rows`() = runBlocking {
        val store = CountingManualStore()
        store.upsertAll((1..2_000).map { entity("old-$it", "2026-01-01", 5L) })
        val repo = ManualStatsRepository(store)

        val batch = (1..100).map { entry("fresh-$it", "2026-12-25", 7L) }
        val result = repo.addBatch(batch)

        assertEquals(100, result.retainedFromBatch)
        assertEquals(0, result.droppedFromBatch)
        assertEquals(100, result.trimmedTotal)
        assertEquals(2_000, result.totalAfterTrim)
        val rows = repo.all()
        assertEquals(100, rows.count { it.day == "2026-12-25" })
        assertEquals(1_900, rows.count { it.day == "2026-01-01" })
    }

    @Test
    fun `addBatch validates whole batch before writing and dedups repeated keys`() = runBlocking {
        val store = InMemoryManualStatsStore()
        val repo = ManualStatsRepository(store)
        repo.add(day = "2026-12-01", seconds = 10L, words = 0L, nowMillis = 5_000L)

        assertThrows<IllegalArgumentException> {
            runBlocking {
                repo.addBatch(
                    listOf(
                        entry("ok-1", "2026-12-02", 10L),
                        entry("bad", "2026/12/02", 10L),
                    ),
                )
            }
        }
        assertEquals(1, store.size())

        val result = repo.addBatch(
            listOf(entry("dup-key", "2026-12-03", 10L), entry("dup-key", "2026-12-03", 20L)),
        )
        assertEquals(1, result.retainedFromBatch)
        assertEquals(20L, store.loadAll().first { it.key == "dup-key" }.seconds)

        val empty = repo.addBatch(emptyList())
        assertEquals(0, empty.retainedFromBatch)
        assertEquals(0, empty.droppedFromBatch)
        assertEquals(2, empty.totalAfterTrim)
    }

    @Test
    fun `single add uses key index probing without loadAll and keeps m-timestamp format`() = runBlocking {
        val store = CountingManualStore()
        val repo = ManualStatsRepository(store)
        val a = repo.add(day = "2026-12-07", seconds = 60L, words = 0L, nowMillis = 77_000L)
        val b = repo.add(day = "2026-12-07", seconds = 60L, words = 0L, nowMillis = 77_000L)
        val c = repo.add(day = "2026-12-07", seconds = 60L, words = 0L, nowMillis = 77_000L)

        assertEquals("m-77000", a.key)
        assertEquals("m-77001", b.key)
        assertEquals("m-77002", c.key)
        assertEquals(0, store.loadAllCalls, "add must not full-table scan for keys or count check")
        assertEquals(3, store.inner.size())
    }

    @Test
    fun `legacy ManualStatsStore implementor with only three methods still works via defaults`() = runBlocking {
        val backing = LinkedHashMap<String, ManualStatsEntity>()
        val minimalStore = object : ManualStatsStore {
            override suspend fun upsert(row: ManualStatsEntity) { backing[row.key] = row }
            override suspend fun loadAll(): List<ManualStatsEntity> = backing.values.sortedBy { it.day }
            override suspend fun deleteByKey(key: String) { backing.remove(key) }
        }
        val repo = ManualStatsRepository(minimalStore)
        val result = repo.addBatch(
            listOf(entry("k1", "2026-12-01", 10L), entry("k2", "2026-12-02", 20L)),
        )
        assertEquals(2, result.retainedFromBatch)
        assertTrue(repo.all().any { it.key == "k2" })
        val added = repo.add(day = "2026-12-03", seconds = 5L, words = 0L, nowMillis = 1_000L)
        assertEquals(3, repo.all().size)
        repo.remove(added.key)
        assertEquals(2, backing.size)
    }
}
