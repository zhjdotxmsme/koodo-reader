package com.koodoreader.reader.shell.stats

import android.app.Activity
import android.content.Context
import android.content.Intent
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.feature.stats.IsoDay
import com.koodoreader.feature.stats.ManualStatEntry
import com.koodoreader.feature.stats.PeriodRange
import com.koodoreader.feature.stats.ReadingGoal
import com.koodoreader.feature.stats.ReadingGoals
import com.koodoreader.feature.stats.ReadingSession
import com.koodoreader.feature.stats.StatsPeriod
import com.koodoreader.feature.stats.StatsPeriods
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.NoteKindSemantics
import com.koodoreader.reader.shell.NoteListItem
import com.koodoreader.reader.shell.StatsPrefs
import com.koodoreader.reader.shell.org.BookOrgLogic
import com.koodoreader.reader.shell.org.BookOrgSnapshot
import com.koodoreader.reader.shell.org.ShelfBookStatus
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedCard
import com.koodoreader.reader.shell.ui.ReedChip
import com.koodoreader.reader.shell.ui.ReedIcon
import com.koodoreader.reader.shell.ui.ReedRow
import com.koodoreader.reader.shell.ui.ReedSection
import com.koodoreader.reader.shell.ui.ReedSheet
import com.koodoreader.reader.shell.ui.ReedSheetHeader
import com.koodoreader.reader.shell.ui.ReedSheetScrollContent
import com.koodoreader.reader.shell.ui.ReedStepper
import com.koodoreader.reader.shell.ui.formatCompactCount
import com.koodoreader.reader.shell.ui.noteTimestampOrNull
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

// ── Time & format helpers (civil epochDay = IsoDay.epochDay, timezone-safe) ───

internal fun statsLocalTodayIso(): IsoDay {
    val now = System.currentTimeMillis()
    return IsoDay.ofMillis(now, TimeZone.getDefault().getOffset(now) / 60_000)
}

internal fun statsIsoDayOfMillis(millis: Long): IsoDay =
    IsoDay.ofMillis(millis, TimeZone.getDefault().getOffset(millis) / 60_000)

internal fun statsManualIsoDay(entry: ManualStatEntry): IsoDay? =
    runCatching { IsoDay.parse(entry.day) }.getOrNull()

internal fun statsManualEpochDay(entry: ManualStatEntry): Long? = statsManualIsoDay(entry)?.epochDay

internal fun statsNoteEpochDay(item: NoteListItem): Long? =
    noteTimestampOrNull(item.date, item.key)?.let { statsEpochDayOfMillis(it) }

internal fun statsEpochDayOfMillis(millis: Long): Long = statsIsoDayOfMillis(millis).epochDay

internal fun statsDateYear(raw: String?, key: String = ""): Int? {
    val ms = noteTimestampOrNull(raw, key)
    if (ms != null) return Calendar.getInstance().apply { timeInMillis = ms }.get(Calendar.YEAR)
    if (!raw.isNullOrBlank()) {
        Regex("\"year\"\\s*:\\s*(\\d{4})").find(raw)?.let { return it.groupValues[1].toIntOrNull() }
        Regex("(19\\d{2}|20\\d{2}|21\\d{2})-\\d{1,2}-\\d{1,2}").find(raw)?.let {
            return it.groupValues[1].toIntOrNull()
        }
    }
    return null
}

internal fun statsShareText(context: Context, text: String, chooserTitle: String? = null) {
    runCatching {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(send, chooserTitle))
    }
}

@Composable
internal fun statsRememberResumeTick(): Int {
    val lifecycleOwner = LocalLifecycleOwner.current
    var tick by remember { mutableStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) tick += 1
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return tick
}

@Composable
internal fun statsFormatDuration(seconds: Long): String {
    val s = seconds.coerceAtLeast(0L)
    if (s <= 0L) return t("{n} min").replace("{n}", "0")
    if (s < 60L) return t("{n} sec").replace("{n}", s.toString())
    val totalMin = s / 60L
    val h = totalMin / 60L
    val m = totalMin % 60L
    return when {
        h > 0L && m > 0L -> t("{h} hr {m} min").replace("{h}", h.toString()).replace("{m}", m.toString())
        h > 0L -> t("{h} hr").replace("{h}", h.toString())
        else -> t("{n} min").replace("{n}", m.toString())
    }
}

