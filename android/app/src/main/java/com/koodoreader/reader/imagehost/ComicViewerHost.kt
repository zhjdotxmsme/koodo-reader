package com.koodoreader.reader.imagehost

/*
 * ============================================================================
 * Compose 宿主（单图/双页 + 缩放平移）—— 自 engine/image 的移植模板落位（P5-CBZ-5）
 * ============================================================================
 * 原 `engine/image/.../host/ComicViewerHost.kt`（纯 JVM 模块不参与编译的模板）
 * 按 docs/patches/p5-image.patch §3 的步骤 1 移入 :app，包名调整为
 * com.koodoreader.reader.imagehost。:app 已有 compose 依赖（activity-compose /
 * material3 / foundation），由 :app:compileDebugKotlin 门禁编译验证。
 *
 * 逻辑边界依旧很薄：所有决策（翻页落点/窗口/缩放夹取）都在
 * engine:image 的纯 Kotlin 侧，宿主只负责「快照 → UI + 手势回灌」。
 * 入口：ComicViewerActivity（VIEW/SEND intent 的 CBZ/CBT/CB7 原生路由）。
 */

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.ui.unit.IntOffset
import com.koodoreader.core.designsystem.PageTransition
import com.koodoreader.reader.shell.ReaderGestureMetrics
import com.koodoreader.reader.shell.ReaderSettingsStore
import com.koodoreader.reader.shell.ReaderFeaturePrefs
import com.koodoreader.reader.shell.ShellAppearancePrefs
import com.koodoreader.reader.shell.darkThemeOf
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import com.koodoreader.reader.shell.ReaderGestureRuntime
import com.koodoreader.reader.shell.ReaderPageGesture
import com.koodoreader.reader.shell.ReaderPageGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import com.koodoreader.engine.image.ComicPage
import com.koodoreader.engine.image.ComicViewerModel
import com.koodoreader.engine.image.ViewerSnapshot
import com.koodoreader.engine.image.ContentSize
import com.koodoreader.engine.image.Viewport
import com.koodoreader.engine.image.ZoomPan
import com.koodoreader.engine.image.ZoomPanState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 宿主解码回调：`ComicPage.bytes`（已驻留）→ 屏幕位图。 */
fun interface ComicPageDecoder {
    /**
     * @param targetWidth 目标宽度（px）：单页视口宽度或双页时的半宽；
     *        实现应用 `BitmapFactory.Options.inSampleSize` 按需降采样，
     *        避免 4K 彩页直接占满堆。
     */
    suspend fun decode(page: ComicPage, targetWidth: Int): ImageBitmap?
}

/**
 * 阅读器宿主：手势 + 版面 + 预取。
 *
 * @param onUiToggle 点中间区域（或双击后的单击）时宿主自行切换工具栏/进度条
 * @param onExitRequested 末页再往后翻时请求退出（不要在这里直接 finish）
 */
