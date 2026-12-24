package com.koodoreader.reader.reader

import com.koodoreader.engine.annotate.CfiAnchor
import com.koodoreader.engine.layout.CfiAddressing
import com.koodoreader.engine.layout.LayoutPosition
import com.koodoreader.reader.shell.BookmarkLogic
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BookmarkLogicTest {

    @Test
    fun bookmark_position_matching_requires_non_blank_equal_cfi() {
        assertTrue(BookmarkLogic.bookmarkMatchesPosition("epubcfi(/6/4!/2/0/2:10)", "epubcfi(/6/4!/2/0/2:10)"))
        assertTrue(BookmarkLogic.bookmarkMatchesPosition("  epubcfi(/6/4!/2/0) ", "epubcfi(/6/4!/2/0)"))
        assertFalse(BookmarkLogic.bookmarkMatchesPosition("epubcfi(/6/4!/2/0)", "epubcfi(/6/6!/2/0)"))
        assertFalse(BookmarkLogic.bookmarkMatchesPosition(null, "epubcfi(/6/4!/2/0)"))
        assertFalse(BookmarkLogic.bookmarkMatchesPosition("", ""))
        assertFalse(BookmarkLogic.bookmarkMatchesPosition("   ", "   "))
    }

    @Test
    fun native_kernel_cfi_distinguished_from_foliate_and_pdf_cfi() {
        val p1 = CfiAddressing.toCfi(LayoutPosition(2, 4, 3))
        val p2 = CfiAddressing.toCfi(LayoutPosition(2, 4, 20))
        assertTrue(BookmarkLogic.isNativeKernelCfi(p1))
        assertTrue(BookmarkLogic.isNativeKernelCfi(CfiAnchor.rangeCfi(p1, p2)))
        assertFalse(BookmarkLogic.isNativeKernelCfi("epubcfi(/6/4!/4/2:3)"))
        assertFalse(BookmarkLogic.isNativeKernelCfi("""{"fingerprint":"abc","page":3}"""))
        assertFalse(BookmarkLogic.isNativeKernelCfi(""))
    }

    @Test
    fun foliate_spine_index_reads_step_before_bang() {
        assertEquals(0, BookmarkLogic.foliateSpineIndex("epubcfi(/6/2!/4/2:3)"))
        assertEquals(1, BookmarkLogic.foliateSpineIndex("epubcfi(/6/4[cover]!/4/2:0)"))
        assertEquals(1, BookmarkLogic.foliateSpineIndex("epubcfi(/6/4!/4/2:0,/4/2:50)"))
        assertNull(BookmarkLogic.foliateSpineIndex("epubcfi(/6/4)"))
        assertNull(BookmarkLogic.foliateSpineIndex(""))
    }

    @Test
    fun fallback_fraction_prefers_stored_percentage_then_native_page() {
        val target = "epubcfi(/6/4!/4/2:10)"
        val stored = listOf(
            "other" to "0.9",
            target to "not-a-number",
        )
        // Invalid stored percentage falls through to native page.
        assertEquals(0.25, BookmarkLogic.fallbackFractionForCfi(target, stored, nativePage = 50, nativePageCount = 200), 1e-9)

        val validStored = stored + (target to "0.0")
        assertEquals(0.0, BookmarkLogic.fallbackFractionForCfi(target, validStored, nativePage = 50, nativePageCount = 200), 1e-9)
        assertEquals(0.0, BookmarkLogic.fallbackFractionForCfi("missing", emptyList()), 1e-9)
        assertEquals(0.5, BookmarkLogic.fallbackFractionForCfi("missing", emptyList(), nativePage = 100, nativePageCount = 200), 1e-9)
    }

    @Test
    fun text_location_for_fraction_uses_char_weights_with_uniform_fallback() {
        val chapters = listOf("a" to 100, "b" to 300, "c" to 100)
        assertEquals("a", BookmarkLogic.textLocationForFraction(chapters, 0.0).chapterId)
        val midB = BookmarkLogic.textLocationForFraction(chapters, 0.25)
        assertEquals("b", midB.chapterId)
        assertEquals(25, midB.start)
        val end = BookmarkLogic.textLocationForFraction(chapters, 1.0)
        assertEquals("c", end.chapterId)
        assertEquals(100, end.start)

        val zeroCounts = listOf("c0" to 0, "c1" to 0, "c2" to 0, "c3" to 0)
        assertEquals("c2", BookmarkLogic.textLocationForFraction(zeroCounts, 0.6).chapterId)
        assertEquals("", BookmarkLogic.textLocationForFraction(emptyList(), 0.5).chapterId)
    }
}
