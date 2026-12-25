// feature/stats — reading-time persistence (P6).
//
// The desktop keeps reading time in two config blobs (`readingStats` per-day
// sessions written by kookit's `ReadingTimeUtil`, and `readingTime` per-book
// totals). Room is the native home for the same data: one row per contiguous
// reading session, already attributed to ONE local calendar day, which makes
// the /stats aggregation a pure fold over rows (see [StatsAggregator]).
//
// The repository is split in two halves:
//   * `ReadingSessionEntity` / `ReadingSessionDao` / `ReadingSessionStore` —
//     persistence (testable on the JVM: `androidx.room:room-common` is a plain
//     annotation JAR, and the DAO is only implemented by Room at build time);
//   * [ReadingSessionRepository] — the accounting state machine (idle gap
//     clamping, midnight splitting, buffered flush). Unit-tested against
//     [InMemoryReadingSessionStore] with an injected clock, so no test needs a
//     real database, coroutine dispatcher or Android device.
package com.koodoreader.feature.stats

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * One reading session.
 *
 * Column naming follows the P1 `core/data` convention (camelCase columns, `key`
 * as the primary key) so a later move into `koodo.db` needs no rename. `day` is
 * the desktop `dateToKey` string (`YYYY-MM-DD`) — the join key with the desktop
 * `readingStats` blob during the P7 import/export round-trip.
 */
@Entity(tableName = "reading_sessions")
data class ReadingSessionEntity(
    @PrimaryKey @ColumnInfo(name = "key") val key: String,
    @ColumnInfo(name = "bookKey") val bookKey: String,
    @ColumnInfo(name = "day") val day: String,
    @ColumnInfo(name = "startMillis") val startMillis: Long,
    @ColumnInfo(name = "endMillis") val endMillis: Long,
    @ColumnInfo(name = "seconds") val seconds: Long,
    @ColumnInfo(name = "words") val words: Long = 0L,
    @ColumnInfo(name = "cfi") val cfi: String? = null,
) {
    fun toSession(): ReadingSession = ReadingSession(
        key = key,
        bookKey = bookKey,
        day = IsoDay.parse(day),
        seconds = seconds,
        words = words,
        startMillis = startMillis,
        endMillis = endMillis,
    )
}

@Dao
interface ReadingSessionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: ReadingSessionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rows: List<ReadingSessionEntity>)

    /** Insert-only batch used by import: never overwrites existing rows. Returns rowIds (-1 on ignore). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(rows: List<ReadingSessionEntity>): List<Long>

    @Query("SELECT * FROM reading_sessions ORDER BY startMillis ASC")
    suspend fun loadAll(): List<ReadingSessionEntity>

    /** Reactive stream so readers that save on dispose push updates immediately. */
    @Query("SELECT * FROM reading_sessions ORDER BY startMillis ASC")
    fun observeAll(): Flow<List<ReadingSessionEntity>>

    @Query("SELECT * FROM reading_sessions WHERE day = :day ORDER BY startMillis ASC")
    suspend fun loadDay(day: String): List<ReadingSessionEntity>

    @Query("SELECT * FROM reading_sessions WHERE bookKey = :bookKey ORDER BY startMillis ASC")
    suspend fun loadForBook(bookKey: String): List<ReadingSessionEntity>

    @Query("SELECT COALESCE(SUM(seconds), 0) FROM reading_sessions WHERE day = :day")
    suspend fun secondsOn(day: String): Long

    @Query("SELECT COALESCE(SUM(seconds), 0) FROM reading_sessions WHERE bookKey = :bookKey")
    suspend fun secondsForBook(bookKey: String): Long

    @Query("DELETE FROM reading_sessions WHERE `key` = :key")
    suspend fun deleteByKey(key: String)

    @Query("DELETE FROM reading_sessions WHERE bookKey = :bookKey")
    suspend fun deleteForBook(bookKey: String)

    @Query("DELETE FROM reading_sessions")
    suspend fun clear()

    @Query("SELECT COUNT(*) FROM reading_sessions")
    suspend fun count(): Long
}

/**
 * Storage seam of [ReadingSessionRepository]. Keeping the repository behind this
 * interface is what makes the accounting unit-testable without Room/SQLite.
 */
interface ReadingSessionStore {
    suspend fun upsertAll(rows: List<ReadingSessionEntity>)
    suspend fun loadAll(): List<ReadingSessionEntity>
    suspend fun deleteByKey(key: String)
    suspend fun clear()
}

/** Room-backed store; the only production implementation. */
class RoomReadingSessionStore(private val dao: ReadingSessionDao) : ReadingSessionStore {
    override suspend fun upsertAll(rows: List<ReadingSessionEntity>) {
        if (rows.isNotEmpty()) dao.upsertAll(rows)
    }

