package com.koodoreader.reader.reader

import com.koodoreader.core.importer.TocItem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class FoliateCurrentTocIdTest {

    private val items = listOf(
        TocItem(id = "OEBPS/a.html#0", title = "第一篇 总论", level = 1, href = "OEBPS/a.html", cfi = "epubcfi(/6/2!/1)"),
        TocItem(id = "OEBPS/b.html#1", title = "第二篇 分论", level = 1, href = "OEBPS/b.html", cfi = "epubcfi(/6/6!/1)"),
        TocItem(id = "OEBPS/b.html#2", title = "一　细则", level = 2, href = "OEBPS/b.html#s1", cfi = "epubcfi(/6/6!/3)"),
    )

    @Test
    fun resolves_by_label_and_spine_cfi_prefix() {
        assertEquals("OEBPS/b.html#1", foliateCurrentTocId(items, "第二篇 分论", ""))
        assertEquals("OEBPS/b.html#2", foliateCurrentTocId(items, "一　细则", ""))
        // Exact CFI equality matches subsection, chapter-level prefix hits last matching entry of spine.
        assertEquals("OEBPS/b.html#2", foliateCurrentTocId(items, "", "epubcfi(/6/6!/3)"))
        assertEquals(null, foliateCurrentTocId(items, "", "not-a-cfi"))
    }
}
