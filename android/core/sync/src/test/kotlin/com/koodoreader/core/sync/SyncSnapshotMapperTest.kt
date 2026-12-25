package com.koodoreader.core.sync

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SyncSnapshotMapperTest {
    @Test
    fun `statistics rows map into snapshot dto`() {
        val stats = SyncSnapshotMapper.toStatistics(
            listOf(
                SyncSnapshotMapper.SessionRow("s1", "k1", "2026-11-02", 120),
            ),
        )
        assertEquals(1, stats.size)
        assertEquals("k1", stats[0].bookKey)
        assertEquals(120, stats[0].seconds)
    }

    @Test
    fun `merge replaces statistics on snapshot`() {
        val base = SyncSnapshot.fixture().copy(statistics = emptyList())
        val merged = SyncSnapshotMapper.mergeStatistics(
            base,
            listOf(SyncSnapshotMapper.SessionRow("s2", "k1", "2026-11-03", 30)),
        )
        assertEquals(1, merged.statistics.size)
        assertEquals("2026-11-03", merged.statistics[0].day)
    }

    @Test
    fun `statistics reverse map round trips and clamps negative seconds`() {
        val rows = listOf(
            SyncSnapshotMapper.SessionRow("s1", "k1", "2026-11-02", 120),
            SyncSnapshotMapper.SessionRow("s2", "k2", "2026-11-03", -5),
        )
        val mapped = SyncSnapshotMapper.fromStatistics(SyncSnapshotMapper.toStatistics(rows))
        assertEquals(2, mapped.size)
        assertEquals("s1", mapped[0].key)
        assertEquals("2026-11-02", mapped[0].dayIso)
        assertEquals(120, mapped[0].seconds)
        assertEquals(0, mapped[1].seconds)
    }
}
