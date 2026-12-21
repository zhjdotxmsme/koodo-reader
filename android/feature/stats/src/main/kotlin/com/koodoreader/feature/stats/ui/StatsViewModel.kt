// feature/stats — state holder of the /stats screen.
package com.koodoreader.feature.stats.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.koodoreader.feature.stats.AnnotationEventKind
import com.koodoreader.feature.stats.AnnotationStatsStore
import com.koodoreader.feature.stats.BookReadingRank
import com.koodoreader.feature.stats.FormatShare
import com.koodoreader.feature.stats.GoalPoster
import com.koodoreader.feature.stats.GoalProgressSet
import com.koodoreader.feature.stats.IsoDay
import com.koodoreader.feature.stats.ManualStatsRepository
import com.koodoreader.feature.stats.ReadingGoals
import com.koodoreader.feature.stats.ReadingSession
import com.koodoreader.feature.stats.ReadingSessionRepository
import com.koodoreader.feature.stats.StatsAggregator
import com.koodoreader.feature.stats.PeriodRange
import com.koodoreader.feature.stats.PeriodSummary
import com.koodoreader.feature.stats.StatsPeriod
import com.koodoreader.feature.stats.StatsPeriods
import com.koodoreader.feature.stats.StatsBookInfo
import com.koodoreader.feature.stats.StatsDomain
import com.koodoreader.feature.stats.StatsRange
import com.koodoreader.feature.stats.StatsSnapshot
import com.koodoreader.feature.stats.StatsSummary
import com.koodoreader.feature.stats.YearlyBooks
import com.koodoreader.feature.stats.goalsProgress
import kotlinx.coroutines.launch

/** Desktop `chartTab: "line" | "bar"`. */
enum class ChartTab { BAR, LINE }

/** Desktop `StatsState` + loading/error, in Compose-observable form. */
data class StatsUiState(
    val isLoading: Boolean = true,
    val snapshot: StatsSnapshot = StatsSnapshot.EMPTY,
    val chartTab: ChartTab = ChartTab.BAR,
    val error: String? = null,
    /** Today’s annotation counts ([StatsDomain.daily]). */
    val todayNotesAdded: Int = 0,
    val todayHighlightsAdded: Int = 0,
    val totalNotes: Int = 0,
    val totalHighlights: Int = 0,
    /** Range for the distribution/ranking sections (summary cards are fixed). */
    val range: StatsRange = StatsRange.ALL,
    val summary: StatsSummary = StatsSummary(0, 0, 0),
    val formatShares: List<FormatShare> = emptyList(),
    val hourBuckets: List<Long> = List(24) { 0L },
    val ranking: List<BookReadingRank> = emptyList(),
    /** Seconds read today, for the daily-goal card. */
    val todaySeconds: Long = 0L,
    /** Words read today, for the daily-words goal. */
    val todayWords: Long = 0L,
    /** The three-metric goal standing (time / words / yearly books). */
    val goalProgress: GoalProgressSet? = null,
    /** Share-card poster data lines (empty when no goal is configured). */
    val posterLines: List<String> = emptyList(),
    /** The stats calendar view: trailing 52 weeks, or a whole calendar year. */
    val heatmapYear: Int? = null,
    /** Heatmap cells for the CURRENT view (52-week or selected year). */
    val heatmapCells: List<com.koodoreader.feature.stats.HeatmapCell> = emptyList(),
    /** 时间段切换（日/周/月/年/总）；offset 0 = 当前段，负数 = 往前翻。 */
    val period: StatsPeriod = StatsPeriod.ALL,
    val periodOffset: Int = 0,
    val periodRange: PeriodRange? = null,
    val periodSummary: PeriodSummary? = null,
)

/**
 * Loads the snapshot from [ReadingSessionRepository].
 *
 * `booksRead` and `progressByBook` come from the library/Room layer (desktop
 * reads them from `recordLocation`), so they are injected as suspending
 * providers instead of hard-wiring the module to :core:data.
 */
