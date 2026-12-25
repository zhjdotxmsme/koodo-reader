package com.koodoreader.reader.shell

import com.koodoreader.reader.font.UnihanCardContent
import com.koodoreader.reader.font.UnihanLookup

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koodoreader.reader.R
import kotlin.math.roundToInt

/**
 * Rounded bubble with an integrated triangular pointer on its top or bottom
 * edge (single closed path, so `Modifier.shadow` follows the arrow outline).
 */
private fun bubbleShape(
    cornerRadiusPx: Float,
    arrowX: Float,
    arrowWidthPx: Float,
    arrowHeightPx: Float,
    arrowOnTop: Boolean,
): Shape = object : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val w = size.width
        val h = size.height
        val arrowH = arrowHeightPx.coerceIn(0f, h / 3f)
        val top = if (arrowOnTop) arrowH else 0f
        val bottom = if (arrowOnTop) h else (h - arrowH)
        val bodyH = (bottom - top).coerceAtLeast(1f)
        val r = cornerRadiusPx.coerceAtMost(minOf(w, bodyH) / 2f)
        val halfAw = arrowWidthPx / 2f
        val awLeft = (arrowX - halfAw).coerceIn(r, (w - r).coerceAtLeast(r))
        val awRight = (arrowX + halfAw).coerceIn(r, (w - r).coerceAtLeast(r))
        val ax = arrowX.coerceIn(r, (w - r).coerceAtLeast(r))

        val path = Path()
        path.moveTo(r, top)
        if (arrowOnTop && arrowH > 0f) {
            path.lineTo(awLeft, top)
            path.lineTo(ax, 0f)
            path.lineTo(awRight, top)
        }
        path.lineTo(w - r, top)
        path.arcTo(Rect(w - 2 * r, top, w, top + 2 * r), -90f, 90f, false)
        path.lineTo(w, bottom - r)
        path.arcTo(Rect(w - 2 * r, bottom - 2 * r, w, bottom), 0f, 90f, false)
        path.lineTo(w - r, bottom)
        if (!arrowOnTop && arrowH > 0f) {
            path.lineTo(awRight, bottom)
            path.lineTo(ax, h)
            path.lineTo(awLeft, bottom)
        }
        path.lineTo(r, bottom)
        path.arcTo(Rect(0f, bottom - 2 * r, 2 * r, bottom), 90f, 90f, false)
        path.lineTo(0f, top + r)
        path.arcTo(Rect(0f, top, 2 * r, top + 2 * r), 180f, 90f, false)
        path.close()
        return Outline.Generic(path)
    }
}

private val BubbleArrowWidth = 18.dp
private val BubbleArrowHeight = 10.dp

/**
 * Reeden-style round handle with a stem. Two handles can coexist while the
 * toolbar is open and can be dragged directly (no "adjust selection" step).
 *
 * @param onDragProbe receives the text probe point (finger point pushed back
 * onto the line being targeted) in root coordinates.
 */
