package com.koodoreader.reader.shell.stats

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.feature.stats.IsoDay
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.LibraryPrefs
import com.koodoreader.reader.shell.ReaderProgressPrefs
import com.koodoreader.reader.shell.ShellDataHub
import com.koodoreader.reader.shell.org.BookOrgLogic
import com.koodoreader.reader.shell.org.BookOrgStore
import com.koodoreader.reader.shell.org.ShelfBookStatus
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedBackBar
import com.koodoreader.reader.shell.ui.ReedCard
import com.koodoreader.reader.shell.ui.ReedCover
import com.koodoreader.reader.shell.ui.ReedIcon
import com.koodoreader.reader.shell.ui.ReedIconButton
import com.koodoreader.reader.shell.ui.ReedMenuItem
import com.koodoreader.reader.shell.ui.ReedMoreButton
import com.koodoreader.reader.shell.ui.ReedPopupMenu
import com.koodoreader.reader.shell.ui.ReedSearchBar
import com.koodoreader.reader.shell.ui.ReedUnderlineTabs
import com.koodoreader.reader.shell.ui.formatCompactCount
import java.util.Calendar
import java.util.Locale

private class ReadingTimelineEntry(
    val book: BookEntity,
    val groupYear: Int,
    val groupMonth: Int,
    val startYear: Int,
    val startMonth: Int,
    val lastReadMillis: Long,
    val firstReadMillis: Long,
    val fraction: Double,
    val totalSeconds: Long,
    val words: Long,
    val estimatedWords: Boolean = false,
)

private class TimelineYearGroup(
    val year: Int,
    val months: List<TimelineMonthGroup>,
    val count: Int,
)

private class TimelineMonthGroup(
    val year: Int,
    val month: Int,
    val entries: List<ReadingTimelineEntry>,
)

