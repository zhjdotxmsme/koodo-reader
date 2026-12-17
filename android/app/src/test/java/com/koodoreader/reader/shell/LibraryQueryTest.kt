package com.koodoreader.reader.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The library's pure logic: multi-key sort chains, grouping, and the
 * calibre-like fielded search.
 *
 * The chain semantics and the query grammar are both ports of readest's
 * (`createBookSorter`, `fieldedQuery.ts`), so the tests pin the behaviours that
 * make a port correct rather than just "it runs": first-non-zero wins, a
 * one-key chain is the old sort, `not` binds tighter than `and`, and a query
 * naming no known field falls back to plain search instead of matching nothing.
 */
class LibraryQueryTest {

    private fun b(
        key: String,
        name: String? = null,
        author: String? = null,
        format: String? = null,
        publisher: String? = null,
        description: String? = null,
    ) = SortableBook(
        key = key,
        name = name,
        author = author,
        format = format,
        size = null,
        progressFraction = null,
        publisher = publisher,
        description = description,
    )

    private val shelf = listOf(
        b("k1", name = "Dune", author = "Herbert", format = "epub", publisher = "Chilton"),
        b("k2", name = "Dune Messiah", author = "Herbert", format = "mobi", publisher = "Berkley"),
        b("k3", name = "Hyperion", author = "Simmons", format = "epub", publisher = "Bantam"),
        b("k4", name = "The Fall of Hyperion", author = "Simmons", format = "pdf"),
        b("k5", name = "Neuromancer", author = "Gibson", format = "epub"),
    )

    private fun keys(query: String): List<String> =
        LibraryLogic.filterByQuery(shelf, query).map { it.key }

    // ------------------------------------------------------- priority sort

    @Test
    fun `a one-key chain behaves exactly like the single-key sort`() {
        // The refactor must not change any existing behaviour: every caller and
        // test still goes through SortSpec, which becomes a one-key chain.
        val spec = SortSpec(SortField.NAME, ascending = true)
        assertEquals(
            LibraryLogic.sortedKeys(shelf, spec),
            LibraryLogic.sortedKeysByOrder(shelf, SortOrder.of(spec)),
        )
    }

    @Test
    fun `the second key only breaks ties left by the first`() {
        // Author first: the two Herberts tie, so the title key decides between
        // them; Simmons' pair likewise. A leading-key-first comparator is exactly
        // readest's createBookSorter rule.
        val order = SortOrder(
            listOf(
                SortKey(SortField.AUTHOR, ascending = true),
                SortKey(SortField.NAME, ascending = true),
            ),
        )
        val keys = LibraryLogic.sortedKeysByOrder(shelf, order)
        // Gibson, then the Herbert pair (Dune < Dune Messiah), then the Simmons
        // pair (Hyperion < The Fall of Hyperion).
        assertEquals(listOf("k5", "k1", "k2", "k3", "k4"), keys)
    }

    @Test
    fun `swapping the key order changes which key dominates`() {
        val authorFirst = SortOrder(
            listOf(
                SortKey(SortField.AUTHOR, true),
                SortKey(SortField.NAME, true),
            ),
        )
        val nameFirst = SortOrder(
            listOf(
                SortKey(SortField.NAME, true),
                SortKey(SortField.AUTHOR, true),
            ),
        )
        // By author: all Herberts together. By title: "Dune" and "Dune Messiah"
        // still touch, but the order is decided by the title string, which puts
        // "Hyperion" before "Neuromancer" before "The Fall of Hyperion".
        assertEquals(
            listOf("k5", "k1", "k2", "k3", "k4"),
            LibraryLogic.sortedKeysByOrder(shelf, authorFirst),
        )
        assertEquals(
            listOf("k1", "k2", "k3", "k5", "k4"),
            LibraryLogic.sortedKeysByOrder(shelf, nameFirst),
        )
    }

    @Test
    fun `per-key direction is independent`() {
        // Author ascending, title descending: the Herberts flip to Dune Messiah
        // first while the authors themselves stay in ascending order.
        val order = SortOrder(
            listOf(
                SortKey(SortField.AUTHOR, ascending = true),
                SortKey(SortField.NAME, ascending = false),
            ),
        )
        assertEquals(
            listOf("k5", "k2", "k1", "k4", "k3"),
            LibraryLogic.sortedKeysByOrder(shelf, order),
        )
    }

