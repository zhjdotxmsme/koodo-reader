package com.koodoreader.reader.shell.home

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.core.data.entity.WordEntity
import com.koodoreader.feature.stats.IsoDay
import com.koodoreader.feature.stats.ManualStatEntry
import com.koodoreader.feature.stats.ReadingGoals
import com.koodoreader.feature.stats.ReadingSession
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.NoteListItem
import com.koodoreader.reader.shell.ShellDataHub
import com.koodoreader.reader.shell.ShellTab
import com.koodoreader.reader.shell.org.BookOrgSnapshot
import com.koodoreader.reader.shell.stats.BadgeProgress
import com.koodoreader.reader.shell.stats.effectiveSessionsForStats
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedCover
import com.koodoreader.reader.shell.ui.ReedIcon
import com.koodoreader.reader.shell.ui.ReedSheet
import com.koodoreader.reader.shell.ui.ReedSheetHeader
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.floor

/** Derived, real-only dataset shared by all Home cards for one composition pass. */
internal class HomeData(
    val hub: ShellDataHub,
    val books: List<BookEntity>,
    val allBooksByKey: Map<String, BookEntity>,
    val progress: Map<String, Double>,
    val updatedAtMillis: Map<String, Long>,
    val recentMillis: Map<String, Long>,
    val sessions: List<ReadingSession>,
    val manualEntries: List<ManualStatEntry>,
    val secondsByDay: Map<Long, Long>,
    val wordsByDay: Map<Long, Long>,
    val secondsByBook: Map<String, Long>,
    val goals: ReadingGoals,
    val todayEpochDay: Long,
    val orgSnapshot: BookOrgSnapshot,
    val annotations: List<NoteListItem>,
    val words: List<WordEntity>,
    val badges: List<BadgeProgress>,
    val finishedThisYear: List<BookEntity>,
    val finishedThisMonth: List<BookEntity>,
    val finishedAt: Map<String, Long> = emptyMap(),
    val privateOrTrashedBookKeys: Set<String> = emptySet(),
) {
    val todayIso = HomeLogic.isoDayOf(todayEpochDay)
    val totalSeconds: Long = HomeLogic.totalSeconds(sessions, manualEntries)
    val totalWords: Long = HomeLogic.totalWords(sessions, manualEntries)
    val streakDays: Int = HomeLogic.readingStreakDays(secondsByDay, todayEpochDay)
    val booksByKey: Map<String, BookEntity> = books.associateBy { it.key }
    val sessionBookKeys: Set<String> = sessions.filter { it.seconds > 0L }.map { it.bookKey }.toSet()

    fun progressOf(key: String): Double = (progress[key] ?: 0.0).coerceIn(0.0, 1.0)

    fun lastOpenMillis(key: String): Long = maxOf(recentMillis[key] ?: 0L, updatedAtMillis[key] ?: 0L)

    fun secondsForBook(key: String): Long = secondsByBook[key] ?: 0L

    fun remainingMinutes(book: BookEntity): Int? =
        HomeLogic.remainingMinutes(book, progressOf(book.key), secondsForBook(book.key))

    /** Most recently opened books (recent open time or progress write time > 0). */
    fun openedBooksSorted(): List<BookEntity> =
        books.filter { lastOpenMillis(it.key) > 0L }.sortedByDescending { lastOpenMillis(it.key) }

    /** Primary book for "currently reading": in-progress most recent, else most recently opened. */
    fun pickCurrentBook(): BookEntity? {
        val inProgress = books
            .filter { progressOf(it.key) < 0.99 && (progressOf(it.key) > 0.0 || lastOpenMillis(it.key) > 0L) }
            .maxByOrNull { lastOpenMillis(it.key) }
        return inProgress ?: openedBooksSorted().firstOrNull()
    }

    fun todaySeconds(): Long = secondsByDay[todayEpochDay] ?: 0L

    fun todayWords(): Long = wordsByDay[todayEpochDay] ?: 0L
}

// ── Pure Home privacy & timer helpers (plain JVM) ───────────────────────────

