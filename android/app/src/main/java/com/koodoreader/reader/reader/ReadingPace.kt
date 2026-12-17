package com.koodoreader.reader.reader

/**
 * Reading pace for P0-5 remaining-time estimates.
 *
 * ## WPM
 *
 * Default is 400 chars/minute (spec). [WpmSource] is the extension point the
 * P1-8 card plugs in: a history-backed source (ReadingRecord.durationMs /
 * chars) returns the user's own pace. [correctFromHistory] is the reference
 * implementation for that source, and is pure — unit-testable with fake
 * records, no database.
 *
 * ## Remaining time
 *
 * `remaining chars ÷ WPM`, rounded up to the next whole minute. A book read
 * at 400 cpm is ~25,000 chars/hour — the honest number for CJK text where
 * "a word" is a character.
 */
object ReadingPace {

    const val DEFAULT_WPM = 400

    /** Below this the estimate becomes useless (a 5-minute page takes 40+ min). */
    const val MIN_WPM = 100

    /** Above this the estimate understates reality (no one sustains 2,000 cpm on a phone). */
    const val MAX_WPM = 2000

    /**
     * A single reading observation: [charsRead] in [durationMs] milliseconds.
     * Mirrors the shape P1-8's ReadingRecord will expose.
     */
    data class ReadingSample(
        val charsRead: Int,
        val durationMs: Long,
    )

    /** Extension point: the WPM used for remaining-time estimates. */
    fun interface WpmSource {
        fun wpm(): Int
    }

    /** The default source until P1-8 history lands. */
    val DEFAULT_SOURCE = WpmSource { DEFAULT_WPM }

    /**
     * Dynamically correct the WPM from recent reading samples.
     *
     * Each valid sample contributes chars ÷ minutes, averaged; the result is
     * clamped to [MIN_WPM]..[MAX_WPM]. Samples that cannot yield a rate
     * (zero chars or time) are dropped. No usable sample → [fallback].
     */
    fun correctFromHistory(
        samples: List<ReadingSample>,
        fallback: Int = DEFAULT_WPM,
    ): Int {
        val rates = samples.mapNotNull { s ->
            if (s.charsRead <= 0 || s.durationMs <= 0) {
                null
            } else {
                s.charsRead.toDouble() / (s.durationMs / 60000.0)
            }
        }
        if (rates.isEmpty()) return fallback
        val average = rates.fold(0.0) { a, b -> a + b } / rates.size
        return average.toInt().coerceIn(MIN_WPM, MAX_WPM)
    }

    /**
     * Whole minutes to finish [charsRemaining] at [wpm], rounded up.
     * Mirrors [ReaderProgressModel.remainingMinutes] (the existing chrome
     * helper); kept here so HeaderChrome has one home for pacing math.
     */
    fun remainingMinutes(charsRemaining: Int, wpm: Int): Int? =
        if (charsRemaining <= 0 || wpm <= 0) {
            null
        } else {
            (charsRemaining + wpm - 1) / wpm
        }

    /**
     * Human label for [minutes]: "37 min" / "1 h 05 min".
     * Compact on purpose — the bar is 13 sp, space is scarce.
     */
    fun formatMinutes(minutes: Int): String {
        require(minutes >= 0)
        if (minutes < 60) return "$minutes min"
        val h = minutes / 60
        val m = minutes % 60
        return if (m == 0) "$h h" else "$h h ${m.toString().padStart(2, '0')} min"
    }

    /**
     * Characters still to read in the current chapter.
     *
     * The engine knows pages, not characters: a chapter's chars are spread over
     * [chapterPages] pages and [page] of them are already read, so the remainder
     * is the unread fraction of the chapter's chars. Rounded UP so a chapter
     * with one page left never reports "0 min" while there is still text.
     *
     * Returns null when any input is unusable (no chapter length, a page
     * outside the chapter) — the caller then omits the variable rather than
     * showing a made-up number.
     */
    fun charsRemainingInChapter(
        chapterChars: Int,
        pageWithinChapter: Int,
        chapterPages: Int,
    ): Int? {
        if (chapterChars <= 0 || chapterPages <= 0) return null
        if (pageWithinChapter < 0 || pageWithinChapter >= chapterPages) return null
        val read = chapterChars.toLong() * pageWithinChapter / chapterPages
        return (chapterChars - read).toInt().coerceAtLeast(0)
    }

    /**
     * Characters still to read in the whole book.
     *
     * Same proportional model over [totalPages] pages, but the fraction is
     * computed from the current page so it keeps shrinking as the reader
     * advances (spec item 5). Null when the book's totals are unknown.
     */
    fun charsRemainingInBook(
        totalChars: Int,
        currentPage: Int,
        totalPages: Int,
    ): Int? {
        if (totalChars <= 0 || totalPages <= 0) return null
        if (currentPage < 0 || currentPage >= totalPages) return null
        val read = totalChars.toLong() * currentPage / totalPages
        return (totalChars - read).toInt().coerceAtLeast(0)
    }
}
