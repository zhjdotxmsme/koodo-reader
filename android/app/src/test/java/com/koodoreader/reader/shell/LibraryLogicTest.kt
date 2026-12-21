package com.koodoreader.reader.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryLogicTest {

    private fun b(
        key: String,
        name: String? = null,
        author: String? = null,
        format: String? = null,
        size: Long? = null,
    ) = SortableBook(key, name, author, format, size)

    // ------------------------------------------------------------ sorting

    @Test
    fun `added order derives from key timestamp with newest first by default`() {
        val books = listOf(b("1700000002000aaa"), b("1700000001000bbb"), b("1700000003000ccc"))
        val keys = LibraryLogic.sortedKeys(books, SortSpec.DEFAULT)
        assertEquals(listOf("1700000003000ccc", "1700000002000aaa", "1700000001000bbb"), keys)
        val oldestFirst = LibraryLogic.sortedKeys(books, SortSpec(SortField.ADDED, ascending = true))
        assertEquals(listOf("1700000001000bbb", "1700000002000aaa", "1700000003000ccc"), oldestFirst)
    }

    @Test
    fun `name sort is case insensitive with stable key tiebreak`() {
        val books = listOf(
            b("k3", name = "banana"),
            b("k1", name = "Apple"),
            b("k2", name = "apple"),
            b("k4", name = null),
        )
        val asc = LibraryLogic.sortedKeys(books, SortSpec(SortField.NAME, ascending = true))
        assertEquals(listOf("k1", "k2", "k3", "k4"), asc) // nulls last
        val desc = LibraryLogic.sortedKeys(books, SortSpec(SortField.NAME, ascending = false))
        assertEquals(listOf("k3", "k1", "k2", "k4"), desc) // nulls stay last
    }

    @Test
    fun `author and format sort with nulls last both directions`() {
        val books = listOf(
            b("k1", author = "Zed", format = "pdf"),
            b("k2", author = null, format = null),
            b("k3", author = "alice", format = "epub"),
        )
        val byAuthor = LibraryLogic.sortedKeys(books, SortSpec(SortField.AUTHOR, ascending = true))
        assertEquals(listOf("k3", "k1", "k2"), byAuthor)
        val byFormatDesc = LibraryLogic.sortedKeys(books, SortSpec(SortField.FORMAT, ascending = false))
        assertEquals(listOf("k1", "k3", "k2"), byFormatDesc)
    }

    @Test
    fun `size sort orders by bytes with nulls last`() {
        val books = listOf(
            b("k1", size = 100L),
            b("k2", size = null),
            b("k3", size = 50L),
            b("k4", size = 200L),
        )
        val asc = LibraryLogic.sortedKeys(books, SortSpec(SortField.SIZE, ascending = true))
        assertEquals(listOf("k3", "k1", "k4", "k2"), asc)
        val desc = LibraryLogic.sortedKeys(books, SortSpec(SortField.SIZE, ascending = false))
        assertEquals(listOf("k4", "k1", "k3", "k2"), desc)
    }

    @Test
    fun `name sort is a natural order so Book 2 comes before Book 10`() {
        // The desktop compares with `localeCompare(..., { numeric: true })`.
        // A plain lexicographic compare put "Book 10" first, which read as a
        // broken sort.
        val books = listOf(
            b("k1", name = "Book 10"),
            b("k2", name = "Book 2"),
            b("k3", name = "Book 1"),
        )
        val asc = LibraryLogic.sortedKeys(books, SortSpec(SortField.NAME, ascending = true))
        assertEquals(listOf("k3", "k2", "k1"), asc)
    }

    @Test
    fun `recently read sort puts the most recent first and never-read books last`() {
        // Desktop parity: the recently-read list comes first, the books that
        // were never opened follow.
        val books = listOf(
            b("k1"),
            b("k2"),
            b("k3"),
        )
        val recent = mapOf("k2" to 300L, "k3" to 100L)
        val desc = LibraryLogic.sortedKeys(
            books,
            SortSpec(SortField.LAST_READ, ascending = false),
            recentMillis = recent,
        )
        assertEquals(listOf("k2", "k3", "k1"), desc)
        val asc = LibraryLogic.sortedKeys(
            books,
            SortSpec(SortField.LAST_READ, ascending = true),
            recentMillis = recent,
        )
        assertEquals(listOf("k1", "k3", "k2"), asc)
    }

    @Test
    fun `recently read sort is stable when nothing was ever read`() {
        // With an empty index every book ties, so the order falls back to the
        // key — the list must still be deterministic.
        val books = listOf(b("k1"), b("k2"), b("k3"))
        val keys = LibraryLogic.sortedKeys(
            books,
            SortSpec(SortField.LAST_READ, ascending = false),
            recentMillis = emptyMap(),
        )
        assertEquals(listOf("k1", "k2", "k3"), keys)
    }

    @Test
    fun `manual order appends unknown keys chronologically`() {        val books = listOf(b("k1"), b("k2"), b("k3"), b("k4"))
        val keys = LibraryLogic.sortedKeys(
            books,
            SortSpec(SortField.MANUAL, ascending = true),
            manualOrder = listOf("k3", "k1"),
        )
        assertEquals(listOf("k3", "k1", "k2", "k4"), keys)
    }

    @Test
    fun `manual move swaps positions of dragged and target key`() {
        val order = listOf("a", "b", "c", "d")
        assertEquals(listOf("a", "c", "b", "d"), LibraryLogic.moveInOrder(order, "b", "c"))
        assertEquals(order, LibraryLogic.moveInOrder(order, "b", "b"))
        assertEquals(order, LibraryLogic.moveInOrder(order, "b", "missing"))
    }

    @Test
    fun `applyOrder reorders and preserves leftovers`() {
        val books = listOf(b("k1"), b("k2"), b("k3"), b("k9"))
        val ordered = LibraryLogic.applyOrder(books, listOf("k3", "k1"))
        assertEquals(listOf("k3", "k1", "k2", "k9"), ordered.map { it.key })
    }

    // -------------------------------------------------------- trash flow

    @Test
    fun `soft delete mirrors desktop moveBooksToTrash`() {
        val t = LibraryLogic.softDelete(listOf("k1", "k2", "k1"), trashed = emptySet(), favorites = setOf("k1"))
        assertEquals(setOf("k1", "k2"), t.trashed)
        assertEquals(emptySet<String>(), t.favorites) // k1 unfavorited
        assertEquals(2, t.changed) // idempotent: duplicate k1 counted once
        // second pass changes nothing
        val again = LibraryLogic.softDelete(listOf("k1", "k2"), t.trashed, t.favorites)
        assertEquals(0, again.changed)
    }

    @Test
    fun `favoriting restores from trash like desktop addBooksToFavorite`() {
        val t = LibraryLogic.favorite(listOf("k1"), trashed = setOf("k1", "k9"), favorites = emptySet())
        assertEquals(setOf("k1"), t.favorites)
        assertFalse("k1" in t.trashed)
        assertTrue("k9" in t.trashed) // untouched
        assertEquals(1, t.changed)
    }

    @Test
    fun `restore removes from trash only`() {
        val t = LibraryLogic.restore(listOf("k1", "kx"), trashed = setOf("k1", "k2"))
        assertEquals(setOf("k2"), t.trashed)
        assertEquals(1, t.changed)
    }

    @Test
    fun `purge only targets trashed books`() {
        assertEquals(listOf("k1"), LibraryLogic.purgeTargets(listOf("k1", "k2"), trashed = setOf("k1")))
        assertTrue(LibraryLogic.purgeTargets(listOf("k2"), trashed = setOf("k1")).isEmpty())
    }

    @Test
    fun `visible keys exclude trashed books`() {
        val books = listOf(b("k1"), b("k2"), b("k3"))
        assertEquals(listOf("k1", "k3"), LibraryLogic.visibleKeys(books, setOf("k2")).map { it.key })
    }

    // -------------------------------------------------------- search

    @Test
    fun `blank query keeps every book`() {
        val books = listOf(b("k1", name = "Dune"), b("k2", name = "Neuromancer"))
        assertEquals(books, LibraryLogic.filterByQuery(books, "   "))
    }

    @Test
    fun `search matches title author and format case-insensitively`() {
        val books = listOf(
            b("k1", name = "The Left Hand of Darkness", author = "Le Guin", format = "epub"),
            b("k2", name = "Dune", author = "Herbert", format = "pdf"),
            b("k3", name = "Hyperion", author = "Simmons", format = "mobi"),
        )
        assertEquals(listOf("k1"), LibraryLogic.filterByQuery(books, "guin").map { it.key })
        assertEquals(listOf("k2"), LibraryLogic.filterByQuery(books, "PDF").map { it.key })
        assertEquals(listOf("k1", "k3"), LibraryLogic.filterByQuery(books, "s").map { it.key })
    }

    // ------------------------------------------------- reading status lens

    @Test
    fun `reading status filter buckets books by progress`() {
        // Unread is "never opened OR opened and immediately closed"; finished is
        // effectively the end. A book with no progress entry and a book at 0.0
        // must land in the same bucket, or "Unread" would hide half the unread
        // books depending on whether a position was ever written.
        assertTrue(ReadingStatusFilter.UNREAD.matches(null))
        assertTrue(ReadingStatusFilter.UNREAD.matches(0f))
        assertTrue(ReadingStatusFilter.UNREAD.matches(0.01f))

        assertTrue(ReadingStatusFilter.IN_PROGRESS.matches(0.5f))
        assertTrue(ReadingStatusFilter.IN_PROGRESS.matches(0.02f))
        assertFalse(ReadingStatusFilter.IN_PROGRESS.matches(0f))
        assertFalse(ReadingStatusFilter.IN_PROGRESS.matches(1f))

        assertTrue(ReadingStatusFilter.FINISHED.matches(1f))
        assertTrue(ReadingStatusFilter.FINISHED.matches(0.99f))
        assertFalse(ReadingStatusFilter.FINISHED.matches(0.5f))

        // ALL is a pass-through, including for a book that was never opened.
        assertTrue(ReadingStatusFilter.ALL.matches(null))
        assertTrue(ReadingStatusFilter.ALL.matches(0.37f))
    }

    @Test
    fun `reading status filter buckets are exhaustive and disjoint`() {
        // Every fraction must match at least one bucket, and the three narrow
        // buckets must never overlap — otherwise a book could be both "unread"
        // and "finished", and the chip row would be a lie.
        val samples = listOf(null, 0f, 0.001f, 0.01f, 0.02f, 0.5f, 0.98f, 0.99f, 1f)
        for (f in samples) {
            val hits = listOf(
                ReadingStatusFilter.UNREAD,
                ReadingStatusFilter.IN_PROGRESS,
                ReadingStatusFilter.FINISHED,
            ).count { it.matches(f) }
            assertEquals("fraction $f must match exactly one bucket", 1, hits)
        }
    }

    @Test
    fun `pinnedFirst hoists pinned keys keeping both orders`() {
        val keys = listOf("a", "b", "c", "d")
        assertEquals(listOf("c", "a", "b", "d"), LibraryLogic.pinnedFirst(keys, setOf("c")))
        assertEquals(listOf("b", "d", "a", "c"), LibraryLogic.pinnedFirst(keys, setOf("b", "d")))
        assertEquals(keys, LibraryLogic.pinnedFirst(keys, emptySet()))
    }
}
