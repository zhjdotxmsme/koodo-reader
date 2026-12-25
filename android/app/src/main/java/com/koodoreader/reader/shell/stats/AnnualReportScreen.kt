package com.koodoreader.reader.shell.stats

import android.app.Application
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.feature.stats.IsoDay
import com.koodoreader.feature.stats.ManualStatEntry
import com.koodoreader.feature.stats.ReadingGoals
import com.koodoreader.feature.stats.ReadingSession
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.LibraryPrefs
import com.koodoreader.reader.shell.NoteKindSemantics
import com.koodoreader.reader.shell.NoteListItem
import com.koodoreader.reader.shell.ShellDataHub
import com.koodoreader.reader.shell.StatsPrefs
import com.koodoreader.reader.shell.org.BookOrgSnapshot
import com.koodoreader.reader.shell.org.BookOrgStore
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedBackBar
import com.koodoreader.reader.shell.ui.ReedCover
import com.koodoreader.reader.shell.ui.ReedIcon
import com.koodoreader.reader.shell.ui.ReedIconButton
import com.koodoreader.reader.shell.ui.ReedMenuItem
import com.koodoreader.reader.shell.ui.ReedPopupMenu
import com.koodoreader.reader.shell.ui.formatCompactCount
import com.koodoreader.reader.shell.ui.noteTimestampOrNull
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

private val AlbumBg = Color(0xFFEAE4D8)
private val PosterBlack = Color(0xFF131315)
private val PosterCream = Color(0xFFF5F0E6)
private val PosterCreamText = Color(0xFFF2EDE2)
private val PosterOrange = Color(0xFFC93B22)
private val PosterOrangeOnDark = Color(0xFFE8654B)
private val PosterPurpleOnDark = Color(0xFF8B76FF)
private val PosterPurpleOnLight = Color(0xFF5B44C4)

private const val ANNUAL_TOTAL_PAGES = 10

