package com.koodoreader.engine.layout.page

import com.koodoreader.core.designsystem.ReaderSettings
import kotlinx.coroutines.flow.StateFlow

/**
 * 分页引擎统一接口。
 *
 * 策略 A（WebView）与策略 B（原生自绘）共享同一套导航命令与位置观察流，
 * 上层 ReaderView 无需关心底层实现。
 */
interface PageEngine : AutoCloseable {

    /** 当前引擎策略。 */
    val strategy: PageEngineStrategy

    /**
     * 打开书籍并定位到可选命令。
     *
     * @param bookRef 轻量书籍引用。
     * @param settings 阅读设置（字体/边距/对齐等）。
     * @param viewport 当前视口物理像素尺寸。
     * @param startCommand 初始定位命令；null 时从第一章开始。
     */
    suspend fun open(
        bookRef: BookRef,
        settings: ReaderSettings,
        viewport: Viewport,
        startCommand: RenderCommand? = null,
    )

    /**
     * 对策略 B 返回 [chapter] 的分页结果；策略 A 返回空列表。
     *
     * 设计理由：WebView 的分页由浏览器异步完成，Kotlin 侧无法同步拿到
     * 完整页列表；native 策略则可以在打开章节前一次性分页，便于上层
     * 做页码显示与预加载。
     */
    suspend fun layout(
        chapter: ChapterRef,
        settings: ReaderSettings,
        viewport: Viewport,
    ): List<Page>

    /** 滚动/跳转到 [page] 指定的页。 */
    suspend fun scrollTo(page: Page)

    /** 下一页/下一章；返回是否成功移动。 */
    suspend fun next(): Boolean

    /** 上一页/上一章；返回是否成功移动。 */
    suspend fun prev(): Boolean

    /** 执行任意导航命令。 */
    suspend fun execute(command: RenderCommand): Boolean

    /** 当前阅读位置流。 */
    val position: StateFlow<ReadingPosition>

    /**
     * 总页数流。
     *
     * 策略 B 在 layout 后可给出准确值；策略 A 在 WebView 首次 `relocate`
     * 事件前可能为 `-1`（未知）。
     */
    val totalPages: StateFlow<Int>
}
