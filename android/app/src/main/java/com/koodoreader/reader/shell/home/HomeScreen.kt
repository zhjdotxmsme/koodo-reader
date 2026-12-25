package com.koodoreader.reader.shell.home

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.LibraryPrefs
import com.koodoreader.reader.shell.PrivateBooksGate
import com.koodoreader.reader.shell.ReaderProgressPrefs
import com.koodoreader.reader.shell.ShellDataHub
import com.koodoreader.reader.shell.ShellTab
import com.koodoreader.reader.shell.StatsPrefs
import com.koodoreader.reader.shell.org.BookOrgStore
import com.koodoreader.reader.shell.stats.AchievementsLogic
import com.koodoreader.reader.shell.stats.StatsViewPrefs
import com.koodoreader.reader.shell.stats.buildStatsBadgeInput
import com.koodoreader.reader.shell.stats.countVisibleSavedWords
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedCard
import com.koodoreader.reader.shell.ui.ReedHeader
import com.koodoreader.reader.shell.ui.ReedMenuItem
import com.koodoreader.reader.shell.ui.ReedMoreButton
import com.koodoreader.reader.shell.ui.ReedPopupMenu

@Composable
fun ReedenHomeScreen(
    onOpenBook: (bookKey: String) -> Unit,
    onSwitchTab: (com.koodoreader.reader.shell.ShellTab) -> Unit,
    onOpenGoalRecords: () -> Unit,
    onOpenAchievements: () -> Unit,
    onOpenAnnualReport: () -> Unit,
    onOpenTags: () -> Unit,
    onOpenCategories: () -> Unit,
    modifier: Modifier = Modifier,
    onJumpToAnnotation: (bookKey: String, cfi: String?) -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as Application
    val hub = remember(app) { ShellDataHub.get(app) }
    val homePrefs = remember { HomePrefs.get(context) }
    val libPrefs = remember { LibraryPrefs(context) }
    val progressPrefs = remember { ReaderProgressPrefs(context) }
    val orgStore = remember { BookOrgStore.get(context) }
    val statsPrefs = remember { StatsPrefs(context) }
    val statsViewPrefs = remember { StatsViewPrefs.get(context) }

    LaunchedEffect(Unit) {
        hub.refresh()
        ReadingTimerHub.attach(app)
    }
    var resumeTick by remember { mutableIntStateOf(0) }
    val resumeLifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(resumeLifecycleOwner, hub) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeTick++
                hub.refresh()
            }
        }
        resumeLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { resumeLifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Pause the reading timer only on REAL app background/lock-screen (host
    // Activity ON_STOP, never a NavBackStackEntry stop caused by opening a book).
    val composeLifecycleOwner = LocalLifecycleOwner.current
    val hostLifecycleOwner = remember(context, composeLifecycleOwner) {
        (context.findHostActivity() as? LifecycleOwner) ?: composeLifecycleOwner
    }
    DisposableEffect(hostLifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> ReadingTimerHub.onAppBackgrounded()
                Lifecycle.Event.ON_START -> ReadingTimerHub.onAppForegrounded()
                else -> Unit
            }
        }
        hostLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { hostLifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val widgetOrder by homePrefs.widgets.collectAsState()
    val bannerDismissed by homePrefs.bannerDismissed.collectAsState()
    val minSessionSeconds by statsViewPrefs.minSessionSeconds.collectAsState()

    val allBooks by hub.books.collectAsState()
    val annotations by hub.annotations.collectAsState()
    val words by hub.words.collectAsState()
    val sessions by hub.sessions.collectAsState()
    val manualEntries by hub.manualEntries.collectAsState()
    val progressFractions by hub.progressFractions.collectAsState()
    val finishedAtMap by hub.finishedAt.collectAsState()
    val recentMillis by hub.recentMillis.collectAsState()
    val orgSnapshot by orgStore.snapshot.collectAsState()

    var goalsTick by remember { mutableIntStateOf(0) }
    val goals = remember(goalsTick, resumeTick) { statsPrefs.loadGoals() }

    var menuExpanded by remember { mutableStateOf(false) }
    var showAddSheet by remember { mutableStateOf(false) }
    var showGoalSheet by remember { mutableStateOf(false) }

    val trashedKeys = remember(libPrefs, resumeTick) { libPrefs.trashed() }
    val shelfBooks = remember(allBooks, trashedKeys, resumeTick) {
        val allowPrivate = libPrefs.showPrivate && PrivateBooksGate.shared(libPrefs).mayShowPrivate()
        allBooks.filter { b -> b.key !in trashedKeys && (!b.isPrivate || allowPrivate) }
    }
    // Same hidden-book definition as AchievementsScreen / ReedenStatsScreen.
    // Home statistics aggregates ALWAYS exclude private and trashed books,
    // even when private books are temporarily visible on the shelf.
    val hiddenStatsBookKeys = remember(allBooks, trashedKeys) {
        allBooks.filter { it.key in trashedKeys || it.isPrivate }.map { it.key }.toSet() + trashedKeys
    }

    val data = remember(
        shelfBooks, allBooks, progressFractions, finishedAtMap, recentMillis, sessions, manualEntries,
        goals, orgSnapshot, annotations, words, progressPrefs,
        hiddenStatsBookKeys, resumeTick, minSessionSeconds,
    ) {
        val updatedAtMillis = shelfBooks.associate { b -> b.key to (progressPrefs.updatedAtOf(b.key) ?: 0L) }
        // 统计聚合口径：即使私密书因「显示私密书籍 + 已解锁」暂时出现在 shelfBooks 里，
        // 「本年/本月读完」这类统计型卡片也必须沿用 hiddenStatsBookKeys 硬排除，
        // 与 sessions/manualEntries/badges 的口径保持一致（145 行注释的契约）。
        val statsBooks = HomeLogic.statsVisibleBooks(shelfBooks, hiddenStatsBookKeys)
        val countedSessions = filterHomeStatsSessions(sessions, hiddenStatsBookKeys, minSessionSeconds.toLong())
        val countedManual = filterHomeStatsManual(manualEntries, hiddenStatsBookKeys)
        val secondsByDay = HomeLogic.secondsByDay(countedSessions, countedManual)
        val wordsByDay = HomeLogic.wordsByDay(countedSessions, countedManual)
        val todayDay = HomeLogic.todayEpochDay()
        val todayIso = HomeLogic.isoDayOf(todayDay)
        val yearRange = HomeLogic.yearDayRange(todayIso.year)
        val monthRange = HomeLogic.monthDayRange(todayIso.year, todayIso.month)

        HomeData(
            hub = hub,
            books = shelfBooks,
            allBooksByKey = allBooks.associateBy { it.key },
            progress = progressFractions,
            updatedAtMillis = updatedAtMillis,
            recentMillis = recentMillis,
            sessions = countedSessions,
            manualEntries = countedManual,
            secondsByDay = secondsByDay,
            wordsByDay = wordsByDay,
            secondsByBook = HomeLogic.secondsByBook(countedSessions, countedManual),
            goals = goals,
            todayEpochDay = todayDay,
            orgSnapshot = orgSnapshot,
            annotations = annotations,
            words = words,
            badges = AchievementsLogic.compute(
                buildStatsBadgeInput(
                    books = allBooks,
                    hiddenBookKeys = hiddenStatsBookKeys,
                    sessions = countedSessions,
                    manualEntries = countedManual,
                    annotations = annotations,
                    savedWordsCount = countVisibleSavedWords(words, hiddenStatsBookKeys),
                    progressFractions = progressFractions,
                    orgSnapshot = orgSnapshot,
                    goals = goals,
                    todayEpochDay = todayDay,
                    minSessionSeconds = minSessionSeconds.toLong(),
                ),
            ),
            finishedThisYear = HomeLogic.finishedBooksInPeriod(
                books = statsBooks,
                finishedAtByKey = finishedAtMap,
                startDay = yearRange.first,
                endDay = yearRange.second,
            ),
            finishedThisMonth = HomeLogic.finishedBooksInPeriod(
                books = statsBooks,
                finishedAtByKey = finishedAtMap,
                startDay = monthRange.first,
                endDay = monthRange.second,
            ),
            finishedAt = finishedAtMap,
            privateOrTrashedBookKeys = hiddenStatsBookKeys,
        )
    }

    val actions = HomeActions(
        onOpenBook = onOpenBook,
        onSwitchTab = onSwitchTab,
        onOpenGoalRecords = onOpenGoalRecords,
        onOpenAchievements = onOpenAchievements,
        onOpenAnnualReport = onOpenAnnualReport,
        onOpenTags = onOpenTags,
        onOpenCategories = onOpenCategories,
        onEditGoal = { showGoalSheet = true },
        onJumpToAnnotation = onJumpToAnnotation,
    )

    Column(modifier = modifier.fillMaxSize().background(Reed.pageBg)) {
        ReedHeader(
            title = t("Home"),
            actions = {
                Box {
                    ReedMoreButton(onClick = { menuExpanded = true }, circle = true)
                    ReedPopupMenu(
                        expanded = menuExpanded,
                        onDismiss = { menuExpanded = false },
                        items = listOf(
                            ReedMenuItem(
                                label = t("Add widget"),
                                onClick = { showAddSheet = true },
                                icon = R.drawable.ic_r_layout_grid,
                            ),
                            ReedMenuItem(
                                label = t("Reading goals"),
                                onClick = { showGoalSheet = true },
                                icon = R.drawable.ic_r_target,
                            ),
                            ReedMenuItem(
                                label = t("Goal records"),
                                onClick = onOpenGoalRecords,
                                icon = R.drawable.ic_r_calendar_check,
                            ),
                            ReedMenuItem(
                                label = t("Annual reading report"),
                                onClick = onOpenAnnualReport,
                                icon = R.drawable.ic_r_trophy,
                            ),
                            ReedMenuItem(
                                label = t("Restore default widgets"),
                                onClick = { homePrefs.resetWidgets() },
                                icon = R.drawable.ic_r_refresh,
                                dividerBefore = true,
                            ),
                        ),
                        alignEnd = true,
                        anchorTopOffsetDp = 44,
                    )
                }
            },
        )

        val visibleIds = widgetOrder.filter { id ->
            id != HomeWidgetId.REPORT_BANNER || !bannerDismissed
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (visibleIds.isEmpty()) {
                item(key = "home_empty_widgets") {
                    ReedCard {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = t("No widgets on Home yet"),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium,
                                color = Reed.primaryText,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = t("Add widgets or restore the default dashboard layout"),
                                fontSize = 13.sp,
                                color = Reed.secondaryText,
                            )
                            Spacer(Modifier.height(14.dp))
                            Button(
                                onClick = { showAddSheet = true },
                                colors = ButtonDefaults.buttonColors(containerColor = Reed.primary),
                            ) {
                                Text(t("Add widget"), color = Color.White)
                            }
                            Spacer(Modifier.height(6.dp))
                            TextButton(onClick = { homePrefs.resetWidgets() }) {
                                Text(t("Restore default widgets"), color = Reed.primary)
                            }
                        }
                    }
                }
            }

            items(items = visibleIds, key = { it.name }) { id ->
                when (id) {
                    HomeWidgetId.REPORT_BANNER -> ReportBannerWidget(
                        onOpenReport = onOpenAnnualReport,
                        onDismissBanner = { homePrefs.setBannerDismissed(true) },
                    )
                    HomeWidgetId.CURRENTLY_READING -> CurrentlyReadingWidget(data, actions)
                    HomeWidgetId.TODAY_GOAL -> TodayGoalWidget(data, actions)
                    HomeWidgetId.WEEK_STATS -> WeekStatsWidget(data, actions)
                    HomeWidgetId.TOTAL_READING -> TotalReadingWidget(data, actions)
                    HomeWidgetId.RANDOM_PICK -> RandomPickWidget(data, actions)
                    HomeWidgetId.YEAR_FINISHED -> YearFinishedWidget(data, actions)
                    HomeWidgetId.MONTH_FINISHED -> MonthFinishedWidget(data, actions)
                    HomeWidgetId.ALMOST_FINISHED -> AlmostFinishedWidget(data, actions)
                    HomeWidgetId.LONG_UNREAD -> LongUnreadWidget(data, actions)
                    HomeWidgetId.NEW_BOOKS -> NewBooksWidget(data, actions)
                    HomeWidgetId.NEXT_TO_READ -> NextToReadWidget(data, actions)
                    HomeWidgetId.SHELF_OVERVIEW -> ShelfOverviewWidget(data, actions)
                    HomeWidgetId.READING_CALENDAR -> ReadingCalendarWidget(data, actions)
                    HomeWidgetId.QUOTE_REVIEW -> QuoteReviewWidget(data, actions)
                    HomeWidgetId.WORD_CARD -> WordCardWidget(data, actions)
                    HomeWidgetId.ON_THIS_DAY -> OnThisDayWidget(data, actions)
                    HomeWidgetId.ACHIEVEMENT_CARD -> AchievementCardWidget(data, actions)
                    HomeWidgetId.READING_TIMER -> ReadingTimerWidget(data)
                    HomeWidgetId.KEEP_LISTENING -> KeepListeningWidget(data, actions)
                }
            }
        }
    }

    if (showGoalSheet) {
        ReadingGoalSheet(
            onDismiss = {
                showGoalSheet = false
                goalsTick++
            },
        )
    }
    if (showAddSheet) {
        AddWidgetSheet(onDismiss = { showAddSheet = false })
    }
}

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}