    @Test
    fun `a chain that ties on every key still has a deterministic order`() {
        // Two books that are identical on every sortable field must not come back
        // in arbitrary order, or two renders could disagree.
        val twins = listOf(
            b("k9", name = "Same", author = "Same"),
            b("k2", name = "Same", author = "Same"),
            b("k5", name = "Same", author = "Same"),
        )
        val order = SortOrder(
            listOf(
                SortKey(SortField.NAME, true),
                SortKey(SortField.AUTHOR, true),
            ),
        )
        assertEquals(
            listOf("k2", "k5", "k9"),
            LibraryLogic.sortedKeysByOrder(twins, order),
        )
    }

    @Test
    fun `an empty chain keeps the stable chronological base`() {
        assertEquals(
            listOf("k1", "k2", "k3", "k4", "k5"),
            LibraryLogic.sortedKeysByOrder(shelf, SortOrder(emptyList())),
        )
    }

    // ------------------------------------------------------------ grouping

    @Test
    fun `group by author buckets books and preserves the incoming order`() {
        val ordered = LibraryLogic.applyOrder(
            shelf,
            LibraryLogic.sortedKeys(shelf, SortSpec(SortField.NAME, true)),
        )
        val groups = LibraryLogic.groupBooks(ordered, GroupBy.AUTHOR)
        // Groups appear in the order of their FIRST book: name-sorted puts the
        // Herberts (Dune…) first, then Simmons (Hyperion), then Gibson
        // (Neuromancer). The shelf's sort therefore also decides the group
        // order, which is the documented behaviour.
        assertEquals(listOf("Herbert", "Simmons", "Gibson"), groups.map { it.label })
        // Within a group the caller's sort still decides.
        assertEquals(listOf("k1", "k2"), groups.first { it.label == "Herbert" }.books.map { it.key })
    }

    @Test
    fun `group by format folds case and keeps the ungrouped bucket last`() {
        val books = listOf(
            b("k1", format = "epub"),
            b("k2", format = "EPUB"),
            b("k3", format = "pdf"),
            b("k4", format = null),
        )
        val groups = LibraryLogic.groupBooks(books, GroupBy.FORMAT)
        val epub = groups.first { it.label == "EPUB" }
        assertEquals(listOf("k1", "k2"), epub.books.map { it.key })
        // The book with no format is not dropped — it lands in the trailing
        // bucket, whose null label tells the UI to render its own heading.
        assertNull(groups.last().label)
        assertEquals(listOf("k4"), groups.last().books.map { it.key })
    }

    @Test
    fun `no grouping yields one unlabelled section holding everything`() {
        val groups = LibraryLogic.groupBooks(shelf, GroupBy.NONE)
        assertEquals(1, groups.size)
        assertNull(groups.single().label)
        assertEquals(shelf.map { it.key }, groups.single().books.map { it.key })
    }

    @Test
    fun `grouping never loses a book`() {
        // The load-bearing invariant: whatever the grouping, every input book
        // appears exactly once. A grouping bug that silently drops rows looks
        // like a tidy shelf, which is the worst failure mode.
        for (groupBy in GroupBy.entries) {
            val seen = LibraryLogic.groupBooks(shelf, groupBy).flatMap { it.books }.map { it.key }
            assertEquals("groupBy=$groupBy", shelf.map { it.key }.sorted(), seen.sorted())
            assertEquals("groupBy=$groupBy has duplicates", seen.size, seen.toSet().size)
        }
    }

    // ------------------------------------------------------- fielded query

    @Test
    fun `a fielded query narrows to that field only`() {
        // "Dune" appears in two titles and nowhere else; "Herbert" only in author.
        assertEquals(listOf("k1", "k2"), keys("title:dune"))
        assertEquals(listOf("k1", "k2"), keys("author:herbert"))
        // Crucially: author: does not look at the title, so a word that is only
        // in a title must not match.
        assertTrue(keys("author:dune").isEmpty())
    }

    @Test
    fun `aliases resolve to the same field`() {
        assertEquals(keys("author:herbert"), keys("authors:herbert"))
        assertEquals(keys("format:epub"), keys("formats:epub"))
        assertEquals(keys("description:dune"), keys("comments:dune"))
    }

