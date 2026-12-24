package com.koodoreader.reader.shell

import androidx.room.withTransaction
import com.koodoreader.core.data.KoodoDatabase
import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.core.data.entity.BookmarkEntity
import com.koodoreader.core.data.entity.NoteEntity
import com.koodoreader.core.data.entity.PluginEntity
import com.koodoreader.core.data.entity.WordEntity
import com.koodoreader.core.dbio.BackupBundle
import com.koodoreader.core.dbio.BookRef
import com.koodoreader.core.dbio.CoverRef
import com.koodoreader.core.dbio.DataExport
import com.koodoreader.core.dbio.DataImport
import com.koodoreader.core.dbio.Row
import com.koodoreader.core.dbio.TableSource
import com.koodoreader.engine.annotate.AnnotationCodec
import com.koodoreader.engine.annotate.BookmarkRow as AnnotateBookmarkRow
import com.koodoreader.engine.annotate.HighlightColor
import com.koodoreader.engine.annotate.JsonValue
import com.koodoreader.engine.annotate.NoteRow as AnnotateNoteRow
import com.koodoreader.engine.annotate.asString
import com.koodoreader.engine.annotate.parseJson
import com.koodoreader.engine.annotate.toJsonString
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Per-table outcome of an import (source = real/temp/empty/missing). */
data class TableReport(val source: String, val rows: Int, val imported: Int)

data class ImportReport(
    val tables: Map<String, TableReport>,
    val coversImported: Int,
    val booksImported: Int,
    val failures: List<String>,
)

data class ExportReport(
    val file: File,
    val tables: Map<String, Int>,
    val covers: Int,
    val books: Int,
)

/**
 * Bidirectional bridge between the native Room database (one file, five
 * tables) and the desktop backup layout (per-table `.db` files under
 * `config/` plus `cover/` and `book/` entries, as produced/consumed by
 * `src/utils/file/backup.ts` / `restore.ts`).
 *
 *  - desktop → native: all five tables upserted by primary key (same merge
 *    semantics as the desktop restore), covers and bundled book files
 *    copied into the app dirs (streamed, memory-bounded).
 *  - native → desktop: a ZIP the desktop "恢复" dialog accepts as-is
 *    (`config/config.json` required entry + exact desktop DDL per table).
 *    Book files are bundled so the desktop restore can satisfy `path`
 *    values pointing at the device's `<filesDir>/books` location.
 *
 * P7 additions (data export/import):
 *  - [noteRowForExport] / [wordRowForExport] map Room entities to the
 *    desktop CSV/JSON shape (exportType, split color, joined tags).
 *  - [applyImport] / [buildBookIndex] provide the inverse mapping. Both
 *    are pure functions (no IO); the caller wraps them in coroutines.
 */
object DesktopBridge {

    private const val BATCH = 50

