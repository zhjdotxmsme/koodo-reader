package com.koodoreader.engine.annotate

/**
 * Annotation exporter (P0-6 item 5).
 *
 * ## Formats
 *
 * | [Format] | shape |
 * |---|---|
 * | [Format.TEXT] | plain text, one block per annotation |
 * | [Format.MARKDOWN] | blockquoted excerpt + note, grouped by chapter |
 * | [Format.JSON] | one object per annotation, every model field |
 * | [Format.CLIPBOARD] | compact single-paragraph text for a paste |
 * | [Format.CARD] | a share-card layout spec (see [CardSpec]) |
 *
 * ## Overlapping ranges are exported SEPARATELY
 *
 * Two annotations over the same words produce two entries — never one merged
 * entry. Merging would make the export disagree with what the reader shows
 * (both bands are drawn, layered) and would silently drop the user's second
 * note. [order] sorts by position first, so overlapping entries end up
 * adjacent in the output and read as the stack they are.
 *
 * ## Pure JVM
 *
 * No Android types: the caller writes the returned string wherever it wants
 * (a file, a share Intent, the clipboard). [Format.CARD] returns a [CardSpec]
 * of layout numbers rather than a Bitmap, because this module must not depend
 * on the Android graphics stack — the host renders it.
 */
object AnnotationExport {

    enum class Format { TEXT, MARKDOWN, JSON, CLIPBOARD, CARD }

    /**
     * Ordering for an export.
     *
     * [POSITION] is the reading order (position, then creation time) and is the
     * default: an export should read like the book. [CREATED] is chronological,
     * for "what did I note this week". Both break ties on [Annotation.key] so
     * two annotations created in the same millisecond cannot swap places
     * between two runs of the same export.
     */
    enum class Order { POSITION, CREATED }

    /** One export entry: an annotation plus the book/chapter labels to show. */
    data class Entry(
        val annotation: Annotation,
        val bookTitle: String = "",
        val bookAuthor: String = "",
    )

    /**
     * A share card's layout, in dp.
     *
     * Returned instead of an image: this module is pure JVM, so it decides the
     * layout and the host paints it. Every dimension is finite and positive, so
     * a caller can build a Canvas without defensive checks.
     */
    data class CardSpec(
        val title: String,
        val author: String,
        val chapter: String,
        val excerpt: String,
        val note: String,
        val dateLabel: String,
        val accentArgb: Long,
        val widthDp: Int = 360,
        val paddingDp: Int = 24,
        val excerptFontSp: Int = 18,
        val noteFontSp: Int = 14,
        val metaFontSp: Int = 11,
        val cornerRadiusDp: Int = 16,
    )

    /**
     * Sort entries for export.
     *
     * Position order goes through [CfiAnchor.compare] — the same total order
     * the reader uses — never a local CFI comparison (ADR-002).
     */
    fun order(entries: List<Entry>, by: Order = Order.POSITION): List<Entry> = when (by) {
        Order.CREATED -> entries.sortedWith(
            compareBy<Entry> { it.annotation.createdAt }.thenBy { it.annotation.key },
        )
        Order.POSITION -> entries.sortedWith(
            // The comparator type is spelled out because `Comparator { a, b -> }`
            // alone leaves `a` / `b` untyped, and `.thenBy` then cannot infer
            // the selector's receiver either.
            Comparator<Entry> { a, b ->
                val cmp = runCatching {
                    CfiAnchor.compare(a.annotation.cfiStart, b.annotation.cfiStart)
                }.getOrDefault(0)
                if (cmp != 0) cmp else a.annotation.createdAt.compareTo(b.annotation.createdAt)
            }.thenBy { it.annotation.key },
        )
    }

    /** Export [entries] as [format]. */
    fun export(
        entries: List<Entry>,
        format: Format,
        by: Order = Order.POSITION,
    ): String {
        val sorted = order(entries, by)
        return when (format) {
            Format.TEXT -> toText(sorted)
            Format.MARKDOWN -> toMarkdown(sorted)
            Format.JSON -> toJson(sorted)
            Format.CLIPBOARD -> toClipboard(sorted)
            Format.CARD -> toCardText(sorted)
        }
    }

    /** The share-card layout for the FIRST entry; null when there is none. */
    fun cardFor(entry: Entry): CardSpec? {
        val a = entry.annotation
        if (a.selectedText.isBlank() && a.noteText.isBlank()) return null
        val parts = a.dateParts()
        return CardSpec(
            title = entry.bookTitle.ifBlank { "Unknown book" },
            author = entry.bookAuthor,
            chapter = a.chapter,
            excerpt = a.selectedText,
            note = a.noteText,
            dateLabel = "%04d-%02d-%02d".format(parts.year, parts.month, parts.day),
            accentArgb = HighlightPalette.argb(a.color),
        )
    }

    // ── formats ───────────────────────────────────────────────────────────

