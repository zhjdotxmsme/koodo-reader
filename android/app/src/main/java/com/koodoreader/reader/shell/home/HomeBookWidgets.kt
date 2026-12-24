package com.koodoreader.reader.shell.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.ShellTab
import com.koodoreader.reader.shell.ShelfStatusFilterSignal
import com.koodoreader.reader.shell.org.BookOrgLogic
import com.koodoreader.reader.shell.org.BookOrgStore
import com.koodoreader.reader.shell.org.ShelfBookStatus
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedCard
import com.koodoreader.reader.shell.ui.ReedCover
import com.koodoreader.reader.shell.ui.ReedDivider
import com.koodoreader.reader.shell.ui.ReedIcon
import com.koodoreader.reader.shell.ui.formatCompactCount
import java.util.Locale
import kotlin.random.Random

// ── CURRENTLY_READING ─────────────────────────────────────────────────────────

@Composable
internal fun CurrentlyReadingWidget(data: HomeData, actions: HomeActions) {
    val book = remember(data.books, data.progress, data.recentMillis, data.updatedAtMillis) {
        data.pickCurrentBook()
    }
    Box(modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        // Two paper sheets peeking out underneath the main card.
        Surface(
            modifier = Modifier
                .matchParentSize()
                .padding(horizontal = 12.dp)
                .offset(y = 10.dp),
            shape = RoundedCornerShape(Reed.cardRadius),
            color = Reed.cardBg,
            border = BorderStroke(1.dp, Reed.cardBorder),
        ) {}
        Surface(
            modifier = Modifier
                .matchParentSize()
                .padding(horizontal = 6.dp)
                .offset(y = 5.dp),
            shape = RoundedCornerShape(Reed.cardRadius),
            color = Reed.cardBg,
            border = BorderStroke(1.dp, Reed.cardBorder),
        ) {}

        ReedCard {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 13.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            ShelfStatusFilterSignal.request(ShelfBookStatus.READING.key)
                            actions.onSwitchTab(ShellTab.LIBRARY)
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = t("Currently reading"),
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        color = Reed.primaryText,
                        maxLines = 1,
                    )
                    ReedIcon(
                        R.drawable.ic_r_chevron_right,
                        Modifier.size(20.dp),
                        Reed.secondaryText,
                    )
                    Spacer(Modifier.weight(1f))
                    if (data.streakDays > 0) {
                        Text(
                            text = t("{n}-day streak").replace("{n}", data.streakDays.toString()),
                            fontSize = 13.sp,
                            color = Reed.secondaryText,
                            maxLines = 1,
                        )
                    }
                }

                if (book == null) {
                    HomeEmptyBlock(
                        message = t("Pick a good book from your bookshelf to start reading"),
                        actionLabel = t("Pick a book from bookshelf"),
                        onAction = { actions.onSwitchTab(ShellTab.LIBRARY) },
                    )
                    return@Column
                }

                Spacer(Modifier.height(10.dp))
                val p = data.progressOf(book.key)
                val bookSeconds = data.secondsForBook(book.key)

                Row(verticalAlignment = Alignment.Top) {
                    ReedCover(
                        book = book,
                        modifier = Modifier
                            .width(78.dp)
                            .aspectRatio(5f / 7f)
                            .clickable { actions.onOpenBook(book.key) },
                        cornerDp = 6,
                    )
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(
                            text = book.name.orEmpty().ifBlank { t("Untitled") },
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                            color = Reed.primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = book.author.orEmpty().ifBlank { t("Unknown author") },
                            fontSize = 14.sp,
                            color = Reed.secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                        Spacer(Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val remainingLabel = HomeRemainingEstimate.from(p, data.remainingMinutes(book))
                            val remainingText = when (remainingLabel) {
                                HomeRemainingEstimate.Label.Finished -> t("Finished")
                                HomeRemainingEstimate.Label.AlmostDone -> t("Almost finished")
                                is HomeRemainingEstimate.Label.HoursMinutes -> {
                                    val raw = t("Remaining hours minutes")
                                    if (raw.contains("{h}") && raw.contains("{m}")) {
                                        raw.replace("{h}", remainingLabel.hours.toString())
                                            .replace("{m}", remainingLabel.minutes.toString())
                                    } else {
                                        val hm = t("{h} hr {m} min")
                                            .replace("{h}", remainingLabel.hours.toString())
                                            .replace("{m}", remainingLabel.minutes.toString())
                                        t("Remaining {time}").replace("{time}", hm)
                                    }
                                }
                                is HomeRemainingEstimate.Label.MinutesOnly -> {
                                    val raw = t("Remaining minutes")
                                    if (raw.contains("{m}")) {
                                        raw.replace("{m}", remainingLabel.minutes.toString())
                                    } else {
                                        val mOnly = t("{m} min").replace("{m}", remainingLabel.minutes.toString())
                                        t("Remaining {time}").replace("{time}", mOnly)
                                    }
                                }
                                HomeRemainingEstimate.Label.ReadPercentFallback ->
                                    t("Progress {pct}").replace("{pct}", String.format(Locale.US, "%.1f", p * 100))
                            }
                            Text(
                                text = remainingText,
                                fontSize = 14.sp,
                                color = Reed.secondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = String.format(Locale.getDefault(), "%.1f%%", p * 100),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = Reed.primaryText,
                                maxLines = 1,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { p.toFloat().coerceIn(0f, 1f) },
                            color = Reed.primary,
                            trackColor = Reed.trackFill,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(RoundedCornerShape(3.dp)),
                        )
                    }
                }

                ReedDivider(Modifier.padding(vertical = 10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ReedIcon(R.drawable.ic_r_clock, Modifier.size(18.dp), Reed.secondaryText)
                    Spacer(Modifier.width(6.dp))
                    val readLabel = when {
                        bookSeconds >= 60L -> t("Read {m} min").replace("{m}", (bookSeconds / 60L).toString())
                        else -> t("Read less than 1 min")
                    }
                    Text(
                        text = readLabel,
                        fontSize = 14.sp,
                        color = Reed.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { actions.onOpenBook(book.key) }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = t("Continue reading"),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = Reed.primary,
                            maxLines = 1,
                        )
                        Spacer(Modifier.width(4.dp))
                        ReedIcon(R.drawable.ic_r_arrow_right, Modifier.size(18.dp), Reed.primary)
                    }
                }
            }
        }
    }
}

