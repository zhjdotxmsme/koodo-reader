package com.koodoreader.reader.shell

import com.koodoreader.core.data.KoodoDatabase
import com.koodoreader.core.data.entity.BookmarkEntity
import com.koodoreader.core.data.entity.NoteEntity
import com.koodoreader.core.sync.AnnotationSnapshot
import com.koodoreader.core.sync.BookSnapshot
import com.koodoreader.core.sync.BookmarkSnapshot
import com.koodoreader.core.sync.ProgressSnapshot
import com.koodoreader.core.sync.ReadingSessionSnapshot
import com.koodoreader.core.sync.SyncSnapshot
import com.koodoreader.core.sync.SyncVersionException
import com.koodoreader.engine.annotate.JsonValue
import com.koodoreader.engine.annotate.asString
import com.koodoreader.engine.annotate.parseJson
import com.koodoreader.engine.annotate.toJsonString
import kotlinx.coroutines.flow.first

/** Room → [SyncSnapshot] for [com.koodoreader.core.sync.SyncCoordinator] transports. */
object SyncSnapshotBuilder {

    /** What a pull actually changed on this device. */
    data class ApplyReport(
        val progressApplied: Int = 0,
        val notesAdded: Int = 0,
        val notesKept: Int = 0,
        val bookmarksAdded: Int = 0,
        val bookmarksKept: Int = 0,
    )

    suspend fun build(
        db: KoodoDatabase,
        progress: ReaderProgressPrefs,
        settings: Map<String, String>,
    ): SyncSnapshot {
        val books = db.bookDao().observeAll().first()
        val notes = db.noteDao().observeAll().first()
        val bookmarks = db.bookmarkDao().observeAll().first()
        return SyncSnapshot(
            books = books.map {
                BookSnapshot(it.key, it.name, it.author, it.md5, it.format)
            },
            progress = progressRows(db, progress),
            annotations = notes.map { noteToAnnotationSnapshot(it) },
            bookmarks = bookmarks.map { bookmarkToBookmarkSnapshot(it) },
            settings = settings,
        )
    }

    /**
     * The device's reading positions, stamped with their last write time.
     *
     * The timestamp is what lets [com.koodoreader.core.sync.SyncMerge] tell a
     * stale remote row from a genuinely newer one; without it a pull can only
     * move forwards.
     */
    suspend fun progressRows(
        db: KoodoDatabase,
        progress: ReaderProgressPrefs,
    ): List<ProgressSnapshot> =
        db.bookDao().observeAll().first().mapNotNull { book ->
            val cfi = progress.cfiOf(book.key) ?: return@mapNotNull null
            ProgressSnapshot(
                bookKey = book.key,
                cfi = cfi,
                fraction = progress.fractionOf(book.key),
                updatedAt = progress.updatedAtOf(book.key),
            )
        }

    /**
     * Encode a snapshot to the version-1 JSON wire format, including the
     * optional annotation/bookmark fields added after the original codec.
     *
     * The app only encodes/decodes sync snapshots through this object (see
     * `BackupViewModel` and `SyncAutoController`); `core/sync`'s legacy
     * hand-written `SyncSnapshotCodec` is outside this change's file boundary
     * and would silently drop the newer DTO fields. Encoding here uses the
     * `engine.annotate` JSON writer (full string escaping, null optional fields
     * omitted just like the legacy `optStr`) and keeps `"version":1` first, so
     * older peers' `SyncSnapshotCodec.decode` still reads every shared field
     * and ignores the new keys.
     */
    fun encode(snapshot: SyncSnapshot): ByteArray =
        toJsonString(snapshotToJson(snapshot)).toByteArray(Charsets.UTF_8)

    /** Decode both current extended snapshots and legacy `SyncSnapshotCodec` JSON. */
    fun decode(bytes: ByteArray): SyncSnapshot =
        readSnapshotFromJson(bytes.decodeToString())

