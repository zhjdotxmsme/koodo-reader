package com.koodoreader.engine.layout.page

import com.koodoreader.core.designsystem.ReaderSettings
import com.koodoreader.engine.layout.CfiAddressing
import com.koodoreader.engine.layout.LayoutEngine
import com.koodoreader.engine.layout.LayoutLine
import com.koodoreader.engine.layout.LayoutPosition
import com.koodoreader.engine.layout.LayoutResult
import com.koodoreader.engine.layout.PaginatorOptions
import com.koodoreader.engine.layout.TextMeasurer
import com.koodoreader.engine.layout.reader.ChapterLoader
import com.koodoreader.engine.layout.reader.NativeTextSession
import com.koodoreader.engine.layout.reader.TextLocation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 策略 B 原生分页引擎实现。
 *
 * 基于现有 [com.koodoreader.engine.layout.LayoutEngine] + [NativeTextSession]
 * 自绘分页；将排版结果映射为统一的 [Page] / [ReadingPosition]。
 *
 * @param loader 章节加载器（由格式层提供）。
 * @param measurer 文字测量器（设备侧注入 Paint/Canvas 实现，测试侧注入确定性实现）。
 * @param optionsFactory 将 [ReaderSettings] + [Viewport] 转换为引擎输入 [PaginatorOptions]；
 *   之所以用工厂而非直接依赖 `ReaderTypography`，是因为排版像素转换属于 app 层，
 *   engine:layout 保持纯 JVM。
 */