@Composable
fun ReedenSelectionHandle(
    anchorX: Float,
    lineTop: Float,
    lineBottom: Float,
    isStartHandle: Boolean,
    color: Color,
    onDragStart: () -> Unit,
    onDragProbe: (x: Float, y: Float) -> Unit,
    onDragEnd: () -> Unit,
    modifier: Modifier = Modifier,
    minCenterXPx: Float = Float.NEGATIVE_INFINITY,
    maxCenterXPx: Float = Float.POSITIVE_INFINITY,
    minCenterYPx: Float = Float.NEGATIVE_INFINITY,
    maxCenterYPx: Float = Float.POSITIVE_INFINITY,
) {
    val density = LocalDensity.current
    val stemPx = with(density) { 10.dp.toPx() }
    val dotR = with(density) { 6.dp.toPx() }
    val fallbackLineHeightPx = with(density) { 24.dp.toPx() }
    val dotCenterY = SelectionCardGeometry.handleDotCenterY(lineTop, lineBottom, isStartHandle, stemPx, dotR)
    val baseDrawX = SelectionCardGeometry.clampAxis(anchorX, minCenterXPx, maxCenterXPx)
    val baseDrawDotY = SelectionCardGeometry.clampAxis(dotCenterY, minCenterYPx, maxCenterYPx)
    val probeYOffset = SelectionCardGeometry.handleProbeY(lineTop, lineBottom, isStartHandle, fallbackLineHeightPx) - baseDrawDotY

    val currentX by rememberUpdatedState(baseDrawX)
    val currentDotY by rememberUpdatedState(baseDrawDotY)
    val currentProbeOffset by rememberUpdatedState(probeYOffset)
    val posRef = remember { floatArrayOf(0f, 0f) }
    var visualDelta by remember { mutableStateOf(Offset.Zero) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(baseDrawX, baseDrawDotY, lineTop, lineBottom) {
        if (!dragging) visualDelta = Offset.Zero
    }

    val boxSizeDp = 44.dp
    val halfBoxPx = with(density) { (boxSizeDp / 2).toPx() }
    val drawX = SelectionCardGeometry.clampAxis(baseDrawX + visualDelta.x, minCenterXPx, maxCenterXPx)
    val drawDotY = SelectionCardGeometry.clampAxis(baseDrawDotY + visualDelta.y, minCenterYPx, maxCenterYPx)
    val topLeftY = drawDotY - halfBoxPx

    Box(
        modifier = modifier
            .offset { IntOffset((drawX - halfBoxPx).roundToInt(), topLeftY.roundToInt()) }
            .size(boxSizeDp)
            .pointerInput(isStartHandle) {
                detectDragGestures(
                    onDragStart = {
                        posRef[0] = currentX
                        posRef[1] = currentDotY
                        visualDelta = Offset.Zero
                        dragging = true
                        onDragStart()
                    },
                    onDragEnd = {
                        dragging = false
                        visualDelta = Offset.Zero
                        onDragEnd()
                    },
                    onDragCancel = {
                        dragging = false
                        visualDelta = Offset.Zero
                        onDragEnd()
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        posRef[0] += dragAmount.x
                        posRef[1] += dragAmount.y
                        visualDelta = Offset(posRef[0] - currentX, posRef[1] - currentDotY)
                        onDragProbe(posRef[0], posRef[1] + currentProbeOffset)
                    },
                )
            },
    ) {
        Canvas(modifier = Modifier.size(boxSizeDp)) {
            val localDotX = size.width / 2f
            val localDotY = size.height / 2f
            val stemEndY = if (isStartHandle) localDotY + dotR + stemPx else localDotY - dotR - stemPx
            val stemStartY = if (isStartHandle) localDotY + dotR * 0.6f else localDotY - dotR * 0.6f
            drawLine(
                color = color,
                start = Offset(localDotX, stemStartY),
                end = Offset(localDotX, stemEndY),
                strokeWidth = 2.2.dp.toPx(),
            )
            drawCircle(color = color, radius = dotR, center = Offset(localDotX, localDotY))
            drawCircle(
                color = Color.White.copy(alpha = 0.55f),
                radius = dotR,
                center = Offset(localDotX, localDotY),
                style = Stroke(width = 1.dp.toPx()),
            )
        }
    }
}

@Composable
private fun PositionedBubble(
    placement: SelectionCardGeometry.Placement,
    surfaceColor: Color,
    contentColor: Color,
    eink: Boolean,
    modifier: Modifier = Modifier,
    onMeasured: (IntSize) -> Unit = {},
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val rPx = with(density) { 16.dp.toPx() }
    val awPx = with(density) { BubbleArrowWidth.toPx() }
    val ahPx = with(density) { BubbleArrowHeight.toPx() }
    val shape = remember(placement.arrowX, placement.arrowOnTop, rPx, awPx, ahPx) {
        bubbleShape(rPx, placement.arrowX, awPx, ahPx, placement.arrowOnTop)
    }
    Surface(
        modifier = modifier
            .offset { IntOffset(placement.x.roundToInt(), placement.y.roundToInt()) }
            .then(if (eink) Modifier else Modifier.shadow(10.dp, shape))
            .onSizeChanged(onMeasured),
        shape = shape,
        color = surfaceColor,
        contentColor = contentColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = if (eink) androidx.compose.foundation.BorderStroke(1.dp, contentColor) else null,
    ) {
        Column {
            if (placement.arrowOnTop) Spacer(Modifier.height(BubbleArrowHeight))
            content()
            if (!placement.arrowOnTop) Spacer(Modifier.height(BubbleArrowHeight))
        }
    }
}

@Composable
private fun SelectionActionIcon(action: SelectionMenuAction, tint: Color) {
    val res = when (action) {
        SelectionMenuAction.COPY -> R.drawable.ic_copy
        SelectionMenuAction.SEARCH -> R.drawable.ic_search
        SelectionMenuAction.DICTIONARY -> R.drawable.ic_dictionary
        SelectionMenuAction.TRANSLATE -> R.drawable.ic_translate
        SelectionMenuAction.NOTE -> R.drawable.ic_note
        SelectionMenuAction.HIGHLIGHT -> R.drawable.ic_highlight
        SelectionMenuAction.SHARE -> R.drawable.ic_share
        SelectionMenuAction.QUOTE_CARD -> R.drawable.ic_quote_card
    }
    Icon(
        painter = painterResource(res),
        contentDescription = null,
        tint = tint,
        modifier = Modifier.size(26.dp),
    )
}

/**
 * Non-modal Reeden-style selection toolbar: 4-colour highlight strip on top and
 * a 5-column icon+label grid of real actions. Drawn inside the reader's own Box
 * (no window Popup / BottomSheet, no dimming scrim, no focus theft).
 */
@Composable
fun BoxScope.ReaderSelectionCard(
    anchorLeft: Float,
    anchorTop: Float,
    anchorRight: Float,
    anchorBottom: Float,
    arrowTargetX: Float,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    safeTopPx: Float,
    safeBottomPx: Float,
    highlighted: Boolean,
    actions: List<SelectionMenuAction>,
    surfaceColor: Color,
    contentColor: Color,
    eink: Boolean,
    onColorHighlight: (Int) -> Unit,
    onDeleteHighlight: () -> Unit,
    onAction: (SelectionMenuAction) -> Unit,
) {
    val density = LocalDensity.current
    val w: Float = minOf(with(density) { 360.dp.toPx() }, viewportWidthPx - with(density) { 24.dp.toPx() }).coerceAtLeast(200f)
    var measuredH by remember(anchorLeft, anchorTop, highlighted, actions) { mutableStateOf(0) }
    val fallbackH = with(density) { 190.dp.toPx() }
    val h: Float = if (measuredH > 0) measuredH.toFloat() else fallbackH
    val gapPx = with(density) { 14.dp.toPx() }
    val clearancePx = with(density) { 16.dp.toPx() }
    val placement = remember(
        anchorLeft, anchorTop, anchorRight, anchorBottom, arrowTargetX, w, h,
        viewportWidthPx, viewportHeightPx, safeTopPx, safeBottomPx,
    ) {
        SelectionCardGeometry.placeBelowOrAbove(
            anchorLeft = anchorLeft,
            anchorTop = anchorTop,
            anchorRight = anchorRight,
            anchorBottom = anchorBottom,
            preferredArrowX = arrowTargetX,
            cardWidth = w,
            cardHeight = h,
            viewportWidth = viewportWidthPx,
            viewportHeight = viewportHeightPx,
            safeTopPx = safeTopPx,
            safeBottomPx = safeBottomPx,
            gapPx = gapPx,
            handleClearancePx = clearancePx,
        )
    }

    PositionedBubble(
        placement = placement,
        surfaceColor = surfaceColor,
        contentColor = contentColor,
        eink = eink,
        onMeasured = { measuredH = it.height },
    ) {
        Column(
            modifier = Modifier
                .width(with(density) { w.toDp() })
                .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            // Slim colour strip (4 highlight colours; delete button when already highlighted).
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                val colors = listOf(
                    Color(0xFFFBC02D),
                    Color(0xFF2E7D32),
                    Color(0xFFAD1457),
                    Color(0xFF1D4ED8),
                )
                colors.forEachIndexed { index, c ->
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(c)
                            .clickable { onColorHighlight(index) },
                    )
                }
                Spacer(Modifier.weight(1f))
                if (highlighted) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onDeleteHighlight)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_delete),
                            contentDescription = null,
                            tint = contentColor,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(t("Delete"), color = contentColor, fontSize = 12.sp)
                    }
                }
            }

            // 5-column icon + label grid.
            val rows = actions.chunked(5)
            rows.forEach { rowItems ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    rowItems.forEach { action ->
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onAction(action) }
                                .padding(vertical = 8.dp, horizontal = 2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            SelectionActionIcon(action = action, tint = contentColor)
                            Text(
                                text = t(action.titleKey),
                                color = contentColor,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                    repeat(5 - rowItems.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/** Non-modal dictionary card anchored next to the selected word. */
@Composable
fun BoxScope.ReaderDictionaryBubble(
    anchorLeft: Float,
    anchorTop: Float,
    anchorRight: Float,
    anchorBottom: Float,
    arrowTargetX: Float,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    safeTopPx: Float,
    safeBottomPx: Float,
    headword: String,
    body: String,
    loading: Boolean,
    saved: Boolean,
    surfaceColor: Color,
    contentColor: Color,
    eink: Boolean,
    onSaveWord: () -> Unit,
    onTranslate: () -> Unit,
    onClose: () -> Unit,
) {
    val density = LocalDensity.current
    val w: Float = minOf(with(density) { 340.dp.toPx() }, viewportWidthPx - with(density) { 24.dp.toPx() }).coerceAtLeast(200f)
    var measuredH by remember(anchorLeft, anchorTop) { mutableStateOf(0) }
    val fallbackH = with(density) { 220.dp.toPx() }
    val h: Float = if (measuredH > 0) measuredH.toFloat() else fallbackH
    val placement = remember(anchorLeft, anchorTop, anchorRight, anchorBottom, w, h, viewportWidthPx, viewportHeightPx) {
        SelectionCardGeometry.placeBelowOrAbove(
            anchorLeft = anchorLeft,
            anchorTop = anchorTop,
            anchorRight = anchorRight,
            anchorBottom = anchorBottom,
            preferredArrowX = arrowTargetX,
            cardWidth = w,
            cardHeight = h,
            viewportWidth = viewportWidthPx,
            viewportHeight = viewportHeightPx,
            safeTopPx = safeTopPx,
            safeBottomPx = safeBottomPx,
            gapPx = with(density) { 14.dp.toPx() },
            handleClearancePx = with(density) { 14.dp.toPx() },
        )
    }

    PositionedBubble(
        placement = placement,
        surfaceColor = surfaceColor,
        contentColor = contentColor,
        eink = eink,
        onMeasured = { measuredH = it.height },
    ) {
        Column(
            modifier = Modifier
                .width(with(density) { w.toDp() })
                .padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = headword.ifBlank { t("Dictionary") },
                    color = contentColor,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onClose, modifier = Modifier.size(28.dp)) {
                    Icon(
                        painterResource(R.drawable.ic_close),
                        contentDescription = t("Close"),
                        tint = contentColor,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Text(
                text = when {
                    loading -> t("Loading")
                    body.isNotBlank() -> body
                    else -> t("Word not found in dictionary")
                },
                color = contentColor.copy(alpha = 0.92f),
                fontSize = 14.sp,
                lineHeight = 20.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = if (UnihanLookup.isCardCandidate(headword)) 100.dp else 200.dp)
                    .verticalScroll(rememberScrollState()),
            )
            if (!loading && UnihanLookup.isCardCandidate(headword)) {
                UnihanCardContent(headword = headword, contentColor = contentColor)
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                if (headword.isNotBlank()) {
                    TextButton(onClick = onSaveWord, enabled = !saved) {
                        Text(t(if (saved) "Saved" else "Save to word list"), color = contentColor, fontSize = 13.sp)
                    }
                }
                Spacer(Modifier.width(4.dp))
                TextButton(onClick = onTranslate) {
                    Text(t("Translate"), color = contentColor, fontSize = 13.sp)
                }
            }
        }
    }
}

/** Non-modal footnote preview bubble (Reeden screenshot 2: blue underlined note text). */
@Composable
fun BoxScope.ReaderFootnoteBubble(
    anchorLeft: Float,
    anchorTop: Float,
    anchorRight: Float,
    anchorBottom: Float,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    safeTopPx: Float,
    safeBottomPx: Float,
    text: String,
    darkPage: Boolean,
    surfaceColor: Color,
    onJump: (() -> Unit)? = null,
) {
    if (text.isBlank()) return
    val density = LocalDensity.current
    val w: Float = minOf(with(density) { 320.dp.toPx() }, viewportWidthPx - with(density) { 32.dp.toPx() }).coerceAtLeast(180f)
    var measuredH by remember(anchorLeft, anchorTop, text) { mutableStateOf(0) }
    val fallbackH = with(density) { 72.dp.toPx() }
    val h: Float = if (measuredH > 0) measuredH.toFloat() else fallbackH
    val placement = remember(anchorLeft, anchorTop, anchorRight, anchorBottom, w, h, viewportWidthPx, viewportHeightPx) {
        SelectionCardGeometry.placeBubbleAbove(
            anchorLeft = anchorLeft,
            anchorTop = anchorTop,
            anchorRight = anchorRight,
            anchorBottom = anchorBottom,
            cardWidth = w,
            cardHeight = h,
            viewportWidth = viewportWidthPx,
            viewportHeight = viewportHeightPx,
            safeTopPx = safeTopPx,
            safeBottomPx = safeBottomPx,
            gapPx = with(density) { 10.dp.toPx() },
        )
    }
    val linkBlue = if (darkPage) Color(0xFF8CC0FF) else Color(0xFF1D4ED8)

    PositionedBubble(
        placement = placement,
        surfaceColor = surfaceColor,
        contentColor = linkBlue,
        eink = false,
        onMeasured = { measuredH = it.height },
    ) {
        Text(
            text = text,
            color = linkBlue,
            fontSize = 15.sp,
            lineHeight = 22.sp,
            textDecoration = TextDecoration.Underline,
            modifier = Modifier
                .width(with(density) { w.toDp() })
                .heightIn(max = 210.dp)
                .verticalScroll(rememberScrollState())
                .then(if (onJump != null) Modifier.clickable { onJump() } else Modifier)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}