private class AnnualPosterData(
    val yearSeconds: Long,
    val yearWords: Long,
    val prevYearSeconds: Long,
    val monthSeconds: List<Long>,
    val hourSeconds: List<Long>,
    val activeDays: Int,
    val goalMetDays: Int,
    val peakHour: Int?,
    val finishedBooks: List<BookEntity>,
    val highlights: Int,
    val notes: Int,
    val savedWords: Int,
    val topAuthors: List<Pair<String, Long>>,
    val topTags: List<String>,
    val formatSeconds: List<Pair<String, Long>>,
    val quotes: List<Pair<String, String>>,
    val currentStreakDays: Int = 0,
    val longestStreakDays: Int = 0,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AnnualReportScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenBook: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as Application
    val hub = remember(context) { ShellDataHub.get(app) }
    val statsPrefs = remember(context) { StatsPrefs(context) }
    val statsViewPrefs = remember(context) { StatsViewPrefs.get(context) }
    val orgStore = remember(context) { BookOrgStore.get(context) }

    val books by hub.books.collectAsStateWithLifecycle()
    val sessions by hub.sessions.collectAsStateWithLifecycle()
    val manualEntries by hub.manualEntries.collectAsStateWithLifecycle()
    val annotations by hub.annotations.collectAsStateWithLifecycle()
    val words by hub.words.collectAsStateWithLifecycle()
    val finishedAtMap by hub.finishedAt.collectAsStateWithLifecycle()
    val orgSnapshot by orgStore.snapshot.collectAsStateWithLifecycle()

    val resumeTick = statsRememberResumeTick()
    LaunchedEffect(Unit) { hub.refresh() }

    val today = remember(resumeTick) { statsLocalTodayIso() }
    val libraryPrefs = remember(context) { LibraryPrefs(context) }
    val trashedKeys = remember(libraryPrefs, resumeTick) { libraryPrefs.trashed() }
    val goals = remember(statsPrefs, resumeTick) { statsPrefs.loadGoals() }
    val minSec by statsViewPrefs.minSessionSeconds.collectAsStateWithLifecycle()
    var goalPeriods by remember { mutableStateOf(GoalHistoryStore.loadPeriods(context)) }

    val hiddenBookKeys = remember(books, trashedKeys) {
        books.filter { it.key in trashedKeys || it.isPrivate }.map { it.key }.toSet() + trashedKeys
    }
    val booksByKey = remember(books) { books.associateBy { it.key } }

    val availableYears = remember(sessions, manualEntries, books, today.year, hiddenBookKeys) {
        val set = HashSet<Int>()
        set.add(today.year)
        sessions.forEach { if (it.bookKey !in hiddenBookKeys) set.add(it.day.year) }
        manualEntries.forEach { e ->
            if (e.bookKey == null || e.bookKey !in hiddenBookKeys) statsManualIsoDay(e)?.let { set.add(it.year) }
        }
        books.forEach { b ->
            val ms = b.createdAt
            if (b.key !in hiddenBookKeys && ms != null && ms > 0L) {
                set.add(Calendar.getInstance().apply { timeInMillis = ms }.get(Calendar.YEAR))
            }
        }
        set.filter { it <= today.year }.sortedDescending().ifEmpty { listOf(today.year) }
    }

    var selectedYear by remember(today.year) { mutableStateOf(today.year) }
    var yearMenuOpen by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(pageCount = { ANNUAL_TOTAL_PAGES })

    LaunchedEffect(resumeTick, today, goals, sessions, manualEntries, hiddenBookKeys, minSec) {
        val visibleSessions = effectiveSessionsForStats(
            sessions.filter { it.bookKey !in hiddenBookKeys },
            minSec.toLong(),
        )
        val visibleManual = manualEntries.filter { it.bookKey == null || it.bookKey !in hiddenBookKeys }
        val sessionMin = visibleSessions.minOfOrNull { it.day.epochDay }
        val manualMin = visibleManual.mapNotNull { statsManualEpochDay(it) }.minOrNull()
        val earliestActivity = when {
            sessionMin == null -> manualMin
            manualMin == null -> sessionMin
            else -> minOf(sessionMin, manualMin)
        }
        goalPeriods = GoalHistoryStore.syncCurrentGoals(
            context = context,
            goals = statsPrefs.loadGoals(),
            todayEpochDay = today.epochDay,
            earliestActivityEpochDay = earliestActivity,
            firstDayOfCurrentYearEpochDay = IsoDay(today.year, 1, 1).epochDay,
        )
    }

    val data = remember(
        selectedYear, today, books, sessions, manualEntries, annotations, words,
        finishedAtMap, goalPeriods, goals, hiddenBookKeys, booksByKey, orgSnapshot, minSec,
    ) {
        computeAnnualPosterData(
            year = selectedYear,
            today = today,
            books = books,
            sessions = sessions,
            manualEntries = manualEntries,
            annotations = annotations,
            wordsCountByYear = { targetYear ->
                words.count { w ->
                    (w.bookKey == null || w.bookKey !in hiddenBookKeys) &&
                        statsDateYear(w.date, w.key) == targetYear
                }
            },
            goals = goals,
            hiddenBookKeys = hiddenBookKeys,
            booksByKey = booksByKey,
            orgSnapshot = orgSnapshot,
            finishedAtByKey = finishedAtMap,
            goalPeriods = goalPeriods,
            minSessionSeconds = minSec,
        )
    }

    val nickname = orgSnapshot.nickname.ifBlank { "Koodo Reader" }
    val sinceYear = remember(books, sessions, hiddenBookKeys, today.year, minSec) {
        val createdYears = books.filter { it.key !in hiddenBookKeys && (it.createdAt ?: 0L) > 0L }
            .map { b -> Calendar.getInstance().apply { timeInMillis = b.createdAt ?: 0L }.get(Calendar.YEAR) }
        val countedSessions = effectiveSessionsForStats(
            sessions.filter { it.bookKey !in hiddenBookKeys },
            minSec.toLong(),
        )
        (createdYears.minOrNull() ?: countedSessions.minOfOrNull { it.day.year } ?: today.year)
    }
    val readerYearCount = annualReaderYearCount(selectedYear = selectedYear, sinceYear = sinceYear)
    val asOfMonth = if (selectedYear == today.year) today.month else 12
    val asOfDay = if (selectedYear == today.year) today.day else 31

    val shareChooserTitle = t("Share")
    val lblReportTitle = t("Annual Reading Report")
    val lblTotalDuration = t("Total duration")
    val lblTotalWords = t("Total words")
    val lblFinishedBooks = t("Books finished")
    val lblHighlightsAdded = t("Highlights added")
    val lblNotesAdded = t("Thoughts added")
    val lblActiveDays = t("Active reading days")
    val annualShareText = buildString {
        append(lblReportTitle).append(" · ").append(selectedYear).append('\n')
        append(nickname).append('\n')
        append(lblTotalDuration).append(": ").append(statsFormatDuration(data.yearSeconds)).append('\n')
        append(lblTotalWords).append(": ").append(formatCompactCount(data.yearWords)).append('\n')
        append(lblActiveDays).append(": ").append(t("{n} days").replace("{n}", data.activeDays.toString())).append('\n')
        append(lblFinishedBooks).append(": ").append(t("{n} books").replace("{n}", data.finishedBooks.size.toString())).append('\n')
        append(lblHighlightsAdded).append(": ").append(data.highlights).append('\n')
        append(lblNotesAdded).append(": ").append(data.notes).append('\n')
        if (data.topAuthors.isNotEmpty()) {
            append(t("Top authors")).append(": ").append(data.topAuthors.take(3).joinToString(" · ") { it.first }).append('\n')
        }
        if (data.quotes.isNotEmpty()) {
            append(t("Lines worth keeping")).append('\n')
            data.quotes.take(5).forEach { (quote, bookTitle) ->
                append("“").append(quote).append("”")
                if (bookTitle.isNotBlank()) {
                    append(" ").append(t("From {book}").replace("{book}", bookTitle))
                }
                append('\n')
            }
        }
        append(t("Koodo Reader"))
    }

    val baseScheme = MaterialTheme.colorScheme
    val headerScheme = remember(baseScheme) {
        baseScheme.copy(
            background = AlbumBg,
            onSurface = Color(0xFF1D1B20),
            onSurfaceVariant = Color(0xFF5D5966),
            surfaceContainerLowest = Color(0xFFFAF6EE),
            surfaceContainerLow = Color(0xFFF1ECE1),
            surfaceContainer = Color(0xFFEAE3D5),
            outlineVariant = Color(0xFFD6CEBF),
        )
    }

    val yearMenuItems = availableYears.map { y ->
        ReedMenuItem(
            label = statsYearLabel(y),
            checked = y == selectedYear,
            onClick = { selectedYear = y },
        )
    }

    Column(modifier = modifier.fillMaxSize().background(AlbumBg)) {
        MaterialTheme(colorScheme = headerScheme) {
            ReedBackBar(
                title = lblReportTitle,
                onBack = onBack,
                actions = {
                    Box {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { yearMenuOpen = true }
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = statsYearLabel(selectedYear),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF1D1B20),
                                maxLines = 1,
                            )
                            ReedIcon(
                                resId = R.drawable.ic_r_chevron_down,
                                modifier = Modifier.size(16.dp),
                                tint = Color(0xFF1D1B20),
                            )
                        }
                        ReedPopupMenu(
                            expanded = yearMenuOpen,
                            onDismiss = { yearMenuOpen = false },
                            items = yearMenuItems,
                            alignEnd = true,
                            anchorTopOffsetDp = 40,
                        )
                    }
                    ReedIconButton(
                        resId = R.drawable.ic_r_share,
                        onClick = { statsShareText(context, annualShareText, shareChooserTitle) },
                        tint = Color(0xFF1D1B20),
                    )
                },
            )
        }

        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 20.dp),
        ) { page ->
            Box(modifier = Modifier.fillMaxSize()) {
                when (page) {
                    0 -> AnnualCoverPoster(
                        year = selectedYear,
                        nickname = nickname,
                        sinceYear = sinceYear,
                        readerYearCount = readerYearCount,
                        asOfMonth = asOfMonth,
                        asOfDay = asOfDay,
                    )
                    1 -> AnnualTimePoster(selectedYear, data)
                    2 -> AnnualHabitPoster(selectedYear, data)
                    3 -> AnnualFinishedPoster(selectedYear, data, onOpenBook = onOpenBook)
                    4 -> AnnualWordsNotesPoster(selectedYear, data)
                    5 -> AnnualMonthRhythmPoster(selectedYear, data)
                    6 -> AnnualHourPoster(selectedYear, data)
                    7 -> AnnualAuthorsPoster(selectedYear, data)
                    8 -> AnnualTagsFormatsPoster(selectedYear, data)
                    else -> AnnualQuotesSharePoster(
                        year = selectedYear,
                        data = data,
                        onShare = { statsShareText(context, annualShareText, shareChooserTitle) },
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 14.dp, top = 6.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(ANNUAL_TOTAL_PAGES) { i ->
                val selected = pagerState.currentPage == i
                Box(
                    modifier = Modifier
                        .padding(horizontal = 3.dp)
                        .then(
                            if (selected) Modifier.width(22.dp).height(6.dp) else Modifier.size(6.dp),
                        )
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (selected) PosterOrange else Color(0xFFB8AFA0))
                        .clickable { scope.launch { pagerState.animateScrollToPage(i) } },
                )
            }
        }
    }
}

