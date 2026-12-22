package com.koodoreader.reader.pageengine

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.koodoreader.engine.layout.page.PageEngine
import com.koodoreader.engine.layout.page.PageEngineStrategy

/**
 * 策略无关的分页引擎容器。
 *
 * - 策略 A（WebView）：内部嵌入 [FoliatePageEngine] 的 WebView，手势/翻页由
 *   上层 [ReaderView] 通过 [PageEngine.next]/[PageEngine.prev] 驱动。
 * - 策略 B（原生）：调用 [nativePage] lambda，由上层提供 Canvas 绘制内容
 *   （模块⑥ ReaderView 将使用现有 [com.koodoreader.reader.reader.TextPageView]）。
 *
 * 本组件是模块③交付的“分页引擎 UI 入口”；完整 ReaderView（页眉/页脚/手势等）
 * 在模块⑥实现。
 */
@Composable
fun PageEngineHost(
    engine: PageEngine,
    modifier: Modifier = Modifier,
    nativePage: @Composable () -> Unit,
) {
    Box(modifier = modifier.fillMaxSize()) {
        when (engine.strategy) {
            PageEngineStrategy.WEB_VIEW -> {
                val bridge = (engine as FoliatePageEngine).bridge
                AndroidView(
                    factory = { bridge.view },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            PageEngineStrategy.NATIVE_STATIC_LAYOUT -> {
                nativePage()
            }
        }
    }
}
