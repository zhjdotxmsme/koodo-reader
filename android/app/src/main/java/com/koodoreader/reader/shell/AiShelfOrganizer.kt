package com.koodoreader.reader.shell

import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.feature.translate.JsonValue
import com.koodoreader.feature.translate.MiniJson

/**
 * AI 整理书架：把书目摘要发给已配置的 AI 模型，让它提议书架分组与书名清理，
 * 返回可预览、可逐项确认的建议。纯函数（prompt 构建 + 容错解析），
 * 网络调用留在 [LibraryViewModel]。
 *
 * 隐私：只发送书名/作者/格式/现有书架名，不发送文件内容。
 */
object AiShelfOrganizer {

    /** 一条书架建议：书架名 + 要归入的书。 */
    data class ShelfSuggestion(val title: String, val books: List<BookEntity>)

    /** 一条书名清理建议（旧名 → 新名）。 */
    data class RenameSuggestion(val key: String, val oldName: String, val newName: String)

    data class Suggestion(
        val shelves: List<ShelfSuggestion>,
        val renames: List<RenameSuggestion>,
    )

    fun buildPrompt(books: List<BookEntity>, shelves: Map<String, List<String>>): String {
        val shelfOf = HashMap<String, String>()
        shelves.forEach { (title, keys) -> keys.forEach { shelfOf[it] = title } }
        val lines = books.mapIndexed { index, book ->
            val parts = listOfNotNull(
                book.name?.takeIf { it.isNotBlank() },
                book.author?.takeIf { it.isNotBlank() },
                book.format?.takeIf { it.isNotBlank() },
                shelfOf[book.key]?.let { "shelf: $it" },
            )
            "${index + 1}. ${parts.joinToString(" | ")}"
        }
        val existing = shelves.keys.joinToString(", ").ifEmpty { "(none)" }
        return listOf(
            "You are organizing an ebook library.",
            "Books (numbered):",
            lines.joinToString("\n"),
            "Existing shelves: $existing",
            "Group the books into shelves, reusing an existing shelf name when it fits and " +
                "proposing short new ones otherwise. Also propose title fixes only when a title " +
                "is clearly noisy (file names with urls, extensions, download markers, bracket tags) " +
                "and the real title is obvious.",
            "Return ONLY minified JSON, no markdown:",
            """{"shelves":[{"title":"...","books":[1,2]}],"renames":[{"book":3,"name":"..."}]}""",
            "Rules: a book number appears in at most one shelf; use the given numbers only; " +
                "omit shelves you are unsure about; no explanations.",
        ).joinToString("\n")
    }

    /**
     * 容错解析 AI 回答：取首尾大括号之间的 JSON，忽略越界序号、
     * 空书名、与新名相同的重命名；整体不可解析时返回 null（UI 提示重试）。
     */
    fun parse(answer: String, books: List<BookEntity>): Suggestion? {
        val start = answer.indexOf('{')
        val end = answer.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val root = MiniJson.parse(answer.substring(start, end + 1)) as? JsonValue.JsonObject
            ?: return null
        val shelves = ArrayList<ShelfSuggestion>()
        val shelfArray = root.fields["shelves"] as? JsonValue.JsonArray
        shelfArray?.items?.forEach { item ->
            val obj = item as? JsonValue.JsonObject ?: return@forEach
            val title = (obj.fields["title"] as? JsonValue.JsonString)?.value?.trim()
            if (title.isNullOrEmpty()) return@forEach
            val indices = (obj.fields["books"] as? JsonValue.JsonArray)?.items.orEmpty()
                .mapNotNull { number -> (number as? JsonValue.JsonNumber)?.raw?.toIntOrNull() }
            val grouped = indices.mapNotNull { books.getOrNull(it - 1) }.distinctBy { it.key }
            if (grouped.isNotEmpty()) shelves += ShelfSuggestion(title, grouped)
        }
        val renames = ArrayList<RenameSuggestion>()
        val renameArray = root.fields["renames"] as? JsonValue.JsonArray
        renameArray?.items?.forEach { item ->
            val obj = item as? JsonValue.JsonObject ?: return@forEach
            val index = (obj.fields["book"] as? JsonValue.JsonNumber)?.raw?.toIntOrNull()
                ?: return@forEach
            val newName = (obj.fields["name"] as? JsonValue.JsonString)?.value?.trim()
            if (newName.isNullOrEmpty()) return@forEach
            val book = books.getOrNull(index - 1) ?: return@forEach
            val oldName = book.name.orEmpty()
            if (newName != oldName) renames += RenameSuggestion(book.key, oldName, newName)
        }
        if (shelves.isEmpty() && renames.isEmpty()) return null
        return Suggestion(shelves, renames)
    }
}
