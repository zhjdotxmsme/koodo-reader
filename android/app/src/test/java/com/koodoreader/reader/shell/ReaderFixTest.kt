package com.koodoreader.reader.shell

import com.koodoreader.engine.feature.TextRule
import com.koodoreader.engine.feature.TextRuleEngine
import com.koodoreader.engine.feature.TextRuleJson
import com.koodoreader.engine.layout.SpineItem
import com.koodoreader.engine.layout.TextBlock
import com.koodoreader.engine.layout.reader.ChapterDescriptor
import com.koodoreader.engine.layout.reader.ChapterLoader
import com.koodoreader.reader.reader.HeaderChromeConfig
import com.koodoreader.reader.reader.HeaderFooterMutualExclusion
import com.koodoreader.reader.reader.TextRulesChapterLoader
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Pure JVM tests for reader scope filtering, search handoff, handles, and header exclusivity. */
class ReaderFixTest {

    @AfterEach
    fun tearDown() {
        PendingReaderSearch.clear()
    }

    @Test
    fun `PendingReaderSearch never leaks bookA query into bookB and preserves untagged legacy`() {
        PendingReaderSearch.offer("张三", "bookA")
        assertNull(PendingReaderSearch.consumeFor("bookB"))
        assertEquals("张三", PendingReaderSearch.peekFor("bookA"))
        assertEquals("张三", PendingReaderSearch.consumeFor("bookA"))
        assertNull(PendingReaderSearch.peekFor("bookA"))
        assertNull(PendingReaderSearch.consumeFor("bookA"))

        PendingReaderSearch.pendingQuery = "legacy"
        assertEquals("legacy", PendingReaderSearch.peekFor("bookX"))
        assertEquals("legacy", PendingReaderSearch.consumeFor("bookX"))
        assertNull(PendingReaderSearch.pendingQuery)

        PendingReaderSearch.offer("李四", "bookB")
        PendingReaderSearch.pendingQuery = null
        assertNull(PendingReaderSearch.peekFor("bookB"))
    }

    private val scopedRules = listOf(
        TextRule(id = "g", pattern = "广告", replacement = "", scope = TextRule.SCOPE_ALL),
        TextRule(
            id = "a", pattern = "秘密", replacement = "甲秘",
            scope = TextRule.SCOPE_BOOK, bookKey = "bookA",
        ),
        TextRule(
            id = "b", pattern = "秘密", replacement = "乙秘",
            scope = TextRule.SCOPE_BOOK, bookKey = "bookB",
        ),
    )

    @Test
    fun `scope book rules apply only to matching book in PurifiedText and JSON filter`() {
        val json = TextRuleJson.exportRules(scopedRules)
        assertEquals("甲秘", ReaderPurifiedText.plain("广告秘密", json, "bookA"))
        assertEquals("乙秘", ReaderPurifiedText.plain("广告秘密", json, "bookB"))
        assertEquals("秘密", ReaderPurifiedText.plain("广告秘密", json, null))

        val filteredForB = TextRuleJson.importRules(filterRulesJsonForBook(json, "bookB")).rules
        assertEquals(listOf("g", "b"), filteredForB.map { it.id })
        val filteredForNone = TextRuleJson.importRules(filterRulesJsonForBook(json, null)).rules
        assertEquals(listOf("g"), filteredForNone.map { it.id })
        assertTrue(filteredForB.all { it.scope != TextRule.SCOPE_BOOK || it.bookKey == "bookB" })
    }

    @Test
    fun `TextRulesChapterLoader scopes per-book rules and works with null bookKey`() {
        val json = TextRuleJson.exportRules(scopedRules)
        val inner = object : ChapterLoader {
            override fun descriptors(): List<ChapterDescriptor> = listOf(ChapterDescriptor("0", "c", 1, 6))
            override fun load(id: String, disableAuthorCss: Boolean): SpineItem = SpineItem(
                index = 0, href = "0", title = "c",
                blocks = listOf(TextBlock("广告秘密", elementIndex = 0)),
            )
            override fun close() = Unit
        }
        val loaderA = TextRulesChapterLoader(inner, json, bookKey = "bookA")
        assertEquals("甲秘", loaderA.load("0").blocks.single().text)
        val loaderNone = TextRulesChapterLoader(inner, json, bookKey = null)
        assertEquals("秘密", loaderNone.load("0").blocks.single().text)
        val loaderLegacySingleArg = TextRulesChapterLoader(inner, json)
        assertEquals("秘密", loaderLegacySingleArg.load("0").blocks.single().text)
    }

    @Test
    fun `TextRuleEngine validate rejects invalid regex`() {
        val engine = TextRuleEngine()
        assertTrue(engine.validate("(\\d+)", isRegex = true))
        assertFalse(engine.validate("([", isRegex = true))
        assertTrue(engine.validate("([", isRegex = false))
    }

    @Test
    fun `handle probe Y sits inside line and clampAxis bounds handle centres`() {
        val startProbe = SelectionCardGeometry.handleProbeY(100f, 124f, isStartHandle = true)
        assertTrue(startProbe > 100f && startProbe < 124f)
        assertEquals(109.6f, startProbe, 0.001f)
        val endProbe = SelectionCardGeometry.handleProbeY(200f, 224f, isStartHandle = false)
        assertTrue(endProbe > 200f && endProbe < 224f)
        assertEquals(214.4f, endProbe, 0.001f)
        // Degenerate equal top/bottom never yields the boundary itself.
        val degStart = SelectionCardGeometry.handleProbeY(100f, 100f, isStartHandle = true, fallbackLineHeightPx = 30f)
        assertTrue(degStart > 100f && degStart < 130f)
        assertEquals(20f, SelectionCardGeometry.clampAxis(5f, 20f, 100f), 0.001f)
        assertEquals(100f, SelectionCardGeometry.clampAxis(150f, 20f, 100f), 0.001f)
        assertEquals(50f, SelectionCardGeometry.clampAxis(50f, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY), 0.001f)
    }

    @Test
    fun `header and footer implementations are mutually exclusive`() {
        val headerOn = HeaderChromeConfig(enabled = true)
        val infoDefault = ReaderPageInfoSettings(showHeader = true, showFooter = true, doubleTapLookup = false)

        // Default page info active -> legacy bar suppressed.
        assertFalse(HeaderFooterMutualExclusion.pageInfoChanged(infoDefault, headerOn).second.enabled)
        assertEquals(infoDefault, HeaderFooterMutualExclusion.pageInfoChanged(infoDefault, headerOn).first)

        // User turns legacy header on -> page info header & footer off, lookup preserved.
        val (hNext, pNext) = HeaderFooterMutualExclusion.legacyHeaderChanged(headerOn, infoDefault)
        assertTrue(hNext.enabled)
        assertFalse(pNext.showHeader)
        assertFalse(pNext.showFooter)
        assertFalse(pNext.doubleTapLookup)

        // Turning legacy off does not re-enable page info, and later turning page info on disables legacy.
        val (_, pOff) = HeaderFooterMutualExclusion.legacyHeaderChanged(hNext.copy(enabled = false), pNext)
        assertFalse(pOff.showHeader)
        val (pReOn, hOff) = HeaderFooterMutualExclusion.pageInfoChanged(pNext.copy(showHeader = true), hNext)
        assertTrue(pReOn.showHeader)
        assertFalse(hOff.enabled)
    }
}
