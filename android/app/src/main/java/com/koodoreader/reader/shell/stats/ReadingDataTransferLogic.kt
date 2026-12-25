package com.koodoreader.reader.shell.stats

import com.koodoreader.feature.stats.IsoDay
import com.koodoreader.feature.stats.ManualStatEntry
import java.util.Locale
import java.util.TimeZone

/**
 * Pure-Kotlin import/export core for reading-time statistics (`koodo-stats.db`
 * `reading_sessions` + `manual_stats`).
 *
 * Import routing is source-aware:
 *   - `reading_sessions` rows (JSON `sessions` bucket or CSV `source=session`) go back
 *     to `reading_sessions` via insert-only writes (never overwriting existing rows,
 *     never falling into `manual_stats` where they would double-count with sessions).
 *     They dedup by primary `key` when present, else `(day, seconds, words, bookKey, startMillis)`
 *     (or conservative `(day, seconds, words, bookKey)` when `startMillis` is absent).
 *   - `manual_stats` rows (JSON `manual` bucket, CSV `source=manual`, or external
 *     files without a source marker) go to `manual_stats` via a single batch insert.
 * Both dedup against the current DB and within the file, sharing [DEFAULT_MAX_IMPORT_ROWS].
 *
 * No `org.json` and no Android imports: both JSON (a small strict RFC-8259
 * parser/writer) and CSV (RFC-4180 with BOM/quotes/newlines support) run and are
 * unit-tested on a plain JVM (`unitTests.returnDefaultValues` safe).
 */

const val READING_STATS_EXPORT_TYPE: String = "koodo_reading_stats"
const val READING_STATS_EXPORT_VERSION: Int = 1
const val DEFAULT_MAX_IMPORT_ROWS: Int = 5_000

/** Hard scan cap protecting against multi-hundred-MB pathological files. */
const val MAX_IMPORT_SCAN_ROWS: Int = 50_000

val READING_STATS_CSV_HEADER: List<String> =
    listOf("date", "seconds", "words", "bookKey", "bookName", "source", "note")

data class ExportSessionRecord(
    val bookKey: String,
    val day: String,
    val startMillis: Long,
    val endMillis: Long,
    val seconds: Long,
    val words: Long,
    val bookName: String? = null,
    val key: String? = null,
    val cfi: String? = null,
)

data class ExportManualRecord(
    val day: String,
    val seconds: Long,
    val words: Long,
    val bookKey: String? = null,
    val note: String? = null,
    val bookName: String? = null,
)

data class ImportBookItem(val key: String, val name: String)

data class ExistingManualItem(
    val day: String,
    val seconds: Long,
    val words: Long,
    val bookKey: String?,
)

/** Raw row fields (JSON values or CSV cell strings) before normalization. */
data class RawImportRow(
    val day: Any? = null,
    val startMillis: Any? = null,
    val seconds: Any? = null,
    val words: Any? = null,
    val bookKey: Any? = null,
    val bookName: Any? = null,
    val note: Any? = null,
    val source: String? = null,
    val key: String? = null,
    val endMillis: Any? = null,
    val cfi: String? = null,
)

data class ParsedImportRows(val rows: List<RawImportRow>, val format: String)

data class ImportCandidate(
    val day: String,
    val seconds: Long,
    val words: Long,
    val bookKey: String?,
    val note: String?,
)

/** Session row planned for `reading_sessions` (not `manual_stats`). */
data class ImportSessionCandidate(
    val key: String,
    val bookKey: String,
    val day: String,
    val startMillis: Long,
    val endMillis: Long,
    val seconds: Long,
    val words: Long,
    val cfi: String? = null,
)

/** Existing `reading_sessions` row info used for dedup without Room/Android types. */
data class ExistingSessionItem(
    val key: String? = null,
    val day: String = "",
    val seconds: Long = 0L,
    val words: Long = 0L,
    val bookKey: String? = null,
    val startMillis: Long? = null,
)

data class ImportPlan(
    /** Manual rows destined for `manual_stats` (never includes session rows). */
    val toImport: List<ImportCandidate>,
    val skippedDuplicate: Int,
    val skippedInvalid: Int,
    val skippedOverflow: Int = 0,
    /** Session rows destined for `reading_sessions`. */
    val sessionsToImport: List<ImportSessionCandidate> = emptyList(),
) {
    val skippedTotal: Int get() = skippedDuplicate + skippedInvalid + skippedOverflow
    val totalToImport: Int get() = toImport.size + sessionsToImport.size
    val manualToImport: List<ImportCandidate> get() = toImport
}