    suspend fun importBackup(
        source: File,
        db: KoodoDatabase,
        booksDir: File,
        coverDir: File,
        fontsDir: File? = null,
        onConfigJson: (String?) -> Unit = {},
        onAndroidPrefsJson: (String?) -> Unit = {},
    ): ImportReport = withContext(Dispatchers.IO) {
        val failures = mutableListOf<String>()
        val reports = LinkedHashMap<String, TableReport>()
        var coverCount = 0
        var bookCount = 0
        BackupBundle.open(source).use { bundle ->
            // Bundled book files land at <booksDir>/<key>.<ext>; this map lets
            // the books rows' `path` be REWRITTEN to the local copy so the
            // imported books open natively (desktop rows carry desktop paths).
            val localBookFiles = bundle.bookFiles.associate { bf ->
                val dot = bf.name.lastIndexOf('.')
                val key = if (dot > 0) bf.name.substring(0, dot) else bf.name
                key to File(booksDir, sanitize(bf.name))
            }
            for (ts in bundle.tables) {
                val imported = importTable(ts, db, localBookFiles, failures)
                reports[ts.table] = TableReport(ts.source, ts.rows.size, imported)
            }
            for (c in bundle.covers) {
                val bytes = runCatching { bundle.coverBytes(c.name) }.getOrNull()
                if (bytes == null || bytes.isEmpty()) {
                    failures.add("cover ${c.name}: unreadable")
                    continue
                }
                val ok = runCatching { writeCover(coverDir, c.name, bytes) }
                if (ok.isFailure) failures.add("cover ${c.name}: ${ok.exceptionOrNull()}") else coverCount++
            }
            for ((key, dest) in localBookFiles) {
                val bf = bundle.bookFiles.firstOrNull { sanitize(it.name) == dest.name } ?: continue
                val ok = runCatching {
                    dest.parentFile?.mkdirs()
                    java.io.FileOutputStream(dest).use { bundle.bookStream(bf.name, it) }
                }
                if (ok.isFailure) {
                    failures.add("book ${bf.name}: ${ok.exceptionOrNull()}")
                } else {
                    bookCount++
                }
            }
            // Bundled fonts (desktop zips don't include fonts/ — backup.ts dir
            // list — so this only fires for custom/extended bundles).
            if (fontsDir != null) {
                for (ff in bundle.fontFiles) {
                    val dest = File(fontsDir, sanitize(ff.name))
                    val ok = runCatching {
                        dest.parentFile?.mkdirs()
                        java.io.FileOutputStream(dest).use { bundle.fontStream(ff.name, it) }
                    }
                    if (ok.isFailure) failures.add("font ${ff.name}: ${ok.exceptionOrNull()}")
                }
            }
            runCatching { onConfigJson(bundle.configJson) }.onFailure {
                failures.add("desktop preferences: ${it.message ?: it}")
            }
            runCatching { onAndroidPrefsJson(bundle.androidPrefsJson) }.onFailure {
                failures.add("Android private preferences: ${it.message ?: it}")
            }
        }
        ImportReport(reports, coverCount, bookCount, failures)
    }

    suspend fun exportBackup(
        outDir: File,
        db: KoodoDatabase,
        coverDir: File,
        timestamp: Long,
        booksDir: File? = null,
        configJson: String = "{}",
        androidPrefsJson: String = "",
    ): ExportReport = withContext(Dispatchers.IO) {
        outDir.mkdirs()
        val tables: Map<String, List<Row>> = mapOf(
            "books" to db.bookDao().observeAll().first().map { rowOf(it) },
            "notes" to db.noteDao().observeAll().first().map { noteToDesktopRow(it) },
            "bookmarks" to db.bookmarkDao().observeAll().first().map { bookmarkToDesktopRow(it) },
            "plugins" to db.pluginDao().getAll().map { rowOf(it) },
            "words" to db.wordDao().observeAll().first().map { rowOf(it) },
        )
        val covers = coverDir.listFiles()
            .orEmpty()
            .filter { it.isFile }
            .map { CoverRef.of(it) } // streamed, not held in memory
        // P7: bundle book files when the device has them — the desktop restore
        // expects `book/<key>.<ext>` entries so imported rows' `path` resolves
        // locally instead of dangling on a desktop absolute path.
        val bookFiles: List<BookRef> = booksDir?.listFiles()
            .orEmpty()
            .filter { it.isFile }
            .map { BookRef.of(it) }
            ?: emptyList()
        // Desktop naming (backup.ts): KoodoReader-Backup-y-m-d-<epoch>.zip
        val out = File(outDir, "KoodoReader-Backup-local-$timestamp.zip")
        BackupBundle.write(
            out = out,
            tables = tables,
            configJson = configJson,
            covers = covers,
            bookFiles = bookFiles,
            syncJson = "",
            androidPrefsJson = androidPrefsJson,
        )
        ExportReport(out, tables.mapValues { it.value.size }, covers.size, bookFiles.size)
    }

    // ------------------------------------------------------------ table IO

