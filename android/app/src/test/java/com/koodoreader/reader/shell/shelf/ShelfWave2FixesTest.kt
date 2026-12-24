package com.koodoreader.reader.shell.shelf

import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.reader.shell.org.BookOrgSnapshot
import com.koodoreader.reader.shell.org.ShelfBookStatus
import com.koodoreader.reader.shell.org.ShelfSettings
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Pure-JVM tests for the bookshelf wave-2 bug fixes. JUnit 5, no org.json / android.* runtime calls.
 */
class ShelfWave2FixesTest {

    private fun book(key: String, title: String = key, author: String? = "作者", format: String = "epub"): BookEntity =
        BookEntity(key = key, name = title, author = author, format = format, size = 1024)

    @Test
    fun `category overview preserves visibleBooks sort order inside each group`() {
        val b1 = book("b1", "书1")
        val b2 = book("b2", "书2")
        val b3 = book("b3", "书3")
        val b4 = book("b4", "书4")
        val b5 = book("b5", "书5")
        val b6 = book("b6", "书6")
        val categories = mapOf("历史" to listOf("b3", "b1"), "哲学" to listOf("b4", "b2"))
        val org = BookOrgSnapshot(categoryOrder = listOf("历史", "哲学"))
        // Sort chain order differs from category membership arrays; b6 is filtered out (not visible).
        val visible = listOf(b4, b1, b5, b3, b2)

        val groups = ShelfFilterLogic.categoryOverview(visible, categories, org)

        assertEquals(listOf("历史", "哲学", "未分组"), groups.map { it.name })
        assertEquals(listOf("b1", "b3"), groups[0].books.map { it.key }, "历史 must follow visibleBooks order, not [b3, b1]")
        assertEquals(listOf("b4", "b2"), groups[1].books.map { it.key }, "哲学 must follow visibleBooks order")
        assertEquals(listOf("b5"), groups[2].books.map { it.key }, "synthetic group only contains visible ungrouped books")
        assertTrue(groups.last().isSyntheticUncategorized)
    }

    @Test
    fun `category overview uses custom ungroupedLabel and omits empty synthetic card`() {
        val categories = mapOf("历史" to listOf("b1", "b2"))
        val org = BookOrgSnapshot()
        val mixed = ShelfFilterLogic.categoryOverview(
            listOf(book("b2"), book("u1"), book("b1")), categories, org,
            includeEmpty = false, ungroupedLabel = "Custom Ungrouped",
        )
        assertEquals("Custom Ungrouped", mixed.last().name)
        assertEquals(listOf("u1"), mixed.last().books.map { it.key })

        val allGrouped = ShelfFilterLogic.categoryOverview(
            listOf(book("b1"), book("b2")), categories, org,
            includeEmpty = false, ungroupedLabel = "Custom Ungrouped",
        )
        assertFalse(allGrouped.any { it.isSyntheticUncategorized }, "no synthetic card when no ungrouped visible books")
    }

    @Test
    fun `groupNonCategory author uses injected unknownAuthorLabel`() {
        val books = listOf(book("a", author = "张三"), book("b", author = ""), book("c", author = null))
        val sections = ShelfFilterLogic.groupNonCategory(
            books, "author", BookOrgSnapshot(), emptyMap(),
            unknownAuthorLabel = "Custom Unknown Author", untaggedLabel = "Unused",
        )
        assertEquals(listOf("张三", "Custom Unknown Author"), sections.map { it.first })
        assertEquals(listOf("b", "c"), sections[1].second.map { it.key })
        assertFalse(sections.any { it.first == "未知作者" }, "no hardcoded Chinese author label when custom label supplied")

        val defaultLabel = ShelfFilterLogic.groupNonCategory(
            listOf(book("x", author = " ")), "author", BookOrgSnapshot(), emptyMap(),
        )
        assertEquals("Unknown author", defaultLabel.first().first)
    }

    @Test
    fun `groupNonCategory tag uses injected untaggedLabel and groups multi-tag books per tag`() {
        val books = listOf(book("k1"), book("k2"), book("k3"))
        val org = BookOrgSnapshot(
            bookTags = mapOf("k1" to listOf("科幻", "经典"), "k2" to listOf("科幻"), "k3" to emptyList()),
        )
        val sections = ShelfFilterLogic.groupNonCategory(
            books, "tag", org, emptyMap(),
            unknownAuthorLabel = "Unused", untaggedLabel = "Custom Untagged",
        )
        assertEquals(listOf("科幻", "经典", "Custom Untagged"), sections.map { it.first })
        assertEquals(listOf("k1", "k2"), sections[0].second.map { it.key })
        assertEquals(listOf("k1"), sections[1].second.map { it.key })
        assertEquals(listOf("k3"), sections[2].second.map { it.key }, "tagged books must not leak into untagged bucket")
    }

