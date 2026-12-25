package com.koodoreader.reader.shell

import android.content.Context
import android.content.SharedPreferences
import com.koodoreader.core.data.entity.BookmarkEntity
import com.koodoreader.core.data.entity.NoteEntity
import com.koodoreader.core.sync.AnnotationSnapshot
import com.koodoreader.core.sync.BookmarkSnapshot
import com.koodoreader.reader.shell.org.KvCodec
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Pure-Kotlin tombstone pruning, LWW clock tracking and content hashing for
 * [SyncTombstoneStore]. No Android types are touched here so plain-JVM unit
 * tests exercise the exact production algorithms.
 */
internal object SyncTombstoneLogic {

    const val TOMBSTONE_TTL_MS: Long = 90L * 24L * 60L * 60L * 1000L // 90 days
    const val MAX_TOMBSTONES: Int = 20_000
    const val MAX_CLOCK_ENTRIES: Int = 50_000

    data class ClockUpdate(
        val updatedAt: Map<String, Long>,
        val hashes: Map<String, String>,
    )

    /** Drops tombstones older than [maxAgeMillis] and caps count to [maxEntries]. */
    fun pruneTombstones(
        map: Map<String, Long>,
        now: Long,
        maxEntries: Int = MAX_TOMBSTONES,
        maxAgeMillis: Long = TOMBSTONE_TTL_MS,
    ): Map<String, Long> {
        if (map.isEmpty()) return emptyMap()
        val cutoff = if (maxAgeMillis > 0L && now > 0L) now - maxAgeMillis else Long.MIN_VALUE
        val alive = map.filter { (k, v) -> k.isNotBlank() && v >= cutoff }
        if (alive.size <= maxEntries) return LinkedHashMap(alive)
        return alive.entries
            .sortedByDescending { it.value }
            .take(maxEntries)
            .associateTo(LinkedHashMap()) { it.key to it.value }
    }

    fun recordTombstones(
        current: Map<String, Long>,
        keys: Collection<String>,
        now: Long,
    ): Map<String, Long> {
        val clean = keys.filter { it.isNotBlank() }
        if (clean.isEmpty()) return current
        val next = LinkedHashMap(current)
        for (k in clean) {
            // Never move an existing tombstone backwards (clock-skew safe).
            next[k] = maxOf(next[k] ?: Long.MIN_VALUE, now)
        }
        return pruneTombstones(next, now)
    }

    /**
     * Atomically merges [keep] tombstones and removes [clearIfNotNewer] entries
     * from [current] — only clearing a tombstone if the stored timestamp is not
     * newer than the timestamp observed during the merge (a concurrent new local
     * deletion during network IO is never wiped).
     */
    fun mergeTombstoneMaps(
        current: Map<String, Long>,
        keep: Map<String, Long>,
        clearIfNotNewer: Map<String, Long>,
        now: Long,
    ): Map<String, Long> {
        val out = LinkedHashMap(current)
        for ((k, observedAt) in clearIfNotNewer) {
            val stored = out[k]
            if (stored != null && stored <= observedAt) out.remove(k)
        }
        for ((k, ts) in keep) {
            if (k.isBlank()) continue
            out[k] = maxOf(out[k] ?: Long.MIN_VALUE, ts)
        }
        return pruneTombstones(out, now)
    }

