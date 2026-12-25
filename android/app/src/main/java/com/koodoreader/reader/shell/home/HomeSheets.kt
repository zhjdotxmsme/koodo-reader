package com.koodoreader.reader.shell.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koodoreader.feature.stats.ReadingGoal
import com.koodoreader.feature.stats.ReadingGoals
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.StatsPrefs
import com.koodoreader.reader.shell.stats.GoalHistoryStore
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedBackArrow
import com.koodoreader.reader.shell.ui.ReedIcon
import com.koodoreader.reader.shell.ui.ReedSheet
import com.koodoreader.reader.shell.ui.ReedSheetHeader

// ── ReadingGoalSheet (public — also used by the Stats screen) ───────────────────

@Composable
fun ReadingGoalSheet(
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val statsPrefs = remember { StatsPrefs(context) }
    val initial = remember { statsPrefs.loadGoals() }

    var wordsText by remember { mutableStateOf(initial.dailyWords.toString()) }
    var minutesText by remember { mutableStateOf(initial.dailyMinutes.toString()) }
    var yearlyText by remember { mutableStateOf(initial.yearlyBooks.toString()) }

    ReedSheet(onDismiss = onDismiss) {
        ReedSheetHeader(
            title = t("Reading Goals"),
            subtitle = t("Set daily reading goals and build a reading habit"),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            GoalNumberField(
                label = t("Daily words goal"),
                value = wordsText,
                onValueChange = { wordsText = it },
                unitSuffix = null,
                step = 500,
                min = 0,
                max = ReadingGoals.MAX_DAILY_WORDS,
            )
            GoalNumberField(
                label = t("Daily minutes goal"),
                value = minutesText,
                onValueChange = { minutesText = it },
                unitSuffix = t("Minute"),
                step = 5,
                min = 0,
                max = ReadingGoal.MAX_MINUTES,
            )
            GoalNumberField(
                label = t("Yearly books goal"),
                value = yearlyText,
                onValueChange = { yearlyText = it },
                unitSuffix = null,
                step = 1,
                min = 0,
                max = ReadingGoals.MAX_YEARLY_BOOKS,
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(top = 20.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onDismiss) {
                Text(t("Cancel"), fontSize = 16.sp, color = Reed.secondaryText)
            }
            Spacer(Modifier.width(12.dp))
            Button(
                onClick = {
                    val w = if (wordsText.isBlank()) 0 else wordsText.trim().toIntOrNull() ?: 0
                    val m = if (minutesText.isBlank()) 0 else minutesText.trim().toIntOrNull() ?: 0
                    val y = if (yearlyText.isBlank()) 0 else yearlyText.trim().toIntOrNull() ?: 0
                    val savedGoals = ReadingGoals.of(w, m, y)
                    statsPrefs.saveGoals(savedGoals)
                    GoalHistoryStore.recordGoalSnapshot(context, savedGoals, HomeLogic.todayEpochDay())
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(containerColor = Reed.primary),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.height(44.dp),
            ) {
                Text(t("Save"), fontSize = 16.sp, color = Color.White)
            }
        }
    }
}

@Composable
private fun GoalNumberField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    unitSuffix: String?,
    step: Int,
    min: Int,
    max: Int,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = Reed.primaryText,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        OutlinedTextField(
            value = value,
            onValueChange = { raw -> if (raw.length <= 7 && raw.all { ch -> ch.isDigit() }) onValueChange(raw) },
            singleLine = true,
            shape = RoundedCornerShape(8.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 16.sp, color = Reed.primaryText),
            suffix = if (unitSuffix != null) {
                { Text(unitSuffix, fontSize = 14.sp, color = Reed.secondaryText) }
            } else {
                null
            },
            trailingIcon = {
                Column(
                    modifier = Modifier.padding(end = 6.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 28.dp, height = 20.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .clickable {
                                val current = value.toIntOrNull() ?: min
                                val next = (current + step).coerceIn(min, max)
                                onValueChange(next.toString())
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        ReedIcon(R.drawable.ic_r_chevron_up, Modifier.size(16.dp), Reed.secondaryText)
                    }
                    Box(
                        modifier = Modifier
                            .size(width = 28.dp, height = 20.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .clickable {
                                val current = value.toIntOrNull() ?: min
                                val next = (current - step).coerceIn(min, max)
                                onValueChange(next.toString())
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        ReedIcon(R.drawable.ic_r_chevron_down, Modifier.size(16.dp), Reed.secondaryText)
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

// ── Add widget picker sheet ─────────────────────────────────────────────────────

@Composable
internal fun AddWidgetSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { HomePrefs.get(context) }
    val enabled by prefs.widgets.collectAsState()
    var selectedCategory by remember { mutableStateOf<HomeWidgetCategory?>(null) }
    var modeIndex by remember { mutableIntStateOf(0) }

    ReedSheet(onDismiss = onDismiss) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReedBackArrow(onBack = onDismiss)
            Spacer(Modifier.width(6.dp))
            Text(
                text = t("Add widget"),
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = Reed.primaryText,
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            Text(
                text = t("{n} added").replace("{n}", enabled.size.toString()),
                fontSize = 13.sp,
                color = Reed.secondaryText,
            )
        }

        val modes = listOf(t("Add widget"), t("Widget order"))
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            shape = RoundedCornerShape(10.dp),
            color = Reed.trackFill,
        ) {
            Row(modifier = Modifier.padding(3.dp)) {
                modes.forEachIndexed { index, label ->
                    val selected = index == modeIndex
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) Reed.cardBg else Color.Transparent)
                            .clickable { modeIndex = index }
                            .padding(vertical = 8.dp, horizontal = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            fontSize = 14.sp,
                            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                            color = if (selected) Reed.primaryText else Reed.secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        if (modeIndex == 1) {
            Text(
                text = t("Use arrows to reorder Home cards"),
                fontSize = 13.sp,
                color = Reed.secondaryText,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            if (enabled.isEmpty()) {
                HomeEmptyBlock(
                    message = t("No widgets on Home yet"),
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 460.dp)
                        .padding(horizontal = 20.dp),
                    contentPadding = PaddingValues(vertical = 8.dp),
                ) {
                    items(items = enabled, key = { it.name }) { id ->
                        val index = enabled.indexOf(id)
                        val canMoveUp = index > 0
                        val canMoveDown = index in 0 until enabled.size - 1
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Reed.cardBg,
                            border = BorderStroke(1.dp, Reed.cardBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = t(id.labelKey),
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = Reed.primaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = t(id.descKey),
                                        fontSize = 12.sp,
                                        color = Reed.secondaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 2.dp),
                                    )
                                }
                                IconButton(
                                    onClick = { prefs.moveWidget(id, up = true) },
                                    enabled = canMoveUp,
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    ReedIcon(
                                        R.drawable.ic_r_chevron_up,
                                        Modifier.size(22.dp),
                                        if (canMoveUp) Reed.primary else Reed.secondaryText.copy(alpha = 0.35f),
                                    )
                                }
                                IconButton(
                                    onClick = { prefs.moveWidget(id, up = false) },
                                    enabled = canMoveDown,
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    ReedIcon(
                                        R.drawable.ic_r_chevron_down,
                                        Modifier.size(22.dp),
                                        if (canMoveDown) Reed.primary else Reed.secondaryText.copy(alpha = 0.35f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            return@ReedSheet
        }

        val categories: List<Pair<String, HomeWidgetCategory?>> = listOf(
            t("All") to null,
            t("Book") to HomeWidgetCategory.BOOK,
            t("Data") to HomeWidgetCategory.DATA,
            t("Looking back") to HomeWidgetCategory.REVIEW,
            t("Tools") to HomeWidgetCategory.TOOL,
        )
        val selectedIndex = categories.indexOfFirst { it.second == selectedCategory }.coerceAtLeast(0)

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            shape = RoundedCornerShape(10.dp),
            color = Reed.trackFill,
        ) {
            Row(modifier = Modifier.padding(3.dp)) {
                categories.forEachIndexed { index, pair ->
                    val selected = index == selectedIndex
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) Reed.cardBg else Color.Transparent)
                            .clickable { selectedCategory = pair.second }
                            .padding(vertical = 8.dp, horizontal = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = pair.first,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                            color = if (selected) Reed.primaryText else Reed.secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        val pickerItems = HomeWidgets.PICKER_ORDER.filter { id ->
            selectedCategory == null || id.category == selectedCategory
        }

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp)
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(items = pickerItems, key = { it.name }) { id ->
                WidgetPickerCard(
                    id = id,
                    added = id in enabled,
                    onToggle = { prefs.toggleWidget(id) },
                )
            }
        }
    }
}

@Composable
private fun WidgetPickerCard(id: HomeWidgetId, added: Boolean, onToggle: () -> Unit) {
    Surface(
        onClick = onToggle,
        shape = RoundedCornerShape(14.dp),
        color = Reed.cardBg,
        border = BorderStroke(if (added) 1.5.dp else 1.dp, if (added) Reed.primary else Reed.cardBorder),
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(110.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Reed.pageBg),
                contentAlignment = Alignment.Center,
            ) {
                WidgetPreviewGraphic(id)
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = t(id.labelKey),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = Reed.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = t(id.descKey),
                        fontSize = 13.sp,
                        lineHeight = 17.sp,
                        color = Reed.secondaryText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
                Spacer(Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(if (added) Reed.primary else Reed.chipFill)
                        .clickable(onClick = onToggle),
                    contentAlignment = Alignment.Center,
                ) {
                    ReedIcon(
                        resId = if (added) R.drawable.ic_r_check else R.drawable.ic_r_plus,
                        modifier = Modifier.size(16.dp),
                        tint = if (added) Color.White else Reed.primary,
                    )
                }
            }
        }
    }
}

/** Pure graphic thumbnail preview (no fake numbers or text). */
@Composable
private fun WidgetPreviewGraphic(id: HomeWidgetId) {
    val primary = Reed.primary
    val track = Reed.trackFill
    val cardBg = Reed.cardBg
    val border = Reed.cardBorder
    val beigeA = Color(0xFFE6D6C3)
    val beigeB = Color(0xFFD9C3B0)
    val beigeC = Color(0xFFC8D3D9)
    val beigeD = Color(0xFFDCC8C8)

    @Composable
    fun MiniCoverBar(covers: List<Color>, barCount: Int = 3) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                covers.forEach { c ->
                    Box(Modifier.size(width = 22.dp, height = 31.dp).clip(RoundedCornerShape(2.dp)).background(c))
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(barCount) {
                    Box(Modifier.size(width = 14.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(track))
                }
            }
        }
    }

    @Composable
    fun SkeletonLines(widthFrac: Float = 0.6f) {
        Column(modifier = Modifier.fillMaxWidth(widthFrac)) {
            Box(Modifier.fillMaxWidth(0.85f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(track))
            Spacer(Modifier.height(5.dp))
            Box(Modifier.fillMaxWidth(0.6f).height(5.dp).clip(RoundedCornerShape(3.dp)).background(track))
        }
    }

    when (id) {
        HomeWidgetId.CURRENTLY_READING, HomeWidgetId.KEEP_LISTENING -> {
            Surface(shape = RoundedCornerShape(8.dp), color = cardBg, border = BorderStroke(1.dp, border)) {
                Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(width = 26.dp, height = 36.dp).clip(RoundedCornerShape(3.dp)).background(beigeB))
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Box(Modifier.width(56.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(track))
                        Spacer(Modifier.height(4.dp))
                        Box(Modifier.width(40.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(track))
                        Spacer(Modifier.height(8.dp))
                        Box(Modifier.width(64.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(primary))
                    }
                }
            }
        }
        HomeWidgetId.TODAY_GOAL -> {
            Canvas(Modifier.size(width = 110.dp, height = 62.dp)) {
                val strokeW = 6.dp.toPx()
                val r = minOf(size.width * 0.44f, size.height - strokeW)
                val topLeft = Offset((size.width - 2f * r) / 2f, size.height - r - strokeW / 2f)
                val arcSize = Size(2f * r, 2f * r)
                drawArc(color = track, startAngle = 180f, sweepAngle = 180f, useCenter = false, topLeft = topLeft, size = arcSize, style = Stroke(strokeW, cap = StrokeCap.Round))
                drawArc(color = primary, startAngle = 180f, sweepAngle = 112f, useCenter = false, topLeft = topLeft, size = arcSize, style = Stroke(strokeW, cap = StrokeCap.Round))
            }
        }
        HomeWidgetId.WEEK_STATS -> {
            val heights = listOf(14, 28, 20, 38, 24, 34, 12)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
                heights.forEach { h ->
                    Box(Modifier.size(width = 11.dp, height = h.dp).clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)).background(primary))
                }
            }
        }
        HomeWidgetId.TOTAL_READING, HomeWidgetId.SHELF_OVERVIEW -> {
            Column(modifier = Modifier.width(116.dp)) {
                Box(Modifier.width(46.dp).height(12.dp).clip(RoundedCornerShape(4.dp)).background(primary.copy(alpha = 0.75f)))
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))) {
                    Box(Modifier.weight(2f).height(6.dp).background(primary))
                    Box(Modifier.weight(1f).height(6.dp).background(primary.copy(alpha = 0.4f)))
                    Box(Modifier.weight(2f).height(6.dp).background(track))
                }
            }
        }
        HomeWidgetId.RANDOM_PICK, HomeWidgetId.NEW_BOOKS, HomeWidgetId.MONTH_FINISHED ->
            MiniCoverBar(listOf(beigeA, beigeC, beigeB, beigeD))
        HomeWidgetId.YEAR_FINISHED -> {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(beigeB, beigeA, beigeC, beigeD, beigeA).forEach { c ->
                        Box(Modifier.size(width = 20.dp, height = 28.dp).clip(RoundedCornerShape(2.dp)).background(c))
                    }
                }
                Box(Modifier.width(126.dp).height(2.dp).background(track))
            }
        }
        HomeWidgetId.ALMOST_FINISHED, HomeWidgetId.LONG_UNREAD, HomeWidgetId.NEXT_TO_READ -> {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(2) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(width = 18.dp, height = 25.dp).clip(RoundedCornerShape(2.dp)).background(beigeA))
                        Spacer(Modifier.width(8.dp))
                        SkeletonLines(0.55f)
                        Spacer(Modifier.width(8.dp))
                        Box(Modifier.size(16.dp).clip(CircleShape).background(primary.copy(alpha = 0.7f)))
                    }
                }
            }
        }
        HomeWidgetId.READING_CALENDAR -> {
            val shades = listOf(track, primary.copy(alpha = 0.25f), primary.copy(alpha = 0.55f), primary)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                repeat(5) { r ->
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        repeat(10) { c ->
                            val idx = (r * 7 + c * 3 + (r + c) % 3) % shades.size
                            Box(Modifier.size(8.dp).clip(RoundedCornerShape(1.5.dp)).background(shades[idx]))
                        }
                    }
                }
            }
        }
        HomeWidgetId.QUOTE_REVIEW -> {
            Row(Modifier.width(118.dp).height(40.dp)) {
                Box(Modifier.width(3.dp).height(40.dp).clip(RoundedCornerShape(2.dp)).background(primary))
                Spacer(Modifier.width(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.width(88.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(track))
                    Box(Modifier.width(100.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(track))
                    Box(Modifier.width(58.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(track))
                }
            }
        }
        HomeWidgetId.WORD_CARD -> {
            Box(
                Modifier
                    .size(width = 120.dp, height = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(primary.copy(alpha = 0.10f))
                    .padding(10.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.width(52.dp).height(10.dp).clip(RoundedCornerShape(4.dp)).background(primary))
                    Box(Modifier.width(94.dp).height(5.dp).clip(RoundedCornerShape(3.dp)).background(track))
                }
            }
        }
        else -> {
            val iconRes = when (id) {
                HomeWidgetId.ACHIEVEMENT_CARD -> R.drawable.ic_r_trophy
                HomeWidgetId.ON_THIS_DAY -> R.drawable.ic_r_calendar
                HomeWidgetId.READING_TIMER -> R.drawable.ic_r_timer
                HomeWidgetId.REPORT_BANNER -> R.drawable.ic_r_trophy
                else -> R.drawable.ic_r_layout_grid
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    ReedIcon(iconRes, Modifier.size(20.dp), primary)
                }
                Spacer(Modifier.width(8.dp))
                SkeletonLines(0.45f)
            }
        }
    }
}
