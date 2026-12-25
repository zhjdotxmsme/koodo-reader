package com.koodoreader.reader.shell.home

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.StatsWiring
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedCard
import com.koodoreader.reader.shell.ui.ReedCover
import com.koodoreader.reader.shell.ui.ReedDivider
import com.koodoreader.reader.shell.ui.ReedDropdownMenu
import com.koodoreader.reader.shell.ui.ReedIcon
import com.koodoreader.reader.shell.ui.ReedMenuItem
import com.koodoreader.reader.shell.ui.noteTimestampOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.CancellationException
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ── READING_CALENDAR ──────────────────────────────────────────────────────────

@Composable
internal fun ReadingCalendarWidget(data: HomeData, actions: HomeActions) {
    val today = data.todayEpochDay
    val todayIso = HomeLogic.isoDayOf(today)
    val mondayOffset = (todayIso.dayOfWeek + 6) % 7
    val thisMonday = today - mondayOffset.toLong()
    val startDay = thisMonday - 17L * 7L
    // Shared day sequence for the 18x7 grid and the lit-cell count so the header
    // number always equals the number of highlighted cells.
    val gridDays = remember(startDay) {
        (0 until 18 * 7).map { idx -> startDay + idx.toLong() }
    }
    val activeDays = gridDays.count { day ->
        day <= today && (data.secondsByDay[day] ?: 0L) > 0L
    }

    val c0 = Reed.trackFill
    val c1 = Reed.primary.copy(alpha = 0.28f)
    val c2 = Reed.primary.copy(alpha = 0.60f)
    val c3 = Reed.primary
    val futureColor = Reed.chipFill.copy(alpha = 0.45f)

    ReedCard(onClick = actions.onOpenGoalRecords) {
        Column(Modifier.padding(16.dp)) {
            HomeCardHeader(
                title = t("Reading Calendar"),
                showChevron = false,
                trailing = {
                    Text(
                        text = t("Last 18 weeks: {n} days").replace("{n}", activeDays.toString()),
                        fontSize = 13.sp,
                        color = Reed.secondaryText,
                    )
                },
            )
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                for (week in 0 until 18) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        for (dow in 0 until 7) {
                            val day = gridDays[week * 7 + dow]
                            val sec = data.secondsByDay[day] ?: 0L
                            val color = when {
                                day > today -> futureColor
                                sec <= 0L -> c0
                                sec < 1200L -> c1
                                sec < 3600L -> c2
                                else -> c3
                            }
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(color),
                            )
                        }
                    }
                }
            }
        }
    }
}

// ── QUOTE_REVIEW ──────────────────────────────────────────────────────────────

@Composable
internal fun QuoteReviewWidget(data: HomeData, actions: HomeActions) {
    var tick by remember { mutableIntStateOf(1) }
    val pool = remember(data.annotations, data.booksByKey, data.privateOrTrashedBookKeys) {
        homeQuoteReviewPool(data.annotations, data.booksByKey.keys, data.privateOrTrashedBookKeys)
    }
    val item = remember(tick, pool) { pool.shuffled(Random(tick)).firstOrNull() }

    ReedCard {
        Column(Modifier.padding(16.dp)) {
            HomeCardHeader(
                title = t("Highlight Revisit"),
                showChevron = false,
                trailing = {
                    if (pool.isNotEmpty()) {
                        SmallCircleIconButton(
                            resId = R.drawable.ic_r_refresh,
                            onClick = { tick++ },
                            iconSize = 20.dp,
                        )
                    }
                },
            )
            if (item == null) {
                HomeEmptyBlock(message = t("No highlights yet. Select text in a book to highlight it."))
            } else {
                Spacer(Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(2.dp))
                            .background(Reed.primary),
                    )
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(
                            text = item.selectedText,
                            fontSize = 15.sp,
                            lineHeight = 22.sp,
                            color = Reed.primaryText,
                            maxLines = 5,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (item.noteText.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = item.noteText,
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                                color = Reed.secondaryText,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                ReedDivider()
                Spacer(Modifier.height(10.dp))
                val book = data.booksByKey[item.bookKey]
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (book != null) {
                        ReedCover(
                            book = book,
                            modifier = Modifier
                                .width(24.dp)
                                .aspectRatio(5f / 7f),
                            cornerDp = 2,
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    val ts = noteTimestampOrNull(item.date, item.key)
                    val dateStr = if (ts != null) {
                        SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(ts))
                    } else {
                        ""
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = book?.name.orEmpty().ifBlank { item.chapter },
                            fontSize = 13.sp,
                            color = Reed.primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (dateStr.isNotBlank()) {
                            Text(text = dateStr, fontSize = 11.sp, color = Reed.secondaryText)
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                actions.onJumpToAnnotation(item.bookKey, item.cfi?.takeIf { it.isNotBlank() })
                            }
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = t("Jump to original"),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = Reed.primary,
                            maxLines = 1,
                        )
                        ReedIcon(R.drawable.ic_r_chevron_right, Modifier.size(16.dp), Reed.primary)
                    }
                }
            }
        }
    }
}

