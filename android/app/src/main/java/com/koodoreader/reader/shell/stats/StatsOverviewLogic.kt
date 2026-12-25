package com.koodoreader.reader.shell.stats

import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.core.data.entity.WordEntity
import com.koodoreader.feature.stats.IsoDay
import com.koodoreader.feature.stats.ManualStatEntry
import com.koodoreader.feature.stats.ReadingSession
import com.koodoreader.feature.stats.StatsPeriod
import com.koodoreader.feature.stats.StatsPeriods
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

/**
 * Pure overview logic for the Reeden-style stats screen:
 * - period-over-period deltas (环比);
 * - period navigation titles (日/周/月/年/总, Chinese vs English);
 * - manual-entry form validation & number/unit splitting;
 * - period metric aggregates shared by current and previous periods.
 *
 * No Android or Compose imports so plain JVM unit tests cover everything here.
 */

enum class DeltaTrend { INCREASE, DECREASE, FLAT }

object StatsDeltaLogic {

    fun trend(current: Long, previous: Long): DeltaTrend = when {
        current > previous -> DeltaTrend.INCREASE
        current < previous -> DeltaTrend.DECREASE
        else -> DeltaTrend.FLAT
    }

    fun computeDelta(current: Long, previous: Long): Long = current - previous

    fun isFlat(current: Long, previous: Long): Boolean = current == previous

    /**
     * Reeden-style delta line: `↑ ...` / `↓ ...` for non-zero differences and
     * [flatLabel] (`— 持平`) when equal. Magnitudes are passed as positive values
     * to [magnitudeFormat]; both arrows are styled purple by the caller and the
     * flat label gray.
     */
    fun formatDelta(
        current: Long,
        previous: Long,
        magnitudeFormat: (Long) -> String = { formatGroupedNumber(it) },
        flatLabel: String = "— 持平",
    ): String {
        val diff = current - previous
        return when {
            diff > 0L -> "↑ " + magnitudeFormat(safeAbs(diff))
            diff < 0L -> "↓ " + magnitudeFormat(safeAbs(diff))
            else -> flatLabel
        }
    }

    fun formatGroupedNumber(value: Long): String = String.format(Locale.US, "%,d", value)

    private fun safeAbs(value: Long): Long =
        if (value == Long.MIN_VALUE) Long.MAX_VALUE else abs(value)
}

// ── Locale & navigation title formatting ────────────────────────────────────

fun isChineseLanguage(languageTag: String?): Boolean =
    languageTag?.trim()?.lowercase(Locale.ROOT)?.startsWith("zh") == true

/**
 * Date navigation title between the `<` and `>` arrows.
 * Chinese: `M月d日` / `M月d日 – M月d日` / `yyyy年M月` / `yyyy年`.
 * Non-Chinese keeps the pre-existing formats passed by the caller.
 */
fun formatPeriodNavTitle(
    period: StatsPeriod,
    start: IsoDay,
    end: IsoDay,
    isChinese: Boolean,
    nonChineseMonthLabel: String,
    nonChineseYearLabel: String,
    allTimeLabel: String,
): String {
    if (!isChinese) {
        return when (period) {
            StatsPeriod.DAY -> start.toString()
            StatsPeriod.WEEK -> "${start.month}/${start.day} - ${end.month}/${end.day}"
            StatsPeriod.MONTH -> nonChineseMonthLabel
            StatsPeriod.YEAR -> nonChineseYearLabel
            StatsPeriod.ALL -> allTimeLabel
        }
    }
    return when (period) {
        StatsPeriod.DAY -> "${start.month}月${start.day}日"
        StatsPeriod.WEEK -> "${start.month}月${start.day}日 – ${end.month}月${end.day}日"
        StatsPeriod.MONTH -> "${start.year}年${start.month}月"
        StatsPeriod.YEAR -> "${start.year}年"
        StatsPeriod.ALL -> allTimeLabel
    }
}

// ── Manual entry form validation ────────────────────────────────────────────

/** Strict `YYYY-MM-DD` that is also a real calendar day (rejects 2026-02-31 etc.). */
fun parseStrictIsoDay(raw: String): IsoDay? {
    val s = raw.trim()
    if (!Regex("""^\d{4}-\d{2}-\d{2}$""").matches(s)) return null
    val parsed = runCatching { IsoDay.parse(s) }.getOrNull() ?: return null
    if (parsed.year < 1) return null
    if (IsoDay.ofEpochDay(parsed.epochDay) != parsed) return null
    return parsed
}

