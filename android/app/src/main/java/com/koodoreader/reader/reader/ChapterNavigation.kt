package com.koodoreader.reader.reader

/**
 * Pure prev/next chapter target lookup for the reader chrome's bottom bar.
 *
 * Chapter navigation uses the current entry's own level as the sibling chapter
 * level (so `Part(L1) -> Chapter(L2)` navigates between L2 chapters and never
 * jumps straight from Chapter 1 to Part 2, while a flat L1 chapter list still
 * skips L2 subsections). `findCurrentIndex` prefers the shallowest matching TOC
 * item on the current CFI's spine, so being mid-chapter resolves to the chapter
 * rather than its last subsection.
 */
object ChapterNavigation {

    enum class NavBoundary { FOUND, AT_START_OR_END, UNKNOWN }

    data class Entry(
        val title: String,
        val href: String,
        val cfi: String,
        val level: Int,
        val spineIndex: Int? = null,
    )

    fun adjacentTarget(
        items: List<Entry>,
        currentLabel: String,
        currentCfi: String,
        forward: Boolean,
        currentSpineIndex: Int? = null,
    ): Entry? {
        if (items.size < 2) return null
        val cur = findCurrentIndex(items, currentLabel, currentCfi, currentSpineIndex) ?: return null
        val curLevel = items[cur].level.coerceAtLeast(1)
        val sameLevel = items.indices.filter { i ->
            items[i].level == curLevel && (if (forward) i > cur else i < cur)
        }
        val orderedSame = if (forward) sameLevel else sameLevel.asReversed()
        val sameLevelNext = orderedSame.firstOrNull { i ->
            val target = items[i].href.ifBlank { items[i].cfi }
            target.isNotBlank()
        }

        // Fallback: no sibling at this level -> nearest ancestor-level chapter
        // in the requested direction (never a deeper subsection).
        val higherLevel = items.indices.filter { i ->
            items[i].level < curLevel && (if (forward) i > cur else i < cur) &&
                i != cur - 1 && i != cur + 1
        }
        val orderedHigher = if (forward) higherLevel else higherLevel.asReversed()
        val nextIdx = sameLevelNext ?: orderedHigher.firstOrNull { i ->
            items[i].href.ifBlank { items[i].cfi }.isNotBlank()
        } ?: return null
        val e = items[nextIdx]
        val target = e.href.ifBlank { e.cfi }
        return if (target.isBlank()) null else e.copy(href = target)
    }

    /**
     * Distinguishes "at first/last chapter" from "cannot locate current position /
     * no usable TOC" so callers never page backwards/forwards at chapter ends.
     */
    fun boundaryState(
        items: List<Entry>,
        currentLabel: String,
        currentCfi: String,
        forward: Boolean,
        currentSpineIndex: Int? = null,
    ): NavBoundary {
        if (items.isEmpty()) return NavBoundary.UNKNOWN
        if (adjacentTarget(items, currentLabel, currentCfi, forward, currentSpineIndex) != null) {
            return NavBoundary.FOUND
        }
        return if (findCurrentIndex(items, currentLabel, currentCfi, currentSpineIndex) != null) {
            NavBoundary.AT_START_OR_END
        } else {
            NavBoundary.UNKNOWN
        }
    }

    /** Pure index step for ChapterDescriptor-id lists (`ChapterLoader` tracks). */
    fun adjacentIndexById(ids: List<String>, currentId: String, forward: Boolean): Int? {
        val cur = ids.indexOf(currentId)
        if (cur < 0) return null
        val target = if (forward) cur + 1 else cur - 1
        return if (target in ids.indices) target else null
    }

    fun findCurrentIndex(items: List<Entry>, currentLabel: String, currentCfi: String): Int? =
        findCurrentIndex(items, currentLabel, currentCfi, null)

    fun findCurrentIndex(
        items: List<Entry>,
        currentLabel: String,
        currentCfi: String,
        currentSpineIndex: Int?,
    ): Int? {
        if (items.isEmpty()) return null
        val cfi = currentCfi.trim()
        if (cfi.isNotEmpty()) {
            val byCfi = items.indices.firstOrNull { i ->
                val itemCfi = items[i].cfi.trim()
                itemCfi.isNotEmpty() && cfi == itemCfi
            }
            if (byCfi != null) return byCfi
            val idx = cfi.indexOf('!')
            val chapterPrefix = if (idx > 0) cfi.substring(0, idx + 1) else cfi.substringBefore(',')
            if (chapterPrefix.length > 4) {
                val spineMatches = items.indices.filter { i ->
                    val itemCfi = items[i].cfi.trim()
                    itemCfi.isNotEmpty() && itemCfi.startsWith(chapterPrefix)
                }
                if (spineMatches.isNotEmpty()) {
                    // Shallowest level on this spine = chapter heading, not its subsections.
                    val minLevel = spineMatches.minOf { items[it].level }
                    return spineMatches.firstOrNull { items[it].level == minLevel }
                }
            }
        }
        if (currentSpineIndex != null) {
            val sameSpine = items.indices.filter { i -> spineIndexOfEntry(items[i]) == currentSpineIndex }
            if (sameSpine.isNotEmpty()) {
                val minLevel = sameSpine.minOf { items[it].level }
                val shallow = sameSpine.filter { items[it].level == minLevel }
                val label = currentLabel.trim()
                val labelHit = shallow.firstOrNull { items[it].title.trim() == label }
                    ?: sameSpine.firstOrNull { items[it].title.trim() == label }
                if (labelHit != null) return labelHit
                if (label.isEmpty()) return shallow.firstOrNull()
            }
        }
        val label = currentLabel.trim()
        if (label.isNotEmpty()) {
            val byLabel = items.indexOfFirst { it.title.trim() == label }
            if (byLabel >= 0) return byLabel
        }
        return null
    }

    private fun spineIndexOfEntry(e: Entry): Int? {
        e.spineIndex?.let { return it }
        val m = Regex("""epubcfi\(/6/(\d+)""").find(e.cfi.trim()) ?: return null
        val step = m.groupValues[1].toIntOrNull() ?: return null
        if (step <= 0 || step % 2 != 0) return null
        return step / 2 - 1
    }
}