/**
 * Sessions included in Home statistics aggregates. Always drops private and
 * trashed books ([hiddenBookKeys]) and applies the shared minimum-duration rule
 * used by the main stats screen, independently of shelf private visibility.
 */
internal fun filterHomeStatsSessions(
    sessions: List<ReadingSession> = emptyList(),
    hiddenBookKeys: Set<String> = emptySet(),
    minSessionSeconds: Long = 0L,
): List<ReadingSession> =
    effectiveSessionsForStats(sessions.filter { it.bookKey !in hiddenBookKeys }, minSessionSeconds)

/** Manual backfills included in Home statistics aggregates (hidden books dropped). */
internal fun filterHomeStatsManual(
    manual: List<ManualStatEntry> = emptyList(),
    hiddenBookKeys: Set<String> = emptySet(),
): List<ManualStatEntry> =
    manual.filter { it.bookKey == null || it.bookKey !in hiddenBookKeys }

/**
 * Resolves the timer's selected book. Falls back to the most recent book ONLY
 * when the user has never explicitly picked a book ([selectedBookKey] == null);
 * a stale/missing explicit selection never silently records onto another book.
 */
internal fun resolveReadingTimerSelectedBook(
    selectedBookKey: String? = null,
    visibleBooksByKey: Map<String, BookEntity> = emptyMap(),
    recentBooks: List<BookEntity> = emptyList(),
): BookEntity? {
    if (selectedBookKey == null) return recentBooks.firstOrNull()
    return recentBooks.firstOrNull { it.key == selectedBookKey } ?: visibleBooksByKey[selectedBookKey]
}

/** Highlight pool for Home revisit: excludes private/trashed book keys outright. */
internal fun homeQuoteReviewPool(
    annotations: List<NoteListItem> = emptyList(),
    visibleBookKeys: Set<String> = emptySet(),
    excludedBookKeys: Set<String> = emptySet(),
): List<NoteListItem> =
    annotations.filter {
        it.selectedText.isNotBlank() && it.bookKey in visibleBookKeys && it.bookKey !in excludedBookKeys
    }

/** Vocabulary card pool for Home: excludes words from private/trashed books. */
internal fun homeWordCardPool(
    words: List<WordEntity> = emptyList(),
    visibleBookKeys: Set<String> = emptySet(),
    excludedBookKeys: Set<String> = emptySet(),
): List<WordEntity> =
    words.filter {
        !it.word.isNullOrBlank() &&
            (it.bookKey == null || (it.bookKey in visibleBookKeys && it.bookKey !in excludedBookKeys))
    }

/**
 * Splits an elapsed interval `[startMs, endMs)` across local civil day boundaries
 * in [zone]. The returned ISO `YYYY-MM-DD` buckets contain only positive second
 * counts and always sum strictly to `totalSeconds` (when positive).
 *
 * When [totalSeconds] is null, wall-clock seconds `(endMs - startMs) / 1000` are
 * used; otherwise the supplied active elapsed total is apportioned across the
 * days proportional to each day's share of the wall-clock window (largest
 * remainder method), so paused gaps do not inflate any day and rounding never
 * loses or creates a second.
 */