    private suspend fun importTable(
        ts: TableSource,
        db: KoodoDatabase,
        localBookFiles: Map<String, File>,
        failures: MutableList<String>,
    ): Int {
        if (ts.rows.isEmpty()) return 0
        return try {
            when (ts.table) {
                "books" -> {
                    // Bundled book files win over desktop-absolute paths.
                    val rows = ts.rows.map { row ->
                        rowOfBook(row).withLocalPath(localBookFiles[str(row, "key")]?.absolutePath)
                    }
                    var n = 0
                    db.withTransaction {
                        for (chunk in rows.chunked(BATCH)) { db.bookDao().upsertAll(chunk); n += chunk.size }
                    }
                    n
                }
                "notes" -> {
                    val rows = ts.rows.map { noteFromDesktopRow(it) }
                    var n = 0
                    db.withTransaction {
                        for (chunk in rows.chunked(BATCH)) { db.noteDao().upsertAll(chunk); n += chunk.size }
                    }
                    n
                }
                "bookmarks" -> {
                    val rows = ts.rows.map { bookmarkFromDesktopRow(it) }
                    var n = 0
                    db.withTransaction {
                        for (chunk in rows.chunked(BATCH)) { db.bookmarkDao().upsertAll(chunk); n += chunk.size }
                    }
                    n
                }
                "plugins" -> {
                    val rows = ts.rows.map { rowOfPlugin(it) }
                    var n = 0
                    db.withTransaction {
                        for (chunk in rows.chunked(BATCH)) { db.pluginDao().upsertAll(chunk); n += chunk.size }
                    }
                    n
                }
                "words" -> {
                    val rows = ts.rows.map { rowOfWord(it) }
                    var n = 0
                    db.withTransaction {
                        for (chunk in rows.chunked(BATCH)) { db.wordDao().upsertAll(chunk); n += chunk.size }
                    }
                    n
                }
                else -> throw IllegalArgumentException("unknown table ${ts.table}")
            }
        } catch (e: Exception) {
            failures.add("${ts.table}: ${e.message}")
            0
        }
    }

    // ------------------------------------------------------------- mappers

    private fun str(r: Row, col: String): String? = r[col] as? String
    private fun lng(r: Row, col: String): Long? = r[col] as? Long

    /** Point the row at the locally copied book file when the bundle carried one. */
    private fun BookEntity.withLocalPath(localPath: String?): BookEntity =
        if (localPath != null) copy(path = localPath) else this

    private fun rowOfBook(r: Row) = BookEntity(
        key = requireNotNull(str(r, "key")) { "books row without key" },
        name = str(r, "name"), author = str(r, "author"), description = str(r, "description"),
        md5 = str(r, "md5"), cover = str(r, "cover"), format = str(r, "format"),
        publisher = str(r, "publisher"), size = lng(r, "size"), page = lng(r, "page"),
        path = str(r, "path"), charset = str(r, "charset"),
    )

    /**
     * Map a desktop `.db` `notes` row into Room via [AnnotationCodec].
     *
     * Desktop `cfi` holds a JSON-encoded `recordLocation` string (or a legacy
     * bare CFI); `color` holds a hex / `styleType-#hex` string or packed number;
     * `tag` holds a JSON array string. Room instead stores a bare canonical CFI
     * (range CFI for highlights/notes), `HighlightColor.code` (1..8), a JSON tag
     * array, and a `yyyy-MM-dd` date string readable by `noteTimestampOrNull`
     * and [DataExport.parseDate].
     */
    internal fun noteFromDesktopRow(r: Row): NoteEntity {
        val key = r["key"]?.toString()?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("notes row without key")
        val entries = LinkedHashMap<String, JsonValue>()
        entries["key"] = JsonValue.of(key)
        entries["bookKey"] = anyToJsonValue(r["bookKey"])
        entries["chapter"] = anyToJsonValue(r["chapter"])
        entries["chapterIndex"] = anyToLong(r["chapterIndex"])?.let { JsonValue.of(it) } ?: JsonValue.JsonNull
        entries["text"] = anyToJsonValue(r["text"])
        entries["cfi"] = anyToJsonValue(r["cfi"])
        entries["range"] = anyToJsonValue(r["range"])
        entries["notes"] = anyToJsonValue(r["notes"])
        entries["percentage"] = r["percentage"]?.toString()?.let { JsonValue.of(it) } ?: JsonValue.JsonNull
        val colorCode = parseColorToCode(r["color"]) ?: HighlightColor.DEFAULT.code.toLong()
        entries["color"] = JsonValue.of(colorCode)
        entries["tag"] = JsonValue.stringArray(parseTagsList(r["tag"]))

        val decoded = AnnotationCodec.fromNoteRecord(JsonValue.JsonObject(entries))
        val roomRow = AnnotationCodec.toNoteRow(decoded)
        return NoteEntity(
            key = key,
            bookKey = roomRow.bookKey?.takeIf { it.isNotEmpty() },
            date = normalizeIsoDate(r["date"], key),
            chapter = roomRow.chapter?.takeIf { it.isNotEmpty() },
            chapterIndex = roomRow.chapterIndex,
            text = roomRow.text?.takeIf { it.isNotEmpty() },
            cfi = roomRow.cfi?.takeIf { it.isNotEmpty() },
            range = roomRow.range,
            notes = roomRow.notes?.takeIf { it.isNotEmpty() },
            percentage = if (r["percentage"] == null) null else roomRow.percentage,
            color = colorCode,
            tag = decoded.tags.takeIf { it.isNotEmpty() }?.let {
                toJsonString(JsonValue.stringArray(it))
            },
        )
    }

