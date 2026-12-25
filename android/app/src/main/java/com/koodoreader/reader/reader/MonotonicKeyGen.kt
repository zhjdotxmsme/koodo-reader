package com.koodoreader.reader.reader

import java.util.concurrent.atomic.AtomicLong

/**
 * Process-wide monotonic millisecond-epoch key generator for annotation rows.
 *
 * Contract (all three are load-bearing):
 * 1. Never returns "0" on first use — must use [AtomicLong.updateAndGet] (returns the NEW value),
 *    not `getAndUpdate` (returns the previous value, i.e. 0 on the first call).
 * 2. Values are epoch MILLISECONDS (~1.79e12, i.e. > 1_000_000_000_000), NEVER micros.
 *    `noteTimestampOrNull` (ReedenUi.kt) treats any numeric key > 1e12 as an epoch-millis
 *    timestamp and derives the note's date/year from it — a micros key (1.79e15) parses as
 *    year ~56900 and silently drops the note out of every statistics period.
 * 3. Strictly increasing across callers sharing this object, so two inserts in the same
 *    millisecond never REPLACE each other on the Room primary key, and cross-surface
 *    inserts (Epub reader vs. annotations sheet) cannot collide either.
 */
object MonotonicKeyGen {
    private val seq = AtomicLong(0L)

    fun next(): String =
        seq.updateAndGet { prev -> maxOf(prev + 1L, System.currentTimeMillis()) }.toString()
}
