package com.koodoreader.reader.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.koodoreader.engine.layout.LayoutLine
import com.koodoreader.engine.layout.SelectionGeometry
import com.koodoreader.engine.layout.reader.ReaderView
import com.koodoreader.engine.layout.reader.TextLocation
import com.koodoreader.reader.shell.ReedenSelectionHandle
import com.koodoreader.reader.shell.ReaderGestureCodec
import com.koodoreader.reader.shell.ReaderGestureMetrics
import com.koodoreader.reader.shell.ReaderGestureRuntime
import com.koodoreader.reader.shell.ReaderPageGesture
import com.koodoreader.reader.shell.ReaderPageGestures
import com.koodoreader.reader.shell.SelectionLookupPolicy
import com.koodoreader.reader.shell.rememberReaderGestureExclusion

/**
 * Paginated native text viewport: one [ReaderView.page] of shared [ReaderView.layout].
 *
 * When [control] is supplied, runs Reeden-style self-drawn selection (long-press
 * word + drag extend, draggable round handles, double-tap lookup, floating card
 * opened on finger release) and suppresses page turns while selecting.
 */
@Composable
fun TextPageView(
    view: ReaderView,
    modifier: Modifier = Modifier,
    textColor: Color = MaterialTheme.colorScheme.onBackground,
    backgroundColor: Color = MaterialTheme.colorScheme.background,
    canGoNext: Boolean = view.hasNextPage,
    canGoPrevious: Boolean = view.hasPrevPage,
    onPageTurn: (forward: Boolean) -> Unit,
    onToggleChrome: () -> Unit = {},
    highlightBlockColors: Map<Int, Long> = emptyMap(),
    sidemarkColors: Map<Int, Long> = emptyMap(),
    pageImages: Map<String, Bitmap?> = emptyMap(),
    onLongPressLine: ((LayoutLine, Offset) -> Unit)? = null,
    typeface: android.graphics.Typeface? = null,
    fallback: com.koodoreader.reader.shell.FontFallbackResolver? = null,
    control: TextReaderScreenControl? = null,
    doubleTapLookupEnabled: () -> Boolean = { true },
    rootBoxOriginInRoot: Offset = Offset.Zero,
    isDarkPage: Boolean = false,
    eink: Boolean = false,
) {
    val pageLines = remember(view.layout, view.page) {
        view.layout.lines.filter { it.page == view.page }
    }
    val readerLayoutDirection = LocalLayoutDirection.current
    val density = LocalDensity.current.density
    val haptics = LocalHapticFeedback.current

    if (control == null) {
        LegacyTextPageCanvas(
            view = view,
            lines = pageLines,
            modifier = modifier,
            textColor = textColor,
            backgroundColor = backgroundColor,
            canGoNext = canGoNext,
            canGoPrevious = canGoPrevious,
            onPageTurn = onPageTurn,
            onToggleChrome = onToggleChrome,
            highlightBlockColors = highlightBlockColors,
            sidemarkColors = sidemarkColors,
            pageImages = pageImages,
            onLongPressLine = onLongPressLine,
            typeface = typeface,
            fallback = fallback,
            readerLayoutDirection = readerLayoutDirection,
        )
        return
    }

    val sel = remember(control, view.layout) { LineSelectionController(lineStartOf = { l -> view.layout.blocks.getOrNull(l.blockIndex)?.let { it.globalStart + l.start } ?: l.start }) }
    var selRev by remember(control) { mutableIntStateOf(0) }
    var handleDragging by remember(control) { mutableStateOf(false) }
    var selectingInProgress by remember(control) { mutableStateOf(false) }
    var canvasBounds by remember(control) { mutableStateOf(Rect.Zero) }
    val measurePaint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG) }
    val measure: (LayoutLine, String) -> Float = remember(measurePaint, typeface) {
        { line, text ->
            measurePaint.textSize = line.fontSizePx
            measurePaint.typeface = typeface
            measurePaint.measureText(text)
        }
    }

    val currentDoubleTapEnabled by androidx.compose.runtime.rememberUpdatedState(doubleTapLookupEnabled)
    val currentOnPageTurn by androidx.compose.runtime.rememberUpdatedState(onPageTurn)
    val currentCanGoNext by androidx.compose.runtime.rememberUpdatedState(canGoNext)
    val currentCanGoPrevious by androidx.compose.runtime.rememberUpdatedState(canGoPrevious)
    val currentOnToggleChrome by androidx.compose.runtime.rememberUpdatedState(onToggleChrome)

    fun toRootRect(r: com.koodoreader.engine.layout.SelectionRect): Rect = Rect(
        r.left + canvasBounds.left - rootBoxOriginInRoot.x,
        r.top + canvasBounds.top - rootBoxOriginInRoot.y,
        r.right + canvasBounds.left - rootBoxOriginInRoot.x,
        r.bottom + canvasBounds.top - rootBoxOriginInRoot.y,
    )


    fun toChapterLocationOffset(globalOffset: Int): Int {
        val ordered = pageLines.filter { it.imageSrc == null }.sortedWith(compareBy({ it.page }, { it.column }, { it.y }))
        val l = ordered.lastOrNull { sel.globalStartOf(it) <= globalOffset } ?: ordered.firstOrNull() ?: return globalOffset
        val local = (globalOffset - sel.globalStartOf(l)).coerceIn(0, l.text.length)
        val b = view.layout.blocks.getOrNull(l.blockIndex) ?: return globalOffset
        // Block cursor start is (sum of prev block lengths) + l.blockIndex (+1 separator per block);
        // add l.start so non-first lines map to their true block char offset.
        return b.globalStart + l.blockIndex + l.start + local
    }

    fun publishSelection(menuOpen: Boolean) {
        val excerpt = sel.excerpt(pageLines)
        control.selectionText = excerpt
        control.selectionLocation = if (excerpt.isNotBlank()) {
            TextLocation(view.location.chapterId, toChapterLocationOffset(sel.start), toChapterLocationOffset(sel.end))
        } else {
            null
        }
        val v = sel.visuals(pageLines, measure)
        if (v != null) {
            control.selectionAnchorRect = toRootRect(v.bounds)
            val firstHandleLocalX = v.start.x
            control.selectionArrowX = firstHandleLocalX + canvasBounds.left - rootBoxOriginInRoot.x
        }
        selRev++
        control.onSelectionCardVisibilityChange?.invoke(menuOpen)
    }

    fun clearSelectionLocal(notify: Boolean = true) {
        val had = sel.hasSelection
        sel.clear()
        handleDragging = false
        selRev++
        control.selectionText = ""
        control.selectionLocation = null
        if (notify) control.onSelectionCardVisibilityChange?.invoke(false)
        if (!had) return
    }

    LaunchedEffect(control.selectionClearRequest) {
        if (control.selectionClearRequest > 0) clearSelectionLocal(notify = false)
    }
    // Page / layout change invalidates offsets — clear selection cleanly.
    LaunchedEffect(view.page, view.layout, view.location.chapterId) {
        clearSelectionLocal(notify = true)
    }

    val selVisuals = if (selRev >= 0 && sel.hasSelection) {
        sel.visuals(pageLines, measure, rtl = readerLayoutDirection == LayoutDirection.Rtl)
    } else {
        null
    }

    Box(modifier = modifier.fillMaxSize()) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { canvasBounds = it.boundsInRoot() }
                .then(
                    rememberReaderGestureExclusion(
                        edgeFraction = ReaderGestureCodec.clampedTapBack(ReaderGestureRuntime.config),
                    ),
                )
                .pointerInput(view.page, view.location.chapterId, control) {
                    detectReaderTextGestures(
                        tapSlopPx = ReaderGestureMetrics.tapSlopPx(density),
                        doubleTapSlopPx = ReaderGestureMetrics.tapSlopPx(density) * 2.5f,
                        selectionEnabled = { true },
                        hadOverlayOnDown = { control.overlaysOpenProvider?.invoke() == true },
                        onDismissOverlays = {
                            control.onDismissOverlaysRequest?.invoke()
                        },
                        onLongPressStart = { offset ->
                            if (!sel.startLongPressAt(pageLines, offset.x, offset.y, measure)) {
                                false
                            } else {
                                selectingInProgress = true
                                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                publishSelection(menuOpen = false)
                                true
                            }
                        },
                        onLongPressExtend = { offset ->
                            sel.extendLongPressTo(pageLines, offset.x, offset.y, measure)
                            publishSelection(menuOpen = false)
                        },
                        onLongPressEnd = {
                            selectingInProgress = false
                            if (sel.hasSelection) publishSelection(menuOpen = true)
                            else publishSelection(menuOpen = false)
                        },
                        onDoubleTap = { offset ->
                            sel.startLongPressAt(pageLines, offset.x, offset.y, measure)
                            val excerpt = sel.excerpt(pageLines).trim()
                            if (excerpt.isNotEmpty()) {
                                publishSelection(menuOpen = false)
                                if (currentDoubleTapEnabled() && SelectionLookupPolicy.isLookupTerm(excerpt)) {
                                    control.selectionText = excerpt
                                    control.onDoubleTapLookupRequest?.invoke()
                                } else {
                                    publishSelection(menuOpen = true)
                                }
                            }
                        },
                        onSingleTap = { offset ->
                            if (control.overlaysOpenProvider?.invoke() == true) {
                                control.onDismissOverlaysRequest?.invoke()
                                return@detectReaderTextGestures
                            }
                            when (
                                ReaderPageGestures.onTapAt(
                                    x = offset.x,
                                    y = offset.y,
                                    widthPx = size.width.toFloat(),
                                    heightPx = size.height.toFloat(),
                                    config = ReaderGestureRuntime.config,
                                    mirrored = readerLayoutDirection == LayoutDirection.Rtl,
                                )
                            ) {
                                ReaderPageGesture.PREV_PAGE -> if (currentCanGoPrevious) currentOnPageTurn(false)
                                ReaderPageGesture.NEXT_PAGE -> if (currentCanGoNext) currentOnPageTurn(true)
                                ReaderPageGesture.TOGGLE_CHROME -> currentOnToggleChrome()
                                ReaderPageGesture.SELECT -> Unit
                            }
                        },
                        onSwipe = { dx, dy ->
                            val dir = ReaderPageGestures.onHorizontalSwipe(
                                dx,
                                dy,
                                minDx = ReaderGestureMetrics.swipeMinPx(density),
                                enabled = ReaderGestureRuntime.config.swipePageTurn,
                            )
                            if (dir != null) {
                                if (sel.hasSelection) clearSelectionLocal(notify = true)
                                when (dir) {
                                    ReaderPageGesture.PREV_PAGE -> if (currentCanGoPrevious) currentOnPageTurn(false)
                                    ReaderPageGesture.NEXT_PAGE -> if (currentCanGoNext) currentOnPageTurn(true)
                                    else -> Unit
                                }
                            }
                        },
                    )
                },
        ) {
            drawRect(backgroundColor)
            if (selVisuals != null) {
                val fill = if (eink) Color(0xFFC8C8C8) else Color(0xFF4C9A6C).copy(alpha = if (isDarkPage) 0.34f else 0.26f)
                selVisuals.rects.forEach { r ->
                    drawRect(color = fill, topLeft = Offset(r.left, r.top), size = Size(r.width, r.height))
                }
            }
            for (line in pageLines) {
                TextLayoutDraw.drawLine(
                    this,
                    line,
                    textColor,
                    highlightColor = highlightBlockColors[line.blockIndex],
                    pageImages = pageImages,
                    sidemarkColor = sidemarkColors[line.blockIndex],
                    rtl = readerLayoutDirection == LayoutDirection.Rtl,
                    pageWidthPx = size.width,
                    typeface = typeface,
                    fallback = fallback,
                )
            }
        }

        // Keep handles mounted while dragging; hiding them would cancel pointerInput
        // and (in foundation 1.6.8 detectDragGestures) skip onDragEnd, sticking the flag.
        if (selVisuals != null) {
            val v = selVisuals
            val handleColor = Color(0xFF3E8E5A)
            ReedenSelectionHandle(
                anchorX = v.start.x,
                lineTop = v.start.lineTop,
                lineBottom = v.start.lineBottom,
                isStartHandle = true,
                color = handleColor,
                onDragStart = { handleDragging = true },
                onDragProbe = { x, y ->
                    // Probe arrives in this Box's local coordinates.
                    sel.dragHandleTo(true, pageLines, x, y, measure)
                    publishSelection(menuOpen = false)
                },
                onDragEnd = {
                    handleDragging = false
                    publishSelection(menuOpen = true)
                },
            )
            ReedenSelectionHandle(
                anchorX = v.end.x,
                lineTop = v.end.lineTop,
                lineBottom = v.end.lineBottom,
                isStartHandle = false,
                color = handleColor,
                onDragStart = { handleDragging = true },
                onDragProbe = { x, y ->
                    sel.dragHandleTo(false, pageLines, x, y, measure)
                    publishSelection(menuOpen = false)
                },
                onDragEnd = {
                    handleDragging = false
                    publishSelection(menuOpen = true)
                },
            )
        }
    }
}

