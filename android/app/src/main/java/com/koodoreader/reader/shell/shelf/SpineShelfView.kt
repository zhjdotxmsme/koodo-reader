package com.koodoreader.reader.shell.shelf

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.CoverBitmapCache
import com.koodoreader.reader.shell.org.ShelfSettings
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedDivider
import com.koodoreader.reader.shell.ui.ReedMenuItem
import com.koodoreader.reader.shell.ui.ReedPopupMenu
import kotlin.math.roundToInt

private val SPINE_CLOTH_PALETTE = listOf(
    0xFF7B2D26L, 0xFF2D5A4EL, 0xFF2B4C7EL, 0xFF8C5A2BL,
    0xFF5B3A6EL, 0xFF8E323CL, 0xFF4B5542L, 0xFFB08954L,
    0xFFD8CBB5L, 0xFF6E2F3AL, 0xFF1F3B57L, 0xFF3F6460L,
    0xFFC4B79FL, 0xFF933F2EL, 0xFF39535EL, 0xFF5A4636L,
)

/** Deterministic cloth-binding color for books without a usable cover strip. */
internal fun spineClothColor(book: BookEntity): Color {
    val idx = (book.key.hashCode() and 0x7FFFFFFF) % SPINE_CLOTH_PALETTE.size
    return Color(SPINE_CLOTH_PALETTE[idx])
}

private fun Color.luminanceApprox(): Float = (0.299f * red + 0.587f * green + 0.114f * blue)

/** Average non-white color along the left ~14% spine edge of a cover bitmap. */
private fun sampleCoverSpineColor(bmp: Bitmap): Color? = runCatching {
    val w = bmp.width.coerceAtLeast(1)
    val h = bmp.height.coerceAtLeast(1)
    val sampleW = (w * 0.14f).toInt().coerceIn(1, w)
    val stepX = (sampleW / 5).coerceAtLeast(1)
    val stepY = (h / 18).coerceAtLeast(1)
    var r = 0L
    var g = 0L
    var b = 0L
    var n = 0L
    var x = 0
    while (x < sampleW) {
        var y = 0
        while (y < h) {
            val px = bmp.getPixel(x.coerceIn(0, w - 1), y.coerceIn(0, h - 1))
            val pr = android.graphics.Color.red(px)
            val pg = android.graphics.Color.green(px)
            val pb = android.graphics.Color.blue(px)
            if (!(pr > 245 && pg > 245 && pb > 245)) {
                r += pr; g += pg; b += pb; n++
            }
            y += stepY
        }
        x += stepX
    }
    if (n == 0L) return null
    Color(android.graphics.Color.rgb((r / n).toInt(), (g / n).toInt(), (b / n).toInt()))
}.getOrNull()

@Composable
private fun rememberSpineBitmap(book: BookEntity): Bitmap? {
    val context = LocalContext.current
    val cacheKey = "${book.key}:${book.cover?.hashCode() ?: 0}"
    val initial = remember(cacheKey) { CoverBitmapCache.peek(cacheKey) }
    val state = produceState<Bitmap?>(initialValue = initial, key1 = cacheKey) {
        value = CoverBitmapCache.load(context, book.key, book.cover, cacheKey)
    }
    return state.value
}

/**
 * Clean spine skin: for 「封面」 draws the LEFT ~14% strip of the cover (the binding/spine side
 * of a physical front cover, never the center title area) over a cover-derived base tone;
 * for 「色块」/「文字」 draws a bound cloth spine with subtle horizontal decorative bands.
 */