// ── JSON string escaping & export builders ──────────────────────────────────

fun jsonEscape(text: String): String = buildString(text.length + 8) {
    for (c in text) {
        when (c) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\b' -> append("\\b")
            '\u000C' -> append("\\f")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (c < ' ') {
                append("\\u")
                val hex = c.code.toString(16).padStart(4, '0')
                append(hex)
            } else {
                append(c)
            }
        }
    }
}

fun quoteJson(value: String?): String = if (value == null) "null" else "\"${jsonEscape(value)}\""

fun buildExportJson(
    sessions: List<ExportSessionRecord>,
    manual: List<ExportManualRecord>,
): String {
    val sb = StringBuilder()
    sb.append("{\n")
    sb.append("  \"type\": \"").append(READING_STATS_EXPORT_TYPE).append("\",\n")
    sb.append("  \"version\": ").append(READING_STATS_EXPORT_VERSION).append(",\n")
    sb.append("  \"sessions\": [")
    val sortedSessions = sessions.sortedWith(compareBy({ it.day }, { it.startMillis }))
    if (sortedSessions.isNotEmpty()) sb.append('\n')
    sortedSessions.forEachIndexed { index, s ->
        sb.append("    {")
            .append("\"bookKey\": ").append(quoteJson(s.bookKey)).append(", ")
            .append("\"day\": ").append(quoteJson(s.day)).append(", ")
            .append("\"startMillis\": ").append(s.startMillis).append(", ")
            .append("\"endMillis\": ").append(s.endMillis).append(", ")
            .append("\"seconds\": ").append(s.seconds).append(", ")
            .append("\"words\": ").append(s.words).append(", ")
            .append("\"bookName\": ").append(quoteJson(s.bookName))
        if (s.key != null) sb.append(", \"key\": ").append(quoteJson(s.key))
        if (s.cfi != null) sb.append(", \"cfi\": ").append(quoteJson(s.cfi))
        sb.append('}')
        if (index != sortedSessions.lastIndex) sb.append(',')
        sb.append('\n')
    }
    sb.append("  ],\n")
    sb.append("  \"manual\": [")
    val sortedManual = manual.sortedBy { it.day }
    if (sortedManual.isNotEmpty()) sb.append('\n')
    sortedManual.forEachIndexed { index, m ->
        sb.append("    {")
            .append("\"day\": ").append(quoteJson(m.day)).append(", ")
            .append("\"seconds\": ").append(m.seconds).append(", ")
            .append("\"words\": ").append(m.words).append(", ")
            .append("\"bookKey\": ").append(quoteJson(m.bookKey)).append(", ")
            .append("\"note\": ").append(quoteJson(m.note)).append(", ")
            .append("\"bookName\": ").append(quoteJson(m.bookName))
            .append('}')
        if (index != sortedManual.lastIndex) sb.append(',')
        sb.append('\n')
    }
    sb.append("  ]\n")
    sb.append("}\n")
    return sb.toString()
}

// ── CSV export (RFC-4180) ───────────────────────────────────────────────────

fun escapeCsvField(field: String): String {
    val needsQuotes = field.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
    return if (needsQuotes) "\"" + field.replace("\"", "\"\"") + "\"" else field
}

fun buildExportCsv(
    sessions: List<ExportSessionRecord>,
    manual: List<ExportManualRecord>,
): String {
    val sb = StringBuilder()
    sb.append(READING_STATS_CSV_HEADER.joinToString(",")).append('\n')
    val sortedSessions = sessions.sortedWith(compareBy({ it.day }, { it.startMillis }))
    for (s in sortedSessions) {
        val cells = listOf(
            s.day,
            s.seconds.toString(),
            s.words.toString(),
            s.bookKey,
            s.bookName.orEmpty(),
            "session",
            "",
        )
        sb.append(cells.joinToString(",") { escapeCsvField(it) }).append('\n')
    }
    val sortedManual = manual.sortedBy { it.day }
    for (m in sortedManual) {
        val cells = listOf(
            m.day,
            m.seconds.toString(),
            m.words.toString(),
            m.bookKey.orEmpty(),
            m.bookName.orEmpty(),
            "manual",
            m.note.orEmpty(),
        )
        sb.append(cells.joinToString(",") { escapeCsvField(it) }).append('\n')
    }
    return sb.toString()
}

