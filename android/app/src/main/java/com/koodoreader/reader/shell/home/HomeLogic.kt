package com.koodoreader.reader.shell.home

import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.feature.stats.IsoDay
import com.koodoreader.feature.stats.ManualStatEntry
import com.koodoreader.feature.stats.ReadingSession
import com.koodoreader.reader.R
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.ceil

/**
 * Pure date / aggregation helpers for the Home dashboard widgets.
 * No Compose imports here so every number on a card can be traced to real data.
 */
object HomeLogic {

    const val DEFAULT_CHARS_PER_MINUTE: Double = 400.0

    fun todayIso(nowMillis: Long = System.currentTimeMillis()): IsoDay {
        val offsetMinutes = TimeZone.getDefault().getOffset(nowMillis) / 60_000
        return IsoDay.ofMillis(nowMillis, offsetMinutes)
    }

    fun todayEpochDay(nowMillis: Long = System.currentTimeMillis()): Long = todayIso(nowMillis).epochDay

    fun epochDayOfMillis(millis: Long): Long {
        val offsetMinutes = TimeZone.getDefault().getOffset(millis) / 60_000
        return IsoDay.ofMillis(millis, offsetMinutes).epochDay
    }

    fun isoDayOf(epochDay: Long): IsoDay = IsoDay.ofEpochDay(epochDay)

    fun dayKeyOf(epochDay: Long): String = IsoDay.ofEpochDay(epochDay).toString()

    fun localDayStartMillis(epochDay: Long): Long {
        val day = IsoDay.ofEpochDay(epochDay)
        return Calendar.getInstance().apply {
            clear()
            set(day.year, day.month - 1, day.day, 0, 0, 0)
        }.timeInMillis
    }

    fun yearDayRange(year: Int): Pair<Long, Long> =
        IsoDay(year, 1, 1).epochDay to IsoDay(year, 12, 31).epochDay

    fun monthDayRange(year: Int, month1Based: Int): Pair<Long, Long> {
        val start = IsoDay(year, month1Based, 1).epochDay
        val next = if (month1Based == 12) IsoDay(year + 1, 1, 1).epochDay else IsoDay(year, month1Based + 1, 1).epochDay
        return start to (next - 1L)
    }

    fun periodStartMillis(year: Int, month1Based: Int): Long =
        Calendar.getInstance().apply {
            clear()
            set(year, month1Based - 1, 1, 0, 0, 0)
        }.timeInMillis

    fun nextMonthStartMillis(year: Int, month1Based: Int): Long =
        if (month1Based == 12) periodStartMillis(year + 1, 1) else periodStartMillis(year, month1Based + 1)

    fun nextYearStartMillis(year: Int): Long = periodStartMillis(year + 1, 1)

    fun secondsByDay(sessions: List<ReadingSession>, manual: List<ManualStatEntry>): Map<Long, Long> {
        val out = LinkedHashMap<Long, Long>()
        for (s in sessions) out[s.day.epochDay] = (out[s.day.epochDay] ?: 0L) + s.seconds
        for (m in manual) {
            val day = runCatching { IsoDay.parse(m.day).epochDay }.getOrNull() ?: continue
            out[day] = (out[day] ?: 0L) + m.seconds
        }
        return out
    }

    fun wordsByDay(sessions: List<ReadingSession>, manual: List<ManualStatEntry>): Map<Long, Long> {
        val out = LinkedHashMap<Long, Long>()
        for (s in sessions) out[s.day.epochDay] = (out[s.day.epochDay] ?: 0L) + s.words
        for (m in manual) {
            val day = runCatching { IsoDay.parse(m.day).epochDay }.getOrNull() ?: continue
            out[day] = (out[day] ?: 0L) + m.words
        }
        return out
    }

    fun secondsByBook(sessions: List<ReadingSession>, manual: List<ManualStatEntry>): Map<String, Long> {
        val out = HashMap<String, Long>()
        for (s in sessions) {
            if (s.bookKey.isNotBlank()) out[s.bookKey] = (out[s.bookKey] ?: 0L) + s.seconds
        }
        for (m in manual) {
            val key = m.bookKey ?: continue
            if (key.isNotBlank()) out[key] = (out[key] ?: 0L) + m.seconds
        }
        return out
    }

    fun totalSeconds(sessions: List<ReadingSession>, manual: List<ManualStatEntry>): Long =
        sessions.sumOf { it.seconds } + manual.sumOf { it.seconds }

    fun totalWords(sessions: List<ReadingSession>, manual: List<ManualStatEntry>): Long =
        sessions.sumOf { it.words } + manual.sumOf { it.words }

