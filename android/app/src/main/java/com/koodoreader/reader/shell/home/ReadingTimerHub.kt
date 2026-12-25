package com.koodoreader.reader.shell.home

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import com.koodoreader.feature.stats.IsoDay
import com.koodoreader.reader.shell.ReadingSessionRuntime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.TimeZone

/** One day-attributed slice of a manual timer segment (`day` = `YYYY-MM-DD`). */
data class TimerDaySlice(
    val day: String,
    val startEpochMillis: Long,
    val endEpochMillis: Long,
) {
    val durationMillis: Long get() = (endEpochMillis - startEpochMillis).coerceAtLeast(0L)
}

/**
 * Splits epoch-millisecond timer segments `[start, end)` at local midnight boundaries
 * (DST-aware via [zoneOffsetMinutes]) so a timer crossing midnight can be persisted to
 * each actual calendar day instead of everything landing on "today".
 */
fun splitTimerSegmentsAcrossDays(
    segments: List<Pair<Long, Long>>,
    zoneOffsetMinutes: (Long) -> Int = { TimeZone.getDefault().getOffset(it) / 60_000 },
): List<TimerDaySlice> {
    val out = ArrayList<TimerDaySlice>()
    for ((start, end) in segments) {
        if (end <= start) continue
        var cursor = start
        while (cursor < end) {
            val offset = zoneOffsetMinutes(cursor)
            val day = IsoDay.ofMillis(cursor, offset)
            val nextDayStart = (day.epochDay + 1L) * 86_400_000L - offset * 60_000L
            val boundary = if (nextDayStart <= cursor) end else minOf(nextDayStart, end)
            out.add(TimerDaySlice(day.toString(), cursor, boundary))
            cursor = boundary
        }
    }
    return out
}

/**
 * Process-level state holder for the Home "Reading Timer" card.
 *
 * Anchors running time with [SystemClock.elapsedRealtime] (monotonic, unaffected
 * by wall-clock edits) outside composition, so opening a book, switching tabs or
 * rotating the device does not lose the timer. Epoch wall-clock intervals are tracked
 * alongside so saves can be split at local midnight and never overlap an auto session.
 *
 * Background protection: a lightweight [Application.ActivityLifecycleCallbacks]
 * tracker (no `lifecycle-process` dependency) pauses the timer whenever the app
 * truly goes to background (all activities stopped), and `HomeScreen` also hooks
 * its host lifecycle's `ON_STOP`/`ON_START`. Foregrounding never auto-resumes —
 * the timer stays visibly paused so locked/background time is never credited.
 *
 * Double-count protection: while an automatic reader session is running
 * (`ReadingSessionRuntime.activeBookKey != null`, or [autoSessionActiveProvider]),
 * a running manual timer auto-suspends and stays paused when the auto session ends —
 * the user explicitly resumes so the same wall interval is never recorded twice.
 */
object ReadingTimerHub {

    private val lock = Any()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs.asStateFlow()

    private val _bookKey = MutableStateFlow<String?>(null)
    val bookKey: StateFlow<String?> = _bookKey.asStateFlow()

    /** Test hook: when non-null, supplies monotonic millis instead of SystemClock. */
    internal var elapsedRealtimeOverride: (() -> Long)? = null

    /** Test hook for epoch wall-clock anchoring (defaults to System.currentTimeMillis). */
    @Volatile
    internal var wallClockMillis: () -> Long = { System.currentTimeMillis() }

    /**
     * Test / integration override for detecting an active automatic reading session.
     * When null, defaults to `ReadingSessionRuntime.activeBookKey != null`.
     */
    @Volatile
    var autoSessionActiveProvider: (() -> Boolean)? = null

    /**
     * True when this timer was running and had to suspend itself because an automatic
     * reader session was active (or user pressed start while one was active). It stays
     * true while paused for that reason and clears on [start], manual [pause], or [reset].
     */
    @Volatile
    var pausedForAutoSession: Boolean = false
        private set

    private var baseElapsedMs: Long = 0L
    private var segmentStartElapsed: Long = 0L
    private var segmentStartEpochMillis: Long = 0L

    /** Closed wall-clock segments `[startEpoch, endEpoch)` of the current accumulated run. */
    private val segments = ArrayList<Pair<Long, Long>>()

    /** Earliest wall-clock epoch instant of this accumulated timer run (null when empty). */
    val startedAtEpochMillis: Long?
        get() = synchronized(lock) {
            val firstSegment = segments.minOfOrNull { it.first }
            if (_running.value) {
                firstSegment?.let { minOf(it, segmentStartEpochMillis) } ?: segmentStartEpochMillis
            } else {
                firstSegment
            }
        }

    @Volatile
    var wasRunningBeforeBg: Boolean = false
        private set

    private var attachedApp: Application? = null
    private var startedActivityCount: Int = 0

    private val appLifecycleCallbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

        override fun onActivityStarted(activity: Activity) {
            synchronized(lock) {
                startedActivityCount++
                if (startedActivityCount == 1) onAppForegroundedLocked()
            }
        }

        override fun onActivityResumed(activity: Activity) = Unit

        override fun onActivityPaused(activity: Activity) = Unit

        override fun onActivityStopped(activity: Activity) {
            synchronized(lock) {
                startedActivityCount = (startedActivityCount - 1).coerceAtLeast(0)
                if (startedActivityCount == 0) onAppBackgroundedLocked()
            }
        }

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    /** Registers process foreground/background tracking once per application. */
    fun attach(context: Context) {
        val app = context.applicationContext as? Application ?: return
        synchronized(lock) {
            if (attachedApp === app) return
            attachedApp?.unregisterActivityLifecycleCallbacks(appLifecycleCallbacks)
            attachedApp = app
            startedActivityCount = 0
            app.registerActivityLifecycleCallbacks(appLifecycleCallbacks)
        }
    }