/** RFC-4180 parser: quoted commas, `""` escapes, embedded newlines, CRLF/LF, BOM. */
fun parseCsvRows(text: String, maxRows: Int = MAX_IMPORT_SCAN_ROWS): List<List<String>> {
    val src = if (text.startsWith('\uFEFF')) text.substring(1) else text
    val rows = ArrayList<List<String>>()
    var row = ArrayList<String>()
    val field = StringBuilder()
    var inQuotes = false
    var i = 0

    fun flushRow() {
        row.add(field.toString())
        field.setLength(0)
        if (row.any { it.isNotBlank() }) {
            rows.add(row)
        }
        row = ArrayList()
    }

    while (i < src.length && rows.size < maxRows) {
        val c = src[i]
        if (inQuotes) {
            if (c == '"') {
                if (i + 1 < src.length && src[i + 1] == '"') {
                    field.append('"')
                    i += 2
                    continue
                } else {
                    inQuotes = false
                    i++
                    continue
                }
            } else {
                field.append(c)
                i++
                continue
            }
        }
        when (c) {
            '"' -> {
                if (field.isEmpty()) inQuotes = true else field.append(c)
                i++
            }
            ',' -> {
                row.add(field.toString())
                field.setLength(0)
                i++
            }
            '\r' -> {
                flushRow()
                i += if (i + 1 < src.length && src[i + 1] == '\n') 2 else 1
            }
            '\n' -> {
                flushRow()
                i++
            }
            else -> {
                field.append(c)
                i++
            }
        }
    }
    if (rows.size < maxRows && (field.isNotEmpty() || row.isNotEmpty())) {
        flushRow()
    }
    return rows
}

// ── Minimal strict JSON parser (pure Kotlin, JVM-safe) ──────────────────────

fun parseJsonValue(text: String): Any? {
    val p = MiniJsonParser(text)
    val v = p.readRoot()
    return v
}

private class MiniJsonParser(private val src: String) {
    private var pos: Int = 0

    fun readRoot(): Any? {
        skipWs()
        val value = readValue()
        skipWs()
        if (pos != src.length) fail("Unexpected trailing content at $pos")
        return value
    }

    private fun fail(msg: String): Nothing = throw IllegalArgumentException(msg)

    private fun skipWs() {
        while (pos < src.length) {
            when (src[pos]) {
                ' ', '\t', '\n', '\r' -> pos++
                else -> return
            }
        }
    }

    private fun readValue(): Any? {
        skipWs()
        if (pos >= src.length) fail("Unexpected end of JSON")
        return when (src[pos]) {
            '{' -> readObject()
            '[' -> readArray()
            '"' -> readString()
            't' -> readLiteral("true", true)
            'f' -> readLiteral("false", false)
            'n' -> readLiteral("null", null)
            else -> readNumber()
        }
    }

    private fun readObject(): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        pos++ // '{'
        skipWs()
        if (pos < src.length && src[pos] == '}') {
            pos++
            return map
        }
        while (true) {
            skipWs()
            if (pos >= src.length || src[pos] != '"') fail("Expected string key at $pos")
            val key = readString()
            skipWs()
            if (pos >= src.length || src[pos] != ':') fail("Expected ':' at $pos")
            pos++
            val value = readValue()
            map[key] = value
            skipWs()
            if (pos >= src.length) fail("Unterminated object")
            when (src[pos]) {
                ',' -> pos++
                '}' -> {
                    pos++
                    return map
                }
                else -> fail("Expected ',' or '}' at $pos")
            }
        }
    }

    private fun readArray(): List<Any?> {
        val list = ArrayList<Any?>()
        pos++ // '['
        skipWs()
        if (pos < src.length && src[pos] == ']') {
            pos++
            return list
        }
        while (true) {
            list.add(readValue())
            skipWs()
            if (pos >= src.length) fail("Unterminated array")
            when (src[pos]) {
                ',' -> pos++
                ']' -> {
                    pos++
                    return list
                }
                else -> fail("Expected ',' or ']' at $pos")
            }
        }
    }

    private fun readString(): String {
        pos++ // opening '"'
        val sb = StringBuilder()
        while (pos < src.length) {
            val c = src[pos++]
            when {
                c == '"' -> return sb.toString()
                c == '\\' -> {
                    if (pos >= src.length) fail("Bad escape at end")
                    when (val esc = src[pos++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 > src.length) fail("Incomplete \\u escape")
                            var code = 0
                            repeat(4) {
                                val digit = Character.digit(src[pos++], 16)
                                if (digit < 0) fail("Invalid hex digit in \\u escape")
                                code = (code shl 4) or digit
                            }
                            sb.append(code.toChar())
                        }
                        else -> fail("Unknown escape \\$esc")
                    }
                }
                c < ' ' -> fail("Unescaped control character in string")
                else -> sb.append(c)
            }
        }
        fail("Unterminated string")
    }

    private fun readLiteral(word: String, value: Any?): Any? {
        if (!src.startsWith(word, pos)) fail("Invalid literal at $pos")
        pos += word.length
        return value
    }

    private fun readNumber(): Any? {
        val start = pos
        if (pos < src.length && src[pos] == '-') pos++
        val intStart = pos
        while (pos < src.length && src[pos].isDigit()) pos++
        if (pos == intStart) fail("Invalid number at $start")
        var isFloat = false
        if (pos < src.length && src[pos] == '.') {
            isFloat = true
            pos++
            val fracStart = pos
            while (pos < src.length && src[pos].isDigit()) pos++
            if (pos == fracStart) fail("Missing digits after decimal point at $pos")
        }
        if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
            isFloat = true
            pos++
            if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
            val expStart = pos
            while (pos < src.length && src[pos].isDigit()) pos++
            if (pos == expStart) fail("Missing exponent digits at $pos")
        }
        val token = src.substring(start, pos)
        if (!isFloat) {
            token.toLongOrNull()?.let { return it }
        }
        val d = token.toDoubleOrNull()
        if (d == null || !d.isFinite()) fail("Invalid number $token")
        return d
    }
}