class NativePageEngine(
    private val loader: ChapterLoader,
    private val measurer: TextMeasurer,
    private val optionsFactory: (ReaderSettings, Viewport) -> PaginatorOptions,
) : PageEngine {

    override val strategy: PageEngineStrategy = PageEngineStrategy.NATIVE_STATIC_LAYOUT

    private val _position = MutableStateFlow(ReadingPosition("", 0, 0f, null))
    override val position: StateFlow<ReadingPosition> = _position.asStateFlow()

    private val _totalPages = MutableStateFlow(-1)
    override val totalPages: StateFlow<Int> = _totalPages.asStateFlow()

    private var session: NativeTextSession? = null
    private var currentPages: List<Page> = emptyList()
    private var currentLayout: LayoutResult? = null
    private var currentSettings: ReaderSettings? = null
    private var currentViewport: Viewport? = null

    override suspend fun open(
        bookRef: BookRef,
        settings: ReaderSettings,
        viewport: Viewport,
        startCommand: RenderCommand?,
    ) {
        currentSettings = settings
        currentViewport = viewport
        val descriptor = startChapter(bookRef, startCommand)
        val pages = layout(descriptor, settings, viewport)
        if (pages.isNotEmpty()) {
            val startPage = when (startCommand) {
                is RenderCommand.GotoChapter -> pages.getOrNull(pageIndexForOffset(pages, startCommand.offset))
                is RenderCommand.GotoFraction -> pageAtFraction(pages, startCommand.fraction)
                else -> pages.firstOrNull()
            } ?: pages.first()
            scrollTo(startPage)
        }
    }

    override suspend fun layout(
        chapter: ChapterRef,
        settings: ReaderSettings,
        viewport: Viewport,
    ): List<Page> {
        currentSettings = settings
        currentViewport = viewport
        val options = optionsFactory(settings, viewport)
        val localSession = NativeTextSession(loader, measurer, options, settings.disableAuthorCss)
        localSession.openAt(TextLocation(chapter.id, 0), viewport.widthPx.toFloat(), viewport.heightPx.toFloat())
        this.session = localSession
        val layout = localSession.current.layout
        currentLayout = layout
        val pages = layout.pages.mapIndexed { index, page ->
            Page(
                index = index,
                chapterHref = chapter.href,
                sectionIndex = chapter.sectionIndex,
                startCfi = pageStartCfi(layout, page.lines.firstOrNull()),
                fraction = pageFraction(layout, index),
            )
        }
        currentPages = pages
        _totalPages.value = pages.size
        emitPosition(localSession.current.location, pages)
        return pages
    }

    override suspend fun scrollTo(page: Page) {
        val s = session ?: return
        val location = TextLocation(s.current.chapterId, charOffsetAt(page.index))
        s.seek(location)
        emitPosition(s.current.location, currentPages)
    }

    override suspend fun next(): Boolean {
        val s = session ?: return false
        val frame = s.next()
        emitPosition(frame.location, currentPages)
        return true
    }

    override suspend fun prev(): Boolean {
        val s = session ?: return false
        val frame = s.previous()
        emitPosition(frame.location, currentPages)
        return true
    }

    override suspend fun execute(command: RenderCommand): Boolean {
        return when (command) {
            is RenderCommand.GotoCfi -> {
                // Native engine CFI 解析：先尝试定位到已有 layout 的章节内位置；
                // 跨章节 CFI 需要重新 layout 对应章节（此处占位：返回 false，
                // 由上层 ReaderView 解析为 GotoChapter 后重试）。
                val layout = currentLayout ?: return false
                val pos = CfiAddressing.fromCfi(command.cfi, layout) ?: return false
                val s = session ?: return false
                s.seek(TextLocation(s.current.chapterId, charOffsetForPosition(layout, pos)))
                emitPosition(s.current.location, currentPages)
                true
            }
            is RenderCommand.GotoChapter -> {
                val descriptors = loader.descriptors()
                val descriptor = descriptors.getOrNull(command.sectionIndex) ?: return false
                val pages = layout(
                    ChapterRef(
                        id = descriptor.id,
                        href = descriptor.id,
                        title = descriptor.title,
                        sectionIndex = command.sectionIndex,
                    ),
                    currentSettings ?: return false,
                    currentViewport ?: return false,
                )
                val page = pages.getOrNull(pageIndexForOffset(pages, command.offset)) ?: pages.firstOrNull()
                page?.let { scrollTo(it) }
                page != null
            }
            is RenderCommand.GotoFraction -> {
                val descriptors = loader.descriptors()
                val descriptor = descriptors.getOrNull(command.sectionIndex) ?: return false
                val pages = layout(
                    ChapterRef(
                        id = descriptor.id,
                        href = descriptor.id,
                        title = descriptor.title,
                        sectionIndex = command.sectionIndex,
                    ),
                    currentSettings ?: return false,
                    currentViewport ?: return false,
                )
                val page = pageAtFraction(pages, command.fraction)
                scrollTo(page)
                true
            }
        }
    }

    override fun close() {
        session = null
        currentPages = emptyList()
        currentLayout = null
        loader.close()
    }

    @Suppress("UNUSED_PARAMETER")
    private fun startChapter(bookRef: BookRef, command: RenderCommand?): ChapterRef {
        val descriptors = loader.descriptors()
        val index = when (command) {
            is RenderCommand.GotoChapter -> command.sectionIndex.coerceIn(0, descriptors.size - 1)
            is RenderCommand.GotoFraction -> command.sectionIndex.coerceIn(0, descriptors.size - 1)
            else -> 0
        }
        val d = descriptors.getOrNull(index) ?: descriptors.firstOrNull()
            ?: return ChapterRef("", "", "", 0)
        return ChapterRef(id = d.id, href = d.id, title = d.title, sectionIndex = index)
    }

    private fun pageIndexForOffset(pages: List<Page>, offset: Int): Int {
        if (pages.isEmpty()) return 0
        val idx = offset.coerceAtLeast(0)
        return idx.coerceAtMost(pages.lastIndex)
    }

    private fun pageAtFraction(pages: List<Page>, fraction: Float): Page {
        if (pages.isEmpty()) error("pageAtFraction called with no pages")
        val target = fraction.coerceIn(0f, 1f)
        return pages.minByOrNull { kotlin.math.abs(it.fraction - target) } ?: pages.first()
    }

    private fun charOffsetAt(pageIndex: Int): Int {
        val layout = currentLayout ?: return 0
        val page = layout.pages.getOrNull(pageIndex) ?: return 0
        val line = page.lines.firstOrNull() ?: return 0
        return layout.blocks[line.blockIndex].globalStart + line.start
    }

    private fun charOffsetForPosition(layout: LayoutResult, position: LayoutPosition): Int {
        val block = layout.blocks.firstOrNull {
            it.spineIndex == position.spineIndex && it.elementIndex == position.elementIndex
        } ?: layout.blocks.firstOrNull { it.spineIndex == position.spineIndex }
            ?: return 0
        return block.globalStart + position.charOffset.coerceAtLeast(0)
    }

    private fun pageFraction(layout: LayoutResult, pageIndex: Int): Float {
        if (layout.totalChars <= 0) return 0f
        val page = layout.pages.getOrNull(pageIndex) ?: return 0f
        val firstLine = page.lines.firstOrNull() ?: return 0f
        val offset = layout.blocks[firstLine.blockIndex].globalStart + firstLine.start
        return (offset.toFloat() / layout.totalChars).coerceIn(0f, 1f)
    }

    private fun pageStartCfi(layout: LayoutResult, line: LayoutLine?): String? {
        line ?: return null
        val block = layout.blocks[line.blockIndex]
        return CfiAddressing.toCfi(
            LayoutPosition(block.spineIndex, block.elementIndex, line.start),
        )
    }

    private fun emitPosition(location: TextLocation, pages: List<Page>) {
        val layout = currentLayout ?: return
        val total = layout.totalChars.coerceAtLeast(1)
        val fraction = (location.start.coerceIn(0, total).toFloat() / total).coerceIn(0f, 1f)
        val page = pages.firstOrNull { it.index >= pageIndexAt(location.start) } ?: pages.lastOrNull()
        _position.value = ReadingPosition(
            chapterHref = location.chapterId,
            sectionIndex = page?.sectionIndex ?: 0,
            fraction = fraction,
            cfi = pageStartCfi(layout, currentLineFor(location.start)),
        )
    }

    private fun pageIndexAt(charOffset: Int): Int {
        val layout = currentLayout ?: return 0
        for ((idx, page) in layout.pages.withIndex()) {
            val last = page.lines.lastOrNull() ?: continue
            val pageEnd = layout.blocks[last.blockIndex].globalStart + last.end
            if (charOffset < pageEnd) return idx
        }
        return layout.pages.lastIndex.coerceAtLeast(0)
    }

    private fun currentLineFor(charOffset: Int): LayoutLine? {
        val layout = currentLayout ?: return null
        for (page in layout.pages) {
            for (line in page.lines) {
                val block = layout.blocks[line.blockIndex]
                val start = block.globalStart + line.start
                val end = block.globalStart + line.end
                if (charOffset in start until end) return line
            }
        }
        return null
    }
}