private fun computeAnnualPosterData(
    year: Int,
    today: IsoDay,
    books: List<BookEntity>,
    sessions: List<ReadingSession>,
    manualEntries: List<ManualStatEntry>,
    annotations: List<NoteListItem>,
    wordsCountByYear: (Int) -> Int,
    goals: ReadingGoals,
    hiddenBookKeys: Set<String>,
    booksByKey: Map<String, BookEntity>,
    orgSnapshot: BookOrgSnapshot,
    finishedAtByKey: Map<String, Long>,
    goalPeriods: List<GoalPeriod>,
    minSessionSeconds: Int = 0,
): AnnualPosterData {
    val yearStartEpoch = IsoDay(year, 1, 1).epochDay
    val yearEndEpoch = IsoDay(year, 12, 31).epochDay
    val yearSessions = effectiveSessionsForStats(
        sessions.filter { it.day.epochDay in yearStartEpoch..yearEndEpoch && it.bookKey !in hiddenBookKeys },
        minSessionSeconds.toLong(),
    )
    val yearManual = manualEntries.filter { e ->
        (e.bookKey == null || e.bookKey !in hiddenBookKeys) &&
            statsManualEpochDay(e)?.let { it in yearStartEpoch..yearEndEpoch } == true
    }

    val prevStart = IsoDay(year - 1, 1, 1).epochDay
    val prevEnd = StatsRangeLogic.previousYearComparisonEndEpoch(year, today)
    val prevYearValidSessions = effectiveSessionsForStats(
        sessions.filter { it.day.epochDay in prevStart..prevEnd && it.bookKey !in hiddenBookKeys },
        minSessionSeconds.toLong(),
    )
    var prevYearSeconds = prevYearValidSessions.sumOf { it.seconds }
    prevYearSeconds += manualEntries.filter { e ->
        (e.bookKey == null || e.bookKey !in hiddenBookKeys) &&
            statsManualEpochDay(e)?.let { it in prevStart..prevEnd } == true
    }.sumOf { it.seconds }

    val secondsByDay = HashMap<Long, Long>()
    val wordsByDay = HashMap<Long, Long>()
    val secondsByBook = HashMap<String, Long>()
    val monthSeconds = LongArray(12)
    val hourSeconds = LongArray(24)
    val calendar = Calendar.getInstance()

    for (s in yearSessions) {
        secondsByDay[s.day.epochDay] = (secondsByDay[s.day.epochDay] ?: 0L) + s.seconds
        wordsByDay[s.day.epochDay] = (wordsByDay[s.day.epochDay] ?: 0L) + s.words
        if (s.bookKey.isNotBlank()) {
            secondsByBook[s.bookKey] = (secondsByBook[s.bookKey] ?: 0L) + s.seconds
        }
        monthSeconds[(s.day.month - 1).coerceIn(0, 11)] += s.seconds
        if (s.startMillis > 0L && s.seconds > 0L) {
            calendar.timeInMillis = s.startMillis
            hourSeconds[calendar.get(Calendar.HOUR_OF_DAY).coerceIn(0, 23)] += s.seconds
        }
    }
    for (e in yearManual) {
        val ep = statsManualEpochDay(e) ?: continue
        val iso = IsoDay.ofEpochDay(ep)
        secondsByDay[ep] = (secondsByDay[ep] ?: 0L) + e.seconds
        wordsByDay[ep] = (wordsByDay[ep] ?: 0L) + e.words
        val bk = e.bookKey
        if (!bk.isNullOrBlank()) {
            secondsByBook[bk] = (secondsByBook[bk] ?: 0L) + e.seconds
        }
        monthSeconds[(iso.month - 1).coerceIn(0, 11)] += e.seconds
    }

    val yearSeconds = secondsByDay.values.sum()
    val yearWords = wordsByDay.values.sum()
    val activeDays = statsActiveDayCount(secondsByDay, wordsByDay)
    val asOfEpoch = minOf(yearEndEpoch, today.epochDay)
    val streaks = if (asOfEpoch < yearStartEpoch) {
        Triple(0, 0, 0)
    } else {
        GoalCalendarLogic.summarizeGoalStreaks(secondsByDay, wordsByDay, goals, asOfEpoch, goalPeriods)
    }
    val peakHour = if (hourSeconds.sum() > 0L) hourSeconds.indices.maxByOrNull { hourSeconds[it] } else null

    // Finished in this calendar year = first completion timestamp within [year start, next year start).
    val yearFinished = books.filter { b ->
        b.key !in hiddenBookKeys && StatsRangeLogic.isFinishedInEpochDays(
            finishedAtMillis = finishedAtByKey[b.key],
            startEpochDayInclusive = yearStartEpoch,
            endEpochDayInclusive = yearEndEpoch,
        )
    }.sortedByDescending { finishedAtByKey[it.key] ?: 0L }

    val yearAnnotations = annotations.filter { item ->
        if (item.bookKey in hiddenBookKeys || !NoteKindSemantics.isHighlight(item)) return@filter false
        val ms = noteTimestampOrNull(item.date, item.key)
        ms != null && Calendar.getInstance().apply { timeInMillis = ms }.get(Calendar.YEAR) == year
    }
    val yearHighlights = yearAnnotations.count { NoteKindSemantics.isHighlight(it) }
    val yearNotes = yearAnnotations.count { NoteKindSemantics.isThought(it) }
    val savedWords = wordsCountByYear(year)

    val topAuthors = LinkedHashMap<String, Long>()
    for ((key, sec) in secondsByBook) {
        if (sec <= 0L) continue
        val author = booksByKey[key]?.author?.trim().orEmpty()
        if (author.isNotEmpty()) topAuthors[author] = (topAuthors[author] ?: 0L) + sec
    }
    val topAuthorList = topAuthors.entries.sortedByDescending { it.value }.take(5).map { Pair(it.key, it.value) }

    val tagWeights = HashMap<String, Float>()
    for (b in books) {
        if (b.key in hiddenBookKeys) continue
        val sec = secondsByBook[b.key] ?: 0L
        val tags = orgSnapshot.bookTags[b.key].orEmpty()
        if (tags.isNotEmpty() && sec > 0L) {
            val w = sec.toFloat() / 600f + 1f
            tags.forEach { tag -> tagWeights[tag] = (tagWeights[tag] ?: 0f) + w }
        }
    }
    yearAnnotations.forEach { item ->
        item.tags.forEach { tag ->
            val clean = tag.trim()
            if (clean.isNotEmpty()) tagWeights[clean] = (tagWeights[clean] ?: 0f) + 2f
        }
    }
    val topTags = tagWeights.entries.sortedByDescending { it.value }.take(8).map { it.key }

    val formatSec = HashMap<String, Long>()
    for ((key, sec) in secondsByBook) {
        if (sec <= 0L) continue
        val fmt = booksByKey[key]?.format?.trim()?.takeIf { it.isNotEmpty() }?.uppercase(Locale.US) ?: continue
        formatSec[fmt] = (formatSec[fmt] ?: 0L) + sec
    }
    val formatList = formatSec.entries.sortedByDescending { it.value }.map { Pair(it.key, it.value) }

    val quotes = yearAnnotations
        .map { item -> item.selectedText.trim().ifBlank { item.noteText.trim() } to (booksByKey[item.bookKey]?.name.orEmpty()) }
        .filter { (text, _) -> text.length in 2..120 }
        .distinctBy { it.first }
        .take(5)

    return AnnualPosterData(
        yearSeconds = yearSeconds,
        yearWords = yearWords,
        prevYearSeconds = prevYearSeconds,
        monthSeconds = monthSeconds.toList(),
        hourSeconds = hourSeconds.toList(),
        activeDays = activeDays,
        goalMetDays = streaks.first,
        peakHour = peakHour,
        finishedBooks = yearFinished,
        highlights = yearHighlights,
        notes = yearNotes,
        savedWords = savedWords,
        topAuthors = topAuthorList,
        topTags = topTags,
        formatSeconds = formatList,
        quotes = quotes,
        currentStreakDays = streaks.second,
        longestStreakDays = streaks.third,
    )
}

