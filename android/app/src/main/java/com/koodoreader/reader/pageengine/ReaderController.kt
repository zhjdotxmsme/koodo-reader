package com.koodoreader.reader.pageengine

import com.koodoreader.core.designsystem.ReaderSettings
import com.koodoreader.engine.cfi.toCfiString
import com.koodoreader.engine.layout.page.BookRef
import com.koodoreader.engine.layout.page.PageEngine
import com.koodoreader.engine.layout.page.ReadingPosition
import com.koodoreader.engine.layout.page.RenderCommand
import com.koodoreader.engine.layout.page.Viewport
import com.koodoreader.engine.link.LinkAction
import com.koodoreader.engine.link.LinkClickEvent
import com.koodoreader.engine.link.LinkHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

/**
 * 模块⑥ ReaderView 的状态控制器。
 *
 * 负责把 [PageEngine] 的位置流、翻页命令、链接处理与 [ProgressRepository]
 * 的自动保存串起来；UI 层只负责观察状态与把手势/链接事件交给控制器。
 *
 * 为什么不用 ViewModel：
 * - 控制器不依赖 Android 生命周期，测试时只需一个 [CoroutineScope]；
 * - Compose 调用方可通过 [rememberReaderController] 得到与组合同生命周期的实例，
 *   Activity 也可以复用同一个实例来处理 WebView 的 `link-clicked` 事件。
 */
class ReaderController(
    private val scope: CoroutineScope,
    val engine: PageEngine,
    private val progressRepository: ProgressRepository,
    private val linkHandler: LinkHandler,
    private val bookId: String,
    private val bookRef: BookRef,
) : AutoCloseable {

    private val _isChromeVisible = MutableStateFlow(false)
    val isChromeVisible: StateFlow<Boolean> = _isChromeVisible.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    /** 当前阅读位置，直接透传自 [PageEngine.position]。 */
    val position: StateFlow<ReadingPosition> = engine.position

    /** 总页数；WebView 策略在首次 `relocate` 前可能为 -1。 */
    val totalPages: StateFlow<Int> = engine.totalPages

    private var saveJob: Job? = null
    private var positionJob: Job? = null
    private var isOpen = false

    /**
     * 打开书籍。
     *
     * 如果调用方没有指定 [startCommand]，控制器会先从 [ProgressRepository]
     * 读取上次保存的位置并恢复。
     */
    fun open(
        settings: ReaderSettings,
        viewport: Viewport,
        startCommand: RenderCommand? = null,
    ) {
        if (isOpen) return
        isOpen = true
        scope.launch {
            _isLoading.value = true
            try {
                val command = startCommand ?: progressRepository.load(bookId)?.toCommand()
                engine.open(bookRef, settings, viewport, command)
                observePosition()
            } finally {
                _isLoading.value = false
            }
        }
    }

    /** 下一页/下一章。 */
    fun next() {
        scope.launch { engine.next() }
    }

    /** 上一页/上一章。 */
    fun prev() {
        scope.launch { engine.prev() }
    }

    /** 执行任意定位命令。 */
    fun execute(command: RenderCommand) {
        scope.launch { engine.execute(command) }
    }

    /** 切换顶部/底部 chrome 的显隐。 */
    fun toggleChrome() {
        _isChromeVisible.value = !_isChromeVisible.value
    }

    /** 隐藏 chrome。 */
    fun hideChrome() {
        _isChromeVisible.value = false
    }

    /**
     * 处理链接点击。
     *
     * @return 需要 UI 层处理的动作（打开浏览器、显示脚注等）；内部跳转已在
     *   方法内派发给 [PageEngine]，返回 null。
     */
    fun handleLink(href: String, footnote: String = ""): LinkAction? {
        val action = linkHandler.handle(LinkClickEvent(href, footnote))
        return when (action) {
            is LinkAction.InternalJump -> {
                scope.launch {
                    val cfiString = action.cfi.toCfiString()
                    engine.execute(RenderCommand.GotoCfi(cfiString))
                }
                null
            }
            else -> action
        }
    }

    /** 释放资源：关闭引擎、取消位置观察与未完成的保存。 */
    override fun close() {
        positionJob?.cancel()
        saveJob?.cancel()
        engine.close()
    }

    private fun observePosition() {
        positionJob = engine.position
            .drop(1) // 跳过引擎初始值
            .onEach { pos ->
                // 防抖保存：用户连续翻页时只保存最后一次位置。
                saveJob?.cancel()
                saveJob = scope.launch {
                    delay(PROGRESS_SAVE_DEBOUNCE_MS)
                    progressRepository.save(bookId, pos)
                }
            }
            .launchIn(scope)
    }

    private fun ReadingPosition.toCommand(): RenderCommand =
        cfi?.takeIf { it.isNotBlank() }
            ?.let { RenderCommand.GotoCfi(it) }
            ?: RenderCommand.GotoFraction(sectionIndex, fraction)

    companion object {
        private const val PROGRESS_SAVE_DEBOUNCE_MS = 500L
    }
}
