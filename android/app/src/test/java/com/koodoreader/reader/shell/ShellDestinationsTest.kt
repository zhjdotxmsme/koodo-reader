package com.koodoreader.reader.shell

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The shell's routing decisions, exercised without Compose.
 *
 * Why these assertions matter: "is the bottom bar visible?" and "which tab is
 * highlighted?" were previously implicit in a single screen's layout code, so
 * nothing could catch a regression such as the bar leaking into the reader.
 * [ShellNav] makes both answerable here.
 *
 * NOTE: this deliberately does not call [ShellNav.reader]. That helper encodes
 * the book key with `android.net.Uri`, which is an unimplemented stub in plain
 * JVM unit tests (no Robolectric, no `isReturnDefaultValues`), so calling it
 * would fail for reasons unrelated to routing. The reader predicates are
 * exercised against literal route strings instead.
 */
class ShellDestinationsTest {

    @Test
    fun `there are exactly five reed-en style tabs in bar order`() {
        assertEquals(
            listOf(ShellTab.LIBRARY, ShellTab.STATS, ShellTab.HOME, ShellTab.MINE, ShellTab.NOTES),
            ShellTab.barOrder(),
        )
    }

    @Test
    fun `the shell starts on the home tab`() {
        assertEquals(ShellTab.HOME, ShellTab.START)
        assertEquals(ShellNav.HOME, ShellTab.START.route)
    }

    @Test
    fun `external reader request opens only on a fresh shell`() {
        assertEquals("stable-key", ShellNav.initialReaderRequest("stable-key", restoring = false))
        assertNull(ShellNav.initialReaderRequest("stable-key", restoring = true))
        assertNull(ShellNav.initialReaderRequest(null, restoring = false))
    }

    @Test
    fun `every tab route matches its own constant`() {
        assertEquals(ShellNav.LIBRARY, ShellTab.LIBRARY.route)
        assertEquals(ShellNav.NOTES, ShellTab.NOTES.route)
        assertEquals(ShellNav.STATS, ShellTab.STATS.route)
        assertEquals(ShellNav.HOME, ShellTab.HOME.route)
        assertEquals(ShellNav.MINE, ShellTab.MINE.route)
    }

    @Test
    fun `all routes are unique`() {
        val routes = ShellNav.allRoutes()
        assertEquals(routes.size, routes.toSet().size, "duplicate route in $routes")
    }

    @Test
    fun `no tab route is a prefix of another route`() {
        // A tab route that prefixes another would let two destinations match the
        // same string; `reader/` excludes itself from this check because it is
        // the pattern that intentionally owns a whole namespace.
        val tabs = ShellTab.barOrder().map { it.route }
        for (a in tabs) {
            for (b in tabs) {
                if (a != b) assertFalse(b.startsWith(a), "'$b' starts with '$a'")
            }
        }
    }

    @Test
    fun `the bar is hidden in the reader for both pattern and concrete routes`() {
        // NavDestination reports the PATTERN; navigation uses the concrete string.
        assertTrue(ShellNav.hidesBottomBar(ShellNav.READER_PATTERN))
        assertTrue(ShellNav.hidesBottomBar("reader/abc123"))
        assertTrue(ShellNav.hidesBottomBar("reader/urn%3Auuid%3A1234"))
    }

    @Test
    fun `reader owns its insets instead of applying outer padding twice`() {
        assertFalse(ShellNav.usesOuterContentPadding(ShellNav.READER_PATTERN))
        assertFalse(ShellNav.usesOuterContentPadding(ShellNav.READER_WITH_CFI_PATTERN))
        assertFalse(ShellNav.usesOuterContentPadding("reader/abc123"))
        for (tab in ShellTab.barOrder()) {
            assertTrue(ShellNav.usesOuterContentPadding(tab.route))
        }
    }

    @Test
    fun `the CFI reader variant also hides the bottom bar`() {
        assertTrue(ShellNav.hidesBottomBar(ShellNav.READER_WITH_CFI_PATTERN))
        assertTrue(ShellNav.hidesBottomBar("reader/abc?cfi=epubcfi(/6/2!)"))
    }

    @Test
    fun `isReader returns true for the CFI reader variants`() {
        assertTrue(ShellNav.isReader(ShellNav.READER_WITH_CFI_PATTERN))
        assertTrue(ShellNav.isReader("reader/book-1?cfi=epubcfi(/6/4!)"))
    }

    @Test
    fun `topLevelFor returns null for the CFI reader`() {
        assertNull(ShellNav.topLevelFor(ShellNav.READER_WITH_CFI_PATTERN))
        assertNull(ShellNav.topLevelFor("reader/book-1?cfi=epubcfi(/6/4!)"))
    }

    @Test
    fun `the bar is visible on every tab`() {
        for (tab in ShellTab.barOrder()) {
            assertFalse(ShellNav.hidesBottomBar(tab.route), "bar hidden on ${tab.route}")
            assertTrue(ShellNav.isTopLevel(tab.route))
        }
    }

    @Test
    fun `the bar is visible on the settings leaves`() {
        // Drilling into Backup / Trash / Dictionary must not cost a back-press to
        // switch tabs.
        for (leaf in listOf(ShellNav.BACKUP, ShellNav.TRASH, ShellNav.DICTIONARY)) {
            assertFalse(ShellNav.hidesBottomBar(leaf), "bar hidden on leaf $leaf")
            assertFalse(ShellNav.isTopLevel(leaf), "$leaf should not be a tab")
        }
    }

