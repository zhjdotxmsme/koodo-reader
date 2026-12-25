package com.koodoreader.reader.shell

import android.app.Application
import android.content.Context
import com.koodoreader.core.data.KoodoDatabaseProvider
import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.core.data.entity.WordEntity
import com.koodoreader.feature.stats.IsoDay
import com.koodoreader.feature.stats.ManualStatEntry
import com.koodoreader.feature.stats.ReadingSession
import com.koodoreader.feature.stats.platform.StatsDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Process-wide reactive data hub shared by Home / Notes / Stats / Mine screens.
 *
 * Room streams (books, notes+bookmarks, words, reading_sessions, manual_stats) stay
 * live via Room InvalidationTracker Flows, so rows written asynchronously when a
 * reader closes show up automatically — no manual pull race. Progress fractions and
 * recent-open timestamps are reloaded via the conflated [refresh] channel and live
 * `reader_progress` preference listener (filtered to `frac:` keys).
 */
class ShellDataHub private constructor(private val app: Application) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val db = KoodoDatabaseProvider.get(app)
    private val statsDb = StatsDatabase.get(app)
    private val progressPrefs = ReaderProgressPrefs(app)
    private val progressSp = app.getSharedPreferences("reader_progress", Context.MODE_PRIVATE)

    val books: StateFlow<List<BookEntity>> = db.bookDao().observeAll()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    val annotations: StateFlow<List<NoteListItem>> = combine(
        db.noteDao().observeAll(),
        db.bookmarkDao().observeAll(),
    ) { notes, bookmarks -> noteRowsToItems(notes, bookmarks) }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    val words: StateFlow<List<WordEntity>> = db.wordDao().observeAll()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    val sessions: StateFlow<List<ReadingSession>> = statsDb.readingSessionDao().observeAll()
        .map { rows -> rows.mapNotNull { r -> runCatching { r.toSession() }.getOrNull() } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    val manualEntries: StateFlow<List<ManualStatEntry>> = statsDb.manualStatsDao().observeAllFlow()
        .map { rows -> rows.map { ManualStatEntry(it.key, it.day, it.seconds, it.words, it.bookKey, it.note) } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val _progressFractions = MutableStateFlow(progressPrefs.allFractions())
    val progressFractions: StateFlow<Map<String, Double>> = _progressFractions

    private val _recentMillis = MutableStateFlow(RecentBooks(SharedRecentPrefs(app)).recentMillis())
    val recentMillis: StateFlow<Map<String, Long>> = _recentMillis

    private val recentSp = app.getSharedPreferences("recent_books", Context.MODE_PRIVATE)
    private val orgStore = com.koodoreader.reader.shell.org.BookOrgStore.get(app)

    private val _finishedAt = MutableStateFlow(computeFinishedAt())
    /** bookKey → 完成时间（epoch millis）：合并进度首次 ≥99% 与手动标记「读完」。 */
    val finishedAt: StateFlow<Map<String, Long>> = _finishedAt

    private fun computeFinishedAt(): Map<String, Long> {
        val out = progressPrefs.allFinishedAt().toMutableMap()
        val overrides = orgStore.snapshot.value.statusOverrides
        for ((k, statusKey) in overrides) {
            if (statusKey == com.koodoreader.reader.shell.org.ShelfBookStatus.FINISHED.key && !out.containsKey(k)) {
                // 持久化一次 fallback 时间，避免后续 snapshot/refresh 每次漂移到最新 now；
                // updatedAtOf 有值时沿用 updatedAtOf(k)。markFinishedNow 仅在缺失时写入。
                val ts = progressPrefs.updatedAtOf(k) ?: System.currentTimeMillis()
                progressPrefs.markFinishedNow(k, ts)
                out[k] = progressPrefs.allFinishedAt()[k] ?: ts
            }
        }
        return out
    }

    private val refreshMutex = Mutex()
    private val refreshChannel = Channel<Unit>(Channel.CONFLATED)

    private val progressPrefsListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
        when {
            key == null -> {
                _progressFractions.value = progressPrefs.allFractions()
                _finishedAt.value = computeFinishedAt()
            }
            key.startsWith("frac:") -> {
                val bookKey = key.removePrefix("frac:")
                val frac = sp.getString(key, null)?.toDoubleOrNull()
                val next = LinkedHashMap(_progressFractions.value)
                if (frac != null) next[bookKey] = frac.coerceIn(0.0, 1.0) else next.remove(bookKey)
                _progressFractions.value = next
            }
            key.startsWith("done:") -> _finishedAt.value = computeFinishedAt()
            else -> Unit // ignore cfi:/ts: writes — avoids 3x full map copies per page turn
        }
    }

    private val recentPrefsListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        _recentMillis.value = RecentBooks(SharedRecentPrefs(app)).recentMillis()
    }

    init {
        progressPrefs.migrateFinishedAt()
        progressSp.registerOnSharedPreferenceChangeListener(progressPrefsListener)
        recentSp.registerOnSharedPreferenceChangeListener(recentPrefsListener)
        scope.launch {
            orgStore.snapshot.collect { _finishedAt.value = computeFinishedAt() }
        }
        scope.launch {
            for (ignored in refreshChannel) {
                refreshNow()
            }
        }
        refresh()
    }

    /** Non-blocking coalesced refresh (conflated channel merges rapid triggers). */
    fun refresh() {
        refreshChannel.trySend(Unit)
    }

    /** Reloads progress fractions and recent-open timestamps (sessions/notes come via Flow). */
    suspend fun refreshNow() {
        refreshMutex.withLock {
            withContext(Dispatchers.IO) {
                _progressFractions.value = progressPrefs.allFractions()
                _recentMillis.value = RecentBooks(SharedRecentPrefs(app)).recentMillis()
                _finishedAt.value = computeFinishedAt()
            }
        }
    }

    fun manualEntryEpochDay(entry: ManualStatEntry): Long? =
        runCatching { IsoDay.parse(entry.day).epochDay }.getOrNull()

    /** Per-day seconds merged from sessions + manual entries (epochDay keys). */
    fun secondsByDayEpoch(): Map<Long, Long> {
        val out = LinkedHashMap<Long, Long>()
        for (s in sessions.value) out[s.day.epochDay] = (out[s.day.epochDay] ?: 0L) + s.seconds
        for (e in manualEntries.value) {
            val day = runCatching { IsoDay.parse(e.day).epochDay }.getOrNull() ?: continue
            out[day] = (out[day] ?: 0L) + e.seconds
        }
        return out
    }

    fun wordsByDayEpoch(): Map<Long, Long> {
        val out = LinkedHashMap<Long, Long>()
        for (s in sessions.value) out[s.day.epochDay] = (out[s.day.epochDay] ?: 0L) + s.words
        for (e in manualEntries.value) {
            val day = runCatching { IsoDay.parse(e.day).epochDay }.getOrNull() ?: continue
            out[day] = (out[day] ?: 0L) + e.words
        }
        return out
    }

    fun totalSecondsForBook(bookKey: String): Long {
        val s = sessions.value.filter { it.bookKey == bookKey }.sumOf { it.seconds }
        val m = manualEntries.value.filter { it.bookKey == bookKey }.sumOf { it.seconds }
        return s + m
    }

    companion object {
        @Volatile private var instance: ShellDataHub? = null

        fun get(app: Application): ShellDataHub =
            instance ?: synchronized(this) {
                instance ?: ShellDataHub(app).also { instance = it }
            }
    }
}
