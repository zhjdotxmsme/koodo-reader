package com.koodoreader.reader.shell.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.core.designsystem.ColorTokens
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.CoverState
import com.koodoreader.reader.shell.rememberCoverState
import com.koodoreader.reader.shell.t
import androidx.compose.foundation.Image
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.sin

/** Shared Reeden-like palette helpers bound to the active MaterialTheme. */
object Reed {
    val cardRadius = 12.dp
    val searchRadius = 28.dp

    val cardBorder: Color
        @Composable get() = MaterialTheme.colorScheme.outlineVariant

    val pageBg: Color
        @Composable get() = MaterialTheme.colorScheme.background

    val cardBg: Color
        @Composable get() = MaterialTheme.colorScheme.surfaceContainerLowest

    val chipFill: Color
        @Composable get() = MaterialTheme.colorScheme.surfaceContainerLow

    val trackFill: Color
        @Composable get() = MaterialTheme.colorScheme.surfaceContainer

    val primary: Color
        @Composable get() = MaterialTheme.colorScheme.primary

    val secondaryText: Color
        @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant

    val primaryText: Color
        @Composable get() = MaterialTheme.colorScheme.onSurface

    val danger: Color
        @Composable get() =
            if (MaterialTheme.colorScheme.background.luminance() < 0.5f) Color(0xFFFF8A90)
            else Color(0xFFC84B52)
}

@Composable
fun ReedIcon(
    resId: Int,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
) {
    Icon(
        painter = painterResource(resId),
        contentDescription = null,
        modifier = modifier,
        tint = tint,
    )
}

@Composable
fun ReedBackArrow(onBack: () -> Unit) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(onClick = onBack),
        contentAlignment = Alignment.Center,
    ) {
        ReedIcon(R.drawable.ic_r_arrow_left, Modifier.size(26.dp), Reed.primaryText)
    }
}

@Composable
fun ReedChevron(modifier: Modifier = Modifier) {
    ReedIcon(R.drawable.ic_r_chevron_right, modifier.size(20.dp), Reed.secondaryText)
}

@Composable
fun ReedMoreButton(onClick: () -> Unit, circle: Boolean = false, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        ReedIcon(
            resId = if (circle) R.drawable.ic_r_more_circle else R.drawable.ic_r_more_h,
            modifier = Modifier.size(if (circle) 28.dp else 24.dp),
            tint = Reed.primaryText,
        )
    }
}

@Composable
fun ReedIconButton(resId: Int, onClick: () -> Unit, tint: Color = Reed.primaryText, iconSize: androidx.compose.ui.unit.Dp = 26.dp) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        ReedIcon(resId, Modifier.size(iconSize), tint)
    }
}

/** Big Reeden-style page header (书架 / 首页 / 我的 / 我的笔记 / 阅读统计). */
@Composable
fun ReedHeader(
    title: String,
    modifier: Modifier = Modifier,
    titleTrailing: (@Composable RowScope.() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            fontSize = 30.sp,
            fontWeight = FontWeight.Bold,
            color = Reed.primaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        titleTrailing?.invoke(this)
        Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

/** Drill-down page header with back arrow and bold title. */
@Composable
fun ReedBackBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(60.dp)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ReedBackArrow(onBack)
        Spacer(Modifier.width(6.dp))
        Text(
            text = title,
            fontSize = 23.sp,
            fontWeight = FontWeight.Bold,
            color = Reed.primaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        actions()
    }
}

/** Rounded white card with 1dp lavender-grey outline and 0 shadow. */
@Composable
fun ReedCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(Reed.cardRadius)
    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = Reed.cardBg,
            contentColor = Reed.primaryText,
            border = BorderStroke(1.dp, Reed.cardBorder),
            shadowElevation = 0.dp,
            tonalElevation = 0.dp,
        ) { Column(content = content) }
    } else {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = Reed.cardBg,
            contentColor = Reed.primaryText,
            border = BorderStroke(1.dp, Reed.cardBorder),
            shadowElevation = 0.dp,
            tonalElevation = 0.dp,
        ) { Column(content = content) }
    }
}

/** Small grey section caption above a card, matching Reeden's settings groups. */
@Composable
fun ReedSection(
    title: String?,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        if (!title.isNullOrBlank()) {
            Text(
                text = title,
                fontSize = 14.sp,
                color = Reed.secondaryText,
                modifier = Modifier.padding(start = 4.dp, bottom = 8.dp, top = 2.dp),
            )
        }
        ReedCard(content = content)
    }
}