@Composable
fun MyReadingScreen(
    onBack: () -> Unit,
    onOpenBook: (bookKey: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val app = context.applicationContext as Application
    val hub = remember(context) { ShellDataHub.get(app) }
    val orgStore = remember(context) { BookOrgStore.get(context) }

    val books by hub.books.collectAsStateWithLifecycle()
    val sessions by hub.sessions.collectAsStateWithLifecycle()
    val manualEntries by hub.manualEntries.collectAsStateWithLifecycle()
    val progressFractions by hub.progressFractions.collectAsStateWithLifecycle()
    val recentMillis by hub.recentMillis.collectAsStateWithLifecycle()
    val orgSnapshot by orgStore.snapshot.collectAsStateWithLifecycle()

    val resumeTick = statsRememberResumeTick()
    LaunchedEffect(Unit) { hub.refresh() }

    val libraryPrefs = remember(context) { LibraryPrefs(context) }
    val trashedKeys = remember(libraryPrefs, resumeTick) { libraryPrefs.trashed() }
    val progressPrefs = remember(context) { ReaderProgressPrefs(context) }

    var tabIndex by rememberSaveable { mutableStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var sortByRecent by rememberSaveable { mutableStateOf(true) }
    var moreMenuOpen by remember { mutableStateOf(false) }

    val collapsedYears = remember { mutableStateMapOf<Int, Boolean>() }
    val collapsedMonths = remember { mutableStateMapOf<String, Boolean>() }

    val entries = remember(
        books, sessions, manualEntries, progressFractions, recentMillis, trashedKeys, orgSnapshot, progressPrefs,
    ) {
        val hiddenKeys = books.filter { it.key in trashedKeys || it.isPrivate }.map { it.key }.toSet() + trashedKeys
        val nonTrashed = books.filter { it.key !in trashedKeys && !it.isPrivate }
        val sessionByBook = sessions.filter { it.bookKey !in hiddenKeys }.groupBy { it.bookKey }
        val manualByBook = manualEntries.filter { it.bookKey != null && it.bookKey !in hiddenKeys }.groupBy { it.bookKey!! }

        val activityPool = nonTrashed.filter { b ->
            val key = b.key
            key in recentMillis ||
                (progressFractions[key] ?: 0.0) > 0.01 ||
                orgSnapshot.statusOverrides.containsKey(key) ||
                sessionByBook.containsKey(key) ||
                manualByBook.containsKey(key)
        }
        val basePool = if (activityPool.isNotEmpty()) activityPool else nonTrashed

        basePool.map { b ->
            val key = b.key
            val bSessions = sessionByBook[key].orEmpty()
            val bManual = manualByBook[key].orEmpty()

            val earliestSessionDay: IsoDay? = bSessions.minByOrNull { it.day.epochDay }?.day
            val earliestManualDay: IsoDay? = bManual
                .mapNotNull { statsManualIsoDay(it) }
                .minByOrNull { it.epochDay }
            val firstIso: IsoDay? = when {
                earliestSessionDay == null -> earliestManualDay
                earliestManualDay == null -> earliestSessionDay
                earliestSessionDay.epochDay <= earliestManualDay.epochDay -> earliestSessionDay
                else -> earliestManualDay
            }

            val updatedAt = progressPrefs.updatedAtOf(key) ?: 0L
            val latestSessionMs = bSessions.maxOfOrNull { if (it.startMillis > 0L) it.startMillis else it.endMillis } ?: 0L
            val lastManualMs = bManual.mapNotNull { e ->
                statsManualIsoDay(e)?.let { iso ->
                    Calendar.getInstance().apply { clear(); set(iso.year, iso.month - 1, iso.day, 12, 0, 0) }.timeInMillis
                }
            }.maxOrNull() ?: 0L

            var lastMs = maxOf(recentMillis[key] ?: 0L, updatedAt, latestSessionMs, lastManualMs)
            if (lastMs <= 0L) lastMs = b.createdAt ?: System.currentTimeMillis()

            val createdMs = b.createdAt ?: 0L
            var firstMs: Long = when {
                firstIso != null -> firstIso.let { iso ->
                    Calendar.getInstance().apply { clear(); set(iso.year, iso.month - 1, iso.day, 12, 0, 0) }.timeInMillis
                }
                createdMs > 0L -> createdMs
                updatedAt > 0L -> updatedAt
                else -> lastMs
            }
            if (firstMs <= 0L) firstMs = lastMs

            val groupCal = Calendar.getInstance().apply { timeInMillis = lastMs }
            val startCal = Calendar.getInstance().apply { timeInMillis = firstMs }

            val totalSec = bSessions.sumOf { it.seconds } + bManual.sumOf { it.seconds }
            val recordedWords = bSessions.sumOf { it.words } + bManual.sumOf { it.words }
            val frac = (progressFractions[key] ?: 0.0).coerceIn(0.0, 1.0)
            val (estWords, isEstimatedWords) = timelineWordsWithEstimate(
                recordedWords = recordedWords,
                totalChars = b.totalChars,
                fraction = frac,
            )

            ReadingTimelineEntry(
                book = b,
                groupYear = groupCal.get(Calendar.YEAR),
                groupMonth = groupCal.get(Calendar.MONTH) + 1,
                startYear = startCal.get(Calendar.YEAR),
                startMonth = startCal.get(Calendar.MONTH) + 1,
                lastReadMillis = lastMs,
                firstReadMillis = firstMs,
                fraction = frac,
                totalSeconds = totalSec,
                words = estWords,
                estimatedWords = isEstimatedWords,
            )
        }
    }

    fun statusOf(book: BookEntity): ShelfBookStatus =
        BookOrgLogic.effectiveStatus(book.key, orgSnapshot, progressFractions[book.key])

    val allPool = remember(entries) { entries.map { it.book } }
    val allCount = allPool.size
    val readingCount = allPool.count { statusOf(it) == ShelfBookStatus.READING }
    val pausedCount = allPool.count { statusOf(it) == ShelfBookStatus.PAUSED }
    val finishedCount = allPool.count { statusOf(it) == ShelfBookStatus.FINISHED }

    val tabFiltered = remember(entries, tabIndex, orgSnapshot, progressFractions) {
        entries.filter { entry ->
            when (tabIndex) {
                1 -> statusOf(entry.book) == ShelfBookStatus.READING
                2 -> statusOf(entry.book) == ShelfBookStatus.PAUSED
                3 -> statusOf(entry.book) == ShelfBookStatus.FINISHED
                else -> true
            }
        }
    }

    val visibleEntries = remember(tabFiltered, query, sortByRecent) {
        val q = query.trim()
        tabFiltered
            .filter { entry ->
                q.isEmpty() ||
                    entry.book.name.orEmpty().contains(q, ignoreCase = true) ||
                    entry.book.author.orEmpty().contains(q, ignoreCase = true)
            }
            .sortedWith(
                if (sortByRecent) compareByDescending { it.lastReadMillis } else compareByDescending { it.firstReadMillis },
            )
    }

    val yearGroups = remember(visibleEntries, sortByRecent) {
        visibleEntries
            .groupBy { if (sortByRecent) it.groupYear else it.startYear }
            .toSortedMap(compareByDescending { it })
            .map { (year, yearEntries) ->
                val months = yearEntries
                    .groupBy { if (sortByRecent) it.groupMonth else it.startMonth }
                    .toSortedMap(compareByDescending { it })
                    .map { (month, monthEntries) -> TimelineMonthGroup(year, month, monthEntries) }
                TimelineYearGroup(year, months, yearEntries.size)
            }
    }

    val chooserTitle = t("Share")
    val lblMyReading = t("My Reading")
    val sortLabel = if (sortByRecent) t("Sort by last read") else t("Sort by start date")
    val shareCurrentListText = buildTimelineShareText(
        title = "$lblMyReading (${visibleEntries.size})",
        entries = visibleEntries.take(200),
    )

    Column(modifier = modifier.fillMaxSize().background(Reed.pageBg)) {
        ReedBackBar(
            title = lblMyReading,
            onBack = onBack,
            actions = {
                ReedIconButton(
                    resId = R.drawable.ic_r_sort,
                    onClick = { sortByRecent = !sortByRecent },
                )
                Box {
                    ReedMoreButton(onClick = { moreMenuOpen = true }, circle = false)
                    ReedPopupMenu(
                        expanded = moreMenuOpen,
                        onDismiss = { moreMenuOpen = false },
                        items = listOf(
                            ReedMenuItem(
                                label = t("Sort by last read"),
                                icon = R.drawable.ic_r_clock,
                                checked = sortByRecent,
                                onClick = { sortByRecent = true },
                            ),
                            ReedMenuItem(
                                label = t("Sort by start date"),
                                icon = R.drawable.ic_r_calendar,
                                checked = !sortByRecent,
                                onClick = { sortByRecent = false },
                            ),
                            ReedMenuItem(
                                label = t("Share current list"),
                                icon = R.drawable.ic_r_share,
                                dividerBefore = true,
                                onClick = {
                                    statsShareText(context, shareCurrentListText, chooserTitle)
                                },
                            ),
                        ),
                        alignEnd = true,
                        anchorTopOffsetDp = 44,
                    )
                }
            },
        )

        ReedUnderlineTabs(
            labels = listOf(
                "${t("All")} $allCount",
                "${t("Reading now")} $readingCount",
                "${t("Paused")} $pausedCount",
                "${t("Finished")} $finishedCount",
            ),
            selectedIndex = tabIndex,
            onSelect = { tabIndex = it },
            modifier = Modifier.padding(horizontal = 8.dp),
            fontSize = 17.sp,
        )

        ReedSearchBar(
            value = query,
            onValueChange = { query = it },
            placeholder = t("Search {n} books").replace("{n}", allCount.toString()),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = sortLabel,
                fontSize = 12.sp,
                color = Reed.secondaryText,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = t("{n} books").replace("{n}", visibleEntries.size.toString()),
                fontSize = 12.sp,
                color = Reed.secondaryText,
            )
        }

        if (yearGroups.isEmpty()) {
            Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                ReedCard(modifier = Modifier.padding(24.dp)) {
                    StatsEmptyHint(
                        text = if (query.isNotBlank()) t("No books match your search") else t("No books in this category yet"),
                        modifier = Modifier.padding(horizontal = 20.dp),
                    )
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 14.dp, end = 16.dp, top = 6.dp, bottom = 28.dp),
            ) {
                yearGroups.forEach { yearGroup ->
                    val yearCollapsed = collapsedYears[yearGroup.year] == true
                    item(key = "year-${yearGroup.year}") {
                        val yearEntries = yearGroup.months.flatMap { it.entries }
                        val yearShareText = buildTimelineShareText(
                            title = "${statsYearLabel(yearGroup.year)} · $lblMyReading",
                            entries = yearEntries,
                        )
                        TimelineGroupHeader(
                            title = statsYearLabel(yearGroup.year),
                            count = yearGroup.count,
                            collapsed = yearCollapsed,
                            isYear = true,
                            onToggle = { collapsedYears[yearGroup.year] = !yearCollapsed },
                            onShare = { statsShareText(context, yearShareText, chooserTitle) },
                        )
                    }
                    if (!yearCollapsed) {
                        yearGroup.months.forEach { monthGroup ->
                            val monthKey = "${monthGroup.year}-${monthGroup.month}"
                            val monthCollapsed = collapsedMonths[monthKey] == true
                            item(key = "month-$monthKey") {
                                val monthShareText = buildTimelineShareText(
                                    title = "${statsYearLabel(monthGroup.year)} ${statsMonthLabel(monthGroup.month)}",
                                    entries = monthGroup.entries,
                                )
                                TimelineGroupHeader(
                                    title = statsMonthLabel(monthGroup.month),
                                    count = monthGroup.entries.size,
                                    collapsed = monthCollapsed,
                                    isYear = false,
                                    onToggle = { collapsedMonths[monthKey] = !monthCollapsed },
                                    onShare = { statsShareText(context, monthShareText, chooserTitle) },
                                )
                            }
                            if (!monthCollapsed) {
                                items(
                                    items = monthGroup.entries,
                                    key = { "book-${it.book.key}" },
                                ) { entry ->
                                    TimelineBookRow(
                                        entry = entry,
                                        onOpen = { onOpenBook(entry.book.key) },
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

@Composable
private fun buildTimelineShareText(title: String, entries: List<ReadingTimelineEntry>): String {
    val sepWords = t("{w} words")
    val titleFallback = t("Untitled")
    val sb = StringBuilder()
    sb.append(title).append('\n')
    entries.forEach { e ->
        sb.append(e.book.name.orEmpty().ifBlank { titleFallback })
            .append(" — ")
            .append(statsPercentText(e.fraction))
        if (e.words > 0L) {
            val wText = formatTimelineWordsValue(e.words, e.estimatedWords, formatCompactCount(e.words))
            sb.append(" · ").append(sepWords.replace("{w}", wText))
        }
        if (e.totalSeconds > 0L) {
            sb.append(" · ").append(statsFormatDuration(e.totalSeconds))
        }
        sb.append('\n')
    }
    return sb.toString().trimEnd()
}

@Composable
private fun TimelineGroupHeader(
    title: String,
    count: Int,
    collapsed: Boolean,
    isYear: Boolean,
    onToggle: () -> Unit,
    onShare: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = if (isYear) 0.dp else 18.dp, top = if (isYear) 6.dp else 2.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onToggle)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(if (isYear) 10.dp else 7.dp)
                .clip(CircleShape)
                .background(if (isYear) Reed.primary else Reed.secondaryText.copy(alpha = 0.65f)),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = title,
            fontSize = if (isYear) 18.sp else 16.sp,
            fontWeight = FontWeight.Bold,
            color = Reed.primaryText,
        )
        Spacer(Modifier.width(4.dp))
        ReedIcon(
            resId = if (collapsed) R.drawable.ic_r_chevron_right else R.drawable.ic_r_chevron_down,
            modifier = Modifier.size(20.dp),
            tint = Reed.secondaryText,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = count.toString(),
            fontSize = 13.sp,
            color = Reed.secondaryText,
        )
        Spacer(Modifier.weight(1f))
        ReedIconButton(
            resId = R.drawable.ic_r_share,
            onClick = onShare,
            tint = Reed.secondaryText,
            iconSize = 20.dp,
        )
    }
}

@Composable
private fun TimelineBookRow(
    entry: ReadingTimelineEntry,
    onOpen: () -> Unit,
) {
    val lineColor = Reed.cardBorder
    val dotFill = Reed.pageBg
    val dotStroke = Reed.primary

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind {
                val x = 6.dp.toPx()
                drawLine(
                    color = lineColor,
                    start = Offset(x, 0f),
                    end = Offset(x, size.height),
                    strokeWidth = 1.2.dp.toPx(),
                )
                val cy = 34.dp.toPx()
                drawCircle(color = dotFill, radius = 5.dp.toPx(), center = Offset(x, cy))
                drawCircle(
                    color = dotStroke,
                    radius = 5.dp.toPx(),
                    center = Offset(x, cy),
                    style = Stroke(width = 2.dp.toPx()),
                )
            },
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            Spacer(Modifier.width(22.dp))
            ReedCard(
                onClick = onOpen,
                modifier = Modifier.weight(1f).padding(vertical = 6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                text = t("Read to"),
                                fontSize = 13.sp,
                                color = Reed.secondaryText,
                                modifier = Modifier.padding(bottom = 3.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = statsPercentText(entry.fraction),
                                fontSize = 25.sp,
                                fontWeight = FontWeight.Bold,
                                color = Reed.primaryText,
                                maxLines = 1,
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = entry.book.name.orEmpty(),
                            fontSize = 16.sp,
                            lineHeight = 22.sp,
                            fontWeight = FontWeight.Medium,
                            color = Reed.primaryText,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(6.dp))
                        val metaParts = ArrayList<String>()
                        val currentYear = remember { Calendar.getInstance().get(Calendar.YEAR) }
                        val startedText = if (entry.startYear > 0 && entry.startYear != currentYear) {
                            t("Started on {date}").replace(
                                "{date}",
                                String.format(Locale.US, "%04d-%02d", entry.startYear, entry.startMonth),
                            )
                        } else {
                            t("Started in {m}").replace("{m}", entry.startMonth.toString())
                        }
                        metaParts.add(startedText)
                        if (entry.words > 0L) {
                            val wText = formatTimelineWordsValue(
                                entry.words,
                                entry.estimatedWords,
                                formatCompactCount(entry.words),
                            )
                            metaParts.add(t("{w} words").replace("{w}", wText))
                        }
                        if (entry.totalSeconds > 0L) {
                            metaParts.add(statsFormatDuration(entry.totalSeconds))
                        }
                        Text(
                            text = metaParts.joinToString(" · "),
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = Reed.secondaryText,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    ReedCover(
                        book = entry.book,
                        modifier = Modifier.width(66.dp).aspectRatio(5f / 7f),
                        cornerDp = 6,
                    )
                }
            }
        }
    }
}
