package com.koodoreader.reader.reader

import com.koodoreader.engine.layout.SpineItem
import com.koodoreader.engine.layout.TextBlock
import com.koodoreader.engine.layout.TextMeasurers
import com.koodoreader.engine.layout.reader.ChapterDescriptor
import com.koodoreader.engine.layout.reader.ChapterLoader
import com.koodoreader.engine.layout.reader.TextLocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Async layout + chapter cache (P0/P1 perf): [TextReaderViewModel.openAsync]
 * paginates off the caller thread, publishes on the flow, and caches laid-out
 * chapters so a chapter-boundary turn (or a prefetched neighbour) does not
 * re-parse + re-paginate.
 */
class TextReaderViewModelAsyncTest {

    private class CountingLoader(chapters: Int) : ChapterLoader {
        val loaded = mutableListOf<String>()
        private val descriptors = List(chapters) { index ->
            ChapterDescriptor("chapter-${index + 1}", "Chapter ${index + 1}", 1, 120)
        }

        override fun descriptors(): List<ChapterDescriptor> = descriptors

        override fun load(id: String, disableAuthorCss: Boolean): SpineItem {
            loaded += id
            val index = descriptors.indexOfFirst { it.id == id }
            require(index >= 0)
            return SpineItem(
                index = index,
                href = "$id.xhtml",
                blocks = listOf(TextBlock.of("hello chapter", elementIndex = 0)),
            )
        }

        override fun close() = Unit
    }

    @Test
    fun `openAsync publishes the layout and keeps the anchor`() = runBlocking {
        val loader = CountingLoader(3)
        val vm = TextReaderViewModel(
            loader, NoOpAnnotationStore, TextMeasurers.mono(),
            publishDispatcher = Dispatchers.Unconfined,
        )
        vm.openAsync(TextLocation("chapter-2", 5))
        vm.awaitSettled()
        assertEquals("chapter-2", vm.currentLocation.chapterId)
        assertEquals(5, vm.currentLocation.start)
        assertTrue(vm.readerViews.value != null)
        vm.close()
    }

    @Test
    fun `prefetched chapter turn hits the cache without re-loading`() = runBlocking {
        val loader = CountingLoader(3)
        val vm = TextReaderViewModel(
            loader, NoOpAnnotationStore, TextMeasurers.mono(),
            publishDispatcher = Dispatchers.Unconfined,
        )
        vm.open(TextLocation("chapter-1", 0))
        vm.awaitSettled()
        vm.prefetchNeighbors()
        vm.awaitSettled()

        val loadedBeforeTurn = loader.loaded.size
        val crossed = vm.goNext() // chapter-1 is a single-page chapter → boundary
        assertTrue(crossed, "a turn at the end of chapter-1 must cross into chapter-2")
        vm.awaitSettled()
        assertEquals("chapter-2", vm.currentLocation.chapterId)
        // The prefetch already laid out chapter-2; the turn itself must not
        // have re-loaded anything.
        assertEquals(loadedBeforeTurn, loader.loaded.size)
        vm.close()
    }

    @Test
    fun `revisiting a chapter uses the cache instead of re-paginating`() = runBlocking {
        val loader = CountingLoader(3)
        val vm = TextReaderViewModel(
            loader, NoOpAnnotationStore, TextMeasurers.mono(),
            publishDispatcher = Dispatchers.Unconfined,
        )
        vm.openAsync(TextLocation("chapter-1", 0)); vm.awaitSettled()
        vm.openAsync(TextLocation("chapter-2", 0)); vm.awaitSettled()
        vm.openAsync(TextLocation("chapter-3", 0)); vm.awaitSettled()
        val loadsBefore = loader.loaded.size
        vm.openAsync(TextLocation("chapter-1", 0)); vm.awaitSettled() // cache hit (LRU holds 3)
        assertEquals("chapter-1", vm.currentLocation.chapterId)
        assertEquals(loadsBefore, loader.loaded.size)
        vm.close()
    }
}