// ── Import parsing (JSON or CSV auto-detection) ─────────────────────────────

fun parseImportText(text: String): ParsedImportRows {
    val withoutBom = text.removePrefix("\uFEFF")
    val trimmed = withoutBom.trimStart()
    if (trimmed.isEmpty()) throw IllegalArgumentException("EMPTY_FILE")
    return when (trimmed.first()) {
        '{', '[' -> parseJsonImportText(trimmed)
        else -> parseCsvImportText(withoutBom)
    }
}

private fun parseJsonImportText(text: String): ParsedImportRows {
    val root = parseJsonValue(text)
    val objects = ArrayList<Pair<Map<String, Any?>, String?>>()

    fun mapOfAny(m: Map<*, *>): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        for ((k, v) in m) {
            if (k is String) out[k] = v
        }
        return out
    }

    when (root) {
        is List<*> -> {
            for (item in root) {
                if (objects.size >= MAX_IMPORT_SCAN_ROWS) break
                if (item is Map<*, *>) objects.add(mapOfAny(item) to null)
            }
        }
        is Map<*, *> -> {
            val map = mapOfAny(root)
            val type = map["type"] as? String
            if (type != null && type != READING_STATS_EXPORT_TYPE) {
                throw IllegalArgumentException("UNSUPPORTED_JSON_TYPE:$type")
            }
            val hasBuckets = map.containsKey("sessions") || map.containsKey("manual")
            if (!hasBuckets) throw IllegalArgumentException("NO_RECORDS_IN_JSON")
            val buckets = listOf(
                map["sessions"] to "session",
                map["manual"] to "manual",
            )
            for ((b, bucketSource) in buckets) {
                if (b == null) continue
                if (b !is List<*>) throw IllegalArgumentException("INVALID_BUCKET_SHAPE")
                for (item in b) {
                    if (objects.size >= MAX_IMPORT_SCAN_ROWS) break
                    if (item is Map<*, *>) objects.add(mapOfAny(item) to bucketSource)
                }
            }
        }
        else -> throw IllegalArgumentException("INVALID_JSON_ROOT")
    }

    val rows = objects.map { (m, bucketSource) ->
        RawImportRow(
            day = m["day"] ?: m["date"],
            startMillis = m["startMillis"] ?: m["startTime"],
            seconds = m["seconds"],
            words = m["words"],
            bookKey = m["bookKey"] ?: m["book_key"],
            bookName = m["bookName"] ?: m["bookTitle"] ?: m["title"],
            note = m["note"],
            source = bucketSource ?: m["source"]?.toString(),
            key = (m["key"] ?: m["id"])?.toString(),
            endMillis = m["endMillis"] ?: m["endTime"],
            cfi = m["cfi"]?.toString(),
        )
    }
    return ParsedImportRows(rows, "json")
}

