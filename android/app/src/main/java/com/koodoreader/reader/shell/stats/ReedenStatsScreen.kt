package com.koodoreader.reader.shell.stats

import android.app.Application
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.engine.annotate.AnnotationKind
import com.koodoreader.feature.stats.IsoDay
import com.koodoreader.feature.stats.ManualStatEntry
import com.koodoreader.feature.stats.ReadingSession
import com.koodoreader.feature.stats.StatsPeriod
import com.koodoreader.feature.stats.platform.StatsDatabase
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.LibraryPrefs
import com.koodoreader.reader.shell.LocalI18n
import com.koodoreader.reader.shell.NoteKindSemantics
import com.koodoreader.reader.shell.NoteListItem
import com.koodoreader.reader.shell.PrivateBooksGate
import com.koodoreader.reader.shell.ShellDataHub
import com.koodoreader.reader.shell.StatsPrefs
import com.koodoreader.reader.shell.org.BookOrgStore
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedCard
import com.koodoreader.reader.shell.ui.ReedChevron
import com.koodoreader.reader.shell.ui.ReedChip
import com.koodoreader.reader.shell.ui.ReedCover
import com.koodoreader.reader.shell.ui.ReedDivider
import com.koodoreader.reader.shell.ui.ReedHeader
import com.koodoreader.reader.shell.ui.ReedIcon
import com.koodoreader.reader.shell.ui.ReedIconButton
import com.koodoreader.reader.shell.ui.ReedMenuItem
import com.koodoreader.reader.shell.ui.ReedMoreButton
import com.koodoreader.reader.shell.ui.ReedPopupMenu
import com.koodoreader.reader.shell.ui.ReedRow
import com.koodoreader.reader.shell.ui.ReedSection
import com.koodoreader.reader.shell.ui.ReedSegmented
import com.koodoreader.reader.shell.ui.ReedSheet
import com.koodoreader.reader.shell.ui.ReedSheetHeader
import com.koodoreader.reader.shell.ui.ReedSwitch
import com.koodoreader.reader.shell.ui.formatCompactCount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

private val StatsPeriodsOrder = listOf(
    StatsPeriod.DAY,
    StatsPeriod.WEEK,
    StatsPeriod.MONTH,
    StatsPeriod.YEAR,
    StatsPeriod.ALL,
)

