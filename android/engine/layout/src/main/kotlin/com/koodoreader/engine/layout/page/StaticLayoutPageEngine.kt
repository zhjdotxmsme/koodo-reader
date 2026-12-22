package com.koodoreader.engine.layout.page

import com.koodoreader.core.designsystem.ReaderSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 策略 B 的 `android.text.StaticLayout` / `AnnotatedString` 预留实现占位。
 *
 * 本类实现 [PageEngine] 接口但 **不真正分页**：
 * - [layout] 抛出 [NotImplementedError]，提示调用者这是一个预留策略；
 * - 其余导航方法同样占位，避免上层在策略未就绪时意外使用。
 *
 * 设计意图：模块③要求“预留策略 B 原生 `StaticLayout` 实现接口，不编造 API”。
 * 当后续决定使用 `android.text.StaticLayout` 或 `androidx.compose.ui.text.AnnotatedString`
 * 自绘时，可替换此占位类，而 [PageEngine] 接口与上层 [PageEngineHost] 保持不变。
 */
class StaticLayoutPageEngine : PageEngine {

    override val strategy: PageEngineStrategy = PageEngineStrategy.NATIVE_STATIC_LAYOUT

    private val _position = MutableStateFlow(ReadingPosition("", 0, 0f, null))
    override val position: StateFlow<ReadingPosition> = _position.asStateFlow()

    private val _totalPages = MutableStateFlow(-1)
    override val totalPages: StateFlow<Int> = _totalPages.asStateFlow()

    override suspend fun open(
        bookRef: BookRef,
        settings: ReaderSettings,
        viewport: Viewport,
        startCommand: RenderCommand?,
    ) = throw NotImplementedError(
        "StaticLayoutPageEngine is a placeholder; replace with a real StaticLayout/AnnotatedString implementation"
    )

    override suspend fun layout(
        chapter: ChapterRef,
        settings: ReaderSettings,
        viewport: Viewport,
    ): List<Page> = throw NotImplementedError(
        "StaticLayoutPageEngine.layout() is a placeholder; use NativePageEngine for the current native layout engine"
    )

    override suspend fun scrollTo(page: Page) = Unit
    override suspend fun next(): Boolean = false
    override suspend fun prev(): Boolean = false
    override suspend fun execute(command: RenderCommand): Boolean = false
    override fun close() = Unit
}
