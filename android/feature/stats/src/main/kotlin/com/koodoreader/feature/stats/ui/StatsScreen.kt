// feature/stats — Compose UI: the native /stats screen (desktop parity).
//
// Desktop reference: src/pages/stats/{component.tsx,stats.css}. Layout, colour
// tokens, chart behaviour and heatmap geometry are ported 1:1; the numbers come
// from StatsAggregator (pure, unit-tested), the strings from the shell's
// desktop-parity translator.
//
// Composition contract (keeps the module dependency-free — :app depends on
// features, never the other way round):
//   StatsScreen(state, t = { key -> LocalI18n.t(key) }, onClose = { nav.popBackStack() })
//
// Strings use the DESKTOP keys ("Reading Stats", "Books read", "Total reading
// time", "Reading streak (days)", "Daily average", "Last 30 Days", "Bar Chart",
// "Line Chart", "Reading Activity", "Reading progress", "Word count") so the
// Android catalogs (verbatim copies of src/assets/locales/*.json, ADR-004)
// translate them without a new key namespace.
package com.koodoreader.feature.stats.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koodoreader.core.ui.theme.KoodoCardShape
import com.koodoreader.core.ui.theme.KoodoShapes
import com.koodoreader.core.ui.theme.LocalKoodoChartColors
import com.koodoreader.feature.stats.DayPoint
import com.koodoreader.feature.stats.HeatmapCell
import com.koodoreader.feature.stats.StatsAggregator
import com.koodoreader.feature.stats.StatsPeriod
import com.koodoreader.feature.stats.StatsRange
import com.koodoreader.feature.stats.StatsSnapshot
import java.text.DateFormatSymbols

/** Desktop palette (`stats.css` + inline colours in component.tsx). */
data class StatsPalette(
    val background: Color,
    val card: Color,
    val text: Color,
    val line: Color,
    val grid: Color,
    val tabActiveBackground: Color,
    val tabActiveText: Color,
    val tabInactiveBackground: Color,
    val tabInactiveText: Color,
    val heatmapEmpty: Color,
    val heatmap: List<Color>,
)

/**
 * Theme-derived colours for the stats screen.
 *
 * This struct used to carry 22 hard-coded literals in two hand-written light and
 * dark sets (`StatsPalette.of(dark)`). It is now a BINDING: every value comes
 * from the shell theme (`MaterialTheme.colorScheme`) or from the design system's
 * chart tokens (`LocalKoodoChartColors`). Nothing here decides a colour any
 * more — which is exactly why `darkTheme` no longer needs threading through the
 * API: the theme already knows.
 *
 * Kept as a struct (instead of inlining `MaterialTheme.colorScheme` at ~40 call
 * sites) so this stays a re-homing rather than a rewrite of a 400-line screen.
 *
 * Chart colours deliberately do NOT come from `ColorScheme`: M3 has no role for
 * "series line" or "heatmap step 3", and overloading e.g. `tertiary` would make
 * the chart change colour for unrelated reasons later.
 */
@Composable
fun statsPalette(): StatsPalette {
    val cs = MaterialTheme.colorScheme
    val chart = LocalKoodoChartColors.current
    return StatsPalette(
        background = cs.background,
        card = cs.surfaceContainerLow,
        text = cs.onSurface,
        line = chart.line,
        grid = chart.grid,
        tabActiveBackground = cs.secondaryContainer,
        tabActiveText = cs.onSecondaryContainer,
        tabInactiveBackground = Color.Transparent,
        tabInactiveText = cs.onSurfaceVariant,
        heatmapEmpty = chart.heatmapEmpty,
        heatmap = chart.heatmap,
    )
}

/** Desktop `getHeatmapColor` + `legendLevels`. */
fun heatmapColor(level: Int, palette: StatsPalette): Color =
    if (level <= 0) palette.heatmapEmpty else palette.heatmap[(level - 1).coerceIn(0, 3)]