// ── Poster chrome ───────────────────────────────────────────────────────────

@Composable
private fun PosterFrame(
    pageIndex: Int,
    dark: Boolean,
    title: String,
    subtitle: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    val bg = if (dark) PosterBlack else PosterCream
    val fg = if (dark) PosterCreamText else Color(0xFF1B191C)
    val subFg = if (dark) Color(0xFF9E9AA6) else Color(0xFF6E6A75)
    val accent = if (dark) PosterOrangeOnDark else PosterOrange

    Surface(
        modifier = Modifier.fillMaxSize().padding(vertical = 8.dp),
        shape = RoundedCornerShape(6.dp),
        color = bg,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 24.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "KOODO",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 4.sp,
                    color = fg,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = String.format(Locale.US, "%02d", pageIndex),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Serif,
                    color = accent,
                )
            }
            Spacer(Modifier.height(20.dp))
            Box(modifier = Modifier.width(32.dp).height(3.dp).background(accent))
            Spacer(Modifier.height(12.dp))
            Text(text = title, fontSize = 27.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, color = fg)
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(text = subtitle, fontSize = 13.sp, lineHeight = 19.sp, color = subFg)
            }
            Spacer(Modifier.height(20.dp))
            content()
            Spacer(Modifier.height(24.dp))
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(text = "Koodo Reader", fontSize = 11.sp, letterSpacing = 1.sp, color = subFg)
                Spacer(Modifier.weight(1f))
                Text(
                    text = String.format(Locale.US, "%02d / %02d", pageIndex, ANNUAL_TOTAL_PAGES),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Serif,
                    color = subFg,
                )
            }
        }
    }
}

