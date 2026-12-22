package com.koodoreader.engine.layout.page

import com.koodoreader.core.designsystem.ReaderSettings
import com.koodoreader.engine.layout.PaginatorOptions
import com.koodoreader.engine.layout.SpineItem
import com.koodoreader.engine.layout.TextAlign
import com.koodoreader.engine.layout.TextBlock
import com.koodoreader.engine.layout.TextMeasurers
import com.koodoreader.engine.layout.reader.ChapterDescriptor
import com.koodoreader.engine.layout.reader.ChapterLoader
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NativePageEngineTest {

    private fun engine(
        text: String = "0123456789".repeat(10),
    ) = NativePageEngine(
        loader = SimpleLoader(text),
        measurer = TextMeasurers.mono(),
        optionsFactory = { s, v ->
            PaginatorOptions(
                fontSizePx = s.fontSize * v.density,
                lineHeightMultiple = s.lineHeight,
                letterSpacingPx = s.letterSpacing * v.density,
                paraSpacingPx = s.paragraphSpacing * v.density,
                marginTopPx = s.marginTop * v.density,
                marginRightPx = s.marginRight * v.density,
                marginBottomPx = s.marginBottom * v.density,
                marginLeftPx = s.marginLeft * v.density,
                columnsPerPage = if (s.twoColumn) 2 else 1,
                columnGapPx = s.columnGap * v.density,
                textAlign = TextAlign.LEFT,
            )
        },
    )

    @Test
    fun `open produces pages and initial position`() = runBlocking {
        val engine = engine()
        engine.open(
            bookRef = SimpleBookRef("book", 1),
            settings = ReaderSettings(fontSize = 10f, lineHeight = 1f),
            viewport = Viewport(40, 50, 1f),
        )

        assertTrue(engine.totalPages.value > 0, "expected pages, got ${engine.totalPages.value}")
        assertEquals("ch-1", engine.position.value.chapterHref)
        assertEquals(0f, engine.position.value.fraction, 1e-4f)
    }

    @Test
    fun `next advances position within chapter`() = runBlocking {
        val engine = engine()
        engine.open(
            bookRef = SimpleBookRef("book", 1),
            settings = ReaderSettings(fontSize = 10f, lineHeight = 1f),
            viewport = Viewport(40, 50, 1f),
        )
        val before = engine.position.value.fraction

        val moved = engine.next()

        assertTrue(moved)
        assertTrue(engine.position.value.fraction > before, "position should advance")
    }

    @Test
    fun `prev moves backward within chapter`() = runBlocking {
        val engine = engine()
        engine.open(
            bookRef = SimpleBookRef("book", 1),
            settings = ReaderSettings(fontSize = 10f, lineHeight = 1f),
            viewport = Viewport(40, 50, 1f),
        )
        engine.next()
        val afterNext = engine.position.value.fraction

        engine.prev()

        assertTrue(engine.position.value.fraction < afterNext, "position should move back")
    }

    @Test
    fun `execute GotoChapter opens requested section`() = runBlocking {
        val engine = engine()
        engine.open(
            bookRef = SimpleBookRef("book", 1),
            settings = ReaderSettings(fontSize = 10f, lineHeight = 1f),
            viewport = Viewport(40, 50, 1f),
        )
        val ok = engine.execute(
            RenderCommand.GotoChapter(sectionIndex = 0, offset = 0),
        )
        assertTrue(ok)
        assertEquals(0, engine.position.value.sectionIndex)
    }

    @Test
    fun `layout maps each layout page to a Page with sectionIndex and fraction`() = runBlocking {
        val settings = ReaderSettings(fontSize = 10f, lineHeight = 1f)
        val engine = engine()
        val pages = engine.layout(
            ChapterRef("ch-1", "ch-1.xhtml", "One", 0),
            settings,
            Viewport(40, 50, 1f),
        )

        assertTrue(pages.isNotEmpty())
        assertEquals(0, pages.first().sectionIndex)
        assertTrue(pages.first().fraction >= 0f)
        assertTrue(pages.last().fraction <= 1f)
        assertTrue(pages.zipWithNext().all { (a, b) -> a.fraction <= b.fraction })
    }

    @Test
    fun `disableAuthorCss is forwarded to loader`() = runBlocking {
        val loader = SimpleLoader("hello world")
        val engine = NativePageEngine(
            loader = loader,
            measurer = TextMeasurers.mono(),
            optionsFactory = { _, _ -> PaginatorOptions() },
        )
        engine.layout(
            ChapterRef("ch-1", "ch-1.xhtml", "One", 0),
            ReaderSettings(disableAuthorCss = true),
            Viewport(400, 700, 1f),
        )
        assertTrue(loader.lastDisableAuthorCss)
    }

    private class SimpleLoader(private val text: String) : ChapterLoader {
        var lastDisableAuthorCss: Boolean = false

        override fun descriptors(): List<ChapterDescriptor> =
            listOf(ChapterDescriptor("ch-1", "One", 1, text.length))

        override fun load(id: String, disableAuthorCss: Boolean): SpineItem {
            lastDisableAuthorCss = disableAuthorCss
            return SpineItem(
                index = 0,
                href = "$id.xhtml",
                blocks = listOf(TextBlock.of(text, elementIndex = 0)),
            )
        }

        override fun close() = Unit
    }
}