    /** Starts (or resumes) the timer. If already running, never resets the anchor. */
    fun start(bookKey: String? = null) {
        synchronized(lock) {
            if (_running.value) return
            if (bookKey != null) _bookKey.value = bookKey
            wasRunningBeforeBg = false
            if (isAutoSessionActiveLocked()) {
                // Never run concurrently with the reader's automatic session.
                pausedForAutoSession = true
                _elapsedMs.value = baseElapsedMs
                _running.value = false
                return
            }
            segmentStartElapsed = nowElapsed()
            segmentStartEpochMillis = nowWall()
            _elapsedMs.value = baseElapsedMs
            pausedForAutoSession = false
            _running.value = true
        }
    }

    /** Pauses and settles the current segment into the accumulated total. */
    fun pause() {
        synchronized(lock) {
            pauseLocked()
            pausedForAutoSession = false
        }
    }

    /** Atomically pauses and returns the settled total milliseconds. */
    fun pauseAndGetElapsedMs(): Long {
        synchronized(lock) {
            pauseLocked()
            pausedForAutoSession = false
            return baseElapsedMs
        }
    }

    /** Returns real-time elapsed milliseconds (settled immediately if running). */
    fun tickIfRunning(): Long {
        synchronized(lock) {
            syncAutoSessionLocked()
            if (!_running.value) return _elapsedMs.value
            val total = baseElapsedMs + (nowElapsed() - segmentStartElapsed).coerceAtLeast(0L)
            _elapsedMs.value = total
            return total
        }
    }

    /** Clears accumulated time and stops the timer (keeps selected book). */
    fun reset() {
        synchronized(lock) {
            baseElapsedMs = 0L
            segmentStartElapsed = 0L
            segmentStartEpochMillis = 0L
            segments.clear()
            wasRunningBeforeBg = false
            pausedForAutoSession = false
            _elapsedMs.value = 0L
            _running.value = false
        }
    }

    fun selectBook(key: String?) {
        synchronized(lock) { _bookKey.value = key }
    }

    /** App went to background / screen off: settle running segment and pause. */
    fun onAppBackgrounded() {
        synchronized(lock) { onAppBackgroundedLocked() }
    }

    /** App returned to foreground: clear background marker without auto-resuming. */
    fun onAppForegrounded() {
        synchronized(lock) { onAppForegroundedLocked() }
    }

    /**
     * Non-destructive snapshot of this run's real wall-clock segments (`startEpoch` to
     * `endEpoch`, non-overlapping, paused/background/auto-suspended gaps excluded).
     * Includes the currently running segment up to now without mutating timer state.
     */
    fun snapshotSegmentsForSave(): List<Pair<Long, Long>> = synchronized(lock) {
        val out = ArrayList<Pair<Long, Long>>(segments.size + 1)
        out.addAll(segments)
        if (_running.value) {
            val end = maxOf(segmentStartEpochMillis, nowWall())
            if (end > segmentStartEpochMillis) out.add(segmentStartEpochMillis to end)
        }
        out
    }

    /**
     * Save-time anti-double-count entry point: pauses the timer, settles the open segment,
     * and returns the exact non-overlapping wall intervals accumulated by this timer.
     *
     * This is intentionally non-destructive to the accumulated total so a failed write can
     * be retried: the caller MUST call [reset] only after persistence succeeds, and must NOT
     * also write an overlapping interval derived from [pauseAndGetElapsedMs] into another
     * bucket (e.g. both `manual_stats` and `reading_sessions`). Use
     * [splitTimerSegmentsAcrossDays] for midnight-correct day attribution.
     */
    fun consumeSegmentsForSave(): List<Pair<Long, Long>> = synchronized(lock) {
        pauseLocked()
        snapshotSegmentsForSave()
    }

    private fun pauseLocked() {
        if (!_running.value) return
        val nowMono = nowElapsed()
        val nowEpoch = nowWall()
        baseElapsedMs += (nowMono - segmentStartElapsed).coerceAtLeast(0L)
        val endEpoch = maxOf(segmentStartEpochMillis, nowEpoch)
        if (endEpoch > segmentStartEpochMillis) {
            segments.add(segmentStartEpochMillis to endEpoch)
        }
        segmentStartEpochMillis = endEpoch
        _elapsedMs.value = baseElapsedMs
        _running.value = false
    }

    private fun syncAutoSessionLocked() {
        if (!isAutoSessionActiveLocked()) return
        if (_running.value) {
            pauseLocked()
            pausedForAutoSession = true
        }
    }

    private fun isAutoSessionActiveLocked(): Boolean {
        val provider = autoSessionActiveProvider
        return provider?.invoke() ?: (ReadingSessionRuntime.activeBookKey != null)
    }

    private fun onAppBackgroundedLocked() {
        if (_running.value) {
            pauseLocked()
            wasRunningBeforeBg = true
        }
    }

    private fun onAppForegroundedLocked() {
        wasRunningBeforeBg = false
        syncAutoSessionLocked()
    }

    private fun nowElapsed(): Long = elapsedRealtimeOverride?.invoke() ?: SystemClock.elapsedRealtime()

    private fun nowWall(): Long = wallClockMillis()
}
