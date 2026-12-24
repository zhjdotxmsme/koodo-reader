package com.koodoreader.reader.shell.shelf

import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.reader.shell.org.BookOrgSnapshot
import com.koodoreader.reader.shell.org.ShelfBookStatus
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Pure JVM regression tests for the wave-2 shelf grouping / filter / depth fixes. */
class ShelfWave2LogicTest {

    private fun book(key: String, title: String = key, author: String? = "作者A") =
        BookEntity(key = key, name = title, author = author, format = "epub", size = 1024)

    @Test
    fun category_overview_preserves_sorted_visible_order_inside_groups_and_custom_label() {
        val visible = listOf(book("b3"), book("b2"), book("b1"))
        val categories = linkedMapOf("历史" to listOf("b1", "b2"))
        val org = BookOrgSnapshot(categoryOrder = listOf("历史"))
        val groups = ShelfFilterLogic.categoryOverview(
            visibleBooks = visible,
            categories = categories,
            org = org,
            ungroupedLabel = "Uncategorized",
        )
        val history = groups.first { it.name == "历史" }
        assertEquals(listOf("b2", "b1"), history.books.map { it.key })
        val ungrouped = groups.first { it.isSyntheticUncategorized }
        assertEquals("Uncategorized", ungrouped.name)
        assertEquals(listOf("b3"), ungrouped.books.map { it.key })
    }

    @Test
    fun group_non_category_uses_passed_labels() {
        val books = listOf(book("b1", author = null), book("b2", author = "余华"))
        val byAuthor = ShelfFilterLogic.groupNonCategory(
            books = books,
            groupMode = "author",
            org = BookOrgSnapshot(),
            fractions = emptyMap(),
            unknownAuthorLabel = "Unknown author L",
            untaggedLabel = "Untagged L",
        )
        assertTrue(byAuthor.any { it.first == "Unknown author L" && it.second.map { b -> b.key } == listOf("b1") })

        val byTag = ShelfFilterLogic.groupNonCategory(
            books = listOf(book("b3")),
            groupMode = "tag",
            org = BookOrgSnapshot(),
            fractions = emptyMap(),
            unknownAuthorLabel = "Unknown author L",
            untaggedLabel = "Untagged L",
        )
        assertTrue(byTag.any { it.first == "Untagged L" && it.second.size == 1 })
    }

    @Test
    fun spine_depth_spec_is_monotonic_across_levels() {
        val weak = ShelfFilterLogic.spineDepthSpec("weak")
        val medium = ShelfFilterLogic.spineDepthSpec("medium")
        val strong = ShelfFilterLogic.spineDepthSpec("strong")
        assertTrue(weak.edgeWidthDp < medium.edgeWidthDp && medium.edgeWidthDp < strong.edgeWidthDp)
        assertTrue(weak.shadowElevationDp < medium.shadowElevationDp && medium.shadowElevationDp < strong.shadowElevationDp)
        assertTrue(weak.boardShadowAlpha < medium.boardShadowAlpha && medium.boardShadowAlpha < strong.boardShadowAlpha)
    }

    @Test
    fun filter_state_is_empty_accounts_for_every_filter_dimension() {
        assertTrue(ShelfFilterState().isEmpty)
        assertFalse(ShelfFilterState(categories = setOf("科幻")).isEmpty)
        assertFalse(ShelfFilterState(downloadState = "downloaded").isEmpty)
        assertFalse(ShelfFilterState(downloadState = "not_downloaded").isEmpty)
        assertFalse(ShelfFilterState(ratings = setOf(5)).isEmpty)
        assertFalse(ShelfFilterState(favoritesOnly = true).isEmpty)
        assertFalse(ShelfFilterState(statuses = setOf(ShelfBookStatus.WANT_TO_READ)).isEmpty)
        assertFalse(ShelfFilterState(untaggedOnly = true).isEmpty)
    }
}
