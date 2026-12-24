package com.koodoreader.reader.shell.notes

import com.koodoreader.reader.shell.NoteListItem

/** Pure alignment rules for notes L1/L2 pages (kept JVM-testable, no UI deps). */
object NoteAlignmentLogic {

    /**
     * Count shared by L2's first statistic cell and the "Showing X of N" total.
     * Uses the kind-scoped items (notes + bookmarks for ALL) so the card and the
     * list below never disagree (e.g. "2" vs "共 3 条" when a bookmark exists).
     */
    fun alignedTotalCount(kindScopedItems: List<NoteListItem>): Int = kindScopedItems.size
}
