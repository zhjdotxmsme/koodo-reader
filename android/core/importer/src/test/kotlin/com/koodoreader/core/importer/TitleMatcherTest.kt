package com.koodoreader.core.importer

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

/**
 * 同名判断语义，用例直接取自 Reeden 文档的示例：
 * 首尾括号忽略、作者模式忽略、空格标点全半角大小写忽略、卷册标记永远区分。
 */
class TitleMatcherTest {

    private fun same(a: String, b: String): Boolean =
        TitleMatcher.normalize(a) == TitleMatcher.normalize(b)

    @Test
    fun `leading and trailing brackets are ignored`() {
        assertEquals("长夜行舟", TitleMatcher.normalize("【精校】长夜行舟[更123]"))
        assertEquals("长夜行舟", TitleMatcher.normalize("长夜行舟[更120]"))
    }

    @Test
    fun `volume markers always distinguish books`() {
        assertNotEquals(
            TitleMatcher.normalize("山海旧梦(上)"),
            TitleMatcher.normalize("山海旧梦(下)"),
        )
        assertNotEquals(
            TitleMatcher.normalize("某某第2卷"),
            TitleMatcher.normalize("某某第3卷"),
        )
    }

    @Test
    fun `author patterns are ignored`() {
        assertEquals(
            TitleMatcher.normalize("长夜行舟"),
            TitleMatcher.normalize("长夜行舟 - 林舟"),
        )
        assertEquals(
            TitleMatcher.normalize("活着"),
            TitleMatcher.normalize("活着 作者：余华"),
        )
    }

    @Test
    fun `spaces punctuation width and case are ignored`() {
        assertEquals(
            TitleMatcher.normalize("The  Hobbit!!"),
            TitleMatcher.normalize("ｔｈｅhobbit"),
        )
        assertEquals(
            TitleMatcher.normalize("三体：地球往事"),
            TitleMatcher.normalize("三体 地球往事"),
        )
    }

    @Test
    fun `brackets in the middle of a title are kept`() {
        assertNotEquals(
            TitleMatcher.normalize("山海(上)旧梦"),
            TitleMatcher.normalize("山海旧梦"),
        )
    }

    @Test
    fun `custom rules apply before volume detection`() {
        val rules = TitleMatcher.parseCustomRules("\\[精校\\]")
        assertEquals(
            "长夜行舟下",
            TitleMatcher.normalize("[精校]长夜行舟(下)", rules),
        )
        // 自定义规则也可以剥掉中间的噪声
        val mid = TitleMatcher.parseCustomRules("（校对）")
        assertEquals("三体", TitleMatcher.normalize("三体（校对）", mid))
    }

    @Test
    fun `invalid custom rule lines are ignored`() {
        val rules = TitleMatcher.parseCustomRules("(\n\\[x\\]")
        assertEquals(1, rules.size)
    }

    @Test
    fun `empty title normalizes to empty`() {
        assertEquals("", TitleMatcher.normalize("  【 】 "))
    }
}