private class CsvColumnIndices(
    val date: Int = -1,
    val seconds: Int = -1,
    val words: Int = -1,
    val bookKey: Int = -1,
    val bookName: Int = -1,
    val startMillis: Int = -1,
    val note: Int = -1,
    val source: Int = -1,
    val key: Int = -1,
    val endMillis: Int = -1,
) {
    val usable: Boolean get() = (date >= 0 || startMillis >= 0) && (seconds >= 0 || words >= 0)
}

private fun normalizeHeaderCell(cell: String): String =
    cell.trim().removePrefix("\uFEFF").lowercase(Locale.ROOT)
        .replace(" ", "").replace("_", "").replace("-", "").replace("(", "").replace(")", "")
        .replace("（", "").replace("）", "")

private fun mapCsvHeader(header: List<String>): CsvColumnIndices {
    var date = -1
    var seconds = -1
    var words = -1
    var bookKey = -1
    var bookName = -1
    var startMillis = -1
    var note = -1
    var source = -1
    var key = -1
    var endMillis = -1

    fun firstUnset(current: Int, value: Int): Int = if (current >= 0) current else value

    header.forEachIndexed { idx, raw ->
        val h = normalizeHeaderCell(raw)
        when (h) {
            "date", "day", "日期", "日期yyyy/mm/dd" -> date = firstUnset(date, idx)
            "seconds", "second", "duration", "durationseconds", "sec", "时长秒", "时长秒数", "时长", "阅读时长秒" -> seconds = firstUnset(seconds, idx)
            "words", "word", "字数", "阅读字数", "词数" -> words = firstUnset(words, idx)
            "bookkey", "bookid", "书key", "书籍id", "书id" -> bookKey = firstUnset(bookKey, idx)
            "bookname", "booktitle", "title", "book", "name", "书名", "书籍名称", "书籍", "书名title" -> bookName = firstUnset(bookName, idx)
            "startmillis", "starttime", "start", "开始时间", "开始时间戳" -> startMillis = firstUnset(startMillis, idx)
            "note", "remark", "comment", "备注", "笔记" -> note = firstUnset(note, idx)
            "source", "来源", "类型", "来源类型" -> source = firstUnset(source, idx)
            "key", "id", "sessionkey", "主键" -> key = firstUnset(key, idx)
            "endmillis", "endtime", "end", "结束时间", "结束时间戳" -> endMillis = firstUnset(endMillis, idx)
        }
    }
    return CsvColumnIndices(date, seconds, words, bookKey, bookName, startMillis, note, source, key, endMillis)
}

private fun cellAt(row: List<String>, index: Int): String? =
    if (index in row.indices) row[index] else null

private fun parseCsvImportText(text: String): ParsedImportRows {
    val table = parseCsvRows(text)
    if (table.isEmpty()) throw IllegalArgumentException("EMPTY_CSV")
    val mapped = mapCsvHeader(table.first())
    val rows = ArrayList<RawImportRow>()
    if (mapped.usable) {
        for (r in table.drop(1)) {
            rows.add(
                RawImportRow(
                    day = cellAt(r, mapped.date),
                    startMillis = cellAt(r, mapped.startMillis),
                    seconds = cellAt(r, mapped.seconds),
                    words = cellAt(r, mapped.words),
                    bookKey = cellAt(r, mapped.bookKey),
                    bookName = cellAt(r, mapped.bookName),
                    note = cellAt(r, mapped.note),
                    source = cellAt(r, mapped.source),
                    key = cellAt(r, mapped.key),
                    endMillis = cellAt(r, mapped.endMillis),
                ),
            )
        }
        return ParsedImportRows(rows, "csv")
    }

    // Headerless fallback: `date,seconds,words,bookKey,bookName[,note|source]` when col 0 looks like a date.
    val firstCell = table.first().firstOrNull().orEmpty().trim()
    if (Regex("""^\d{4}[-/]\d{1,2}[-/]\d{1,2}""").containsMatchIn(firstCell)) {
        for (r in table) {
            val col5 = r.getOrNull(5)
            val col5Source = col5?.trim()?.lowercase(Locale.ROOT)
                ?.takeIf { it == "session" || it == "manual" || it == "sessions" || it == "reading_sessions" }
            rows.add(
                RawImportRow(
                    day = r.getOrNull(0),
                    seconds = r.getOrNull(1),
                    words = r.getOrNull(2),
                    bookKey = r.getOrNull(3),
                    bookName = r.getOrNull(4),
                    note = if (col5Source != null) r.getOrNull(6) else col5,
                    source = col5Source ?: r.getOrNull(6)?.takeIf {
                        val v = it.trim().lowercase(Locale.ROOT)
                        v == "session" || v == "manual"
                    },
                ),
            )
        }
        return ParsedImportRows(rows, "csv")
    }
    throw IllegalArgumentException("UNRECOGNIZED_CSV_HEADER")
}