@Composable
fun ReedDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier,
        color = Reed.cardBorder.copy(alpha = 0.75f),
        thickness = 0.7.dp,
    )
}

@Composable
fun ReedSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White,
            checkedTrackColor = Reed.primary,
            checkedBorderColor = Color.Transparent,
            uncheckedThumbColor = Color.White,
            uncheckedTrackColor = Reed.trackFill,
            uncheckedBorderColor = Reed.cardBorder,
        ),
    )
}

@Composable
fun ReedStepper(
    value: Int,
    onChange: (Int) -> Unit,
    min: Int = 0,
    max: Int = 99,
    step: Int = 1,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val decEnabled = value - step >= min
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(Reed.chipFill)
                .clickable(enabled = decEnabled) { onChange((value - step).coerceIn(min, max)) },
            contentAlignment = Alignment.Center,
        ) {
            ReedIcon(R.drawable.ic_r_minus, Modifier.size(16.dp), if (decEnabled) Reed.primaryText else Reed.secondaryText.copy(alpha = 0.4f))
        }
        Text(
            text = "$value",
            fontSize = 17.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            color = Reed.primaryText,
            modifier = Modifier.widthIn(min = 36.dp),
        )
        val incEnabled = value + step <= max
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(Reed.chipFill)
                .clickable(enabled = incEnabled) { onChange((value + step).coerceIn(min, max)) },
            contentAlignment = Alignment.Center,
        ) {
            ReedIcon(R.drawable.ic_r_plus, Modifier.size(16.dp), if (incEnabled) Reed.primaryText else Reed.secondaryText.copy(alpha = 0.4f))
        }
    }
}

/**
 * One settings row inside a [ReedCard]: optional leading line icon, bold/medium
 * title, grey subtitle, trailing value + chevron or custom trailing (Switch/Stepper).
 */
@Composable
fun ReedRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: Int? = null,
    value: String? = null,
    onClick: (() -> Unit)? = null,
    showChevron: Boolean = onClick != null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            ReedIcon(icon, Modifier.size(23.dp), Reed.primaryText)
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Reed.primaryText)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = Reed.secondaryText,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
        }
        if (!value.isNullOrBlank()) {
            Spacer(Modifier.width(10.dp))
            Text(value, fontSize = 15.sp, color = Reed.secondaryText, maxLines = 1)
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
        if (showChevron) {
            Spacer(Modifier.width(2.dp))
            ReedChevron()
        }
    }
}

/** Capsule search bar on a light lavender fill with no outline. */
@Composable
fun ReedSearchBar(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Reed.searchRadius),
        color = Reed.chipFill,
        shadowElevation = 0.dp,
        tonalElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReedIcon(R.drawable.ic_r_search, Modifier.size(24.dp), Reed.secondaryText)
            Spacer(Modifier.width(12.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        fontSize = 16.sp,
                        color = Reed.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 16.sp, color = Reed.primaryText),
                    cursorBrush = SolidColor(Reed.primary),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (value.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .clickable { onValueChange("") },
                    contentAlignment = Alignment.Center,
                ) {
                    ReedIcon(R.drawable.ic_r_close, Modifier.size(18.dp), Reed.secondaryText)
                }
            }
            trailing?.invoke(this)
        }
    }
}