    /** Map a desktop `.db` `bookmarks` row into Room (`cfi` unwrapped to bare CFI). */
    internal fun bookmarkFromDesktopRow(r: Row): BookmarkEntity {
        val key = r["key"]?.toString()?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("bookmarks row without key")
        val entries = LinkedHashMap<String, JsonValue>()
        entries["key"] = JsonValue.of(key)
        entries["bookKey"] = anyToJsonValue(r["bookKey"])
        entries["cfi"] = anyToJsonValue(r["cfi"])
        entries["label"] = anyToJsonValue(r["label"])
        entries["percentage"] = r["percentage"]?.toString()?.let { JsonValue.of(it) } ?: JsonValue.JsonNull
        entries["chapter"] = anyToJsonValue(r["chapter"])

        val decoded = AnnotationCodec.fromBookmarkRecord(JsonValue.JsonObject(entries))
        val roomRow = AnnotationCodec.toBookmarkRow(decoded)
        return BookmarkEntity(
            key = key,
            bookKey = roomRow.bookKey?.takeIf { it.isNotEmpty() },
            cfi = roomRow.cfi?.takeIf { it.isNotEmpty() },
            label = roomRow.label?.takeIf { it.isNotEmpty() },
            percentage = if (r["percentage"] == null) null else roomRow.percentage,
            chapter = roomRow.chapter?.takeIf { it.isNotEmpty() },
        )
    }

    private fun rowOfPlugin(r: Row) = PluginEntity(
        key = requireNotNull(str(r, "key")) { "plugins row without key" },
        type = str(r, "type"), displayName = str(r, "displayName"), icon = str(r, "icon"),
        version = str(r, "version"), config = str(r, "config"), autoValue = str(r, "autoValue"),
        langList = str(r, "langList"), voiceList = str(r, "voiceList"),
        scriptSHA256 = str(r, "scriptSHA256"), script = str(r, "script"),
    )

    private fun rowOfWord(r: Row) = WordEntity(
        key = requireNotNull(str(r, "key")) { "words row without key" },
        bookKey = str(r, "bookKey"), date = str(r, "date"), word = str(r, "word"),
        sentence = str(r, "sentence"), chapter = str(r, "chapter"),
    )

    private fun rowOf(b: BookEntity): Row = mapOf(
        "key" to b.key, "name" to b.name, "author" to b.author, "description" to b.description,
        "md5" to b.md5, "cover" to b.cover, "format" to b.format, "publisher" to b.publisher,
        "size" to b.size, "page" to b.page, "path" to b.path, "charset" to b.charset,
    )

