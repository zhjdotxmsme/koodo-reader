package com.koodoreader.engine.layout.page

import com.koodoreader.core.designsystem.ReaderSettings
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class StaticLayoutPageEngineTest {

    private val engine = StaticLayoutPageEngine()
    private val viewport = Viewport(400, 700, 1f)

    @Test
    fun `strategy is native static layout`() {
        assertEquals(PageEngineStrategy.NATIVE_STATIC_LAYOUT, engine.strategy)
    }

    @Test
    fun `open throws NotImplementedError`() {
        assertThrows<NotImplementedError> {
            runBlocking {
                engine.open(
                    SimpleBookRef("book", 1),
                    ReaderSettings(),
                    viewport,
                )
            }
        }
    }

    @Test
    fun `layout throws NotImplementedError`() {
        assertThrows<NotImplementedError> {
            runBlocking {
                engine.layout(
                    ChapterRef("ch-1", "ch-1.xhtml", "One", 0),
                    ReaderSettings(),
                    viewport,
                )
            }
        }
    }

    @Test
    fun `navigation placeholders are inert`() = runBlocking {
        assertEquals(false, engine.next())
        assertEquals(false, engine.prev())
        assertEquals(false, engine.execute(RenderCommand.GotoCfi("epubcfi(/6/2[id1]!/1:0)")))
        engine.close()
    }
}