@Composable
fun ComicViewerHost(
    model: ComicViewerModel,
    decoder: ComicPageDecoder,
    ioScope: CoroutineScope,
    modifier: Modifier = Modifier,
    onUiToggle: () -> Unit = {},
    onExitRequested: () -> Unit = {},
    onSnapshot: (ViewerSnapshot) -> Unit = {},
    initialIndex: Int = 0,
) {
    var snapshot by remember { mutableStateOf(model.open(initialIndex)) }
    LaunchedEffect(snapshot) { onSnapshot(snapshot) }
    var zoom by remember { mutableStateOf(ZoomPanState.FIT) }
    var viewport by remember { mutableStateOf(Viewport(0f, 0f)) }

    // 每屏的内容尺寸：单页用自身尺寸，双页用「两张并排」的合成尺寸
    val contentSize: ContentSize = remember(snapshot.spread) {
        val widths = snapshot.pages.filterNotNull()
        when {
            widths.isEmpty() -> ContentSize(1f, 1f)
            widths.size == 1 -> ContentSize(widths[0].width.toFloat(), widths[0].height.toFloat())
            else -> ContentSize(
                widths.sumOf { it.width }.toFloat(),
                widths.maxOf { it.height }.toFloat(),
            )
        }
    }

    // 翻页时重置缩放（桌面行为：新页回到适屏，不复用上一页的放大位置）
    LaunchedEffect(snapshot.spread.start) { zoom = ZoomPanState.FIT }

    // 预取：窗口由引擎决定（当前页 + 后 3 页），宿主只管丢到 IO 线程（不阻塞 UI）
    LaunchedEffect(snapshot.spread.start) {
        ioScope.launch { model.prefetch() }
    }

    fun turn(forward: Boolean) {
        if (forward) {
            model.next()?.let { snapshot = it } ?: onExitRequested()
        } else {
            model.previous()?.let { snapshot = it }
        }
    }

    // The reader's page-turn setting (same value the text tracks use).
    val context = androidx.compose.ui.platform.LocalContext.current
    val settingsStore = remember(context) { ReaderSettingsStore(context) }
    var pageTransition by remember { mutableStateOf(PageTransition.SLIDE) }
    LaunchedEffect(settingsStore) { pageTransition = settingsStore.load().pageTransition }
    val swipeMinPx = with(androidx.compose.ui.platform.LocalDensity.current) {
        ReaderGestureMetrics.swipeMinPx(density)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { viewport = Viewport(it.width.toFloat(), it.height.toFloat()) }
            .pointerInput(snapshot.spread.start, viewport) {
                var swipeDx = 0f
                detectTransformGestures { _, pan, gestureZoom, _ ->
                    when {
                        gestureZoom != 1f -> {
                            zoom = ZoomPan.pinch(zoom, gestureZoom, viewport.centerX, viewport.centerY, viewport, contentSize)
                            swipeDx = 0f
                        }
                        zoom.isZoomed -> zoom = ZoomPan.pan(zoom, pan.x, pan.y, viewport, contentSize)
                        // At fit zoom a horizontal drag turns the page (the
                        // same swipe the text tracks use); the transform
                        // detector already owns the gesture, so the turn is
                        // decided from the accumulated pan.
                        else -> {
                            swipeDx += pan.x
                            if (kotlin.math.abs(swipeDx) >= swipeMinPx) {
                                turn(forward = swipeDx < 0)
                                swipeDx = 0f
                            }
                        }
                    }
                }
            }
            .pointerInput(snapshot.spread.start, zoom.isZoomed, viewport) {
                detectTapGestures(
                    onDoubleTap = { at ->
                        zoom = ZoomPan.doubleTap(zoom, at.x, at.y, viewport, contentSize)
                    },
                    onTap = { at ->
                        // 放大状态下单击先复位，不翻页（避免误触翻页丢位置）
                        if (zoom.isZoomed) {
                            zoom = ZoomPanState.FIT
                        } else {
                            when (
                                ReaderPageGestures.onTapAt(
                                    x = at.x,
                                    y = at.y,
                                    widthPx = viewport.width,
                                    heightPx = viewport.height,
                                    config = ReaderGestureRuntime.config,
                                )
                            ) {
                                ReaderPageGesture.PREV_PAGE ->
                                    model.previous()?.let { snapshot = it }
                                ReaderPageGesture.NEXT_PAGE ->
                                    model.next()?.let { snapshot = it } ?: onExitRequested()
                                ReaderPageGesture.TOGGLE_CHROME -> onUiToggle()
                                ReaderPageGesture.SELECT -> Unit
                            }
                        }
                    },
                )
            },
    ) {
        // 翻页动画与文本轨道一致：滑动进出（NONE 时无动画）。
        // AnimatedContent 让退场页保持自己的 PagePane（其位图按页缓存），
        // 因此动画期间看到的是真正的上一页，而不是新页重复绘制。
        AnimatedContent(
            targetState = snapshot,
            transitionSpec = {
                if (pageTransition == PageTransition.NONE) {
                    EnterTransition.None togetherWith ExitTransition.None
                } else {
                    val forward = targetState.spread.start >= initialState.spread.start
                    val spec = tween<IntOffset>(PageTransition.SLIDE.durationMs)
                    slideInHorizontally(spec) { width -> if (forward) width else -width } togetherWith
                        slideOutHorizontally(spec) { width -> if (forward) -width else width }
                }
            },
            label = "comicPage",
        ) { shown ->
            if (shown.spread.isDouble) {
                // 双页：visualOrder 已按阅读方向排好（RTL 时左右互换）
                Row(modifier = Modifier.fillMaxSize()) {
                    for (index in shown.spread.visualOrder) {
                        PagePane(
                            page = shown.pages.getOrNull(shown.spread.pages.indexOf(index)),
                            decoder = decoder,
                            zoom = zoom,
                            viewport = Viewport(viewport.width / 2f, viewport.height),
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                    }
                }
            } else {
                PagePane(
                    page = shown.pages.firstOrNull(),
                    decoder = decoder,
                    zoom = zoom,
                    viewport = viewport,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    DisposableEffect(model) {
        onDispose { model.close() }
    }
}

/** 单页/半页绘制：占位（尺寸已知时按比例留白，防翻页跳动）+ 位图 + 缩放层。 */
@Composable
private fun PagePane(
    page: ComicPage?,
    decoder: ComicPageDecoder,
    zoom: ZoomPanState,
    viewport: Viewport,
    modifier: Modifier = Modifier,
) {
    val targetWidth = viewport.width.toInt().coerceAtLeast(1)
    val bitmap by produceState<ImageBitmap?>(initialValue = null, page?.index, targetWidth) {
        value = page?.let { decoder.decode(it, targetWidth) }
    }
    // Same rule as the PDF track: dim image pages in dark mode (setting-backed).
    val context = androidx.compose.ui.platform.LocalContext.current
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    val dimPage = remember(systemDark) {
        ReaderFeaturePrefs(context).load().dimPagesInDark &&
            ShellAppearancePrefs.readAppThemeModeSync(context).darkThemeOf(systemDark)
    }

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        val image = bitmap
        if (image == null) {
            // 未驻留/解码中：用引擎给的固有尺寸占位（ImageHeader 已解析，无需解码像素），
            // 这样翻页时布局不跳动；page == null 表示该页读取失败，留纯黑底。
            val ratio = page?.aspectRatio?.takeIf { it > 0f } ?: (2f / 3f)
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.98f)
                    .aspectRatio(ratio)
                    .background(if (page == null) Color.Black else Color(0xFF1A1A1A)),
            )
        } else {
            Image(
                bitmap = image,
                contentDescription = page?.entryName,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val k = ZoomPan.displayScale(
                            viewport,
                            ContentSize(image.width.toFloat(), image.height.toFloat()),
                            zoom.scale,
                        )
                        scaleX = k
                        scaleY = k
                        translationX = zoom.offsetX
                        translationY = zoom.offsetY
                        transformOrigin = TransformOrigin.Center
                    },
            )
            if (dimPage) {
                // A comic page cannot take the reader theme; a veil keeps a
                // white page from glaring in a dark app. Covers the letterbox
                // too, which is already black.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.22f)),
                )
            }
        }
    }
}