    /**
     * Applies the rows chosen by the merge plan.
     *
     * Call-chain check: `apply` is the **pull (remote → local Room)** direction
     * (`snapshot` is the downloaded remote snapshot; `rows` is only the
     * pre-resolved *progress* list from `SyncMerge.planProgress`). `SyncMerge`
     * does not resolve note/bookmark conflicts and Room `notes`/`bookmarks`
     * have no `updatedAt` column, so `row` is NOT an arbitrated LWW winner.
     * Overwriting existing rows with `row` would clobber unsynced local edits.
     *
     * Policy for existing keys: local-first, filling fields local never had
     * (null/blank), with `null` vs `""` aligned for `notes` — an explicit empty
     * string `""` (user cleared the note body to empty text) is kept rather
     * than resurrecting stale remote text, while `null` (never had a body)
     * is filled from the snapshot.
     *
     * @param rows progress rows to write (already resolved by the caller).
     * @param now fallback timestamp for peers that predate the timestamp field.
     */
    suspend fun apply(
        db: KoodoDatabase,
        snapshot: SyncSnapshot,
        progress: ReaderProgressPrefs,
        rows: List<ProgressSnapshot>,
        now: Long = System.currentTimeMillis(),
    ): ApplyReport {
        var progressApplied = 0
        rows.forEach { row ->
            val cfi = row.cfi ?: return@forEach
            if (row.bookKey.isBlank()) return@forEach
            progress.save(
                bookKey = row.bookKey,
                cfi = cfi,
                fraction = row.fraction ?: 0.0,
                updatedAt = row.updatedAt ?: now,
            )
            progressApplied++
        }

        val existingNotes = db.noteDao().observeAll().first().associateBy { it.key }
        var notesAdded = 0
        var notesKept = 0
        snapshot.annotations.forEach { row ->
            val current = existingNotes[row.key]
            if (current == null) {
                db.noteDao().upsert(snapshotToNoteEntity(row))
                notesAdded++
            } else {
                val merged = mergeNoteEntity(current, row)
                if (merged != current) db.noteDao().upsert(merged) else notesKept++
            }
        }

        val existingBookmarks = db.bookmarkDao().observeAll().first().associateBy { it.key }
        var bookmarksAdded = 0
        var bookmarksKept = 0
        snapshot.bookmarks.forEach { row ->
            val current = existingBookmarks[row.key]
            if (current == null) {
                db.bookmarkDao().upsert(snapshotToBookmarkEntity(row))
                bookmarksAdded++
            } else {
                val merged = mergeBookmarkEntity(current, row)
                if (merged != current) db.bookmarkDao().upsert(merged) else bookmarksKept++
            }
        }

        return ApplyReport(
            progressApplied = progressApplied,
            notesAdded = notesAdded,
            notesKept = notesKept,
            bookmarksAdded = bookmarksAdded,
            bookmarksKept = bookmarksKept,
        )
    }

    // ----------------------------------------------------- pure row mappers

    internal fun noteToAnnotationSnapshot(n: NoteEntity): AnnotationSnapshot = AnnotationSnapshot(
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
    )

    internal fun bookmarkToBookmarkSnapshot(b: BookmarkEntity): BookmarkSnapshot = BookmarkSnapshot(
        key = b.key,
        bookKey = b.bookKey,
        cfi = b.cfi,
        label = b.label,
        percentage = b.percentage,
        chapter = b.chapter,
    )

    internal fun snapshotToNoteEntity(row: AnnotationSnapshot): NoteEntity = NoteEntity(
        key = row.key,
        bookKey = row.bookKey.orEmpty(),
        date = row.date,
        chapter = row.chapter,
        chapterIndex = row.chapterIndex,
        text = row.text,
        cfi = row.cfi,
        range = row.range,
        notes = row.notes,
        percentage = row.percentage,
        color = row.color,
        tag = normalizeTagColumn(row.tag),
    )

    internal fun snapshotToBookmarkEntity(row: BookmarkSnapshot): BookmarkEntity = BookmarkEntity(
        key = row.key,
        bookKey = row.bookKey.orEmpty(),
        chapter = row.chapter ?: row.label,
        cfi = row.cfi,
        label = row.label,
        percentage = row.percentage,
    )

    internal fun mergeNoteEntity(current: NoteEntity, row: AnnotationSnapshot): NoteEntity = current.copy(
        chapter = current.chapter?.takeIf { it.isNotBlank() } ?: row.chapter,
        text = current.text?.takeIf { it.isNotBlank() } ?: row.text,
        cfi = current.cfi?.takeIf { it.isNotBlank() } ?: row.cfi,
        // `""` is an explicit clear; only fill when local never had a body (`null`).
        notes = current.notes ?: row.notes,
        percentage = current.percentage?.takeIf { it.isNotBlank() } ?: row.percentage,
        color = current.color ?: row.color,
        date = current.date?.takeIf { it.isNotBlank() } ?: row.date,
        chapterIndex = current.chapterIndex ?: row.chapterIndex,
        range = current.range?.takeIf { it.isNotBlank() } ?: row.range,
        tag = current.tag?.takeIf { it.isNotBlank() } ?: row.tag,
    )

