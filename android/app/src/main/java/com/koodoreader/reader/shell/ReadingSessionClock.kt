package com.koodoreader.reader.shell

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.koodoreader.feature.stats.ReadingSessionRepository
import com.koodoreader.feature.stats.platform.ReadingSessionWiring
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Credits reading time AND estimated reading words into [ReadingSessionWiring]
 * while this composition is on screen.
 *
 * Threading & ordering model: there is ONE process-wide [ReadingSessionRepository]
 * behind a strict FIFO command channel ([ReadingSessionRuntime]). `begin`,
 * `tick`, `onPositionChanged` (page turn) and `end`/`flush` are all executed one
 * by one on a single consumer coroutine — never concurrently on two instances.
 * Therefore closing book A right as book B opens can never close B's session
 * or race with a stats read, and every close flushes into Room (whose Flow
 * drives `ShellDataHub.sessions`, updating Home/Stats/Detail automatically).
 *
 * Anti-idle cap (`stats:maxPageSeconds`, 0 = unlimited) caps stay time on ONE
 * page. Page/CFI changes are observed from `reader_progress` SharedPreferences
 * (which every reader writes on position save) and call `onPositionChanged`:
 * turning a page resets the cap counter and credits an estimated words delta.
 */
@Composable
fun RememberReadingSession(bookKey: String) {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext }
    val prefs = remember(appContext) { StatsPrefs(appContext) }
    var maxPageSec by remember(prefs) { mutableLongStateOf(prefs.loadMaxPageSeconds()) }

    DisposableEffect(appContext, prefs) {
        val sp = appContext.getSharedPreferences(STATS_PREFS_FILE, Context.MODE_PRIVATE)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == KEY_MAX_PAGE_SECONDS) {
                maxPageSec = prefs.loadMaxPageSeconds()
            }
        }
        sp.registerOnSharedPreferenceChangeListener(listener)
        maxPageSec = prefs.loadMaxPageSeconds()
        onDispose { sp.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    LaunchedEffect(maxPageSec, appContext) {
        ReadingSessionRuntime.submit(appContext) { repo -> repo.maxPageSeconds = maxPageSec }
    }

    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(bookKey, appContext, lifecycleOwner) {
        if (bookKey.isBlank()) {
            return@DisposableEffect onDispose { }
        }
        val prefsLocal = StatsPrefs(appContext)
        val progressSp = appContext.getSharedPreferences("reader_progress", Context.MODE_PRIVATE)
        val progressPrefs = ReaderProgressPrefs(appContext)
        var lastCfi = progressPrefs.cfiOf(bookKey)
        var lastFrac = progressPrefs.fractionOf(bookKey)
        var sessionRunning = false
        var progressRegistered = false
        var tickScope: CoroutineScope? = null

        val progressListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == "cfi:$bookKey" || key == "frac:$bookKey") {
                val c = progressPrefs.cfiOf(bookKey)
                val f = progressPrefs.fractionOf(bookKey)
                if (c != lastCfi || f != lastFrac) {
                    val deltaFrac = f - lastFrac
                    lastCfi = c
                    lastFrac = f
                    val words = estimateWordsDelta(appContext, bookKey, deltaFrac)
                    ReadingSessionRuntime.submit(appContext) { repo ->
                        if (repo.activeBookKey == bookKey) repo.onPositionChanged(words)
                    }
                }
            }
        }

        fun startSession() {
            if (sessionRunning) return
            sessionRunning = true
            // Re-baseline progress so pages changed while backgrounded are not credited as a jump.
            lastCfi = progressPrefs.cfiOf(bookKey)
            lastFrac = progressPrefs.fractionOf(bookKey)
            progressSp.registerOnSharedPreferenceChangeListener(progressListener)
            progressRegistered = true

            // FIFO command channel: `begin` is enqueued before any tick from the new loop,
            // and runs AFTER any earlier `end`, so its `nowMillis()` anchor is resume time —
            // background time is never credited into the new session.
            ReadingSessionRuntime.submit(appContext) { repo ->
                if (repo.activeBookKey != bookKey && repo.isActive) {
                    repo.end()
                }
                ReadingSessionRuntime.activeBookKey = bookKey
                RecentBooks(SharedRecentPrefs(appContext)).markOpened(bookKey, System.currentTimeMillis())
                repo.maxPageSeconds = prefsLocal.loadMaxPageSeconds()
                repo.begin(bookKey)
            }

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            tickScope = scope
            scope.launch {
                while (isActive) {
                    delay(TICK_MILLIS)
                    ReadingSessionRuntime.submit(appContext) { repo ->
                        if (repo.activeBookKey == bookKey) repo.tick()
                    }
                }
            }
        }

        fun stopSession() {
            if (!sessionRunning) return
            sessionRunning = false
            tickScope?.cancel()
            tickScope = null
            if (progressRegistered) {
                progressSp.unregisterOnSharedPreferenceChangeListener(progressListener)
                progressRegistered = false
            }
            ReadingSessionRuntime.submit(appContext) { repo ->
                // Only end this book's session: never close a newer session already opened by another screen.
                if (repo.activeBookKey == bookKey) {
                    repo.end()
                }
                if (ReadingSessionRuntime.activeBookKey == bookKey) {
                    ReadingSessionRuntime.activeBookKey = null
                }
            }
        }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> startSession()
                Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_DESTROY -> stopSession()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        // Observer only sees future events; start immediately if host is already STARTED.
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            startSession()
        }

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            stopSession()
        }
    }
}