class StatsViewModel(
    private val repository: ReadingSessionRepository,
    private val booksReadProvider: suspend () -> Int = { 0 },
    private val progressProvider: suspend () -> Map<String, Double> = { emptyMap() },
    private val todayProvider: () -> IsoDay,
    private val annotationStats: AnnotationStatsStore = AnnotationStatsStore { emptyList() },
    private val bookInfoProvider: suspend () -> Map<String, StatsBookInfo> = { emptyMap() },
    private val zoneOffsetProvider: () -> Int = { 0 },
    /** Goals persisted in :app (SharedPreferences); defaults = all off. */
    private val goalsProvider: () -> ReadingGoals = { ReadingGoals() },
    /** Manual entries merged on top of the engine-derived day map (P1-8 补录). */
    private val manualStats: ManualStatsRepository? = null,
    /**
     * 统计聚合时排除的 bookKey 集合（P1-8/D-ST-02 钩子：私密书不计入统计）。
     * 由 :app 注入；P1-7 的私密书集合来自 `privateKeysProvider`，两者合并。
     */
    private val excludedBooksProvider: () -> Set<String> = { emptySet() },
    /**
     * 私密书 key 集合（P1-7）：在 load() 的协程里查询（DAO 是挂起函数），
     * 与 [excludedBooksProvider] 的结果合并后过滤。
     */
    private val privateKeysProvider: suspend () -> Set<String> = { emptySet() },
) : ViewModel() {

    var state by mutableStateOf(StatsUiState())
        private set

    private var cachedSessions: List<ReadingSession> = emptyList()
    private var cachedBooks: Map<String, StatsBookInfo> = emptyMap()
    private var cachedToday: IsoDay = IsoDay(1970, 1, 1)

    /** 时间段汇总的数据源（含手动补录，与 load 内的合并结果一致）。 */
    private var cachedSecondsByDay: Map<IsoDay, Long> = emptyMap()
    private var cachedWordsByDay: Map<IsoDay, Long> = emptyMap()

    private data class Derived(
        val formatShares: List<FormatShare>,
        val hourBuckets: List<Long>,
        val ranking: List<BookReadingRank>,
    )

    private fun derive(range: StatsRange): Derived {
        val scoped = StatsDomain.inRange(cachedSessions, range, cachedToday)
        return Derived(
            formatShares = StatsDomain.formatDistribution(scoped, cachedBooks),
            hourBuckets = StatsDomain.hourDistribution(scoped, zoneOffsetProvider()),
            ranking = StatsAggregator().rankBooks(scoped, cachedBooks.mapValues { it.value.title }),
        )
    }

    /** 时间段切换：重置到当前段。 */
    fun selectPeriod(period: StatsPeriod) {
        val (range, summary) = periodState(period, 0, state.snapshot.last30Days)
        state = state.copy(
            period = period,
            periodOffset = 0,
            periodRange = range,
            periodSummary = summary,
        )
    }

    /** 左右翻期：不能翻到未来（offset > 0 拒绝）。 */
    fun movePeriod(delta: Int) {
        if (state.period == StatsPeriod.ALL) return
        val offset = state.periodOffset + delta
        if (offset > 0) return
        val (range, summary) = periodState(state.period, offset, state.snapshot.last30Days)
        state = state.copy(periodOffset = offset, periodRange = range, periodSummary = summary)
    }

    private fun periodState(
        period: StatsPeriod,
        offset: Int,
        recent30: List<com.koodoreader.feature.stats.DayPoint>,
    ): Pair<PeriodRange, PeriodSummary> {
        val earliest = cachedSecondsByDay.keys.minOrNull()
        val range = StatsPeriods.range(period, cachedToday, offset, earliest)
        return range to StatsPeriods.summarize(
            period = period,
            range = range,
            secondsByDay = cachedSecondsByDay,
            wordsByDay = cachedWordsByDay,
            recent30 = recent30,
        )
    }

    fun selectRange(range: StatsRange) {
        val derived = derive(range)
        state = state.copy(
            range = range,
            formatShares = derived.formatShares,
            hourBuckets = derived.hourBuckets,
            ranking = derived.ranking,
        )
    }

    fun load() {
        state = state.copy(isLoading = true, error = null)
        viewModelScope.launch {
            state = try {
                val today = todayProvider()
                val excluded = excludedBooksProvider() + privateKeysProvider()
                val sessions = repository.loadSessionsForStats()
                    .filter { it.bookKey !in excluded }
                val events = annotationStats.events()
                val books = bookInfoProvider()
                    .filterKeys { it !in excluded }
                // 手动补录（P1-8）：按日合并进引擎产出的天数图。
                var secondsByDay = sessions.groupBy { it.day }
                    .mapValues { (_, rows) -> rows.sumOf { it.seconds.coerceAtLeast(0L) } }
                var wordsByDay = sessions.groupBy { it.day }
                    .mapValues { (_, rows) -> rows.sumOf { it.words.coerceAtLeast(0L) } }
                if (manualStats != null) {
                    val (s, w) = manualStats.mergedInto(secondsByDay, wordsByDay)
                    secondsByDay = s
                    wordsByDay = w
                }
                cachedSessions = sessions
                cachedBooks = books
                cachedToday = today
                cachedSecondsByDay = secondsByDay
                cachedWordsByDay = wordsByDay
                val derived = derive(state.range)
                val daily = StatsDomain.daily(today, sessions, events)
                val snapshot = repository.snapshot(
                    booksRead = booksReadProvider(),
                    progressByBook = progressProvider(),
                    today = today,
                )
                val progress = progressProvider()
                // 年度完本：年内读过的书中进度 ≥99% 的本数。
                val finished = YearlyBooks.finishedInYear(
                    progressByBook = progress,
                    touchedInYear = sessions.map { it.bookKey }.toSet(),
                )
                val goals = goalsProvider()
                val todayWords = wordsByDay[today] ?: 0L
                val todaySeconds = secondsByDay[today] ?: 0L
                val gp = goalsProgress(goals, todaySeconds, todayWords, finished)
                val periodRange = periodState(
                    state.period, state.periodOffset, snapshot.last30Days,
                )
                state.copy(
                    isLoading = false,
                    snapshot = snapshot,
                    error = null,
                    todayNotesAdded = daily.notesAddedCount,
                    todayHighlightsAdded = daily.highlightsAddedCount,
                    totalNotes = events.count { it.kind == AnnotationEventKind.NOTE },
                    totalHighlights = events.count { it.kind == AnnotationEventKind.HIGHLIGHT },
                    summary = StatsDomain.summary(sessions, today),
                    formatShares = derived.formatShares,
                    hourBuckets = derived.hourBuckets,
                    ranking = derived.ranking,
                    todaySeconds = todaySeconds,
                    todayWords = todayWords,
                    goalProgress = gp.takeIf { it.enabled },
                    posterLines = GoalPoster.buildLines(goals, todaySeconds, todayWords, finished)
                        .takeIf { gp.enabled } ?: emptyList(),
                    heatmapCells = heatmapCellsFor(state.heatmapYear, today, secondsByDay),
                    periodRange = periodRange.first,
                    periodSummary = periodRange.second,
                )
            } catch (failure: Exception) {
                // Desktop `loadStats` swallows database errors and shows zeroes;
                // the native screen keeps the reason for the log instead.
                state.copy(
                    isLoading = false,
                    snapshot = StatsSnapshot.EMPTY,
                    todaySeconds = 0L,
                    error = failure.message,
                )
            }
        }
    }

    /** Year toggle for the activity section: null = trailing 52 weeks. */
    fun selectYear(year: Int?) {
        val today = cachedToday
        val secondsByDay = cachedSessions.groupBy { it.day }
            .mapValues { (_, rows) -> rows.sumOf { it.seconds.coerceAtLeast(0L) } }
        state = state.copy(
            heatmapYear = year,
            heatmapCells = heatmapCellsFor(year, today, secondsByDay),
        )
    }

    private fun heatmapCellsFor(
        year: Int?,
        today: IsoDay,
        secondsByDay: Map<IsoDay, Long>,
    ): List<com.koodoreader.feature.stats.HeatmapCell> {
        val aggregator = StatsAggregator()
        return if (year == null) aggregator.heatmap(secondsByDay, today)
        else aggregator.yearHeatmap(secondsByDay, year, today)
    }

    fun selectChartTab(tab: ChartTab) {
        state = state.copy(chartTab = tab)
    }
}
