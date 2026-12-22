package com.koodoreader.reader.pageengine

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.koodoreader.core.designsystem.ReaderSettings
import com.koodoreader.engine.layout.page.PageEngineStrategy
import com.koodoreader.engine.layout.page.Viewport
import com.koodoreader.reader.shell.ReaderBottomProgress
import com.koodoreader.reader.shell.ReaderTopBar
import com.koodoreader.reader.shell.t

/**
 * 模块⑥交付的统一阅读器界面。
 *
 * 组合 [PageEngineHost]（渲染层）、[ReaderTopBar]/[ReaderBottomProgress]
 *（chrome）、点击区域手势与 [ReaderController] 的状态管理。
 *
 * @param controller 由 [rememberReaderController] 创建；Activity 可通过同一个
 *   实例处理 WebView 的 `link-clicked` 等外部事件。
 * @param title 当前书籍标题，显示在顶部工具栏。
 * @param settings 当前阅读设置；[ReaderView] 只在首次进入时用它打开引擎，
 *   后续设置变更应重新创建 [controller] / [PageEngine]。
 * @param onBack 返回上一级。
 * @param onClose 关闭阅读器。
 * @param nativePage 原生策略下的页面绘制内容；WebView 策略忽略此参数。
 */
@Composable
fun ReaderView(
    controller: ReaderController,
    title: String,
    settings: ReaderSettings,
    onBack: () -> Unit,
    onClose: () -> Unit,
    nativePage: @Composable () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val chromeVisible by controller.isChromeVisible.collectAsStateWithLifecycle()
    val position by controller.position.collectAsStateWithLifecycle()
    val totalPages by controller.totalPages.collectAsStateWithLifecycle()
    val isLoading by controller.isLoading.collectAsStateWithLifecycle()

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val density = LocalDensity.current.density
        val widthPx = constraints.maxWidth
        val heightPx = constraints.maxHeight
        val viewport = remember(density, widthPx, heightPx) {
            Viewport(widthPx, heightPx, density)
        }

        LaunchedEffect(Unit) {
            controller.open(settings, viewport)
        }

        // 渲染层
        PageEngineHost(
            engine = controller.engine,
            nativePage = nativePage,
            modifier = Modifier.fillMaxSize(),
        )

        // 原生策略下的全屏点击区域：左 1/3 上一页、右 1/3 下一页、中间切换 chrome。
        // WebView 策略不覆盖，以免拦截 WebView 自身的选择/链接/滚动事件；
        // WebView 的翻页与链接由 Activity 通过 [controller] 另行处理。
        if (controller.engine.strategy == PageEngineStrategy.NATIVE_STATIC_LAYOUT) {
            TapZoneOverlay(
                onPrev = controller::prev,
                onNext = controller::next,
                onToggleChrome = controller::toggleChrome,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // 加载指示器
        AnimatedVisibility(
            visible = isLoading,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        }

        // 顶部工具栏
        ReaderTopBar(
            visible = chromeVisible,
            title = { Text(title, maxLines = 1) },
            onBack = onBack,
            onClose = onClose,
        )

        // 底部进度条
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.BottomStart,
        ) {
            ReaderBottomProgress(
                visible = chromeVisible,
                fraction = position.fraction,
                label = progressLabel(position.sectionIndex, totalPages),
                onClick = controller::toggleChrome,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun TapZoneOverlay(
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onToggleChrome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier) {
        val widthPx = constraints.maxWidth.toFloat()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        when {
                            offset.x < widthPx * 0.30f -> onPrev()
                            offset.x > widthPx * 0.70f -> onNext()
                            else -> onToggleChrome()
                        }
                    }
                },
        )
    }
}

@Composable
private fun progressLabel(sectionIndex: Int, totalPages: Int): String {
    val total = if (totalPages > 0) totalPages.toString() else "?"
    return "${sectionIndex + 1} / $total · ${t("Progress")}"
}
