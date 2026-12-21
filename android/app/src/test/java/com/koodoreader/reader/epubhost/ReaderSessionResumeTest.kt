package com.koodoreader.reader.epubhost

import org.junit.Assert.assertEquals
import org.junit.Test

/** 位置恢复：CFI 失效时回退到百分比，正常 CFI 优先。 */
class ReaderSessionResumeTest {

    private fun session(pages: Int, cfiToPage: Map<String, Int>) = object : ReaderSession {
        override val pageCount: Int = pages
        override val chapterCount: Int = 1
        override fun pageLines(page: Int) = emptyList<com.koodoreader.engine.layout.LayoutLine>()
        override fun cfiForPage(page: Int): String? = null
        override fun pageForCfi(cfi: String): Int? = cfiToPage[cfi]
        override fun pageOfChapter(chapterOrder: Int): Int = 0
        override fun chapterLabel(chapterOrder: Int): String = ""
        override fun close() = Unit
    }

    @Test
    fun `a valid cfi wins over the fraction`() {
        val s = session(pages = 10, cfiToPage = mapOf("good" to 7))
        assertEquals(7, s.resumePage("good", fallbackFraction = 0.2))
    }

    @Test
    fun `an unknown cfi falls back to the saved fraction`() {
        val s = session(pages = 10, cfiToPage = emptyMap())
        assertEquals(5, s.resumePage("stale", fallbackFraction = 0.5))
    }

    @Test
    fun `no cfi and no fraction starts at page zero`() {
        val s = session(pages = 10, cfiToPage = emptyMap())
        assertEquals(0, s.resumePage(null, fallbackFraction = 0.0))
        assertEquals(0, s.resumePage("", fallbackFraction = 0.0))
    }

    @Test
    fun `the fallback is clamped to the last page`() {
        val s = session(pages = 10, cfiToPage = emptyMap())
        assertEquals(9, s.resumePage("stale", fallbackFraction = 1.0))
        assertEquals(9, s.resumePage("stale", fallbackFraction = 2.0))
    }

    @Test
    fun `an empty document never restores out of range`() {
        val s = session(pages = 0, cfiToPage = mapOf("good" to 3))
        assertEquals(0, s.resumePage("good", fallbackFraction = 0.5))
    }
}