// ── WORD_CARD ─────────────────────────────────────────────────────────────────

@Composable
internal fun WordCardWidget(data: HomeData, actions: HomeActions) {
    var tick by remember { mutableIntStateOf(1) }
    val pool = remember(data.words, data.booksByKey, data.privateOrTrashedBookKeys) {
        homeWordCardPool(data.words, data.booksByKey.keys, data.privateOrTrashedBookKeys)
    }
    val item = remember(tick, pool) { pool.shuffled(Random(tick)).firstOrNull() }

    ReedCard {
        Column(Modifier.padding(16.dp)) {
            HomeCardHeader(title = t("Vocabulary Card"), showChevron = false)
            if (item == null) {
                HomeEmptyBlock(
                    message = t("No saved words"),
                    actionLabel = null,
                    onAction = null,
                )
            } else {
                Spacer(Modifier.height(12.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Reed.primary.copy(alpha = 0.08f))
                        .padding(16.dp),
                ) {
                    Text(
                        text = item.word.orEmpty(),
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        color = Reed.primaryText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val sentence = item.sentence.orEmpty()
                    if (sentence.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = sentence,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            color = Reed.primaryText.copy(alpha = 0.85f),
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val book = item.bookKey?.let { data.booksByKey[it] }
                    val source = listOfNotNull(
                        book?.name?.takeIf { n -> n.isNotBlank() },
                        item.chapter?.takeIf { c -> c.isNotBlank() },
                    ).joinToString(" · ")
                    if (source.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = source,
                            fontSize = 12.sp,
                            color = Reed.secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                val targetKey = item.bookKey?.takeIf { data.booksByKey.containsKey(it) }
                Row(modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { if (targetKey != null) actions.onOpenBook(targetKey) },
                        enabled = targetKey != null,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(t("Back to book"), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(10.dp))
                    Button(
                        onClick = { tick++ },
                        colors = ButtonDefaults.buttonColors(containerColor = Reed.primary),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(t("Another one"), fontSize = 14.sp, color = Color.White, maxLines = 1)
                    }
                }
            }
        }
    }
}

// ── ON_THIS_DAY ───────────────────────────────────────────────────────────────

@Composable
internal fun OnThisDayWidget(data: HomeData, actions: HomeActions) {
    val month = data.todayIso.month
    val dayOfMonth = data.todayIso.day
    val thisYear = data.todayIso.year

    val entries = remember(data.sessions, month, dayOfMonth, thisYear, data.booksByKey, data.privateOrTrashedBookKeys) {
        data.sessions
            .filter {
                it.day.month == month && it.day.day == dayOfMonth && it.day.year < thisYear &&
                    it.seconds > 0L && it.bookKey in data.booksByKey &&
                    it.bookKey !in data.privateOrTrashedBookKeys
            }
            .groupBy { Pair(it.day.year, it.bookKey) }
            .map { (pair, list) -> Triple(pair.first, pair.second, list.sumOf { s -> s.seconds }) }
            .sortedWith(compareByDescending<Triple<Int, String, Long>> { it.first }.thenByDescending { it.third })
            .take(6)
    }

    ReedCard {
        Column(Modifier.padding(16.dp)) {
            HomeCardHeader(title = t("On This Day"), showChevron = false)
            if (entries.isEmpty()) {
                HomeEmptyBlock(message = t("Future years will remember what you read today"))
            } else {
                Spacer(Modifier.height(8.dp))
                entries.forEach { (year, bookKey, seconds) ->
                    val canOpen = data.booksByKey.containsKey(bookKey)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .then(if (canOpen) Modifier.clickable { actions.onOpenBook(bookKey) } else Modifier)
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = year.toString(),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = Reed.primary,
                            modifier = Modifier.width(50.dp),
                        )
                        Text(
                            text = data.booksByKey[bookKey]?.name.orEmpty().ifBlank { t("Book not on shelf") },
                            fontSize = 14.sp,
                            color = Reed.primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = formatDurationText(seconds),
                            fontSize = 13.sp,
                            color = Reed.secondaryText,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

// ── ACHIEVEMENT_CARD ──────────────────────────────────────────────────────────

@Composable
internal fun AchievementCardWidget(data: HomeData, actions: HomeActions) {
    val badges = data.badges
    val unlockedCount = badges.count { it.unlocked }
    val displayBadges = remember(badges) {
        val unlocked = badges.filter { it.unlocked }
        val locked = badges.filter { !it.unlocked }.sortedByDescending { it.fraction }
        (unlocked + locked).take(4)
    }

    ReedCard {
        Column(Modifier.padding(16.dp)) {
            HomeCardHeader(
                title = t("Achievements"),
                onTitleClick = actions.onOpenAchievements,
                trailing = {
                    Text(
                        text = t("{x} / {y} unlocked")
                            .replace("{x}", unlockedCount.toString())
                            .replace("{y}", badges.size.toString()),
                        fontSize = 14.sp,
                        color = Reed.secondaryText,
                    )
                },
            )
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = actions.onOpenAchievements),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (index in 0 until 4) {
                    val b = displayBadges.getOrNull(index)
                    if (b == null) {
                        Spacer(Modifier.weight(1f))
                    } else {
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            BadgeHexagon(
                                unlocked = b.unlocked,
                                iconRes = HomeLogic.badgeIconRes(b.iconName),
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = t(b.nameKey),
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                color = if (b.unlocked) Reed.primaryText else Reed.secondaryText,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }

            val focus = displayBadges.firstOrNull { !it.unlocked } ?: displayBadges.firstOrNull()
            if (focus != null) {
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (focus.unlocked) t("Recently unlocked: {name}").replace("{name}", t(focus.nameKey))
                        else t("In progress: {name}").replace("{name}", t(focus.nameKey)),
                        fontSize = 12.sp,
                        color = Reed.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "${minOf(focus.current, focus.target)} / ${focus.target}",
                        fontSize = 12.sp,
                        color = Reed.secondaryText,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { focus.fraction },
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
}

// ── READING_TIMER ─────────────────────────────────────────────────────────────

@Composable
internal fun ReadingTimerWidget(data: HomeData) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()

    val running by ReadingTimerHub.running.collectAsState()
    val hubElapsedMs by ReadingTimerHub.elapsedMs.collectAsState()
    val selectedBookKey by ReadingTimerHub.bookKey.collectAsState()
    var recording by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        ReadingTimerHub.attach(appContext)
    }

    // UI-only ticker: keeps the hub's StateFlow fresh while visible. When this
    // card leaves composition (e.g. user opens a book), the hub keeps timing.
    LaunchedEffect(running) {
        while (running && isActive) {
            ReadingTimerHub.tickIfRunning()
            delay(500L)
        }
    }

    val liveElapsedMs = if (running) ReadingTimerHub.tickIfRunning() else hubElapsedMs
    val elapsedSec = liveElapsedMs / 1000L

    val recentBooks = remember(data.books, data.recentMillis, data.updatedAtMillis) {
        data.openedBooksSorted().ifEmpty { data.books }.take(8)
    }
    // Only default to the most recent book when the user has NOT explicitly
    // chosen a book; a missing hidden/deleted selection must not fall back onto
    // another book's stats.
    val selectedBook = resolveReadingTimerSelectedBook(selectedBookKey, data.booksByKey, recentBooks)
    var bookMenuExpanded by remember { mutableStateOf(false) }

    val savedToast = t("Added to today's reading stats")
    val failedToast = t("Failed to record reading time")

    ReedCard {
        Column(Modifier.padding(16.dp)) {
            HomeCardHeader(title = t("Reading Timer"), showChevron = false)

            Spacer(Modifier.height(12.dp))
            Box {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Reed.chipFill)
                        .clickable(enabled = recentBooks.isNotEmpty()) { bookMenuExpanded = true }
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (selectedBook != null) {
                        ReedCover(
                            book = selectedBook,
                            modifier = Modifier
                                .width(30.dp)
                                .aspectRatio(5f / 7f),
                            cornerDp = 3,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = selectedBook.name.orEmpty().ifBlank { t("Untitled") },
                            fontSize = 14.sp,
                            color = Reed.primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (recentBooks.size > 1) {
                            ReedIcon(R.drawable.ic_r_chevron_down, Modifier.size(18.dp), Reed.secondaryText)
                        }
                    } else {
                        Text(
                            text = t("Reading without a specific book"),
                            fontSize = 14.sp,
                            color = Reed.secondaryText,
                            maxLines = 1,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                ReedDropdownMenu(
                    expanded = bookMenuExpanded,
                    onDismiss = { bookMenuExpanded = false },
                    items = recentBooks.map { b ->
                        ReedMenuItem(
                            label = b.name.orEmpty().ifBlank { t("Untitled") },
                            onClick = { ReadingTimerHub.selectBook(b.key) },
                            icon = R.drawable.ic_r_book,
                        )
                    },
                )
            }

            Spacer(Modifier.height(20.dp))
            Text(
                text = HomeLogic.clockText(elapsedSec),
                fontFamily = FontFamily.Monospace,
                fontSize = 44.sp,
                fontWeight = FontWeight.Bold,
                color = Reed.primaryText,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(20.dp))

            Row(modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        if (running) {
                            ReadingTimerHub.pause()
                        } else {
                            ReadingTimerHub.start(selectedBook?.key)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (running) Reed.trackFill else Reed.primary,
                        contentColor = if (running) Reed.primaryText else Color.White,
                    ),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f).height(44.dp),
                ) {
                    ReedIcon(
                        if (running) R.drawable.ic_r_pause else R.drawable.ic_r_play,
                        Modifier.size(18.dp),
                        tint = if (running) Reed.primaryText else Color.White,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = when {
                            running -> t("Pause")
                            elapsedSec > 0L -> t("Resume")
                            else -> t("Start timer")
                        },
                        fontSize = 15.sp,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.width(10.dp))
                OutlinedButton(
                    onClick = {
                        if (recording) return@OutlinedButton
                        recording = true
                        // Pause and settle first; only reset after a successful write.
                        // Use real running segments (excludes paused & auto-session-suspended time)
                        // and write them in one batch so retries never double-insert half a batch.
                        ReadingTimerHub.pauseAndGetElapsedMs()
                        val bookKey = selectedBook?.key
                        val realSegments = ReadingTimerHub.consumeSegmentsForSave()
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                val msByDay = LinkedHashMap<String, Long>()
                                for (slice in splitTimerSegmentsAcrossDays(realSegments)) {
                                    if (slice.durationMillis > 0L) {
                                        msByDay[slice.day] = (msByDay[slice.day] ?: 0L) + slice.durationMillis
                                    }
                                }
                                val totalSec = (msByDay.values.sum() / 1000L).coerceAtMost(86_400L * 365L)
                                if (msByDay.isEmpty() || totalSec < 1L) {
                                    false
                                } else {
                                    // Integer seconds per day, remainder ms assigned to the largest day so
                                    // sum(seconds) == totalSec and no 0-second/0-word invalid row is created.
                                    val secByDay = LinkedHashMap<String, Long>()
                                    for ((day, ms) in msByDay) secByDay[day] = ms / 1000L
                                    val largestDay = msByDay.maxByOrNull { it.value }?.key
                                    if (largestDay != null) {
                                        val assigned = secByDay.values.sum()
                                        secByDay[largestDay] = (secByDay[largestDay] ?: 0L) + (totalSec - assigned).coerceAtLeast(0L)
                                    }
                                    val baseNow = System.currentTimeMillis()
                                    val entries = secByDay.entries.filter { it.value > 0L }.mapIndexed { idx, (day, secs) ->
                                        com.koodoreader.feature.stats.ManualStatEntry.validate(
                                            day = day,
                                            seconds = secs.coerceAtMost(com.koodoreader.feature.stats.ManualStatEntry.MAX_SECONDS),
                                            words = 0L,
                                            bookKey = bookKey,
                                            note = "Home reading timer",
                                            key = "m-timer-${baseNow}-$idx",
                                            nowMillis = baseNow + idx,
                                        ).getOrThrow()
                                    }
                                    try {
                                        StatsWiring.manualStats(appContext).addBatch(entries)
                                        true
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (_: Throwable) {
                                        false
                                    }
                                }
                            }
                            if (ok) {
                                ReadingTimerHub.reset()
                                data.hub.refresh()
                                Toast.makeText(appContext, savedToast, Toast.LENGTH_SHORT).show()
                            } else {
                                // Keep accumulated time in the hub for retry.
                                Toast.makeText(appContext, failedToast, Toast.LENGTH_SHORT).show()
                            }
                            recording = false
                        }
                    },
                    enabled = elapsedSec >= 1L && !recording,
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f).height(44.dp),
                ) {
                    Text(t("Record time"), fontSize = 15.sp, color = Reed.primary, maxLines = 1)
                }
            }
        }
    }
}