    override suspend fun loadAll(): List<ReadingSessionEntity> = dao.loadAll()

    override suspend fun deleteByKey(key: String) = dao.deleteByKey(key)

    override suspend fun clear() = dao.clear()
}

/**
 * Deterministic in-memory store: used by JVM unit tests, Compose previews and
 * the offline/no-database fallback of the shell.
 */
class InMemoryReadingSessionStore : ReadingSessionStore {
    private val rows = LinkedHashMap<String, ReadingSessionEntity>()

    override suspend fun upsertAll(rows: List<ReadingSessionEntity>) {
        rows.forEach { this.rows[it.key] = it }
    }

    override suspend fun loadAll(): List<ReadingSessionEntity> =
        rows.values.sortedBy { it.startMillis }

    override suspend fun deleteByKey(key: String) {
        rows.remove(key)
    }

    override suspend fun clear() = rows.clear()

    fun size(): Int = rows.size
}

/**
 * Reading-time accounting for the native reader.
 *
 * Rules (each one has a unit test in `ReadingSessionRepositoryTest`):
 *  1. Wall-clock time is only credited for gaps between ticks that are at most
 *     [idleTimeoutMillis]; a longer gap means the reader was backgrounded, so
 *     the session is closed at the last tick and a fresh one starts now
 *     (desktop `ReadingTimeUtil.start/stop` behaves the same way).
 *  2. A tick that crosses local midnight is SPLIT between the two days, so the
 *     calendar/streak maths never double-books a day.
 *  3. Buffered time is flushed on session close, on a day boundary, every
 *     [flushIntervalMillis] of credited reading, and on explicit [flush] —
 *     a process kill therefore loses at most one flush interval.
 *  4. Row keys are `bookKey|day|sessionStart`, so re-flushing is idempotent
 *     (`OnConflictStrategy.REPLACE`).
 *  5. 防挂机封顶（[maxPageSeconds]，D-ST-01）：一次连续停留按毫秒累计，
 *     达到上限后 tick 继续保活但不再记时；换书、翻页、idle 断开或重新 [begin] 重置额度。
 */
