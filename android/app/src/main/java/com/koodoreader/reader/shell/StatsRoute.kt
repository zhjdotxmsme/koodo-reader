package com.koodoreader.reader.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.koodoreader.core.data.KoodoDatabaseProvider
import com.koodoreader.feature.stats.platform.ReadingSessionWiring
import com.koodoreader.feature.stats.ui.StatsScreen
import com.koodoreader.feature.stats.ui.StatsViewModel
import kotlinx.coroutines.flow.first

/**
 * Host of the P6 reading-stats screen (desktop `/stats`).
 *
 * Why this file exists: `feature:stats` shipped the aggregate, the Compose
 * screen and the state holder, but nothing in `:app` ever mounted them — the
 * module was "delivered, unreachable" (docs/android-completeness-2026-09-24.md
 * §4/§12). This is the missing glue and nothing else:
 *  - the repository comes from the module's own [ReadingSessionWiring] (its
 *    private Room database, see platform/StatsDatabase.kt);
 *  - `booksRead` is the library row count from `:core:data`;
 *  - the i18n lookup is the desktop-parity [LocalI18n].
 *
 * `progressProvider` reads `ReaderProgressPrefs.allFractions()` — the per-book
 * fractions the native readers persist on every progress write — so the
 * "continue reading" rows track real device-side progress. Desktop has no
 * equivalent prefs file; this remains an Android-only source by design.
 */
@Composable
fun StatsRoute(
    onBack: () -> Unit,
    /**
     * False when mounted as the top-level Stats tab: the shell's bottom bar is
     * the way out of a tab, so the screen's own ✕ would be a second, competing
     * exit from a screen that is not a drill-down.
     */
    showClose: Boolean = true,
) {
    val context = LocalContext.current
    val app = context.applicationContext
    // `I18nState.t` is a plain lookup; the composable wrapper cannot be called
    // from the screen's non-composable `t:` parameter.
    val i18n = LocalI18n.current
    val language by i18n.language.collectAsState()
    @Suppress("UNUSED_EXPRESSION")
    language

    val factory = remember(app) {
        viewModelFactory {
            initializer {
                val db = KoodoDatabaseProvider.get(app)
                val prefs = StatsPrefs(app)
                StatsViewModel(
                    repository = StatsWiring.repository(app),
                    booksReadProvider = { db.bookDao().count().toInt() },
                    progressProvider = { ReaderProgressPrefs(app).allFractions() },
                    todayProvider = {
                        ReadingSessionWiring.localToday(System.currentTimeMillis())
                    },
                    annotationStats = RoomAnnotationStatsStore(db.noteDao()),
                    bookInfoProvider = {
                        db.bookDao().observeAll().first().associate { book ->
                            book.key to com.koodoreader.feature.stats.StatsBookInfo(
                                title = book.name.orEmpty(),
                                format = book.format.orEmpty(),
                            )
                        }
                    },
                    zoneOffsetProvider = {
                        java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000
                    },
                    goalsProvider = { prefs.loadGoals() },
                    manualStats = StatsWiring.manualStats(app),
                    // P1-7：私密书不计入统计（D-ST-02）——load() 协程里查 DAO。
                    privateKeysProvider = { db.bookDao().privateKeys().toSet() },
                )
            }
        }
    }
    val viewModel: StatsViewModel = viewModel(factory = factory)
    LaunchedEffect(viewModel) { viewModel.load() }

    StatsScreen(
        state = viewModel.state,
        t = { key -> i18n.localization.t(key) },
        onClose = onBack,
        onChartTabSelected = viewModel::selectChartTab,
        onRangeSelected = viewModel::selectRange,
        onYearSelected = viewModel::selectYear,
        onPeriodSelected = viewModel::selectPeriod,
        onMovePeriod = viewModel::movePeriod,
        showClose = showClose,
    )
}