    /**
     * Build the desktop `.db` `notes` row through [AnnotationCodec.toNoteRecord].
     * Nested JSON values (`date` object, `tag` array) are serialized to JSON
     * TEXT strings because desktop `sqliteToJson.notes` runs `JSON.parse` on
     * them; `cfi` is already a recordLocation JSON string inside the record
     * (`JsonStr`), so it is written verbatim; `color` is the palette hex string.
     */
    internal fun noteToDesktopRow(n: NoteEntity, nowMillis: Long = System.currentTimeMillis()): Row {
        val resolvedDate = resolveExportDate(n.date, n.key, nowMillis)
        val base = AnnotationCodec.noteRowToAnnotation(
            AnnotateNoteRow(
                key = n.key,
                bookKey = n.bookKey,
                date = n.date,
                chapter = n.chapter,
                chapterIndex = n.chapterIndex,
                text = n.text,
                cfi = n.cfi,
                range = n.range,
                notes = n.notes,
                percentage = n.percentage,
                color = n.color,
                tag = n.tag,
            ),
        )
        val annotation = base.copy(
            color = HighlightColor.fromCode(parseColorToCode(n.color)),
            tags = parseTagsList(n.tag),
            createdAt = resolvedDate.time,
        )
        val entries = LinkedHashMap<String, JsonValue>(AnnotationCodec.toNoteRecord(annotation).entries)
        entries["date"] = desktopDateObject(n.date, n.key, nowMillis)
        val row = LinkedHashMap<String, Any?>(entries.size)
        for ((k, v) in entries) row[k] = v.toSqliteValue()
        return row
    }

    /** Build the desktop `.db` `bookmarks` row (`cfi` as recordLocation JSON string). */
    internal fun bookmarkToDesktopRow(b: BookmarkEntity): Row {
        val a = AnnotationCodec.bookmarkRowToAnnotation(
            AnnotateBookmarkRow(
                key = b.key,
                bookKey = b.bookKey,
                cfi = b.cfi,
                label = b.label,
                percentage = b.percentage,
                chapter = b.chapter,
            ),
        )
        val record = AnnotationCodec.toBookmarkRecord(a)
        val row = LinkedHashMap<String, Any?>(record.entries.size)
        for ((k, v) in record.entries) row[k] = v.toSqliteValue()
        return row
    }

    private fun rowOf(p: PluginEntity): Row = mapOf(
        "key" to p.key, "type" to p.type, "displayName" to p.displayName, "icon" to p.icon,
        "version" to p.version, "config" to p.config, "autoValue" to p.autoValue,
        "langList" to p.langList, "voiceList" to p.voiceList,
        "scriptSHA256" to p.scriptSHA256, "script" to p.script,
    )

    private fun rowOf(w: WordEntity): Row = mapOf(
        "key" to w.key, "bookKey" to w.bookKey,
        // Desktop `sqliteToJson.words` JSON.parses `date`; never write a bare date string.
        "date" to toJsonString(desktopDateObject(w.date, w.key, System.currentTimeMillis())),
        "word" to w.word, "sentence" to w.sentence, "chapter" to w.chapter,
    )

    // --------------------------------------------------------- data export

    /**
     * Shape one [NoteEntity] for the desktop CSV/JSON exporter. The
     * `exportType` field is what the desktop `importData.ts` uses to
     * distinguish notes vs highlights (highlights have `notes` empty).
     */
    fun noteRowForExport(
        n: NoteEntity,
        books: Map<String, BookEntity>,
    ): DataExport.NoteRow {
        val book = books[n.bookKey]
        val isHighlight = n.notes.isNullOrEmpty()
        val parsedDate = resolveExportDate(n.date, n.key)
        return DataExport.NoteRow(
            key = n.key,
            bookKey = n.bookKey,
            bookName = book?.name,
            bookAuthor = book?.author,
            bookMd5 = book?.md5,
            chapter = n.chapter,
            chapterIndex = n.chapterIndex,
            text = n.text,
            notes = n.notes, // null for highlights (desktop contract)
            percentage = n.percentage,
            color = packedColorForExport(n.color),
            tag = parseTag(n.tag),
            date = parsedDate,
            exportType = if (isHighlight) DataExport.ExportType.HIGHLIGHT else DataExport.ExportType.NOTE,
        )
    }

    /** Shape one [WordEntity] for dictionary history CSV/JSON. */
    fun wordRowForExport(
        w: WordEntity,
        books: Map<String, BookEntity>,
    ): DataExport.WordRow {
        val book = books[w.bookKey]
        return DataExport.WordRow(
            key = w.key,
            bookKey = w.bookKey,
            bookName = book?.name,
            bookAuthor = book?.author,
            bookMd5 = book?.md5,
            chapter = w.chapter,
            word = w.word,
            sentence = w.sentence,
            date = resolveExportDate(w.date, w.key),
        )
    }

