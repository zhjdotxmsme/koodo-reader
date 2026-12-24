package com.koodoreader.reader.reader

/**
 * Pure prev/next chapter target lookup for the reader chrome's bottom bar.
 * Uses inferred L1 hierarchy so flat NCX conversions (where subsection titles
 * are siblings of chapters in depth, but inferred to level 2 by TocMappings)
 * skip subsections and land on real chapters.
 */
object ChapterNavigation {

    data class Entry(val title: String, val href: String, val cfi: String, val level: Int)

    fun adjacentTarget(
        items: List<Entry>,
        currentLabel: String,
        currentCfi: String,
        forward: Boolean,
    ): Entry? {
        if (items.size < 2) return null
        val cur = findCurrentIndex(items, currentLabel, currentCfi) ?: return null
        val l1Indices = items.indices.filter { items[it].level <= 1 }.ifEmpty { items.indices.toList() }
        val candidates = if (forward) l1Indices.filter { it > cur } else l1Indices.filter { it < cur }.asReversed()
        val nextIdx = candidates.firstOrNull() ?: return null
        val e = items[nextIdx]
        val target = e.href.ifBlank { e.cfi }
        return if (target.isBlank()) null else e.copy(href = target)
    }

    fun findCurrentIndex(items: List<Entry>, currentLabel: String, currentCfi: String): Int? {
        if (items.isEmpty()) return null
        val cfi = currentCfi.trim()
        if (cfi.isNotEmpty()) {
            val byCfi = items.indices.lastOrNull { i ->
                val itemCfi = items[i].cfi.trim()
                itemCfi.isNotEmpty() && cfi == itemCfi
            }
            if (byCfi != null) return byCfi
            // Spine-level CFI prefix match (chapter CFI up to first ',' or range)
            val chapterPrefix = cfi.substringBefore('!').let { bang ->
                val idx = cfi.indexOf('!')
                if (idx > 0) cfi.substring(0, idx + 1) else bang
            }
            if (chapterPrefix.length > 4) {
                val spineMatches = items.indices.filter { i ->
                    val itemCfi = items[i].cfi.trim()
                    itemCfi.isNotEmpty() && itemCfi.startsWith(chapterPrefix)
                }
                if (spineMatches.isNotEmpty()) return spineMatches.last()
            }
        }
        val label = currentLabel.trim()
        if (label.isNotEmpty()) {
            val byLabel = items.indexOfLast { it.title.trim() == label }
            if (byLabel >= 0) return byLabel
        }
        return null
    }
}
