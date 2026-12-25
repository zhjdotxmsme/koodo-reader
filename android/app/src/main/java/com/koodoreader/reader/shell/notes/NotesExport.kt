package com.koodoreader.reader.shell.notes

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.koodoreader.engine.annotate.AnnotationKind
import com.koodoreader.reader.shell.NoteListItem
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 笔记中心导出编码器：纯 Kotlin 字符串处理（无 `org.json`、无 `android.*`），
 * 可在 JVM 单测直接运行。书签、划线、带想法的划线都会完整导出，绝不吞书签。
 */
object NotesExport {

    const val CSV_HEADER: String = "type,bookTitle,author,chapter,date,color,tags,selectedText,noteText,label,cfi"

    /** 语义类型：书签 `bookmark`、有想法正文的 `note`、纯划线 `highlight`。 */
    fun typeOf(item: NoteListItem): String = when {
        item.kind == AnnotationKind.BOOKMARK -> "bookmark"
        item.kind == AnnotationKind.NOTE || item.noteText.isNotBlank() -> "note"
        else -> "highlight"
    }

    /** 可读时间 `yyyy-MM-dd HH:mm`（来自 [NoteOrderOption.sortMillisOf]，解析失败回退原始 date 串）。 */
    fun formatDate(item: NoteListItem): String {
        val millis = NoteOrderOption.sortMillisOf(item)
        if (millis > 0L) {
            return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(millis))
        }
        return item.date.orEmpty()
    }

    /**
     * CSV 单元格转义：先中和公式注入（`=`、`@`、非纯数字的 `+`/`-`、Tab/CR 开头
     * 或前导空格/Tab 后紧跟 `=`/`@` 时前置单引号 `'`），再做双引号翻倍与包裹。
     */
    fun csvCell(value: String): String {
        val stripped = value.trimStart(' ', '\t')
        val needsFormulaGuard = value.isNotEmpty() && (
            stripped.startsWith("=") || stripped.startsWith("@") ||
                value.startsWith("\t") || value.startsWith("\r") ||
                ((value.startsWith("+") || value.startsWith("-")) && value.trim().toDoubleOrNull() == null)
            )
        val safeValue = if (needsFormulaGuard) "'$value" else value
        val needsQuote = safeValue.any { it == ',' || it == '\n' || it == '\r' || it == '"' }
        return if (needsQuote) "\"${safeValue.replace("\"", "\"\"")}\"" else safeValue
    }

    /** 手写 JSON 字符串转义（不含首尾引号）：处理反斜杠、引号、换行、制表与控制字符。 */
    fun escapeJson(raw: String): String {
        val sb = StringBuilder(raw.length + 16)
        for (ch in raw) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> {
                    if (ch.code < 0x20 || ch.code in 0xD800..0xDFFF) {
                        val hex = ch.code.toString(16).uppercase(Locale.US)
                        sb.append("\\u")
                        repeat(4 - hex.length) { sb.append('0') }
                        sb.append(hex)
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        return sb.toString()
    }

    private fun jsonString(value: String): String = "\"${escapeJson(value)}\""

    private fun jsonStringOrNull(value: String?): String =
        if (value == null) "null" else jsonString(value)

    /**
     * CSV 编码（带 UTF-8 BOM `\uFEFF`，方便 Excel 直接打开中文）。
     * 空列表返回只有表头的合法 CSV，不抛异常。
     */
    fun toCsv(
        items: List<NoteListItem>,
        bookTitles: Map<String, String>,
        bookAuthors: Map<String, String?> = emptyMap(),
    ): String {
        val sb = StringBuilder()
        sb.append('\uFEFF').append(CSV_HEADER).append('\n')
        items.forEach { item ->
            val row = listOf(
                typeOf(item),
                bookTitles[item.bookKey].orEmpty(),
                bookAuthors[item.bookKey].orEmpty(),
                item.chapter,
                formatDate(item),
                item.color?.toString().orEmpty(),
                item.tags.joinToString("; "),
                item.selectedText,
                item.noteText,
                item.label,
                item.cfi.orEmpty(),
            )
            sb.append(row.joinToString(",") { csvCell(it) }).append('\n')
        }
        return sb.toString()
    }

    /**
     * JSON 数组编码（手写拼接与转义）。每项包含 `type`/`kind`、`bookKey`、`bookTitle`、
     * `author`、`chapter`、`selectedText`、`noteText`、`label`、`cfi`、`percentage`、
     * `tags` 数组以及 `date` 字符串与 `timestamp` 毫秒。空列表返回 `[]`。
     */
    fun toJson(
        items: List<NoteListItem>,
        bookTitles: Map<String, String>,
        bookAuthors: Map<String, String?> = emptyMap(),
    ): String {
        if (items.isEmpty()) return "[]"
        val sb = StringBuilder()
        sb.append("[\n")
        items.forEachIndexed { index, item ->
            if (index > 0) sb.append(",\n")
            val tagsJson = item.tags.joinToString(prefix = "[", postfix = "]") { jsonString(it) }
            val chapterIndexJson = item.chapterIndex?.toString() ?: "null"
            val colorJson = item.color?.toString() ?: "null"
            sb.append("  {")
            sb.append("\"type\":").append(jsonString(typeOf(item))).append(",")
            sb.append("\"kind\":").append(jsonString(item.kind.name)).append(",")
            sb.append("\"key\":").append(jsonString(item.key)).append(",")
            sb.append("\"uiKey\":").append(jsonString(item.uiKey)).append(",")
            sb.append("\"bookKey\":").append(jsonString(item.bookKey)).append(",")
            sb.append("\"bookTitle\":").append(jsonString(bookTitles[item.bookKey].orEmpty())).append(",")
            sb.append("\"author\":").append(jsonString(bookAuthors[item.bookKey].orEmpty())).append(",")
            sb.append("\"chapter\":").append(jsonString(item.chapter)).append(",")
            sb.append("\"chapterIndex\":").append(chapterIndexJson).append(",")
            sb.append("\"selectedText\":").append(jsonString(item.selectedText)).append(",")
            sb.append("\"noteText\":").append(jsonString(item.noteText)).append(",")
            sb.append("\"label\":").append(jsonString(item.label)).append(",")
            sb.append("\"cfi\":").append(jsonStringOrNull(item.cfi)).append(",")
            sb.append("\"percentage\":").append(jsonString(item.percentage)).append(",")
            sb.append("\"color\":").append(colorJson).append(",")
            sb.append("\"tags\":").append(tagsJson).append(",")
            sb.append("\"date\":").append(jsonString(formatDate(item))).append(",")
            sb.append("\"timestamp\":").append(NoteOrderOption.sortMillisOf(item))
            sb.append("}")
        }
        sb.append("\n]")
        return sb.toString()
    }

    /**
     * 按书分组的 Markdown（`# 书名`）：
     * - 书签：`> [书签] label`
     * - 划线：引用块 `> 原文`（多行逐行加 `> `）
     * - 想法：普通段落 `noteText`
     * - 章节 / 日期 / 标签：`<sub>...</sub>` 小字行
     */
    fun toMarkdown(
        items: List<NoteListItem>,
        bookTitles: Map<String, String>,
        bookmarkLabel: String = "书签",
    ): String {
        if (items.isEmpty()) return ""
        val bookmarkTag = bookmarkLabel.trim().ifEmpty { "书签" }
        val grouped = items.groupBy { it.bookKey }
        val sb = StringBuilder()
        grouped.forEach { (bookKey, list) ->
            if (sb.isNotEmpty()) sb.append("\n\n")
            val title = bookTitles[bookKey].orEmpty().ifBlank { bookKey }.ifBlank { "—" }.trim()
            sb.append("# ").append(title).append("\n")
            list.forEach { item ->
                sb.append("\n")
                if (item.kind == AnnotationKind.BOOKMARK) {
                    val bookmarkText = item.label.ifBlank { item.chapter }.trim()
                    if (bookmarkText.isNotEmpty()) {
                        sb.append("> [$bookmarkTag] ").append(bookmarkText).append("\n")
                    } else {
                        sb.append("> [$bookmarkTag]\n")
                    }
                } else {
                    if (item.selectedText.isNotBlank()) {
                        val quote = item.selectedText.trim()
                            .replace("\r\n", "\n")
                            .replace('\r', '\n')
                            .replace("\n", "\n> ")
                        sb.append("> ").append(quote).append("\n\n")
                    }
                    if (item.noteText.isNotBlank()) {
                        sb.append(item.noteText.trim()).append("\n\n")
                    }
                }
                val meta = buildList {
                    if (item.chapter.isNotBlank()) add(item.chapter.trim())
                    val dateText = formatDate(item)
                    if (dateText.isNotBlank()) add(dateText)
                    if (item.tags.isNotEmpty()) add(item.tags.joinToString(", "))
                }.joinToString(" · ")
                if (meta.isNotBlank()) {
                    val escapedMeta = meta
                        .replace("&", "&amp;")
                        .replace("<", "&lt;")
                        .replace(">", "&gt;")
                    sb.append("\n<sub>").append(escapedMeta).append("</sub>\n")
                }
            }
        }
        return sb.toString().trimEnd() + "\n"
    }

    /**
     * 生成带时间戳的唯一化导出文件名（纯函数，给定 [timestampMillis] 结果确定）。
     * 例如 `notes-20261223-101530.csv` 或 `三体-notes-20261223-101530.md`。
     */
    fun buildFileName(
        extension: String,
        bookTitle: String? = null,
        timestampMillis: Long = System.currentTimeMillis(),
    ): String {
        val cleanExt = extension.trim().lowercase(Locale.US).ifBlank { "txt" }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(timestampMillis))
        val slug = sanitizeFileSlug(bookTitle.orEmpty())
        return if (slug.isEmpty()) {
            "notes-$stamp.$cleanExt"
        } else {
            "$slug-notes-$stamp.$cleanExt"
        }
    }

    internal fun sanitizeFileSlug(raw: String): String =
        raw.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .trim()
            .trimEnd('.', ' ')
            .let { com.koodoreader.core.common.Utf16Clusters.takeSafe(it, 40) }
            .trimEnd('.', ' ')

    internal fun uniqueFileIn(dir: File, fileName: String): File {
        val direct = File(dir, fileName)
        if (!direct.exists()) return direct
        val dot = fileName.lastIndexOf('.')
        val base = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        var index = 1
        while (true) {
            val candidate = File(dir, "$base-$index$ext")
            if (!candidate.exists()) return candidate
            index++
        }
    }
}