class ReadingSessionRepository(
    private val store: ReadingSessionStore,
    /** Zone offset (minutes) that applies at a given instant; `0` for tests. */
    private val zoneOffsetMinutes: (Long) -> Int = { 0 },
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
    private val idleTimeoutMillis: Long = DEFAULT_IDLE_TIMEOUT_MILLIS,
    private val flushIntervalMillis: Long = DEFAULT_FLUSH_INTERVAL_MILLIS,
    /**
     * 防挂机封顶（D-ST-01，桌面 `capEntrySeconds` 的原生等效）：同一页停留
     * 最多记 [maxPageSeconds] 秒，超过后 tick 只保活不再累加；翻页
     * （[onPositionChanged]）、换书或 idle 断开都会重置计数。0 = 不封顶。
     */
    maxPageSeconds: Long = DEFAULT_MAX_PAGE_SECONDS,
) {
    private var bookKey: String? = null
    private var cfi: String? = null
    private var lastTickMillis: Long = 0L
    private var sessionStartMillis: Long = 0L

    /** 当前单页防挂机上限（秒，0 = 不封顶）；可变以便设置页改动无需重建仓储。 */
    @Volatile
    var maxPageSeconds: Long = maxPageSeconds

    /** 当前页连续停留已计入额度的毫秒数（精确毫秒累计，避免逐 tick 整秒截断超记）。 */
    private var pageAccumulatedMillis: Long = 0L

    /**
     * Accumulated session rows of this process, keyed by `bookKey|day|sessionStart`.
     * Rows stay here after a flush: they are the running total, and re-writing
     * only the dirty ones is what keeps a flush from truncating accumulated
     * seconds (Room's REPLACE would otherwise drop the previously stored value).
     */
    private val buffered = LinkedHashMap<String, ReadingSessionEntity>()
    private val dirtyKeys = LinkedHashSet<String>()
    private var unflushedSeconds: Long = 0L
    private var unflushedWordsSinceFlush: Long = 0L

    /** Sub-second carry, so a 1.5 s tick still credits 1 s and never drifts. */
    private var pendingMillis: Long = 0L

    val isActive: Boolean get() = bookKey != null

    /** Currently open book key (read-only view of the active session). */
    val activeBookKey: String? get() = bookKey

    /** Opens a session for [bookKey] (no-op when the same book is already open). */
    fun begin(bookKey: String, cfi: String? = null) {
        if (this.bookKey == bookKey) {
            this.cfi = cfi ?: this.cfi
            return
        }
        closeActiveSession()
        val now = nowMillis()
        this.bookKey = bookKey
        this.cfi = cfi
        sessionStartMillis = now
        lastTickMillis = now
        pageAccumulatedMillis = 0L
        pendingMillis = 0L
    }

    /**
     * Credits the time elapsed since the previous tick to the open session.
     *
     * @param wordsDelta words read since the previous tick
     *                    (`StatsAggregator.wordCount(text)` for the rendered chunk)
     */
    suspend fun tick(wordsDelta: Long = 0L) {
        val activeBook = bookKey ?: return
        val now = nowMillis()
        val gap = now - lastTickMillis
        if (gap < 0L) {
            // Clock moved backwards (NTP / user change) — re-anchor, credit nothing.
            lastTickMillis = now
            return
        }
        if (gap > idleTimeoutMillis) {
            closeActiveSession()
            bookKey = activeBook
            sessionStartMillis = now
            lastTickMillis = now
            // idle 断开结束上一段连续停留（见 KDoc），防挂机计数器随之清零，
            // 新停留段重新拥有完整的 maxPageSeconds 额度。
            pageAccumulatedMillis = 0L
            maybeFlush(force = true)
            return
        }
        settleInterval(activeBook, now, wordsDelta)
    }

    /**
     * 阅读器翻页 / 位置变更回调：先把距上次 tick/回调的真实墙钟区间按与 [tick]
     * 相同的规则（跨天切分、sub-second 余数、当前页防挂机剩余额度）结算入账，
     * 再推进 `lastTickMillis` 并重置当前页防挂机额度。后退翻页（`wordsDelta = 0`）
     * 同样结算这段时间；本次新增字数 [wordsDelta] 只入账一次。
     *
     * 若距离上次 tick 已超过 [idleTimeoutMillis]（例如后台静置后第一次翻页），
     * 先按 idle 规则断开上一段（后台停留时间不计时），再开启新段（新段字数仍记入）。
     */
    suspend fun onPositionChanged(wordsDelta: Long = 0L) {
        val activeBook = bookKey ?: return
        val now = nowMillis()
        if (now - lastTickMillis > idleTimeoutMillis) {
            closeActiveSession()
            bookKey = activeBook
            sessionStartMillis = now
            lastTickMillis = now
            pageAccumulatedMillis = 0L
            if (wordsDelta != 0L) {
                val day = IsoDay.ofMillis(now, zoneOffsetMinutes(now))
                creditWords(activeBook, day, wordsDelta, at = now)
            }
            maybeFlush(force = true)
        } else {
            // 先用「旧页」剩余额度结算旧页停留区间，再为「新页」清零额度。
            settleInterval(activeBook, now, wordsDelta)
            pageAccumulatedMillis = 0L
        }
        if (unflushedWordsSinceFlush >= 500L) maybeFlush(force = true)
    }

    /**
     * Shared non-idle interval settlement for [tick] and [onPositionChanged].
     * [pageAccumulatedMillis] charges exact wall milliseconds against the page budget,
     * so `pendingMillis` carry never inflates credited time past [maxPageSeconds].
     */
    private suspend fun settleInterval(activeBook: String, now: Long, wordsDelta: Long) {
        val gap = now - lastTickMillis
        if (gap < 0L) {
            lastTickMillis = now
            return
        }
        val creditedGapMillis = if (maxPageSeconds > 0L) {
            val capMillis = maxPageSeconds.coerceAtMost(Long.MAX_VALUE / 1000L) * 1000L
            val roomMillis = (capMillis - pageAccumulatedMillis).coerceAtLeast(0L)
            minOf(gap, roomMillis)
        } else {
            gap
        }
        pageAccumulatedMillis += creditedGapMillis
        var remainder = pendingMillis
        splitAcrossDays(lastTickMillis, lastTickMillis + creditedGapMillis, zoneOffsetMinutes)
            .forEach { (day, millis) ->
                val total = millis + remainder
                val seconds = total / 1000L
                remainder = total - seconds * 1000L
                credit(activeBook, day, seconds, wordsDelta = 0L, at = lastTickMillis)
            }
        pendingMillis = remainder
        if (wordsDelta != 0L) {
            creditWords(activeBook, IsoDay.ofMillis(now, zoneOffsetMinutes(now)), wordsDelta, at = now)
        }
        // 封顶后仍推进 tick 锚点（保活语义），只是不再累加时间。
        lastTickMillis = now
        maybeFlush(force = false)
    }

    /** Closes the open session and flushes everything buffered. */
    suspend fun end() {
        closeActiveSession()
        flush()
    }

    /**
     * Writes every row touched since the previous flush. Safe to call at any
     * time (idempotent keys, running totals kept in memory).
     */
    suspend fun flush() {
        if (dirtyKeys.isEmpty()) return
        val rows = dirtyKeys.mapNotNull { buffered[it] }
        dirtyKeys.clear()
        unflushedSeconds = 0L
        unflushedWordsSinceFlush = 0L
        store.upsertAll(rows)
    }

    /** All persisted sessions (flushes buffer first). Used by stats annotation merge. */
    suspend fun loadSessionsForStats(): List<ReadingSession> {
        flush()
        return store.loadAll().map { it.toSession() }
    }

    /** Aggregated snapshot for the /stats screen (desktop metric parity). */
    suspend fun snapshot(
        booksRead: Int,
        progressByBook: Map<String, Double> = emptyMap(),
        today: IsoDay = IsoDay.ofMillis(nowMillis(), zoneOffsetMinutes(nowMillis())),
        aggregator: StatsAggregator = StatsAggregator(),
    ): StatsSnapshot = aggregator.aggregate(
        sessions = store.loadAll().map { it.toSession() },
        booksRead = booksRead,
        progressByBook = progressByBook,
        today = today,
    )

    /** Total credited seconds for one book (`readingTime` blob parity). */
    suspend fun totalSecondsFor(bookKey: String): Long {
        flush()
        return store.loadAll().filter { it.bookKey == bookKey }.sumOf { it.seconds }
    }

    private fun closeActiveSession() {
        // Nothing extra to persist: every credited second was already attributed
        // to a (book, day) bucket by tick(). Sub-second carry and page budget belong
        // to the closed segment and never leak into the next session/book.
        bookKey = null
        cfi = null
        pendingMillis = 0L
        pageAccumulatedMillis = 0L
    }

    private fun credit(bookKey: String, day: IsoDay, seconds: Long, wordsDelta: Long, at: Long) {
        if (seconds <= 0L && wordsDelta == 0L) return
        // One row per (book, day, session): the session start keeps the key
        // stable across ticks, the day keeps the midnight split apart.
        val key = rowKey(bookKey, day, sessionStartMillis)
        val existing = buffered[key]
        buffered[key] = (existing ?: ReadingSessionEntity(
            key = key,
            bookKey = bookKey,
            day = day.toString(),
            startMillis = sessionStartMillis,
            endMillis = sessionStartMillis,
            seconds = 0L,
            words = 0L,
            cfi = cfi,
        )).copy(
            seconds = (existing?.seconds ?: 0L) + seconds,
            words = (existing?.words ?: 0L) + wordsDelta,
            endMillis = maxOf(existing?.endMillis ?: 0L, at + seconds * 1000L),
        )
        dirtyKeys.add(key)
        if (seconds > 0L) unflushedSeconds += seconds
        if (wordsDelta != 0L) unflushedWordsSinceFlush += wordsDelta
    }

    /** Words are attributed to the day of the current instant (`at`). */
    private fun creditWords(bookKey: String, day: IsoDay, wordsDelta: Long, at: Long) {
        credit(bookKey, day, seconds = 0L, wordsDelta = wordsDelta, at = at)
    }

    private suspend fun maybeFlush(force: Boolean) {
        if (force || unflushedSeconds >= flushIntervalMillis / 1000L) flush()
    }

    private fun rowKey(bookKey: String, day: IsoDay, startMillis: Long): String =
        "$bookKey|$day|$startMillis"

    companion object {
        /** Desktop stops counting after ~2 minutes without interaction. */
        const val DEFAULT_IDLE_TIMEOUT_MILLIS: Long = 120_000L

        /** Flush at most every 30 s of credited reading. */
        const val DEFAULT_FLUSH_INTERVAL_MILLIS: Long = 30_000L

        /**
         * 防挂机封顶默认值：单次连续停留 10 分钟（xlsx D-ST-01「单页停留
         * 10 分钟不无限累加」）。0 = 关闭封顶。
         */
        const val DEFAULT_MAX_PAGE_SECONDS: Long = 600L

        /**
         * Splits `[startMillis, endMillis)` into per-local-day MILLISECOND
         * durations using [zoneOffsetMinutes] at each instant (DST-correct).
         * Empty when the span is empty or reversed; a span inside one day yields
         * exactly one entry.
         */
        fun splitAcrossDays(
            startMillis: Long,
            endMillis: Long,
            zoneOffsetMinutes: (Long) -> Int,
        ): List<Pair<IsoDay, Long>> {
            if (endMillis <= startMillis) return emptyList()
            val parts = ArrayList<Pair<IsoDay, Long>>(2)
            var cursor = startMillis
            while (cursor < endMillis) {
                val offset = zoneOffsetMinutes(cursor)
                val day = IsoDay.ofMillis(cursor, offset)
                // First instant of the NEXT local day (offset at the cursor applies).
                val nextDayStart = (day.epochDay + 1L) * 86_400_000L - offset * 60_000L
                val boundary =
                    if (nextDayStart <= cursor) endMillis else minOf(nextDayStart, endMillis)
                parts.add(day to (boundary - cursor))
                cursor = boundary
            }
            return parts
        }
    }
}