/** Lavender-track segmented control (书架设置: 网格/流式/列表/书脊, 阅读统计: 日/周/月/年/总). */
@Composable
fun ReedSegmented(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = Reed.trackFill,
        shadowElevation = 0.dp,
        tonalElevation = 0.dp,
    ) {
        Row(modifier = Modifier.padding(4.dp)) {
            options.forEachIndexed { index, label ->
                val selected = index == selectedIndex
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (selected) Reed.cardBg else Color.Transparent)
                        .clickable { onSelect(index) }
                        .padding(vertical = 10.dp, horizontal = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        fontSize = 15.sp,
                        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                        color = if (selected) Reed.primaryText else Reed.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Solid purple selected chips (笔记: 全部/划线/书签) or tag capsules with border. */
@Composable
fun ReedChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: Int? = null,
    trailingText: String? = null,
    capsuleBorder: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(if (capsuleBorder) 12.dp else 8.dp)
    val bg = if (selected) Reed.primary else Reed.chipFill
    val fg = if (selected) MaterialTheme.colorScheme.onPrimary else Reed.primaryText
    val subFg = if (selected) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f) else Reed.secondaryText
    @OptIn(ExperimentalFoundationApi::class)
    Surface(
        modifier = modifier,
        shape = shape,
        color = bg,
        border = if (capsuleBorder && !selected) BorderStroke(1.dp, Reed.cardBorder) else null,
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = if (capsuleBorder) 12.dp else 16.dp, vertical = if (capsuleBorder) 9.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                ReedIcon(icon, Modifier.size(19.dp), subFg)
                Spacer(Modifier.width(6.dp))
            }
            Text(label, fontSize = if (capsuleBorder) 15.sp else 16.sp, color = fg, maxLines = 1)
            if (!trailingText.isNullOrBlank()) {
                Spacer(Modifier.width(12.dp))
                Text(trailingText, fontSize = 13.sp, color = subFg, maxLines = 1)
            }
        }
    }
}

@Composable
fun ReedChipRow(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        options.forEachIndexed { index, label ->
            ReedChip(label, index == selectedIndex, { onSelect(index) })
        }
    }
}

/** Purple-underline text tabs (书架分类栏, 我的阅读: 全部/在读/搁置/读完). */
@Composable
fun ReedUnderlineTabs(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 18.sp,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        labels.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onSelect(index) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    text = label,
                    fontSize = fontSize,
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                    color = if (selected) Reed.primaryText else Reed.secondaryText,
                    maxLines = 1,
                    softWrap = false,
                )
                Spacer(Modifier.height(5.dp))
                Box(
                    modifier = Modifier
                        .width(if (selected) 28.dp else 0.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (selected) Reed.primary else Color.Transparent),
                )
            }
        }
    }
}

// ── Floating menus ──────────────────────────────────────────────────────────

data class ReedMenuItem(
    val label: String,
    val onClick: () -> Unit,
    val icon: Int? = null,
    val danger: Boolean = false,
    val checked: Boolean? = null,
    val trailing: String? = null,
    val chevron: Boolean = false,
    val dividerBefore: Boolean = false,
    val enabled: Boolean = true,
)

/**
 * Reeden's floating rounded menu (white card, 1dp border, thin icons, dividers).
 * Place inside a [Box] together with its trigger; [anchorTopOffsetDp] pushes the
 * menu below the trigger button.
 */
@Composable
fun BoxScope.ReedPopupMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    items: List<ReedMenuItem>,
    alignEnd: Boolean = true,
    anchorTopOffsetDp: Int = 44,
) {
    if (!expanded) return
    val density = LocalDensity.current
    val offsetY = with(density) { anchorTopOffsetDp.dp.roundToPx() }
    val gapPx = with(density) { 4.dp.roundToPx() }
    val marginPx = with(density) { 8.dp.roundToPx() }
    val positionProvider = remember(alignEnd, offsetY, gapPx, marginPx) {
        object : androidx.compose.ui.window.PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: androidx.compose.ui.unit.IntRect,
                windowSize: androidx.compose.ui.unit.IntSize,
                layoutDirection: androidx.compose.ui.unit.LayoutDirection,
                popupContentSize: androidx.compose.ui.unit.IntSize,
            ): androidx.compose.ui.unit.IntOffset {
                val rawX = if (alignEnd) anchorBounds.right - popupContentSize.width - gapPx else anchorBounds.left + gapPx
                val x = rawX.coerceIn(marginPx, (windowSize.width - popupContentSize.width - marginPx).coerceAtLeast(marginPx))
                val belowY = anchorBounds.top + offsetY
                val aboveY = anchorBounds.top - popupContentSize.height - gapPx
                val maxTop = (windowSize.height - popupContentSize.height - marginPx).coerceAtLeast(marginPx)
                val y = if (belowY + popupContentSize.height <= windowSize.height - marginPx || belowY <= marginPx) {
                    belowY.coerceIn(marginPx, maxTop)
                } else {
                    aboveY.coerceIn(marginPx, maxTop)
                }
                return androidx.compose.ui.unit.IntOffset(x, y)
            }
        }
    }
    val bg = Reed.cardBg
    val maxMenuHeight = minOf(500.dp, (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp - 120.dp).coerceAtLeast(180.dp))
    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        Surface(
            modifier = Modifier
                .widthIn(min = 208.dp, max = 252.dp)
                .padding(horizontal = 6.dp),
            shape = RoundedCornerShape(14.dp),
            color = bg,
            shadowElevation = 10.dp,
            border = BorderStroke(1.dp, Reed.cardBorder),
        ) {
            Column(
                modifier = Modifier
                    .heightIn(max = maxMenuHeight)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 6.dp),
            ) {
                items.forEach { item ->
                    if (item.dividerBefore) {
                        ReedDivider(Modifier.padding(vertical = 4.dp))
                    }
                    val fg = when {
                        !item.enabled -> Reed.secondaryText.copy(alpha = 0.45f)
                        item.danger -> Reed.danger
                        else -> Reed.primaryText
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = item.enabled) {
                                onDismiss()
                                item.onClick()
                            }
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (item.icon != null) {
                            ReedIcon(item.icon, Modifier.size(20.dp), if (item.danger) Reed.danger else Reed.primaryText)
                            Spacer(Modifier.width(12.dp))
                        }
                        Text(
                            text = item.label,
                            fontSize = 16.sp,
                            color = fg,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (item.checked == true) {
                            ReedIcon(R.drawable.ic_r_check, Modifier.size(20.dp), Reed.primary)
                        }
                        if (!item.trailing.isNullOrBlank()) {
                            Spacer(Modifier.width(10.dp))
                            Text(item.trailing, fontSize = 14.sp, color = Reed.secondaryText)
                        }
                        if (item.chevron) {
                            Spacer(Modifier.width(4.dp))
                            ReedChevron()
                        }
                    }
                }
            }
        }
    }
}