    /**
     * Content-hash clock tracker: local note/bookmark edits do not update Room's
     * `date` column and there is no `updatedAt` column, so modification time is
     * derived by comparing content hashes against the last observed hashes.
     *
     * - Unchanged hash keeps its previous `updatedAt` (never `now` on every build!).
     - Changed hash bumps `updatedAt` to `max(now, prevAt + 1)` (strictly monotonic).
     * - First observation uses a stable source (`date` epoch, or 0) so two peers
     *   holding the same unmodified row compute the same timestamp.
     * Existing entries for keys not in [currentHashes] are preserved (last known
     * modified time of deleted rows still helps tombstone comparisons).
     */
    fun trackContentClocks(
        previousUpdatedAt: Map<String, Long>,
        previousHashes: Map<String, String>,
        currentHashes: Map<String, String>,
        fallbackCreatedAt: Map<String, Long> = emptyMap(),
        now: Long,
        maxEntries: Int = MAX_CLOCK_ENTRIES,
    ): ClockUpdate {
        val outAt = LinkedHashMap(previousUpdatedAt)
        val outHash = LinkedHashMap(previousHashes)
        for ((key, hash) in currentHashes) {
            if (key.isBlank()) continue
            val prevHash = previousHashes[key]
            val prevAt = previousUpdatedAt[key]
            outAt[key] = when {
                prevHash == null || prevAt == null ->
                    fallbackCreatedAt[key]?.takeIf { it > 0L } ?: 0L
                prevHash != hash -> maxOf(now, prevAt + 1L)
                else -> prevAt
            }
            outHash[key] = hash
        }
        if (outAt.size > maxEntries) {
            val ordered = outAt.entries.sortedWith(
                compareByDescending<Map.Entry<String, Long>> { it.key in currentHashes }
                    .thenByDescending { it.value },
            )
            val keptAt = LinkedHashMap<String, Long>()
            val keptHash = LinkedHashMap<String, String>()
            for (e in ordered.take(maxEntries)) {
                keptAt[e.key] = e.value
                keptHash[e.key] = outHash[e.key].orEmpty()
            }
            return ClockUpdate(keptAt, keptHash)
        }
        return ClockUpdate(outAt, outHash)
    }

    fun setClockEntries(
        currentUpdatedAt: Map<String, Long>,
        currentHashes: Map<String, String>,
        updatedAt: Map<String, Long>,
        hashes: Map<String, String>,
        maxEntries: Int = MAX_CLOCK_ENTRIES,
    ): ClockUpdate {
        val outAt = LinkedHashMap(currentUpdatedAt)
        val outHash = LinkedHashMap(currentHashes)
        for ((k, ts) in updatedAt) {
            if (k.isBlank()) continue
            outAt[k] = ts
        }
        for ((k, h) in hashes) {
            if (k.isBlank()) continue
            outHash[k] = h
        }
        // Drop hash-only orphans without timestamps.
        outHash.keys.retainAll(outAt.keys)
        if (outAt.size <= maxEntries) return ClockUpdate(outAt, outHash)
        val kept = outAt.entries.sortedByDescending { it.value }.take(maxEntries).map { it.key }.toSet()
        outAt.keys.retainAll(kept)
        outHash.keys.retainAll(kept)
        return ClockUpdate(outAt, outHash)
    }

    fun encodeTimestamps(map: Map<String, Long>): String =
        KvCodec.encodeStringMap(map.mapValues { it.value.toString() })

    fun decodeTimestamps(raw: String?): Map<String, Long> {
        if (raw.isNullOrEmpty()) return emptyMap()
        return runCatching {
            val out = LinkedHashMap<String, Long>()
            for ((k, v) in KvCodec.decodeStringMap(raw)) {
                val ts = v.toLongOrNull() ?: continue
                out[k] = ts
            }
            out
        }.getOrDefault(emptyMap())
    }

    fun encodeStrings(map: Map<String, String>): String = KvCodec.encodeStringMap(map)

    fun decodeStrings(raw: String?): Map<String, String> {
        if (raw.isNullOrEmpty()) return emptyMap()
        return runCatching { KvCodec.decodeStringMap(raw) }.getOrDefault(emptyMap())
    }

    /** 64-bit FNV-1a, deterministic across JVM/Android processes. */
    fun fnv1aHex(raw: String): String {
        var h = 0xcbf29ce484222325uL.toLong()
        val bytes = raw.toByteArray(Charsets.UTF_8)
        for (b in bytes) {
            h = h xor (b.toLong() and 0xFFL)
            h *= 0x100000001b3L
        }
        return h.toULong().toString(16).padStart(16, '0')
    }

    private fun canonicalField(value: String?): String =
        if (value == null) "-1:" else "${value.length}:$value"

    private fun canonicalTag(tag: String?): String {
        val t = tag?.trim().orEmpty()
        return if (t.isEmpty() || t == "[]") "" else t
    }

    /** Canonical content string excluding `updatedAt` (for deterministic tie-breaks). */
    fun annotationContentString(a: AnnotationSnapshot): String = listOf(
        a.key,
        a.bookKey,
        a.chapter,
        a.text,
        a.notes,
        a.color?.toString(),
        a.cfi,
        a.percentage,
        a.date,
        a.chapterIndex?.toString(),
        a.range,
        canonicalTag(a.tag),
    ).joinToString("") { canonicalField(it) }