@Composable
fun StatsScreen(
    state: StatsUiState,
    modifier: Modifier = Modifier,
    t: (String) -> String = { it },
    onClose: () -> Unit = {},
    onChartTabSelected: (ChartTab) -> Unit = {},
    onRangeSelected: (StatsRange) -> Unit = {},
    onYearSelected: (Int?) -> Unit = {},
    onSharePoster: () -> Unit = {},
    onPeriodSelected: (StatsPeriod) -> Unit = {},
    onMovePeriod: (Int) -> Unit = {},
    /**
     * False when this screen is mounted as a TOP-LEVEL tab (the shell's bottom
     * bar already provides navigation). A close affordance there would be a
     * second, conflicting way out of a screen that is not a drill-down.
     */
    showClose: Boolean = true,
) {
    val palette = statsPalette()
    Surface(modifier = modifier.fillMaxSize(), color = palette.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 24.dp)
                // 竖向滚动：原来是 horizontalScroll——横向滚动容器给子组件
                // 无限最大宽度，HeatmapSection 内层的 horizontalScroll Row
                // (checkScrollableContainerConstraints) 收到 Infinity 直接抛
                // IllegalStateException，统计 tab 一打开就崩。整屏横向滚动
                // 本来也不对（热力图自己已横向滚动），竖向滚动兜住小屏溢出。
                .verticalScroll(rememberScrollState()),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = t("Reading Stats"),
                    color = palette.text,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (showClose) {
                    TextButton(onClick = onClose) {
                        Text(text = "✕", color = palette.text, fontSize = 18.sp)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            PeriodSwitcher(state, palette, t, onPeriodSelected, onMovePeriod)
            Spacer(Modifier.height(12.dp))

            if (state.isLoading) {
                Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                return@Column
            }

            StatCards(state, palette, t)
            Spacer(Modifier.height(12.dp))
            SummaryRow(state, palette, t)
            if (state.goalProgress != null) {
                Spacer(Modifier.height(12.dp))
                GoalCard(state, palette, t, onSharePoster)
            }
            Spacer(Modifier.height(24.dp))
            ChartSection(state, palette, t, onChartTabSelected)
            Spacer(Modifier.height(24.dp))
            DistributionSection(state, palette, t, onRangeSelected)
            Spacer(Modifier.height(24.dp))
            ActivitySection(state, palette, t, onYearSelected)
        }
    }
}

@Composable
private fun StatCards(state: StatsUiState, palette: StatsPalette, t: (String) -> String) {
    val snapshot = state.snapshot
    val period = state.periodSummary
    val cards = listOf(
        snapshot.totalBooks.toString() to t("Books read"),
        StatsAggregator.formatTime(period?.seconds ?: snapshot.totalSeconds) to t("Total reading time"),
        snapshot.longestStreak.toString() to t("Reading streak (days)"),
        StatsAggregator.formatTime(period?.avgDailySeconds ?: snapshot.avgDailySeconds) to t("Daily average"),
    )
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        cards.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { (value, label) ->
                    StatCard(value, label, palette, Modifier.weight(1f))
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        StatCard("${period?.words ?: snapshot.totalWords}", t("Word count"), palette, Modifier.weight(1f))
        StatCard("${snapshot.averageProgress}%", t("Reading progress"), palette, Modifier.weight(1f))
    }
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        StatCard(state.totalNotes.toString(), t("Notes"), palette, Modifier.weight(1f))
        StatCard(state.totalHighlights.toString(), t("Highlights"), palette, Modifier.weight(1f))
    }
}

@Composable
private fun StatCard(
    value: String,
    label: String,
    palette: StatsPalette,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(palette.card, KoodoCardShape)
            .padding(horizontal = 16.dp, vertical = 20.dp),
    ) {
        Text(value, color = palette.text, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(label, color = palette.text.copy(alpha = 0.6f), fontSize = 13.sp)
    }
}