    /** Consecutive days with reading time > 0 ending today (or yesterday when today is not read yet). */
    fun readingStreakDays(secondsByDay: Map<Long, Long>, todayEpochDay: Long): Int {
        var cursor = if ((secondsByDay[todayEpochDay] ?: 0L) > 0L) todayEpochDay else todayEpochDay - 1L
        var streak = 0
        while ((secondsByDay[cursor] ?: 0L) > 0L) {
            streak++
            cursor--
        }
        return streak
    }

    /**
     * Statistics-visible subset of the shelf list: drops every key in
     * [hiddenStatsBookKeys] (private + trashed). "Finished this year/month"
     * cards feed from this so the stats-facing aggregates keep excluding
     * private books even while they are temporarily visible on the shelf
     * (显示私密书籍 + unlocked), matching the sessions/manual/badges scope.
     */
    fun statsVisibleBooks(
        shelfBooks: List<BookEntity>,
        hiddenStatsBookKeys: Set<String>,
    ): List<BookEntity> = shelfBooks.filterNot { it.key in hiddenStatsBookKeys }

    /**
     * Books finished during [startDay]..[endDay] (inclusive local civil epochDays).
     * A book counts iff its completion timestamp in [finishedAtByKey] falls inside
     * [localDayStartMillis(startDay), localDayStartMillis(endDay + 1)).
     * Completion timestamps come from ShellDataHub.finishedAt (first time reaching
     * >=99% progress or manual "finished" mark), so re-reading an old finished book
     * in a new month/year never counts it as newly finished again.
     * Result is sorted by completion time descending (most recently finished first).
     */
    fun finishedBooksInPeriod(
        books: List<BookEntity>,
        finishedAtByKey: Map<String, Long>,
        startDay: Long,
        endDay: Long,
    ): List<BookEntity> {
        if (startDay > endDay) return emptyList()
        val startMillis = localDayStartMillis(startDay)
        val endExclusiveMillis = localDayStartMillis(endDay + 1L)
        return books.filter { book ->
            val finishedAt = finishedAtByKey[book.key]
            finishedAt != null && finishedAt in startMillis until endExclusiveMillis
        }.sortedByDescending { book ->
            finishedAtByKey[book.key] ?: 0L
        }
    }

    /** Distinct non-blank bookKeys with reading activity (seconds > 0) in [startEpochDay, endEpochDay]. */
    fun bookKeysReadInRange(
        sessions: List<ReadingSession>,
        manual: List<ManualStatEntry>,
        startEpochDay: Long,
        endEpochDay: Long,
    ): Set<String> {
        val out = HashSet<String>()
        for (s in sessions) {
            val d = s.day.epochDay
            if (d in startEpochDay..endEpochDay && s.seconds > 0L && s.bookKey.isNotBlank()) {
                out.add(s.bookKey)
            }
        }
        for (m in manual) {
            if (m.seconds <= 0L) continue
            val key = m.bookKey?.takeIf { it.isNotBlank() } ?: continue
            val day = runCatching { IsoDay.parse(m.day).epochDay }.getOrNull() ?: continue
            if (day in startEpochDay..endEpochDay) out.add(key)
        }
        return out
    }

    /** Speed estimate (chars per minute): book's own history when plausible, else 400 chars/min. */
    fun charsPerMinute(book: BookEntity, progress: Double, bookSeconds: Long): Double {
        val chars = book.totalChars ?: return DEFAULT_CHARS_PER_MINUTE
        if (chars <= 0 || progress <= 0.05 || progress >= 0.95 || bookSeconds < 60L) {
            return DEFAULT_CHARS_PER_MINUTE
        }
        val observed = (chars * progress) / (bookSeconds / 60.0)
        return observed.coerceIn(150.0, 1200.0)
    }

    /** Estimated remaining minutes, or null when book character count is unknown. */
    fun remainingMinutes(book: BookEntity, progress: Double, bookSeconds: Long): Int? {
        val chars = book.totalChars ?: return null
        if (chars <= 0) return null
        val remainingChars = chars * (1.0 - progress.coerceIn(0.0, 1.0))
        if (remainingChars <= 0.0) return 0
        val speed = charsPerMinute(book, progress, bookSeconds)
        return ceil(remainingChars / speed).toInt().coerceAtLeast(1)
    }

    fun clockText(totalSeconds: Long): String {
        val s = totalSeconds.coerceAtLeast(0L)
        val hours = s / 3600L
        val minutes = (s % 3600L) / 60L
        val secs = s % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, secs)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, secs)
        }
    }

    fun badgeIconRes(iconName: String): Int = when (iconName) {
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
}