    /**
     * Date for export columns: stored `date` first, then the creation-millis
     * `key` (all locally created notes have a millisecond key and null `date`),
     * and only then `now` — NEVER `Date(0)` (`1970-01-01`).
     */
    internal fun resolveExportDate(
        rawDate: String?,
        key: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): Date =
        rawDate?.let { DataExport.parseDate(it) }
            ?: key.toLongOrNull()?.takeIf { it > 100_000_000_000L }?.let { Date(it) }
            ?: Date(nowMillis)

    /**
     * `DataExport.splitColor` unpacks `0xSTTT....` packed integers (style byte
     * + RGB). Native Room colors are `1..8` codes, so pack them with the
     * background style byte before handing them to `DataExport` (otherwise
     * code `2` would export as `#000002`).
     */
    private fun packedColorForExport(color: Long?): Long? {
        if (color != null && color in 1L..8L) {
            val rgb = parseHexRgb(HighlightColor.fromCode(color).hex) ?: return color
            return 0x10000000L or rgb
        }
        return color
    }

    /**
     * Tags in Room may be a JSON array string (`["a","b"]`) or a legacy comma
     * list (`a,b`). Parse JSON properly so commas/quotes inside a tag survive.
     */
    private fun parseTag(raw: String?): List<String> = parseTagsList(raw)