    private fun toText(entries: List<Entry>): String = buildString {
        var lastChapter: String? = null
        entries.forEach { e ->
            val a = e.annotation
            if (a.chapter.isNotBlank() && a.chapter != lastChapter) {
                if (isNotEmpty()) append('\n')
                append("== ").append(a.chapter).append(" ==\n")
                lastChapter = a.chapter
            }
            if (a.selectedText.isNotBlank()) append(a.selectedText).append('\n')
            if (a.noteText.isNotBlank()) append("Note: ").append(a.noteText).append('\n')
            append('\n')
        }
    }.trimEnd() + "\n"

    private fun toMarkdown(entries: List<Entry>): String = buildString {
        val groups = LinkedHashMap<String, MutableList<Entry>>()
        entries.forEach { e ->
            groups.getOrPut(e.bookTitle.ifBlank { "Unknown book" }) { mutableListOf() }.add(e)
        }
        groups.forEach { (book, rows) ->
            append("## ").append(book).append("\n\n")
            val author = rows.first().bookAuthor
            if (author.isNotBlank()) append("*").append(author).append("*\n\n")
            var lastChapter: String? = null
            rows.forEach { e ->
                val a = e.annotation
                if (a.chapter.isNotBlank() && a.chapter != lastChapter) {
                    append("### ").append(a.chapter).append("\n\n")
                    lastChapter = a.chapter
                }
                if (a.selectedText.isNotBlank()) {
                    append("> ").append(a.selectedText.replace("\n", "\n> ")).append("\n\n")
                }
                if (a.noteText.isNotBlank()) append("**Note:** ").append(a.noteText).append("\n\n")
                append("---\n\n")
            }
        }
    }

    /**
     * One JSON object per annotation, every model field included.
     *
     * Overlapping annotations produce overlapping objects — the array is never
     * deduplicated by position. Serialized through [JsonValue] so the escaping
     * rules match the rest of the module instead of being re-implemented.
     */
    private fun toJson(entries: List<Entry>): String {
        val objects = entries.map { e ->
            val a = e.annotation
            JsonValue.JsonObject(
                "key" to JsonValue.of(a.key),
                "bookKey" to JsonValue.of(a.bookKey),
                "bookTitle" to JsonValue.of(e.bookTitle),
                "bookAuthor" to JsonValue.of(e.bookAuthor),
                "kind" to JsonValue.of(a.kind.name),
                "cfiStart" to JsonValue.of(a.cfiStart),
                "cfiEnd" to JsonValue.of(a.cfiEnd ?: ""),
                "chapterHref" to JsonValue.of(a.chapterHref),
                "chapter" to JsonValue.of(a.chapter),
                "chapterIndex" to JsonValue.of(a.chapterIndex),
                "selectedText" to JsonValue.of(a.selectedText),
                "noteText" to JsonValue.of(a.noteText),
                "percentage" to JsonValue.of(a.percentage),
                "color" to JsonValue.of(a.color.hex),
                "style" to JsonValue.of(a.style.key),
                // Null offsets stay null in JSON rather than becoming "" — a
                // consumer must be able to tell "not an offset-addressed
                // format" from "offset 0".
                "startOffset" to (a.startOffset?.let { JsonValue.of(it) } ?: JsonValue.JsonNull),
                "endOffset" to (a.endOffset?.let { JsonValue.of(it) } ?: JsonValue.JsonNull),
                "tags" to JsonValue.stringArray(a.tags),
                "createdAt" to JsonValue.of(a.createdAt),
                "updatedAt" to JsonValue.of(a.updatedAt),
            )
        }
        return toJsonString(JsonValue.JsonArray(objects))
    }

    /**
     * Compact paste text: one line per annotation, no headings.
     *
     * A clipboard paste lands in someone else's document, so it carries the
     * quote and the note and nothing else — no chapter scaffolding, no dates.
     */
    private fun toClipboard(entries: List<Entry>): String = entries.joinToString("\n") { e ->
        val a = e.annotation
        val quote = a.selectedText.replace("\n", " ").trim()
        val note = a.noteText.replace("\n", " ").trim()
        when {
            quote.isNotBlank() && note.isNotBlank() -> "\"$quote\" — $note"
            quote.isNotBlank() -> "\"$quote\""
            note.isNotBlank() -> note
            else -> ""
        }
    }.trim()

    /** Human-readable card text (the host paints the real card from [cardFor]). */
    private fun toCardText(entries: List<Entry>): String = buildString {
        entries.forEach { e ->
            val spec = cardFor(e)
            if (spec == null) {
                append("(nothing to export)\n")
                return@forEach
            }
            append(spec.title).append('\n')
            if (spec.author.isNotBlank()) append(spec.author).append('\n')
            if (spec.chapter.isNotBlank()) append(spec.chapter).append('\n')
            if (spec.excerpt.isNotBlank()) append("\"").append(spec.excerpt).append("\"\n")
            if (spec.note.isNotBlank()) append("Note: ").append(spec.note).append('\n')
            append(spec.dateLabel).append("\n\n")
        }
    }.trimEnd() + "\n"
}