@Composable
private fun SpineSkin(
    book: BookEntity,
    spineStyle: String,
    paletteColor: Color,
    modifier: Modifier = Modifier,
) {
    val bmp = if (spineStyle == "封面") rememberSpineBitmap(book) else null
    Canvas(modifier) {
        drawRect(color = paletteColor)
        when (spineStyle) {
            "色块", "文字" -> {
                drawRect(
                    color = Color.White.copy(alpha = 0.14f),
                    topLeft = Offset(0f, size.height * 0.075f),
                    size = Size(size.width, 1.6.dp.toPx()),
                )
                drawRect(
                    color = Color.Black.copy(alpha = 0.16f),
                    topLeft = Offset(0f, size.height * 0.90f),
                    size = Size(size.width, 1.6.dp.toPx()),
                )
            }
            else -> {
                val crop = if (bmp != null) ShelfFilterLogic.standingSpineCrop(bmp.width, bmp.height) else null
                if (bmp != null && crop != null) {
                    val dstW = size.width.roundToInt().coerceAtLeast(1)
                    val dstH = size.height.roundToInt().coerceAtLeast(1)
                    drawIntoCanvas { canvas ->
                        val paint = android.graphics.Paint(
                            android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG,
                        )
                        canvas.nativeCanvas.drawBitmap(
                            bmp,
                            android.graphics.Rect(crop.left, crop.top, crop.right, crop.bottom),
                            android.graphics.RectF(0f, 0f, dstW.toFloat(), dstH.toFloat()),
                            paint,
                        )
                    }
                    // Cylindrical spine sheen on top of the strip.
                    drawRect(
                        brush = Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = 0.07f),
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.14f),
                            ),
                        ),
                        topLeft = Offset.Zero,
                        size = size,
                    )
                } else {
                    // No cover art: clean cloth binding with headband detail.
                    drawRect(
                        color = Color.White.copy(alpha = 0.12f),
                        topLeft = Offset(0f, size.height * 0.06f),
                        size = Size(size.width, 2.dp.toPx()),
                    )
                    drawRect(
                        color = Color.Black.copy(alpha = 0.18f),
                        topLeft = Offset(0f, size.height * 0.92f),
                        size = Size(size.width, 2.dp.toPx()),
                    )
                }
            }
        }
    }
}