/** Local civil day of [millis] in a fixed zone offset (minutes), DST-free for tests. */
fun localIsoDayOfMillis(millis: Long, zoneOffsetMinutes: Int): IsoDay =
    IsoDay.ofMillis(millis, zoneOffsetMinutes)

/** Local civil day of [millis] in the device default time zone (DST-correct). */
fun localIsoDayOfMillisDefaultZone(millis: Long): IsoDay =
    IsoDay.ofMillis(millis, TimeZone.getDefault().getOffset(millis) / 60_000)

/**
 * Parses a minutes input (integer or decimal, blank = 0) into whole seconds.
 * Returns `null` when non-numeric, negative, non-finite or above
 * [ManualStatEntry.MAX_SECONDS] (1440 minutes).
 */
fun parseMinutesToSeconds(raw: String): Long? {
    val s = raw.trim()
    if (s.isEmpty()) return 0L
    if (!Regex("""^(?:\d+(?:\.\d*)?|\.\d+)$""").matches(s)) return null
    val minutes = s.toDoubleOrNull() ?: return null
    if (!minutes.isFinite() || minutes < 0.0) return null
    val seconds = Math.round(minutes * 60.0)
    return if (seconds in 0L..ManualStatEntry.MAX_SECONDS) seconds else null
}

/**
 * Parses a non-negative integer word count (blank = 0) capped at
 * [ManualStatEntry.MAX_WORDS]. Returns `null` on invalid input.
 */
fun parseWordsInput(raw: String): Long? {
    val s = raw.trim()
    if (s.isEmpty()) return 0L
    if (!Regex("""^\d+$""").matches(s)) return null
    val words = s.toLongOrNull() ?: return null
    return if (words in 0L..ManualStatEntry.MAX_WORDS) words else null
}

/**
 * Splits a display value into `(text, isUnit)` runs so digits render large and
 * unit characters (`分钟`, `本`, `字/分钟`, `hr`…) render at a smaller size:
 * `"2 小时 5 分钟"` -> `["2", " 小时 ", "5", " 分钟"]` with unit flags F, T, F, T.
 */
fun splitNumberAndUnitSpans(text: String): List<Pair<String, Boolean>> {
    if (text.isEmpty()) return emptyList()
    val out = ArrayList<Pair<String, Boolean>>()
    val current = StringBuilder()
    var currentIsUnit: Boolean? = null
    for (c in text) {
        val isUnit = !(c.isDigit() || c == '.' || c == ',' || c == ':' || c == '%')
        if (currentIsUnit == null || isUnit == currentIsUnit) {
            current.append(c)
            currentIsUnit = isUnit
        } else {
            out.add(current.toString() to (currentIsUnit == true))
            current.setLength(0)
            current.append(c)
            currentIsUnit = isUnit
        }
    }
    if (current.isNotEmpty()) out.add(current.toString() to (currentIsUnit == true))
    return out
}

// ── Period metric aggregates (current & previous use identical rules) ───────

/**
 * Canonical "effective reading sessions" filter shared by the stats overview,
 * period slice, annual report, goal records, badge input and Home aggregates.
 *
 * A session shorter than [minSessionSeconds] is excluded as a whole (both its
 * seconds and its words), so no surface counts a short session's words while
 * dropping its duration. Manual entries are NOT filtered by minimum duration
 * (words-only backfills have `seconds == 0`).
 */
internal fun effectiveSessionsForStats(
    sessions: List<ReadingSession> = emptyList(),
    minSessionSeconds: Long = 0L,
): List<ReadingSession> =
    if (minSessionSeconds <= 0L) sessions else sessions.filter { it.seconds >= minSessionSeconds }

/** Active reading days = local days with merged seconds > 0 OR merged words > 0. */
internal fun statsActiveDayCount(
    secondsByDay: Map<Long, Long> = emptyMap(),
    wordsByDay: Map<Long, Long> = emptyMap(),
): Int =
    (secondsByDay.keys + wordsByDay.keys).count { day ->
        (secondsByDay[day] ?: 0L) > 0L || (wordsByDay[day] ?: 0L) > 0L
    }

data class OverviewPeriodTotals(
    val totalSeconds: Long,
    val totalWords: Long,
    val activeDays: Int,
    val avgSeconds: Long,
    val maxDaySeconds: Long,
    val booksTouched: Int,
    val booksFinished: Int,
    val notesAdded: Int,
    val wordsPerMinute: Long,
    val avgDenominator: Long,
    val calendarDays: Long,
)

private fun manualEntryEpochDay(entry: ManualStatEntry): Long? =
    runCatching { IsoDay.parse(entry.day).epochDay }.getOrNull()

