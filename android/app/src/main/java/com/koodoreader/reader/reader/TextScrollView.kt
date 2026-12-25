package com.koodoreader.reader.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.koodoreader.engine.layout.LayoutLine
import com.koodoreader.engine.layout.SelectionGeometry
import com.koodoreader.engine.layout.reader.ReaderView
import com.koodoreader.reader.shell.ReedenSelectionHandle
import com.koodoreader.reader.shell.ReaderGestureMetrics
import com.koodoreader.reader.shell.ReaderGestureRuntime
import com.koodoreader.reader.shell.ReaderPageGesture
import com.koodoreader.reader.shell.ReaderPageGestures
import com.koodoreader.reader.shell.SelectionLookupPolicy

/**
 * Continuous scroll over the same [ReaderView.layout] lines as [TextPageView].
 *
 * With [control] supplied, supports self-drawn cross-line word selection,
 * round handles, double-tap lookup and page-turn/chrome gestures that never
 * fight vertical list scrolling.
 */
@Composable
fun TextScrollView(
    view: ReaderView,
    modifier: Modifier = Modifier,
    textColor: Color = MaterialTheme.colorScheme.onBackground,
    backgroundColor: Color = MaterialTheme.colorScheme.background,
    highlightBlockColors: Map<Int, Long> = emptyMap(),
    sidemarkColors: Map<Int, Long> = emptyMap(),
    pageImages: Map<String, Bitmap?> = emptyMap(),
    onLongPressLine: ((LayoutLine, Offset) -> Unit)? = null,
    onScrollTopPx: (Float) -> Unit = {},
    typeface: android.graphics.Typeface? = null,
    fallback: com.koodoreader.reader.shell.FontFallbackResolver? = null,
    control: TextReaderScreenControl? = null,
    doubleTapLookupEnabled: () -> Boolean = { true },
    rootBoxOriginInRoot: Offset = Offset.Zero,
    onToggleChrome: () -> Unit = {},
    onPageTurn: (forward: Boolean) -> Unit = {},
    isDarkPage: Boolean = false,
    eink: Boolean = false,
) {
    val lines = view.layout.lines
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val listState = rememberLazyListState()
    LaunchedEffect(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset) {
        val index = listState.firstVisibleItemIndex.coerceAtMost(lines.lastIndex)
        val top = lines.getOrNull(index)?.y?.minus(listState.firstVisibleItemScrollOffset) ?: 0f
        onScrollTopPx(top)
    }
    LaunchedEffect(view.location.chapterId, view.scrollTopPx) {
        if (lines.isEmpty()) return@LaunchedEffect
        val index = lines.indexOfFirst { it.y >= view.scrollTopPx - 1f }.coerceAtLeast(0)
        listState.animateScrollToItem(index)
    }

    if (control == null) {
        LazyColumn(
            state = listState,
            modifier = modifier
                .fillMaxSize()
                .background(backgroundColor),
        ) {
            itemsIndexed(lines, key = { index, line -> "$index:${line.blockIndex}:${line.start}" }) { _, line ->
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(with(density) { line.height.toDp().coerceAtLeast(1.dp) })
                        .then(
                            if (onLongPressLine != null) {
                                Modifier.pointerInput(line.blockIndex, line.start) {
                                    detectTapGestures(
                                        onLongPress = {
                                            if (line.imageSrc == null) onLongPressLine.invoke(line, Offset.Zero)
                                        },
                                    )
                                }
                            } else Modifier,
                        ),
                ) {
                    TextLayoutDraw.drawLine(
                        this, line, textColor,
                        highlightColor = highlightBlockColors[line.blockIndex],
                        pageImages = pageImages,
                        sidemarkColor = sidemarkColors[line.blockIndex],
                        rtl = layoutDirection == LayoutDirection.Rtl,
                        pageWidthPx = size.width,
                        typeface = typeface,
                        fallback = fallback,
                    )
                }
            }
        }
        return
    }

    val sel = remember(control, view.layout) { LineSelectionController(lineStartOf = { l -> view.layout.blocks.getOrNull(l.blockIndex)?.let { it.globalStart + l.start } ?: l.start }) }
    var selRev by remember(control) { mutableIntStateOf(0) }
    var handleDragging by remember(control) { mutableStateOf(false) }
    var lazyBoxBounds by remember(control) { mutableStateOf(Rect.Zero) }
    val itemBounds = remember(control) { mutableStateMapOf<Int, Rect>() }
    val measurePaint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG) }
    val measure: (LayoutLine, String) -> Float = remember(measurePaint, typeface) {
        { line, text ->
            measurePaint.textSize = line.fontSizePx
            measurePaint.typeface = typeface
            measurePaint.measureText(text)
        }
    }
    val currentDoubleTapEnabled by rememberUpdatedState(doubleTapLookupEnabled)
    val currentOnToggleChrome by rememberUpdatedState(onToggleChrome)
    val currentOnPageTurn by rememberUpdatedState(onPageTurn)
    val haptics = LocalHapticFeedback.current
    val dPx = density.density

    /** Map a finger point given in root-of-window coordinates to a layout char offset. */
    fun charOffsetAtWindowPoint(winX: Float, winY: Float): Int? {
        if (itemBounds.isEmpty()) return null
        val entry = itemBounds.entries.firstOrNull { (_, r) -> winY >= r.top && winY <= r.bottom }
            ?: itemBounds.entries.minByOrNull { (_, r) ->
                val d = if (winY < r.top) r.top - winY else winY - r.bottom
                d.coerceAtLeast(0f)
            }
        val idx = entry?.key ?: return null
        val line = lines.getOrNull(idx) ?: return null
        if (line.imageSrc != null || line.text.isEmpty()) return null
        val b = entry.value
        val localX = (winX - b.left).coerceIn(0f, b.width.coerceAtLeast(1f))
        return sel.globalStartOf(line) + SelectionGeometry.localOffsetAtX(line, localX, measure)
    }

    fun lineBoundsInLazyBox(index: Int): Pair<LayoutLine, Rect>? {
        val line = lines.getOrNull(index) ?: return null
        val b = itemBounds[index] ?: return null
        val local = Rect(b.left - lazyBoxBounds.left, b.top - lazyBoxBounds.top, b.right - lazyBoxBounds.left, b.bottom - lazyBoxBounds.top)
        return line to local
    }


    fun toChapterLocationOffset(globalOffset: Int): Int {
        val ordered = lines.filter { it.imageSrc == null }.sortedWith(compareBy({ it.page }, { it.column }, { it.y }))
        val l = ordered.lastOrNull { sel.globalStartOf(it) <= globalOffset } ?: ordered.firstOrNull() ?: return globalOffset
        val local = (globalOffset - sel.globalStartOf(l)).coerceIn(0, l.text.length)
        val b = view.layout.blocks.getOrNull(l.blockIndex) ?: return globalOffset
        // Include l.start (offset of the line inside its block) so non-first lines
        // map to their true char offset in ChapterLoaderProgress.cfiForOffset space.
        return b.globalStart + l.blockIndex + l.start + local
    }

    fun publishScrollSelection(menuOpen: Boolean) {
        val excerpt = sel.excerpt(lines)
        control.selectionText = excerpt
        control.selectionLocation = if (excerpt.isNotBlank()) {
            com.koodoreader.engine.layout.reader.TextLocation(view.location.chapterId, toChapterLocationOffset(sel.start), toChapterLocationOffset(sel.end))
        } else null
        // Compute card anchor from visible selected line bounds.
        val selectedIndices = lines.indices.filter { i ->
            val l = lines[i]
            sel.intersects(l)
        }
        val rects = selectedIndices.mapNotNull { lineBoundsInLazyBox(it)?.second }
        if (rects.isNotEmpty()) {
            val l = rects.minOf { it.left }
            val t = rects.minOf { it.top }
            val r = rects.maxOf { it.right }
            val b = rects.maxOf { it.bottom }
            control.selectionAnchorRect = Rect(
                l + lazyBoxBounds.left - rootBoxOriginInRoot.x,
                t + lazyBoxBounds.top - rootBoxOriginInRoot.y,
                r + lazyBoxBounds.left - rootBoxOriginInRoot.x,
                b + lazyBoxBounds.top - rootBoxOriginInRoot.y,
            )
            val firstLine = lines[selectedIndices.first()]
            val firstX = SelectionGeometry.charXAt(firstLine, sel.localStartIn(firstLine), measure)
            control.selectionArrowX = (lineBoundsInLazyBox(selectedIndices.first())?.second?.left ?: 0f) + firstX +
                lazyBoxBounds.left - rootBoxOriginInRoot.x
        }
        selRev++
        control.onSelectionCardVisibilityChange?.invoke(menuOpen)
    }

    fun clearSelectionLocal(notify: Boolean) {
        sel.clear()
        handleDragging = false
        selRev++
        control.selectionText = ""
        control.selectionLocation = null
        if (notify) control.onSelectionCardVisibilityChange?.invoke(false)
    }

    LaunchedEffect(control.selectionClearRequest) {
        if (control.selectionClearRequest > 0) clearSelectionLocal(notify = false)
    }
    LaunchedEffect(view.location.chapterId, view.layout) {
        clearSelectionLocal(notify = false)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(backgroundColor)
            .onGloballyPositioned { lazyBoxBounds = it.boundsInRoot() },
    ) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            itemsIndexed(lines, key = { index, line -> "$index:${line.blockIndex}:${line.start}" }) { index, line ->
                val itemLocalOffset = remember { floatArrayOf(0f, 0f) }
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(with(density) { line.height.toDp().coerceAtLeast(1.dp) })
                        .onGloballyPositioned { coords ->
                            val b = coords.boundsInRoot()
                            itemBounds[index] = b
                            itemLocalOffset[0] = b.left
                            itemLocalOffset[1] = b.top
                        }
                        .pointerInput(index, line.start, line.end, control) {
                            detectReaderTextGestures(
                                tapSlopPx = ReaderGestureMetrics.tapSlopPx(dPx),
                                doubleTapSlopPx = ReaderGestureMetrics.tapSlopPx(dPx) * 2.5f,
                                selectionEnabled = { line.imageSrc == null },
                                hadOverlayOnDown = { control.overlaysOpenProvider?.invoke() == true },
                                onDismissOverlays = { control.onDismissOverlaysRequest?.invoke() },
                                onLongPressStart = { local ->
                                    // `local` is item-Canvas local (same space as line.x); select on THIS line
                                    // directly instead of matching page-relative line.y across all pages.
                                    val ok = sel.startWordSelectionInLine(line, local.x, measure)
                                    if (ok) {
                                        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                        publishScrollSelection(menuOpen = false)
                                    }
                                    ok
                                },
                                onLongPressExtend = { local ->
                                    // Convert original-item-local point to current root-of-window point.
                                    val winX = itemLocalOffset[0] + local.x
                                    val winY = itemLocalOffset[1] + local.y
                                    // Use LineSelectionController on full lines with mapped layout y.
                                    val at = charOffsetAtWindowPoint(winX, winY)
                                    if (at != null) {
                                        sel.setRangeFromDrag(at)
                                        publishScrollSelection(menuOpen = false)
                                    }
                                },
                                onLongPressEnd = {
                                    if (sel.hasSelection) publishScrollSelection(menuOpen = true)
                                },
                                onDoubleTap = { local ->
                                    if (sel.startWordSelectionInLine(line, local.x, measure)) {
                                        val excerpt = sel.excerpt(lines).trim()
                                        publishScrollSelection(menuOpen = false)
                                        if (currentDoubleTapEnabled() && SelectionLookupPolicy.isLookupTerm(excerpt)) {
                                            control.selectionText = excerpt
                                            control.onDoubleTapLookupRequest?.invoke()
                                        } else {
                                            publishScrollSelection(menuOpen = true)
                                        }
                                    }
                                },
                                onSingleTap = { local ->
                                    if (control.overlaysOpenProvider?.invoke() == true) {
                                        control.onDismissOverlaysRequest?.invoke()
                                        return@detectReaderTextGestures
                                    }
                                    val widthPx = (itemBounds[index]?.width ?: size.width.toFloat())
                                    val rootX = local.x + (itemBounds[index]?.left ?: 0f) - lazyBoxBounds.left
                                    when (
                                        ReaderPageGestures.onTapAt(
                                            x = rootX,
                                            y = (itemBounds[index]?.top ?: 0f) - lazyBoxBounds.top + local.y,
                                            widthPx = widthPx,
                                            heightPx = lazyBoxBounds.height.coerceAtLeast(1f),
                                            config = ReaderGestureRuntime.config,
                                            mirrored = layoutDirection == LayoutDirection.Rtl,
                                        )
                                    ) {
                                        ReaderPageGesture.TOGGLE_CHROME -> currentOnToggleChrome()
                                        ReaderPageGesture.PREV_PAGE -> currentOnPageTurn(false)
                                        ReaderPageGesture.NEXT_PAGE -> currentOnPageTurn(true)
                                        ReaderPageGesture.SELECT -> Unit
                                    }
                                },
                                onSwipe = { dx, dy ->
                                    val dir = ReaderPageGestures.onHorizontalSwipe(
                                        dx, dy,
                                        minDx = ReaderGestureMetrics.swipeMinPx(dPx),
                                        enabled = ReaderGestureRuntime.config.swipePageTurn,
                                    )
                                    if (dir != null) {
                                        if (sel.hasSelection) clearSelectionLocal(notify = true)
                                        when (dir) {
                                            ReaderPageGesture.PREV_PAGE -> currentOnPageTurn(false)
                                            ReaderPageGesture.NEXT_PAGE -> currentOnPageTurn(true)
                                            else -> Unit
                                        }
                                    }
                                },
                            )
                        },
                ) {
                    TextLayoutDraw.drawLine(
                        this, line, textColor,
                        highlightColor = highlightBlockColors[line.blockIndex],
                        pageImages = pageImages,
                        sidemarkColor = sidemarkColors[line.blockIndex],
                        rtl = layoutDirection == LayoutDirection.Rtl,
                        pageWidthPx = size.width,
                        typeface = typeface,
                        fallback = fallback,
                    )
                    if (selRev >= 0 && sel.hasSelection && sel.intersects(line)
                    ) {
                        val from = sel.localStartIn(line)
                        val to = sel.localEndIn(line)
                        if (to > from) {
                            val x1 = SelectionGeometry.charXAt(line, from, measure)
                            val x2 = SelectionGeometry.charXAt(line, to, measure)
                            val fill = if (eink) Color(0xFFC8C8C8) else Color(0xFF4C9A6C).copy(alpha = if (isDarkPage) 0.34f else 0.26f)
                            // Item Canvas draws lines shifted to line.y; draw highlight aligned
                            // with the item box so cross-line spans stay on their own row.
                            drawRect(color = fill, topLeft = Offset(minOf(x1, x2), 0f), size = Size(kotlin.math.abs(x2 - x1), size.height))
                        }
                    }
                }
            }
        }

        // Handles overlay in LazyBox-local coordinates (origin = lazyBoxBounds).
        val handles = if (selRev >= 0) {
            scrollHandleAnchors(lines, sel, lazyBoxBounds, itemBounds, measure)
        } else null
        if (handles != null) {
            val handleColor = Color(0xFF3E8E5A)
            ReedenSelectionHandle(
                anchorX = handles.startX,
                lineTop = handles.startTop,
                lineBottom = handles.startTop + 20f,
                isStartHandle = true,
                color = handleColor,
                onDragStart = { handleDragging = true },
                onDragProbe = { lx, ly ->
                    val at = charOffsetAtWindowPoint(lazyBoxBounds.left + lx, lazyBoxBounds.top + ly)
                    if (at != null) {
                        sel.setHandleDragFromOffset(true, at)
                        publishScrollSelection(menuOpen = false)
                    }
                },
                onDragEnd = { handleDragging = false; publishScrollSelection(menuOpen = true) },
            )
            ReedenSelectionHandle(
                anchorX = handles.endX,
                lineTop = handles.endBottom - 20f,
                lineBottom = handles.endBottom,
                isStartHandle = false,
                color = handleColor,
                onDragStart = { handleDragging = true },
                onDragProbe = { lx, ly ->
                    val at = charOffsetAtWindowPoint(lazyBoxBounds.left + lx, lazyBoxBounds.top + ly)
                    if (at != null) {
                        sel.setHandleDragFromOffset(false, at)
                        publishScrollSelection(menuOpen = false)
                    }
                },
                onDragEnd = { handleDragging = false; publishScrollSelection(menuOpen = true) },
            )
        }
    }
}