@Composable
fun ReedenStatsScreen(
    onOpenMyReading: () -> Unit,
    onOpenGoalRecords: () -> Unit,
    onOpenAchievements: () -> Unit,
    onOpenAnnualReport: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenBook: (bookKey: String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenClassicStats: (() -> Unit)? = null,
    onOpenTagBooks: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as Application
    val hub = remember(context) { ShellDataHub.get(app) }
    val prefs = remember(context) { StatsViewPrefs.get(context) }
    val statsPrefs = remember(context) { StatsPrefs(context) }
    val orgStore = remember(context) { BookOrgStore.get(context) }

    val books by hub.books.collectAsStateWithLifecycle()
    val annotations by hub.annotations.collectAsStateWithLifecycle()
    val words by hub.words.collectAsStateWithLifecycle()
    val sessions by hub.sessions.collectAsStateWithLifecycle()
    val manualEntries by hub.manualEntries.collectAsStateWithLifecycle()
    val progressFractions by hub.progressFractions.collectAsStateWithLifecycle()
    val finishedAtMap by hub.finishedAt.collectAsStateWithLifecycle()
    val orgSnapshot by orgStore.snapshot.collectAsStateWithLifecycle()

    val enabledModules by prefs.modules.collectAsStateWithLifecycle()
    val enabledMetrics by prefs.metrics.collectAsStateWithLifecycle()
    val minSec by prefs.minSessionSeconds.collectAsStateWithLifecycle()
    val averageByReadingDays by prefs.averageByReadingDays.collectAsStateWithLifecycle()

    val resumeTick = statsRememberResumeTick()
    LaunchedEffect(Unit) { hub.refresh() }

    val libraryPrefs = remember(context) { LibraryPrefs(context) }
    val gateUnlocked by PrivateBooksGate.shared(libraryPrefs).unlockedFlow.collectAsStateWithLifecycle()
    val trashedKeys = remember(libraryPrefs, resumeTick) { libraryPrefs.trashed() }
    val shelvesMap = remember(libraryPrefs, resumeTick) { libraryPrefs.shelves() }
    var maxPageSec by remember(statsPrefs, resumeTick) { mutableStateOf(statsPrefs.loadMaxPageSeconds()) }
    val goals = remember(statsPrefs, resumeTick) { statsPrefs.loadGoals() }

    val hiddenSessionBookKeys = remember(books, trashedKeys) {
        books.filter { it.key in trashedKeys || it.isPrivate }.map { it.key }.toSet() + trashedKeys
    }
    // D-ST-02: stats covers, book counts and durations never include private or
    // trashed books, regardless of the shelf's showPrivate switch or unlock state.
    val activeBooks = remember(books, trashedKeys) {
        books.filter { it.key !in trashedKeys && !it.isPrivate }
    }
    val activeBooksByKey = remember(activeBooks) { activeBooks.associateBy { it.key } }

    var periodIndex by rememberSaveable { mutableStateOf(0) }
    var periodOffset by rememberSaveable { mutableStateOf(0) }
    val period = StatsPeriodsOrder[periodIndex.coerceIn(0, StatsPeriodsOrder.size - 1)]

    val today = remember(resumeTick) { statsLocalTodayIso() }
    val earliest = remember(sessions, manualEntries) { statsEarliestIsoDay(sessions, manualEntries) }

    val slice = remember(
        period, periodOffset, today, earliest, sessions, manualEntries,
        hiddenSessionBookKeys, minSec, averageByReadingDays,
    ) {
        computeStatsPeriodSlice(
            period = period,
            offset = periodOffset,
            today = today,
            earliest = earliest,
            sessions = sessions,
            manualEntries = manualEntries,
            hiddenBookKeys = hiddenSessionBookKeys,
            minSessionSeconds = minSec,
            averageByReadingDays = averageByReadingDays,
        )
    }

    val allSecondsByDay = remember(sessions, manualEntries, hiddenSessionBookKeys, minSec) {
        val map = HashMap<Long, Long>()
        sessions.forEach {
            if (it.bookKey !in hiddenSessionBookKeys && (minSec <= 0 || it.seconds >= minSec)) {
                map[it.day.epochDay] = (map[it.day.epochDay] ?: 0L) + it.seconds
            }
        }
        manualEntries.forEach { e ->
            if (e.bookKey == null || e.bookKey !in hiddenSessionBookKeys) {
                val ep = statsManualEpochDay(e)
                if (ep != null) map[ep] = (map[ep] ?: 0L) + e.seconds
            }
        }
        map
    }

    val allSecondsByBook = remember(sessions, manualEntries, hiddenSessionBookKeys, minSec) {
        val map = HashMap<String, Long>()
        sessions.forEach { s ->
            if (s.bookKey !in hiddenSessionBookKeys && (minSec <= 0 || s.seconds >= minSec)) {
                map[s.bookKey] = (map[s.bookKey] ?: 0L) + s.seconds
            }
        }
        manualEntries.forEach { e ->
            val bk = e.bookKey
            if (!bk.isNullOrBlank() && bk !in hiddenSessionBookKeys) {
                map[bk] = (map[bk] ?: 0L) + e.seconds
            }
        }
        map
    }

    val badges = remember(
        books, hiddenSessionBookKeys, sessions, manualEntries, annotations, words,
        progressFractions, orgSnapshot, goals, today, minSec,
    ) {
        AchievementsLogic.compute(
            buildStatsBadgeInput(
                books = books,
                hiddenBookKeys = hiddenSessionBookKeys,
                sessions = sessions,
                manualEntries = manualEntries,
                annotations = annotations,
                savedWordsCount = countVisibleSavedWords(words, hiddenSessionBookKeys),
                progressFractions = progressFractions,
                orgSnapshot = orgSnapshot,
                goals = goals,
                todayEpochDay = today.epochDay,
                minSessionSeconds = minSec.toLong(),
            ),
        )
    }

    val overviewActiveBookKeys = remember(activeBooks) { activeBooks.map { it.key } }
    val overviewThoughtEpochDays = remember(annotations, hiddenSessionBookKeys) {
        annotations.mapNotNull { item ->
            if (!NoteKindSemantics.isThought(item) || item.bookKey in hiddenSessionBookKeys) {
                null
            } else {
                statsNoteEpochDay(item)
            }
        }
    }
    val isAllTimePeriod = slice.period == StatsPeriod.ALL
    // Single source of truth for summary cards and the share summary.
    val curTotals = remember(
        slice.startEpoch, slice.endEpoch, isAllTimePeriod, today, sessions, manualEntries,
        hiddenSessionBookKeys, minSec, averageByReadingDays, finishedAtMap,
        overviewActiveBookKeys, overviewThoughtEpochDays,
    ) {
        computeOverviewPeriodTotals(
            startEpoch = slice.startEpoch,
            endEpoch = slice.endEpoch,
            isAllTime = isAllTimePeriod,
            todayEpochDay = today.epochDay,
            sessions = sessions,
            manualEntries = manualEntries,
            hiddenBookKeys = hiddenSessionBookKeys,
            minSessionSeconds = minSec,
            averageByReadingDays = averageByReadingDays,
            finishedAtByKey = finishedAtMap,
            activeBookKeys = overviewActiveBookKeys,
            noteEpochDays = overviewThoughtEpochDays,
        )
    }

    val i18n = LocalI18n.current
    val currentLanguage by i18n.language.collectAsStateWithLifecycle()
    val deviceLocale = LocalConfiguration.current.locales[0]
    val isChineseUi = isChineseLanguage(currentLanguage) ||
        (currentLanguage.equals("system", ignoreCase = true) && isChineseLanguage(deviceLocale.language))
    val periodTitle = formatPeriodNavTitle(
        period = period,
        start = slice.range.start,
        end = slice.range.end,
        isChinese = isChineseUi,
        nonChineseMonthLabel = t("Month {m}, {y}")
            .replace("{m}", slice.range.start.month.toString())
            .replace("{y}", slice.range.start.year.toString()),
        nonChineseYearLabel = statsYearLabel(slice.range.start.year),
        allTimeLabel = t("All time"),
    )

    var menuExpanded by remember { mutableStateOf(false) }
    var showWidgetSheet by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showResetDialog by remember { mutableStateOf(false) }
    var resetting by remember { mutableStateOf(false) }
    var showManualSheet by remember { mutableStateOf(false) }
    var showTransferSheet by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val dao = remember(context) { StatsDatabase.get(context).readingSessionDao() }

    val lblDuration = t("Total duration")
    val lblWords = t("Total words")
    val lblReadingDays = t("Reading days")
    val lblBooksTouched = t("Books read")
    val lblBooksFinished = t("Books finished")
    val shareTitleBase = t("Reading Stats")
    val shareDurationStr = statsFormatDuration(curTotals.totalSeconds)
    val shareWordsStr = formatCompactCount(curTotals.totalWords)
    val shareReadingDaysStr = t("{n} days").replace("{n}", curTotals.activeDays.toString())
    val shareBooksTouchedStr = t("{n} books").replace("{n}", curTotals.booksTouched.toString())
    val shareBooksFinishedCount = StatsRangeLogic.countFinishedInEpochDays(
        finishedAtByKey = finishedAtMap,
        bookKeys = activeBooks.map { it.key },
        startEpochDayInclusive = slice.startEpoch,
        endEpochDayInclusive = slice.endEpoch,
    )
    val shareBooksFinishedStr = t("{n} books").replace("{n}", shareBooksFinishedCount.toString())
    val chooserTitle = t("Share")
    val resetDoneTemplate = t("Deleted {n} short reading records")

    val menuItems = buildList {
        add(ReedMenuItem(label = t("My Reading"), icon = R.drawable.ic_r_books, onClick = onOpenMyReading))
        add(ReedMenuItem(label = t("Annual Reading Report"), icon = R.drawable.ic_r_calendar_check, onClick = onOpenAnnualReport))
        add(ReedMenuItem(label = t("Reading Achievements"), icon = R.drawable.ic_r_medal, onClick = onOpenAchievements))
        add(ReedMenuItem(label = t("Goal Achievement Records"), icon = R.drawable.ic_r_target, onClick = onOpenGoalRecords))
        add(ReedMenuItem(label = t("Add reading manually"), icon = R.drawable.ic_r_plus, onClick = { showManualSheet = true }))
        add(ReedMenuItem(label = t("Import reading data"), icon = R.drawable.ic_r_download, onClick = { showTransferSheet = true }))
        add(
            ReedMenuItem(
                label = t("Share"),
                icon = R.drawable.ic_r_share,
                onClick = {
                    val summary = buildString {
                        append(shareTitleBase).append(" · ").append(periodTitle).append('\n')
                        append(lblDuration).append(": ").append(shareDurationStr).append('\n')
                        append(lblWords).append(": ").append(shareWordsStr).append('\n')
                        append(lblReadingDays).append(": ").append(shareReadingDaysStr).append('\n')
                        append(lblBooksTouched).append(": ").append(shareBooksTouchedStr).append('\n')
                        append(lblBooksFinished).append(": ").append(shareBooksFinishedStr)
                    }
                    statsShareText(context, summary, chooserTitle)
                },
            ),
        )
        add(ReedMenuItem(label = t("Widget Management"), icon = R.drawable.ic_r_layout_grid, dividerBefore = true, onClick = { showWidgetSheet = true }))
        if (onOpenClassicStats != null) {
            add(ReedMenuItem(label = t("Classic stats"), icon = R.drawable.ic_r_chart, onClick = { onOpenClassicStats() }))
        }
        add(ReedMenuItem(label = t("Settings"), icon = R.drawable.ic_r_settings, onClick = { showSettingsSheet = true }))
        add(ReedMenuItem(label = t("Reset short-duration books"), icon = R.drawable.ic_r_list, onClick = { showResetDialog = true }))
    }

    val visibleModules = enabledModules
        .mapNotNull { name -> StatsModuleId.entries.firstOrNull { it.name == name } }
        .distinct()

    Column(modifier = modifier.fillMaxSize().background(Reed.pageBg)) {
        ReedHeader(
            title = t("Reading Stats"),
            actions = {
                ReedIconButton(
                    resId = R.drawable.ic_r_sliders,
                    onClick = { showWidgetSheet = true },
                )
                Box {
                    ReedMoreButton(onClick = { menuExpanded = true }, circle = true)
                    ReedPopupMenu(
                        expanded = menuExpanded,
                        onDismiss = { menuExpanded = false },
                        items = menuItems,
                        alignEnd = true,
                        anchorTopOffsetDp = 44,
                    )
                }
            },
        )

        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "period-controls") {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    ReedSegmented(
                        options = listOf(t("Day"), t("Week"), t("Month"), t("Year"), t("Period total short")),
                        selectedIndex = periodIndex,
                        onSelect = { idx ->
                            periodIndex = idx
                            periodOffset = 0
                        },
                    )
                    if (period != StatsPeriod.ALL) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            StatsSquareArrowButton(
                                iconRes = R.drawable.ic_r_chevron_left,
                                enabled = true,
                                onClick = { periodOffset -= 1 },
                            )
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(enabled = periodOffset != 0) { periodOffset = 0 }
                                    .padding(vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = periodTitle,
                                    fontSize = 19.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Reed.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            StatsSquareArrowButton(
                                iconRes = R.drawable.ic_r_chevron_right,
                                enabled = periodOffset < 0,
                                onClick = { if (periodOffset < 0) periodOffset += 1 },
                            )
                        }
                    } else {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text(
                                text = t("All time"),
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Bold,
                                color = Reed.primaryText,
                            )
                        }
                    }
                }
            }

            items(items = visibleModules, key = { it.name }) { module ->
                when (module) {
                    StatsModuleId.SUMMARY_CARDS -> SummaryCardsModule(
                        enabledMetrics = enabledMetrics,
                        slice = slice,
                        curTotals = curTotals,
                        periodOffset = periodOffset,
                        today = today,
                        earliest = earliest,
                        averageByReadingDays = averageByReadingDays,
                        minSessionSeconds = minSec,
                        sessions = sessions,
                        manualEntries = manualEntries,
                        annotations = annotations,
                        hiddenBookKeys = hiddenSessionBookKeys,
                        finishedAtByKey = finishedAtMap,
                        activeBooks = activeBooks,
                        progressFractions = progressFractions,
                        orgStatusOverrides = orgSnapshot.statusOverrides,
                        onOpenCustomize = { showWidgetSheet = true },
                        onOpenMyReading = onOpenMyReading,
                        onOpenManual = { showManualSheet = true },
                        onOpenTransfer = { showTransferSheet = true },
                    )
                    StatsModuleId.TIME_TREND -> TimeTrendModule(slice = slice, today = today)
                    StatsModuleId.HOURLY_PATTERN -> HourlyPatternModule(slice = slice)
                    StatsModuleId.PERIOD_SHARE -> PeriodShareModule(slice = slice)
                    StatsModuleId.RANKING -> RankingModule(
                        slice = slice,
                        allSecondsByBook = allSecondsByBook,
                        booksByKey = activeBooksByKey,
                        onOpenBook = onOpenBook,
                    )
                    StatsModuleId.PREFERENCES -> PreferencesModule(
                        slice = slice,
                        activeBooks = activeBooks,
                        shelvesMap = shelvesMap,
                        initialCategoryMode = shelvesMap.isNotEmpty(),
                    )
                    StatsModuleId.TAG_CLOUD -> TagCloudModule(
                        slice = slice,
                        activeBooks = activeBooks,
                        bookTags = orgSnapshot.bookTags,
                        annotations = annotations,
                        hiddenBookKeys = hiddenSessionBookKeys,
                        onOpenTagBooks = onOpenTagBooks,
                    )
                    StatsModuleId.AUTHOR_CLOUD -> AuthorCloudModule(
                        slice = slice,
                        allSecondsByBook = allSecondsByBook,
                        activeBooks = activeBooks,
                        onOpenBook = onOpenBook,
                    )
                    StatsModuleId.WEEKDAY_SHARE -> WeekdayShareModule(slice = slice)
                    StatsModuleId.FINISHED_BOOKS -> FinishedBooksModule(
                        activeBooks = activeBooks,
                        finishedAtByKey = finishedAtMap,
                        slice = slice,
                        onOpenBook = onOpenBook,
                    )
                    StatsModuleId.HEATMAP -> HeatmapModule(
                        secondsByDay = allSecondsByDay,
                        today = today,
                    )
                    StatsModuleId.ACHIEVEMENTS_CARD -> AchievementsPreviewModule(
                        badges = badges,
                        onOpenAchievements = onOpenAchievements,
                    )
                }
            }
        }
    }

    if (showWidgetSheet) {
        StatsWidgetManagementSheet(
            prefs = prefs,
            enabledModules = enabledModules,
            enabledMetrics = enabledMetrics,
            onDismiss = { showWidgetSheet = false },
        )
    }

    if (showManualSheet) {
        ManualStatsSheet(
            initialBookKey = null,
            onDismiss = { showManualSheet = false },
        )
    }

    if (showTransferSheet) {
        ReadingDataTransferSheet(
            onOpenBackup = onOpenBackup,
            onDismiss = { showTransferSheet = false },
        )
    }

    if (showSettingsSheet) {
        StatsSettingsSheet(
            prefs = prefs,
            minSec = minSec,
            averageByReadingDays = averageByReadingDays,
            maxPageSec = maxPageSec,
            onMaxPageSecChange = { sec ->
                statsPrefs.saveMaxPageSeconds(sec)
                maxPageSec = sec
            },
            onDismiss = { showSettingsSheet = false },
        )
    }

    if (showResetDialog) {
        val shortCount = sessions.count { it.seconds < 60L }
        AlertDialog(
            onDismissRequest = { if (!resetting) showResetDialog = false },
            title = { Text(t("Reset short-duration books")) },
            text = {
                Text(
                    t("This will permanently delete {n} reading records shorter than 60 seconds.")
                        .replace("{n}", shortCount.toString()),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !resetting,
                    onClick = {
                        showResetDialog = false
                        resetting = true
                        scope.launch {
                            val keys = sessions.filter { it.seconds < 60L }.map { it.key }
                            withContext(Dispatchers.IO) {
                                for (k in keys) {
                                    runCatching { dao.deleteByKey(k) }
                                }
                            }
                            hub.refresh()
                            resetting = false
                            Toast.makeText(
                                context,
                                resetDoneTemplate.replace("{n}", keys.size.toString()),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                ) {
                    Text(t("Confirm"), color = Reed.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }, enabled = !resetting) {
                    Text(t("Cancel"))
                }
            },
        )
    }
}

@Composable
private fun StatsSquareArrowButton(iconRes: Int, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Reed.cardBg)
            .border(1.dp, Reed.cardBorder, RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        ReedIcon(
            resId = iconRes,
            modifier = Modifier.size(22.dp).alpha(if (enabled) 1f else 0.35f),
            tint = Reed.primaryText,
        )
    }
}

@Composable
private fun StatModuleCard(
    title: String,
    modifier: Modifier = Modifier,
    headerTrailing: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    ReedCard(modifier = modifier) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Reed.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (headerTrailing != null) {
                    Spacer(Modifier.width(8.dp))
                    headerTrailing()
                }
            }
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

// ── 1. Summary metric card (Reeden single big card, 2 columns) ───────────────

private class OverviewCellModel(
    val label: String,
    val valueText: String,
    val iconRes: Int,
    val deltaText: String?,
    val deltaAccent: Boolean,
    val fallbackNote: String,
    val onClick: (() -> Unit)?,
)

@Composable
private fun durationDeltaPair(current: Long, previous: Long?, flatLabel: String): Pair<String, Boolean>? {
    if (previous == null) return null
    val diff = current - previous
    if (diff == 0L) return flatLabel to false
    val magnitude = statsFormatDuration(if (diff > 0L) diff else -diff)
    val text = (if (diff > 0L) "↑ " else "↓ ") + magnitude
    return text to true
}

private fun numericDeltaPair(current: Long, previous: Long?, flatLabel: String): Pair<String, Boolean>? {
    if (previous == null) return null
    return StatsDeltaLogic.formatDelta(current, previous, flatLabel = flatLabel) to (current != previous)
}

@Composable
private fun SummaryCardsModule(
    enabledMetrics: List<String>,
    slice: StatsPeriodSlice,
    curTotals: OverviewPeriodTotals,
    periodOffset: Int,
    today: IsoDay,
    earliest: IsoDay,
    averageByReadingDays: Boolean,
    minSessionSeconds: Int,
    sessions: List<ReadingSession>,
    manualEntries: List<ManualStatEntry>,
    annotations: List<NoteListItem>,
    hiddenBookKeys: Set<String>,
    finishedAtByKey: Map<String, Long>,
    activeBooks: List<BookEntity>,
    progressFractions: Map<String, Double>,
    orgStatusOverrides: Map<String, String>,
    onOpenCustomize: () -> Unit,
    onOpenMyReading: () -> Unit,
    onOpenManual: () -> Unit,
    onOpenTransfer: () -> Unit,
) {
    val metrics = enabledMetrics
        .mapNotNull { name -> StatMetricId.entries.firstOrNull { it.name == name } }
        .distinct()

    val activeBookKeys = remember(activeBooks) { activeBooks.map { it.key } }
    val thoughtEpochDays = remember(annotations, hiddenBookKeys) {
        annotations.mapNotNull { item ->
            if (!NoteKindSemantics.isThought(item) || item.bookKey in hiddenBookKeys) null
            else statsNoteEpochDay(item)
        }
    }
    val highlightEpochDays = remember(annotations, hiddenBookKeys) {
        annotations.mapNotNull { item ->
            if (!NoteKindSemantics.isHighlight(item) || item.bookKey in hiddenBookKeys) null
            else statsNoteEpochDay(item)
        }
    }

    val isAllTime = slice.period == StatsPeriod.ALL
    val prevRange = remember(slice.period, today, periodOffset, earliest) {
        previousAdjacentRange(slice.period, today, periodOffset, earliest)
    }
    val prevTotals = remember(
        prevRange, sessions, manualEntries, hiddenBookKeys, minSessionSeconds,
        averageByReadingDays, finishedAtByKey, activeBookKeys, thoughtEpochDays, today,
    ) {
        prevRange?.let { (s, e) ->
            computeOverviewPeriodTotals(
                startEpoch = s.epochDay,
                endEpoch = e.epochDay,
                isAllTime = false,
                todayEpochDay = today.epochDay,
                sessions = sessions,
                manualEntries = manualEntries,
                hiddenBookKeys = hiddenBookKeys,
                minSessionSeconds = minSessionSeconds,
                averageByReadingDays = averageByReadingDays,
                finishedAtByKey = finishedAtByKey,
                activeBookKeys = activeBookKeys,
                noteEpochDays = thoughtEpochDays,
            )
        }
    }

    val booksReadingCount = remember(activeBooks, progressFractions, orgStatusOverrides) {
        computeBooksReadingCount(activeBooks, progressFractions, orgStatusOverrides)
    }

    val curHighlights = remember(highlightEpochDays, slice.startEpoch, slice.endEpoch, isAllTime) {
        if (isAllTime) highlightEpochDays.size else highlightEpochDays.count { it in slice.startEpoch..slice.endEpoch }
    }
    val prevHighlights = remember(highlightEpochDays, prevRange) {
        prevRange?.let { (s, e) -> highlightEpochDays.count { it in s.epochDay..e.epochDay } }
    }

    val flatLabel = "— " + t("Unchanged")
    val cumulativeNote = t("Cumulative overall")
    val booksUnit = t("books")
    val daysUnit = t("days")
    val itemsUnit = t("items")
    val wordsUnit = t("chars")
    val speedUnit = t("Words/min")
    val readingNowNote = t("Current in-progress books")

    val cells = metrics.map { m ->
        when (m) {
            StatMetricId.DURATION -> {
                val d = durationDeltaPair(curTotals.totalSeconds, prevTotals?.totalSeconds, flatLabel)
                OverviewCellModel(
                    label = t("Time read"),
                    valueText = statsFormatDuration(curTotals.totalSeconds),
                    iconRes = R.drawable.ic_r_clock,
                    deltaText = d?.first,
                    deltaAccent = d?.second == true,
                    fallbackNote = cumulativeNote,
                    onClick = null,
                )
            }
            StatMetricId.ACTIVE_DAYS -> {
                val d = numericDeltaPair(curTotals.activeDays.toLong(), prevTotals?.activeDays?.toLong(), flatLabel)
                OverviewCellModel(
                    label = t("Reading days"),
                    valueText = "${curTotals.activeDays} $daysUnit",
                    iconRes = R.drawable.ic_r_calendar,
                    deltaText = d?.first,
                    deltaAccent = d?.second == true,
                    fallbackNote = cumulativeNote,
                    onClick = null,
                )
            }
            StatMetricId.DAILY_AVG -> {
                val d = durationDeltaPair(curTotals.avgSeconds, prevTotals?.avgSeconds, flatLabel)
                OverviewCellModel(
                    label = t("Daily average reading time"),
                    valueText = statsFormatDuration(curTotals.avgSeconds),
                    iconRes = R.drawable.ic_r_timer,
                    deltaText = d?.first,
                    deltaAccent = d?.second == true,
                    fallbackNote = cumulativeNote,
                    onClick = null,
                )
            }
            StatMetricId.MAX_DAY_DURATION -> {
                val d = durationDeltaPair(curTotals.maxDaySeconds, prevTotals?.maxDaySeconds, flatLabel)
                OverviewCellModel(
                    label = t("Longest single day reading"),
                    valueText = statsFormatDuration(curTotals.maxDaySeconds),
                    iconRes = R.drawable.ic_r_trophy,
                    deltaText = d?.first,
                    deltaAccent = d?.second == true,
                    fallbackNote = cumulativeNote,
                    onClick = null,
                )
            }
            StatMetricId.BOOKS_TOUCHED -> {
                val d = numericDeltaPair(curTotals.booksTouched.toLong(), prevTotals?.booksTouched?.toLong(), flatLabel)
                OverviewCellModel(
                    label = t("Cumulative books read"),
                    valueText = "${curTotals.booksTouched} $booksUnit",
                    iconRes = R.drawable.ic_r_books,
                    deltaText = d?.first,
                    deltaAccent = d?.second == true,
                    fallbackNote = cumulativeNote,
                    onClick = onOpenMyReading,
                )
            }
            StatMetricId.BOOKS_FINISHED -> {
                val d = numericDeltaPair(curTotals.booksFinished.toLong(), prevTotals?.booksFinished?.toLong(), flatLabel)
                OverviewCellModel(
                    label = t("Completed books"),
                    valueText = "${curTotals.booksFinished} $booksUnit",
                    iconRes = R.drawable.ic_r_list_check,
                    deltaText = d?.first,
                    deltaAccent = d?.second == true,
                    fallbackNote = cumulativeNote,
                    onClick = onOpenMyReading,
                )
            }
            StatMetricId.BOOKS_READING -> OverviewCellModel(
                label = t("Books in progress"),
                valueText = "$booksReadingCount $booksUnit",
                iconRes = R.drawable.ic_r_book_open,
                deltaText = null,
                deltaAccent = false,
                fallbackNote = readingNowNote,
                onClick = onOpenMyReading,
            )
            StatMetricId.NOTES_ADDED -> {
                val d = numericDeltaPair(curTotals.notesAdded.toLong(), prevTotals?.notesAdded?.toLong(), flatLabel)
                OverviewCellModel(
                    label = t("Recorded notes"),
                    valueText = "${curTotals.notesAdded} $itemsUnit",
                    iconRes = R.drawable.ic_r_note,
                    deltaText = d?.first,
                    deltaAccent = d?.second == true,
                    fallbackNote = cumulativeNote,
                    onClick = null,
                )
            }
            StatMetricId.WORDS -> {
                val d = numericDeltaPair(curTotals.totalWords, prevTotals?.totalWords, flatLabel)
                OverviewCellModel(
                    label = t("Words read"),
                    valueText = "${StatsDeltaLogic.formatGroupedNumber(curTotals.totalWords)} $wordsUnit",
                    iconRes = R.drawable.ic_r_type,
                    deltaText = d?.first,
                    deltaAccent = d?.second == true,
                    fallbackNote = cumulativeNote,
                    onClick = null,
                )
            }
            StatMetricId.AVG_SPEED -> {
                val hasSpeedData = curTotals.totalWords > 0L && curTotals.wordsPerMinute > 0L
                val d = if (hasSpeedData) {
                    numericDeltaPair(curTotals.wordsPerMinute, prevTotals?.wordsPerMinute, flatLabel)
                } else {
                    null
                }
                OverviewCellModel(
                    label = t("Reading speed"),
                    valueText = if (hasSpeedData) "${curTotals.wordsPerMinute} $speedUnit" else "—",
                    iconRes = R.drawable.ic_r_trend,
                    deltaText = d?.first,
                    deltaAccent = d?.second == true,
                    fallbackNote = cumulativeNote,
                    onClick = null,
                )
            }
            StatMetricId.HIGHLIGHTS_ADDED -> {
                val d = numericDeltaPair(curHighlights.toLong(), prevHighlights?.toLong(), flatLabel)
                OverviewCellModel(
                    label = t("Highlights added"),
                    valueText = "$curHighlights $itemsUnit",
                    iconRes = R.drawable.ic_r_pen_box,
                    deltaText = d?.first,
                    deltaAccent = d?.second == true,
                    fallbackNote = cumulativeNote,
                    onClick = null,
                )
            }
            StatMetricId.COMPARE -> {
                val totalHourSec = slice.hourSeconds.sum()
                val maxHourSec = slice.hourSeconds.maxOrNull() ?: 0L
                if (maxHourSec > 0L) {
                    val peakHour = slice.hourSeconds.indexOf(maxHourSec)
                    val pct = if (totalHourSec > 0L) (maxHourSec * 100.0 / totalHourSec).roundToInt() else 0
                    OverviewCellModel(
                        label = t("Peak time slot"),
                        valueText = String.format(Locale.US, "%02d:00-%02d:00", peakHour, (peakHour + 1) % 24),
                        iconRes = R.drawable.ic_r_clock,
                        deltaText = null,
                        deltaAccent = false,
                        fallbackNote = t("Share of reading {p}").replace("{p}", "$pct%"),
                        onClick = null,
                    )
                } else {
                    OverviewCellModel(
                        label = t("Peak time slot"),
                        valueText = "—",
                        iconRes = R.drawable.ic_r_clock,
                        deltaText = null,
                        deltaAccent = false,
                        fallbackNote = t("Most active reading hour"),
                        onClick = null,
                    )
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (cells.isEmpty()) {
            ReedCard {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    StatsEmptyHint(t("No summary metric cards selected"))
                    TextButton(onClick = onOpenCustomize) { Text(t("Configure metric cards"), color = Reed.primary) }
                }
            }
        } else {
            ReedCard {
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp, horizontal = 4.dp)) {
                    cells.chunked(2).forEachIndexed { rowIndex, pair ->
                        if (rowIndex > 0) {
                            ReedDivider(Modifier.padding(horizontal = 8.dp))
                        }
                        Row(Modifier.fillMaxWidth()) {
                            pair.forEach { cell ->
                                OverviewMetricCellBox(cell = cell, modifier = Modifier.weight(1f))
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        // Two Reeden light-purple entry buttons under the big summary card
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = onOpenManual,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = Reed.primary,
                ),
                contentPadding = PaddingValues(horizontal = 8.dp),
                modifier = Modifier.weight(1f).height(44.dp),
            ) {
                ReedIcon(R.drawable.ic_r_plus, Modifier.size(16.dp), Reed.primary)
                Spacer(Modifier.width(5.dp))
                Text(
                    text = t("Add reading manually"),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = Reed.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Button(
                onClick = onOpenTransfer,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = Reed.primary,
                ),
                contentPadding = PaddingValues(horizontal = 8.dp),
                modifier = Modifier.weight(1f).height(44.dp),
            ) {
                ReedIcon(R.drawable.ic_r_download, Modifier.size(16.dp), Reed.primary)
                Spacer(Modifier.width(5.dp))
                Text(
                    text = t("Import / export reading data"),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = Reed.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun OverviewMetricCellBox(cell: OverviewCellModel, modifier: Modifier = Modifier) {
    val primaryColor = Reed.primaryText
    val secondaryColor = Reed.secondaryText
    val primaryAccent = Reed.primary

    val valueText = buildAnnotatedString {
        val spans = splitNumberAndUnitSpans(cell.valueText)
        if (spans.isEmpty()) {
            withStyle(SpanStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, color = primaryColor)) {
                append(cell.valueText)
            }
        } else {
            val bigSize = if (cell.valueText.length <= 8) 23.sp else 20.sp
            spans.forEach { (part, isUnit) ->
                if (isUnit) {
                    withStyle(SpanStyle(fontSize = 12.sp, fontWeight = FontWeight.Normal, color = secondaryColor)) {
                        append(part)
                    }
                } else {
                    withStyle(SpanStyle(fontSize = bigSize, fontWeight = FontWeight.Bold, color = primaryColor)) {
                        append(part)
                    }
                }
            }
        }
    }

    val clickModifier = if (cell.onClick != null) {
        Modifier.clip(RoundedCornerShape(8.dp)).clickable { cell.onClick?.invoke() }
    } else {
        Modifier
    }

    Column(
        modifier = modifier
            .then(clickModifier)
            .padding(horizontal = 12.dp, vertical = 11.dp),
    ) {
        Text(
            text = valueText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            ReedIcon(
                resId = cell.iconRes,
                modifier = Modifier.size(14.dp),
                tint = primaryAccent,
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = cell.label,
                fontSize = 13.sp,
                color = secondaryColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (cell.onClick != null) {
                Spacer(Modifier.width(2.dp))
                ReedIcon(
                    resId = R.drawable.ic_r_chevron_right,
                    modifier = Modifier.size(14.dp),
                    tint = secondaryColor,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = cell.deltaText ?: cell.fallbackNote,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = if (cell.deltaText != null && cell.deltaAccent) primaryAccent else secondaryColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// ── 2. Time trend ───────────────────────────────────────────────────────────

private class TrendChartData(
    val bars: List<Long>,
    val labels: List<String>,
    val detailLabels: List<String>,
    val showLabelAt: (Int) -> Boolean,
)

@Composable
private fun TimeTrendModule(slice: StatsPeriodSlice, today: IsoDay) {
    var selectedBar by remember(slice.period, slice.startEpoch) { mutableStateOf<Int?>(null) }
    val monthlyAll = remember(slice.secondsByDay, today) {
        if (slice.period == StatsPeriod.ALL) buildMonthlyTrend(slice.secondsByDay, today, maxMonths = 36) else null
    }

    val trend: TrendChartData = when (slice.period) {
        StatsPeriod.DAY -> TrendChartData(
            bars = slice.hourSeconds,
            labels = (0..23).map { it.toString() },
            detailLabels = (0..23).map { String.format(Locale.US, "%02d:00-%02d:00", it, (it + 1) % 24) },
            showLabelAt = { it % 4 == 0 },
        )
        StatsPeriod.WEEK -> TrendChartData(
            bars = (0..6).map { i -> slice.secondsByDay[slice.startEpoch + i] ?: 0L },
            labels = statsWeekdayShort(),
            detailLabels = (0..6).map { IsoDay.ofEpochDay(slice.startEpoch + it).toString() },
            showLabelAt = { true },
        )
        StatsPeriod.MONTH -> {
            val lastDay = slice.range.end.day
            TrendChartData(
                bars = (1..lastDay).map { d -> slice.secondsByDay[IsoDay(slice.range.start.year, slice.range.start.month, d).epochDay] ?: 0L },
                labels = (1..lastDay).map { it.toString() },
                detailLabels = (1..lastDay).map { IsoDay(slice.range.start.year, slice.range.start.month, it).toString() },
                showLabelAt = { it % 5 == 0 },
            )
        }
        StatsPeriod.YEAR -> {
            val monthSec = LongArray(12)
            slice.secondsByDay.forEach { (ep, sec) ->
                val m = IsoDay.ofEpochDay(ep).month
                if (m in 1..12) monthSec[m - 1] += sec
            }
            TrendChartData(
                bars = monthSec.toList(),
                labels = (1..12).map { it.toString() },
                detailLabels = (1..12).map { statsMonthLabel(it) },
                showLabelAt = { true },
            )
        }
        StatsPeriod.ALL -> {
            val mt = monthlyAll ?: buildMonthlyTrend(slice.secondsByDay, today, maxMonths = 36)
            val labelStep = ((mt.bars.size + 5) / 6).coerceAtLeast(1)
            TrendChartData(
                bars = mt.bars,
                labels = mt.months.map { it.month.toString() },
                detailLabels = mt.months.map { String.format(Locale.US, "%04d-%02d", it.year, it.month) },
                showLabelAt = { it % labelStep == 0 || it == mt.bars.lastIndex },
            )
        }
    }

    StatModuleCard(
        title = t("Reading time trend"),
        headerTrailing = {
            val sel = selectedBar
            if (sel != null && sel in trend.bars.indices) {
                Text(
                    text = "${trend.detailLabels[sel]} · ${statsFormatDuration(trend.bars[sel])}",
                    fontSize = 12.sp,
                    color = Reed.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text(
                    text = statsFormatDuration(trend.bars.sum()),
                    fontSize = 12.sp,
                    color = Reed.secondaryText,
                    maxLines = 1,
                )
            }
        },
    ) {
        StatsBarChart(
            values = trend.bars,
            labels = trend.labels,
            selectedIndex = selectedBar,
            onSelect = { idx -> selectedBar = if (selectedBar == idx) null else idx },
            heightDp = 128,
            barSpacingDp = if (trend.bars.size > 16) 2 else 5,
            showLabelAt = trend.showLabelAt,
        )
        val mt = monthlyAll
        if (mt != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = if (mt.isTruncated) {
                    t("Monthly · Last {n} months").replace("{n}", mt.bars.size.toString())
                } else {
                    t("Monthly · All {n} months").replace("{n}", mt.totalMonths.toString())
                },
                fontSize = 11.sp,
                color = Reed.secondaryText,
            )
        }
    }
}

// ── 3 & 4. Hourly habit & period share ──────────────────────────────────────

@Composable
private fun HourlyPatternModule(slice: StatsPeriodSlice) {
    var selectedHour by remember(slice.period, slice.startEpoch) { mutableStateOf<Int?>(null) }
    val totalHourSec = slice.hourSeconds.sum()
    val peakHour = if (totalHourSec > 0L) slice.hourSeconds.indices.maxByOrNull { slice.hourSeconds[it] } else null
    val rangeOf: (Int) -> String = { h -> String.format(Locale.US, "%d:00 - %d:00", h, (h + 1) % 24) }

    StatModuleCard(title = t("24-hour reading habit")) {
        StatsBarChart(
            values = slice.hourSeconds,
            labels = (0..23).map { it.toString() },
            selectedIndex = selectedHour,
            onSelect = { idx -> selectedHour = if (selectedHour == idx) null else idx },
            heightDp = 110,
            barSpacingDp = 2,
            showLabelAt = { it % 4 == 0 },
        )
        Spacer(Modifier.height(12.dp))
        if (peakHour != null) {
            val sel = selectedHour
            if (sel != null) {
                Text(
                    text = "${rangeOf(sel)} · ${statsFormatDuration(slice.hourSeconds[sel])}",
                    fontSize = 13.sp,
                    color = Reed.primary,
                    fontWeight = FontWeight.Medium,
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = t("Peak time slot: {range}").replace("{range}", rangeOf(peakHour)),
                fontSize = 13.sp,
                color = Reed.secondaryText,
            )
        } else {
            Text(
                text = t("No reading sessions in this period"),
                fontSize = 13.sp,
                color = Reed.secondaryText,
            )
        }
    }
}

@Composable
private fun PeriodShareModule(slice: StatsPeriodSlice) {
    val buckets = listOf(
        Pair(t("Night"), 0 to 6),
        Pair(t("Morning"), 6 to 12),
        Pair(t("Afternoon"), 12 to 18),
        Pair(t("Evening"), 18 to 24),
    )
    val totalHourSec = slice.hourSeconds.sum()
    StatModuleCard(title = t("Time-of-day share")) {
        if (totalHourSec <= 0L) {
            StatsEmptyHint(t("No reading sessions in this period"))
        } else {
            buckets.forEach { (label, span) ->
                val sec = slice.hourSeconds.subList(span.first, span.second).sum()
                val fraction = sec.toFloat() / totalHourSec.toFloat()
                StatsHorizontalShareRow(
                    label = label,
                    fraction = fraction,
                    percentText = "${(fraction * 100).roundToInt()}%",
                    labelWidth = 48.dp,
                )
            }
        }
    }
}

// ── 5. Leaderboard ──────────────────────────────────────────────────────────

@Composable
private fun RankingModule(
    slice: StatsPeriodSlice,
    allSecondsByBook: Map<String, Long>,
    booksByKey: Map<String, BookEntity>,
    onOpenBook: (String) -> Unit,
) {
    val periodTop = slice.secondsByBook.entries
        .mapNotNull { (key, sec) -> booksByKey[key]?.let { Triple(it, sec, "") } }
        .filter { it.second > 0L }
        .sortedByDescending { it.second }
        .take(5)
    val isAllTimeFallback = periodTop.isEmpty()
    val rows: List<Pair<BookEntity, Long>> = if (!isAllTimeFallback) {
        periodTop.map { Pair(it.first, it.second) }
    } else {
        allSecondsByBook.entries
            .mapNotNull { (key, sec) -> booksByKey[key]?.let { Pair(it, sec) } }
            .filter { it.second > 0L }
            .sortedByDescending { it.second }
            .take(5)
    }

    StatModuleCard(
        title = t("Reading duration leaderboard"),
        headerTrailing = {
            if (isAllTimeFallback && rows.isNotEmpty()) {
                Surface(
                    color = Reed.chipFill,
                    shape = RoundedCornerShape(6.dp),
                ) {
                    Text(
                        text = t("All-time tag"),
                        fontSize = 11.sp,
                        color = Reed.secondaryText,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        },
    ) {
        if (rows.isEmpty()) {
            StatsEmptyHint(t("No book reading records yet"))
        } else {
            rows.forEachIndexed { index, pair ->
                val book = pair.first
                val sec = pair.second
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onOpenBook(book.key) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val rankBg = when (index) {
                        0 -> Color(0xFFE5B44C)
                        1 -> Color(0xFFB5BAC4)
                        2 -> Color(0xFFC9885C)
                        else -> Reed.chipFill
                    }
                    val rankFg = if (index <= 2) Color.White else Reed.secondaryText
                    Box(
                        modifier = Modifier.size(26.dp).clip(RoundedCornerShape(7.dp)).background(rankBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(text = "${index + 1}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = rankFg)
                    }
                    Spacer(Modifier.width(10.dp))
                    ReedCover(
                        book = book,
                        modifier = Modifier.width(34.dp).height(46.dp),
                        cornerDp = 4,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = book.name.orEmpty(),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = Reed.primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = book.author?.takeIf { it.isNotBlank() } ?: t("Unknown author"),
                            fontSize = 12.sp,
                            color = Reed.secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = statsFormatDuration(sec),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = Reed.primary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

// ── 6. Reading preferences ──────────────────────────────────────────────────

@Composable
private fun PreferencesModule(
    slice: StatsPeriodSlice,
    activeBooks: List<BookEntity>,
    shelvesMap: Map<String, List<String>>,
    initialCategoryMode: Boolean,
) {
    var categoryMode by rememberSaveable { mutableStateOf(initialCategoryMode) }
    val uncategorized = t("Uncategorized")
    val unknownFormat = t("Unknown format")

    val shareMap = remember(categoryMode, slice.secondsByBook, activeBooks, shelvesMap, uncategorized, unknownFormat) {
        val bookCategory = HashMap<String, String>()
        if (categoryMode) {
            shelvesMap.forEach { (shelfName, keys) ->
                keys.forEach { k -> if (!bookCategory.containsKey(k)) bookCategory[k] = shelfName }
            }
        }
        val out = LinkedHashMap<String, Long>()
        for (b in activeBooks) {
            val sec = slice.secondsByBook[b.key] ?: 0L
            if (sec <= 0L) continue
            val name = if (categoryMode) {
                bookCategory[b.key] ?: uncategorized
            } else {
                b.format?.trim()?.takeIf { it.isNotEmpty() }?.uppercase(Locale.US) ?: unknownFormat
            }
            out[name] = (out[name] ?: 0L) + sec
        }
        out
    }

    StatModuleCard(
        title = t("Reading preferences"),
        headerTrailing = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ReedChip(
                    label = t("Category"),
                    selected = categoryMode,
                    onClick = { categoryMode = true },
                )
                ReedChip(
                    label = t("Format"),
                    selected = !categoryMode,
                    onClick = { categoryMode = false },
                )
            }
        },
    ) {
        val grandTotal = shareMap.values.sum()
        if (grandTotal <= 0L) {
            StatsEmptyHint(t("No reading data in this period"))
        } else {
            shareMap.entries.sortedByDescending { it.value }.take(5).forEach { (name, sec) ->
                val fraction = sec.toFloat() / grandTotal.toFloat()
                StatsHorizontalShareRow(
                    label = name,
                    fraction = fraction,
                    percentText = "${(fraction * 100).roundToInt()}%",
                )
            }
        }
    }
}

// ── 7 & 8. Tag cloud & author cloud ─────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagCloudModule(
    slice: StatsPeriodSlice,
    activeBooks: List<BookEntity>,
    bookTags: Map<String, List<String>>,
    annotations: List<NoteListItem>,
    hiddenBookKeys: Set<String>,
    onOpenTagBooks: ((String) -> Unit)?,
) {
    val weights = remember(slice.secondsByBook, slice.period, slice.startEpoch, slice.endEpoch, activeBooks, bookTags, annotations, hiddenBookKeys) {
        val out = HashMap<String, Float>()
        for (b in activeBooks) {
            val sec = slice.secondsByBook[b.key] ?: 0L
            if (sec <= 0L) continue
            val tags = bookTags[b.key].orEmpty()
            if (tags.isEmpty()) continue
            val w = sec.toFloat() / 600f
            tags.forEach { rawTag ->
                val tag = rawTag.trim()
                if (tag.isNotEmpty()) out[tag] = (out[tag] ?: 0f) + w
            }
        }
        annotations.forEach { item ->
            if (item.bookKey in hiddenBookKeys || item.kind == AnnotationKind.BOOKMARK) return@forEach
            val ep = statsNoteEpochDay(item)
            val inRange = slice.period == StatsPeriod.ALL || (ep != null && ep in slice.startEpoch..slice.endEpoch)
            if (inRange) {
                item.tags.forEach { rawTag ->
                    val clean = rawTag.trim()
                    if (clean.isNotEmpty()) out[clean] = (out[clean] ?: 0f) + 2.5f
                }
            }
        }
        out.entries.filter { it.value > 0f }.sortedByDescending { it.value }.take(30)
    }

    StatModuleCard(title = t("Tag cloud")) {
        if (weights.isEmpty() || weights.sumOf { it.value.toDouble() } <= 0.0) {
            StatsEmptyHint(t("No data for this period"))
        } else {
            val maxW = (weights.maxOfOrNull { it.value } ?: 1f).coerceAtLeast(0.001f)
            val fontSizes = listOf(16.sp, 19.sp, 24.sp, 30.sp)
            val colors = listOf(
                Reed.secondaryText,
                Reed.primary.copy(alpha = 0.8f),
                Reed.primary,
                Reed.primaryText,
            )
            Box(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    weights.forEach { entry ->
                        val r = entry.value / maxW
                        val tier = when {
                            r >= 0.75f -> 3
                            r >= 0.45f -> 2
                            r >= 0.2f -> 1
                            else -> 0
                        }
                        val openTag = onOpenTagBooks
                        Text(
                            text = entry.key,
                            fontSize = fontSizes[tier],
                            fontWeight = if (tier >= 2) FontWeight.Bold else FontWeight.Medium,
                            color = colors[tier],
                            maxLines = 1,
                            modifier = if (openTag != null) {
                                Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Reed.chipFill)
                                    .clickable { openTag(entry.key) }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            } else {
                                Modifier.padding(horizontal = 2.dp, vertical = 2.dp)
                            },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AuthorCloudModule(
    slice: StatsPeriodSlice,
    allSecondsByBook: Map<String, Long>,
    activeBooks: List<BookEntity>,
    onOpenBook: (String) -> Unit,
) {
    val authorModel = remember(slice.secondsByBook, allSecondsByBook, activeBooks, slice.period) {
        val periodOut = HashMap<String, Long>()
        val allOut = HashMap<String, Long>()
        for (b in activeBooks) {
            val author = b.author?.trim().orEmpty()
            if (author.isEmpty()) continue
            val ps = slice.secondsByBook[b.key] ?: 0L
            if (ps > 0L) periodOut[author] = (periodOut[author] ?: 0L) + ps
            val asum = allSecondsByBook[b.key] ?: 0L
            if (asum > 0L) allOut[author] = (allOut[author] ?: 0L) + asum
        }
        val fallback = periodOut.isEmpty()
        val entries = (if (!fallback) periodOut else allOut).entries
            .sortedByDescending { it.value }
            .take(25)
            .map { Pair(it.key, it.value) }
        Triple(entries, fallback, if (!fallback) slice.secondsByBook else allSecondsByBook)
    }
    val authorSecList = authorModel.first
    val isAllTimeFallback = authorModel.second
    val displaySecondsByBook = authorModel.third
    var selectedAuthor by remember { mutableStateOf<String?>(null) }

    StatModuleCard(
        title = t("Author cloud"),
        headerTrailing = {
            if (isAllTimeFallback && authorSecList.isNotEmpty()) {
                Surface(
                    color = Reed.chipFill,
                    shape = RoundedCornerShape(6.dp),
                ) {
                    Text(
                        text = t("All-time tag"),
                        fontSize = 11.sp,
                        color = Reed.secondaryText,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        },
    ) {
        if (authorSecList.isEmpty()) {
            StatsEmptyHint(t("No author reading data yet"))
        } else {
            val maxSec = (authorSecList.maxOfOrNull { it.second } ?: 1L).coerceAtLeast(1L)
            val fontSizes = listOf(16.sp, 19.sp, 24.sp, 30.sp)
            val colors = listOf(
                Reed.secondaryText,
                Reed.primary.copy(alpha = 0.8f),
                Reed.primary,
                Reed.primaryText,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                authorSecList.forEach { entry ->
                    val r = entry.second.toFloat() / maxSec.toFloat()
                    val tier = when {
                        r >= 0.75f -> 3
                        r >= 0.45f -> 2
                        r >= 0.2f -> 1
                        else -> 0
                    }
                    Text(
                        text = entry.first,
                        fontSize = fontSizes[tier],
                        fontWeight = if (tier >= 2) FontWeight.Bold else FontWeight.Medium,
                        color = colors[tier],
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .widthIn(max = 220.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { selectedAuthor = entry.first }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            val top = authorSecList.first()
            Text(
                text = if (isAllTimeFallback && slice.period != StatsPeriod.ALL) {
                    t("All-time top author: {name} ({time})")
                        .replace("{name}", top.first)
                        .replace("{time}", statsFormatDuration(top.second))
                } else {
                    t("Top author: {name} ({time})")
                        .replace("{name}", top.first)
                        .replace("{time}", statsFormatDuration(top.second))
                },
                fontSize = 12.sp,
                color = Reed.secondaryText,
            )
        }
    }

    val author = selectedAuthor
    if (author != null) {
        val authorBooks = activeBooks
            .filter { b -> b.author?.trim() == author && (displaySecondsByBook[b.key] ?: 0L) > 0L }
            .sortedByDescending { displaySecondsByBook[it.key] ?: 0L }
        AlertDialog(
            onDismissRequest = { selectedAuthor = null },
            title = { Text(author, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                if (authorBooks.isEmpty()) {
                    Text(t("No book reading records yet"), color = Reed.secondaryText, fontSize = 14.sp)
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        authorBooks.forEach { b ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        selectedAuthor = null
                                        onOpenBook(b.key)
                                    }
                                    .padding(horizontal = 8.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = b.name.orEmpty(),
                                    fontSize = 14.sp,
                                    color = Reed.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = statsFormatDuration(displaySecondsByBook[b.key] ?: 0L),
                                    fontSize = 12.sp,
                                    color = Reed.secondaryText,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedAuthor = null }) { Text(t("Close")) }
            },
        )
    }
}

// ── 9. Weekday share ────────────────────────────────────────────────────────

@Composable
private fun WeekdayShareModule(slice: StatsPeriodSlice) {
    val daySec = LongArray(7)
    slice.secondsByDay.forEach { (ep, sec) ->
        val idx = (IsoDay.ofEpochDay(ep).dayOfWeek + 6) % 7
        if (idx in 0..6) daySec[idx] += sec
    }
    val total = daySec.sum()
    val maxIdx = if (total > 0L) daySec.indices.maxByOrNull { daySec[it] } else null
    val fullNames = statsWeekdayFull()
    val weekendShare = if (total > 0L) ((daySec[5] + daySec[6]) * 100.0 / total).roundToInt() else 0

    StatModuleCard(title = t("Weekday distribution")) {
        StatsBarChart(
            values = daySec.toList(),
            labels = statsWeekdayShort(),
            heightDp = 108,
            barSpacingDp = 10,
            showLabelAt = { true },
        )
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Surface(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(10.dp),
                color = Reed.chipFill,
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(text = t("Most loved day"), fontSize = 12.sp, color = Reed.secondaryText)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = maxIdx?.let { fullNames[it] } ?: "—",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = Reed.primaryText,
                        maxLines = 1,
                    )
                }
            }
            Surface(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(10.dp),
                color = Reed.chipFill,
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(text = t("Weekend share"), fontSize = 12.sp, color = Reed.secondaryText)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "$weekendShare%",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = Reed.primaryText,
                    )
                }
            }
        }
    }
}

// ── 10. Finished books ──────────────────────────────────────────────────────

@Composable
private fun FinishedBooksModule(
    activeBooks: List<BookEntity>,
    finishedAtByKey: Map<String, Long>,
    slice: StatsPeriodSlice,
    onOpenBook: (String) -> Unit,
) {
    val finished = remember(activeBooks, finishedAtByKey, slice.startEpoch, slice.endEpoch) {
        activeBooks.filter { b ->
            StatsRangeLogic.isFinishedInEpochDays(
                finishedAtMillis = finishedAtByKey[b.key],
                startEpochDayInclusive = slice.startEpoch,
                endEpochDayInclusive = slice.endEpoch,
            )
        }.sortedByDescending { finishedAtByKey[it.key] ?: 0L }
    }

    StatModuleCard(
        title = t("Finished books"),
        headerTrailing = {
            Text(
                text = t("{n} books").replace("{n}", finished.size.toString()),
                fontSize = 12.sp,
                color = Reed.secondaryText,
            )
        },
    ) {
        if (finished.isEmpty()) {
            StatsEmptyHint(t("No finished books yet"))
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                finished.take(10).chunked(5).forEach { rowBooks ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        rowBooks.forEach { book ->
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { onOpenBook(book.key) },
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                ReedCover(
                                    book = book,
                                    modifier = Modifier.fillMaxWidth().aspectRatio(5f / 7f),
                                    cornerDp = 5,
                                )
                                Spacer(Modifier.height(5.dp))
                                Text(
                                    text = book.name.orEmpty(),
                                    fontSize = 11.sp,
                                    color = Reed.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                        repeat(5 - rowBooks.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

// ── 11. Heatmap ─────────────────────────────────────────────────────────────

@Composable
private fun HeatmapModule(secondsByDay: Map<Long, Long>, today: IsoDay) {
    val weeks = 16
    val todayMon0 = (today.dayOfWeek + 6) % 7
    val startEpoch = today.epochDay - todayMon0 - (weeks - 1) * 7L

    StatModuleCard(title = t("Reading heatmap")) {
        Row(modifier = Modifier.fillMaxWidth()) {
            repeat(weeks) { col ->
                val weekStart = startEpoch + col * 7L
                val mNow = IsoDay.ofEpochDay(weekStart).month
                val mPrev = IsoDay.ofEpochDay(weekStart - 7L).month
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (col == 0 || mNow != mPrev) {
                        Text(text = mNow.toString(), fontSize = 10.sp, color = Reed.secondaryText)
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            repeat(weeks) { col ->
                val weekStart = startEpoch + col * 7L
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    repeat(7) { row ->
                        val ep = weekStart + row
                        val sec = secondsByDay[ep] ?: 0L
                        val color = when {
                            ep > today.epochDay -> Reed.trackFill.copy(alpha = 0.35f)
                            sec <= 0L -> Reed.trackFill
                            sec < 1800L -> Reed.primary.copy(alpha = 0.25f)
                            sec < 3600L -> Reed.primary.copy(alpha = 0.45f)
                            sec < 7200L -> Reed.primary.copy(alpha = 0.7f)
                            else -> Reed.primary
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(2.dp))
                                .background(color),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val activeDays = (startEpoch..today.epochDay).count { (secondsByDay[it] ?: 0L) > 0L }
            Text(
                text = t("Active {n} days in {w} weeks")
                    .replace("{n}", activeDays.toString())
                    .replace("{w}", weeks.toString()),
                fontSize = 12.sp,
                color = Reed.secondaryText,
            )
            Spacer(Modifier.weight(1f))
            Text(text = t("Legend less"), fontSize = 11.sp, color = Reed.secondaryText)
            Spacer(Modifier.width(4.dp))
            val legendAlphas = listOf(0f, 0.25f, 0.45f, 0.7f, 1f)
            legendAlphas.forEach { a ->
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (a == 0f) Reed.trackFill else Reed.primary.copy(alpha = a)),
                )
                Spacer(Modifier.width(3.dp))
            }
            Text(text = t("Legend more"), fontSize = 11.sp, color = Reed.secondaryText)
        }
    }
}

// ── 12. Achievements preview card ───────────────────────────────────────────

@Composable
private fun AchievementsPreviewModule(
    badges: List<BadgeProgress>,
    onOpenAchievements: () -> Unit,
) {
    val unlocked = badges.filter { it.unlocked }
    val preview = (unlocked.take(4) + badges.filter { !it.unlocked }.take((4 - unlocked.take(4).size).coerceAtLeast(0))).take(4)

    ReedCard(onClick = onOpenAchievements) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = t("Reading achievements"),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Reed.primaryText,
                    modifier = Modifier.weight(1f),
                )
                Text(text = t("View all"), fontSize = 13.sp, color = Reed.primary)
                ReedChevron(Modifier.size(20.dp))
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = t("Unlocked {n} / {total}")
                    .replace("{n}", unlocked.size.toString())
                    .replace("{total}", badges.size.toString()),
                fontSize = 14.sp,
                color = Reed.secondaryText,
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                preview.forEach { b ->
                    Column(
                        modifier = Modifier.weight(1f).alpha(if (b.unlocked) 1f else 0.6f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        StatsHexagonBadge(
                            iconRes = statsBadgeIconRes(b.iconName),
                            unlocked = b.unlocked,
                            modifier = Modifier.size(width = 54.dp, height = 60.dp),
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = t(b.nameKey),
                            fontSize = 12.sp,
                            color = Reed.primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                repeat(4 - preview.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

// ── Widget management sheet ─────────────────────────────────────────────────

@Composable
private fun StatsWidgetManagementSheet(
    prefs: StatsViewPrefs,
    enabledModules: List<String>,
    enabledMetrics: List<String>,
    onDismiss: () -> Unit,
) {
    ReedSheet(onDismiss = onDismiss) {
        ReedSheetHeader(
            title = t("Widget Management"),
            subtitle = t("Tap rows to toggle; arrows reorder enabled items"),
            trailing = {
                TextButton(onClick = { prefs.resetModuleDefaults() }) {
                    Text(t("Reset to default"), color = Reed.primary)
                }
            },
        )
        val orderedModules = remember(enabledModules) {
            enabledModules.mapNotNull { name -> StatsModuleId.entries.firstOrNull { it.name == name } }
                .distinct() + StatsModuleId.entries.filter { it.name !in enabledModules }
        }
        val orderedMetrics = remember(enabledMetrics) {
            enabledMetrics.mapNotNull { name -> StatMetricId.entries.firstOrNull { it.name == name } }
                .distinct() + StatMetricId.entries.filter { it.name !in enabledMetrics }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 480.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            orderedModules.forEach { m ->
                val enabled = m.name in enabledModules
                ReedCard {
                    ReedRow(
                        title = t(m.labelKey),
                        onClick = { prefs.toggleModule(m.name) },
                        showChevron = false,
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (enabled) {
                                    val idx = enabledModules.indexOf(m.name)
                                    StatsWidgetMoveButtons(
                                        canMoveUp = idx > 0,
                                        canMoveDown = idx in 0 until enabledModules.lastIndex,
                                        onUp = { prefs.moveModule(m.name, up = true) },
                                        onDown = { prefs.moveModule(m.name, up = false) },
                                    )
                                    Spacer(Modifier.width(4.dp))
                                }
                                ReedSwitch(
                                    checked = enabled,
                                    onCheckedChange = { _ -> prefs.toggleModule(m.name) },
                                )
                            }
                        },
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Column(Modifier.padding(start = 4.dp, bottom = 4.dp)) {
                Text(text = t("Summary metric cards"), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Reed.primaryText)
                Spacer(Modifier.height(2.dp))
                Text(text = t("Choose which metric cards appear at the top"), fontSize = 12.sp, color = Reed.secondaryText)
            }
            orderedMetrics.forEach { m ->
                val enabled = m.name in enabledMetrics
                ReedCard {
                    ReedRow(
                        title = statsMetricLabel(m),
                        onClick = { prefs.toggleMetric(m.name) },
                        showChevron = false,
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (enabled) {
                                    val idx = enabledMetrics.indexOf(m.name)
                                    StatsWidgetMoveButtons(
                                        canMoveUp = idx > 0,
                                        canMoveDown = idx in 0 until enabledMetrics.lastIndex,
                                        onUp = { prefs.moveMetric(m.name, up = true) },
                                        onDown = { prefs.moveMetric(m.name, up = false) },
                                    )
                                    Spacer(Modifier.width(4.dp))
                                }
                                ReedSwitch(
                                    checked = enabled,
                                    onCheckedChange = { _ -> prefs.toggleMetric(m.name) },
                                )
                            }
                        },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun StatsWidgetMoveButtons(
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onUp: () -> Unit,
    onDown: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = canMoveUp, onClick = onUp),
            contentAlignment = Alignment.Center,
        ) {
            ReedIcon(
                resId = R.drawable.ic_r_chevron_up,
                modifier = Modifier.size(18.dp).alpha(if (canMoveUp) 1f else 0.3f),
                tint = Reed.primaryText,
            )
        }
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = canMoveDown, onClick = onDown),
            contentAlignment = Alignment.Center,
        ) {
            ReedIcon(
                resId = R.drawable.ic_r_chevron_down,
                modifier = Modifier.size(18.dp).alpha(if (canMoveDown) 1f else 0.3f),
                tint = Reed.primaryText,
            )
        }
    }
}

// ── Stats settings sheet ────────────────────────────────────────────────────

@Composable
private fun StatsSettingsSheet(
    prefs: StatsViewPrefs,
    minSec: Int,
    averageByReadingDays: Boolean,
    maxPageSec: Long,
    onMaxPageSecChange: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var showMinDialog by remember { mutableStateOf(false) }
    var showMaxDialog by remember { mutableStateOf(false) }

    ReedSheet(onDismiss = onDismiss) {
        ReedSheetHeader(
            title = t("Settings"),
            subtitle = t("Reading statistics preferences"),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ReedSection(title = t("Recording rules")) {
                Column {
                    ReedRow(
                        title = t("Min session duration"),
                        subtitle = t("Sessions shorter than this are not counted"),
                        value = t("{n} sec").replace("{n}", minSec.toString()),
                        onClick = { showMinDialog = true },
                        showChevron = true,
                    )
                    ReedDivider()
                    ReedRow(
                        title = t("Max duration per page"),
                        subtitle = t("Caps idle stay time on one page"),
                        value = if (maxPageSec <= 0L) t("Unlimited") else t("{n} min").replace("{n}", (maxPageSec / 60L).toString()),
                        onClick = { showMaxDialog = true },
                        showChevron = true,
                    )
                }
            }

            ReedSection(title = t("Metric calculation")) {
                ReedRow(
                    title = t("Daily average method"),
                    subtitle = t("Denominator used for daily average stats"),
                    value = if (averageByReadingDays) t("Reading days") else t("Calendar days"),
                    onClick = { prefs.setAverageByReadingDays(!averageByReadingDays) },
                    showChevron = false,
                )
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    if (showMinDialog) {
        val choices = listOf(30, 60, 120, 300)
        StatsRadioDialog(
            title = t("Min session duration"),
            options = choices.map { t("{n} sec").replace("{n}", it.toString()) },
            selectedIndex = choices.indexOf(minSec).coerceAtLeast(0),
            onSelect = { idx -> prefs.setMinSessionSeconds(choices[idx]) },
            onDismiss = { showMinDialog = false },
        )
    }

    if (showMaxDialog) {
        val choices = listOf(60L, 300L, 600L, 1200L, 0L)
        StatsRadioDialog(
            title = t("Max duration per page"),
            options = choices.map { sec -> if (sec <= 0L) t("Unlimited") else t("{n} min").replace("{n}", (sec / 60L).toString()) },
            selectedIndex = choices.indexOf(maxPageSec).let { if (it >= 0) it else 2 },
            onSelect = { idx -> onMaxPageSecChange(choices[idx]) },
            onDismiss = { showMaxDialog = false },
        )
    }
}