@Composable
internal fun statsMonthLabel(month: Int): String =
    t("Month {m}").replace("{m}", month.toString())

@Composable
internal fun statsYearLabel(year: Int): String =
    t("Year {y}").replace("{y}", year.toString())

@Composable
internal fun statsWeekdayShort(): List<String> = listOf(
    t("Mon"), t("Tue"), t("Wed"), t("Thu"), t("Fri"), t("Sat"), t("Sun"),
)

@Composable
internal fun statsWeekdayFull(): List<String> = listOf(
    t("Monday"), t("Tuesday"), t("Wednesday"), t("Thursday"), t("Friday"), t("Saturday"), t("Sunday"),
)

@Composable
internal fun statsMetricLabel(metric: StatMetricId): String =
    if (metric == StatMetricId.COMPARE) t("Peak time slot") else t(metric.labelKey)

internal fun statsBadgeIconRes(iconName: String): Int = when (iconName) {
    "hourglass" -> R.drawable.ic_r_hourglass
    "note" -> R.drawable.ic_r_note
    "book" -> R.drawable.ic_r_book
    "books" -> R.drawable.ic_r_books
    "quote" -> R.drawable.ic_r_quote
    "layers" -> R.drawable.ic_r_layers
    "calendar" -> R.drawable.ic_r_calendar
    "calendar_check" -> R.drawable.ic_r_calendar_check
    "flame" -> R.drawable.ic_r_flame
    "trophy" -> R.drawable.ic_r_trophy
    "moon" -> R.drawable.ic_r_moon
    "sun" -> R.drawable.ic_r_sun
    "pen_box" -> R.drawable.ic_r_pen_box
    "edit" -> R.drawable.ic_r_edit
    "type" -> R.drawable.ic_r_type
    "bookmark" -> R.drawable.ic_r_bookmark
    "sync" -> R.drawable.ic_r_sync
    "check_circle" -> R.drawable.ic_r_check_circle
    else -> R.drawable.ic_r_medal
}

// ── Period aggregation ──────────────────────────────────────────────────────

/**
 * [effectiveSessionsForStats] and [statsActiveDayCount] live in
 * `StatsOverviewLogic.kt` (pure JVM, shared by both period aggregation entry points).
 */

internal class StatsPeriodSlice(
    val period: StatsPeriod,
    val range: PeriodRange,
    val startEpoch: Long,
    val endEpoch: Long,
    val calendarDays: Long,
    val avgDenominator: Long,
    val sessions: List<ReadingSession>,
    val manual: List<ManualStatEntry>,
    val totalSeconds: Long,
    val totalWords: Long,
    val avgSeconds: Long,
    val avgWords: Long,
    val activeDays: Int,
    val booksTouched: Int,
    val secondsByDay: Map<Long, Long>,
    val wordsByDay: Map<Long, Long>,
    val secondsByBook: Map<String, Long>,
    val hourSeconds: List<Long>,
    val prevSeconds: Long,
)