    private fun parseTagsList(raw: Any?): List<String> {
        when (raw) {
            null -> return emptyList()
            is List<*> -> return raw.mapNotNull { it?.toString() }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        }
        val trimmed = raw.toString().trim()
        if (trimmed.isEmpty()) return emptyList()
        if (trimmed.startsWith("[")) {
            val parsed = runCatching { parseJson(trimmed) as? JsonValue.JsonArray }.getOrNull()
            if (parsed != null) {
                return parsed.items.mapNotNull { it.asString() }
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
            }
        }
        return trimmed.split(",")
            .map { it.trim().removeSurrounding("\"").trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    private fun desktopDateObject(rawDate: String?, key: String, nowMillis: Long): JsonValue.JsonObject {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US)
        cal.time = resolveExportDate(rawDate, key, nowMillis)
        return JsonValue.JsonObject(
            "year" to JsonValue.of(cal.get(Calendar.YEAR)),
            "month" to JsonValue.of(cal.get(Calendar.MONTH) + 1),
            "day" to JsonValue.of(cal.get(Calendar.DAY_OF_MONTH)),
        )
    }

    /** Room `NoteEntity.date` normalization: `yyyy-MM-dd` (UTC), or null when unknown. */
    private fun normalizeIsoDate(rawDate: Any?, key: String): String? {
        val rawString = rawDate as? String ?: rawDate?.toString()
        val parsed = rawString?.let { DataExport.parseDate(it) }
            ?: key.toLongOrNull()?.takeIf { it > 100_000_000_000L }?.let { Date(it) }
            ?: return null
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(parsed)
    }

    /**
     * Convert a codec [JsonValue] to a SQLite bind value (`String` / `Long` /
     * `Double` / `null`). Both the JDBC writer (`setObject`) and Android's
     * framework writer (`bindString`/`bindLong`/`bindDouble`) handle these
     * exact runtime types; `JsonObject`/`JsonArray` become JSON TEXT strings.
     */
    private fun JsonValue.toSqliteValue(): Any? = when (this) {
        is JsonValue.JsonNull -> null
        is JsonValue.JsonStr -> value
        is JsonValue.JsonNum -> if (isIntegral) value.toLong() else value
        is JsonValue.JsonBool -> if (value) 1L else 0L
        is JsonValue.JsonObject -> toJsonString(this)
        is JsonValue.JsonArray -> toJsonString(this)
    }

    private fun anyToJsonValue(value: Any?): JsonValue = when (value) {
        null -> JsonValue.JsonNull
        is JsonValue -> value
        is String -> JsonValue.of(value)
        is Boolean -> JsonValue.of(value)
        is Int -> JsonValue.of(value)
        is Long -> JsonValue.of(value)
        is Double -> JsonValue.of(value)
        is Float -> JsonValue.of(value.toDouble())
        is Number -> JsonValue.of(value.toDouble())
        else -> JsonValue.of(value.toString())
    }

    private fun anyToLong(value: Any?): Long? = when (value) {
        is Long -> value
        is Int -> value.toLong()
        is Float -> value.toLong()
        is Double -> value.toLong()
        is Number -> value.toLong()
        is String -> value.trim().toLongOrNull()
        else -> null
    }

    /**
     * Resolve a desktop `.db` / imported `color` to a Room `HighlightColor.code`
     * (`1L..8L`), never `1970`-style nonsense or a raw RGB integer that
     * `HighlightColor.fromCode` would turn into default yellow.
     *
     * Accepted inputs:
     *  - `1..8` numeric codes (Room's native convention, preserved verbatim);
     *  - packed `0xSTTT....` / ARGB / `0xRRGGBB` numbers (low 24 RGB bits matched
     *    to the nearest palette entry);
     *  - hex strings (`#RRGGBB`, `RRGGBB`, `#RGB`, 8-digit ARGB hex) and desktop
     *    `styleType-#RRGGBB` strings such as `background-#FFE54C`.
     * Unrecognized / null values fall back to `HighlightColor.DEFAULT` code.
     */
    internal fun parseColorToCode(raw: Any?): Long? {
        val resolved = when (raw) {
            null -> HighlightColor.DEFAULT
            is Number -> highlightColorFromNumber(raw.toLong())
            is String -> highlightColorFromString(raw)
            else -> null
        } ?: HighlightColor.DEFAULT
        return resolved.code.toLong()
    }

    private fun highlightColorFromNumber(v: Long): HighlightColor {
        if (v in 1L..8L) return HighlightColor.fromCode(v)
        if (v == 0L) return HighlightColor.DEFAULT
        if (v in 0L until 0x100000L) return HighlightColor.DEFAULT
        return nearestHighlightColorByRgb(v and 0xFFFFFFL)
    }

    private fun highlightColorFromString(raw: String): HighlightColor {
        val s = raw.trim()
        if (s.isEmpty()) return HighlightColor.DEFAULT
        s.toLongOrNull()?.let { return highlightColorFromNumber(it) }
        HighlightColor.entries.firstOrNull { it.name.equals(s, ignoreCase = true) }
            ?.let { return it }
        val token = if (s.contains('-')) s.substringAfterLast('-').trim() else s
        val rgb = parseHexRgb(token) ?: return HighlightColor.DEFAULT
        return nearestHighlightColorByRgb(rgb)
    }

    private fun parseHexRgb(token: String): Long? {
        val hex = token.trim().removePrefix("#")
        val six = when (hex.length) {
            8 -> hex.substring(2)
            3 -> hex.map { "$it$it" }.joinToString("")
            6 -> hex
            else -> return null
        }
        if (six.any { it.digitToIntOrNull(16) == null }) return null
        return six.toLong(16)
    }

    /** Nearest `HighlightColor` by squared RGB distance (exact palette hex matches with distance 0). */
    private fun nearestHighlightColorByRgb(rgb: Long): HighlightColor {
        val r = (rgb shr 16) and 0xFF
        val g = (rgb shr 8) and 0xFF
        val b = rgb and 0xFF
        var best = HighlightColor.DEFAULT
        var bestDist = Long.MAX_VALUE
        for (candidate in HighlightColor.entries) {
            val crgb = parseHexRgb(candidate.hex) ?: continue
            val dr = r - ((crgb shr 16) and 0xFF)
            val dg = g - ((crgb shr 8) and 0xFF)
            val db = b - (crgb and 0xFF)
            val dist = dr * dr + dg * dg + db * db
            if (dist < bestDist) {
                bestDist = dist
                best = candidate
            }
        }
        return best
    }

    /**
     * Build a [DataImport.BookIndex] once per import call so `bookMd5`
     * resolution is O(1) per row.
     */
    fun buildBookIndex(books: List<BookEntity>): DataImport.BookIndex {
        val byKey = HashMap<String, String>()
        val byMd5 = HashMap<String, String>()
        val byTitle = HashMap<String, String>()
        books.forEach { b ->
            byKey[b.key] = b.name ?: ""
            // `md5` comes from :core:data, i.e. another module, so its smart cast is
            // not available — the null check has to go through a local val.
            val md5 = b.md5
            if (!md5.isNullOrEmpty()) byMd5[md5] = b.key
            // 无 key/md5 的来源（Kindle 等）按书名匹配；归一与导入方一致。
            val titleKey = DataImport.normalizeTitle(b.name.orEmpty())
            if (titleKey.isNotEmpty()) byTitle.putIfAbsent(titleKey, b.key)
        }
        return DataImport.BookIndex(byKey, byMd5, byTitle)
    }

    /**
     * Persist freshly decoded CSV/JSON rows back into Room. Pure mapping,
     * no IO — caller decides the dispatcher.
     */
    suspend fun applyImport(fresh: List<DataImport.DecodedRow>, db: KoodoDatabase): Int {
        var inserted = 0
        db.withTransaction {
            // Split per-table — same merge-by-primary-key semantics as
            // desktop `importNotesData` (`saveRecord` skips duplicates).
            val noteRows = mutableListOf<NoteEntity>()
            val wordRows = mutableListOf<WordEntity>()
            fresh.forEach { d ->
                when (d.exportType) {
                    DataImport.ExportType.NOTE,
                    DataImport.ExportType.HIGHLIGHT -> noteRows.add(noteFromImport(d))
                    DataImport.ExportType.DICTIONARY_HISTORY -> wordRows.add(wordFromImport(d))
                    DataImport.ExportType.UNKNOWN -> Unit
                }
            }
            if (noteRows.isNotEmpty()) {
                db.noteDao().upsertAll(noteRows); inserted += noteRows.size
            }
            if (wordRows.isNotEmpty()) {
                db.wordDao().upsertAll(wordRows); inserted += wordRows.size
            }
        }
        return inserted
    }

    private fun noteFromImport(d: DataImport.DecodedRow): NoteEntity = NoteEntity(
        key = d.raw["key"].orEmpty(),
        bookKey = d.raw["bookKey"].orEmpty().ifBlank { null },
        date = d.raw["date"]?.takeIf { it.isNotEmpty() },
        chapter = d.raw["chapter"]?.takeIf { it.isNotEmpty() },
        chapterIndex = d.raw["chapterIndex"]?.toLongOrNull(),
        text = d.raw["text"]?.takeIf { it.isNotEmpty() },
        cfi = d.raw["cfi"]?.takeIf { it.isNotEmpty() },
        range = d.raw["range"]?.takeIf { it.isNotEmpty() },
        notes = d.raw["notes"]?.takeIf { it.isNotEmpty() },
        percentage = d.raw["percentage"]?.takeIf { it.isNotEmpty() },
        color = d.raw["color"]?.takeIf { it.isNotBlank() }?.let { parseColorToCode(it) },
        tag = serializeTag(d.raw["tag"]),
    )

    private fun wordFromImport(d: DataImport.DecodedRow): WordEntity = WordEntity(
        key = d.raw["key"].orEmpty(),
        bookKey = d.raw["bookKey"].orEmpty().ifBlank { null },
        date = d.raw["date"]?.takeIf { it.isNotEmpty() },
        word = d.raw["word"]?.takeIf { it.isNotEmpty() },
        sentence = d.raw["sentence"]?.takeIf { it.isNotEmpty() },
        chapter = d.raw["chapter"]?.takeIf { it.isNotEmpty() },
    )

    /** JSON-array-tag the desktop stores; we mirror that exactly so the
     *  next export preserves the literal shape. */
    private fun serializeTag(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val parts = parseTag(raw)
        if (parts.isEmpty()) return null
        return toJsonString(JsonValue.stringArray(parts))
    }

    // ---------------------------------------------------------------- utils

    /** Cover file name safety: `<key>.<ext>` convention, no path traversal. */
    private fun writeCover(coverDir: File, name: String, bytes: ByteArray): File {
        require(!name.contains('/') && !name.contains('\\') && name.length in 1..200) {
            "unsafe cover name: $name"
        }
        coverDir.mkdirs()
        val dest = File(coverDir, name)
        java.io.FileOutputStream(dest).use { it.write(bytes) }
        return dest
    }

    private fun sanitize(name: String): String {
        require(name.length in 1..255 && name.none { it == '/' || it == '\\' }) {
            "unsafe book name: $name"
        }
        return name
    }
}