    @Test
    fun `groupNonCategory status returns labelKeys in status enum order and skips empty statuses`() {
        val books = listOf(book("u"), book("r"), book("f"))
        val org = BookOrgSnapshot(statusOverrides = mapOf("f" to ShelfBookStatus.FINISHED.key))
        val fractions = mapOf("u" to 0.0, "r" to 0.5, "f" to 1.0)
        val sections = ShelfFilterLogic.groupNonCategory(books, "status", org, fractions)
        assertEquals(
            listOf(ShelfBookStatus.UNREAD.labelKey, ShelfBookStatus.READING.labelKey, ShelfBookStatus.FINISHED.labelKey),
            sections.map { it.first },
        )
        assertEquals(listOf("u", "r", "f"), sections.flatMap { pair -> pair.second.map { it.key } })
    }

    @Test
    fun `groupNonCategory none mode yields single untitled section for non-empty input`() {
        val books = listOf(book("1"), book("2"))
        val sections = ShelfFilterLogic.groupNonCategory(books, "none", BookOrgSnapshot(), emptyMap())
        assertEquals(1, sections.size)
        assertEquals("", sections.first().first, "empty title signals callers not to draw a section header")
        assertEquals(books, sections.first().second)
        assertTrue(ShelfFilterLogic.groupNonCategory(emptyList(), "none", BookOrgSnapshot(), emptyMap()).isEmpty())
    }

    @Test
    fun `ShelfFilterState isEmpty reflects every individual filter dimension`() {
        val empty = ShelfFilterState()
        assertTrue(empty.isEmpty)

        val nonEmptyVariants = listOf(
            empty.copy(tags = setOf("t")),
            empty.copy(untaggedOnly = true),
            empty.copy(statuses = setOf(ShelfBookStatus.WANT_TO_READ)),
            empty.copy(categories = setOf("c")),
            empty.copy(authors = setOf("a")),
            empty.copy(formats = setOf("EPUB")),
            empty.copy(ratings = setOf(4)),
            empty.copy(ratings = setOf(0)), // 0 = unrated is still an active filter
            empty.copy(favoritesOnly = true),
            empty.copy(downloadState = "downloaded"),
            empty.copy(downloadState = "not_downloaded"),
        )
        nonEmptyVariants.forEachIndexed { idx, variant ->
            assertFalse(variant.isEmpty, "variant #$idx must not report isEmpty == true")
        }

        assertTrue(empty.copy(ratings = setOf(0), downloadState = "downloaded").clear().isEmpty)
    }

    @Test
    fun `ungrouped drill-down combines search and all filter dimensions via filter with empty categories`() {
        val books = listOf(
            book("h1", "南明史", author = "顾诚", format = "epub"), // in category: must be excluded from ungrouped
            book("u1", "南明小记", author = "顾诚", format = "epub"), // matches every dimension
            book("u2", "南明野史", author = "张三", format = "epub"), // wrong author
            book("u3", "其它故事", author = "顾诚", format = "epub"), // fails search query
            book("u4", "南明杂录", author = "顾诚", format = "epub"), // not downloaded
            book("u5", "南明旧闻", author = "顾诚", format = "epub"), // UNREAD instead of READING
            book("u6", "南明野语", author = "顾诚", format = "epub"), // missing tag
            book("u7", "南明残卷", author = "顾诚", format = "epub"), // rating 2
            book("u8", "南明孤本", author = "顾诚", format = "epub"), // not favorite
        )
        val categories = mapOf("历史" to listOf("h1"))
        val groupedKeys = categories.values.flatten().toSet()
        val org = BookOrgSnapshot(
            bookTags = books.associate { it.key to if (it.key == "u6") emptyList() else listOf("明史") },
            bookRatings = books.associate { it.key to if (it.key == "u7") 2 else 5 },
        )
        val fractions = mapOf("u5" to 0.0) + books.filter { it.key != "u5" }.associate { it.key to 0.5 }
        val downloaded = books.map { it.key }.filter { it != "u4" }.toSet()
        val favorites = books.map { it.key }.filter { it != "u8" }.toSet()
        val settings = ShelfSettings()

        // User also had a category chip selected from quick tabs; drill-down must ignore it.
        val state = ShelfFilterState(
            categories = setOf("历史"),
            tags = setOf("明史"),
            statuses = setOf(ShelfBookStatus.READING),
            authors = setOf("顾诚"),
            formats = setOf("EPUB"),
            ratings = setOf(5),
            favoritesOnly = true,
            downloadState = "downloaded",
        )
        val ungroupedOnly = books.filter { it.key !in groupedKeys }

        val withCategoryStillSet = ShelfMultiFilterLogic.filter(
            books = ungroupedOnly, state = state, org = org, fractions = fractions,
            categories = categories, query = "南明", settings = settings,
            favoriteKeys = favorites, isDownloaded = { it.key in downloaded },
        )
        assertTrue(withCategoryStillSet.isEmpty(), "category chip inside state would wrongly filter ungrouped list empty")

        val result = ShelfMultiFilterLogic.filter(
            books = ungroupedOnly, state = state.copy(categories = emptySet()), org = org, fractions = fractions,
            categories = categories, query = "南明", settings = settings,
            favoriteKeys = favorites, isDownloaded = { it.key in downloaded },
        )
        assertEquals(listOf("u1"), result.map { it.key })
    }