internal fun computeStatsPeriodSlice(
    period: StatsPeriod,
    offset: Int,
    today: IsoDay,
    earliest: IsoDay,
    sessions: List<ReadingSession>,
    manualEntries: List<ManualStatEntry>,
    hiddenBookKeys: Set<String>,
    minSessionSeconds: Int = 0,
    averageByReadingDays: Boolean = false,
): StatsPeriodSlice {
    val range = StatsPeriods.range(period, today, offset, earliest)
    val startEpoch = range.start.epochDay
    val endEpoch = range.end.epochDay

    fun inPeriod(epochDay: Long): Boolean =
        period == StatsPeriod.ALL || epochDay in startEpoch..endEpoch

    val validSessionsAll = effectiveSessionsForStats(
        sessions.filter { it.bookKey !in hiddenBookKeys },
        minSessionSeconds.toLong(),
    )
    val periodSessions = validSessionsAll.filter { inPeriod(it.day.epochDay) }
    val periodManual = manualEntries.filter { e ->
        (e.bookKey == null || e.bookKey !in hiddenBookKeys) &&
            statsManualEpochDay(e)?.let { inPeriod(it) } == true
    }

    val secondsByDay = HashMap<Long, Long>()
    val wordsByDay = HashMap<Long, Long>()
    val secondsByBook = HashMap<String, Long>()
    val hourSeconds = LongArray(24)
    val calendar = Calendar.getInstance()

    for (s in periodSessions) {
        secondsByDay[s.day.epochDay] = (secondsByDay[s.day.epochDay] ?: 0L) + s.seconds
        wordsByDay[s.day.epochDay] = (wordsByDay[s.day.epochDay] ?: 0L) + s.words
        if (s.bookKey.isNotBlank()) {
            secondsByBook[s.bookKey] = (secondsByBook[s.bookKey] ?: 0L) + s.seconds
        }
        if (s.startMillis > 0L && s.seconds > 0L) {
            calendar.timeInMillis = s.startMillis
            val hour = calendar.get(Calendar.HOUR_OF_DAY).coerceIn(0, 23)
            hourSeconds[hour] += s.seconds
        }
    }
    for (e in periodManual) {
        val ep = statsManualEpochDay(e) ?: continue
        secondsByDay[ep] = (secondsByDay[ep] ?: 0L) + e.seconds
        wordsByDay[ep] = (wordsByDay[ep] ?: 0L) + e.words
        val bk = e.bookKey
        if (!bk.isNullOrBlank()) {
            secondsByBook[bk] = (secondsByBook[bk] ?: 0L) + e.seconds
        }
    }

    val totalSeconds = periodSessions.sumOf { it.seconds } + periodManual.sumOf { it.seconds }
    val totalWords = periodSessions.sumOf { it.words } + periodManual.sumOf { it.words }
    val activeDays = statsActiveDayCount(secondsByDay, wordsByDay)

    val effectiveEnd = minOf(endEpoch, today.epochDay)
    val calendarDays = (effectiveEnd - startEpoch + 1L).coerceAtLeast(1L)
    val avgDenominator = if (averageByReadingDays) {
        activeDays.coerceAtLeast(1).toLong()
    } else {
        calendarDays
    }

    val prevRange = if (period == StatsPeriod.ALL) null else StatsPeriods.range(period, today, offset - 1, earliest)
    var prevSeconds = 0L
    if (prevRange != null) {
        val ps = prevRange.start.epochDay
        val pe = prevRange.end.epochDay
        prevSeconds += validSessionsAll.filter { it.day.epochDay in ps..pe }.sumOf { it.seconds }
        prevSeconds += manualEntries.filter { e ->
            (e.bookKey == null || e.bookKey !in hiddenBookKeys) &&
                statsManualEpochDay(e)?.let { it in ps..pe } == true
        }.sumOf { it.seconds }
    }

    val touchedKeys = HashSet<String>()
    periodSessions.forEach { if (it.bookKey.isNotBlank()) touchedKeys.add(it.bookKey) }
    periodManual.forEach { e ->
        val bk = e.bookKey
        if (!bk.isNullOrBlank()) touchedKeys.add(bk)
    }

    return StatsPeriodSlice(
        period = period,
        range = range,
        startEpoch = startEpoch,
        endEpoch = endEpoch,
        calendarDays = calendarDays,
        avgDenominator = avgDenominator,
        sessions = periodSessions,
        manual = periodManual,
        totalSeconds = totalSeconds,
        totalWords = totalWords,
        avgSeconds = Math.round(totalSeconds.toDouble() / avgDenominator.toDouble()),
        avgWords = Math.round(totalWords.toDouble() / avgDenominator.toDouble()),
        activeDays = activeDays,
        booksTouched = touchedKeys.size,
        secondsByDay = secondsByDay,
        wordsByDay = wordsByDay,
        secondsByBook = secondsByBook,
        hourSeconds = hourSeconds.toList(),
        prevSeconds = prevSeconds,
    )
}

internal fun statsEarliestIsoDay(sessions: List<ReadingSession>, manual: List<ManualStatEntry>): IsoDay {
    var minEpoch: Long? = sessions.minOfOrNull { it.day.epochDay }
    for (e in manual) {
        val ep = statsManualEpochDay(e) ?: continue
        minEpoch = minOf(minEpoch ?: ep, ep)
    }
    return minEpoch?.let { IsoDay.ofEpochDay(it) } ?: statsLocalTodayIso()
}

// ── Achievements input ──────────────────────────────────────────────────────

