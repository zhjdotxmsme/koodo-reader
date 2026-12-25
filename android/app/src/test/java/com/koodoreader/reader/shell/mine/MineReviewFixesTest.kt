package com.koodoreader.reader.shell.mine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MineReviewFixesTest {

    @Test
    fun `tag input normalization trims hash and control characters`() {
        assertEquals("文学", normalizeTagNameInput("  #文学  "))
        assertEquals("科幻", normalizeTagNameInput("科\u001D幻"))
        assertEquals("tag1", normalizeTagNameInput("\u001Dtag1\u001E\t"))
        assertEquals("", normalizeTagNameInput("  # \u001F "))
    }

    @Test
    fun `reserved pseudo tag names are rejected for create and rename`() {
        assertTrue(isReservedTagName("__untagged__"))
        assertTrue(isReservedTagName("__status__:UNREAD"))
        assertFalse(isReservedTagName("normal-tag"))

        assertEquals(
            TagNameIssue.RESERVED,
            tagNameIssue("__untagged__", emptyList()),
        )
        assertEquals(
            TagNameIssue.RESERVED,
            tagNameIssue("  #__status__:FINISHED ", listOf("old")),
        )
    }

    @Test
    fun `rename to existing tag is refused while keeping same name is allowed`() {
        val existing = listOf("小说", "历史")

        assertEquals(TagNameIssue.DUPLICATE, tagNameIssue("小说", existing, currentName = "历史"))
        assertEquals(TagNameIssue.DUPLICATE, tagNameIssue(" #小说 ", existing, currentName = "历史"))
        assertEquals(TagNameIssue.NONE, tagNameIssue("历史", existing, currentName = "历史"))
        assertEquals(TagNameIssue.NONE, tagNameIssue("哲学", existing, currentName = "历史"))
        assertEquals(TagNameIssue.EMPTY, tagNameIssue("   ", existing, currentName = "历史"))
    }

    @Test
    fun `import plan drops orphan book keys and counts skipped entries`() {
        val plan = buildTagImportPlan(
            bookTags = linkedMapOf(
                "existing-1" to listOf("标签A", "#标签B", "标签A"),
                "missing-1" to listOf("标签C"),
                "missing-2" to listOf("__untagged__"),
                "   " to listOf("空白key"),
            ),
            tagNames = listOf("标签A", "独立标签", "__status__:UNREAD"),
            tagGroups = mapOf("分组1" to listOf("标签A", "__untagged__")),
            existingBookKeys = setOf("existing-1", "trashed-but-in-db"),
        )

        assertEquals(3, plan.skippedCount)
        assertEquals(mapOf("existing-1" to listOf("标签A", "标签B")), plan.bookTags)
        assertEquals(listOf("标签A", "独立标签"), plan.tagNames)
        assertEquals(mapOf("分组1" to listOf("标签A")), plan.tagGroups)
        assertTrue(plan.hasAnything)
    }

    @Test
    fun `import plan keeps trashed keys in library set and reports nothing when only orphans remain`() {
        val onlyOrphans = buildTagImportPlan(
            bookTags = mapOf("gone" to listOf("a")),
            tagNames = listOf("__untagged__"),
            tagGroups = emptyMap(),
            existingBookKeys = setOf("kept"),
        )
        assertFalse(onlyOrphans.hasAnything)
        assertEquals(1, onlyOrphans.skippedCount)

        val withTrashed = buildTagImportPlan(
            bookTags = mapOf("in-trash" to listOf("still valid")),
            tagNames = emptyList(),
            tagGroups = emptyMap(),
            existingBookKeys = setOf("in-trash"),
        )
        assertTrue(withTrashed.hasAnything)
        assertEquals(0, withTrashed.skippedCount)
        assertEquals(mapOf("in-trash" to listOf("still valid")), withTrashed.bookTags)
    }

    @Test
    fun `exported json parses and plans cleanly with orphan filtering`() {
        val json = """
            {
              "bookTags": {
                "b1": ["科幻", "__untagged__"],
                "ghost": ["历史"]
              },
              "tagGroups": {"科幻组": ["科幻"]},
              "tagOrder": ["科幻", "历史"]
            }
        """.trimIndent()
        val parsed = parseImportedTags(json)
        val plan = buildTagImportPlan(
            bookTags = parsed.bookTags,
            tagNames = parsed.tagNames,
            tagGroups = parsed.tagGroups,
            existingBookKeys = setOf("b1"),
        )

        assertEquals(mapOf("b1" to listOf("科幻")), plan.bookTags)
        assertEquals(1, plan.skippedCount)
        assertFalse("__untagged__" in plan.tagNames)
        assertTrue("科幻" in plan.tagNames)
        assertEquals(listOf("科幻"), plan.tagGroups["科幻组"])
    }

    @Test
    fun `cache cleanup list covers pure temp caches and never user data dirs`() {
        val dirs = safeCacheDirectoryNames()
        val expected = listOf(
            "tts", "data-export", "backup", "import-backup", "import-data",
            "dict-staging", "dict-import", "book-metadata", "intent-books", "open-decrypted",
        )
        expected.forEach { assertTrue(it in dirs, "expected cache dir $it in whitelist") }
        assertEquals(dirs.size, dirs.distinct().size)

        assertFalse("pdf-shots" in dirs)
        assertFalse("wifi-uploads" in dirs)
        assertFalse("chapter-editor" in dirs)
        assertFalse("quote-card" in dirs)
        assertFalse("fonts" in dirs)
        assertFalse("books" in dirs)

        // Top-level cacheDir open-* temp files/dirs (decrypted copies) are cleaned via prefix match.
        assertTrue(isCleanableCacheEntryName("open-sample.epub"))
        assertTrue(isCleanableCacheEntryName("open-decrypted"))
        assertTrue(isCleanableCacheEntryName("data-export"))
        assertFalse(isCleanableCacheEntryName("pdf-shots"))
        assertFalse(isCleanableCacheEntryName("wifi-uploads"))
        assertFalse(isCleanableCacheEntryName("other-open-book.epub"))
        assertFalse(isCleanableCacheEntryName(""))
    }
}