/**
 * A single standing spine with hinge shading, right-edge contact shadow, and optional
 * vertical title (strictly sized to fit inside the spine width — never horizontally clipped).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SpineBookCard(
    book: BookEntity,
    settings: ShelfSettings,
    widthDp: Float,
    heightDp: Float,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    onClick: () -> Unit = {},
    onLongPress: () -> Unit = {},
) {
    val depth = ShelfFilterLogic.spineDepthSpec(settings.spineDepth)
    val bmp = if (settings.spineStyle == "封面") rememberSpineBitmap(book) else null
    val paletteColor = remember(book.key, settings.spineStyle, bmp) {
        when (settings.spineStyle) {
            "文字" -> Color(0xFF2F2924)
            "色块" -> spineClothColor(book)
            else -> (bmp?.let { sampleCoverSpineColor(it) } ?: spineClothColor(book))
        }
    }

    val corner = RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp)
    Box(
        modifier = modifier
            .shadow(depth.shadowElevationDp.coerceIn(0.5f, 3.5f).dp, corner)
            .clip(corner)
            .combinedClickable(onClick = onClick, onLongClick = onLongPress),
    ) {
        SpineSkin(
            book = book,
            spineStyle = settings.spineStyle,
            paletteColor = paletteColor,
            modifier = Modifier.fillMaxSize(),
        )

        val showOverlayTitle = !compact && (settings.spineShowTitle || settings.spineStyle == "文字")
        if (showOverlayTitle) {
            val fontSizeSp = (widthDp * 0.56f).coerceIn(9f, 14.5f)
            val lineHeightSp = fontSizeSp * 1.22f
            val maxChars = ((heightDp * 0.70f) / lineHeightSp).toInt().coerceIn(2, 22)
            val cleanTitle = SpineShelfLogic.cleanSpineTitle(
                book.name.orEmpty().ifBlank { book.author.orEmpty() },
                maxChars,
            )
            val spineLines = com.koodoreader.core.common.Utf16Clusters.splitClusters(cleanTitle)
            if (spineLines.isNotEmpty()) {
                if (settings.spineStyle == "封面") {
                    // Paper spine label strip keeps overlaid titles readable over any cover texture.
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .fillMaxWidth(0.86f)
                            .fillMaxHeight(0.68f)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color(0xFFF4EEE1).copy(alpha = 0.92f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = spineLines.joinToString("\n"),
                            fontSize = fontSizeSp.sp,
                            lineHeight = lineHeightSp.sp,
                            color = Color(0xFF2B251F),
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            maxLines = spineLines.size,
                            softWrap = false,
                            overflow = TextOverflow.Clip,
                        )
                    }
                } else {
                    val fg = if (paletteColor.luminanceApprox() < 0.55f) Color(0xFFF4EBDD) else Color(0xFF2A241E)
                    Box(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 1.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = spineLines.joinToString("\n"),
                            fontSize = fontSizeSp.sp,
                            lineHeight = lineHeightSp.sp,
                            color = fg,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            maxLines = spineLines.size,
                            softWrap = false,
                            overflow = TextOverflow.Clip,
                        )
                    }
                }
            }
        }

        // Left hinge shading + ridge highlight scaled by spineDepth (弱/中/强).
        val hingeW = depth.edgeWidthDp.coerceIn(3f, 6f)
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .width(hingeW.dp)
                .fillMaxHeight()
                .background(
                    Brush.horizontalGradient(
                        listOf(Color.Black.copy(alpha = (depth.shadeAlpha + 0.10f).coerceAtMost(0.45f)), Color.Transparent),
                    ),
                ),
        )
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .offset(x = hingeW.dp)
                .width(1.5.dp)
                .fillMaxHeight()
                .background(Color.White.copy(alpha = depth.highlightAlpha)),
        )
        // Right edge contact shadow separating adjacent books.
        Box(
            Modifier
                .align(Alignment.CenterEnd)
                .width(2.5.dp)
                .fillMaxHeight()
                .background(
                    Brush.horizontalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.30f)),
                    ),
                ),
        )
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(1.dp)
                .background(Color.White.copy(alpha = 0.18f)),
        )
    }
}

/** Solid thick shelf board: light top face + darker bevel + soft gradient drop shadow. */
@Composable
internal fun SpineShelfBoard(spineDepth: String, modifier: Modifier = Modifier) {
    val spec = ShelfFilterLogic.spineDepthSpec(spineDepth)
    val shadowAlpha = (0.18f + spec.boardShadowAlpha * 0.28f).coerceIn(0.2f, 0.32f)
    Canvas(modifier.fillMaxWidth().height(19.dp)) {
        val w = size.width
        val topH = 7.dp.toPx()
        val bevelH = 2.dp.toPx()
        // Solid top face #DCD9D2 with a subtle top catch-light
        drawRect(color = Color(0xFFEFECE6), topLeft = Offset.Zero, size = Size(w, 1.dp.toPx()))
        drawRect(
            brush = Brush.verticalGradient(listOf(Color(0xFFE1DED8), Color(0xFFDCD9D2))),
            topLeft = Offset(0f, 1.dp.toPx()),
            size = Size(w, topH - 1.dp.toPx()),
        )
        // 2dp darker bevel edge #BDB8AE
        drawRect(
            color = Color(0xFFBDB8AE),
            topLeft = Offset(0f, topH),
            size = Size(w, bevelH),
        )
        // Soft gradient drop shadow ~10dp below the board
        drawRect(
            brush = Brush.verticalGradient(
                listOf(Color(0xFF5E594F).copy(alpha = shadowAlpha), Color(0xFF5E594F).copy(alpha = 0f)),
            ),
            topLeft = Offset(0f, topH + bevelH),
            size = Size(w, size.height - topH - bevelH),
        )
    }
}