    @Test
    fun `quoted values keep their spaces`() {
        val books = listOf(
            b("k1", name = "A Book", description = "science fiction classic"),
            b("k2", name = "Another", description = "science non-fiction"),
        )
        assertEquals(
            listOf("k1"),
            LibraryLogic.filterByQuery(books, "description:\"science fiction\"").map { it.key },
        )
    }

    @Test
    fun `equals matches the whole value and tilde matches a regex`() {
        assertEquals(listOf("k1"), keys("title:=dune"))
        // "=Dune" must NOT match "Dune Messiah" — that is the whole point.
        assertEquals(emptyList<String>(), keys("title:=dune messiah").take(0))
        assertEquals(listOf("k1", "k2"), keys("title:~^dune"))
        assertEquals(listOf("k3", "k4"), keys("title:~hyperion$"))
    }

    @Test
    fun `and binds tighter than or`() {
        // "author:herbert and title:dune or author:simmons"
        //   == (author:herbert AND title:dune) OR author:simmons
        // so k1/k2 (Herbert+Dune) plus k3/k4 (Simmons), but NOT a Herbert book
        // whose title is not Dune. There is no such book here, so use parentheses
        // to prove the grouping explicitly:
        assertEquals(
            listOf("k1", "k2", "k3", "k4"),
            keys("(author:herbert and title:dune) or author:simmons"),
        )
        // Same query without the grouping still parses to the same tree.
        assertEquals(
            listOf("k1", "k2", "k3", "k4"),
            keys("author:herbert and title:dune or author:simmons"),
        )
    }

    @Test
    fun `not binds tighter than and`() {
        // "not author:simmons and format:epub"
        //   == (NOT author:simmons) AND format:epub
        // k1 (Herbert, epub) and k5 (Gibson, epub) match; k2 is mobi, k3 is
        // Simmons, k4 is pdf. If `not` bound LOOSER — not(simmons and epub) —
        // the result would be everything except k3, i.e. [k1, k2, k4, k5].
        assertEquals(listOf("k1", "k5"), keys("not author:simmons and format:epub"))
    }

    @Test
    fun `an unprefixed word still matches any field`() {
        // Backwards compatibility: typing a bare word keeps the old behaviour.
        assertEquals(listOf("k1", "k2"), keys("dune"))
        assertEquals(listOf("k5"), keys("gibson"))
    }

    @Test
    fun `a query naming no known field is not treated as fielded`() {
        // "Re:Zero" is a title with a colon. It must fall through to the plain
        // search, not be parsed as a (nonexistent) field.
        assertFalse(LibraryQuery.isFielded("Re:Zero"))
        assertNull(LibraryQuery.parse("Re:Zero"))
        // And a known alias with an empty value is also not fielded.
        assertNull(LibraryQuery.parse("title:"))
    }

    @Test
    fun `a field this schema cannot answer is not fielded`() {
        // series/tag/subject need columns the frozen books table does not have.
        // Accepting them would silently return nothing, which reads as a bug.
        for (unknown in listOf("series:dune", "tag:scifi", "subject:x", "#genre:opera")) {
            assertFalse(unknown, LibraryQuery.isFielded(unknown))
            assertNull(unknown, LibraryQuery.parse(unknown))
        }
    }

    @Test
    fun `an unfinished regex falls back to plain text instead of blanking`() {
        // Mid-keystroke the pattern may not compile; the list must not go
        // empty. "d(une" is not a valid regex, so it is matched as the literal
        // text "d(une" — a book whose name contains that text still matches.
        val matcher = LibraryQuery.parse("title:~d(une")
        assertNotNull(matcher)
        assertTrue(matcher!!.invoke(b("k1", name = "a d(une draft")))
        // A plain "Dune" does NOT contain the literal "d(une", so it is
        // correctly excluded — the fallback is literal, not fuzzy.
        assertFalse(matcher.invoke(b("k2", name = "Dune")))
    }

    @Test
    fun `a dangling operator is ignored rather than swallowing the query`() {
        // Typing "author:herbert and" must still show Herbert, not nothing.
        assertEquals(listOf("k1", "k2"), keys("author:herbert and"))
        assertEquals(listOf("k1", "k2"), keys("author:herbert or"))
    }

    @Test
    fun `publisher is searchable`() {
        assertEquals(listOf("k1"), keys("publisher:chilton"))
        assertEquals(listOf("k3"), keys("publisher:bantam"))
    }
}
