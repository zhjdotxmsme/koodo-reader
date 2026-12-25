package com.koodoreader.reader.shell.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koodoreader.feature.stats.goalsProgress
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.ShellTab
import com.koodoreader.reader.shell.ShelfStatusFilterSignal
import com.koodoreader.reader.shell.org.BookOrgLogic
import com.koodoreader.reader.shell.org.ShelfBookStatus
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedCard
import com.koodoreader.reader.shell.ui.ReedCover
import com.koodoreader.reader.shell.ui.ReedDivider
import com.koodoreader.reader.shell.ui.ReedIcon
import com.koodoreader.reader.shell.ui.formatCompactCount

// ── REPORT_BANNER ─────────────────────────────────────────────────────────────

@Composable
internal fun ReportBannerWidget(onOpenReport: () -> Unit, onDismissBanner: () -> Unit) {
    val year = HomeLogic.todayIso().year
    val bg = Color(0xFF121214)
    val accent = Color(0xFFC93B22)
    val cream = Color(0xFFF2EDE2)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(68.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .clickable(onClick = onOpenReport),
    ) {
        // Red accent quarter-circle tucked into the bottom-right corner, clipped by the card;
        // the top-right close button stays on clean dark background.
        Canvas(Modifier.matchParentSize()) {
            drawCircle(
                color = accent,
                radius = size.height * 0.58f,
                center = Offset(size.width + size.height * 0.28f, size.height * 1.05f),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(68.dp)
                .padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = year.toString(),
                fontFamily = FontFamily.Serif,
                fontSize = 30.sp,
                fontWeight = FontWeight.Medium,
                color = cream,
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = t("View {year} annual reading report").replace("{year}", year.toString()),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    color = Color.White,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = t("The time, books and nights you spent reading..."),
                    fontSize = 12.sp,
                    maxLines = 1,
                    softWrap = false,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    color = Color(0xFFC4C2BE),
                )
            }
            // Keep clear of the close button (28dp + 4dp end margin = 32dp; leave 26dp after text).
            Spacer(Modifier.width(26.dp))
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 4.dp, end = 4.dp)
                .size(28.dp)
                .clip(CircleShape)
                .clickable(onClick = onDismissBanner),
            contentAlignment = Alignment.Center,
        ) {
            ReedIcon(R.drawable.ic_r_close, Modifier.size(16.dp), Color(0xE6FFFFFF))
        }
    }
}

// ── TODAY_GOAL ────────────────────────────────────────────────────────────────

/**
 * Ring sweep fraction for the daily time goal. Without a configured time goal
 * there is no denominator, so draw an empty ring (never a fake 10-minute arc).
 */
internal fun homeGoalRingFraction(dailyMinutesGoal: Int = 0, computedFraction: Float = 0f): Float =
    if (dailyMinutesGoal > 0) computedFraction.coerceIn(0f, 1f) else 0f