@Composable
private fun ChartSection(
    state: StatsUiState,
    palette: StatsPalette,
    t: (String) -> String,
    onChartTabSelected: (ChartTab) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.card, KoodoCardShape)
            .padding(16.dp),
    ) {
        Text(
            text = if (state.period == StatsPeriod.ALL) t("Last 30 Days") else periodRangeLabel(state, t),
            color = palette.text,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChartTab.entries.forEach { tab ->
                val selected = tab == state.chartTab
                TextButton(
                    onClick = { onChartTabSelected(tab) },
                    modifier = Modifier.background(
                        if (selected) palette.tabActiveBackground else palette.tabInactiveBackground,
                        // Snapped from the previous ad-hoc 20.dp to the scale's
                        // `large`: closest on-scale step (-4dp) and the same one
                        // cards and controls use. An off-scale radius is exactly
                        // what the token layer exists to remove.
                        KoodoShapes.large,
                    ),
                ) {
                    Text(
                        text = t(if (tab == ChartTab.BAR) "Bar Chart" else "Line Chart"),
                        color = if (selected) palette.tabActiveText else palette.tabInactiveText,
                        fontSize = 13.sp,
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        ThirtyDayChart(
            state.periodSummary?.points ?: state.snapshot.last30Days,
            state.chartTab,
            palette,
            Modifier.fillMaxWidth().height(220.dp),
        )
    }
}

/** Desktop `recharts` bar / area-line chart, hand-drawn on a Canvas. */
@Composable
private fun ThirtyDayChart(
    points: List<DayPoint>,
    tab: ChartTab,
    palette: StatsPalette,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer()
    val labelStyle = remember(palette) {
        TextStyle(fontSize = 10.sp, color = palette.text.copy(alpha = 0.5f))
    }
    Canvas(modifier) {
        if (points.isEmpty()) return@Canvas
        val axisHeight = 18.dp.toPx()
        val axisWidth = 26.dp.toPx()
        val plotWidth = size.width - axisWidth
        val plotHeight = size.height - axisHeight
        val maxMinutes = points.maxOf { it.minutes }.coerceAtLeast(1L).toFloat()
        val slot = plotWidth / points.size
        val barWidth = slot * 0.55f

        // Horizontal grid lines (desktop CartesianGrid: 3 dashed lines, no verticals).
        for (step in 0..3) {
            val y = plotHeight * step / 3f
            drawLine(
                color = palette.grid,
                start = Offset(axisWidth, y),
                end = Offset(size.width, y),
                strokeWidth = 1f,
            )
        }
        // Y axis: minutes, same as the desktop `tickFormatter` (`${v}m`).
        listOf(0f, 0.5f, 1f).forEach { fraction ->
            val value = kotlin.math.round(maxMinutes * (1f - fraction)).toInt()
            drawText(
                textMeasurer = measurer,
                text = "${value}m",
                style = labelStyle,
                topLeft = Offset(0f, plotHeight * fraction - 6.dp.toPx()),
            )
        }

        when (tab) {
            ChartTab.BAR -> points.forEachIndexed { index, point ->
                val height = plotHeight * (point.minutes / maxMinutes)
                drawRoundRect(
                    color = palette.text,
                    topLeft = Offset(axisWidth + index * slot + (slot - barWidth) / 2f, plotHeight - height),
                    size = Size(barWidth, height),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f, 4f),
                )
            }

            ChartTab.LINE -> {
                val path = Path()
                points.forEachIndexed { index, point ->
                    val x = axisWidth + index * slot + slot / 2f
                    val y = plotHeight - plotHeight * (point.minutes / maxMinutes)
                    if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, color = palette.line, style = Stroke(width = 2.5.dp.toPx()))
                // Desktop draws the area under the line with a gradient; a flat
                // translucent fill is the Compose equivalent.
                val area = Path().apply {
                    addPath(path)
                    lineTo(axisWidth + (points.size - 0.5f) * slot, plotHeight)
                    lineTo(axisWidth + slot / 2f, plotHeight)
                    close()
                }
                drawPath(area, color = palette.line.copy(alpha = 0.18f))
            }
        }
        // X labels every 5th point (desktop `interval={4}`).
        points.forEachIndexed { index, point ->
            if (index % 5 == 0 || index == points.lastIndex) {
                drawText(
                    textMeasurer = measurer,
                    text = point.label,
                    style = labelStyle,
                    topLeft = Offset(axisWidth + index * slot, plotHeight + 4.dp.toPx()),
                )
            }
        }
    }
}

@Composable
private fun HeatmapSection(snapshot: StatsSnapshot, palette: StatsPalette, t: (String) -> String) {
    HeatmapBody(cells = snapshot.heatmap, palette = palette, t = t)
}

/**
 * Activity section (P1-8): 52-week trailing view or a calendar-year view,
 * toggled by the year chips. [onYearSelected] passes null for the trailing view.
 */
@Composable
private fun ActivitySection(
    state: StatsUiState,
    palette: StatsPalette,
    t: (String) -> String,
    onYearSelected: (Int?) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.card, KoodoCardShape)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                t("Reading Activity"),
                color = palette.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            val thisYear = state.heatmapCells.lastOrNull()?.day?.year
            TextButton(onClick = { onYearSelected(null) }) {
                Text(
                    text = if (state.heatmapYear == null) "•" else "52w",
                    color = if (state.heatmapYear == null) palette.tabActiveText else palette.tabInactiveText,
                )
            }
            val year = thisYear ?: state.heatmapYear
            if (year != null) {
                TextButton(onClick = { onYearSelected(year) }) {
                    Text(
                        text = "$year",
                        color = if (state.heatmapYear == year) palette.tabActiveText else palette.tabInactiveText,
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        HeatmapBody(cells = state.heatmapCells, palette = palette, t = t)
    }
}

@Composable
private fun HeatmapBody(cells: List<HeatmapCell>, palette: StatsPalette, t: (String) -> String) {
    val aggregator = remember { StatsAggregator() }
    val weeks = remember(cells) { aggregator.heatmapWeeks(cells) }
    val anchors = remember(weeks) { aggregator.heatmapMonthAnchors(weeks) }
    val monthNames = remember { DateFormatSymbols.getInstance().shortMonths }
    val cell = 13.dp
    val gap = 3.dp

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.card, KoodoCardShape)
            .padding(16.dp),
    ) {
        Text(t("Reading Activity"), color = palette.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(12.dp))
        Row {
            // Weekday labels (desktop shows Mon/Wed/Fri only).
            Column(
                verticalArrangement = Arrangement.spacedBy(gap),
                modifier = Modifier.padding(end = 6.dp),
            ) {
                Spacer(Modifier.height(14.dp)) // month-label row height
                listOf("", "Mon", "", "Wed", "", "Fri", "").forEach { label ->
                    Box(Modifier.size(cell), contentAlignment = Alignment.Center) {
                        Text(label, color = palette.text.copy(alpha = 0.55f), fontSize = 9.sp)
                    }
                }
            }
            // 52 week columns, horizontally scrollable exactly like the
            // desktop `.stats-heatmap-wrapper { overflow-x: auto }`.
            Row(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                weeks.forEachIndexed { index, week ->
                    Column(
                        verticalArrangement = Arrangement.spacedBy(gap),
                        modifier = Modifier.padding(end = gap),
                    ) {
                        Text(
                            text = anchors[index]?.let { monthNames[it.month - 1] } ?: "",
                            color = palette.text.copy(alpha = 0.55f),
                            fontSize = 9.sp,
                            maxLines = 1,
                        )
                        week.forEach { day ->
                            Box(
                                Modifier
                                    .size(cell)
                                    .background(
                                        if (day == null) Color.Transparent
                                        else heatmapColor(day.level, palette),
                                        // Heatmap cells: snapped 3dp -> extraSmall (4dp), the
                                        // smallest on-scale step.
                                        KoodoShapes.extraSmall,
                                    ),
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.align(Alignment.End),
        ) {
            StatsAggregator.HEATMAP_LEGEND_SECONDS.forEach { seconds ->
                Box(
                    Modifier
                        .size(cell)
                        .background(
                            heatmapColor(StatsAggregator.heatmapLevel(seconds), palette),
                            KoodoShapes.extraSmall,
                        ),
                )
            }
        }
    }
}

/** Desktop `formatTime` tooltip text of one heatmap cell. */
fun heatmapCellTooltip(cell: HeatmapCell): String =
    "${cell.day}: ${StatsAggregator.formatTime(cell.seconds)}"


/**
 * Goal card (P1-8): daily time / daily words / yearly books progress bars +
 * a share button that hands the poster lines to the host for image export.
 */
@Composable
private fun GoalCard(
    state: StatsUiState,
    palette: StatsPalette,
    t: (String) -> String,
    onSharePoster: () -> Unit,
) {
    val gp = state.goalProgress ?: return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.card, KoodoCardShape)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                t("Reading goals"),
                color = palette.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (state.posterLines.isNotEmpty() && onSharePoster != {}) {
                TextButton(onClick = onSharePoster) { Text("Share", color = palette.tabActiveText) }
            }
        }
        Spacer(Modifier.height(8.dp))
        if (gp.time.enabled) {
            GoalBar(
                label = "${t("Today")} · ${StatsAggregator.formatTime(gp.time.todaySeconds)} / ${gp.time.goalMinutes}m",
                fraction = gp.time.fraction,
                met = gp.time.met,
                palette = palette,
            )
            Spacer(Modifier.height(8.dp))
        }
        if (gp.dailyWords > 0) {
            GoalBar(
                label = "Words · ${gp.todayWords} / ${gp.dailyWords}",
                fraction = gp.wordsFraction,
                met = gp.wordsMet,
                palette = palette,
            )
            Spacer(Modifier.height(8.dp))
        }
        if (gp.yearlyBooks > 0) {
            GoalBar(
                label = "Books · ${gp.finishedBooks} / ${gp.yearlyBooks}",
                fraction = gp.booksFraction,
                met = gp.booksMet,
                palette = palette,
            )
        }
    }
}

@Composable
private fun GoalBar(label: String, fraction: Float, met: Boolean, palette: StatsPalette) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label + if (met) " ✓" else "",
                color = palette.text,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .background(palette.tabInactiveBackground, KoodoShapes.extraSmall),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .height(6.dp)
                    .background(
                        if (met) palette.tabActiveBackground else palette.heatmap.lastOrNull() ?: palette.tabActiveBackground,
                        KoodoShapes.extraSmall,
                    ),
            )
        }
    }
}

