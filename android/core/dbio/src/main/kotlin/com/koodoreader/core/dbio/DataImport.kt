package com.koodoreader.core.dbio

import java.io.File

/**
 * Desktop CSV/JSON data importer — mirror of the desktop
 * `src/utils/file/importData.ts` (`importNotesData` flow).
 *
 * Native tracks accept:
 *  - one or more `.csv` / `.json` files
 *  - every row carries `exportType ∈ {note, highlight, dictionaryHistory}`
 *  - `bookKey`/`bookMd5` resolve against a caller-supplied book index
 *  - missing books surface a `missing` set; callers decide whether to abort
 *
 * Pure JVM (no Android dep). Encoding tolerant: BOM, CRLF, quoted CSV
 * fields with `""` escape, JSON deep arrays/objects preserved as raw
 * strings (the desktop treats `tag` as a stringified JSON array).
 */
object DataImport {

    enum class ExportType { NOTE, HIGHLIGHT, DICTIONARY_HISTORY, UNKNOWN;
        companion object {
            fun of(raw: String?): ExportType = when (raw?.lowercase()) {
                "note" -> NOTE
                "highlight" -> HIGHLIGHT
                "dictionaryhistory" -> DICTIONARY_HISTORY
                else -> UNKNOWN
            }
        }
    }

    data class DecodedRow(
        val exportType: ExportType,
        val raw: Map<String, String>,
    )

    /**
     * Book match info the importer uses to rewrite `bookKey` from `bookMd5`
     * when the source row points at an unknown key (the desktop does the
     * same in `importNotesData`). [byTitle] is the fallback for sources that
     * carry no keys at all (Kindle clippings): normalized title → book key.
     */
    data class BookIndex(
        val byKey: Map<String, String>, // key -> name
        val byMd5: Map<String, String>, // md5 -> key
        val byTitle: Map<String, String> = emptyMap(), // normalized title -> key
    )

    data class Outcome(
        val records: List<DecodedRow>,
        val resolvedKeys: List<String>, // bookKey after rewriting
        val missingBookNames: List<String>,
        val importedCount: Int,
        val skippedCount: Int,
    )

    /** Read text from disk (BOM tolerated). Returns null on read failure. */
    fun readText(file: File): String? = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()