    fun bookmarkContentString(b: BookmarkSnapshot): String = listOf(
        b.key,
        b.bookKey,
        b.cfi,
        b.label,
        b.percentage,
        b.chapter,
    ).joinToString("") { canonicalField(it) }

    fun annotationHashOfEntity(n: NoteEntity): String = annotationContentHash(
        AnnotationSnapshot(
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
        ),
    )

    fun bookmarkHashOfEntity(b: BookmarkEntity): String = bookmarkContentHash(
        BookmarkSnapshot(
            key = b.key,
            bookKey = b.bookKey,
            cfi = b.cfi,
            label = b.label,
            percentage = b.percentage,
            chapter = b.chapter,
        ),
    )

    fun annotationContentHash(a: AnnotationSnapshot): String =
        fnv1aHex(annotationContentString(a))

    fun bookmarkContentHash(b: BookmarkSnapshot): String =
        fnv1aHex(bookmarkContentString(b))

    /**
     * Lenient parse of `notes.date` into epoch millis. Always interprets wall time
     * in UTC so two devices in different timezones derive the SAME timestamp for
     * the same `date` string.
     */
    fun parseDateEpoch(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        var s = raw.trim()
        if (s.startsWith("\"") && s.endsWith("\"") && s.length >= 2) {
            s = s.substring(1, s.length - 1).trim()
        }
        if (s.isEmpty()) return null
        if (s.all { it.isDigit() || it == '-' }) {
            val numeric = s.toLongOrNull()
            if (numeric != null && numeric > 0L) {
                if (s.length <= 11 && numeric < 100_000_000_000L) return numeric * 1000L
                if (s.length >= 12) return numeric
            }
        }
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd",
        )
        for (p in patterns) {
            val parsed = runCatching {
                val f = SimpleDateFormat(p, Locale.US)
                f.isLenient = false
                f.timeZone = TimeZone.getTimeZone("UTC")
                f.parse(s)?.time
            }.getOrNull()
            if (parsed != null && parsed > 0L) return parsed
        }
        return null
    }
}

/**
 * Storage abstraction used by [SyncSnapshotBuilder] so tombstone and LWW clock
 * logic can be exercised on the JVM without SharedPreferences.
 */
internal interface SyncTombstoneBackend {
    fun noteTombstones(): Map<String, Long>
    fun bookmarkTombstones(): Map<String, Long>
    fun noteUpdatedAt(): Map<String, Long>
    fun bookmarkUpdatedAt(): Map<String, Long>
    fun recordDeletedNoteKeys(keys: Collection<String>)
    fun recordDeletedBookmarkKeys(keys: Collection<String>)
    fun recordNoteTombstones(entries: Map<String, Long>)
    fun recordBookmarkTombstones(entries: Map<String, Long>)
    fun clearNoteTombstones(keys: Collection<String>)
    fun clearBookmarkTombstones(keys: Collection<String>)
    fun mergeNoteTombstones(keep: Map<String, Long>, clearIfNotNewer: Map<String, Long>)
    fun mergeBookmarkTombstones(keep: Map<String, Long>, clearIfNotNewer: Map<String, Long>)
    fun observeLocalNoteClocks(rows: List<NoteEntity>, now: Long): Map<String, Long>
    fun observeLocalBookmarkClocks(rows: List<BookmarkEntity>, now: Long): Map<String, Long>
    fun setNoteClocks(updatedAt: Map<String, Long>, hashes: Map<String, String>)
    fun setBookmarkClocks(updatedAt: Map<String, Long>, hashes: Map<String, String>)
}