    internal fun mergeBookmarkEntity(current: BookmarkEntity, row: BookmarkSnapshot): BookmarkEntity = current.copy(
        label = current.label ?: row.label,
        cfi = current.cfi?.takeIf { it.isNotBlank() } ?: row.cfi,
        chapter = current.chapter?.takeIf { it.isNotBlank() } ?: row.chapter,
        percentage = current.percentage?.takeIf { it.isNotBlank() } ?: row.percentage,
    )

    /** Canonical Room tag column: JSON array string, or null when empty (NoteTags parity). */
    private fun normalizeTagColumn(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        val fromJson: List<String>? = if (trimmed.startsWith("[")) {
            val arr = runCatching { parseJson(trimmed) as? JsonValue.JsonArray }.getOrNull()
            arr?.items?.mapNotNull { it.asString() }
        } else {
            null
        }
        val tags = (fromJson ?: trimmed.split(","))
            .map { it.trim().removeSurrounding("\"").trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        return if (tags.isEmpty()) null else toJsonString(JsonValue.stringArray(tags))
    }

    // ------------------------------------------------------- JSON wire codec

    private fun snapshotToJson(snapshot: SyncSnapshot): JsonValue.JsonObject {
        val root = LinkedHashMap<String, JsonValue>()
        root["version"] = JsonValue.of(snapshot.version)
        root["books"] = JsonValue.JsonArray(snapshot.books.map { b ->
            val m = LinkedHashMap<String, JsonValue>()
            m["bookKey"] = JsonValue.of(b.bookKey)
            m.optStr("name", b.name)
            m.optStr("author", b.author)
            m.optStr("md5", b.md5)
            m.optStr("format", b.format)
            JsonValue.JsonObject(m)
        })
        root["progress"] = JsonValue.JsonArray(snapshot.progress.map { p ->
            val m = LinkedHashMap<String, JsonValue>()
            m["bookKey"] = JsonValue.of(p.bookKey)
            m.optStr("cfi", p.cfi)
            m.optDouble("fraction", p.fraction)
            m.optLong("updatedAt", p.updatedAt)
            JsonValue.JsonObject(m)
        })
        root["annotations"] = JsonValue.JsonArray(snapshot.annotations.map { a ->
            val m = LinkedHashMap<String, JsonValue>()
            m["key"] = JsonValue.of(a.key)
            m.optStr("bookKey", a.bookKey)
            m.optStr("chapter", a.chapter)
            m.optStr("text", a.text)
            m.optStr("notes", a.notes)
            m.optLong("color", a.color)
            m.optStr("cfi", a.cfi)
            m.optStr("percentage", a.percentage)
            m.optStr("date", a.date)
            m.optLong("chapterIndex", a.chapterIndex)
            m.optStr("range", a.range)
            m.optStr("tag", a.tag)
            JsonValue.JsonObject(m)
        })
        root["bookmarks"] = JsonValue.JsonArray(snapshot.bookmarks.map { b ->
            val m = LinkedHashMap<String, JsonValue>()
            m["key"] = JsonValue.of(b.key)
            m.optStr("bookKey", b.bookKey)
            m.optStr("cfi", b.cfi)
            m.optStr("label", b.label)
            m.optStr("percentage", b.percentage)
            m.optStr("chapter", b.chapter)
            JsonValue.JsonObject(m)
        })
        val settings = LinkedHashMap<String, JsonValue>()
        snapshot.settings.forEach { (k, v) -> settings[k] = JsonValue.of(v) }
        root["settings"] = JsonValue.JsonObject(settings)
        root["statistics"] = JsonValue.JsonArray(snapshot.statistics.map { s ->
            val m = LinkedHashMap<String, JsonValue>()
            m["key"] = JsonValue.of(s.key)
            m["bookKey"] = JsonValue.of(s.bookKey)
            m["day"] = JsonValue.of(s.day)
            m["seconds"] = JsonValue.of(s.seconds)
            JsonValue.JsonObject(m)
        })
        return JsonValue.JsonObject(root)
    }

    private fun readSnapshotFromJson(text: String): SyncSnapshot {
        val root = parseJson(text) as? JsonValue.JsonObject
            ?: throw IllegalArgumentException("snapshot must be a JSON object")
        val version = jsonLong(root["version"])?.toInt()
            ?: throw IllegalArgumentException("missing version")
        if (version != 1) throw SyncVersionException(version)

        val books = jsonItems(root["books"]).mapNotNull { item ->
            val o = item as? JsonValue.JsonObject ?: return@mapNotNull null
            BookSnapshot(
                bookKey = o["bookKey"].asString() ?: "",
                name = o["name"].asString(),
                author = o["author"].asString(),
                md5 = o["md5"].asString(),
                format = o["format"].asString(),
            )
        }
        val progress = jsonItems(root["progress"]).mapNotNull { item ->
            val o = item as? JsonValue.JsonObject ?: return@mapNotNull null
            ProgressSnapshot(
                bookKey = o["bookKey"].asString() ?: "",
                cfi = o["cfi"].asString(),
                fraction = jsonDouble(o["fraction"]),
                updatedAt = jsonLong(o["updatedAt"]),
            )
        }
        val annotations = jsonItems(root["annotations"]).mapNotNull { item ->
            val o = item as? JsonValue.JsonObject ?: return@mapNotNull null
            AnnotationSnapshot(
                key = o["key"].asString() ?: "",
                bookKey = o["bookKey"].asString(),
                chapter = o["chapter"].asString(),
                text = o["text"].asString(),
                notes = o["notes"].asString(),
                color = jsonLong(o["color"]),
                cfi = o["cfi"].asString(),
                percentage = o["percentage"].asString(),
                date = o["date"].asString(),
                chapterIndex = jsonLong(o["chapterIndex"]),
                range = o["range"].asString(),
                tag = o["tag"].asString(),
            )
        }
        val bookmarks = jsonItems(root["bookmarks"]).mapNotNull { item ->
            val o = item as? JsonValue.JsonObject ?: return@mapNotNull null
            BookmarkSnapshot(
                key = o["key"].asString() ?: "",
                bookKey = o["bookKey"].asString(),
                cfi = o["cfi"].asString(),
                label = o["label"].asString(),
                percentage = o["percentage"].asString(),
                chapter = o["chapter"].asString(),
            )
        }
        val settings = LinkedHashMap<String, String>()
        (root["settings"] as? JsonValue.JsonObject)?.entries?.forEach { (k, v) ->
            v.asString()?.let { settings[k] = it }
        }
        val statistics = jsonItems(root["statistics"]).mapNotNull { item ->
            val o = item as? JsonValue.JsonObject ?: return@mapNotNull null
            ReadingSessionSnapshot(
                key = o["key"].asString() ?: "",
                bookKey = o["bookKey"].asString() ?: "",
                day = o["day"].asString() ?: "",
                seconds = jsonLong(o["seconds"]) ?: 0L,
            )
        }
        return SyncSnapshot(
            version = 1,
            books = books,
            progress = progress,
            annotations = annotations,
            bookmarks = bookmarks,
            settings = settings,
            statistics = statistics,
        )
    }

    private fun MutableMap<String, JsonValue>.optStr(key: String, value: String?) {
        if (value != null) put(key, JsonValue.of(value))
    }

    private fun MutableMap<String, JsonValue>.optLong(key: String, value: Long?) {
        if (value != null) put(key, JsonValue.of(value))
    }

    private fun MutableMap<String, JsonValue>.optDouble(key: String, value: Double?) {
        if (value != null) put(key, JsonValue.of(value))
    }

    private fun jsonItems(v: JsonValue?): List<JsonValue> =
        (v as? JsonValue.JsonArray)?.items.orEmpty()

    private fun jsonLong(v: JsonValue?): Long? = when (v) {
        is JsonValue.JsonNum -> if (v.isIntegral) v.value.toLong() else null
        is JsonValue.JsonStr -> v.value.toLongOrNull()
        else -> null
    }

    private fun jsonDouble(v: JsonValue?): Double? = when (v) {
        is JsonValue.JsonNum -> v.value
        is JsonValue.JsonStr -> v.value.toDoubleOrNull()
        else -> null
    }
}
