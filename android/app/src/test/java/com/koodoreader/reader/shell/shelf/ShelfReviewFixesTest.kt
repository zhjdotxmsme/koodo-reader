package com.koodoreader.reader.shell.shelf

import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.reader.shell.LibraryLogic
import com.koodoreader.reader.shell.org.BookOrgSnapshot
import com.koodoreader.reader.shell.org.ShelfSettings
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Pure-JVM regression tests for shelf review fixes (lazy keys, favorites filter,
 * manual reorder target resolution and 1px spine cover crop safety).
 */
class ShelfReviewFixesTest {

    private fun book(key: String): BookEntity =
        BookEntity(key = key, name = "Book $key", format = "epub", size = 1024)

    @Test
    fun `category lazy keys stay unique when real category matches ungrouped label`() {
        val categories = linkedMapOf(
            "Uncategorized" to listOf("b1"),
            "__ungrouped__" to listOf("b2"),
            "未分组" to listOf("b3"),
            "c|Uncategorized" to listOf("b4"),
            "u|Uncategorized" to listOf("b5"),
        )
        val books = categories.values.flatten().map(::book) + listOf(book("u1"), book("u2"))
        for (label in listOf("Uncategorized", "__ungrouped__", "未分组", "u|Uncategorized", "__synthetic_ungrouped__")) {
            val groups = ShelfFilterLogic.categoryOverview(
                books, categories, BookOrgSnapshot(),
                includeEmpty = true, ungroupedLabel = label,
            )
            val keys = groups.map { ShelfFilterLogic.categoryGroupLazyKey(it) }
            assertEquals(keys.size, keys.distinct().size, "lazy keys must never collide for label=$label")

            val realGroup = groups.first { !it.isSyntheticUncategorized && it.name == "Uncategorized" }
            assertEquals(listOf("b1"), realGroup.books.map { it.key }, "real category opens its own books")
        }

        // Real "__ungrouped__" category is never treated as the synthetic ungrouped group.
        val groups = ShelfFilterLogic.categoryOverview(
            books, categories, BookOrgSnapshot(), includeEmpty = true, ungroupedLabel = "Uncategorized",
        )
        val realMagic = groups.first { it.name == "__ungrouped__" }
        assertFalse(realMagic.isSyntheticUncategorized)
        assertEquals(listOf("b2"), realMagic.books.map { it.key })
        assertEquals(groups.size, groups.map { ShelfFilterLogic.categoryGroupLazyKey(it) }.distinct().size)
    }

    @Test
    fun `favoritesOnly filter and chip removal compose with other dimensions`() {
        val b1 = book("b1")
        val b2 = book("b2")
        val b3 = book("b3")
        val books = listOf(b1, b2, b3)
        val org = BookOrgSnapshot(bookTags = mapOf("b2" to listOf("科幻"), "b3" to listOf("科幻")))
        val favorites = setOf("b2")
        val state = ShelfFilterState(favoritesOnly = true)

        assertFalse(state.isEmpty)
        val favOnly = ShelfMultiFilterLogic.filter(
            books, state, org, emptyMap(), emptyMap(), favoriteKeys = favorites,
        )
        assertEquals(listOf("b2"), favOnly.map { it.key })

        val favAndTag = ShelfMultiFilterLogic.filter(
            books, state.copy(tags = setOf("科幻")), org, emptyMap(), emptyMap(), favoriteKeys = favorites,
        )
        assertEquals(listOf("b2"), favAndTag.map { it.key })

        // Removing the favorites chip restores non-favorites too; with no other filters isEmpty becomes true.
        val chipRemoved = state.copy(favoritesOnly = false)
        assertTrue(chipRemoved.isEmpty)
        assertEquals(listOf("b1", "b2", "b3"), ShelfMultiFilterLogic.filter(
            books, chipRemoved, org, emptyMap(), emptyMap(), favoriteKeys = favorites,
        ).map { it.key })

        val legacyFilter = ShelfFilterLogic.filterBooks(
            books, "", ShelfSettings(), org, emptyMap(),
            selectedCategory = null, selectedStatus = null, selectedTag = null,
            favoritesOnly = true, favorites = favorites,
        )
        assertEquals(listOf("b2"), legacyFilter.map { it.key })
    }

    @Test
    fun `manual reorder mode predicate and grid hit-testing stay bounded`() {
        assertTrue(ShelfFilterLogic.isManualReorderAllowed("none", true, true, false))
        assertFalse(ShelfFilterLogic.isManualReorderAllowed("category", true, true, false))
        assertFalse(ShelfFilterLogic.isManualReorderAllowed("none", false, true, false))
        assertFalse(ShelfFilterLogic.isManualReorderAllowed("none", true, false, false))
        assertFalse(ShelfFilterLogic.isManualReorderAllowed("none", true, true, true))

        val rects = listOf(
            ShelfFilterLogic.GridItemBounds("k0", 0f, 0f, 100f, 140f),
            ShelfFilterLogic.GridItemBounds("k1", 110f, 0f, 100f, 140f),
            ShelfFilterLogic.GridItemBounds("k2", 0f, 150f, 100f, 140f),
            ShelfFilterLogic.GridItemBounds("k3", 110f, 150f, 100f, 140f),
        )
        assertEquals("k0", ShelfFilterLogic.gridKeyAt(rects, 50f, 50f))
        assertEquals("k3", ShelfFilterLogic.gridKeyAt(rects, 200f, 280f))
        assertNull(ShelfFilterLogic.gridKeyAt(rects, 105f, 50f), "gap between columns returns null")
        assertNull(ShelfFilterLogic.gridKeyAt(rects, -5f, 50f))
        assertNull(ShelfFilterLogic.gridKeyAt(rects, 500f, 500f))
        assertNull(ShelfFilterLogic.gridKeyAt(emptyList(), 10f, 10f))

        // Every target key resolved from on-screen bounds can be moved safely by key.
        val initial = listOf("k0", "k1", "k2", "k3")
        val target = ShelfFilterLogic.gridKeyAt(rects, 200f, 280f)!!
        val moved = LibraryLogic.moveInOrder(initial, "k0", target)
        assertEquals(listOf("k1", "k2", "k3", "k0"), moved)
    }

    @Test
    fun `spine crop bounds never crash or escape bitmap for 1px and tiny sizes`() {
        val dims = listOf(0, 1, 2, 3, 4, 5, 7, 8, 15, 16, 25, 100, 999)
        for (w in dims) {
            for (h in dims) {
                val standing = ShelfFilterLogic.standingSpineCrop(w, h)
                val horizontal = ShelfFilterLogic.horizontalStackCrop(w, h)
                if (w < 2 || h < 2) {
                    assertNull(standing, "standing crop must fall back for ${w}x$h")
                    assertNull(horizontal, "horizontal crop must fall back for ${w}x$h")
                    continue
                }
                assertNotNull(standing)
                assertNotNull(horizontal)
                for (r in listOf(standing!!, horizontal!!)) {
                    assertTrue(r.left >= 0 && r.top >= 0, "non-negative origin for $w x $h: $r")
                    assertTrue(r.right in (r.left + 1)..w, "right within bitmap for $w x $h: $r")
                    assertTrue(r.bottom in (r.top + 1)..h, "bottom within bitmap for $w x $h: $r")
                }
            }
        }
    }
}