    @Test
    fun `ungrouped drill-down with non-category filters does not drop query or download filters`() {
        val books = listOf(
            book("g1", "Grouped Book", format = "epub"),
            book("u1", "Ungrouped Alpha", format = "epub"),
            book("u2", "Ungrouped Beta", format = "pdf"),
            book("u3", "Alpha Beta", format = "epub"),
        )
        val categories = mapOf("C" to listOf("g1"))
        val downloaded = setOf("u1", "g1")
        val ungrouped = books.filter { it.key !in categories["C"].orEmpty() }
        val state = ShelfFilterState(downloadState = "downloaded", categories = setOf("C"))

        val result = ShelfMultiFilterLogic.filter(
            books = ungrouped,
            state = state.copy(categories = emptySet()),
            org = BookOrgSnapshot(),
            fractions = emptyMap(),
            categories = categories,
            query = "alpha",
            settings = ShelfSettings(),
            isDownloaded = { it.key in downloaded },
        )
        assertEquals(listOf("u1"), result.map { it.key })
    }

    @Test
    fun `exportExtension strips enc suffix and prefers book format`() {
        assertEquals("epub", ShelfFilterLogic.exportExtension("epub", "abc.epub.enc"))
        assertEquals("epub", ShelfFilterLogic.exportExtension("EPUB", "abc.epub.enc"))
        assertEquals("pdf", ShelfFilterLogic.exportExtension("pdf", "abc.epub.enc"), "book.format takes priority")
        assertEquals("mobi", ShelfFilterLogic.exportExtension(null, "abc.mobi.enc"))
        assertEquals("pdf", ShelfFilterLogic.exportExtension("", "abc.pdf"))
        assertEquals("epub", ShelfFilterLogic.exportExtension("enc", "abc.epub.enc"), "format 'enc' is never a real book format")
        assertEquals("bin", ShelfFilterLogic.exportExtension(null, "plainname"))
        assertFalse(ShelfFilterLogic.exportExtension(null, "book.azw3.enc") == "enc")
    }

    @Test
    fun `exportFileName always ends with real format extension and never dot-enc`() {
        assertEquals("我的书.epub", ShelfFilterLogic.exportFileName("我的书", "k1", null, "k1.epub.enc"))
        assertEquals("A_B_C_D.pdf", ShelfFilterLogic.exportFileName("A/B:C*D", "k1", "PDF", "k1.epub.enc"))
        assertEquals("key123.mobi", ShelfFilterLogic.exportFileName("", "key123", null, "key123.mobi.enc"))
        assertEquals("foo.epub", ShelfFilterLogic.exportFileName("foo.enc", "k1", "epub", "k1.epub.enc"))
        assertEquals("plain.txt", ShelfFilterLogic.exportFileName("plain", "k2", null, "plain.txt"))

        for (name in listOf(
            ShelfFilterLogic.exportFileName("书名", "k", "epub", "k.epub.enc"),
            ShelfFilterLogic.exportFileName(null, "k", null, "k.pdf.enc"),
            ShelfFilterLogic.exportFileName("enc", "k", null, "k.enc"),
        )) {
            assertFalse(name.endsWith(".enc"), "export/share filename must never end in .enc: $name")
            assertFalse(name.contains(".epub.enc"), "filename must not embed .epub.enc: $name")
        }
    }

    @Test
    fun `spineDepthSpec scales visual depth monotonically across weak medium strong`() {
        val weak = ShelfFilterLogic.spineDepthSpec("弱")
        val mid = ShelfFilterLogic.spineDepthSpec("中")
        val strong = ShelfFilterLogic.spineDepthSpec("强")

        assertTrue(weak.edgeWidthDp < mid.edgeWidthDp && mid.edgeWidthDp < strong.edgeWidthDp)
        assertTrue(weak.shadeAlpha < mid.shadeAlpha && mid.shadeAlpha < strong.shadeAlpha)
        assertTrue(weak.highlightAlpha < mid.highlightAlpha && mid.highlightAlpha < strong.highlightAlpha)
        assertTrue(weak.shadowElevationDp < mid.shadowElevationDp && mid.shadowElevationDp < strong.shadowElevationDp)
        assertTrue(weak.boardShadowAlpha < mid.boardShadowAlpha && mid.boardShadowAlpha < strong.boardShadowAlpha)
        assertEquals(weak, ShelfFilterLogic.spineDepthSpec("unknown-value"), "unknown spineDepth falls back to weak")
    }
}
