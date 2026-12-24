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

    DisposableEffect(bookKey, appContext) {
        if (bookKey.isBlank()) {
            return@DisposableEffect onDispose { }
        }
        val prefsLocal = StatsPrefs(appContext)
        ReadingSessionRuntime.submit(appContext) { repo ->
            if (ReadingSessionRuntime.activeBookKey != bookKey && repo.isActive) {
                repo.end()
            }
            ReadingSessionRuntime.activeBookKey = bookKey
            RecentBooks(SharedRecentPrefs(appContext)).markOpened(bookKey, System.currentTimeMillis())
            repo.maxPageSeconds = prefsLocal.loadMaxPageSeconds()
            repo.begin(bookKey)
        }

        val progressSp = appContext.getSharedPreferences("reader_progress", Context.MODE_PRIVATE)
        val progressPrefs = ReaderProgressPrefs(appContext)
        var lastCfi = progressPrefs.cfiOf(bookKey)
        var lastFrac = progressPrefs.fractionOf(bookKey)
        val progressListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == "cfi:$bookKey" || key == "frac:$bookKey") {
                val c = progressPrefs.cfiOf(bookKey)
                val f = progressPrefs.fractionOf(bookKey)
                if (c != lastCfi || f != lastFrac) {
                    val deltaFrac = f - lastFrac
                    lastCfi = c
                    lastFrac = f
                    val words = estimateWordsDelta(appContext, bookKey, deltaFrac)
                    ReadingSessionRuntime.submit(appContext) { repo -> repo.onPositionChanged(words) }
                }
            }
        }
        progressSp.registerOnSharedPreferenceChangeListener(progressListener)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.launch {
            while (isActive) {
                delay(TICK_MILLIS)
                ReadingSessionRuntime.submit(appContext) { repo -> repo.tick() }
            }
        }

        onDispose {
            progressSp.unregisterOnSharedPreferenceChangeListener(progressListener)
            scope.cancel()
            ReadingSessionRuntime.submit(appContext) { repo ->
                if (ReadingSessionRuntime.activeBookKey == bookKey) {
                    ReadingSessionRuntime.activeBookKey = null
                    repo.end()
                }
            }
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
private object ReadingSessionRuntime {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val commands = Channel<suspend (ReadingSessionRepository) -> Unit>(Channel.UNLIMITED)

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
