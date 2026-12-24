// feature/stats — manual stats entry (手动补录, P1-8).
//
// Desktop parity: src/utils/stats/statsUtil.ts ManualStatEntry +
// validateManualEntry. The native side persists rows in the private
// stats database (a separate table, so koodo.db's frozen schema is not
// touched), and the aggregation merges them into the per-day map exactly
// like the desktop `mergeManualIntoDayMap`.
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
 * One manual entry. [day] is the desktop `dateToKey` string (`YYYY-MM-DD`),
 * so the row joins the sessions' day attribution directly.
 */
@Entity(tableName = "manual_stats")
data class ManualStatsEntity(
    @PrimaryKey @ColumnInfo(name = "key") val key: String,
    @ColumnInfo(name = "day") val day: String,
    @ColumnInfo(name = "seconds") val seconds: Long,
    @ColumnInfo(name = "words") val words: Long,
    @ColumnInfo(name = "bookKey") val bookKey: String? = null,
    @ColumnInfo(name = "note") val note: String? = null,
)

@Dao
interface ManualStatsDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: ManualStatsEntity)

    @Query("SELECT * FROM manual_stats ORDER BY day ASC")
    suspend fun loadAll(): List<ManualStatsEntity>

    @Query("SELECT * FROM manual_stats ORDER BY day ASC")
    fun observeAllFlow(): Flow<List<ManualStatsEntity>>

    @Query("DELETE FROM manual_stats WHERE `key` = :key")
    suspend fun deleteByKey(key: String)

    @Query("SELECT COUNT(*) FROM manual_stats")
    suspend fun count(): Long
}

/** Storage seam for the JVM tests (mirrors [ReadingSessionStore]). */
interface ManualStatsStore {
    suspend fun upsert(row: ManualStatsEntity)
    suspend fun loadAll(): List<ManualStatsEntity>
    suspend fun deleteByKey(key: String)
}

/** Room-backed store. */
class RoomManualStatsStore(private val dao: ManualStatsDao) : ManualStatsStore {
    override suspend fun upsert(row: ManualStatsEntity) = dao.upsert(row)
    override suspend fun loadAll(): List<ManualStatsEntity> = dao.loadAll()
    override suspend fun deleteByKey(key: String) = dao.deleteByKey(key)
}

/** In-memory store for JVM tests / previews. */
class InMemoryManualStatsStore : ManualStatsStore {
    private val rows = LinkedHashMap<String, ManualStatsEntity>()
    override suspend fun upsert(row: ManualStatsEntity) { rows[row.key] = row }
    override suspend fun loadAll(): List<ManualStatsEntity> = rows.values.sortedBy { it.day }
    override suspend fun deleteByKey(key: String) { rows.remove(key) }
    fun size(): Int = rows.size
}

/**
 * Why a manual entry was rejected — codes match the desktop
 * `ManualEntryError` so the UI strings can be shared.
 */
enum class ManualEntryError { EMPTY, INVALID_DATE, INVALID_SECONDS, SECONDS_TOO_LARGE, INVALID_WORDS, WORDS_TOO_LARGE }

/**
 * Pure JVM mirror of the desktop [ManualStatEntry] + `validateManualEntry`:
 * same limits (≤ 86400 s / ≤ 10 000 000 words), same `YYYY-MM-DD` check,
 * same note truncation, and a `m-<timestamp>` key when the caller omits one.
 *
 * Native extension: words-only entries (`seconds == 0 && words > 0`) are allowed
 * so users can backfill word counts without inventing reading time; `seconds < 0`
 * and the fully empty `seconds == 0 && words == 0` combination are still rejected
 * with [ManualEntryError.INVALID_SECONDS].
 */