private fun scrollHandleAnchors(
    lines: List<LayoutLine>,
    sel: LineSelectionController,
    lazyBoxBounds: Rect,
    itemBounds: Map<Int, Rect>,
    measure: (LayoutLine, String) -> Float,
): ScrollHandleAnchors? {
    if (!sel.hasSelection) return null
    val startIdx = lines.indexOfFirst { sel.hasSelection && it.imageSrc == null && sel.start >= sel.globalStartOf(it) && sel.start < sel.globalEndOf(it) }
        .takeIf { it >= 0 } ?: lines.indexOfFirst { sel.intersects(it) }
    val endIdx = lines.indexOfLast { sel.intersects(it) }
        .takeIf { it >= 0 } ?: return null
    val si = startIdx.coerceAtLeast(0)
    val sb = itemBounds[si] ?: return null
    val eb = itemBounds[endIdx] ?: return null
    val sl = lines[si]
    val el = lines[endIdx]
    val sxInLine = SelectionGeometry.charXAt(sl, sel.localStartIn(sl), measure)
    val exInLine = SelectionGeometry.charXAt(el, sel.localEndIn(el), measure)
    val sx = sb.left - lazyBoxBounds.left + sxInLine
    val sy = sb.top - lazyBoxBounds.top
    val ex = eb.left - lazyBoxBounds.left + exInLine
    val ey = eb.bottom - lazyBoxBounds.top
    return ScrollHandleAnchors(sx, sy, ex, ey)
}

private data class ScrollHandleAnchors(
    val startX: Float,
    val startTop: Float,
    val endX: Float,
    val endBottom: Float,
)

private fun <T> List<T>.indexOfFirstLastOrNull(predicate: (T) -> Boolean): Int? {
    for (i in indices.reversed()) if (predicate(this[i])) return i
    return null
}