// ── Normalization, book matching, dedup & planning ──────────────────────────

fun anyToStringOrNull(v: Any?): String? = when (v) {
    null -> null
    is String -> v.trim().takeIf { it.isNotEmpty() }
    else -> v.toString().trim().takeIf { it.isNotEmpty() }
}

fun anyToLongOrNull(v: Any?): Long? = when (v) {
    null -> null
    is Long -> v
    is Int -> v.toLong()
    is Short -> v.toLong()
    is Byte -> v.toLong()
    is Double -> if (v.isFinite() && v % 1.0 == 0.0 && v >= Long.MIN_VALUE && v <= Long.MAX_VALUE) v.toLong() else null
    is Float -> {
        val d = v.toDouble()
        if (d.isFinite() && d % 1.0 == 0.0) v.toLong() else null
    }
    is Number -> v.toLong()
    is String -> {
        val s = v.trim()
        s.toLongOrNull() ?: run {
            val d = s.toDoubleOrNull()
            if (d != null && d.isFinite() && d % 1.0 == 0.0 && d in -9.007e15..9.007e15) d.toLong() else null
        }
    }
    else -> null
}

private fun isoDayOrNull(y: Int, m: Int, d: Int): IsoDay? {
    if (y !in 1..9999 || m !in 1..12 || d !in 1..31) return null
    val iso = IsoDay(y, m, d)
    return if (IsoDay.ofEpochDay(iso.epochDay) == iso) iso else null
}

private fun localDayFromMillis(millis: Long, zoneOffsetMinutes: Int?): String? {
    val offset = zoneOffsetMinutes ?: (TimeZone.getDefault().getOffset(millis) / 60_000)
    val iso = IsoDay.ofMillis(millis, offset)
    return if (iso.year in 1..9999) iso.toString() else null
}

/**
 * Resolves a `YYYY-MM-DD` string from a date cell (`dayRaw`) or, when absent,
 * from an epoch-millis timestamp (`startMillisRaw`). Accepts `YYYY-MM-DD`,
 * `YYYY/M/D`, date-time prefixes (`2026-12-07 08:00` / `...T...`), or numeric
 * epoch millis.
 */
fun resolveImportDay(
    dayRaw: Any?,
    startMillisRaw: Any? = null,
    zoneOffsetMinutes: Int? = null,
): String? {
    if (dayRaw is Number) {
        val ms = anyToLongOrNull(dayRaw)
        if (ms != null && ms > 0L) localDayFromMillis(ms, zoneOffsetMinutes)?.let { return it }
    }
    val s = anyToStringOrNull(dayRaw)
    if (s != null) {
        if (s.length >= 11 && s.all { it.isDigit() }) {
            s.toLongOrNull()?.let { ms -> localDayFromMillis(ms, zoneOffsetMinutes)?.let { return it } }
        }
        val m = Regex("""(\d{4})[-/](\d{1,2})[-/](\d{1,2})""").find(s)
        if (m != null) {
            val y = m.groupValues[1].toIntOrNull() ?: -1
            val mo = m.groupValues[2].toIntOrNull() ?: -1
            val d = m.groupValues[3].toIntOrNull() ?: -1
            isoDayOrNull(y, mo, d)?.let { return it.toString() }
        }
    }
    val ms = anyToLongOrNull(startMillisRaw)
    if (ms != null) return localDayFromMillis(ms, zoneOffsetMinutes)
    return null
}

fun manualDedupKey(day: String, seconds: Long, words: Long, bookKey: String?): String =
    "$day|$seconds|$words|${bookKey.orEmpty()}"

/**
 * Natural dedup key for `reading_sessions`: includes [startMillis] when known so two
 * real sessions on the same day with identical duration/word count are not merged;
 * falls back to the coarse `(day, seconds, words, bookKey)` tuple when `startMillis` is null.
 */
fun sessionDedupKey(
    day: String,
    seconds: Long,
    words: Long,
    bookKey: String?,
    startMillis: Long? = null,
): String =
    if (startMillis != null) "${manualDedupKey(day, seconds, words, bookKey)}|$startMillis"
    else manualDedupKey(day, seconds, words, bookKey)