// ── Page 1: Cover ───────────────────────────────────────────────────────────

@Composable
private fun AnnualCoverPoster(
    year: Int,
    nickname: String,
    sinceYear: Int,
    readerYearCount: Int,
    asOfMonth: Int,
    asOfDay: Int,
) {
    Surface(
        modifier = Modifier.fillMaxSize().padding(vertical = 8.dp),
        shape = RoundedCornerShape(4.dp),
        color = PosterBlack,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawCircle(
                    color = PosterOrange,
                    radius = size.width * 0.62f,
                    center = Offset(size.width * 0.98f, size.height * 0.27f),
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 26.dp),
            ) {
                Text(
                    text = "KOODO",
                    color = PosterCreamText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 4.sp,
                )
                Spacer(Modifier.height(155.dp))

                val yStr = year.toString().padStart(4, '0')
                val firstPart = yStr.take((yStr.length - 2).coerceAtLeast(0))
                val lastPart = yStr.drop((yStr.length - 2).coerceAtLeast(0))
                Text(
                    text = buildAnnotatedString {
                        withStyle(SpanStyle(color = PosterCreamText)) { append(firstPart) }
                        withStyle(SpanStyle(color = PosterOrange)) { append(lastPart) }
                    },
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    fontSize = if (yStr.length > 4) 72.sp else 94.sp,
                    lineHeight = 100.sp,
                    maxLines = 1,
                )

                Spacer(Modifier.height(24.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(shape = CircleShape, color = Color(0xFFF5F0E8), modifier = Modifier.size(46.dp)) {
                        Box(contentAlignment = Alignment.Center) {
                            ReedIcon(R.drawable.ic_r_user, Modifier.size(26.dp), Color(0xFF1B191C))
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = nickname,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = PosterCreamText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = t("READER SINCE {y} · Year {n}")
                                .replace("{y}", sinceYear.toString())
                                .replace("{n}", readerYearCount.toString()),
                            fontSize = 11.sp,
                            color = Color(0xFFB7B0A4),
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))

                Text(
                    text = t("As of {m}/{d} · Your time, nights and traces with books this year")
                        .replace("{m}", asOfMonth.toString())
                        .replace("{d}", asOfDay.toString()),
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    color = Color(0xFFD8D2C5),
                )

                Spacer(Modifier.height(26.dp))

                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = t("Koodo {y} annual report").replace("{y}", year.toString()),
                        fontSize = 11.sp,
                        color = Color(0xFF9E978C),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = String.format(Locale.US, "01 / %02d", ANNUAL_TOTAL_PAGES),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Serif,
                        color = Color(0xFF9E978C),
                    )
                }
            }

            // Vertical annual report title over the orange circle.
            Box(modifier = Modifier.fillMaxSize()) {
                val vTitle = t("Annual Reading Report")
                Column(
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 92.dp, end = 26.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (vTitle.length <= 8) {
                        vTitle.forEach { ch ->
                            Text(
                                text = ch.toString(),
                                fontSize = 22.sp,
                                lineHeight = 28.sp,
                                fontWeight = FontWeight.Bold,
                                color = PosterCreamText,
                                textAlign = TextAlign.Center,
                            )
                        }
                    } else {
                        Text(
                            text = vTitle,
                            fontSize = 20.sp,
                            lineHeight = 26.sp,
                            fontWeight = FontWeight.Bold,
                            color = PosterCreamText,
                            textAlign = TextAlign.End,
                            modifier = Modifier.widthIn(max = 116.dp),
                        )
                    }
                }
            }
        }
    }
}