@Composable
internal fun TodayGoalWidget(data: HomeData, actions: HomeActions) {
    val context = LocalContext.current
    val todaySec = data.todaySeconds()
    val todayWords = data.todayWords()
    val gp = goalsProgress(
        goals = data.goals,
        todaySeconds = todaySec,
        todayWords = todayWords,
        finishedBooksThisYear = data.finishedThisYear.size,
    )
    val fraction = homeGoalRingFraction(data.goals.dailyMinutes, gp.time.fraction)
    val shareTitle = t("Today's Goal")
    val shareProgressLabel = t("Today's reading progress")
    val shareWordsLabel = t("Daily words goal")
    val shareStreakLine = if (data.streakDays > 0) {
        t("{n}-day streak").replace("{n}", data.streakDays.toString())
    } else {
        null
    }
    val shareChooserTitle = t("Share")

    ReedCard {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            HomeCardHeader(
                title = t("Today's Goal"),
                showChevron = false,
                trailing = {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SmallCircleIconButton(
                            resId = R.drawable.ic_r_calendar_check,
                            onClick = actions.onOpenGoalRecords,
                            iconSize = 23.dp,
                            touchSize = 28.dp,
                        )
                        SmallCircleIconButton(
                            resId = R.drawable.ic_r_edit,
                            onClick = actions.onEditGoal,
                            iconSize = 22.dp,
                            touchSize = 28.dp,
                        )
                        SmallCircleIconButton(
                            resId = R.drawable.ic_r_pen_box,
                            onClick = {
                                val dayLabel = HomeLogic.dayKeyOf(data.todayEpochDay)
                                val lines = buildList {
                                    add("$dayLabel · $shareTitle")
                                    add("$shareProgressLabel: ${HomeLogic.clockText(todaySec)}")
                                    add("$shareWordsLabel: $todayWords")
                                    if (shareStreakLine != null) add(shareStreakLine)
                                }
                                sharePlainText(context, lines.joinToString("\n"), shareChooserTitle)
                            },
                            iconSize = 22.dp,
                            touchSize = 28.dp,
                        )
                    }
                },
            )

            Spacer(Modifier.height(2.dp))
            Box(modifier = Modifier.fillMaxWidth().height(140.dp)) {
                val trackColor = Reed.trackFill
                val progressColor = Reed.primary
                Canvas(Modifier.fillMaxSize()) {
                    val strokeW = 10.dp.toPx()
                    // Radius derived from both width and box height so the arch crown stays near
                    // the top of the gauge box instead of leaving a large empty band above it.
                    val r = minOf(size.width * 0.43f, size.height - 12.dp.toPx())
                    val center = Offset(size.width / 2f, size.height - 3.dp.toPx())
                    val topLeft = Offset(center.x - r, center.y - r)
                    val arcSize = Size(r * 2f, r * 2f)
                    val style = Stroke(width = strokeW, cap = StrokeCap.Round)
                    drawArc(
                        color = trackColor,
                        startAngle = 180f,
                        sweepAngle = 180f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = style,
                    )
                    if (fraction > 0f) {
                        drawArc(
                            color = progressColor,
                            startAngle = 180f,
                            sweepAngle = 180f * fraction.coerceIn(0f, 1f),
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = style,
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = t("Today's reading progress"),
                        fontSize = 13.sp,
                        color = Reed.secondaryText,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(3.dp))
                    val clock = HomeLogic.clockText(todaySec)
                    Text(
                        text = clock,
                        fontSize = if (clock.length >= 7) 25.sp else 30.sp,
                        fontWeight = FontWeight.Bold,
                        color = Reed.primaryText,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Spacer(Modifier.height(3.dp))
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { actions.onEditGoal() }
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (data.goals.dailyMinutes > 0) {
                            Text(
                                text = t("(Goal: {m} min)").replace("{m}", data.goals.dailyMinutes.toString()),
                                fontSize = 14.sp,
                                color = Reed.secondaryText,
                                maxLines = 1,
                            )
                        } else {
                            Text(
                                text = t("(Set goal)"),
                                fontSize = 14.sp,
                                color = Reed.primary,
                                maxLines = 1,
                            )
                        }
                        ReedIcon(
                            R.drawable.ic_r_chevron_right,
                            Modifier.size(15.dp),
                            if (data.goals.dailyMinutes > 0) Reed.secondaryText else Reed.primary,
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Button(
                onClick = {
                    val target = data.pickCurrentBook() ?: data.books.firstOrNull()
                    if (target != null) actions.onOpenBook(target.key) else actions.onSwitchTab(ShellTab.LIBRARY)
                },
                colors = ButtonDefaults.buttonColors(containerColor = Reed.primary),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth(0.56f)
                    .height(44.dp)
                    .align(Alignment.CenterHorizontally),
            ) {
                Text(t("Start reading"), color = Color.White, fontSize = 15.sp)
            }
        }
    }
}

// ── WEEK_STATS ────────────────────────────────────────────────────────────────

@Composable
internal fun WeekStatsWidget(data: HomeData, actions: HomeActions) {
    val days = rememberDays(data.todayEpochDay)
    val daySeconds = days.map { data.secondsByDay[it] ?: 0L }
    val maxSec = (daySeconds.maxOrNull() ?: 0L).coerceAtLeast(1L)
    val weekSeconds = daySeconds.sum()
    val weekWords = days.sumOf { data.wordsByDay[it] ?: 0L }
    val weekStartDay = days.first()
    val weekEndDay = days.last()
    val weekBookCount = remember(data.sessions, data.manualEntries, weekStartDay, weekEndDay) {
        HomeLogic.bookKeysReadInRange(data.sessions, data.manualEntries, weekStartDay, weekEndDay).size
    }
    val dailyAvgSeconds = weekSeconds / 7L

    ReedCard {
        Column(Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { actions.onSwitchTab(ShellTab.STATS) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(t("Last 7 days"), fontSize = 14.sp, color = Reed.secondaryText, maxLines = 1)
                    ReedIcon(R.drawable.ic_r_chevron_right, Modifier.size(14.dp), Reed.secondaryText)
                }
                Spacer(Modifier.weight(1f))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    for (sec in daySeconds) {
                        val h = if (sec <= 0L) {
                            4.dp
                        } else {
                            ((sec.toFloat() / maxSec.toFloat()) * 54f).coerceIn(8f, 54f).dp
                        }
                        Box(
                            modifier = Modifier
                                .width(22.dp)
                                .height(h)
                                .clip(RoundedCornerShape(if (sec > 0L) 4.dp else 2.dp))
                                .background(if (sec > 0L) Reed.primary else Reed.trackFill),
                        )
                    }
                }
            }

            ReedDivider(Modifier.padding(vertical = 14.dp))

            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    MetricCell(
                        label = t("7-day reading time"),
                        value = formatDurationText(weekSeconds),
                        modifier = Modifier.weight(1f),
                    )
                    MetricCell(
                        label = t("7-day words"),
                        value = formatCompactCount(weekWords),
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(modifier = Modifier.fillMaxWidth()) {
                    MetricCell(
                        label = t("7-day books"),
                        value = t("{n} books").replace("{n}", weekBookCount.toString()),
                        modifier = Modifier.weight(1f),
                    )
                    MetricCell(
                        label = t("Daily avg"),
                        value = formatDurationText(dailyAvgSeconds),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun rememberDays(todayEpochDay: Long): List<Long> =
    remember(todayEpochDay) {
        (6 downTo 0).map { offset -> todayEpochDay - offset.toLong() }
    }

// ── TOTAL_READING ─────────────────────────────────────────────────────────────

@Composable
internal fun TotalReadingWidget(data: HomeData, actions: HomeActions) {
    ReedCard(onClick = { actions.onSwitchTab(ShellTab.STATS) }) {
        Column(Modifier.padding(16.dp)) {
            HomeCardHeader(title = t("Total Reading"), showChevron = false)
            Spacer(Modifier.height(14.dp))
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    MetricCell(
                        label = t("Total reading time"),
                        value = formatDurationText(data.totalSeconds),
                        modifier = Modifier.weight(1f),
                    )
                    MetricCell(
                        label = t("Total words"),
                        value = formatCompactCount(data.totalWords),
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(modifier = Modifier.fillMaxWidth()) {
                    MetricCell(
                        label = t("Books read"),
                        value = t("{n} books").replace("{n}", data.sessionBookKeys.size.toString()),
                        modifier = Modifier.weight(1f),
                    )
                    MetricCell(
                        label = t("Finished books"),
                        value = t("{n} books").replace("{n}", data.books.count { data.progressOf(it.key) >= 0.99 }.toString()),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            val shelfFinished = data.books.count { data.progressOf(it.key) >= 0.99 }
            val shelfTotal = data.books.size
            Spacer(Modifier.height(14.dp))
            LinearProgressIndicator(
                progress = { if (shelfTotal > 0) shelfFinished.toFloat() / shelfTotal.toFloat() else 0f },
                color = Reed.primary,
                trackColor = Reed.trackFill,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp)),
            )
        }
    }
}

// ── YEAR_FINISHED ─────────────────────────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun YearFinishedWidget(data: HomeData, actions: HomeActions) {
    val context = LocalContext.current
    val goal = data.goals.yearlyBooks
    val count = data.finishedThisYear.size
    var showAll by remember { mutableStateOf(false) }
    val headerTitle = if (goal > 0) {
        t("Books finished this year: {x}/{goal}")
            .replace("{x}", count.toString())
            .replace("{goal}", goal.toString())
    } else {
        t("Books finished this year: {x}").replace("{x}", count.toString())
    }
    val shareChooserTitle = t("Share")

    ReedCard {
        Column(Modifier.padding(16.dp)) {
            HomeCardHeader(
                title = headerTitle,
                onTitleClick = {
                    if (data.finishedThisYear.isNotEmpty()) showAll = true else actions.onSwitchTab(ShellTab.STATS)
                },
                trailing = {
                    if (count > 0) {
                        SmallCircleIconButton(
                            resId = R.drawable.ic_r_share,
                            onClick = {
                                val lines = buildList {
                                    add(headerTitle)
                                    data.finishedThisYear.forEachIndexed { idx, b ->
                                        val author = b.author.orEmpty().trim()
                                        add(
                                            if (author.isNotEmpty()) {
                                                "${idx + 1}. ${b.name.orEmpty()} - $author"
                                            } else {
                                                "${idx + 1}. ${b.name.orEmpty()}"
                                            }
                                        )
                                    }
                                }
                                sharePlainText(context, lines.joinToString("\n"), shareChooserTitle)
                            },
                            iconSize = 21.dp,
                        )
                    }
                },
            )

            if (data.finishedThisYear.isEmpty()) {
                HomeEmptyBlock(message = t("Finish a book to see it on this year's shelf"))
            } else {
                Spacer(Modifier.height(14.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    maxItemsInEachRow = 6,
                ) {
                    data.finishedThisYear.take(6).forEach { book ->
                        ReedCover(
                            book = book,
                            modifier = Modifier
                                .width(68.dp)
                                .aspectRatio(5f / 7f)
                                .clickable { actions.onOpenBook(book.key) },
                            cornerDp = 4,
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Reed.trackFill),
                )
                Spacer(Modifier.height(12.dp))
                val totalSec = data.finishedThisYear.sumOf { data.secondsForBook(it.key) }
                val totalChars = data.finishedThisYear.sumOf { (it.totalChars ?: 0).toLong() }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ReedIcon(R.drawable.ic_r_clock, Modifier.size(16.dp), Reed.secondaryText)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = t("Time {time} · about {count} words")
                            .replace("{time}", formatDurationText(totalSec))
                            .replace("{count}", formatCompactCount(totalChars)),
                        fontSize = 13.sp,
                        color = Reed.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (data.finishedThisYear.size > 6) {
                        Spacer(Modifier.width(8.dp))
                        ViewAllTextButton(
                            count = data.finishedThisYear.size,
                            onClick = { showAll = true },
                        )
                    }
                }
            }
        }
    }

    if (showAll) {
        HomeBookListSheet(
            title = t("Finished This Year"),
            books = data.finishedThisYear,
            finishedAtByKey = data.finishedAt,
            onOpenBook = actions.onOpenBook,
            onDismiss = { showAll = false },
        )
    }
}

// ── MONTH_FINISHED ────────────────────────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MonthFinishedWidget(data: HomeData, actions: HomeActions) {
    var showAll by remember { mutableStateOf(false) }

    ReedCard {
        Column(Modifier.padding(16.dp)) {
            HomeCardHeader(
                title = t("Finished This Month"),
                onTitleClick = {
                    if (data.finishedThisMonth.isNotEmpty()) showAll = true else actions.onSwitchTab(ShellTab.STATS)
                },
                trailing = {
                    Text(
                        text = t("{n} books").replace("{n}", data.finishedThisMonth.size.toString()),
                        fontSize = 14.sp,
                        color = Reed.secondaryText,
                    )
                },
            )
            if (data.finishedThisMonth.isEmpty()) {
                HomeEmptyBlock(message = t("No books finished this month yet"))
            } else {
                Spacer(Modifier.height(14.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    data.finishedThisMonth.take(8).forEach { book ->
                        Column(
                            modifier = Modifier
                                .width(60.dp)
                                .clickable { actions.onOpenBook(book.key) },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            ReedCover(
                                book = book,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(5f / 7f),
                                cornerDp = 4,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = book.name.orEmpty(),
                                fontSize = 11.sp,
                                color = Reed.secondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (data.finishedThisMonth.size > 8) {
                    Spacer(Modifier.height(10.dp))
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                        ViewAllTextButton(
                            count = data.finishedThisMonth.size,
                            onClick = { showAll = true },
                        )
                    }
                }
            }
        }
    }

    if (showAll) {
        HomeBookListSheet(
            title = t("Finished This Month"),
            books = data.finishedThisMonth,
            finishedAtByKey = data.finishedAt,
            onOpenBook = actions.onOpenBook,
            onDismiss = { showAll = false },
        )
    }
}

// ── SHELF_OVERVIEW ────────────────────────────────────────────────────────────

private data class ShelfSegment(val label: String, val count: Int, val color: Color, val statusKey: String)

@Composable
internal fun ShelfOverviewWidget(data: HomeData, actions: HomeActions) {
    val statuses = remember(data.books, data.orgSnapshot, data.progress) {
        data.books.map { BookOrgLogic.effectiveStatus(it.key, data.orgSnapshot, data.progressOf(it.key)) }
    }
    val finished = statuses.count { it == ShelfBookStatus.FINISHED }
    val reading = statuses.count { it == ShelfBookStatus.READING || it == ShelfBookStatus.PAUSED }
    val wantToRead = statuses.count { it == ShelfBookStatus.WANT_TO_READ }
    val unread = statuses.count { it == ShelfBookStatus.UNREAD }
    val abandoned = statuses.count { it == ShelfBookStatus.ABANDONED }
    val total = data.books.size

    val segments = listOf(
        ShelfSegment(t("Finished"), finished, Reed.primary, ShelfBookStatus.FINISHED.key),
        ShelfSegment(t("In progress"), reading, Reed.primary.copy(alpha = 0.55f), ShelfBookStatus.READING.key),
        ShelfSegment(t("Want to read"), wantToRead, Reed.primary.copy(alpha = 0.25f), ShelfBookStatus.WANT_TO_READ.key),
        ShelfSegment(t("Unread"), unread, Reed.secondaryText.copy(alpha = 0.25f), ShelfBookStatus.UNREAD.key),
        ShelfSegment(t("Abandoned"), abandoned, Reed.secondaryText.copy(alpha = 0.55f), ShelfBookStatus.ABANDONED.key),
    )

    ReedCard {
        Column(Modifier.padding(16.dp)) {
            HomeCardHeader(
                title = t("Shelf Overview"),
                onTitleClick = { actions.onSwitchTab(ShellTab.LIBRARY) },
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = total.toString(),
                    fontSize = 36.sp,
                    fontWeight = FontWeight.Bold,
                    color = Reed.primaryText,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = t("books on shelf"),
                    fontSize = 14.sp,
                    color = Reed.secondaryText,
                    modifier = Modifier.padding(bottom = 7.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Reed.trackFill),
            ) {
                if (total > 0) {
                    for (seg in segments) {
                        if (seg.count > 0) {
                            Box(
                                Modifier
                                    .weight(seg.count.toFloat())
                                    .fillMaxHeight()
                                    .background(seg.color),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                for (seg in segments) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(6.dp))
                            .clickable {
                                ShelfStatusFilterSignal.request(seg.statusKey)
                                actions.onSwitchTab(ShellTab.LIBRARY)
                            }
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(seg.count.toString(), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Reed.primaryText)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(top = 2.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(seg.color),
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = seg.label,
                                fontSize = 11.sp,
                                color = Reed.secondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            ReedDivider(Modifier.padding(top = 14.dp, bottom = 4.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = actions.onOpenTags)
                        .padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ReedIcon(R.drawable.ic_r_tag, Modifier.size(18.dp), Reed.primary)
                    Spacer(Modifier.width(6.dp))
                    Text(t("Tags"), fontSize = 14.sp, color = Reed.primaryText)
                }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = actions.onOpenCategories)
                        .padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ReedIcon(R.drawable.ic_r_grid, Modifier.size(18.dp), Reed.primary)
                    Spacer(Modifier.width(6.dp))
                    Text(t("Categories"), fontSize = 14.sp, color = Reed.primaryText)
                }
            }
        }
    }
}
