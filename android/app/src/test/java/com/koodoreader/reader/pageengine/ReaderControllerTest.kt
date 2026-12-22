package com.koodoreader.reader.pageengine

import com.koodoreader.core.designsystem.ReaderSettings
import com.koodoreader.engine.cfi.Cfi
import com.koodoreader.engine.layout.page.BookRef
import com.koodoreader.engine.layout.page.ChapterRef
import com.koodoreader.engine.layout.page.Page
import com.koodoreader.engine.layout.page.PageEngine
import com.koodoreader.engine.layout.page.PageEngineStrategy
import com.koodoreader.engine.layout.page.ReadingPosition
import com.koodoreader.engine.layout.page.RenderCommand
import com.koodoreader.engine.layout.page.SimpleBookRef
import com.koodoreader.engine.layout.page.Viewport
import com.koodoreader.engine.link.LinkAction
import com.koodoreader.engine.link.LinkClickEvent
import com.koodoreader.engine.link.LinkHandler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ReaderControllerTest {

    private val bookRef = SimpleBookRef("book-1", chapterCount = 3)
    private val settings = ReaderSettings()
    private val viewport = Viewport(800, 1200, density = 2f)

    @Test
    fun `open restores saved cfi position when no start command given`() = runTest {
        val engine = FakePageEngine()
        val repo = InMemoryProgressRepository()
        repo.save(bookRef.identifier, ReadingPosition("ch-2", 1, 0.5f, "epubcfi(/6/2!/4/2/2/1:0)"))
        ReaderController(
            scope = this,
            engine = engine,
            progressRepository = repo,
            linkHandler = FakeLinkHandler(),
            bookId = bookRef.identifier,
            bookRef = bookRef,
        ).use { controller ->
            controller.open(settings, viewport)
            advanceUntilIdle()

            assertEquals(RenderCommand.GotoCfi("epubcfi(/6/2!/4/2/2/1:0)"), engine.openedCommand)
        }
    }

    @Test
    fun `open falls back to goto fraction when saved position has no cfi`() = runTest {
        val engine = FakePageEngine()
        val repo = InMemoryProgressRepository()
        repo.save(bookRef.identifier, ReadingPosition("ch-3", 2, 0.75f, null))
        ReaderController(
            scope = this,
            engine = engine,
            progressRepository = repo,
            linkHandler = FakeLinkHandler(),
            bookId = bookRef.identifier,
            bookRef = bookRef,
        ).use { controller ->
            controller.open(settings, viewport)
            advanceUntilIdle()

            assertEquals(RenderCommand.GotoFraction(2, 0.75f), engine.openedCommand)
        }
    }

    @Test
    fun `next and prev drive engine and update position`() = runTest {
        val engine = FakePageEngine()
        makeController(engine).use { controller ->
            controller.open(settings, viewport)
            advanceUntilIdle()

            controller.next()
            advanceUntilIdle()
            assertEquals(1, engine.nextCalls)
            assertEquals(1, controller.position.value.sectionIndex)

            controller.prev()
            advanceUntilIdle()
            assertEquals(1, engine.prevCalls)
            assertEquals(0, controller.position.value.sectionIndex)
        }
    }

    @Test
    fun `position changes are debounced and saved`() = runTest {
        val engine = FakePageEngine()
        val repo = InMemoryProgressRepository()
        ReaderController(
            scope = this,
            engine = engine,
            progressRepository = repo,
            linkHandler = FakeLinkHandler(),
            bookId = bookRef.identifier,
            bookRef = bookRef,
        ).use { controller ->
            controller.open(settings, viewport)
            advanceUntilIdle()
            assertNull(repo.load(bookRef.identifier))

            controller.next()
            advanceUntilIdle()

            assertEquals(
                ReadingPosition("book-1", 1, 0.1f, null),
                repo.load(bookRef.identifier),
            )
        }
    }

    @Test
    fun `internal link is executed and not returned to ui`() = runTest {
        val engine = FakePageEngine()
        val linkHandler = FakeLinkHandler { _ ->
            LinkAction.InternalJump(
                cfi = Cfi.Point(emptyList()),
                sourceHref = "#note-1",
            )
        }
        makeController(engine, linkHandler = linkHandler).use { controller ->
            val action = controller.handleLink("#note-1")
            assertNull(action)
            advanceUntilIdle()

            assertEquals(1, engine.executedCommands.size)
            assertTrue(engine.executedCommands.first() is RenderCommand.GotoCfi)
        }
    }

    @Test
    fun `external link action is returned to ui`() = runTest {
        val engine = FakePageEngine()
        val expected = LinkAction.OpenBrowser("https://example.com")
        val linkHandler = FakeLinkHandler { _ -> expected }
        makeController(engine, linkHandler = linkHandler).use { controller ->
            val action = controller.handleLink("https://example.com")
            assertEquals(expected, action)
        }
    }

    @Test
    fun `toggle chrome flips visibility`() = runTest {
        makeController(FakePageEngine()).use { controller ->
            assertEquals(false, controller.isChromeVisible.value)
            controller.toggleChrome()
            assertEquals(true, controller.isChromeVisible.value)
            controller.toggleChrome()
            assertEquals(false, controller.isChromeVisible.value)
        }
    }

    private fun TestScope.makeController(
        engine: FakePageEngine,
        linkHandler: LinkHandler = FakeLinkHandler(),
    ): ReaderController = ReaderController(
        scope = this,
        engine = engine,
        progressRepository = InMemoryProgressRepository(),
        linkHandler = linkHandler,
        bookId = bookRef.identifier,
        bookRef = bookRef,
    )
}

