package com.koodoreader.reader.reader

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TocMappingsFlatTest {

    @Test
    fun flat_ncx_labels_gain_two_level_hierarchy() {
        val labels = listOf(
            "前言", "目录",
            "北魏后宫子贵母死之制的形成和演变",
            "一　《魏书》“子贵母死”所据的汉典和旧法",
            "二　拓跋部早期君位传承中后妃的作用",
            "代北地区拓跋与乌桓的共生关系",
            "一　缘　起",
            "二　拓跋东、中、西三部简况",
            "附录一　关于拓跋地境等讨论二题（摘录）",
            "附录二　《魏书》所见的若干乌桓姓氏（摘录）",
            "修订本后记",
        )
        val items = labels.map { com.koodoreader.reader.epubhost.FoliateHostBridge.TocItem(it, "OEBPS/a.html", "", 0) }
        val mapped = TocMappings.fromFoliate(items)
        assertEquals(listOf(1, 1, 1, 2, 2, 1, 2, 2, 1, 1, 1), mapped.map { it.level })
    }

    @Test
    fun flat_ncx_orphan_numbered_single_sequence_stays_level_one() {
        // A book whose chapters are simply 一..四 without multi-cluster restarts must not be demoted.
        assertEquals(listOf(1, 1, 1, 1, 1), TocMappings.inferFlatTocLevels(listOf("一　开篇", "二　发展", "三　高潮", "四　结尾", "尾声")))
        assertEquals(listOf(1, 1, 1, 1), TocMappings.inferFlatTocLevels(listOf("前言", "1 概述", "2 架构", "3 部署")))
    }

    @Test
    fun dotted_decimal_titles_map_to_true_level_depth() {
        // Modeled on 《c陷阱与缺陷》 flat NCX: `1 词法缺陷` is chapter L1, `1.1` is section L2.
        val labels = listOf("前言", "目录", "1 词法缺陷", "1.1 = 不是 ==", "1.2 和 | 不是 和 ||", "2 句法缺陷", "2.1 理解声明")
        assertEquals(listOf(1, 1, 1, 2, 2, 1, 2), TocMappings.inferFlatTocLevels(labels))

        // Modeled on 《tensorflow实战》: three dotted levels preserved as L1/L2/L3.
        val t3 = listOf("前言", "第1章　深度学习简介", "1.1　人工智能", "1.3　深度学习的应用", "1.3.1　计算机视觉", "1.3.2　语音识别", "2 句法")
        assertEquals(listOf(1, 1, 2, 2, 3, 3, 1), TocMappings.inferFlatTocLevels(t3))
    }

    @Test
    fun nested_ncx_depth_is_preserved_untouched() {
        val items = listOf(
            com.koodoreader.reader.epubhost.FoliateHostBridge.TocItem("Part", "a", "", 0),
            com.koodoreader.reader.epubhost.FoliateHostBridge.TocItem("Chapter", "b", "", 1),
            com.koodoreader.reader.epubhost.FoliateHostBridge.TocItem("Section", "c", "", 2),
            com.koodoreader.reader.epubhost.FoliateHostBridge.TocItem("Chapter 2", "d", "", 1),
        )
        val levels = TocMappings.fromFoliate(items).map { it.level }
        assertEquals(listOf(1, 2, 3, 2), levels)
        assertTrue(TocMappings.fromFoliate(items)[1].href == "b")
    }

    @Test
    fun chinese_numerals_support_hundreds_thousands_liang_and_zero() {
        assertEquals(100, TocMappings.chineseNumberOrNull("一百"))
        assertEquals(200, TocMappings.chineseNumberOrNull("两百"))
        assertEquals(105, TocMappings.chineseNumberOrNull("一百零五"))
        assertEquals(103, TocMappings.chineseNumberOrNull("第一百零三"))
        assertEquals(103, TocMappings.chineseNumberOrNull("一百零三"))
        assertEquals(1234, TocMappings.chineseNumberOrNull("一千二百三十四"))
        assertEquals(23, TocMappings.chineseNumberOrNull("二十三"))
        assertEquals(2005, TocMappings.chineseNumberOrNull("两千零五"))
        assertEquals(10, TocMappings.chineseNumberOrNull("十"))
        assertEquals(15, TocMappings.chineseNumberOrNull("十五"))
        assertEquals(23, TocMappings.chineseNumberOrNull("二三"))
        assertEquals(null, TocMappings.chineseNumberOrNull("百零十百"))
    }
}
