package com.koodoreader.reader.shell.home

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-level state holder for the Home "Reading Timer" card.
 *
 * Anchors running time with [SystemClock.elapsedRealtime] (monotonic, unaffected
 * by wall-clock edits) outside composition, so opening a book, switching tabs or
 * rotating the device does not lose the timer.
 *
 * Background protection: a lightweight [Application.ActivityLifecycleCallbacks]
 * tracker (no `lifecycle-process` dependency) pauses the timer whenever the app
 * truly goes to background (all activities stopped), and `HomeScreen` also hooks
 * its host lifecycle's `ON_STOP`/`ON_START`. Foregrounding never auto-resumes —
 * the timer stays visibly paused so locked/background time is never credited.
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

    private var baseElapsedMs: Long = 0L
    private var segmentStartElapsed: Long = 0L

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
            segmentStartElapsed = nowElapsed()
            _elapsedMs.value = baseElapsedMs
            _running.value = true
        }
    }

    /** Pauses and settles the current segment into the accumulated total. */
    fun pause() {
        synchronized(lock) { pauseLocked() }
    }

    /** Atomically pauses and returns the settled total milliseconds. */
    fun pauseAndGetElapsedMs(): Long {
        synchronized(lock) {
            pauseLocked()
            return baseElapsedMs
        }
    }

    /** Returns real-time elapsed milliseconds (settled immediately if running). */
    fun tickIfRunning(): Long {
        synchronized(lock) {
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
            wasRunningBeforeBg = false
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

    private fun pauseLocked() {
        if (!_running.value) return
        baseElapsedMs += (nowElapsed() - segmentStartElapsed).coerceAtLeast(0L)
        _elapsedMs.value = baseElapsedMs
        _running.value = false
    }

    private fun onAppBackgroundedLocked() {
        if (_running.value) {
            pauseLocked()
            wasRunningBeforeBg = true
        }
    }

    private fun onAppForegroundedLocked() {
        wasRunningBeforeBg = false
    }

    private fun nowElapsed(): Long = elapsedRealtimeOverride?.invoke() ?: SystemClock.elapsedRealtime()
}