// ── Data pages 2..10 ────────────────────────────────────────────────────────

@Composable
private fun AnnualTimePoster(year: Int, data: AnnualPosterData) {
    PosterFrame(
        pageIndex = 2,
        dark = true,
        title = t("Annual reading time"),
        subtitle = t("Every hour spent with books in {y}").replace("{y}", year.toString()),
    ) {
        val hours = data.yearSeconds / 3600L
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = hours.toString(),
                fontSize = 82.sp,
                lineHeight = 88.sp,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                color = PosterCreamText,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = t("Hour unit"),
                fontSize = 22.sp,
                color = PosterOrangeOnDark,
                modifier = Modifier.padding(bottom = 10.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = statsFormatDuration(data.yearSeconds),
            fontSize = 20.sp,
            fontWeight = FontWeight.Medium,
            color = PosterCreamText,
        )

        Spacer(Modifier.height(28.dp))

        Surface(shape = RoundedCornerShape(14.dp), color = Color(0xFF1F1E23)) {
            Column(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
                Text(text = t("Compared with last year"), fontSize = 13.sp, color = Color(0xFF9E9AA6))
                Spacer(Modifier.height(10.dp))
                if (data.prevYearSeconds > 0L) {
                    val pct = (data.yearSeconds - data.prevYearSeconds) * 100.0 / data.prevYearSeconds
                    Text(
                        text = String.format(Locale.US, "%+.1f%%", pct),
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Serif,
                        color = PosterOrangeOnDark,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = t("Last year: {d}").replace("{d}", statsFormatDuration(data.prevYearSeconds)),
                        fontSize = 13.sp,
                        color = Color(0xFFB9B4C0),
                    )
                } else {
                    Text(
                        text = t("No prior-year data to compare"),
                        fontSize = 15.sp,
                        color = Color(0xFFB9B4C0),
                    )
                }
            }
        }
    }
}

@Composable
private fun AnnualHabitPoster(year: Int, data: AnnualPosterData) {
    PosterFrame(
        pageIndex = 3,
        dark = false,
        title = t("Reading days & habits"),
        subtitle = t("Small daily moments add up in {y}").replace("{y}", year.toString()),
    ) {
        Text(
            text = data.activeDays.toString(),
            fontSize = 78.sp,
            lineHeight = 84.sp,
            fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF1B191C),
        )
        Text(text = t("Active reading days"), fontSize = 16.sp, color = Color(0xFF6E6A75))

        Spacer(Modifier.height(26.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Surface(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp),
                color = Color(0xFFEAE3D6),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = data.goalMetDays.toString(),
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Serif,
                        color = PosterOrange,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(text = t("Goal met days"), fontSize = 13.sp, color = Color(0xFF5D5966))
                }
            }
            Surface(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp),
                color = Color(0xFFEAE3D6),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    val peak = data.peakHour
                    Text(
                        text = if (peak != null) String.format(Locale.US, "%02d:00", peak) else "—",
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Serif,
                        color = PosterPurpleOnLight,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(text = t("Most active hour"), fontSize = 13.sp, color = Color(0xFF5D5966))
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Surface(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp),
                color = Color(0xFFEAE3D6),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = data.currentStreakDays.toString(),
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Serif,
                        color = PosterOrange,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(text = t("Current streak"), fontSize = 13.sp, color = Color(0xFF5D5966))
                }
            }
            Surface(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp),
                color = Color(0xFFEAE3D6),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = data.longestStreakDays.toString(),
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Serif,
                        color = PosterPurpleOnLight,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(text = t("Longest streak"), fontSize = 13.sp, color = Color(0xFF5D5966))
                }
            }
        }
    }
}