internal fun buildStatsBadgeInput(
    books: List<BookEntity>,
    hiddenBookKeys: Set<String>,
    sessions: List<ReadingSession>,
    manualEntries: List<ManualStatEntry>,
    annotations: List<NoteListItem>,
    savedWordsCount: Int,
    progressFractions: Map<String, Double>,
    orgSnapshot: BookOrgSnapshot,
    goals: ReadingGoals,
    todayEpochDay: Long,
    goalPeriods: List<GoalPeriod> = emptyList(),
    minSessionSeconds: Long = 0L,
): BadgeInput {
    val validSessions = effectiveSessionsForStats(
        sessions.filter { it.bookKey !in hiddenBookKeys },
        minSessionSeconds,
    )
    val validManual = manualEntries.filter { it.bookKey == null || it.bookKey !in hiddenBookKeys }

    val secondsByDay = HashMap<Long, Long>()
    val wordsByDay = HashMap<Long, Long>()
    val calendar = Calendar.getInstance()
    val nightDays = HashSet<Long>()
    val morningDays = HashSet<Long>()
    for (s in validSessions) {
        secondsByDay[s.day.epochDay] = (secondsByDay[s.day.epochDay] ?: 0L) + s.seconds
        wordsByDay[s.day.epochDay] = (wordsByDay[s.day.epochDay] ?: 0L) + s.words
        if (s.startMillis > 0L && s.seconds >= 60L) {
            calendar.timeInMillis = s.startMillis
            val hour = calendar.get(Calendar.HOUR_OF_DAY)
            if (hour >= 22 || hour < 5) nightDays.add(s.day.epochDay)
            if (hour in 5..8) morningDays.add(s.day.epochDay)
        }
    }
    for (e in validManual) {
        val ep = statsManualEpochDay(e) ?: continue
        secondsByDay[ep] = (secondsByDay[ep] ?: 0L) + e.seconds
        wordsByDay[ep] = (wordsByDay[ep] ?: 0L) + e.words
    }

    val activeBookKeys = HashSet<String>()
    validSessions.forEach { activeBookKeys.add(it.bookKey) }
    val formats = HashSet<String>()
    val rereadKeys = HashSet<String>()
    val sessionsByBook = validSessions.groupBy { it.bookKey }

    for (b in books) {
        if (b.key in hiddenBookKeys) continue
        val frac = progressFractions[b.key] ?: 0.0
        if (b.key in activeBookKeys || frac > 0.01) {
            b.format?.trim()?.takeIf { it.isNotEmpty() }?.uppercase(Locale.US)?.let { formats.add(it) }
        }
    }
    for ((bookKey, list) in sessionsByBook) {
        val days = list.map { it.day.epochDay }.distinct().sorted()
        if (days.size >= 2 && days.last() - days.first() >= 7L) rereadKeys.add(bookKey)
    }

    val finishedCount = books.count { b ->
        b.key !in hiddenBookKeys && (
            (progressFractions[b.key] ?: 0.0) >= 0.99 ||
                BookOrgLogic.effectiveStatus(b.key, orgSnapshot, progressFractions[b.key]) == ShelfBookStatus.FINISHED
            )
    }
    val goalMetDays = GoalCalendarLogic.summarizeGoalStreaks(
        secondsByDay, wordsByDay, goals, todayEpochDay, goalPeriods,
    ).first
    // "streak_7" (Never Miss) tracks consecutive reading days, not goal completion.
    val longestStreak = GoalCalendarLogic.summarizeReadingStreaks(secondsByDay, todayEpochDay).third

    return BadgeInput(
        totalSeconds = secondsByDay.values.sum(),
        totalWords = wordsByDay.values.sum(),
        finishedBooks = finishedCount,
        activeDays = secondsByDay.count { it.value > 0L },
        goalMetDays = goalMetDays,
        nightDays = nightDays.size,
        morningDays = morningDays.size,
        highlights = annotations.count { NoteKindSemantics.isHighlight(it) && it.bookKey !in hiddenBookKeys },
        notes = annotations.count { NoteKindSemantics.isThought(it) && it.bookKey !in hiddenBookKeys },
        savedWords = savedWordsCount,
        formatsRead = formats.size,
        rereadBooks = rereadKeys.size,
        longestStreak = longestStreak,
    )
}

// ── Shared UI pieces ────────────────────────────────────────────────────────