/** 菜单里三种清晰的导出格式（合并掉重复的两个 Markdown）。 */
enum class NotesExportFormat(val labelKey: String, val extension: String, val mimeType: String) {
    CSV("Export CSV", "csv", "text/csv"),
    JSON("Export JSON", "json", "application/json"),
    MARKDOWN("Export Markdown", "md", "text/markdown"),
}

/** Android 侧落盘 + FileProvider 分享（与纯编码器分离，保证 [NotesExport] 字节码零 Android 依赖）。 */
object NotesExportSharer {

    suspend fun exportAndShare(
        context: Context,
        format: NotesExportFormat,
        items: List<NoteListItem>,
        bookTitles: Map<String, String>,
        bookAuthors: Map<String, String?> = emptyMap(),
        bookTitleSlug: String? = null,
        successMessage: String,
        emptyMessage: String,
        failureMessage: String,
        bookmarkLabel: String = "书签",
    ): Boolean {
        if (items.isEmpty()) {
            withContext(Dispatchers.Main) { toast(context, emptyMessage) }
            return false
        }

        val fileResult = withContext(Dispatchers.IO) {
            runCatching {
                val content = when (format) {
                    NotesExportFormat.CSV -> NotesExport.toCsv(items, bookTitles, bookAuthors)
                    NotesExportFormat.JSON -> NotesExport.toJson(items, bookTitles, bookAuthors)
                    NotesExportFormat.MARKDOWN -> NotesExport.toMarkdown(items, bookTitles, bookmarkLabel)
                }
                val dir = File(context.cacheDir, "data-export").apply { mkdirs() }
                val name = NotesExport.buildFileName(format.extension, bookTitleSlug)
                val target = NotesExport.uniqueFileIn(dir, name)
                target.writeText(content, Charsets.UTF_8)
                target
            }
        }

        val file = fileResult.getOrNull()
        if (file == null) {
            withContext(Dispatchers.Main) { toast(context, failureMessage) }
            return false
        }

        val shared = withContext(Dispatchers.Main) {
            runCatching {
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file,
                )
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = format.mimeType
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(intent, null))
            }.isSuccess
        }
        withContext(Dispatchers.Main) {
            toast(context, if (shared) successMessage else failureMessage)
        }
        return shared
    }
}