@Composable
private fun AnnualFinishedPoster(
    year: Int,
    data: AnnualPosterData,
    onOpenBook: ((String) -> Unit)?,
) {
    var showAllFinished by remember(year) { mutableStateOf(false) }
    PosterFrame(
        pageIndex = 4,
        dark = true,
        title = t("Books finished this year"),
        subtitle = t("Stories you closed the cover on in {y}").replace("{y}", year.toString()),
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = data.finishedBooks.size.toString(),
                fontSize = 78.sp,
                lineHeight = 84.sp,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                color = PosterCreamText,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = t("Book unit"),
                fontSize = 20.sp,
                color = PosterOrangeOnDark,
                modifier = Modifier.padding(bottom = 10.dp),
            )
        }

        Spacer(Modifier.height(20.dp))

        if (data.finishedBooks.isEmpty()) {
            Text(
                text = t("No finished books recorded in this year"),
                fontSize = 14.sp,
                lineHeight = 22.sp,
                color = Color(0xFFB9B4C0),
            )
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                data.finishedBooks.take(4).forEach { book ->
                    ReedCover(
                        book = book,
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(5f / 7f)
                            .then(
                                if (onOpenBook != null) {
                                    Modifier
                                        .clip(RoundedCornerShape(5.dp))
                                        .clickable { onOpenBook(book.key) }
                                } else {
                                    Modifier
                                },
                            ),
                        cornerDp = 5,
                    )
                }
                repeat(4 - data.finishedBooks.take(4).size) {
                    Spacer(Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(22.dp))
            val listedBooks = if (showAllFinished) data.finishedBooks else data.finishedBooks.take(6)
            listedBooks.forEachIndexed { idx, book ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (onOpenBook != null) {
                                Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onOpenBook(book.key) }
                            } else {
                                Modifier
                            },
                        )
                        .padding(horizontal = 6.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${idx + 1}",
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                        color = PosterOrangeOnDark,
                        modifier = Modifier.width(22.dp),
                    )
                    Text(
                        text = book.name.orEmpty(),
                        fontSize = 14.sp,
                        color = PosterCreamText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if (data.finishedBooks.size > 6) {
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { showAllFinished = !showAllFinished }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (showAllFinished) {
                            t("Show less")
                        } else {
                            t("View all {n} books").replace("{n}", data.finishedBooks.size.toString()) + " ›"
                        },
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = PosterOrangeOnDark,
                    )
                }
            }
        }
    }
}

@Composable
private fun AnnualWordsNotesPoster(year: Int, data: AnnualPosterData) {
    PosterFrame(
        pageIndex = 5,
        dark = false,
        title = t("Words, highlights & notes"),
        subtitle = t("The marks you left behind in {y}").replace("{y}", year.toString()),
    ) {
        Text(
            text = formatCompactCount(data.yearWords),
            fontSize = 68.sp,
            lineHeight = 76.sp,
            fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.Bold,
            color = PosterPurpleOnLight,
        )
        Text(text = t("Recorded words read"), fontSize = 15.sp, color = Color(0xFF6E6A75))

        Spacer(Modifier.height(24.dp))

        val items = listOf(
            Triple(t("Highlights added"), data.highlights.toString(), R.drawable.ic_r_pen_box),
            Triple(t("Thoughts added"), data.notes.toString(), R.drawable.ic_r_note),
            Triple(t("Saved words"), data.savedWords.toString(), R.drawable.ic_r_bookmark),
        )
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items.forEach { (label, value, iconRes) ->
                Surface(shape = RoundedCornerShape(12.dp), color = Color(0xFFEAE3D6)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ReedIcon(iconRes, Modifier.size(22.dp), PosterPurpleOnLight)
                        Spacer(Modifier.width(12.dp))
                        Text(text = label, fontSize = 15.sp, color = Color(0xFF1B191C), modifier = Modifier.weight(1f))
                        Text(text = value, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = PosterOrange)
                    }
                }
            }
        }
    }
}

@Composable
private fun AnnualMonthRhythmPoster(year: Int, data: AnnualPosterData) {
    PosterFrame(
        pageIndex = 6,
        dark = true,
        title = t("Monthly reading rhythm"),
        subtitle = t("Twelve months of turning pages in {y}").replace("{y}", year.toString()),
    ) {
        StatsBarChart(
            values = data.monthSeconds,
            labels = (1..12).map { it.toString() },
            barColor = PosterOrangeOnDark,
            labelColor = Color(0xFFB9B4C0),
            trackColor = Color(0xFF2A282F),
            heightDp = 168,
            barSpacingDp = 5,
            showLabelAt = { true },
        )
        Spacer(Modifier.height(24.dp))
        val maxSec = data.monthSeconds.maxOrNull() ?: 0L
        Surface(shape = RoundedCornerShape(14.dp), color = Color(0xFF1F1E23)) {
            Column(modifier = Modifier.fillMaxWidth().padding(18.dp)) {
                Text(text = t("Most invested month"), fontSize = 13.sp, color = Color(0xFF9E9AA6))
                Spacer(Modifier.height(8.dp))
                if (maxSec > 0L) {
                    val bestIdx = data.monthSeconds.indexOf(maxSec)
                    Text(
                        text = statsMonthLabel(bestIdx + 1),
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                        color = PosterCreamText,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = statsFormatDuration(maxSec),
                        fontSize = 14.sp,
                        color = PosterOrangeOnDark,
                    )
                } else {
                    Text(text = "—", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = PosterCreamText)
                }
            }
        }
    }
}

@Composable
private fun AnnualHourPoster(year: Int, data: AnnualPosterData) {
    PosterFrame(
        pageIndex = 7,
        dark = false,
        title = t("Reading moments of the day"),
        subtitle = t("When you opened a book in {y}").replace("{y}", year.toString()),
    ) {
        StatsBarChart(
            values = data.hourSeconds,
            labels = (0..23).map { it.toString() },
            barColor = PosterPurpleOnLight,
            labelColor = Color(0xFF6E6A75),
            trackColor = Color(0xFFE3DCD0),
            heightDp = 156,
            barSpacingDp = 2,
            showLabelAt = { it % 4 == 0 },
        )
        Spacer(Modifier.height(22.dp))
        val peak = data.peakHour
        Surface(shape = RoundedCornerShape(14.dp), color = Color(0xFFEAE3D6)) {
            Column(modifier = Modifier.fillMaxWidth().padding(18.dp)) {
                Text(text = t("Peak hour"), fontSize = 13.sp, color = Color(0xFF6E6A75))
                Spacer(Modifier.height(6.dp))
                if (peak != null) {
                    Text(
                        text = String.format(Locale.US, "%02d:00 - %02d:00", peak, (peak + 1) % 24),
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        color = PosterPurpleOnLight,
                    )
                } else {
                    Text(
                        text = t("No reading sessions recorded"),
                        fontSize = 15.sp,
                        color = Color(0xFF6E6A75),
                    )
                }
            }
        }
    }
}