    /** Detect by extension; CSV takes precedence when the content is empty. */
    fun decodeFile(name: String, content: String): List<DecodedRow> {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "json" -> decodeJson(content)
            "csv" -> decodeCsv(content)
            // Kindle「My Clippings.txt」等纯文本笔记。
            "txt", "md" -> decodeKindleClippings(content)
            else -> decodeCsv(content)
                .ifEmpty { decodeJson(content) }
                .ifEmpty { decodeKindleClippings(content) }
        }
    }

    /**
     * Kindle `My Clippings.txt` 解析（对照 Reeden 的“从其他 App 导入阅读数据”）。
     *
     * 条目以 `==========` 分隔：
     * ```
     * 三体 (刘慈欣)
     * - Your Highlight on page 12 | Location 100-105 | Added on Monday, January 1, 2024 10:00:00 PM
     *
     * 高亮正文
     * ==========
     * ```
     * 产出与 CSV/JSON 相同的 [DecodedRow]（键名对齐 NoteEntity 导入字段）：
     *  - `exportType`：Highlight → highlight，Note → note，Bookmark 无正文 → 丢弃
     *  - `bookName` / `bookAuthor`：标题行（末尾括号是作者）
     *  - `text`：高亮正文；`notes`：Kindle 笔记正文
     *  - `date`：`Added on …` 解析为 `yyyy-MM-dd HH:mm:ss`（解析失败保留原文）
     *  - `key`：`kindle-` + 书名/位置/正文的 MD5（重复导入自动去重）
     *
     * Kindle 的 Location 不是 CFI，不写入位置字段（笔记列表可见，锚点需后续修复/手动定位）。
     */
    fun decodeKindleClippings(content: String): List<DecodedRow> {
        val text = if (content.isNotEmpty() && content[0] == '\ufeff') content.substring(1) else content
        val rows = ArrayList<DecodedRow>()
        val entries = text.replace("\r\n", "\n").split(Regex("\n?={10}\n?"))
        for (entry in entries) {
            val lines = entry.trim('\n').lines()
            if (lines.size < 3) continue
            val titleLine = lines[0].trim()
            if (titleLine.isEmpty()) continue
            val metaLine = lines[1]
            val marker = when {
                metaLine.contains("Highlight", ignoreCase = true) -> "highlight"
                metaLine.contains("Note", ignoreCase = true) -> "note"
                metaLine.contains("Bookmark", ignoreCase = true) -> "bookmark"
                else -> continue
            }
            val body = lines.drop(2).joinToString("\n").trim()
            if (body.isEmpty()) continue
            val (bookName, author) = splitKindleTitle(titleLine)
            if (bookName.isEmpty()) continue
            val location = Regex("Location\\s+(\\d+)(?:-(\\d+))?").find(metaLine)
                ?.let { m ->
                    val end = m.groupValues.getOrNull(2).orEmpty()
                    if (end.isEmpty()) m.groupValues[1] else "${m.groupValues[1]}-$end"
                }.orEmpty()
            val addedOn = Regex("Added on (.+)$").find(metaLine)?.groupValues?.get(1)?.trim().orEmpty()
            val raw = HashMap<String, String>()
            raw["key"] = "kindle-" + md5Hex("$bookName|$location|$body")
            raw["bookName"] = bookName
            raw["bookAuthor"] = author
            raw["date"] = formatKindleDate(addedOn)
            raw["percentage"] = ""
            when (marker) {
                "highlight" -> {
                    raw["exportType"] = "highlight"
                    raw["text"] = body
                }
                else -> {
                    raw["exportType"] = "note"
                    raw["notes"] = body
                }
            }
            rows += DecodedRow(ExportType.of(raw["exportType"]), raw)
        }
        return rows
    }

    /** `三体 (刘慈欣)` → `三体` / `刘慈欣`；末尾括号视为作者。 */
    private fun splitKindleTitle(line: String): Pair<String, String> {
        val m = Regex("^(.*?)\\s*\\(([^()]*)\\)\\s*$").find(line)
        return if (m != null) {
            val name = m.groupValues[1].trim()
            val author = m.groupValues[2].trim()
            if (name.isEmpty()) line.trim() to "" else name to author
        } else {
            line.trim() to ""
        }
    }

    private val KINDLE_DATE_FORMATS = listOf(
        "EEEE, MMMM d, yyyy h:mm:ss a",
        "EEEE, d MMMM yyyy HH:mm:ss",
        "EEEE, MMM d, yyyy h:mm:ss a",
    )

    /** `Added on …` → `yyyy-MM-dd HH:mm:ss`；无法解析时原样返回。 */
    internal fun formatKindleDate(raw: String): String {
        if (raw.isEmpty()) return ""
        for (pattern in KINDLE_DATE_FORMATS) {
            val parsed = runCatching {
                java.text.SimpleDateFormat(pattern, java.util.Locale.ENGLISH)
                    .parse(raw)
            }.getOrNull()
            if (parsed != null) {
                return java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.ROOT)
                    .format(parsed)
            }
        }
        return raw
    }

    private fun md5Hex(value: String): String {
        val digest = java.security.MessageDigest.getInstance("MD5")
            .digest(value.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * 书名归一（笔记导入的书籍匹配用）：去掉扩展名与括号说明、统一全半角、
     * 小写、只留字母数字。卷册标记（(上)/(下)/第2卷）保留，否则笔记会挂到
     * 同名的另一卷上。
     */
    fun normalizeTitle(raw: String): String {
        var t = raw.trim()
        t = t.replace(Regex("\\.(txt|epub|mobi|azw3|pdf|docx?)$", RegexOption.IGNORE_CASE), "")
        t = t.replace(Regex("^[\\[【（(][^\\[\\]【】（）()]*[\\]】）)]"), " ")
        while (true) {
            val m = Regex("[\\[【（(]([^\\[\\]【】（）()]*)[\\]】）)]\\s*$").find(t) ?: break
            if (VOLUME_MARKER.matches(m.groupValues[1].trim())) break
            t = t.removeRange(m.range)
        }
        val normalized = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFKC)
            .lowercase(java.util.Locale.ROOT)
        return normalized.filter { it.isLetterOrDigit() }
    }

    private val VOLUME_MARKER = Regex(
        "^(上|中|下|前|后|续|终|全集|完本|" +
            "第?\\s*[0-9一二三四五六七八九十百千]+\\s*[卷册部集篇]|卷\\s*[0-9一二三四五六七八九十百千]+)$",
    )

    /**
     * Parse a CSV string. Strips the BOM, splits on `\n`, accepts `\r` as a
     * line terminator, parses `"…"` fields with `""` escape and embedded
     * commas. The header row must contain `key`; missing → empty list.
     *
     * Why no `kotlin-csv` dep: the desktop parser is in `export.ts` and we
     * need identical edge-case behaviour (BOM, CRLF, empty cells).
     */
    internal fun decodeCsv(content: String): List<DecodedRow> {
        val text = if (content.isNotEmpty() && content[0] == '\ufeff') content.substring(1) else content
        val rows = parseCsv(text)
        if (rows.size < 2) return emptyList()
        val header = rows[0].map { it.trim() }
        if (!header.contains("key")) return emptyList()
        return rows.drop(1).map { cells ->
            val obj = HashMap<String, String>()
            header.forEachIndexed { idx, name ->
                if (name.isNotEmpty()) obj[name] = cells.getOrElse(idx) { "" }
            }
            DecodedRow(ExportType.of(obj["exportType"]), obj)
        }
    }

    /** Parse a JSON array of objects; return empty on non-array/non-object. */
    internal fun decodeJson(content: String): List<DecodedRow> {
        val trimmed = content.trim()
        if (trimmed.isEmpty() || trimmed[0] != '[') return emptyList()
        // Counted by hand: we only need the top-level array shape and string
        // values; a tiny recursive descent parser avoids pulling kotlinx-serialization
        // into a pure JVM test module and matches desktop token-by-token semantics.
        val parser = JsonParser(trimmed)
        val items = parser.parseArray() ?: return emptyList()
        return items.mapNotNull { item ->
            val map = item as? Map<*, *> ?: return@mapNotNull null
            val str = HashMap<String, String>()
            map.forEach { (k, v) ->
                str[k?.toString() ?: ""] = jsonStringify(v)
            }
            DecodedRow(ExportType.of(str["exportType"]), str)
        }
    }

    /**
     * For every decoded row, attach a bookKey (rewriting from md5 when
     * possible) and collect books the importer cannot find. Caller decides
     * whether `missingBookNames` is a hard or soft failure (the desktop
     * shows a `vex` dialog and aborts).
     */
    fun resolveBooks(rows: List<DecodedRow>, books: BookIndex): Pair<List<DecodedRow>, List<String>> {
        val missing = LinkedHashSet<String>()
        val out = rows.map { row ->
            val md5 = row.raw["bookMd5"].orEmpty()
            val key = row.raw["bookKey"].orEmpty()
            val titleKey = normalizeTitle(row.raw["bookName"].orEmpty())
            val resolvedKey: String = when {
                key.isNotEmpty() && books.byKey[key] != null -> key
                md5.isNotEmpty() && books.byMd5[md5] != null -> books.byMd5.getValue(md5)
                // 无 key/md5 的来源（Kindle 等）按归一后的书名匹配。
                titleKey.isNotEmpty() && books.byTitle[titleKey] != null -> books.byTitle.getValue(titleKey)
                else -> key
            }
            val known = resolvedKey.isNotEmpty() && books.byKey[resolvedKey] != null
            if (!known) {
                val name = row.raw["bookName"].orEmpty().ifBlank { "Unknown book" }
                missing.add(name)
            }
            row.copy(
                raw = row.raw.toMutableMap().apply {
                    put("bookKey", resolvedKey)
                },
            )
        }
        return out to missing.toList()
    }

    /**
     * Deduplicate by primary key (`key` column) against an existing-key set.
     * Desktop does the same one-pass: existing → skip, fresh → import.
     */
    fun dedupe(rows: List<DecodedRow>, existingKeys: Set<String>): Pair<List<DecodedRow>, Int> {
        val seen = HashSet<String>()
        var skipped = 0
        val out = mutableListOf<DecodedRow>()
        rows.forEach { row ->
            val key = row.raw["key"].orEmpty()
            if (key.isEmpty() || !seen.add(key) || existingKeys.contains(key)) {
                if (key.isNotEmpty() && existingKeys.contains(key)) skipped++
                return@forEach
            }
            out.add(row)
        }
        return out to skipped
    }

    // ----------------------------------------------------- parser helpers

    /**
     * Convert a CSV blob into rows. Tolerant of trailing blank lines and
     * mixed line endings. Returns the rows with their trailing blank
     * filtered out (same as the desktop `parseCsvText`).
     */
    private fun parseCsv(text: String): List<List<String>> {
        val rows = mutableListOf<MutableList<String>>()
        var row = mutableListOf<String>()
        var field = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (inQuotes) {
                when {
                    c == '"' && i + 1 < text.length && text[i + 1] == '"' -> {
                        field.append('"'); i += 2
                    }
                    c == '"' -> { inQuotes = false; i++ }
                    else -> { field.append(c); i++ }
                }
            } else when (c) {
                '"' -> { inQuotes = true; i++ }
                ',' -> { row.add(field.toString()); field = StringBuilder(); i++ }
                '\r' -> { i++ }
                '\n' -> {
                    row.add(field.toString()); field = StringBuilder()
                    if (row.isNotEmpty() || rows.isNotEmpty()) rows.add(row)
                    row = mutableListOf()
                    i++
                }
                else -> { field.append(c); i++ }
            }
        }
        if (field.isNotEmpty() || row.isNotEmpty()) {
            row.add(field.toString()); rows.add(row)
        }
        return rows.filter { it.size > 1 || it.firstOrNull() != "" }
    }

    /** Tiny recursive-descent JSON parser sufficient for desktop exports. */
    private class JsonParser(private val src: String) {
        private var i = 0
        fun parseArray(): List<Any?>? {
            skipWs()
            if (peek() != '[') return null
            consume('[')
            val out = mutableListOf<Any?>()
            skipWs()
            if (peek() == ']') { consume(']'); return out }
            while (true) {
                skipWs()
                out.add(parseValue())
                skipWs()
                when (peek()) {
                    ',' -> { consume(','); continue }
                    ']' -> { consume(']'); return out }
                    else -> return null
                }
            }
        }

        private fun parseValue(): Any? {
            skipWs()
            return when (val c = peek()) {
                '"' -> parseString()
                '[' -> parseArrayValue()
                '{' -> parseObject()
                't', 'f' -> parseBool()
                'n' -> parseNull()
                else -> if (c == '-' || c in '0'..'9') parseNumber() else null
            }
        }

        private fun parseArrayValue(): List<Any?> {
            consume('[')
            val out = mutableListOf<Any?>()
            skipWs()
            if (peek() == ']') { consume(']'); return out }
            while (true) {
                skipWs(); out.add(parseValue()); skipWs()
                when (peek()) {
                    ',' -> { consume(','); continue }
                    ']' -> { consume(']'); return out }
                    else -> return out
                }
            }
        }

        private fun parseObject(): Map<String, Any?> {
            consume('{')
            val out = LinkedHashMap<String, Any?>()
            skipWs()
            if (peek() == '}') { consume('}'); return out }
            while (true) {
                skipWs()
                val k = parseString()
                skipWs()
                consume(':')
                out[k] = parseValue()
                skipWs()
                when (peek()) {
                    ',' -> { consume(','); continue }
                    '}' -> { consume('}'); return out }
                    else -> return out
                }
            }
        }

        private fun parseString(): String {
            consume('"')
            val sb = StringBuilder()
            while (i < src.length) {
                val c = src[i]
                if (c == '\\') {
                    val next = src.getOrNull(i + 1) ?: break
                    sb.append(when (next) {
                        '"' -> '"'; '\\' -> '\\'; '/' -> '/'
                        'n' -> '\n'; 'r' -> '\r'; 't' -> '\t'; 'b' -> '\b'; 'f' -> '\u000C'
                        'u' -> {
                            val hex = src.substring(i + 2, i + 6)
                            i += 4
                            hex.toInt(16).toChar()
                        }
                        else -> next
                    })
                    i += 2
                } else if (c == '"') {
                    i++; return sb.toString()
                } else {
                    sb.append(c); i++
                }
            }
            return sb.toString()
        }

        private fun parseBool(): Boolean {
            return if (src.startsWith("true", i)) { i += 4; true }
            else if (src.startsWith("false", i)) { i += 5; false }
            else false
        }

        private fun parseNull(): Any? {
            return if (src.startsWith("null", i)) { i += 4; null } else null
        }

        private fun parseNumber(): Any {
            val start = i
            if (peek() == '-') i++
            while (i < src.length && (src[i].isDigit() || src[i] == '.' || src[i] == 'e' || src[i] == 'E' || src[i] == '+' || src[i] == '-')) {
                i++
            }
            val text = src.substring(start, i)
            return if (text.contains('.') || text.contains('e') || text.contains('E')) text.toDouble()
            else text.toLong()
        }

        private fun peek(): Char? = src.getOrNull(i)
        private fun consume(c: Char) {
            if (peek() == c) i++ else error("expected '$c' at $i")
        }

        private fun skipWs() {
            while (i < src.length && src[i].isWhitespace()) i++
        }
    }

    private fun jsonStringify(v: Any?): String = when (v) {
        null -> ""
        is String -> v
        is Boolean -> if (v) "true" else "false"
        is Long, is Int -> v.toString()
        is Double, is Float -> v.toString()
        else -> v.toString()
    }
}