/** Original tap/long-press-line canvas kept for callers that do not pass [TextReaderScreenControl]. */
@Composable
private fun LegacyTextPageCanvas(
    view: ReaderView,
    lines: List<LayoutLine>,
    modifier: Modifier,
    textColor: Color,
    backgroundColor: Color,
    canGoNext: Boolean,
    canGoPrevious: Boolean,
    onPageTurn: (Boolean) -> Unit,
    onToggleChrome: () -> Unit,
    highlightBlockColors: Map<Int, Long>,
    sidemarkColors: Map<Int, Long>,
    pageImages: Map<String, Bitmap?>,
    onLongPressLine: ((LayoutLine, Offset) -> Unit)?,
    typeface: android.graphics.Typeface?,
    fallback: com.koodoreader.reader.shell.FontFallbackResolver?,
    readerLayoutDirection: LayoutDirection,
) {
    val swipeMinPx = ReaderGestureMetrics.swipeMinPx(androidx.compose.ui.platform.LocalDensity.current.density)
    Canvas(
        modifier = modifier
            .fillMaxSize()
            .then(
                rememberReaderGestureExclusion(
                    edgeFraction = ReaderGestureCodec.clampedTapBack(ReaderGestureRuntime.config),
                ),
            )
            .pointerInput(view.page, canGoNext, canGoPrevious, onLongPressLine) {
                detectTapGestures(
                    onLongPress = { offset ->
                        val line = lines.firstOrNull {
                            it.containsY(offset.y) && offset.x in it.x..it.rightPx
                        }
                        if (line != null && line.imageSrc == null) onLongPressLine?.invoke(line, offset)
                    },
                ) { offset ->
                    when (
                        ReaderPageGestures.onTapAt(
                            x = offset.x,
                            y = offset.y,
                            widthPx = size.width.toFloat(),
                            heightPx = size.height.toFloat(),
                            config = ReaderGestureRuntime.config,
                            mirrored = readerLayoutDirection == LayoutDirection.Rtl,
                        )
                    ) {
                        ReaderPageGesture.PREV_PAGE -> if (canGoPrevious) onPageTurn(false)
                        ReaderPageGesture.NEXT_PAGE -> if (canGoNext) onPageTurn(true)
                        ReaderPageGesture.TOGGLE_CHROME -> onToggleChrome()
                        ReaderPageGesture.SELECT -> Unit
                    }
                }
            }
            .pointerInput(view.page, canGoNext, canGoPrevious) {
                var dx = 0f
                var dy = 0f
                detectDragGestures(
                    onDragStart = { dx = 0f; dy = 0f },
                    onDragEnd = {
                        when (
                            ReaderPageGestures.onHorizontalSwipe(
                                dx, dy,
                                minDx = swipeMinPx,
                                enabled = ReaderGestureRuntime.config.swipePageTurn,
                            )
                        ) {
                            ReaderPageGesture.PREV_PAGE -> if (canGoPrevious) onPageTurn(false)
                            ReaderPageGesture.NEXT_PAGE -> if (canGoNext) onPageTurn(true)
                            else -> Unit
                        }
                    },
                    onDrag = { _, amount -> dx += amount.x; dy += amount.y },
                )
            },
    ) {
        drawRect(backgroundColor)
        for (line in lines) {
            TextLayoutDraw.drawLine(
                this, line, textColor,
                highlightColor = highlightBlockColors[line.blockIndex],
                pageImages = pageImages,
                sidemarkColor = sidemarkColors[line.blockIndex],
                rtl = readerLayoutDirection == LayoutDirection.Rtl,
                pageWidthPx = size.width,
                typeface = typeface,
                fallback = fallback,
            )
        }
    }
}