    @Test
    fun `immersive drill pages hide the bottom tab bar`() {
        // Reeden hides the 5-tab bar on detail / per-book notes / tag & category lists.
        for (url in listOf(
            "book_detail/abc%3A123",
            "notes_of_book?bookKey=abc",
            "tag_books?tag=历史",
            "category_books?name=哲学",
            "booklist_books?name=想读",
        )) {
            assertTrue(ShellNav.hidesBottomBar(url), "bar should hide on $url")
        }
    }

    @Test
    fun `topLevelFor resolves tabs to themselves`() {
        for (tab in ShellTab.barOrder()) {
            assertEquals(tab, ShellNav.topLevelFor(tab.route))
        }
    }

    @Test
    fun `topLevelFor resolves the settings leaves to the mine tab`() {
        // Settings moved into 我的: drilling into Backup / Trash / Dictionary
        // or 更多设置 keeps 我的 highlighted.
        for (leaf in listOf(ShellNav.SETTINGS, ShellNav.BACKUP, ShellNav.TRASH, ShellNav.DICTIONARY, ShellNav.WORDBOOK)) {
            assertEquals(ShellTab.MINE, ShellNav.topLevelFor(leaf))
        }
    }

    @Test
    fun `new drill routes resolve to their owning tabs`() {
        assertEquals(ShellTab.MINE, ShellNav.topLevelFor(ShellNav.TAG_MANAGE))
        assertEquals(ShellTab.MINE, ShellNav.topLevelFor(ShellNav.CATEGORY_MANAGE))
        assertEquals(ShellTab.MINE, ShellNav.topLevelFor(ShellNav.BOOKLIST_MANAGE))
        assertEquals(ShellTab.MINE, ShellNav.topLevelFor(ShellNav.MY_READING))
        assertEquals(ShellTab.MINE, ShellNav.topLevelFor(ShellNav.STORAGE_MANAGE))
        assertEquals(ShellTab.MINE, ShellNav.topLevelFor(ShellNav.FONT_MANAGE))
        assertEquals(ShellTab.MINE, ShellNav.topLevelFor(ShellNav.THEME_PALETTE))
        assertEquals(ShellTab.MINE, ShellNav.topLevelFor("booklist_books?name=a"))
        assertEquals(ShellTab.LIBRARY, ShellNav.topLevelFor(ShellNav.BOOK_DETAIL_PATTERN))
        assertEquals(ShellTab.LIBRARY, ShellNav.topLevelFor("book_detail/abc"))
        assertEquals(ShellTab.LIBRARY, ShellNav.topLevelFor("tag_books?tag=x"))
        assertEquals(ShellTab.LIBRARY, ShellNav.topLevelFor("category_books?name=x"))
        assertEquals(ShellTab.NOTES, ShellNav.topLevelFor(ShellNav.NOTES_OF_BOOK_PATTERN))
        assertEquals(ShellTab.NOTES, ShellNav.topLevelFor("notes_of_book?bookKey=b"))
        assertEquals(ShellTab.STATS, ShellNav.topLevelFor(ShellNav.GOAL_RECORDS))
        assertEquals(ShellTab.STATS, ShellNav.topLevelFor(ShellNav.ACHIEVEMENTS))
        assertEquals(ShellTab.STATS, ShellNav.topLevelFor(ShellNav.ANNUAL_REPORT))
        for (route in ShellNav.allRoutes()) {
            assertFalse(ShellNav.hidesBottomBar(route) != (route in ShellNav.routesHidingBottomBar()))
        }
    }

    @Test
    fun `topLevelFor returns null for the reader so no tab looks selected`() {
        assertNull(ShellNav.topLevelFor(ShellNav.READER_PATTERN))
        assertNull(ShellNav.topLevelFor("reader/abc123"))
    }

    @Test
    fun `topLevelFor tolerates null and unknown routes`() {
        assertNull(ShellNav.topLevelFor(null))
        assertNull(ShellNav.topLevelFor("no/such/route"))
        assertFalse(ShellNav.hidesBottomBar(null))
    }

    @Test
    fun `the reader prefix cannot shadow a tab route`() {
        // A book whose key is literally "library" must still encode under
        // reader/, so the destination graph cannot open a tab by accident.
        val readerRoute = "reader/library"
        assertTrue(ShellNav.isReader(readerRoute))
        assertFalse(ShellNav.isTopLevel(readerRoute))
        assertNull(ShellNav.topLevelFor(readerRoute))
    }

    @Test
    fun `routesHidingBottomBar matches the hidesBottomBar predicate`() {
        // Guards the single-source claim: whatever the helper lists must be
        // exactly what the predicate hides.
        val hiding = ShellNav.routesHidingBottomBar()
        assertTrue(hiding.isNotEmpty())
        for (r in hiding) assertTrue(ShellNav.hidesBottomBar(r), "$r should hide the bar")
        for (r in ShellNav.allRoutes().filterNot { it in hiding }) {
            assertFalse(ShellNav.hidesBottomBar(r), "$r should show the bar")
        }
    }
}