/** Anchored dropdown menu using Material3 DropdownMenu styled as a Reeden card. */
@Composable
fun ReedDropdownMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    items: List<ReedMenuItem>,
) {
    if (!expanded) return
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Reed.cardBg)
            .border(1.dp, Reed.cardBorder, RoundedCornerShape(14.dp))
            .widthIn(min = 210.dp, max = 300.dp),
    ) {
        Column(Modifier.background(Reed.cardBg)) {
            items.forEach { item ->
                if (item.dividerBefore) ReedDivider(Modifier.padding(vertical = 4.dp))
                val fg = when {
                    !item.enabled -> Reed.secondaryText.copy(alpha = 0.45f)
                    item.danger -> Reed.danger
                    else -> Reed.primaryText
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = item.enabled) {
                            onDismiss()
                            item.onClick()
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (item.icon != null) {
                        ReedIcon(item.icon, Modifier.size(21.dp), if (item.danger) Reed.danger else Reed.primaryText)
                        Spacer(Modifier.width(12.dp))
                    }
                    Text(item.label, fontSize = 15.sp, color = fg, modifier = Modifier.weight(1f), maxLines = 1)
                    if (item.checked == true) ReedIcon(R.drawable.ic_r_check, Modifier.size(18.dp), Reed.primary)
                    if (item.chevron) ReedChevron()
                }
            }
        }
    }
}

// ── Bottom sheets ───────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReedSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Reed.pageBg,
        contentColor = Reed.primaryText,
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
        dragHandle = {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .width(38.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(Reed.secondaryText.copy(alpha = 0.32f)),
                )
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .padding(bottom = 18.dp),
            content = content,
        )
    }
}

@Composable
fun ReedSheetHeader(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Reed.primaryText)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    fontSize = 14.sp,
                    color = Reed.secondaryText,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        trailing?.invoke(this)
    }
}

/** Reusable scrollable middle section for settings sheets. */
@Composable
fun ReedSheetScrollContent(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = 560.dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        content = content,
    )
}

// ── Covers ──────────────────────────────────────────────────────────────────

