package com.koodoreader.reader.shell

/**
 * Multi-select state for the library shelf. Keys are Room book keys.
 *
 * [anchor] is the last tapped book: long-pressing another one extends the
 * selection from the anchor through it (Reeden's range select), which makes
 * picking dozens of books one gesture instead of dozens of taps.
 */
data class LibrarySelection(
    val selected: Set<String> = emptySet(),
    val anchor: String? = null,
) {
    val active: Boolean get() = selected.isNotEmpty()

    fun toggle(key: String): LibrarySelection = copy(
        selected = selected.toMutableSet().apply { if (!add(key)) remove(key) },
        anchor = key,
    )

    fun selectAll(keys: Collection<String>): LibrarySelection =
        copy(selected = keys.toSet(), anchor = keys.lastOrNull())

    /**
     * Select every book between [anchor] and [key] in shelf order (inclusive).
     * Falls back to a plain toggle when there is no anchor or either key is
     * not on the current shelf.
     */
    fun rangeTo(orderedKeys: List<String>, key: String): LibrarySelection {
        val from = anchor ?: return toggle(key)
        val i = orderedKeys.indexOf(from)
        val j = orderedKeys.indexOf(key)
        if (i < 0 || j < 0) return toggle(key)
        val range = orderedKeys.subList(minOf(i, j), maxOf(i, j) + 1)
        return copy(selected = selected + range, anchor = key)
    }

    fun clear() = LibrarySelection()
}