private fun isSessionSource(source: String?): Boolean {
    val s = source?.trim()?.lowercase(Locale.ROOT) ?: return false
    return s == "session" || s == "sessions" || s == "reading_session" || s == "reading_sessions"
}

private fun fnv1aHex(text: String): String {
    var h = -3750763034362895579L
    val prime = 1099511628211L
    for (b in text.toByteArray(Charsets.UTF_8)) {
        h = h xor (b.toLong() and 0xffL)
        h = h * prime
    }
    return java.lang.Long.toHexString(h)
}

private fun startOfDayMillis(day: String, zoneOffsetMinutes: Int?): Long {
    val utcMidnight = IsoDay.parse(day).epochDay * 86_400_000L
    val offset = zoneOffsetMinutes ?: (TimeZone.getDefault().getOffset(utcMidnight) / 60_000)
    return utcMidnight - offset * 60_000L
}

private fun sessionImportPrimaryKey(
    rawKey: String?,
    day: String,
    startMillis: Long?,
    endMillis: Long?,
    seconds: Long,
    words: Long,
    bookKey: String,
): String {
    if (!rawKey.isNullOrBlank()) return rawKey
    val fingerprint = "$day|${startMillis ?: ""}|${endMillis ?: ""}|$seconds|$words|$bookKey"
    return "is-${fnv1aHex(fingerprint)}"
}

/**
 * Converts raw parsed rows into validated, deduplicated import plans split by target table:
 * [ImportPlan.sessionsToImport] holds `reading_sessions` rows and [ImportPlan.toImport]
 * holds `manual_stats` rows. Rows that cannot produce a valid entry go into
 * [ImportPlan.skippedInvalid]; rows already present in the DB (via [existingManual],
 * [existingSessionKeys], [existingSessions]) or repeated in this file go into
 * [ImportPlan.skippedDuplicate]; rows beyond [maxRows] (combined sessions + manual)
 * go into [ImportPlan.skippedOverflow].
 *
 * Book matching: exact `bookKey` in library → `bookKey` treated as a title →
 * `bookName` exact/case-insensitive title. Unmatched manual rows get `bookKey = null`;
 * unmatched session rows keep their original `bookKey` (or `""` when absent) because
 * `reading_sessions.bookKey` is non-null.
 */