@Composable
private fun SummaryRow(state: StatsUiState, palette: StatsPalette, t: (String) -> String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        StatCard(StatsAggregator.formatTime(state.summary.todaySeconds), t("Today"), palette, Modifier.weight(1f))
        StatCard(StatsAggregator.formatTime(state.summary.calendarWeekSeconds), t("This week"), palette, Modifier.weight(1f))
        StatCard(StatsAggregator.formatTime(state.summary.calendarMonthSeconds), t("This month"), palette, Modifier.weight(1f))
    }
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        StatCard(StatsAggregator.formatTime(state.summary.weekSeconds), t("7 Days"), palette, Modifier.weight(1f))
        StatCard(StatsAggregator.formatTime(state.summary.monthSeconds), t("30 Days"), palette, Modifier.weight(1f))
        StatCard(StatsAggregator.formatTime(state.snapshot.totalSeconds), t("Total reading time"), palette, Modifier.weight(1f))
    }
}

@Composable
private fun DistributionSection(
    state: StatsUiState,
    palette: StatsPalette,
    t: (String) -> String,
    onRangeSelected: (StatsRange) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.card, KoodoCardShape)
            .padding(16.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                StatsRange.SEVEN_DAYS to t("7 Days"),
                StatsRange.THIRTY_DAYS to t("30 Days"),
                StatsRange.ALL to t("All"),
            ).forEach { (range, label) ->
                val selected = state.range == range
                TextButton(
                    onClick = { onRangeSelected(range) },
                    modifier = Modifier.background(
                        if (selected) palette.tabActiveBackground else palette.tabInactiveBackground,
                        KoodoCardShape,
                    ),
                ) {
                    Text(label, color = if (selected) palette.tabActiveText else palette.tabInactiveText)
                }
            }
        }
        if (state.formatShares.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text(t("By format"), color = palette.text, fontWeight = FontWeight.Bold)
            FormatRingChart(state.formatShares)
        }
        if (state.hourBuckets.any { it > 0 }) {
            Spacer(Modifier.height(12.dp))
            Text(t("By hour"), color = palette.text, fontWeight = FontWeight.Bold)
            HourBarChart(state.hourBuckets)
        }
        if (state.ranking.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text(t("Top books"), color = palette.text, fontWeight = FontWeight.Bold)
            BookRankingList(state.ranking)
        }
    }
}