/**
 * Computes all period-scoped overview metrics over `[startEpoch, endEpoch]`
 * (or all history up to today when [isAllTime] is true).
 *
 * Rules:
 * - hidden books (trashed/private) and sessions below [minSessionSeconds] are excluded;
 * - a day counts as an active reading day when merged seconds OR words > 0, so
 *   words-only manual backfills count as reading days;
 * - reading speed is `words / word-recording minutes` rounded to whole words/minute
 *   (durations from entries with `words == 0` do not dilute speed; `0` when unavailable);
 * - [noteEpochDays] are pre-filtered epoch days of notes (non-hidden thoughts).
 */
fun computeOverviewPeriodTotals(
    startEpoch: Long,
    endEpoch: Long,
    isAllTime: Boolean,
    todayEpochDay: Long,
    sessions: List<ReadingSession>,
    manualEntries: List<ManualStatEntry>,
    hiddenBookKeys: Set<String>,
    minSessionSeconds: Int = 0,
    averageByReadingDays: Boolean = false,
    finishedAtByKey: Map<String, Long>,
    activeBookKeys: Collection<String>,
    noteEpochDays: List<Long>,
): OverviewPeriodTotals {
    fun inPeriod(epochDay: Long): Boolean = isAllTime || epochDay in startEpoch..endEpoch

    val secByDay = HashMap<Long, Long>()
    val wordByDay = HashMap<Long, Long>()
    val touched = HashSet<String>()
    var timedWordsSeconds = 0L

    // Same effective-session rule as computeStatsPeriodSlice: short sessions are
    // excluded as a whole (seconds AND words together), never split apart.
    val countedSessions = effectiveSessionsForStats(
        sessions.filter { it.bookKey !in hiddenBookKeys },
        minSessionSeconds.toLong(),
    )
    for (s in countedSessions) {
        val ep = s.day.epochDay
        if (!inPeriod(ep)) continue
        val sec = s.seconds.coerceAtLeast(0L)
        val w = s.words.coerceAtLeast(0L)
        secByDay[ep] = (secByDay[ep] ?: 0L) + sec
        wordByDay[ep] = (wordByDay[ep] ?: 0L) + w
        if (w > 0L && sec > 0L) timedWordsSeconds += sec
        if (s.bookKey.isNotBlank() && (sec > 0L || w > 0L)) touched.add(s.bookKey)
    }
    for (e in manualEntries) {
        if (e.bookKey != null && e.bookKey in hiddenBookKeys) continue
        val ep = manualEntryEpochDay(e) ?: continue
        if (!inPeriod(ep)) continue
        val sec = e.seconds.coerceAtLeast(0L)
        val w = e.words.coerceAtLeast(0L)
        secByDay[ep] = (secByDay[ep] ?: 0L) + sec
        wordByDay[ep] = (wordByDay[ep] ?: 0L) + w
        if (w > 0L && sec > 0L) timedWordsSeconds += sec
        val bk = e.bookKey
        if (!bk.isNullOrBlank() && (sec > 0L || w > 0L)) touched.add(bk)
    }

    val totalSeconds = secByDay.values.sum()
    val totalWords = wordByDay.values.sum()
    val activeDays = statsActiveDayCount(secByDay, wordByDay)
    val effectiveEnd = minOf(endEpoch, todayEpochDay)
    val calendarDays = (effectiveEnd - startEpoch + 1L).coerceAtLeast(1L)
    val avgDenominator = if (averageByReadingDays) activeDays.coerceAtLeast(1).toLong() else calendarDays
    val avgSeconds = Math.round(totalSeconds.toDouble() / avgDenominator.toDouble())
    val maxDaySeconds = secByDay.values.maxOrNull()?.coerceAtLeast(0L) ?: 0L

    val booksFinished = if (isAllTime) {
        activeBookKeys.distinct().count { key ->
            val ts = finishedAtByKey[key]
            ts != null && ts > 0L
        }
    } else {
        StatsRangeLogic.countFinishedInEpochDays(
            finishedAtByKey = finishedAtByKey,
            bookKeys = activeBookKeys,
            startEpochDayInclusive = startEpoch,
            endEpochDayInclusive = endEpoch,
        )
    }

    val notesAdded = noteEpochDays.count { inPeriod(it) }
    // Speed denominator only includes time from entries that actually recorded
    // words; words=0 timer-only sessions must not dilute reading speed. Total
    // reading duration (totalSeconds) still keeps all counted durations.
    val wordsPerMinute = if (totalWords <= 0L || timedWordsSeconds <= 0L) {
        0L
    } else {
        Math.round(totalWords.toDouble() * 60.0 / timedWordsSeconds.toDouble())
    }

    return OverviewPeriodTotals(
        totalSeconds = totalSeconds,
        totalWords = totalWords,
        activeDays = activeDays,
        avgSeconds = avgSeconds,
        maxDaySeconds = maxDaySeconds,
        booksTouched = touched.size,
        booksFinished = booksFinished,
        notesAdded = notesAdded,
        wordsPerMinute = wordsPerMinute,
        avgDenominator = avgDenominator,
        calendarDays = calendarDays,
    )
}