fun planManualImport(
    rows: List<RawImportRow>,
    books: List<ImportBookItem>,
    existingManual: List<ExistingManualItem>,
    maxRows: Int = DEFAULT_MAX_IMPORT_ROWS,
    defaultNote: String? = null,
    zoneOffsetMinutes: Int? = null,
    existingSessionKeys: Collection<String> = emptyList(),
    existingSessions: List<ExistingSessionItem> = emptyList(),
): ImportPlan {
    val byKey = HashMap<String, String>()
    val byExactName = LinkedHashMap<String, String>()
    val byLowerName = LinkedHashMap<String, String>()
    for (b in books) {
        if (b.key.isNotBlank()) byKey.putIfAbsent(b.key, b.key)
        val name = b.name.trim()
        if (name.isNotEmpty()) {
            byExactName.putIfAbsent(name, b.key)
            byLowerName.putIfAbsent(name.lowercase(Locale.ROOT), b.key)
        }
    }

    fun matchBookName(name: String): String? =
        byExactName[name] ?: byLowerName[name.lowercase(Locale.ROOT)]

    val seenManual = HashSet<String>()
    for (e in existingManual) {
        seenManual.add(manualDedupKey(e.day.trim(), e.seconds, e.words, e.bookKey?.takeIf { it.isNotBlank() }))
    }

    val seenSessionPrimary = HashSet<String>()
    seenSessionPrimary.addAll(existingSessionKeys)
    val seenSessionFine = HashSet<String>()
    val seenSessionCoarse = HashSet<String>()
    val seenSessionCoarseNoStart = HashSet<String>()
    for (k in existingSessionKeys) {
        if (k.isNotBlank()) seenSessionPrimary.add(k)
    }
    for (s in existingSessions) {
        s.key?.takeIf { it.isNotBlank() }?.let { seenSessionPrimary.add(it) }
        val day = s.day.trim()
        val coarse = manualDedupKey(day, s.seconds, s.words, s.bookKey)
        seenSessionCoarse.add(coarse)
        if (s.startMillis != null) {
            seenSessionFine.add(sessionDedupKey(day, s.seconds, s.words, s.bookKey, s.startMillis))
        } else {
            seenSessionCoarseNoStart.add(coarse)
        }
    }

    val toImport = ArrayList<ImportCandidate>()
    val sessionsToImport = ArrayList<ImportSessionCandidate>()
    var skippedDuplicate = 0
    var skippedInvalid = 0
    var skippedOverflow = 0
    val rowLimit = maxRows.coerceAtLeast(0)

    for (row in rows) {
        val day = resolveImportDay(row.day, row.startMillis, zoneOffsetMinutes)
        if (day == null) {
            skippedInvalid++
            continue
        }
        val secondsVal = if (row.seconds == null || (row.seconds is String && row.seconds.isBlank())) {
            0L
        } else {
            anyToLongOrNull(row.seconds)
        }
        val wordsVal = if (row.words == null || (row.words is String && row.words.isBlank())) {
            0L
        } else {
            anyToLongOrNull(row.words)
        }
        if (secondsVal == null || wordsVal == null) {
            skippedInvalid++
            continue
        }
        val seconds = secondsVal
        val words = wordsVal
        if (seconds < 0L || seconds > ManualStatEntry.MAX_SECONDS || words < 0L || words > ManualStatEntry.MAX_WORDS) {
            skippedInvalid++
            continue
        }
        if (seconds == 0L && words == 0L) {
            skippedInvalid++
            continue
        }

        val bkRaw = anyToStringOrNull(row.bookKey)
        val bnRaw = anyToStringOrNull(row.bookName)
        val matchedBook: String? = when {
            bkRaw != null && byKey.containsKey(bkRaw) -> bkRaw
            bkRaw != null && matchBookName(bkRaw) != null -> matchBookName(bkRaw)
            bnRaw != null && matchBookName(bnRaw) != null -> matchBookName(bnRaw)
            else -> null
        }

        if (isSessionSource(row.source)) {
            val sessionBookKey = matchedBook ?: bkRaw.orEmpty()
            val rawKey = anyToStringOrNull(row.key)
            val startMs = anyToLongOrNull(row.startMillis)?.takeIf { it >= 0L }
            val endMs = anyToLongOrNull(row.endMillis)?.takeIf { it >= 0L }
            val primaryKey = sessionImportPrimaryKey(rawKey, day, startMs, endMs, seconds, words, sessionBookKey)
            val fineKey = sessionDedupKey(day, seconds, words, sessionBookKey, startMs)
            val coarseKey = manualDedupKey(day, seconds, words, sessionBookKey)

            val duplicate = (primaryKey in seenSessionPrimary) ||
                (if (startMs != null) {
                    fineKey in seenSessionFine || coarseKey in seenSessionCoarseNoStart
                } else {
                    coarseKey in seenSessionCoarse
                })
            if (duplicate) {
                skippedDuplicate++
                continue
            }
            if (toImport.size + sessionsToImport.size >= rowLimit) {
                skippedOverflow++
                continue
            }

            val resolvedStart = startMs ?: startOfDayMillis(day, zoneOffsetMinutes)
            val resolvedEnd = when {
                endMs != null -> maxOf(resolvedStart, endMs)
                else -> resolvedStart + seconds * 1000L
            }
            seenSessionPrimary.add(primaryKey)
            if (startMs != null) {
                seenSessionFine.add(fineKey)
            } else {
                seenSessionCoarseNoStart.add(coarseKey)
            }
            seenSessionCoarse.add(coarseKey)
            sessionsToImport.add(
                ImportSessionCandidate(
                    key = primaryKey,
                    bookKey = sessionBookKey,
                    day = day,
                    startMillis = resolvedStart,
                    endMillis = resolvedEnd,
                    seconds = seconds,
                    words = words,
                    cfi = anyToStringOrNull(row.cfi),
                ),
            )
        } else {
            val dedupKey = manualDedupKey(day, seconds, words, matchedBook)
            if (dedupKey in seenManual) {
                skippedDuplicate++
                continue
            }
            if (toImport.size + sessionsToImport.size >= rowLimit) {
                skippedOverflow++
                continue
            }
            seenManual.add(dedupKey)
            val note = (anyToStringOrNull(row.note) ?: defaultNote)
                ?.take(ManualStatEntry.MAX_NOTE_CHARS)
                ?.takeIf { it.isNotEmpty() }
            toImport.add(ImportCandidate(day, seconds, words, matchedBook, note))
        }
    }

    return ImportPlan(
        toImport = toImport,
        skippedDuplicate = skippedDuplicate,
        skippedInvalid = skippedInvalid,
        skippedOverflow = skippedOverflow,
        sessionsToImport = sessionsToImport,
    )
}