/** Pure-Kotlin in-memory implementation sharing [SyncTombstoneLogic] with the SP store. */
internal class InMemorySyncTombstoneStore(
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
) : SyncTombstoneBackend {
    private var noteTombs = mapOf<String, Long>()
    private var bookmarkTombs = mapOf<String, Long>()
    private var noteAt = mapOf<String, Long>()
    private var noteHash = mapOf<String, String>()
    private var bmAt = mapOf<String, Long>()
    private var bmHash = mapOf<String, String>()

    override fun noteTombstones(): Map<String, Long> {
        noteTombs = SyncTombstoneLogic.pruneTombstones(noteTombs, nowProvider())
        return noteTombs
    }

    override fun bookmarkTombstones(): Map<String, Long> {
        bookmarkTombs = SyncTombstoneLogic.pruneTombstones(bookmarkTombs, nowProvider())
        return bookmarkTombs
    }

    override fun noteUpdatedAt(): Map<String, Long> = noteAt
    override fun bookmarkUpdatedAt(): Map<String, Long> = bmAt

    override fun recordDeletedNoteKeys(keys: Collection<String>) {
        noteTombs = SyncTombstoneLogic.recordTombstones(noteTombs, keys, nowProvider())
    }

    override fun recordDeletedBookmarkKeys(keys: Collection<String>) {
        bookmarkTombs = SyncTombstoneLogic.recordTombstones(bookmarkTombs, keys, nowProvider())
    }

    override fun recordNoteTombstones(entries: Map<String, Long>) {
        val clean = entries.filterKeys { it.isNotBlank() }
        if (clean.isEmpty()) return
        noteTombs = SyncTombstoneLogic.mergeTombstoneMaps(noteTombs, clean, emptyMap(), nowProvider())
    }

    override fun recordBookmarkTombstones(entries: Map<String, Long>) {
        val clean = entries.filterKeys { it.isNotBlank() }
        if (clean.isEmpty()) return
        bookmarkTombs = SyncTombstoneLogic.mergeTombstoneMaps(bookmarkTombs, clean, emptyMap(), nowProvider())
    }

    override fun clearNoteTombstones(keys: Collection<String>) {
        if (keys.isEmpty()) return
        noteTombs = noteTombs - keys.toSet()
    }

    override fun clearBookmarkTombstones(keys: Collection<String>) {
        if (keys.isEmpty()) return
        bookmarkTombs = bookmarkTombs - keys.toSet()
    }

    override fun mergeNoteTombstones(keep: Map<String, Long>, clearIfNotNewer: Map<String, Long>) {
        noteTombs = SyncTombstoneLogic.mergeTombstoneMaps(noteTombs, keep, clearIfNotNewer, nowProvider())
    }

    override fun mergeBookmarkTombstones(keep: Map<String, Long>, clearIfNotNewer: Map<String, Long>) {
        bookmarkTombs = SyncTombstoneLogic.mergeTombstoneMaps(bookmarkTombs, keep, clearIfNotNewer, nowProvider())
    }

    override fun observeLocalNoteClocks(rows: List<NoteEntity>, now: Long): Map<String, Long> {
        val current = rows.associate { it.key to SyncTombstoneLogic.annotationHashOfEntity(it) }
        val fallback = rows.associate { it.key to (SyncTombstoneLogic.parseDateEpoch(it.date) ?: 0L) }
        val update = SyncTombstoneLogic.trackContentClocks(noteAt, noteHash, current, fallback, now)
        noteAt = update.updatedAt
        noteHash = update.hashes
        return rows.associate { it.key to noteAt.getValue(it.key) }
    }

    override fun observeLocalBookmarkClocks(rows: List<BookmarkEntity>, now: Long): Map<String, Long> {
        val current = rows.associate { it.key to SyncTombstoneLogic.bookmarkHashOfEntity(it) }
        val update = SyncTombstoneLogic.trackContentClocks(bmAt, bmHash, current, emptyMap(), now)
        bmAt = update.updatedAt
        bmHash = update.hashes
        return rows.associate { it.key to bmAt.getValue(it.key) }
    }

    override fun setNoteClocks(updatedAt: Map<String, Long>, hashes: Map<String, String>) {
        val u = SyncTombstoneLogic.setClockEntries(noteAt, noteHash, updatedAt, hashes)
        noteAt = u.updatedAt
        noteHash = u.hashes
    }

    override fun setBookmarkClocks(updatedAt: Map<String, Long>, hashes: Map<String, String>) {
        val u = SyncTombstoneLogic.setClockEntries(bmAt, bmHash, updatedAt, hashes)
        bmAt = u.updatedAt
        bmHash = u.hashes
    }
}