@Composable
private fun AnnualAuthorsPoster(year: Int, data: AnnualPosterData) {
    PosterFrame(
        pageIndex = 8,
        dark = true,
        title = t("Top 5 authors of the year"),
        subtitle = t("Voices you returned to most in {y}").replace("{y}", year.toString()),
    ) {
        if (data.topAuthors.isEmpty()) {
            Text(
                text = t("No author reading data in this year"),
                fontSize = 14.sp,
                color = Color(0xFFB9B4C0),
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                data.topAuthors.forEachIndexed { idx, pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = String.format(Locale.US, "%02d", idx + 1),
                            fontSize = 24.sp,
                            fontFamily = FontFamily.Serif,
                            fontWeight = FontWeight.Bold,
                            color = PosterOrangeOnDark,
                            modifier = Modifier.width(40.dp),
                        )
                        Text(
                            text = pair.first,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Medium,
                            color = PosterCreamText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = statsFormatDuration(pair.second),
                            fontSize = 12.sp,
                            color = Color(0xFF9E9AA6),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AnnualTagsFormatsPoster(year: Int, data: AnnualPosterData) {
    PosterFrame(
        pageIndex = 9,
        dark = false,
        title = t("Tags & shelf mix"),
        subtitle = t("What your {y} reading was made of").replace("{y}", year.toString()),
    ) {
        Text(text = t("Tags"), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1B191C))
        Spacer(Modifier.height(10.dp))
        if (data.topTags.isEmpty()) {
            Text(
                text = t("No tags recorded for this year"),
                fontSize = 13.sp,
                color = Color(0xFF6E6A75),
            )
        } else {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                data.topTags.forEach { tag ->
                    Surface(shape = RoundedCornerShape(20.dp), color = PosterPurpleOnLight.copy(alpha = 0.12f)) {
                        Text(
                            text = "#$tag",
                            fontSize = 14.sp,
                            color = PosterPurpleOnLight,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(24.dp))

        Text(text = t("Formats read"), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1B191C))
        Spacer(Modifier.height(8.dp))
        val totalFormatSec = data.formatSeconds.sumOf { it.second }
        if (totalFormatSec <= 0L) {
            Text(text = t("No format data in this year"), fontSize = 13.sp, color = Color(0xFF6E6A75))
        } else {
            data.formatSeconds.take(5).forEach { (fmt, sec) ->
                val fraction = sec.toFloat() / totalFormatSec.toFloat()
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Row {
                        Text(text = fmt, fontSize = 13.sp, color = Color(0xFF1B191C), modifier = Modifier.weight(1f))
                        Text(text = "${(fraction * 100).roundToInt()}%", fontSize = 12.sp, color = Color(0xFF6E6A75))
                    }
                    Spacer(Modifier.height(5.dp))
                    Box(
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(Color(0xFFE0D8CA)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(3.dp))
                                .background(PosterOrange),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AnnualQuotesSharePoster(
    year: Int,
    data: AnnualPosterData,
    onShare: () -> Unit,
) {
    PosterFrame(
        pageIndex = 10,
        dark = true,
        title = t("Lines worth keeping"),
        subtitle = t("Favorite excerpts from {y}").replace("{y}", year.toString()),
    ) {
        if (data.quotes.isEmpty()) {
            Surface(shape = RoundedCornerShape(14.dp), color = Color(0xFF1F1E23)) {
                Column(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
                    Text(
                        text = t("Keep reading, one page at a time"),
                        fontSize = 20.sp,
                        lineHeight = 30.sp,
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                        color = PosterCreamText,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = t("Add highlights while reading to collect your favorite lines"),
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                        color = Color(0xFF9E9AA6),
                    )
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                data.quotes.forEach { (quote, bookTitle) ->
                    Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .fillMaxHeight()
                                .background(PosterPurpleOnDark),
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = quote,
                                fontSize = 15.sp,
                                lineHeight = 24.sp,
                                fontFamily = FontFamily.Serif,
                                fontStyle = FontStyle.Italic,
                                color = PosterCreamText,
                            )
                            if (bookTitle.isNotBlank()) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = t("From {book}").replace("{book}", bookTitle),
                                    fontSize = 12.sp,
                                    color = Color(0xFF9E9AA6),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(26.dp))

        Button(
            onClick = onShare,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = PosterOrange,
                contentColor = Color.White,
            ),
        ) {
            ReedIcon(R.drawable.ic_r_share, Modifier.size(20.dp), Color.White)
            Spacer(Modifier.width(8.dp))
            Text(text = t("Share annual reading report"), fontSize = 15.sp, fontWeight = FontWeight.Medium)
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = t("Tip: use the share button to send your annual summary and quotes as text"),
            fontSize = 11.sp,
            color = Color(0xFF9E9AA6),
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