private fun periodLabelKey(period: StatsPeriod): String = when (period) {
    StatsPeriod.DAY -> "Day"
    StatsPeriod.WEEK -> "Week"
    StatsPeriod.MONTH -> "Month"
    StatsPeriod.YEAR -> "Year"
    StatsPeriod.ALL -> "All"
}

/** 当前区间的可读标题（图表标题/翻期提示用）。 */
fun periodRangeLabel(state: StatsUiState, t: (String) -> String): String {
    if (state.period == StatsPeriod.ALL) return t("All time")
    val range = state.periodRange ?: return ""
    return when (state.period) {
        StatsPeriod.DAY -> range.start.toString()
        StatsPeriod.WEEK -> "${range.start} ~ ${range.end}"
        StatsPeriod.MONTH -> "${range.start.year}-${range.start.month.toString().padStart(2, '0')}"
        StatsPeriod.YEAR -> range.start.year.toString()
        StatsPeriod.ALL -> t("All time")
    }
}

/**
 * 时间段切换（对照 Reeden）：日/周/月/年/总，左右箭头翻到上一期。
 * 总览不翻期（没有边界可言）。
 */
@Composable
private fun PeriodSwitcher(
    state: StatsUiState,
    palette: StatsPalette,
    t: (String) -> String,
    onPeriodSelected: (StatsPeriod) -> Unit,
    onMovePeriod: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "‹",
            color = if (state.period == StatsPeriod.ALL) palette.text.copy(alpha = 0.3f) else palette.text,
            fontSize = 20.sp,
            modifier = Modifier
                .clickable(enabled = state.period != StatsPeriod.ALL) { onMovePeriod(-1) }
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            StatsPeriod.entries.forEach { period ->
                val selected = state.period == period
                Text(
                    text = t(periodLabelKey(period)),
                    color = if (selected) palette.text else palette.text.copy(alpha = 0.55f),
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier
                        .clickable { onPeriodSelected(period) }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
        }
        Text(
            text = "›",
            color = if (state.period != StatsPeriod.ALL && state.periodOffset < 0) {
                palette.text
            } else {
                palette.text.copy(alpha = 0.3f)
            },
            fontSize = 20.sp,
            modifier = Modifier
                .clickable(
                    enabled = state.period != StatsPeriod.ALL && state.periodOffset < 0,
                ) { onMovePeriod(1) }
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}