internal fun splitSecondsByDayBetween(
    startMs: Long = 0L,
    endMs: Long = 0L,
    zone: TimeZone = TimeZone.getDefault(),
    totalSeconds: Long? = null,
): List<Pair<String, Long>> {
    val targetTotal = (totalSeconds ?: ((endMs - startMs).coerceAtLeast(0L) / 1_000L)).coerceAtLeast(0L)
    if (targetTotal <= 0L) return emptyList()

    fun isoOf(ms: Long): String {
        val iso = IsoDay.ofMillis(ms, zone.getOffset(ms) / 60_000)
        return String.format(Locale.US, "%04d-%02d-%02d", iso.year, iso.month, iso.day)
    }

    if (endMs <= startMs) return listOf(isoOf(endMs) to targetTotal)

    val daySegments = ArrayList<Pair<String, Long>>() // ISO day to wall-clock millis in window
    var cursor = startMs
    while (cursor < endMs) {
        val cal = Calendar.getInstance(zone).apply { timeInMillis = cursor }
        val y = cal.get(Calendar.YEAR)
        val m = cal.get(Calendar.MONTH)
        val d = cal.get(Calendar.DAY_OF_MONTH)
        val nextMidnightCal = Calendar.getInstance(zone).apply {
            clear()
            set(y, m, d, 0, 0, 0)
            add(Calendar.DAY_OF_MONTH, 1)
        }
        val nextMidnight = nextMidnightCal.timeInMillis
        val segEnd = minOf(endMs, nextMidnight)
        if (segEnd <= cursor) break
        val label = String.format(Locale.US, "%04d-%02d-%02d", y, m + 1, d)
        daySegments.add(label to (segEnd - cursor))
        cursor = segEnd
    }
    if (daySegments.isEmpty()) return listOf(isoOf(startMs) to targetTotal)

    val totalWindowMillis = daySegments.sumOf { it.second }.coerceAtLeast(1L)
    val rawShares = daySegments.map { seg -> seg.second.toDouble() * targetTotal.toDouble() / totalWindowMillis }
    val allocated = rawShares.map { floor(it).toLong() }.toMutableList()
    var remaining = targetTotal - allocated.sum()
    if (remaining > 0L) {
        val byRemainder = rawShares.indices.sortedByDescending { rawShares[it] - allocated[it] }
        var idx = 0
        while (remaining > 0L) {
            allocated[byRemainder[idx % byRemainder.size]] += 1L
            remaining--
            idx++
        }
    }
    return daySegments.indices
        .map { daySegments[it].first to allocated[it] }
        .filter { it.second > 0L }
}

internal data class HomeActions(
    val onOpenBook: (String) -> Unit,
    val onSwitchTab: (ShellTab) -> Unit,
    val onOpenGoalRecords: () -> Unit,
    val onOpenAchievements: () -> Unit,
    val onOpenAnnualReport: () -> Unit,
    val onOpenTags: () -> Unit,
    val onOpenCategories: () -> Unit,
    val onEditGoal: () -> Unit,
    val onJumpToAnnotation: (bookKey: String, cfi: String?) -> Unit,
)

@Composable
internal fun HomeCardHeader(
    title: String,
    modifier: Modifier = Modifier,
    onTitleClick: (() -> Unit)? = null,
    showChevron: Boolean = onTitleClick != null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = Reed.primaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.then(
                if (onTitleClick != null) Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onTitleClick) else Modifier
            ),
        )
        if (showChevron) {
            ReedIcon(
                R.drawable.ic_r_chevron_right,
                Modifier
                    .padding(start = 2.dp)
                    .size(20.dp)
                    .then(if (onTitleClick != null) Modifier.clickable(onClick = onTitleClick) else Modifier),
                Reed.secondaryText,
            )
        }
        Spacer(Modifier.weight(1f))
        if (trailing != null) trailing()
    }
}

@Composable
internal fun SmallCircleIconButton(
    resId: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Reed.primaryText,
    iconSize: Dp = 20.dp,
    touchSize: Dp = 32.dp,
) {
    Box(
        modifier = modifier
            .size(touchSize)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        ReedIcon(resId, Modifier.size(iconSize), tint)
    }
}

@Composable
internal fun MetricCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier.then(
            if (onClick != null) Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick) else Modifier
        ),
    ) {
        Text(label, fontSize = 13.sp, color = Reed.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(5.dp))
        Text(value, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Reed.primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun HomeEmptyBlock(
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = message,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            color = Reed.secondaryText,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onAction,
                colors = ButtonDefaults.buttonColors(containerColor = Reed.primary),
                shape = RoundedCornerShape(8.dp),
            ) {
                Text(actionLabel, color = Color.White, fontSize = 14.sp)
            }
        }
    }
}