/** Deterministic cover (or placeholder) with rounded corners and optional spine sheen. */
@Composable
fun ReedCover(
    book: BookEntity,
    modifier: Modifier = Modifier,
    cornerDp: Int = 6,
    showSpineSheen: Boolean = false,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val context = LocalContext.current
    val cacheKey = "${book.key}:${book.cover?.hashCode() ?: 0}"
    val initialBmp = remember(cacheKey) { com.koodoreader.reader.shell.CoverBitmapCache.peek(cacheKey) }
    val bmpState = androidx.compose.runtime.produceState<android.graphics.Bitmap?>(
        initialValue = initialBmp,
        key1 = cacheKey,
    ) {
        value = com.koodoreader.reader.shell.CoverBitmapCache.load(context, book.key, book.cover, cacheKey)
    }

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        val bmp = bmpState.value
        if (bmp != null) {
            Image(
                painter = androidx.compose.ui.graphics.painter.BitmapPainter(bmp.asImageBitmap()),
                contentDescription = book.name,
                contentScale = contentScale,
                modifier = Modifier
                    .matchParentSize()
                    .clip(RoundedCornerShape(cornerDp.dp)),
            )
        } else {
            val palette = ColorTokens.COVER_PLACEHOLDERS
            val colorIndex = (book.key.hashCode() and 0x7FFFFFFF) % palette.size
            val placeholderBg = Color(palette[colorIndex].toInt())
            Surface(
                modifier = Modifier
                    .matchParentSize()
                    .clip(RoundedCornerShape(cornerDp.dp)),
                color = placeholderBg,
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(6.dp)) {
                    Text(
                        text = book.name.orEmpty().take(2),
                        color = coverPlaceholderTextColor(placeholderBg),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (showSpineSheen) {
            Box(
                Modifier
                    .matchParentSize()
                    .clip(RoundedCornerShape(cornerDp.dp)),
            ) {
                Box(
                    Modifier
                        .width(9.dp)
                        .fillMaxWidth(0.06f)
                        .heightIn(max = 600.dp)
                        .background(Color.Black.copy(alpha = 0.10f))
                )
            }
        }
    }
}

// ── Note card wavy underline text with inline 展开/收起 ─────────────────────

/**
 * Note excerpt with a Reeden-like wavy underline under the excerpt portion and
 * a themed-colour 「展开 / 收起」 suffix when the text actually overflows
 * [collapsedLines] (3) lines at the current layout width — never a hard-coded
 * character-count threshold.
 */
@Composable
fun ReedNoteExcerpt(
    text: String,
    modifier: Modifier = Modifier,
    underlineColor: Color = Color(0xFFD79B52),
    expanded: Boolean = false,
    onExpandedChange: (Boolean) -> Unit = {},
    onClick: () -> Unit = {},
    fontSize: TextUnit = 18.sp,
) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val accent = Reed.primary
    // null = measure the plain `text` first to learn line-3 end and whether it overflows.
    var collapsedLen by remember(text) { mutableStateOf<Int?>(null) }
    var isCollapsible by remember(text) { mutableStateOf(true) }
    var measuredWidthPx by remember(text) { mutableStateOf(0) }

    val expandLabel = t("Expand")
    val collapseLabel = t("Collapse")
    val measuringInitial = !expanded && collapsedLen == null
    val displayBody: String = when {
        expanded || collapsedLen == null || !isCollapsible -> text
        else -> com.koodoreader.core.common.Utf16Clusters
            .takeSafe(text, collapsedLen!!.coerceIn(0, text.length))
            .trimEnd()
    }
    val showCollapsedSuffix = !expanded && isCollapsible && collapsedLen != null
    val annotated = buildAnnotatedString {
        append(displayBody)
        if (showCollapsedSuffix) {
            append("…")
            withStyle(SpanStyle(color = accent)) { append(" $expandLabel") }
        }
        if (expanded && isCollapsible) {
            withStyle(SpanStyle(color = accent)) { append(" $collapseLabel") }
        }
    }
    val underlinedCharEnd = displayBody.length.coerceAtMost(annotated.length)

    Box(
        modifier = modifier
            .pointerInput(expanded, text, annotated.length, underlinedCharEnd, showCollapsedSuffix) {
                detectTapGestures { pos ->
                    val r = layout
                    val charOffset = r?.getOffsetForPosition(pos) ?: -1
                    when {
                        showCollapsedSuffix && charOffset >= underlinedCharEnd -> onExpandedChange(true)
                        expanded && isCollapsible && charOffset >= text.length -> onExpandedChange(false)
                        else -> onClick()
                    }
                }
            },
    ) {
        val result = layout
        Canvas(modifier = Modifier.matchParentSize()) {
            val r = result ?: return@Canvas
            if (r.lineCount == 0 || r.layoutInput.text.isEmpty()) return@Canvas
            val pathStroke = 1.3.dp.toPx()
            val amplitude = 1.1.dp.toPx()
            val wavelength = 11.dp.toPx()
            val stepPx = 2.dp.toPx()
            val safeChar = (underlinedCharEnd - 1).coerceIn(0, r.layoutInput.text.lastIndex)
            val lastLine = r.getLineForOffset(safeChar).coerceAtMost(if (expanded) r.lineCount - 1 else minOf(2, r.lineCount - 1))
            for (line in 0..lastLine) {
                val l = r.getLineLeft(line)
                val rightEdge = r.getLineRight(line)
                val rr = if (line == lastLine) {
                    minOf(r.getHorizontalPosition(underlinedCharEnd.coerceIn(0, r.layoutInput.text.length), true), rightEdge)
                } else {
                    rightEdge
                }
                if (rr <= l + 4f) continue
                val baseline = r.getLineBottom(line) - (r.getLineBottom(0) - r.firstBaseline)
                val yBase = baseline + 3.5.dp.toPx()
                var x = l
                while (x < rr - stepPx) {
                    val y1 = yBase + amplitude * sin(((x - l) / wavelength) * 2 * Math.PI).toFloat()
                    val y2 = yBase + amplitude * sin(((x + stepPx - l) / wavelength) * 2 * Math.PI).toFloat()
                    drawLine(underlineColor, Offset(x, y1), Offset(x + stepPx, y2), strokeWidth = pathStroke)
                    x += stepPx
                }
            }
        }
        Text(
            text = annotated,
            fontSize = fontSize,
            lineHeight = (fontSize.value * 1.55f).sp,
            color = Reed.primaryText,
            maxLines = if (expanded) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Clip,
            onTextLayout = { r ->
                layout = r
                val w = r.size.width
                if (w > 0 && w != measuredWidthPx) {
                    measuredWidthPx = w
                    // Width changed (resize / rotation / foldable hinge): recompute
                    // from the plain full text at the new width.
                    if (collapsedLen != null) {
                        collapsedLen = null
                        return@Text
                    }
                }
                if (expanded) return@Text
                val overflows = r.lineCount > 3 || r.hasVisualOverflow
                val cur = collapsedLen
                if (cur == null) {
                    isCollapsible = overflows
                    if (overflows) {
                        val targetLine = minOf(2, r.lineCount - 1).coerceAtLeast(0)
                        val lineEnd = r.getLineEnd(targetLine, visibleEnd = false).coerceIn(0, text.length)
                        collapsedLen = initialCollapsedLenForLine(text.length, lineEnd, expandLabel.length)
                    }
                } else if (isCollapsible && overflows) {
                    val next = nextCollapsedLen(cur, maxOf(4, r.lineCount), 3, minLen = 1)
                    if (next != cur) collapsedLen = next
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Dark ink used on brighter placeholder covers; contrast-verified in `ReedenUiLogicTest`. */
internal val COVER_PLACEHOLDER_DARK_INK: Color = Color(0xFF1C1522)

/**
 * Chooses white or [COVER_PLACEHOLDER_DARK_INK] on [background], whichever has the
 * higher WCAG contrast ratio. All 6 `ColorTokens.COVER_PLACEHOLDERS` swatches reach
 * ≥ 4.5:1 (the previous hard-coded white was 3.81:1 on `#6B8E23`).
 */
fun coverPlaceholderTextColor(background: Color): Color {
    val lum = background.luminance()
    val darkLum = COVER_PLACEHOLDER_DARK_INK.luminance()
    val whiteRatio = 1.05f / (lum + 0.05f)
    val darkRatio = (lum + 0.05f) / (darkLum + 0.05f)
    return if (darkRatio > whiteRatio) COVER_PLACEHOLDER_DARK_INK else Color.White
}

/** WCAG 2.x contrast ratio between two colours. Pure JVM-testable. */
fun contrastRatioOf(foreground: Color, background: Color): Float {
    val a = foreground.luminance()
    val b = background.luminance()
    val lighter = maxOf(a, b)
    val darker = minOf(a, b)
    return (lighter + 0.05f) / (darker + 0.05f)
}

/**
 * Conservative starting character count for line 3 when reserving room for the
 * inline `… Expand` suffix (`lineEnd` is line 3's end offset in the plain text).
 */
fun initialCollapsedLenForLine(textLength: Int, lineEnd: Int, expandLabelLength: Int): Int {
    if (textLength <= 0) return 0
    // Ellipsis + space + label roughly occupies ~half its character count in CJK
    // columns and full in Latin columns; reserve generously then refine via layout.
    val reserve = (expandLabelLength * 0.8f).toInt() + 3
    return (lineEnd - reserve).coerceIn(1, textLength)
}

/**
 * Pure monotone convergence step for collapsed excerpt length: keeps [current]
 * when [lineCount] fits in [maxLines], otherwise shrinks toward [minLen] by a
 * small bounded step (1..6 chars) so it lands near the exact line-3 capacity and
 * always terminates in finitely many steps (never increases, bounded below).
 */
fun nextCollapsedLen(current: Int, lineCount: Int, maxLines: Int, minLen: Int): Int {
    val safeCurrent = current.coerceAtLeast(0)
    val safeMin = minLen.coerceIn(0, safeCurrent)
    if (lineCount <= maxLines || safeCurrent <= safeMin) return safeCurrent
    val step = maxOf(1, minOf(6, (safeCurrent - safeMin + 1) / 8))
    return (safeCurrent - step).coerceAtLeast(safeMin)
}

/** Formats epoch millis as `yy/MM/dd HH:mm` (matches Reeden note timestamps). */
fun formatNoteTime(epochMillis: Long?): String {
    if (epochMillis == null || epochMillis <= 0L) return ""
    val sdf = java.text.SimpleDateFormat("yy/MM/dd HH:mm", java.util.Locale.getDefault())
    return sdf.format(java.util.Date(epochMillis))
}

/** Best-effort timestamp for a NoteListItem: parse date or millisecond key. */
fun noteTimestampOrNull(date: String?, key: String): Long? {
    key.toLongOrNull()?.let { if (it > 1_000_000_000_000L) return it }
    if (!date.isNullOrBlank()) {
        val patterns = listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy-MM-dd", "yyyy/M/d")
        for (p in patterns) {
            runCatching {
                return java.text.SimpleDateFormat(p, java.util.Locale.US)
                    .parse(date.trim())?.time
            }
        }
        Regex(""""year"\s*:\s*(\d+)""").find(date)?.let { y ->
            val m = Regex(""""month"\s*:\s*(\d+)""").find(date)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            val d = Regex(""""day"\s*:\s*(\d+)""").find(date)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            return runCatching {
                java.util.Calendar.getInstance().apply {
                    set(y.groupValues[1].toInt(), (m - 1).coerceIn(0, 11), d.coerceIn(1, 31), 12, 0, 0)
                }.timeInMillis
            }.getOrNull()
        }
    }
    return null
}

/**
 * Compact count label for Chinese-style or western labels.
 *
 * Chinese (`isChinese = true`): `万` / `亿` (desktop style, e.g. `2.0万`).
 * Non-Chinese: `K` / `M` / `B` (e.g. `1.2K`, `12.3K`, `2M`, `3.4B`), no `.0` tail.
 * Pure JVM function (not @Composable), so share sheets and non-Compose callers
 * can use it too; Composables should pass `isChinese` from the current i18n locale.
 */
fun formatCompactCount(
    value: Long,
    isChinese: Boolean = java.util.Locale.getDefault().language.equals("zh", ignoreCase = true),
): String {
    if (isChinese) {
        return when {
            value >= 100_000_000L -> String.format(java.util.Locale.US, "%.1f亿", value / 100_000_000.0)
            value >= 10_000L -> String.format(java.util.Locale.US, "%.1f万", value / 10_000.0)
            else -> value.toString()
        }
    }
    val mag = if (value == Long.MIN_VALUE) Long.MAX_VALUE else kotlin.math.abs(value)
    fun fmt(divisor: Double, unit: String): String {
        val s = String.format(java.util.Locale.US, "%.1f", value / divisor)
        val num = if (s.endsWith(".0")) s.dropLast(2) else s
        return num + unit
    }
    return when {
        mag >= 1_000_000_000L -> fmt(1_000_000_000.0, "B")
        mag >= 1_000_000L -> fmt(1_000_000.0, "M")
        mag >= 1_000L -> fmt(1_000.0, "K")
        else -> value.toString()
    }
}

/** Human duration: "2 小时 45 分钟", "15 分钟", "28 秒". Uses t() labels for i18n. */
fun formatDurationParts(seconds: Long): Triple<Long, Long, Long> {
    val s = seconds.coerceAtLeast(0L)
    return Triple(s / 3600L, (s % 3600L) / 60L, s % 60L)
}
