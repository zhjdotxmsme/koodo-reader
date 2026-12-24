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
    fun `cache cleanup list only contains pure caches and never user data dirs`() {
        val dirs = safeCacheDirectoryNames()
        assertTrue("tts" in dirs)
        assertTrue("book-metadata" in dirs)
        assertEquals(dirs.size, dirs.distinct().size)

        assertFalse("backup" in dirs)
        assertFalse("data-export" in dirs)
        assertFalse("pdf-shots" in dirs)
        assertFalse("import-backup" in dirs)
        assertFalse("import-data" in dirs)
        assertFalse("intent-books" in dirs)
        assertFalse("wifi-uploads" in dirs)
        assertTrue(dirs.none { it.startsWith("open-") })
    }
}
