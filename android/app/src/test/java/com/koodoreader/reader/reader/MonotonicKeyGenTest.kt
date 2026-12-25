package com.koodoreader.reader.reader

import com.koodoreader.reader.shell.ui.noteTimestampOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Locks the annotation-key contract found on device 2026-12-25:
 * - `getAndUpdate` on an AtomicLong(0) returned "0" for the first note of a process;
 * - multiplying by 1000 (micros) produced 16-digit keys that `noteTimestampOrNull`
 *   (>1e12 ⇒ epoch millis) read as dates in year ~56900, silently excluding those
 *   notes from every stats period.
 */
class MonotonicKeyGenTest {

    private val keyFloor = 1_000_000_000_000L // noteTimestampOrNull's epoch-millis threshold

    @Test
    fun `keys are strictly increasing millisecond timestamps never zero`() {
        val keys = (1..500).map { MonotonicKeyGen.next().toLong() }
        assertTrue(keys.none { it == 0L }, "key must never be 0")
        assertTrue(keys.all { it > keyFloor }, "keys must be epoch millis > 1e12: ${keys.take(3)}")
        assertEquals(keys.sorted(), keys, "keys must be monotonically non-decreasing")
        assertEquals(keys.size, keys.distinct().size, "keys must be unique within a burst")
        assertTrue(keys.zipWithNext().all { (a, b) -> b > a }, "keys must be strictly increasing")
    }

    @Test
    fun `generated keys resolve to todays date via noteTimestampOrNull`() {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val dayStart = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(today)!!.time
        repeat(50) {
            val key = MonotonicKeyGen.next()
            val resolved = noteTimestampOrNull(date = today, key = key)
            assertTrue(resolved != null, "noteTimestampOrNull must resolve key=$key")
            // Either the key itself (epoch millis, within today) or the date fallback;
            // never a micros-misread timestamp (which lands thousands of years away).
            assertTrue(
                resolved!! in dayStart until (dayStart + 24L * 3600 * 1000),
                "resolved timestamp must fall on $today, got $resolved for key=$key",
            )
        }
    }
}