@Composable
internal fun StatsBarChart(
    values: List<Long>,
    labels: List<String>,
    modifier: Modifier = Modifier,
    selectedIndex: Int? = null,
    onSelect: ((Int) -> Unit)? = null,
    barColor: Color = Reed.primary,
    labelColor: Color = Reed.secondaryText,
    trackColor: Color = Reed.trackFill,
    heightDp: Int = 120,
    barSpacingDp: Int = 3,
    showLabelAt: (Int) -> Boolean = { true },
) {
    val maxVal = (values.maxOrNull() ?: 0L).coerceAtLeast(1L)
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().height(heightDp.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(barSpacingDp.dp),
        ) {
            values.forEachIndexed { i, v ->
                val selectCb = onSelect
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .then(if (selectCb != null) Modifier.clickable { selectCb(i) } else Modifier),
                    verticalArrangement = Arrangement.Bottom,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (v > 0L) {
                        val frac = (v.toFloat() / maxVal.toFloat()).coerceIn(0.05f, 1f)
                        val alphaSelected = selectedIndex == null || selectedIndex == i
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .fillMaxHeight(frac)
                                .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                .background(if (alphaSelected) barColor else barColor.copy(alpha = 0.35f)),
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp)
                                .clip(RoundedCornerShape(1.dp))
                                .background(trackColor),
                        )
                    }
                }
            }
        }
        if (labels.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            ) {
                labels.forEachIndexed { i, label ->
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        if (showLabelAt(i)) {
                            Text(
                                text = label,
                                fontSize = 10.sp,
                                color = labelColor,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Horizontal bar + right percentage row used by share & preference cards. */
@Composable
internal fun StatsHorizontalShareRow(
    label: String,
    fraction: Float,
    percentText: String,
    modifier: Modifier = Modifier,
    barColor: Color = Reed.primary,
    trackColor: Color = Reed.trackFill,
    textColor: Color = Reed.primaryText,
    subColor: Color = Reed.secondaryText,
    labelWidth: Dp? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (labelWidth != null) {
            Text(label, fontSize = 14.sp, color = textColor, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(labelWidth))
        } else {
            Text(label, fontSize = 14.sp, color = textColor, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.width(12.dp))
        Box(
            modifier = Modifier
                .then(if (labelWidth != null) Modifier.weight(1f) else Modifier.width(96.dp))
                .height(7.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(trackColor),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction.coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(4.dp))
                    .background(barColor),
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = percentText,
            fontSize = 13.sp,
            color = subColor,
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = if (labelWidth != null) Modifier.width(46.dp) else Modifier,
        )
    }
}

@Composable
internal fun StatsHexagonBadge(
    iconRes: Int,
    unlocked: Boolean,
    modifier: Modifier = Modifier,
) {
    val primary = Reed.primary
    val cardBorder = Reed.cardBorder
    val chipBg = Reed.chipFill
    val lockedIcon = Reed.secondaryText.copy(alpha = 0.55f)
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val path = Path().apply {
                moveTo(w * 0.5f, 0f)
                lineTo(w, h * 0.25f)
                lineTo(w, h * 0.75f)
                lineTo(w * 0.5f, h)
                lineTo(0f, h * 0.75f)
                lineTo(0f, h * 0.25f)
                close()
            }
            if (unlocked) {
                drawPath(
                    path = path,
                    brush = Brush.linearGradient(
                        colors = listOf(primary, primary.copy(alpha = 0.76f)),
                        start = Offset(0f, 0f),
                        end = Offset(w, h),
                    ),
                )
                drawPath(
                    path = path,
                    color = Color(0xFFF0D38A),
                    style = Stroke(width = 2.dp.toPx()),
                )
            } else {
                drawPath(path = path, color = chipBg)
                drawPath(
                    path = path,
                    color = cardBorder,
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            }
        }
        ReedIcon(
            resId = iconRes,
            modifier = Modifier.fillMaxSize(0.42f),
            tint = if (unlocked) Color.White else lockedIcon,
        )
    }
}

@Composable
internal fun StatsRadioDialog(
    title: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                options.forEachIndexed { index, label ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                onSelect(index)
                                onDismiss()
                            }
                            .padding(vertical = 8.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = index == selectedIndex,
                            onClick = {
                                onSelect(index)
                                onDismiss()
                            },
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(label, fontSize = 16.sp, color = Reed.primaryText)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(t("Cancel")) }
        },
    )
}

/** Internal goal editor bottom sheet (does not depend on home.ReadingGoalSheet). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StatsGoalEditSheet(
    initialGoals: ReadingGoals,
    onDismiss: () -> Unit,
    onSaved: (ReadingGoals) -> Unit,
) {
    val context = LocalContext.current
    var dailyMinutes by remember { mutableStateOf(initialGoals.dailyMinutes) }
    var dailyWords by remember { mutableStateOf(initialGoals.dailyWords) }
    var yearlyBooks by remember { mutableStateOf(initialGoals.yearlyBooks) }

    ReedSheet(onDismiss = onDismiss) {
        ReedSheetHeader(
            title = t("Reading Goals"),
            subtitle = t("Set daily time, daily words and yearly book goals"),
        )
        ReedSheetScrollContent {
            ReedSection(title = t("Daily reading time")) {
                ReedRow(
                    title = t("Minutes per day"),
                    subtitle = t("{n} min selected · 0 turns goal off").replace("{n}", dailyMinutes.toString()),
                    onClick = null,
                    showChevron = false,
                    trailing = {
                        ReedStepper(
                            value = dailyMinutes,
                            onChange = { dailyMinutes = it },
                            min = 0,
                            max = ReadingGoal.MAX_MINUTES,
                            step = 5,
                        )
                    },
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(0, 15, 30, 45, 60, 90).forEach { preset ->
                        ReedChip(
                            label = if (preset == 0) t("Goal off") else t("{n} min").replace("{n}", preset.toString()),
                            selected = dailyMinutes == preset,
                            onClick = { dailyMinutes = preset },
                        )
                    }
                }
            }

            ReedSection(title = t("Daily word count")) {
                ReedRow(
                    title = t("Words per day"),
                    subtitle = t("{n} words selected · 0 turns goal off").replace("{n}", dailyWords.toString()),
                    onClick = null,
                    showChevron = false,
                    trailing = {
                        ReedStepper(
                            value = dailyWords,
                            onChange = { dailyWords = it },
                            min = 0,
                            max = ReadingGoals.MAX_DAILY_WORDS,
                            step = 500,
                        )
                    },
                )
            }

            ReedSection(title = t("Yearly books goal")) {
                ReedRow(
                    title = t("Books finished per year"),
                    subtitle = t("{n} books selected · 0 turns goal off").replace("{n}", yearlyBooks.toString()),
                    onClick = null,
                    showChevron = false,
                    trailing = {
                        ReedStepper(
                            value = yearlyBooks,
                            onChange = { yearlyBooks = it },
                            min = 0,
                            max = 365,
                            step = 1,
                        )
                    },
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(12, 24, 36, 52).forEach { preset ->
                        ReedChip(
                            label = preset.toString(),
                            selected = yearlyBooks == preset,
                            onClick = { yearlyBooks = preset },
                        )
                    }
                }
            }
        }
        Button(
            onClick = {
                val saved = ReadingGoals.of(
                    dailyWords = dailyWords,
                    dailyMinutes = dailyMinutes,
                    yearlyBooks = yearlyBooks,
                )
                StatsPrefs(context).saveGoals(saved)
                GoalHistoryStore.recordGoalSnapshot(context, saved, statsLocalTodayIso().epochDay)
                onSaved(saved)
                onDismiss()
            },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Reed.primary,
                contentColor = Color.White,
            ),
        ) {
            Text(t("Save"), fontSize = 16.sp, fontWeight = FontWeight.Medium)
        }
    }
}

/** Empty hint line used inside cards when a module has no data yet. */
@Composable
internal fun StatsEmptyHint(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        fontSize = 13.sp,
        lineHeight = 19.sp,
        color = Reed.secondaryText,
        textAlign = TextAlign.Center,
        modifier = modifier.fillMaxWidth().padding(vertical = 12.dp),
    )
}

/** Compact share row label used in exports. */
internal fun statsPercentText(fraction: Double): String =
    String.format(Locale.US, "%.1f%%", (fraction.coerceIn(0.0, 1.0)) * 100.0)

internal fun statsCompactWords(words: Long): String = formatCompactCount(words.coerceAtLeast(0L))