/** Horizontal book lying flat in a stack: cover-cloth slab with page-edge highlight. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HorizontalStackBook(
    book: BookEntity,
    thicknessDp: Float,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
) {
    val cloth = remember(book.key) { spineClothColor(book) }
    val bmp = rememberSpineBitmap(book)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(thicknessDp.dp)
            .padding(bottom = 1.dp)
            .clip(RoundedCornerShape(1.5.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongPress),
    ) {
        val crop = if (bmp != null) ShelfFilterLogic.horizontalStackCrop(bmp.width, bmp.height) else null
        if (bmp != null && crop != null) {
            // Top band of cover as horizontal spine art, blended over cloth color.
            Canvas(Modifier.fillMaxSize()) {
                drawRect(color = cloth)
                drawIntoCanvas { canvas ->
                    val paint = android.graphics.Paint(
                        android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG,
                    )
                    canvas.nativeCanvas.drawBitmap(
                        bmp,
                        android.graphics.Rect(crop.left, crop.top, crop.right, crop.bottom),
                        android.graphics.RectF(0f, 0f, size.width, size.height),
                        paint,
                    )
                }
                drawRect(color = Color.Black.copy(alpha = 0.08f))
            }
        } else {
            Box(Modifier.fillMaxSize().background(cloth))
        }
        // Small clean title label on the slab
        Text(
            text = SpineShelfLogic.cleanSpineTitle(book.name.orEmpty(), 12),
            fontSize = 9.sp,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 6.dp)
                .background(Color.Black.copy(alpha = 0.38f), RoundedCornerShape(2.dp))
                .padding(horizontal = 4.dp, vertical = 0.5.dp),
        )
        // Right page-edge block
        Box(
            Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(4.dp)
                .background(Color(0xFFF2EFE8).copy(alpha = 0.88f)),
        )
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(1.dp)
                .background(Color.Black.copy(alpha = 0.28f)),
        )
    }
}

@Composable
private fun SpineRowBoard(
    slots: List<SpineShelfLogic.SpineSlotPlan>,
    settings: ShelfSettings,
    onSpineClick: (BookEntity) -> Unit,
    onSpineLongPress: (BookEntity) -> Unit,
) {
    val gap = settings.spineGapDp.coerceIn(0, 12)
    val rowMaxH = slots.maxOf { it.heightDp + it.bottomLiftDp }.coerceAtLeast(40f)
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        // Books stand on top of the board, aligned flush along their bottoms.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(rowMaxH.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(gap.dp),
        ) {
            for (slot in slots) {
                if (slot.isStack) {
                    Box(
                        modifier = Modifier
                            .width(slot.spineWidthDp.dp)
                            .height(rowMaxH.dp),
                        contentAlignment = Alignment.BottomStart,
                    ) {
                        Column(modifier = Modifier.width(slot.spineWidthDp.dp)) {
                            slot.books.forEachIndexed { idx, b ->
                                HorizontalStackBook(
                                    book = b,
                                    thicknessDp = slot.stackThicknesses.getOrElse(idx) { 18f },
                                    onClick = { onSpineClick(b) },
                                    onLongPress = { onSpineLongPress(b) },
                                )
                            }
                        }
                    }
                } else {
                    val b = slot.books.first()
                    Box(
                        modifier = Modifier
                            .width(slot.widthDp.dp)
                            .height(rowMaxH.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(start = slot.leftInsetDp.dp, bottom = slot.bottomLiftDp.dp),
                            contentAlignment = Alignment.BottomStart,
                        ) {
                            SpineBookCard(
                                book = b,
                                settings = settings,
                                widthDp = slot.spineWidthDp,
                                heightDp = slot.heightDp,
                                modifier = Modifier
                                    .width(slot.spineWidthDp.dp)
                                    .height(slot.heightDp.dp)
                                    .graphicsLayer {
                                        rotationZ = slot.tiltDeg
                                        transformOrigin = TransformOrigin(0.5f, 1f)
                                    },
                                onClick = { onSpineClick(b) },
                                onLongPress = { onSpineLongPress(b) },
                            )
                        }
                    }
                }
            }
        }
        SpineShelfBoard(settings.spineDepth)
    }
}

/** Flat standing-spine shelf (used for a category, search results, or ungrouped books). */
@Composable
internal fun SpineShelfView(
    books: List<BookEntity>,
    settings: ShelfSettings,
    onSpineClick: (BookEntity) -> Unit,
    onSpineLongPress: (BookEntity) -> Unit,
    state: LazyListState = rememberLazyListState(),
) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Reed.pageBg)) {
        val sideMargin = maxOf(settings.horizontalMarginDp, 14).dp
        val availW = maxWidth.value - sideMargin.value * 2 - 8f
        val rows = remember(books, availW, settings) {
            SpineShelfLogic.planShelfRows(books, availW, settings)
        }
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = sideMargin, vertical = 12.dp),
        ) {
            items(items = rows, key = { row -> "spine-row-" + row.first().books.first().key }) { slots ->
                SpineRowBoard(slots, settings, onSpineClick, onSpineLongPress)
            }
        }
    }
}

