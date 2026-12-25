package com.koodoreader.reader.reader

import com.koodoreader.core.importer.TocItem

/**
 * The one directory shape the reader's panel consumes.
 *
 * ## Why the mapping lives here
 *
 * Three render tracks produce a directory in three different shapes:
 *
 *  - the native track produces `ChapterDescriptor`s (id, title, level, size),
 *  - the Foliate (WebView) track produces `FoliateHostBridge.TocItem`s
 *    (label, href, cfi, depth),
 *  - PDF produces an outline tree with page numbers.
 *
 * The panel used to take a different list from each, which is why the panel
 * code grew a branch per format. These mappers put them all into the same
 * [TocItem] — the same one the importer's parsers produce — so the panel has
 * exactly one shape to render.
 *
 * ## Positioning
 *
 * No entry is addressed by a rendered page number. EPUB entries carry a CFI,
 * text entries carry character offsets, PDF entries carry a page index (the
 * format's own unit — a PDF *is* a sequence of pages).
 */
object TocMappings {

    /** The native track's chapter descriptors. */
    fun fromChapterDescriptors(
        descriptors: List<com.koodoreader.engine.layout.reader.ChapterDescriptor>,
    ): List<TocItem> = descriptors.map { descriptor ->
        TocItem(
            id = descriptor.id,
            title = descriptor.title ?: descriptor.id,
            level = descriptor.level,
        )
    }

    /** The Foliate (WebView) track's directory. */
    fun fromFoliate(
        items: List<com.koodoreader.reader.epubhost.FoliateHostBridge.TocItem>,
    ): List<TocItem> {
        val flatLevels = if (items.size >= 4 && items.distinctBy { it.depth }.size <= 1) {
            inferFlatTocLevels(items.map { it.label.ifEmpty { it.href } })
        } else {
            null
        }
        return items.mapIndexed { index, item ->
            TocItem(
                // Several entries commonly point at the same href; the index suffix
                // keeps the panel's lazy-list keys unique (duplicate keys crash it).
                id = "${item.href.ifEmpty { "toc" }}#$index",
                title = item.label.ifEmpty { item.href }.ifEmpty { "·" },
                level = flatLevels?.getOrNull(index) ?: (item.depth + 1),
                href = item.href,
                cfi = item.cfi.ifEmpty { null },
            )
        }
    }

    /**
     * Reconstruct hierarchy for flat NCX files where every `<navPoint>` is a
     * sibling (`depth` is 0 for all entries — typical of Epubor/Calibre MOBI
     * conversions).
     *
     * Rules validated against 27 real library NCX files:
     *  - Books using dotted decimal numbers (`1.1`, `1.1.1`): `1.1` → level 2,
     *    `1.1.1` → level 3, `1` / `第1章` / unnumbered → level 1.
     *  - Otherwise, numbered labels (`一　…`, `（一）…`) are only demoted to
     *    level 2 when there are **at least 2 clusters restarting at 1**, each
     *    preceded by an unnumbered title and running sequentially. Flat books
     *    whose chapters simply run `1, 2, 3…` (or `一, 二, 三…`) in one sequence
     *    are left untouched at level 1.
     */
    internal fun inferFlatTocLevels(titles: List<String>): List<Int> {
        val clean = titles.map { it.trim() }
        val n = clean.size
        if (n < 4) return List(n) { 1 }

        val dottedHits = clean.count { DOTTED_RE.find(it) != null }
        if (dottedHits >= 2) {
            return clean.map { t ->
                val m = DOTTED_RE.find(t)
                if (m != null) {
                    (m.groupValues[1].count { it == '.' } + 1).coerceIn(1, 6)
                } else {
                    1
                }
            }
        }

        for (pattern in listOf(CN_SPACE_RE, CN_PAREN_RE, ARAB_PAREN_RE)) {
            val values: List<Int?> = clean.map { t ->
                val m = pattern.find(t) ?: return@map null
                val raw = m.groupValues[1]
                if (raw.isNotEmpty() && raw.all { it.isDigit() }) raw.toIntOrNull() else chineseNumberOrNull(raw)
            }
            val clusters = mutableListOf<IntRange>()
            var i = 0
            while (i < n) {
                if (values[i] != null) {
                    val start = i
                    while (i < n && values[i] != null) i++
                    clusters.add(start until i)
                } else {
                    i++
                }
            }
            val restartClusters = clusters.filter { r ->
                values[r.first] == 1 && r.count() >= 2 && r.first > 0 && values[r.first - 1] == null
            }
            if (restartClusters.size >= 2) {
                val levels = MutableList(n) { 1 }
                for (r in clusters) {
                    val s = r.first
                    val sv = values[s] ?: continue
                    val seqOk = r.all { k -> values[k] == sv + (k - s) }
                    if (sv == 1 && seqOk) {
                        for (k in r) levels[k] = 2
                    }
                }
                return levels
            }
        }
        return List(n) { 1 }
    }