data class ManualStatEntry(
    val key: String,
    /** `YYYY-MM-DD`. */
    val day: String,
    val seconds: Long,
    val words: Long,
    val bookKey: String? = null,
    val note: String? = null,
) {
    fun toEntity(): ManualStatsEntity = ManualStatsEntity(
        key = key,
        day = day,
        seconds = seconds,
        words = words,
        bookKey = bookKey,
        note = note,
    )

    companion object {
        const val MAX_SECONDS: Long = 86_400L
        const val MAX_WORDS: Long = 10_000_000L
        const val MAX_NOTE_CHARS: Int = 500
        private val DATE_REGEX = Regex("""^\d{4}-\d{2}-\d{2}$""")

        /**
         * Validates and normalises raw input; returns the error code of the
         * FIRST violated rule (date → seconds → words), or the entry.
         */
        fun validate(
            day: String,
            seconds: Long,
            words: Long,
            bookKey: String? = null,
            note: String? = null,
            key: String? = null,
            nowMillis: Long = System.currentTimeMillis(),
        ): Result<ManualStatEntry> {
            if (!DATE_REGEX.matches(day.trim())) {
                return Result.failure(IllegalArgumentException(ManualEntryError.INVALID_DATE.name))
            }
            if (seconds < 0L) {
                return Result.failure(IllegalArgumentException(ManualEntryError.INVALID_SECONDS.name))
            }
            if (seconds > MAX_SECONDS) {
                return Result.failure(IllegalArgumentException(ManualEntryError.SECONDS_TOO_LARGE.name))
            }
            if (words < 0L) {
                return Result.failure(IllegalArgumentException(ManualEntryError.INVALID_WORDS.name))
            }
            if (words > MAX_WORDS) {
                return Result.failure(IllegalArgumentException(ManualEntryError.WORDS_TOO_LARGE.name))
            }
            if (seconds == 0L && words == 0L) {
                return Result.failure(IllegalArgumentException(ManualEntryError.INVALID_SECONDS.name))
            }
            return Result.success(
                ManualStatEntry(
                    key = key?.takeIf { it.isNotBlank() } ?: "m-$nowMillis",
                    day = day.trim(),
                    seconds = seconds,
                    words = words,
                    bookKey = bookKey?.takeIf { it.isNotBlank() },
                    note = note?.take(MAX_NOTE_CHARS),
                ),
            )
        }
    }
}

/**
 * Manual-entry accounting over [ManualStatsStore]: add/remove/list, with the
 * desktop's 2000-entry cap keeping the most recent (by insert order).
 */
class ManualStatsRepository(private val store: ManualStatsStore) {

    /** Desktop `MAX_MANUAL_ENTRIES` — the list is trimmed from the front. */
    companion object {
        const val MAX_ENTRIES: Int = 2_000
    }

    /** @throws IllegalArgumentException with a [ManualEntryError] code name. */
    suspend fun add(
        day: String,
        seconds: Long,
        words: Long,
        bookKey: String? = null,
        note: String? = null,
        nowMillis: Long = System.currentTimeMillis(),
    ): ManualStatEntry {
        // Keys default to `m-<timestamp>`: bump the timestamp on collision so rapid
        // consecutive inserts (e.g. batch import) never overwrite earlier rows.
        val existingKeys = store.loadAll().mapTo(HashSet()) { it.key }
        var stamp = nowMillis
        var entry = ManualStatEntry.validate(day, seconds, words, bookKey, note, nowMillis = stamp)
            .getOrThrow()
        while (entry.key in existingKeys) {
            stamp += 1L
            entry = ManualStatEntry.validate(day, seconds, words, bookKey, note, nowMillis = stamp)
                .getOrThrow()
        }
        store.upsert(entry.toEntity())
        trimIfNeeded()
        return entry
    }

    suspend fun remove(key: String) = store.deleteByKey(key)

    suspend fun all(): List<ManualStatsEntity> = store.loadAll()

    /**
     * Desktop `mergeManualIntoDayMap`: manual entries are ADDED to the
     * engine-derived per-day totals (seconds + words), keyed by `YYYY-MM-DD`.
     */
    suspend fun mergedInto(
        secondsByDay: Map<IsoDay, Long>,
        wordsByDay: Map<IsoDay, Long>,
    ): Pair<Map<IsoDay, Long>, Map<IsoDay, Long>> {
        val outSeconds = LinkedHashMap(secondsByDay)
        val outWords = LinkedHashMap(wordsByDay)
        for (row in store.loadAll()) {
            val day = IsoDay.parse(row.day)
            outSeconds[day] = (outSeconds[day] ?: 0L) + row.seconds
            outWords[day] = (outWords[day] ?: 0L) + row.words
        }
        return outSeconds to outWords
    }

    private suspend fun trimIfNeeded() {
        val rows = store.loadAll()
        if (rows.size <= MAX_ENTRIES) return
        // Rows come back day-sorted; the oldest (front) are the ones to drop.
        rows.take(rows.size - MAX_ENTRIES).forEach { store.deleteByKey(it.key) }
    }
}