/**
 * Count of books currently being read (在读图书), matching `BookOrgLogic.effectiveStatus`:
 * explicit status override wins (`READING` counts, other explicit statuses do not);
 * without an override, progress fraction `> 0.01` and `< 0.99` counts as reading.
 */
fun computeBooksReadingCount(
    activeBooks: List<BookEntity>,
    progressFractions: Map<String, Double>,
    statusOverrides: Map<String, String>,
): Int {
    val validStatuses = setOf("UNREAD", "READING", "PAUSED", "FINISHED", "ABANDONED", "WANT_TO_READ")
    return activeBooks.count { b ->
        val override = statusOverrides[b.key]?.trim()
        if (override != null && override in validStatuses) {
            override == "READING"
        } else {
            val f = progressFractions[b.key] ?: 0.0
            f > 0.01 && f < 0.99
        }
    }
}

/** Previous adjacent equal-length period range; null for `ALL` (no delta shown). */
fun previousAdjacentRange(
    period: StatsPeriod,
    today: IsoDay,
    offset: Int,
    earliest: IsoDay,
): Pair<IsoDay, IsoDay>? {
    if (period == StatsPeriod.ALL) return null
    val r = StatsPeriods.range(period, today, offset - 1, earliest)
    return Pair(r.start, r.end)
}

// ── Shared privacy & honesty helpers (pure JVM) ─────────────────────────────

/**
 * Saved words counted toward badges/cards: words bound to a hidden (private or
 * trashed) book are excluded; dictionary words with `bookKey == null` remain.
 */
fun countVisibleSavedWords(
    words: List<WordEntity> = emptyList(),
    hiddenBookKeys: Set<String> = emptySet(),
): Int =
    words.count { it.bookKey == null || it.bookKey !in hiddenBookKeys }

/**
 * Books selectable in the manual backfill sheet. Private books require BOTH the
 * shelf intent switch [showPrivate] and an unlocked session [gateUnlocked].
 * Trashed books are never selectable.
 */
fun filterManualSheetVisibleBooks(
    books: List<BookEntity> = emptyList(),
    trashedKeys: Set<String> = emptySet(),
    showPrivate: Boolean = false,
    gateUnlocked: Boolean = false,
): List<BookEntity> {
    val canShowPrivate = showPrivate && gateUnlocked
    return books
        .filter { it.key !in trashedKeys && (!it.isPrivate || canShowPrivate) }
        .sortedBy { it.name.orEmpty() }
}

/**
 * Recent manual entries shown in the backfill sheet. Entries tied to books that
 * are not currently visible (private while locked/switched off, trashed, or
 * deleted) are omitted so neither their title nor their note leaks.
 */
fun filterManualSheetRecentEntries(
    entries: List<ManualStatEntry> = emptyList(),
    visibleBookKeys: Set<String> = emptySet(),
): List<ManualStatEntry> =
    entries.filter { it.bookKey == null || it.bookKey in visibleBookKeys }

/** Cover "Nth year as a reader" relative to the [selectedYear] being viewed. */
fun annualReaderYearCount(selectedYear: Int = 0, sinceYear: Int = 0): Int =
    (selectedYear - sinceYear + 1).coerceAtLeast(1)

/**
 * Timeline word count + whether it is estimated from book character count ×
 * progress because no measured words have been recorded yet.
 */
fun timelineWordsWithEstimate(
    recordedWords: Long = 0L,
    totalChars: Int? = null,
    fraction: Double = 0.0,
): Pair<Long, Boolean> {
    if (recordedWords > 0L) return recordedWords to false
    val chars = totalChars ?: 0
    val est = if (chars > 0) (chars * fraction.coerceIn(0.0, 1.0)).toLong() else 0L
    return est to (est > 0L)
}

/** Formats a timeline word value with a cross-language `~` prefix when estimated. */
fun formatTimelineWordsValue(words: Long = 0L, estimated: Boolean = false, compactText: String = ""): String =
    (if (estimated && words > 0L) "~" else "") + compactText
