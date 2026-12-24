package com.koodoreader.reader.shell.mine

import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.reader.shell.org.BookOrgCodec
import com.koodoreader.reader.shell.org.BookOrgLogic
import com.koodoreader.reader.shell.org.BookOrgSnapshot
import com.koodoreader.reader.shell.org.ShelfBookStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MineManageFixesTest {

    @Test
    fun `category order merge preserves existing relative order and appends new keys`() {
        val current = listOf("C", "A", "B")
        // prefs.shelves() JSONObject key order differs from manual categoryOrder
        val nextKeys = linkedSetOf("A", "B", "New1", "C", "New2")

        assertEquals(listOf("C", "A", "B", "New1", "New2"), mergeCategoryOrderPreserving(current, nextKeys))
    }

    @Test
    fun `category order merge drops removed categories and deduplicates`() {
        val current = listOf("B", "Removed", "A", "B")

        assertEquals(listOf("B", "A"), mergeCategoryOrderPreserving(current, setOf("A", "B")))
        assertEquals(emptyList<String>(), mergeCategoryOrderPreserving(current, emptySet()))
        assertEquals(listOf("X", "Y"), mergeCategoryOrderPreserving(emptyList(), linkedSetOf("X", "Y")))
    }

    @Test
    fun `category rename keeps original position after merge with next keys`() {
        val currentOrder = listOf("X", "Old", "Y")
        // ShelfLogic.rename keeps map slot position, prefs.shelves() JSON key order is arbitrary
        val nextKeys = linkedSetOf("Y", "X", "Old renamed")

        val renamed = renameCategoryInOrder(currentOrder, "Old", "Old renamed")
        assertEquals(listOf("X", "Old renamed", "Y"), renamed)
        assertEquals(
            listOf("X", "Old renamed", "Y"),
            mergeCategoryOrderPreserving(renamed, nextKeys),
        )

        // Renaming a category not yet in explicit order leaves currentOrder unchanged
        assertEquals(listOf("X", "Old", "Y"), renameCategoryInOrder(currentOrder, "Missing", "Other"))
    }

    @Test
    fun `status dialog current comes only from manual override not progress effective status`() {
        val overrides = mapOf(
            "k-unread" to ShelfBookStatus.UNREAD.key,
            "k-unknown" to "NOT_A_STATUS",
        )

        // No override, fraction 0.5 -> effective status READING, but dialog must show Automatic (null)
        val noOverrideSnap = BookOrgSnapshot(statusOverrides = overrides)
        assertEquals(ShelfBookStatus.READING, BookOrgLogic.effectiveStatus("k-auto", noOverrideSnap, 0.5))
        assertNull(manualStatusOverride(overrides, "k-auto"))

        // Explicit override UNREAD with fraction 0.5 -> dialog shows UNREAD (not Automatic, not Reading)
        assertEquals(ShelfBookStatus.UNREAD, manualStatusOverride(overrides, "k-unread"))
        assertEquals(ShelfBookStatus.UNREAD, BookOrgLogic.effectiveStatus("k-unread", noOverrideSnap, 0.5))

        // Corrupt override value falls back to null (Automatic)
        assertNull(manualStatusOverride(overrides, "k-unknown"))

        // Clearing override (onSelect(null)) returns selection back to Automatic
        val cleared = overrides - "k-unread"
        assertNull(manualStatusOverride(cleared, "k-unread"))
    }

    @Test
    fun `codec round trip preserves empty tag groups left by tag deletion`() {
        val initial = BookOrgSnapshot(
            bookTags = mapOf("b1" to listOf("keep-tag", "last-tag"), "b2" to listOf("last-tag")),
            tagOrder = listOf("keep-tag", "last-tag"),
            tagGroups = linkedMapOf(
                "groupEmptyAlready" to emptyList(),
                "groupLosesLastTag" to listOf("last-tag"),
                "groupKeepsTag" to listOf("keep-tag", "last-tag"),
            ),
        )

        // Exact tagGroups transform used by BookOrgStore.deleteTag("last-tag")
        val afterDeleteTag = initial.copy(
            bookTags = mapOf("b1" to listOf("keep-tag")),
            tagOrder = listOf("keep-tag"),
            tagGroups = initial.tagGroups.mapValues { (_, v) -> v - "last-tag" },
        )

        val decoded = BookOrgCodec.decode(BookOrgCodec.encode(afterDeleteTag))
        assertEquals(afterDeleteTag.tagGroups, decoded.tagGroups)
        assertEquals(listOf("groupEmptyAlready", "groupLosesLastTag", "groupKeepsTag"), decoded.tagGroups.keys.toList())
        assertTrue("groupLosesLastTag" in decoded.tagGroups)
        assertTrue(decoded.tagGroups.getValue("groupLosesLastTag").isEmpty())
        assertEquals(listOf("keep-tag"), decoded.tagGroups.getValue("groupKeepsTag"))

        // Multiple empty groups survive persisted SharedPreferences string map round-trip too
        val persisted = BookOrgCodec.encode(afterDeleteTag)
        val reloaded = BookOrgCodec.decode(persisted)
        assertEquals(decoded.tagGroups, reloaded.tagGroups)
    }

    @Test
    fun `MineBookSort default label is Default order and pinned books stay first`() {
        assertEquals("Default order", MineBookSort.DEFAULT.labelKey)

        val books = listOf(
            BookEntity(key = "k1", name = "Bravo", author = "Z"),
            BookEntity(key = "k2", name = "Alpha", author = "A"),
            BookEntity(key = "k3", name = "Charlie", author = "M"),
        )
        val fractions = mapOf("k1" to 0.9, "k2" to 0.1, "k3" to 0.5)
        val pinned = setOf("k3", "k1")

        assertEquals(listOf("k1", "k3", "k2"), MineBookSort.sorted(books, MineBookSort.DEFAULT, fractions, pinned).map { it.key })
        assertEquals(listOf("k1", "k3", "k2"), MineBookSort.sorted(books, MineBookSort.TITLE, fractions, pinned).map { it.key })
        assertEquals(listOf("k3", "k1", "k2"), MineBookSort.sorted(books, MineBookSort.AUTHOR, fractions, pinned).map { it.key })
        assertEquals(listOf("k1", "k3", "k2"), MineBookSort.sorted(books, MineBookSort.PROGRESS, fractions, pinned).map { it.key })
        assertEquals(listOf("k1", "k2", "k3"), MineBookSort.sorted(books, MineBookSort.DEFAULT, fractions).map { it.key })
    }

    @Test
    fun `author group search filters titles and derives hit counts`() {
        val group = listOf(
            BookEntity(key = "b1", name = "Kotlin in Action", author = "Dmitry"),
            BookEntity(key = "b2", name = "Android Guide", author = "Dmitry"),
            BookEntity(key = "b3", name = "Kotlin DSL", author = "Dmitry"),
        )

        // Author name match shows all books and default count (null hit count override)
        assertTrue(authorGroupMatchesQuery("Dmitry Jemerov", group, "dmitry"))
        assertEquals(group, authorGroupVisibleBooks("Dmitry Jemerov", group, "dmitry"))
        assertNull(authorGroupHitCountLabel("Dmitry Jemerov", 3, 3, "dmitry"))

        // Book title only match shows only matching books and matched/total count
        assertTrue(authorGroupMatchesQuery("Dmitry", group, "kotlin"))
        assertEquals(listOf("b1", "b3"), authorGroupVisibleBooks("Dmitry", group, "kotlin").map { it.key })
        assertEquals("2/3", authorGroupHitCountLabel("Dmitry", 2, 3, "kotlin"))

        // Non-matching group is excluded and blank query shows everything
        assertFalse(authorGroupMatchesQuery("Dmitry", group, "zzz-not-found"))
        assertTrue(authorGroupMatchesQuery("Dmitry", group, "   "))
        assertEquals(group, authorGroupVisibleBooks("Dmitry", group, ""))
        assertNull(authorGroupHitCountLabel("Dmitry", 3, 3, ""))
    }
}
