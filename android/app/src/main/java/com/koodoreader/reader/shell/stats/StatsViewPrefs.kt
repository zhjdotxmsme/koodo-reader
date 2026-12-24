package com.koodoreader.reader.shell.stats

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Visibility of stat modules / summary metrics and recording rules. */
class StatsViewPrefs private constructor(context: Context) {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    private val _modules = MutableStateFlow(
        StatsViewPrefsLogic.decodeList(sp.getString(KEY_MODULES, null), StatsModuleId.ALL_IDS),
    )
    val modules: StateFlow<List<String>> = _modules.asStateFlow()

    private val _metrics = MutableStateFlow(
        run {
            val currentRaw = sp.getString(KEY_METRICS, null)
            var initial = StatsViewPrefsLogic.decodeList(currentRaw, StatMetricId.DEFAULT_IDS)
            if (sp.getInt(KEY_METRICS_VERSION, 1) < METRICS_VERSION_CURRENT) {
                val migrated = StatsViewPrefsLogic.migrateDefaultMetrics(
                    currentRaw,
                    OLD_DEFAULT_METRIC_IDS.toSet(),
                    StatMetricId.DEFAULT_IDS,
                )
                val editor = sp.edit().putInt(KEY_METRICS_VERSION, METRICS_VERSION_CURRENT)
                if (migrated != null) {
                    editor.putString(KEY_METRICS, StatsViewPrefsLogic.encodeList(migrated))
                    initial = migrated
                }
                editor.apply()
            }
            initial
        },
    )
    val metrics: StateFlow<List<String>> = _metrics.asStateFlow()

    private val _minSessionSeconds = MutableStateFlow(sp.getInt(KEY_MIN_SECONDS, 30))
    val minSessionSeconds: StateFlow<Int> = _minSessionSeconds.asStateFlow()

    private val _averageByReadingDays = MutableStateFlow(sp.getBoolean(KEY_AVG_READING_DAYS, false))
    val averageByReadingDays: StateFlow<Boolean> = _averageByReadingDays.asStateFlow()

    fun toggleModule(id: String) {
        val next = _modules.value.let {
            if (id in it) it - id else StatsViewPrefsLogic.reinsertOrdered(it, id, StatsModuleId.ALL_IDS)
        }
        sp.edit().putString(KEY_MODULES, StatsViewPrefsLogic.encodeList(next)).apply()
        _modules.value = next
    }

    fun toggleMetric(id: String) {
        val next = _metrics.value.let {
            if (id in it) it - id else StatsViewPrefsLogic.reinsertOrdered(it, id, StatMetricId.ALL_IDS)
        }
        sp.edit().putString(KEY_METRICS, StatsViewPrefsLogic.encodeList(next)).apply()
        _metrics.value = next
    }

    fun moveModule(id: String, up: Boolean) {
        val next = StatsViewPrefsLogic.moveItem(_modules.value, id, up)
        if (next == _modules.value) return
        sp.edit().putString(KEY_MODULES, StatsViewPrefsLogic.encodeList(next)).apply()
        _modules.value = next
    }

    fun moveMetric(id: String, up: Boolean) {
        val next = StatsViewPrefsLogic.moveItem(_metrics.value, id, up)
        if (next == _metrics.value) return
        sp.edit().putString(KEY_METRICS, StatsViewPrefsLogic.encodeList(next)).apply()
        _metrics.value = next
    }

    fun setMinSessionSeconds(seconds: Int) {
        sp.edit().putInt(KEY_MIN_SECONDS, seconds).apply()
        _minSessionSeconds.value = seconds
    }

    fun setAverageByReadingDays(enabled: Boolean) {
        sp.edit().putBoolean(KEY_AVG_READING_DAYS, enabled).apply()
        _averageByReadingDays.value = enabled
    }

    fun resetModuleDefaults() {
        sp.edit()
            .putString(KEY_MODULES, StatsViewPrefsLogic.encodeList(StatsModuleId.ALL_IDS))
            .putString(KEY_METRICS, StatsViewPrefsLogic.encodeList(StatMetricId.DEFAULT_IDS))
            .apply()
        _modules.value = StatsModuleId.ALL_IDS
        _metrics.value = StatMetricId.DEFAULT_IDS
    }

    companion object {
        private const val FILE_NAME = "stats_view_prefs"
        private const val KEY_MODULES = "modules"
        private const val KEY_METRICS = "metrics"
        private const val KEY_MIN_SECONDS = "minSessionSeconds"
        private const val KEY_AVG_READING_DAYS = "avgByReadingDays"
        private const val KEY_METRICS_VERSION = "metrics_default_version"
        private const val METRICS_VERSION_CURRENT = 2
        private val OLD_DEFAULT_METRIC_IDS = listOf(
            StatMetricId.DURATION.name,
            StatMetricId.DAILY_AVG.name,
            StatMetricId.ACTIVE_DAYS.name,
            StatMetricId.WORDS.name,
            StatMetricId.BOOKS_TOUCHED.name,
            StatMetricId.BOOKS_FINISHED.name,
        )
        @Volatile private var instance: StatsViewPrefs? = null

        fun get(context: Context): StatsViewPrefs =
            instance ?: synchronized(this) {
                instance ?: StatsViewPrefs(context.applicationContext).also { instance = it }
            }
    }
}