// ── RANDOM_PICK ───────────────────────────────────────────────────────────────

@Composable
internal fun RandomPickWidget(data: HomeData, actions: HomeActions) {
    var refreshTick by remember { mutableIntStateOf(1) }
    var showAll by remember { mutableStateOf(false) }
    val allShuffled = remember(refreshTick, data.books) {
        data.books.shuffled(Random(refreshTick))
    }
    val picks = allShuffled.take(5)

    ReedCard {
        Column(Modifier.padding(16.dp)) {
            HomeCardHeader(
                title = t("Random Picks"),
                onTitleClick = { showAll = true },
                trailing = {
                    SmallCircleIconButton(
                        resId = R.drawable.ic_r_refresh,
                        onClick = { refreshTick++ },
                        tint = Reed.primaryText,
                        iconSize = 20.dp,
                    )
                },
            )
            if (picks.isEmpty()) {
                HomeEmptyBlock(
                    message = t("No books on your shelf yet"),
                    actionLabel = t("Go to bookshelf"),
                    onAction = { actions.onSwitchTab(ShellTab.LIBRARY) },
                )
            } else {
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    for (index in 0 until 5) {
                        val book = picks.getOrNull(index)
                        if (book == null) {
                            Spacer(Modifier.weight(1f))
                        } else {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(6.dp))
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
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = book.name.orEmpty().ifBlank { t("Untitled") },
                                    fontSize = 12.sp,
                                    color = Reed.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAll) {
        HomeBookListSheet(
            title = t("Random Picks"),
            books = allShuffled,
            onOpenBook = actions.onOpenBook,
            onDismiss = { showAll = false },
        )
    }
}

// ── ALMOST_FINISHED ───────────────────────────────────────────────────────────

@Composable
internal fun AlmostFinishedWidget(data: HomeData, actions: HomeActions) {
    val candidates = remember(data.books, data.progress) {
        data.books
            .filter { val p = data.progressOf(it.key); p >= 0.70 && p < 0.99 }
            .sortedByDescending { data.progressOf(it.key) }
            .take(3)
    }

    ReedCard {
        Column(Modifier.padding(16.dp)) {
            HomeCardHeader(
                title = t("Almost Done"),
                onTitleClick = {
                    ShelfStatusFilterSignal.request(ShelfBookStatus.READING.key)
                    actions.onSwitchTab(ShellTab.LIBRARY)
                },
            )
            if (candidates.isEmpty()) {
                HomeEmptyBlock(message = t("No books are close to finishing yet"))
            } else {
                Spacer(Modifier.height(12.dp))
                candidates.forEachIndexed { index, book ->
                    if (index > 0) Spacer(Modifier.height(14.dp))
                    val p = data.progressOf(book.key)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { actions.onOpenBook(book.key) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ReedCover(
                            book = book,
                            modifier = Modifier
                                .width(46.dp)
                                .aspectRatio(5f / 7f),
                            cornerDp = 4,
                        )
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(
                                text = book.name.orEmpty().ifBlank { t("Untitled") },
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                color = Reed.primaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(4.dp))
                            val rem = data.remainingMinutes(book)
                            Text(
                                text = if (rem != null) {
                                    t("About {m} min left").replace("{m}", rem.toString())
                                } else {
                                    t("Progress {pct}").replace("{pct}", String.format(Locale.US, "%.1f", p * 100))
                                },
                                fontSize = 13.sp,
                                color = Reed.secondaryText,
                                maxLines = 1,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier.size(44.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            val track = Reed.trackFill
                            val primary = Reed.primary
                            Canvas(Modifier.fillMaxSize()) {
                                val strokeW = 3.5.dp.toPx()
                                val stroke = Stroke(width = strokeW, cap = StrokeCap.Round)
                                val arcTopLeft = Offset(strokeW / 2f, strokeW / 2f)
                                val arcSize = Size(size.width - strokeW, size.height - strokeW)
                                drawArc(
                                    color = track,
                                    startAngle = 0f,
                                    sweepAngle = 360f,
                                    useCenter = false,
                                    topLeft = arcTopLeft,
                                    size = arcSize,
                                    style = stroke,
                                )
                                drawArc(
                                    color = primary,
                                    startAngle = -90f,
                                    sweepAngle = (p * 360f).toFloat(),
                                    useCenter = false,
                                    topLeft = arcTopLeft,
                                    size = arcSize,
                                    style = stroke,
                                )
                            }
                            Text(
                                text = "${(p * 100).toInt()}%",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                color = Reed.primaryText,
                            )
                        }
                    }
                }
            }
        }
    }
}

// ── LONG_UNREAD ───────────────────────────────────────────────────────────────

@Composable
internal fun LongUnreadWidget(data: HomeData, actions: HomeActions) {
    val context = LocalContext.current
    var showAll by remember { mutableStateOf(false) }
    val stalledBooks = remember(data.books, data.progress, data.recentMillis, data.updatedAtMillis, data.orgSnapshot, data.todayEpochDay) {
        data.books
            .filter { book ->
                val p = data.progressOf(book.key)
                p in 0.02..0.95 &&
                    BookOrgLogic.effectiveStatus(book.key, data.orgSnapshot, p) == ShelfBookStatus.READING
            }
            .sortedBy { data.lastOpenMillis(it.key) }
    }
    val candidate = stalledBooks.firstOrNull()

    ReedCard {
        Column(Modifier.padding(16.dp)) {
            HomeCardHeader(
                title = t("Long Time No See"),
                onTitleClick = { showAll = true },
            )
            if (candidate == null) {
                HomeEmptyBlock(message = t("No stalled books waiting for you right now"))
            } else {
                Spacer(Modifier.height(12.dp))
                val p = data.progressOf(candidate.key)
                val lastOpen = data.lastOpenMillis(candidate.key)
                val daysIdle = if (lastOpen > 0L) {
                    (data.todayEpochDay - HomeLogic.epochDayOfMillis(lastOpen)).coerceAtLeast(0L)
                } else {
                    null
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { actions.onOpenBook(candidate.key) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ReedCover(
                        book = candidate,
                        modifier = Modifier
                            .width(54.dp)
                            .aspectRatio(5f / 7f),
                        cornerDp = 4,
                    )
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(
                            text = candidate.name.orEmpty().ifBlank { t("Untitled") },
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                            color = Reed.primaryText,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (daysIdle != null) {
                                t("At {p}% · {d} days since last open")
                                    .replace("{p}", ((p * 100).toInt()).toString())
                                    .replace("{d}", daysIdle.toString())
                            } else {
                                t("Started · {p}%").replace("{p}", ((p * 100).toInt()).toString())
                            },
                            fontSize = 13.sp,
                            color = Reed.secondaryText,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = {
                            BookOrgStore.get(context)
                                .setReadingStatus(candidate.key, ShelfBookStatus.PAUSED)
                        },
                    ) {
                        Text(t("Shelve for now"), fontSize = 14.sp, color = Reed.secondaryText)
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { actions.onOpenBook(candidate.key) },
                        colors = ButtonDefaults.buttonColors(containerColor = Reed.primary),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                    ) {
                        Text(t("Resume reading"), fontSize = 14.sp, color = Color.White)
                    }
                }
            }
        }
    }

    if (showAll) {
        HomeBookListSheet(
            title = t("Long Time No See"),
            books = stalledBooks,
            onOpenBook = actions.onOpenBook,
            onDismiss = { showAll = false },
        )
    }
}

// ── NEW_BOOKS ─────────────────────────────────────────────────────────────────

@Composable
internal fun NewBooksWidget(data: HomeData, actions: HomeActions) {
    var showAll by remember { mutableStateOf(false) }
    val allNewest = remember(data.books) {
        data.books.sortedWith(compareByDescending<BookEntity> { it.createdAt ?: 0L }.thenByDescending { it.key })
    }
    val newest = allNewest.take(5)

    ReedCard {
        Column(Modifier.padding(16.dp)) {
            HomeCardHeader(
                title = t("New on Shelf"),
                onTitleClick = { showAll = true },
            )
            if (newest.isEmpty()) {
                HomeEmptyBlock(
                    message = t("No books on your shelf yet"),
                    actionLabel = t("Go to bookshelf"),
                    onAction = { actions.onSwitchTab(ShellTab.LIBRARY) },
                )
            } else {
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    for (index in 0 until 5) {
                        val book = newest.getOrNull(index)
                        if (book == null) {
                            Spacer(Modifier.weight(1f))
                        } else {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(6.dp))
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
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = book.name.orEmpty().ifBlank { t("Untitled") },
                                    fontSize = 12.sp,
                                    color = Reed.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAll) {
        HomeBookListSheet(
            title = t("New on Shelf"),
            books = allNewest,
            onOpenBook = actions.onOpenBook,
            onDismiss = { showAll = false },
        )
    }
}

// ── NEXT_TO_READ ──────────────────────────────────────────────────────────────
@Composable
internal fun NextToReadWidget(data: HomeData, actions: HomeActions) {
    val wantList = remember(data.books, data.progress, data.orgSnapshot) {
        data.books.filter { book ->
            BookOrgLogic.effectiveStatus(book.key, data.orgSnapshot, data.progressOf(book.key)) == ShelfBookStatus.WANT_TO_READ
        }.take(5)
    }

    ReedCard {
        Column(Modifier.padding(16.dp)) {
            HomeCardHeader(
                title = t("Up Next"),
                onTitleClick = {
                    ShelfStatusFilterSignal.request(ShelfBookStatus.WANT_TO_READ.key)
                    actions.onSwitchTab(ShellTab.LIBRARY)
                },
            )
            if (wantList.isEmpty()) {
                HomeEmptyBlock(
                    message = t("Add books from the bookshelf menu to your want-to-read list"),
                    actionLabel = t("Go to bookshelf"),
                    onAction = { actions.onSwitchTab(ShellTab.LIBRARY) },
                )
            } else {
                Spacer(Modifier.height(8.dp))
                wantList.forEach { book ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { actions.onOpenBook(book.key) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ReedCover(
                            book = book,
                            modifier = Modifier
                                .width(40.dp)
                                .aspectRatio(5f / 7f),
                            cornerDp = 4,
                        )
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(
                                text = book.name.orEmpty().ifBlank { t("Untitled") },
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                color = Reed.primaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val sub = when {
                                (book.totalChars ?: 0) > 0 -> t("{count} words")
                                    .replace("{count}", formatCompactCount(book.totalChars!!.toLong()))
                                !book.author.isNullOrBlank() -> book.author.orEmpty()
                                else -> ""
                            }
                            if (sub.isNotBlank()) {
                                Text(
                                    text = sub,
                                    fontSize = 12.sp,
                                    color = Reed.secondaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }
                        Button(
                            onClick = { actions.onOpenBook(book.key) },
                            colors = ButtonDefaults.buttonColors(containerColor = Reed.primary),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Text(t("Start"), fontSize = 13.sp, color = Color.White)
                        }
                    }
                }
            }
        }
    }
}

// ── KEEP_LISTENING ────────────────────────────────────────────────────────────

@Composable
internal fun KeepListeningWidget(data: HomeData, actions: HomeActions) {
    val book = remember(data.books, data.progress, data.recentMillis, data.updatedAtMillis) {
        data.pickCurrentBook()
    }

    ReedCard {
        Column(Modifier.padding(16.dp)) {
            HomeCardHeader(
                title = t("Keep Listening"),
                onTitleClick = {
                    ShelfStatusFilterSignal.request(ShelfBookStatus.READING.key)
                    actions.onSwitchTab(ShellTab.LIBRARY)
                },
            )
            if (book == null) {
                HomeEmptyBlock(
                    message = t("Pick a book to read and listen to"),
                    actionLabel = t("Go to bookshelf"),
                    onAction = { actions.onSwitchTab(ShellTab.LIBRARY) },
                )
            } else {
                Spacer(Modifier.height(14.dp))
                val p = data.progressOf(book.key)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ReedCover(
                        book = book,
                        modifier = Modifier
                            .width(56.dp)
                            .aspectRatio(5f / 7f)
                            .clickable { actions.onOpenBook(book.key) },
                        cornerDp = 4,
                    )
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(
                            text = book.name.orEmpty().ifBlank { t("Untitled") },
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = Reed.primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(4.dp))
                        val author = book.author.orEmpty().ifBlank { t("Unknown author") }
                        Text(
                            text = if (p > 0.0) {
                                "$author · ${String.format(Locale.getDefault(), "%.1f%%", p * 100)}"
                            } else {
                                author
                            },
                            fontSize = 13.sp,
                            color = Reed.secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(Reed.primary)
                            .clickable { actions.onOpenBook(book.key) },
                        contentAlignment = Alignment.Center,
                    ) {
                        ReedIcon(R.drawable.ic_r_headphones, Modifier.size(22.dp), Color.White)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = t("Open book to listen with TTS"),
                    fontSize = 12.sp,
                    color = Reed.secondaryText,
                    lineHeight = 17.sp,
                )
            }
        }
    }
}
