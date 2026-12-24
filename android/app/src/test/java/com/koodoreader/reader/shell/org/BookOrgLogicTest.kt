package com.koodoreader.reader.shell.org

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BookOrgLogicTest {

    @Test
    fun `codec round-trips tags, statuses, booklists and special characters`() {
        val original = BookOrgSnapshot(
            bookTags = mapOf("k1" to listOf("哲学", "R&D, 100%"), "k2" to listOf("小说\n卷一")),
            tagOrder = listOf("哲学", "小说\n卷一"),
            newTagOnTop = false,
            tagGroups = mapOf("社科\u001D组" to listOf("哲学")),
            statusOverrides = mapOf("k1" to ShelfBookStatus.PAUSED.key),
            booklists = mapOf("待读: 2026" to listOf("k1", "k2")),
            booklistOrder = listOf("待读: 2026"),
            categoryOrder = listOf("历史", "哲学"),
            nickname = "张三's % 书房",
            bookRatings = mapOf("k1" to 5, "k2" to 3),
        )
        val decoded = BookOrgCodec.decode(BookOrgCodec.encode(original))
        assertEquals(original, decoded)
    }

    @Test
    fun `decode tolerates null and garbage entries`() {
        val s = BookOrgCodec.decode(mapOf("bookTags" to "\u001Dbroken\u001Dk\u001FtagA\u001EtagB", "newTagOnTop" to "yes"))
        assertEquals(listOf("tagA", "tagB"), s.bookTags["k"])
        assertTrue(s.newTagOnTop)
    }

    @Test
    fun `effective status uses override or derives from progress`() {
        val s = BookOrgSnapshot(statusOverrides = mapOf("paused" to ShelfBookStatus.PAUSED.key))
        assertEquals(ShelfBookStatus.PAUSED, BookOrgLogic.effectiveStatus("paused", s, 0.5))
        assertEquals(ShelfBookStatus.UNREAD, BookOrgLogic.effectiveStatus("u", s, 0.0))
        assertEquals(ShelfBookStatus.READING, BookOrgLogic.effectiveStatus("r", s, 0.42))
        assertEquals(ShelfBookStatus.FINISHED, BookOrgLogic.effectiveStatus("f", s, 0.995))
    }

    @Test
    fun `tag counts and ordering honour new-tag-on-top`() {
        val s = BookOrgSnapshot(
            bookTags = mapOf("a" to listOf("哲学", "历史"), "b" to listOf("哲学"), "c" to listOf("社科")),
            // tagOrder 按添加先后追加：「历史」最早，「社科」最后加入
            tagOrder = listOf("历史", "哲学", "社科"),
        )
        assertEquals(2, BookOrgLogic.tagCounts(s.bookTags)["哲学"])
        val sorted = BookOrgLogic.sortedUserTags(s).map { it.first }
        assertEquals("社科", sorted.first(), "newTagOnTop=true 时最后加入的标签排最前")
        val off = BookOrgLogic.sortedUserTags(s.copy(newTagOnTop = false)).map { it.first }
        assertEquals("历史", off.first(), "newTagOnTop=false 时按添加顺序排")
    }

    @Test
    fun `ordered categories skip hidden empty ones when requested`() {
        val cats = mapOf("空组" to emptyList(), "历史" to listOf("b1"))
        val s = BookOrgSnapshot(categoryOrder = listOf("历史", "空组"))
        assertEquals(listOf("历史"), BookOrgLogic.orderedCategoryNames(cats, s, includeEmpty = false).map { it.first })
        assertEquals(2, BookOrgLogic.orderedCategoryNames(cats, s, includeEmpty = true).size)
    }

    @Test
    fun `shelf settings codec round-trips and clamps out-of-range values`() {
        val custom = ShelfSettings(
            layoutMode = "spine", gridColumns = 2, adaptiveColumns = true, columnSpacingDp = 14,
            rowSpacingDp = 18, horizontalMarginDp = 20, coverCornerDp = 10, coverRatio = "3:4",
            coverFit = true, coverSpineSheen = false, spineShowTitle = true, spineGapDp = 5,
            spineHeightJitter = "错落", spineCasual = true, groupMode = "none", showEmptyGroups = true,
            showTagsInList = false, longPressAction = "select", coverTapAction = "open", frostedTopBar = false,
        )
        assertEquals(custom, ShelfSettingsCodec.decode(ShelfSettingsCodec.encode(custom)))

        val clamped = ShelfSettingsCodec.decode(mapOf("gridColumns" to "99", "layoutMode" to "bogus"))
        assertEquals(6, clamped.gridColumns)
        assertEquals("grid", clamped.layoutMode)
        assertFalse(clamped.longPressAction == "select")
    }

    @Test
    fun `home widgets toggle and decode preserve order and filter unknown`() {
        val list = listOf(com.koodoreader.reader.shell.home.HomeWidgetId.TODAY_GOAL)
        assertEquals(1, list.distinct().size)
        val encoded = com.koodoreader.reader.shell.home.HomeWidgets.encode(
            com.koodoreader.reader.shell.home.HomeWidgets.DEFAULT_ORDER,
        )
        assertEquals(
            com.koodoreader.reader.shell.home.HomeWidgets.DEFAULT_ORDER,
            com.koodoreader.reader.shell.home.HomeWidgets.decode(encoded),
        )
        assertEquals(
            com.koodoreader.reader.shell.home.HomeWidgets.DEFAULT_ORDER,
            com.koodoreader.reader.shell.home.HomeWidgets.decode("garbage,,unknown"),
        )
        val toggled = com.koodoreader.reader.shell.home.HomeWidgets.toggle(
            com.koodoreader.reader.shell.home.HomeWidgets.DEFAULT_ORDER,
            com.koodoreader.reader.shell.home.HomeWidgetId.RANDOM_PICK,
        )
        assertTrue(com.koodoreader.reader.shell.home.HomeWidgetId.RANDOM_PICK !in toggled)
        val added = com.koodoreader.reader.shell.home.HomeWidgets.toggle(emptyList(), com.koodoreader.reader.shell.home.HomeWidgetId.RANDOM_PICK)
        assertEquals(listOf(com.koodoreader.reader.shell.home.HomeWidgetId.RANDOM_PICK), added)
    }
}