/** Grouped standing-spine shelf (groupMode = status / tag / author) with shared boards per section. */
@Composable
internal fun SpineShelfSectionsView(
    sections: List<Pair<String, List<BookEntity>>>,
    settings: ShelfSettings,
    onSpineClick: (BookEntity) -> Unit,
    onSpineLongPress: (BookEntity) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxSize().background(Reed.pageBg)) {
        val sideMargin = maxOf(settings.horizontalMarginDp, 14).dp
        val availW = maxWidth.value - sideMargin.value * 2 - 8f
        val sectionRows = remember(sections, availW, settings) {
            sections.map { (title, list) -> title to SpineShelfLogic.planShelfRows(list, availW, settings) }
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = sideMargin, vertical = 8.dp),
        ) {
            sectionRows.forEachIndexed { sIdx, (title, rows) ->
                if (title.isNotEmpty()) {
                    item(key = "spine-section-header-$sIdx") {
                        Column(Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(start = 2.dp, top = 10.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = title,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Reed.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            ReedDivider()
                            Spacer(Modifier.height(10.dp))
                        }
                    }
                }
                items(items = rows, key = { row -> "spine-section-$sIdx-row-" + row.first().books.first().key }) { slots ->
                    SpineRowBoard(slots, settings, onSpineClick, onSpineLongPress)
                }
            }
        }
    }
}

