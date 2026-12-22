package com.koodoreader.engine.link

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DefaultLinkHandlerTest {

    private val handler = DefaultLinkHandler()

    @Test
    fun `footnote wins over href`() {
        val action = handler.handle(
            href = "https://example.com",
            footnote = "This is a footnote.",
        )
        assertTrue(action is LinkAction.Footnote)
        assertEquals("This is a footnote.", (action as LinkAction.Footnote).text)
    }

    @Test
    fun `http link opens browser`() {
        val action = handler.handle("https://example.com", "")
        assertTrue(action is LinkAction.OpenBrowser)
        assertEquals("https://example.com", (action as LinkAction.OpenBrowser).uri)
    }

    @Test
    fun `mailto link opens browser`() {
        val action = handler.handle("mailto:test@example.com", "")
        assertTrue(action is LinkAction.OpenBrowser)
        assertEquals("mailto:test@example.com", (action as LinkAction.OpenBrowser).uri)
    }

    @Test
    fun `epubcfi link becomes internal jump`() {
        val action = handler.handle("epubcfi(/6/2!/4/2/2/1:0)", "")
        assertTrue(action is LinkAction.InternalJump)
    }

    @Test
    fun `anchor without resolver returns none`() {
        val action = handler.handle("#note-1", "")
        assertEquals(LinkAction.None, action)
    }

    @Test
    fun `anchor with resolver returns resolved action`() {
        val resolved = LinkAction.InternalJump(
            cfi = com.koodoreader.engine.cfi.parseOrNull("/6/2!/4/2/2/1:0")!!,
            sourceHref = "#note-1",
        )
        val anchorHandler = DefaultLinkHandler(anchorResolver = { resolved })
        val action = anchorHandler.handle("#note-1", "")
        assertEquals(resolved, action)
    }

    @Test
    fun `anchor resolver returning none falls back to none`() {
        val anchorHandler = DefaultLinkHandler(anchorResolver = { LinkAction.None })
        val action = anchorHandler.handle("#note-1", "")
        assertEquals(LinkAction.None, action)
    }

    @Test
    fun `unknown scheme returns none`() {
        val action = handler.handle("javascript:alert(1)", "")
        assertEquals(LinkAction.None, action)
    }

    @Test
    fun `empty href returns none`() {
        assertEquals(LinkAction.None, handler.handle("", ""))
    }
}