/** Localized human duration ("{h} hr {m} min", "{h} hr", "{m} min"). */
@Composable
internal fun formatDurationText(seconds: Long): String {    val s = seconds.coerceAtLeast(0L)
    val h = s / 3600L
    val m = (s % 3600L) / 60L
    return when {
        h > 0L && m > 0L -> t("{h} hr {m} min").replace("{h}", h.toString()).replace("{m}", m.toString())
        h > 0L -> t("{h} hr").replace("{h}", h.toString())
        s > 0L && m == 0L -> t("{m} min").replace("{m}", "1")
        else -> t("{m} min").replace("{m}", m.toString())
    }
}

/** Small "View all (N) ›" affordance used at the bottom of truncated book cards. */
@Composable
internal fun ViewAllTextButton(
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = t("View all ({n})").replace("{n}", count.toString()),
            fontSize = 13.sp,
            color = Reed.primary,
            maxLines = 1,
        )
        ReedIcon(R.drawable.ic_r_chevron_right, Modifier.size(16.dp), Reed.primary)
    }
}

/**
 * Shared bottom sheet listing every book behind a Home card (cover, title, author,
 * optional completion date). Tapping a row opens that book.
 */
@Composable
internal fun HomeBookListSheet(
    title: String,
    books: List<BookEntity>,
    onOpenBook: (String) -> Unit,
    onDismiss: () -> Unit,
    finishedAtByKey: Map<String, Long> = emptyMap(),
    modifier: Modifier = Modifier,
) {
    ReedSheet(onDismiss = onDismiss, modifier = modifier) {
        ReedSheetHeader(
            title = title,
            subtitle = t("{n} books").replace("{n}", books.size.toString()),
        )
        if (books.isEmpty()) {
            Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                HomeEmptyBlock(message = t("No books to show"))
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .padding(horizontal = 20.dp),
            ) {
                items(items = books, key = { it.key }) { book ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                onDismiss()
                                onOpenBook(book.key)
                            }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ReedCover(
                            book = book,
                            modifier = Modifier
                                .width(42.dp)
                                .aspectRatio(5f / 7f),
                            cornerDp = 4,
                        )
                        Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(
                                text = book.name.orEmpty().ifBlank { t("Untitled") },
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                color = Reed.primaryText,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val author = book.author.orEmpty().ifBlank { t("Unknown author") }
                            Text(
                                text = author,
                                fontSize = 13.sp,
                                color = Reed.secondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                            val finishedMs = finishedAtByKey[book.key]
                            if (finishedMs != null && finishedMs > 0L) {
                                val dateText = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(finishedMs))
                                Text(
                                    text = t("Finished {date}").replace("{date}", dateText),
                                    fontSize = 12.sp,
                                    color = Reed.primary,
                                    maxLines = 1,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun sharePlainText(context: Context, text: String, chooserTitle: String) {
    runCatching {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, chooserTitle)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(send, chooserTitle))
    }
}

@Composable
internal fun BadgeHexagon(
    unlocked: Boolean,
    iconRes: Int,
    modifier: Modifier = Modifier,
) {
    val primary = Reed.primary
    val track = Reed.trackFill
    Box(modifier = modifier.size(52.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val path = Path().apply {
                moveTo(w * 0.5f, h * 0.02f)
                lineTo(w * 0.95f, h * 0.26f)
                lineTo(w * 0.95f, h * 0.74f)
                lineTo(w * 0.5f, h * 0.98f)
                lineTo(w * 0.05f, h * 0.74f)
                lineTo(w * 0.05f, h * 0.26f)
                close()
            }
            drawPath(path, color = if (unlocked) primary else track)
            // Subtle inner facet highlight for unlocked medals.
            if (unlocked) {
                drawCircle(
                    color = Color.White.copy(alpha = 0.14f),
                    radius = w * 0.34f,
                    center = Offset(w * 0.5f, h * 0.44f),
                )
            }
        }
        ReedIcon(
            iconRes,
            Modifier.size(24.dp),
            tint = if (unlocked) Color.White else Reed.secondaryText.copy(alpha = 0.7f),
        )
    }
}