/**
 * Reeden 「全部」 spine overview: category clusters of real upright spines with cream obi
 * label bands (分类名 + N 本) wrapped around their middle, standing on thick shelf boards.
 * Clicking a label band (or any spine in the cluster) opens that category's spine page.
 * Long-pressing a label band offers category management for non-synthetic categories.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SpineCategoryWall(
    groups: List<ShelfCategoryGroup>,
    settings: ShelfSettings,
    onOpenGroup: (ShelfCategoryGroup) -> Unit,
    onRenameCategory: (String) -> Unit,
    onDeleteCategory: (String) -> Unit,
    onMoveCategory: (String, Boolean) -> Unit,
    state: LazyListState = rememberLazyListState(),
) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Reed.pageBg)) {
        if (groups.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(32.dp).align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(t("No categories yet"), fontSize = 18.sp, fontWeight = FontWeight.Medium, color = Reed.primaryText)
                Spacer(Modifier.height(8.dp))
                Text(
                    t("Add categories from the ⋯ menu, or switch to flat view."),
                    fontSize = 14.sp,
                    color = Reed.secondaryText,
                    textAlign = TextAlign.Center,
                )
            }
            return@BoxWithConstraints
        }

        val sideMargin = maxOf(settings.horizontalMarginDp, 14).dp
        val availW = maxWidth.value - sideMargin.value * 2
        val boards = remember(groups, availW) {
            SpineShelfLogic.planCategorySpineBoards(groups, availW, clusterGapDp = 8f)
        }
        val totalCount = remember(groups) { groups.sumOf { it.count } }

        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = sideMargin, vertical = 16.dp),
        ) {
            itemsIndexed(boards, key = { index, board -> "cat-board-$index-" + (board.firstOrNull()?.name ?: "") }) { _, clusters ->
                Column(modifier = Modifier.fillMaxWidth().padding(bottom = 26.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize().padding(bottom = 1.dp),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            clusters.forEach { cluster ->
                                val openSelf = {
                                    onOpenGroup(
                                        ShelfCategoryGroup(
                                            name = cluster.name,
                                            books = emptyList(),
                                            isSyntheticUncategorized = cluster.isSyntheticUncategorized,
                                        ),
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .width(cluster.clusterWidthDp.dp)
                                        .height(179.dp),
                                ) {
                                    // Upright spine cluster flush on the board below
                                    Row(
                                        modifier = Modifier
                                            .align(Alignment.BottomStart)
                                            .fillMaxWidth()
                                            .height(170.dp),
                                        verticalAlignment = Alignment.Bottom,
                                    ) {
                                        cluster.previewBooks.forEachIndexed { i, b ->
                                            val w = cluster.previewSpineWidthsDp.getOrElse(i) { 16f }
                                            val h = SpineShelfLogic.spineHeightDp(b, settings.spineSize, settings.spineHeightJitter)
                                                .coerceIn(138f, 168f)
                                            Box(
                                                modifier = Modifier.width(w.dp).height(170.dp),
                                                contentAlignment = Alignment.BottomStart,
                                            ) {
                                                SpineBookCard(
                                                    book = b,
                                                    settings = settings,
                                                    widthDp = w,
                                                    heightDp = h,
                                                    compact = true,
                                                    modifier = Modifier.width(w.dp).height(h.dp),
                                                    onClick = openSelf,
                                                )
                                            }
                                        }
                                    }

                                    // Cream obi label band across the middle of the spines
                                    var bandMenuOpen by remember { mutableStateOf(false) }
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.Center)
                                            .offset(y = (-2).dp)
                                            .fillMaxWidth(),
                                    ) {
                                        Surface(
                                            color = Color(0xFFF6F1E3),
                                            shadowElevation = 3.dp,
                                            tonalElevation = 0.dp,
                                            shape = RoundedCornerShape(0.dp),
                                            border = BorderStroke(0.6.dp, Color(0xFFDCD4BF)),
                                        ) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .combinedClickable(
                                                        onClick = openSelf,
                                                        onLongClick = {
                                                            if (!cluster.isSyntheticUncategorized) bandMenuOpen = true
                                                        },
                                                    )
                                                    .padding(horizontal = 3.dp, vertical = 3.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                            ) {
                                                Text(
                                                    text = cluster.name,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = Color(0xFF26221D),
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    overflow = TextOverflow.Ellipsis,
                                                    textAlign = TextAlign.Center,
                                                )
                                                Spacer(Modifier.height(1.dp))
                                                Text(
                                                    text = t("{count} volumes").replace("{count}", cluster.count.toString()),
                                                    fontSize = 10.sp,
                                                    color = Color(0xFF6E655B),
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    overflow = TextOverflow.Ellipsis,
                                                    textAlign = TextAlign.Center,
                                                )
                                            }
                                        }
                                        ReedPopupMenu(
                                            expanded = bandMenuOpen,
                                            onDismiss = { bandMenuOpen = false },
                                            alignEnd = false,
                                            anchorTopOffsetDp = 20,
                                            items = listOf(
                                                ReedMenuItem(t("Edit category"), { onRenameCategory(cluster.name) }, icon = R.drawable.ic_r_edit),
                                                ReedMenuItem(t("Move category up"), { onMoveCategory(cluster.name, true) }, icon = R.drawable.ic_r_chevron_up, dividerBefore = true),
                                                ReedMenuItem(t("Move category down"), { onMoveCategory(cluster.name, false) }, icon = R.drawable.ic_r_chevron_down),
                                                ReedMenuItem(t("Delete"), { onDeleteCategory(cluster.name) }, icon = R.drawable.ic_r_trash, danger = true, dividerBefore = true),
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    SpineShelfBoard(settings.spineDepth)
                }
            }

            item(key = "spine-category-wall-total") {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = t("Total {count} books").replace("{count}", totalCount.toString()),
                        fontSize = 16.sp,
                        color = Reed.secondaryText,
                    )
                }
            }
        }
    }
}