/**
 * Estimates words newly read from a forward progress delta.
 * Backward flips or same-page saves credit 0 words; a single step is capped at
 * 1% of the book (so jumping via TOC to the last page never credits 90% of a book's
 * words in one step) and 4,000 words. Pure arithmetic helper for JVM tests.
 */
internal fun estimateWordsDelta(totalCharsEstimate: Long, deltaFrac: Double): Long {
    if (deltaFrac <= 0.0 || totalCharsEstimate <= 0L) return 0L
    val capped = deltaFrac.coerceAtMost(0.01)
    return (capped * totalCharsEstimate).toLong().coerceIn(0L, 4_000L)
}

private fun estimateWordsDelta(appContext: Context, bookKey: String, deltaFrac: Double): Long {
    if (deltaFrac <= 0.0) return 0L
    val book = runCatching {
        (appContext as? Application)?.let { app ->
            ShellDataHub.get(app).books.value.firstOrNull { it.key == bookKey }
        }
    }.getOrNull()
    val measured = book?.totalChars?.takeIf { it > 0 }?.toLong()
    val estimate = measured ?: ((book?.size ?: 0L) * 0.3).toLong().coerceIn(150_000L, 1_500_000L)
    return estimateWordsDelta(estimate, deltaFrac)
}

/** Serializes every call onto one process-wide repository via a FIFO actor channel. */
internal object ReadingSessionRuntime {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val commands = Channel<suspend (ReadingSessionRepository) -> Unit>(Channel.UNLIMITED)

    /** Book key of the active foreground reader session (null when paused/stopped/none). */
    @Volatile
    var activeBookKey: String? = null

    @Volatile
    private var started = false

    private fun ensureStarted(context: Context) {
        if (started) return
        synchronized(this) {
            if (started) return
            val app = context.applicationContext
            val repo = ReadingSessionWiring.repositoryWithCap(app, StatsPrefs(app).loadMaxPageSeconds())
            started = true
            scope.launch {
                for (cmd in commands) {
                    runCatching { cmd(repo) }
                }
            }
        }
    }

    fun submit(context: Context, block: suspend (ReadingSessionRepository) -> Unit) {
        ensureStarted(context)
        commands.trySend(block)
    }
}

private const val STATS_PREFS_FILE = "reading_stats_prefs"
private const val KEY_MAX_PAGE_SECONDS = "stats:maxPageSeconds"
private const val TICK_MILLIS = 5_000L