    /**
     * Standard Chinese numeral parser for 1..999999 supporting `十/百/千` units,
     * `零/〇` placeholders and `两`: e.g. `一百` = 100, `第一百零三` = 103,
     * `一千二百三十四` = 1234, `二十三` = 23, `两千零五` = 2005.
     */
    internal fun chineseNumberOrNull(s: String): Int? {
        val num = s.removePrefix("第")
        if (num.isEmpty()) return null
        val hasUnit = num.any { it == '十' || it == '百' || it == '千' }
        if (!hasUnit) {
            // Pure digit sequence without units ("二三" -> 23) or single digit.
            var value = 0L
            for (ch in num) {
                val d = CN_DIGITS[ch] ?: return null
                value = value * 10 + d
                if (value > 999_999L) return null
            }
            return value.toInt()
        }
        var total = 0L
        var currentDigit = 0
        var lastUnit = Int.MAX_VALUE
        for (ch in num) {
            val digit = CN_DIGITS[ch]
            if (digit != null) {
                currentDigit = digit
            } else {
                val unit = when (ch) {
                    '十' -> 10
                    '百' -> 100
                    '千' -> 1000
                    else -> return null
                }
                // Units must strictly descend (e.g. 千百十 rejected).
                if (unit >= lastUnit) return null
                lastUnit = unit
                total += (if (currentDigit == 0) 1L else currentDigit.toLong()) * unit
                currentDigit = 0
            }
        }
        total += currentDigit
        return if (total in 0L..999_999L) total.toInt() else null
    }

    private val CN_DIGITS = mapOf(
        '零' to 0, '〇' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4,
        '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9,
    )

    private val DOTTED_RE = Regex("""^(\d+(?:\.\d+)+)(?=[\s　.、])""")
    private val CN_SPACE_RE = Regex("""^([一二三四五六七八九十百千零〇两]{1,6})[\s　]+\S""")
    private val CN_PAREN_RE = Regex("""^[（(]([一二三四五六七八九十百千零〇两0-9]{1,6})[）)]\s*\S""")
    private val ARAB_PAREN_RE = Regex("""^[（(](\d{1,3})[）)]\s*\S""")

    /**
     * A [ReaderSession]'s flat chapter list.
     *
     * [ReaderSession] only exposes a count and a label per chapter, so the id is
     * the chapter order as a string; the caller maps it back with
     * `pageOfChapter(id.toInt())`.
     */
    fun fromSessionChapters(
        chapterCount: Int,
        label: (Int) -> String,
    ): List<TocItem> = (0 until chapterCount).map { order ->
        TocItem(
            id = order.toString(),
            title = label(order).ifEmpty { "${order + 1}" },
            level = 1,
        )
    }

    /**
     * The parsed book's directory.
     *
     * The parsed entries already carry their own addressing (CFI, character
     * offset, page), so they are taken as they are.
     */
    fun fromParsed(items: List<TocItem>): List<TocItem> = items

    /**
     * A PDF's outline.
     *
     * The outline is 1-based; the entry's page is 0-based, so "page 0" is the
     * first page.
     */
    fun fromPdfOutline(
        entries: List<com.koodoreader.core.importer.PdfBookParser.OutlineEntry>,
    ): List<TocItem> = entries.mapIndexed { index, entry ->
        TocItem(
            id = "outline-$index",
            title = entry.title,
            level = entry.depth + 1,
            page = entry.page - 1,
        )
    }
}
