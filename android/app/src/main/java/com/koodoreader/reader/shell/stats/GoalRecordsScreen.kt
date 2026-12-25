package com.koodoreader.reader.shell.stats

import android.app.Application
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.koodoreader.feature.stats.IsoDay
import com.koodoreader.feature.stats.ReadingGoals
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.LibraryPrefs
import com.koodoreader.reader.shell.ShellDataHub
import com.koodoreader.reader.shell.StatsPrefs
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedBackBar
import com.koodoreader.reader.shell.ui.ReedCard
import com.koodoreader.reader.shell.ui.ReedIcon

private const val MIN_GOAL_YEAR = 2000

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GoalRecordsScreen(
    onBack: () -> Unit,
    onOpenGoalSheet: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val app = context.applicationContext as Application
    val hub = remember(context) { ShellDataHub.get(app) }
    val statsPrefs = remember(context) { StatsPrefs(context) }
    val statsViewPrefs = remember(context) { StatsViewPrefs.get(context) }
    val libraryPrefs = remember(context) { LibraryPrefs(context) }

    val books by hub.books.collectAsStateWithLifecycle()
    val sessions by hub.sessions.collectAsStateWithLifecycle()
    val manualEntries by hub.manualEntries.collectAsStateWithLifecycle()
    val minSec by statsViewPrefs.minSessionSeconds.collectAsStateWithLifecycle()

    val resumeTick = statsRememberResumeTick()
    LaunchedEffect(Unit) { hub.refresh() }

    var goals by remember { mutableStateOf(statsPrefs.loadGoals()) }
    var goalPeriods by remember { mutableStateOf(GoalHistoryStore.loadPeriods(context)) }

    val today = remember(resumeTick) { statsLocalTodayIso() }
    val todayEpochDay = today.epochDay
    val currentYear = today.year
    var selectedYear by remember(today.year) { mutableStateOf(today.year) }
    LaunchedEffect(today.year) {
        if (selectedYear > today.year) selectedYear = today.year
    }

    var showInternalGoalSheet by remember { mutableStateOf(false) }

    val trashedKeys = remember(libraryPrefs, resumeTick) { libraryPrefs.trashed() }
    // D-ST-02 + canonical session filter: goal records must match the main stats
    // screen, never counting private or trashed books nor sub-threshold sessions.
    val hiddenKeys = remember(books, trashedKeys) {
        books.filter { it.isPrivate || it.key in trashedKeys }.map { it.key }.toSet() + trashedKeys
    }
    val filteredSessions = remember(sessions, hiddenKeys, minSec) {
        effectiveSessionsForStats(sessions.filter { it.bookKey !in hiddenKeys }, minSec.toLong())
    }
    val filteredManual = remember(manualEntries, hiddenKeys) {
        manualEntries.filter { it.bookKey == null || it.bookKey !in hiddenKeys }
    }
    val secondsByDay = remember(filteredSessions, filteredManual) {
        val out = LinkedHashMap<Long, Long>()
        for (s in filteredSessions) out[s.day.epochDay] = (out[s.day.epochDay] ?: 0L) + s.seconds
        for (e in filteredManual) {
            val ep = statsManualEpochDay(e) ?: continue
            out[ep] = (out[ep] ?: 0L) + e.seconds
        }
        out
    }
    val wordsByDay = remember(filteredSessions, filteredManual) {
        val out = LinkedHashMap<Long, Long>()
        for (s in filteredSessions) out[s.day.epochDay] = (out[s.day.epochDay] ?: 0L) + s.words
        for (e in filteredManual) {
            val ep = statsManualEpochDay(e) ?: continue
            out[ep] = (out[ep] ?: 0L) + e.words
        }
        out
    }
    val earliestActivityEpochDay = remember(filteredSessions, filteredManual) {
        val sessionMin = filteredSessions.minOfOrNull { it.day.epochDay }
        val manualMin = filteredManual.mapNotNull { statsManualEpochDay(it) }.minOrNull()
        when {
            sessionMin == null -> manualMin
            manualMin == null -> sessionMin
            else -> minOf(sessionMin, manualMin)
        }
    }

    // Bootstrap the history table on first entry and sync goal edits made while away.
    LaunchedEffect(resumeTick, todayEpochDay, earliestActivityEpochDay, goals) {
        val loaded = statsPrefs.loadGoals()
        if (loaded != goals) goals = loaded
        goalPeriods = GoalHistoryStore.syncCurrentGoals(
            context = context,
            goals = loaded,
            todayEpochDay = todayEpochDay,
            earliestActivityEpochDay = earliestActivityEpochDay,
            firstDayOfCurrentYearEpochDay = IsoDay(today.year, 1, 1).epochDay,
        )
    }

    // React immediately when ReadingGoalSheet / StatsPrefs writes goals from elsewhere.
    DisposableEffect(context, statsPrefs) {
        val sp = GoalHistoryStore.preferences(context)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == GoalHistoryStore.KEY_GOAL_MINUTES || key == GoalHistoryStore.KEY_GOAL_WORDS) {
                val latest = statsPrefs.loadGoals()
                val nowIso = statsLocalTodayIso()
                goals = latest
                goalPeriods = GoalHistoryStore.recordGoalSnapshot(context, latest, nowIso.epochDay)
            }
        }
        sp.registerOnSharedPreferenceChangeListener(listener)
        onDispose { sp.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    val fallbackGoalPair = Pair(goals.dailyMinutes, goals.dailyWords)
    val markAtDay: (Long) -> GoalDayMark = { dayEpoch ->
        val (minGoal, wordGoal) = GoalHistoryLogic.goalForDay(goalPeriods, dayEpoch, fallbackGoalPair)
        GoalCalendarLogic.markForDay(dayEpoch, secondsByDay, wordsByDay, minGoal, wordGoal)
    }

    val streaks = remember(secondsByDay, wordsByDay, goals, goalPeriods, todayEpochDay) {
        GoalCalendarLogic.summarizeGoalStreaks(secondsByDay, wordsByDay, goals, todayEpochDay, goalPeriods)
    }
    val yearAllMetCount = remember(secondsByDay, wordsByDay, goals, goalPeriods, selectedYear, todayEpochDay) {
        val startEp = IsoDay(selectedYear, 1, 1).epochDay
        val endEp = minOf(IsoDay(selectedYear, 12, 31).epochDay, todayEpochDay)
        GoalCalendarLogic.countGoalMetDays(startEp, endEp, secondsByDay, wordsByDay, goals, goalPeriods)
    }

    val openGoalEditor: () -> Unit = {
        if (onOpenGoalSheet != null) {
            onOpenGoalSheet()
        } else {
            showInternalGoalSheet = true
        }
    }

    Column(modifier = modifier.fillMaxSize().background(Reed.pageBg)) {
        ReedBackBar(title = t("Goal Achievement Records"), onBack = onBack)

        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item(key = "goal-summary") {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    ReedCard {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp, horizontal = 8.dp),
                        ) {
                            GoalStatColumn(
                                number = streaks.first,
                                iconRes = R.drawable.ic_r_calendar_check,
                                label = t("Total achieved"),
                                modifier = Modifier.weight(1f),
                            )
                            GoalStatColumn(
                                number = streaks.second,
                                iconRes = R.drawable.ic_r_flame,
                                label = t("Current streak"),
                                modifier = Modifier.weight(1f),
                            )
                            GoalStatColumn(
                                number = streaks.third,
                                iconRes = R.drawable.ic_r_trophy,
                                label = t("Longest streak"),
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    ReedCard {
                        Column(modifier = Modifier.padding(16.dp)) {
                            val hasDailyGoal = goals.dailyMinutes > 0 || goals.dailyWords > 0
                            if (hasDailyGoal) {
                                val parts = ArrayList<String>()
                                if (goals.dailyMinutes > 0) {
                                    parts.add(t("Daily {m} min").replace("{m}", goals.dailyMinutes.toString()))
                                }
                                if (goals.dailyWords > 0) {
                                    parts.add(t("Daily {w} words").replace("{w}", goals.dailyWords.toString()))
                                }
                                Text(
                                    text = t("Current goal:") + parts.joinToString(" · "),
                                    fontSize = 15.sp,
                                    lineHeight = 22.sp,
                                    color = Reed.primaryText,
                                )
                            } else {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = t("No daily goal set"),
                                        fontSize = 14.sp,
                                        color = Reed.secondaryText,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = t("Set goal"),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = Reed.primary,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .clickable(onClick = openGoalEditor)
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                    )
                                }
                            }
                            if (goals.yearlyBooks > 0) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = t("Yearly book goal: {n}").replace("{n}", goals.yearlyBooks.toString()),
                                    fontSize = 13.sp,
                                    color = Reed.secondaryText,
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                            Button(
                                onClick = openGoalEditor,
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Reed.primary,
                                    contentColor = Color.White,
                                ),
                            ) {
                                Text(t("Adjust goal"), fontSize = 15.sp)
                            }
                        }
                    }
                }
            }

            item(key = "year-switcher") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val canGoPrev = GoalCalendarLogic.canStepToYear(selectedYear - 1, currentYear, MIN_GOAL_YEAR)
                    val canGoNext = GoalCalendarLogic.canStepToYear(selectedYear + 1, currentYear, MIN_GOAL_YEAR)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .clickable(enabled = canGoPrev) {
                                    if (canGoPrev) selectedYear -= 1
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            ReedIcon(
                                resId = R.drawable.ic_r_chevron_left,
                                modifier = Modifier.size(26.dp).alpha(if (canGoPrev) 1f else 0.35f),
                                tint = Reed.primaryText,
                            )
                        }
                        Text(
                            text = statsYearLabel(selectedYear) + " · " +
                                t("Achieved {n} days").replace("{n}", yearAllMetCount.toString()),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = Reed.primaryText,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .clickable(enabled = canGoNext) {
                                    if (canGoNext) selectedYear += 1
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            ReedIcon(
                                resId = R.drawable.ic_r_chevron_right,
                                modifier = Modifier.size(26.dp).alpha(if (canGoNext) 1f else 0.35f),
                                tint = Reed.primaryText,
                            )
                        }
                    }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier.size(12.dp).clip(CircleShape).background(Reed.primary),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(text = t("All goals met"), fontSize = 13.sp, color = Reed.secondaryText)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .border(1.8.dp, Reed.primary, CircleShape),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(text = t("One goal met"), fontSize = 13.sp, color = Reed.secondaryText)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(Reed.secondaryText.copy(alpha = 0.35f)),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(text = t("Read (no goal set)"), fontSize = 13.sp, color = Reed.secondaryText)
                        }
                    }
                }
            }

            val monthsToShow = if (selectedYear == today.year) {
                (today.month downTo 1).toList()
            } else {
                (12 downTo 1).toList()
            }

            monthsToShow.forEach { month ->
                item(key = "month-$selectedYear-$month") {
                    val monthAllMet = remember(secondsByDay, wordsByDay, goals, goalPeriods, selectedYear, month, todayEpochDay) {
                        var count = 0
                        GoalCalendarLogic.monthWeeks(selectedYear, month).flatten().forEach { day ->
                            if (day > 0) {
                                val ep = IsoDay(selectedYear, month, day).epochDay
                                if (ep <= todayEpochDay && markAtDay(ep) == GoalDayMark.ALL_MET) count++
                            }
                        }
                        count
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = statsMonthLabel(month),
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = Reed.primaryText,
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                text = t("Achieved {n} days").replace("{n}", monthAllMet.toString()),
                                fontSize = 13.sp,
                                color = Reed.secondaryText,
                            )
                        }

                        val weekdays = statsWeekdayShort()
                        Row(modifier = Modifier.fillMaxWidth()) {
                            weekdays.forEach { wd ->
                                Box(
                                    modifier = Modifier.weight(1f).height(30.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(text = wd, fontSize = 13.sp, color = Reed.secondaryText)
                                }
                            }
                        }

                        GoalCalendarLogic.monthWeeks(selectedYear, month).forEach { week ->
                            Row(modifier = Modifier.fillMaxWidth()) {
                                week.forEach { day ->
                                    Box(
                                        modifier = Modifier.weight(1f).height(44.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (day != 0) {
                                            val epochDay = IsoDay(selectedYear, month, day).epochDay
                                            val isFuture = epochDay > todayEpochDay
                                            val mark = if (isFuture) {
                                                GoalDayMark.NONE
                                            } else {
                                                markAtDay(epochDay)
                                            }
                                            when (mark) {
                                                GoalDayMark.ALL_MET -> {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(36.dp)
                                                            .clip(CircleShape)
                                                            .background(Reed.primary),
                                                        contentAlignment = Alignment.Center,
                                                    ) {
                                                        Text(
                                                            text = day.toString(),
                                                            fontSize = 15.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            color = Color.White,
                                                        )
                                                    }
                                                }
                                                GoalDayMark.ONE_MET -> {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(36.dp)
                                                            .border(2.dp, Reed.primary, CircleShape),
                                                        contentAlignment = Alignment.Center,
                                                    ) {
                                                        Text(
                                                            text = day.toString(),
                                                            fontSize = 15.sp,
                                                            fontWeight = FontWeight.Medium,
                                                            color = Reed.primaryText,
                                                        )
                                                    }
                                                }
                                                GoalDayMark.READ_ONLY -> {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(32.dp)
                                                            .clip(CircleShape)
                                                            .background(Reed.secondaryText.copy(alpha = 0.15f)),
                                                        contentAlignment = Alignment.Center,
                                                    ) {
                                                        Text(
                                                            text = day.toString(),
                                                            fontSize = 14.sp,
                                                            color = Reed.secondaryText,
                                                        )
                                                    }
                                                }
                                                GoalDayMark.NONE -> {
                                                    Text(
                                                        text = day.toString(),
                                                        fontSize = 15.sp,
                                                        color = if (isFuture) {
                                                            Reed.secondaryText.copy(alpha = 0.42f)
                                                        } else {
                                                            Reed.primaryText
                                                        },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showInternalGoalSheet) {
        StatsGoalEditSheet(
            initialGoals = goals,
            onDismiss = { showInternalGoalSheet = false },
            onSaved = { saved: ReadingGoals ->
                goals = saved
                goalPeriods = GoalHistoryStore.recordGoalSnapshot(context, saved, statsLocalTodayIso().epochDay)
            },
        )
    }
}

@Composable
private fun GoalStatColumn(
    number: Int,
    iconRes: Int,
    label: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = number.toString(),
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                color = Reed.primaryText,
            )
            Spacer(Modifier.width(3.dp))
            Text(
                text = t("Days unit"),
                fontSize = 15.sp,
                color = Reed.secondaryText,
                modifier = Modifier.padding(bottom = 3.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            ReedIcon(iconRes, Modifier.size(16.dp), Reed.primary)
            Spacer(Modifier.width(4.dp))
            Text(text = label, fontSize = 13.sp, color = Reed.secondaryText)
        }
    }
}
