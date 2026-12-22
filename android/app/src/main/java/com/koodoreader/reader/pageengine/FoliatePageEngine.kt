package com.koodoreader.reader.pageengine

import android.util.Log
import com.koodoreader.core.designsystem.ReaderSettings
import com.koodoreader.engine.layout.page.BookRef
import com.koodoreader.engine.layout.page.ChapterRef
import com.koodoreader.engine.layout.page.Page
import com.koodoreader.engine.layout.page.PageEngine
import com.koodoreader.engine.layout.page.PageEngineStrategy
import com.koodoreader.engine.layout.page.ReadingPosition
import com.koodoreader.engine.layout.page.RenderCommand
import com.koodoreader.engine.layout.page.Viewport
import com.koodoreader.reader.epubhost.FoliateHostBridge
import com.koodoreader.reader.epubhost.ReadestViewSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * 策略 A：基于 [FoliateHostBridge] 的 WebView 分页引擎实现。
 *
 * 将现有 foliate-js WebView 能力包装为 [PageEngine]：
 * - open/bootstrap/打开书籍；
 * - next/prev 调用 foliate 翻页；
 * - GotoCfi/GotoChapter 调用 [FoliateHostBridge.goTo]/[goToIndex]；
 * - 通过 [FoliateHostBridge.EventSink] 监听 `relocate` 事件更新 [position]。
 *
 * @param bridge 已构造的 foliate 桥接对象。
 * @param bookUrl 由 [com.koodoreader.reader.LocalAssetServer] 发布的书籍 URL。
 * @param format 书籍格式，如 "epub" / "mobi" / "azw3" / "docx" 等。
 * @param sectionHrefs spine 章节 href 列表，用于将 CFI 中的 sectionIndex 映射为
 *   [ReadingPosition.chapterHref]；为空时返回空 href（调用者可选择只用 CFI）。
 * @param snapshotFactory 将 [ReaderSettings] + [Viewport] 转换为 foliate 视图快照；
 *   由 app 层提供，因为 CSS 像素/主题转换属于 app 层。
 */
class FoliatePageEngine(
    val bridge: FoliateHostBridge,
    private val bookUrl: String,
    private val format: String,
    private val sectionHrefs: List<String> = emptyList(),
    private val snapshotFactory: (ReaderSettings, Viewport) -> ReadestViewSettings.Snapshot,
) : PageEngine {

    override val strategy: PageEngineStrategy = PageEngineStrategy.WEB_VIEW

    private val _position = MutableStateFlow(ReadingPosition("", 0, 0f, null))
    override val position: StateFlow<ReadingPosition> = _position.asStateFlow()

    private val _totalPages = MutableStateFlow(-1)
    override val totalPages: StateFlow<Int> = _totalPages.asStateFlow()

    private var opened = false

    init {
        bridge.setEventSink(object : FoliateHostBridge.EventSink {
            override fun onEvent(name: String, payload: JSONObject) {
                if (name == "relocate") {
                    onRelocate(payload)
                }
            }
        })
    }

    override suspend fun open(
        bookRef: BookRef,
        settings: ReaderSettings,
        viewport: Viewport,
        startCommand: RenderCommand?,
    ) {
        if (!opened) {
            bridge.bootstrap()
            bridge.open(bookUrl, format)
            opened = true
        }
        applySettings(settings, viewport)
        when (startCommand) {
            is RenderCommand.GotoCfi -> bridge.goTo(startCommand.cfi)
            is RenderCommand.GotoChapter -> bridge.goToIndex(startCommand.sectionIndex)
            is RenderCommand.GotoFraction -> bridge.goToIndex(startCommand.sectionIndex)
            null -> bridge.goToIndex(0)
        }
    }

    override suspend fun layout(
        chapter: ChapterRef,
        settings: ReaderSettings,
        viewport: Viewport,
    ): List<Page> {
        // WebView 分页由浏览器异步完成，Kotlin 侧无法同步拿到完整页列表。
        // 返回空列表以遵守 [PageEngine.layout] 契约；上层应通过 [position]/[totalPages] 观察。
        applySettings(settings, viewport)
        return emptyList()
    }

    override suspend fun scrollTo(page: Page) {
        // WebView 下 [Page] 由上层根据 relocate 事件构造；这里用 fraction 近似跳转。
        // 更精确的做法是通过 CFI 跳转；若 [page.startCfi] 非空则优先用它。
        val target = page.startCfi?.takeIf { it.isNotBlank() }
        if (target != null) {
            bridge.goTo(target)
        }
    }

    override suspend fun next(): Boolean {
        bridge.nextPage()
        return true
    }

    override suspend fun prev(): Boolean {
        bridge.prevPage()
        return true
    }

    override suspend fun execute(command: RenderCommand): Boolean = when (command) {
        is RenderCommand.GotoCfi -> {
            bridge.goTo(command.cfi)
            true
        }
        is RenderCommand.GotoChapter -> {
            bridge.goToIndex(command.sectionIndex)
            true
        }
        is RenderCommand.GotoFraction -> {
            bridge.goToIndex(command.sectionIndex)
            true
        }
    }

    override fun close() {
        bridge.close()
        opened = false
    }

    private fun applySettings(settings: ReaderSettings, viewport: Viewport) {
        val snapshot = snapshotFactory(settings, viewport)
        bridge.setViewSettings(snapshot)
    }

    private fun onRelocate(payload: JSONObject) {
        val cfi = payload.optString("cfi", "")
        val fraction = payload.optDouble("fraction", 0.0).toFloat()
        val locTotal = payload.optInt("locTotal", 0)
        val sectionIndex = spineIndexOf(cfi)
        val href = sectionHrefs.getOrNull(sectionIndex) ?: ""
        _position.value = ReadingPosition(
            chapterHref = href,
            sectionIndex = sectionIndex,
            fraction = fraction.coerceIn(0f, 1f),
            cfi = cfi.takeIf { it.isNotBlank() },
        )
        _totalPages.value = if (locTotal > 0) locTotal else -1
    }

    /**
     * 解析 EPUB CFI 中的 spine sectionIndex。
     *
     * foliate 约定：CFI 形如 `epubcfi(/6/2!/4/2/2/1:0)`，`!` 后的第一个偶数步
     * `/N` 对应 spine step，sectionIndex = N / 2 - 1。
     */
    private fun spineIndexOf(cfi: String): Int {
        val m = Regex("""!/([0-9]+)/""").find(cfi) ?: return 0
        val step = m.groupValues[1].toIntOrNull() ?: return 0
        if (step <= 0 || step % 2 != 0) return 0
        return (step / 2) - 1
    }
}