/**
 * Persistent tombstones for deleted notes/bookmarks plus content-hash modification
 * clocks (notes/bookmarks tables have no `updatedAt` column and schema.lock is frozen).
 *
 * Tombstones live for 90 days (capped at 20,000 entries) and are re-uploaded on
 * every push so devices that were offline when the deletion happened still learn
 * about it and cannot resurrect deleted rows.
 */
class SyncTombstoneStore private constructor(
    context: Context,
) : SyncTombstoneBackend {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    @Synchronized override fun noteTombstones(): Map<String, Long> {
        val raw = readTimestamps(KEY_NOTE_TOMB)
        val pruned = SyncTombstoneLogic.pruneTombstones(raw, System.currentTimeMillis())
        if (pruned.size != raw.size) writeTimestamps(KEY_NOTE_TOMB, pruned)
        return pruned
    }

    @Synchronized override fun bookmarkTombstones(): Map<String, Long> {
        val raw = readTimestamps(KEY_BM_TOMB)
        val pruned = SyncTombstoneLogic.pruneTombstones(raw, System.currentTimeMillis())
        if (pruned.size != raw.size) writeTimestamps(KEY_BM_TOMB, pruned)
        return pruned
    }

    @Synchronized override fun noteUpdatedAt(): Map<String, Long> = readTimestamps(KEY_NOTE_AT)

    @Synchronized override fun bookmarkUpdatedAt(): Map<String, Long> = readTimestamps(KEY_BM_AT)

    @Synchronized
    override fun recordDeletedNoteKeys(keys: Collection<String>) {
        if (keys.isEmpty()) return
        val next = SyncTombstoneLogic.recordTombstones(readTimestamps(KEY_NOTE_TOMB), keys, System.currentTimeMillis())
        writeTimestamps(KEY_NOTE_TOMB, next)
    }

    @Synchronized
    override fun recordDeletedBookmarkKeys(keys: Collection<String>) {
        if (keys.isEmpty()) return
        val next = SyncTombstoneLogic.recordTombstones(readTimestamps(KEY_BM_TOMB), keys, System.currentTimeMillis())
        writeTimestamps(KEY_BM_TOMB, next)
    }

    @Synchronized
    override fun recordNoteTombstones(entries: Map<String, Long>) {
        if (entries.isEmpty()) return
        val next = SyncTombstoneLogic.mergeTombstoneMaps(readTimestamps(KEY_NOTE_TOMB), entries, emptyMap(), System.currentTimeMillis())
        writeTimestamps(KEY_NOTE_TOMB, next)
    }

    @Synchronized
    override fun recordBookmarkTombstones(entries: Map<String, Long>) {
        if (entries.isEmpty()) return
        val next = SyncTombstoneLogic.mergeTombstoneMaps(readTimestamps(KEY_BM_TOMB), entries, emptyMap(), System.currentTimeMillis())
        writeTimestamps(KEY_BM_TOMB, next)
    }

    @Synchronized
    override fun clearNoteTombstones(keys: Collection<String>) {
        if (keys.isEmpty()) return
        val current = readTimestamps(KEY_NOTE_TOMB).toMutableMap()
        keys.forEach { current.remove(it) }
        writeTimestamps(KEY_NOTE_TOMB, current)
    }

    @Synchronized
    override fun clearBookmarkTombstones(keys: Collection<String>) {
        if (keys.isEmpty()) return
        val current = readTimestamps(KEY_BM_TOMB).toMutableMap()
        keys.forEach { current.remove(it) }
        writeTimestamps(KEY_BM_TOMB, current)
    }

    @Synchronized
    override fun mergeNoteTombstones(keep: Map<String, Long>, clearIfNotNewer: Map<String, Long>) {
        val next = SyncTombstoneLogic.mergeTombstoneMaps(
            readTimestamps(KEY_NOTE_TOMB), keep, clearIfNotNewer, System.currentTimeMillis(),
        )
        writeTimestamps(KEY_NOTE_TOMB, next)
    }

    @Synchronized
    override fun mergeBookmarkTombstones(keep: Map<String, Long>, clearIfNotNewer: Map<String, Long>) {
        val next = SyncTombstoneLogic.mergeTombstoneMaps(
            readTimestamps(KEY_BM_TOMB), keep, clearIfNotNewer, System.currentTimeMillis(),
        )
        writeTimestamps(KEY_BM_TOMB, next)
    }

    @Synchronized
    override fun observeLocalNoteClocks(rows: List<NoteEntity>, now: Long): Map<String, Long> {
        val prevAt = readTimestamps(KEY_NOTE_AT)
        val prevHash = readStrings(KEY_NOTE_HASH)
        val current = LinkedHashMap<String, String>()
        val fallback = LinkedHashMap<String, Long>()
        for (r in rows) {
            current[r.key] = SyncTombstoneLogic.annotationHashOfEntity(r)
            fallback[r.key] = SyncTombstoneLogic.parseDateEpoch(r.date) ?: 0L
        }
        val update = SyncTombstoneLogic.trackContentClocks(prevAt, prevHash, current, fallback, now)
        writeTimestamps(KEY_NOTE_AT, update.updatedAt)
        writeStrings(KEY_NOTE_HASH, update.hashes)
        return rows.associate { it.key to update.updatedAt.getValue(it.key) }
    }

    @Synchronized
    override fun observeLocalBookmarkClocks(rows: List<BookmarkEntity>, now: Long): Map<String, Long> {
        val prevAt = readTimestamps(KEY_BM_AT)
        val prevHash = readStrings(KEY_BM_HASH)
        val current = LinkedHashMap<String, String>()
        for (r in rows) current[r.key] = SyncTombstoneLogic.bookmarkHashOfEntity(r)
        val update = SyncTombstoneLogic.trackContentClocks(prevAt, prevHash, current, emptyMap(), now)
        writeTimestamps(KEY_BM_AT, update.updatedAt)
        writeStrings(KEY_BM_HASH, update.hashes)
        return rows.associate { it.key to update.updatedAt.getValue(it.key) }
    }

    @Synchronized
    override fun setNoteClocks(updatedAt: Map<String, Long>, hashes: Map<String, String>) {
        val u = SyncTombstoneLogic.setClockEntries(readTimestamps(KEY_NOTE_AT), readStrings(KEY_NOTE_HASH), updatedAt, hashes)
        writeTimestamps(KEY_NOTE_AT, u.updatedAt)
        writeStrings(KEY_NOTE_HASH, u.hashes)
    }

    @Synchronized
    override fun setBookmarkClocks(updatedAt: Map<String, Long>, hashes: Map<String, String>) {
        val u = SyncTombstoneLogic.setClockEntries(readTimestamps(KEY_BM_AT), readStrings(KEY_BM_HASH), updatedAt, hashes)
        writeTimestamps(KEY_BM_AT, u.updatedAt)
        writeStrings(KEY_BM_HASH, u.hashes)
    }

    private fun readTimestamps(key: String): Map<String, Long> =
        runCatching { SyncTombstoneLogic.decodeTimestamps(sp.getString(key, null)) }.getOrDefault(emptyMap())

    private fun writeTimestamps(key: String, map: Map<String, Long>) {
        runCatching { sp.edit().putString(key, SyncTombstoneLogic.encodeTimestamps(map)).apply() }
    }

    private fun readStrings(key: String): Map<String, String> =
        runCatching { SyncTombstoneLogic.decodeStrings(sp.getString(key, null)) }.getOrDefault(emptyMap())

    private fun writeStrings(key: String, map: Map<String, String>) {
        runCatching { sp.edit().putString(key, SyncTombstoneLogic.encodeStrings(map)).apply() }
    }

    companion object {
        private const val FILE_NAME = "sync_tombstones"
        private const val KEY_NOTE_TOMB = "note_deleted"
        private const val KEY_BM_TOMB = "bookmark_deleted"
        private const val KEY_NOTE_AT = "note_updated_at"
        private const val KEY_BM_AT = "bookmark_updated_at"
        private const val KEY_NOTE_HASH = "note_hashes"
        private const val KEY_BM_HASH = "bookmark_hashes"

        @Volatile
        private var instance: SyncTombstoneStore? = null

        @JvmStatic
        fun get(context: Context): SyncTombstoneStore =
            instance ?: synchronized(this) {
                instance ?: SyncTombstoneStore(context.applicationContext).also { instance = it }
            }
    }
}