/** 可编程的 [LinkHandler] 测试替身。 */
private class FakeLinkHandler(
    private val block: (LinkClickEvent) -> LinkAction = { LinkAction.None },
) : LinkHandler {
    override fun handle(event: LinkClickEvent): LinkAction = block(event)
}

/** 极简 [PageEngine] 测试替身。 */
private class FakePageEngine : PageEngine {

    override val strategy: PageEngineStrategy = PageEngineStrategy.NATIVE_STATIC_LAYOUT

    private val _position = MutableStateFlow(ReadingPosition("book-1", 0, 0f, null))
    override val position: StateFlow<ReadingPosition> = _position.asStateFlow()

    private val _totalPages = MutableStateFlow(3)
    override val totalPages: StateFlow<Int> = _totalPages.asStateFlow()

    var openedCommand: RenderCommand? = null
    var nextCalls = 0
    var prevCalls = 0
    val executedCommands = mutableListOf<RenderCommand>()

    override suspend fun open(
        bookRef: BookRef,
        settings: ReaderSettings,
        viewport: Viewport,
        startCommand: RenderCommand?,
    ) {
        openedCommand = startCommand
        if (startCommand is RenderCommand.GotoChapter) {
            _position.value = _position.value.copy(sectionIndex = startCommand.sectionIndex)
        }
        if (startCommand is RenderCommand.GotoFraction) {
            _position.value = _position.value.copy(
                sectionIndex = startCommand.sectionIndex,
                fraction = startCommand.fraction,
            )
        }
        if (startCommand is RenderCommand.GotoCfi) {
            _position.value = _position.value.copy(sectionIndex = 1)
        }
    }

    override suspend fun layout(
        chapter: ChapterRef,
        settings: ReaderSettings,
        viewport: Viewport,
    ): List<Page> = emptyList()

    override suspend fun scrollTo(page: Page) = Unit

    override suspend fun next(): Boolean {
        nextCalls++
        _position.value = _position.value.copy(
            sectionIndex = (_position.value.sectionIndex + 1).coerceAtMost(2),
            fraction = 0.1f,
        )
        return true
    }

    override suspend fun prev(): Boolean {
        prevCalls++
        _position.value = _position.value.copy(
            sectionIndex = (_position.value.sectionIndex - 1).coerceAtLeast(0),
        )
        return true
    }

    override suspend fun execute(command: RenderCommand): Boolean {
        executedCommands.add(command)
        return true
    }

    override fun close() = Unit
}
