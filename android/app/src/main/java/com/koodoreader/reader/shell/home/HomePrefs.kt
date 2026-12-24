package com.koodoreader.reader.shell.home

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Home dashboard widget visibility/order and banner dismissal. */
class HomePrefs private constructor(context: Context) {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    private val initialBannerDismissed: Boolean = sp.getBoolean(KEY_BANNER_DISMISSED, false)

    private val _widgets = MutableStateFlow(
        HomeWidgets.decode(sp.getString(KEY_WIDGETS, null)).let { decoded ->
            if (initialBannerDismissed) decoded - HomeWidgetId.REPORT_BANNER else decoded
        },
    )
    val widgets: StateFlow<List<HomeWidgetId>> = _widgets.asStateFlow()

    private val _bannerDismissed = MutableStateFlow(initialBannerDismissed)
    val bannerDismissed: StateFlow<Boolean> = _bannerDismissed.asStateFlow()

    init {
        // Persist any legacy mismatch cleanup (bannerDismissed=true but banner still in list).
        val stored = HomeWidgets.decode(sp.getString(KEY_WIDGETS, null))
        if (stored != _widgets.value) {
            sp.edit().putString(KEY_WIDGETS, HomeWidgets.encode(_widgets.value)).apply()
        }
    }

    fun setWidgets(list: List<HomeWidgetId>) {
        val clean = list.distinct()
        sp.edit().putString(KEY_WIDGETS, HomeWidgets.encode(clean)).apply()
        _widgets.value = clean
    }

    fun toggleWidget(id: HomeWidgetId) {
        val next = HomeWidgets.toggle(_widgets.value, id)
        setWidgets(next)
        if (id == HomeWidgetId.REPORT_BANNER) {
            setBannerDismissed(HomeWidgetId.REPORT_BANNER !in next)
        }
    }

    /** Moves an enabled widget one slot up (or down) and persists the new order. */
    fun moveWidget(id: HomeWidgetId, up: Boolean) {
        val next = HomeWidgets.moveWidget(_widgets.value, id, up)
        if (next != _widgets.value) {
            setWidgets(next)
        }
    }

    fun resetWidgets() {
        setWidgets(HomeWidgets.DEFAULT_ORDER)
        setBannerDismissed(false)
    }

    fun setBannerDismissed(dismissed: Boolean) {
        sp.edit().putBoolean(KEY_BANNER_DISMISSED, dismissed).apply()
        _bannerDismissed.value = dismissed
        if (dismissed) {
            if (HomeWidgetId.REPORT_BANNER in _widgets.value) {
                setWidgets(_widgets.value - HomeWidgetId.REPORT_BANNER)
            }
        } else {
            if (HomeWidgetId.REPORT_BANNER !in _widgets.value) {
                setWidgets(listOf(HomeWidgetId.REPORT_BANNER) + _widgets.value)
            }
        }
    }

    companion object {
        private const val FILE_NAME = "home_dashboard_prefs"
        private const val KEY_WIDGETS = "widgets"
        private const val KEY_BANNER_DISMISSED = "bannerDismissed"
        @Volatile private var instance: HomePrefs? = null

        fun get(context: Context): HomePrefs =
            instance ?: synchronized(this) {
                instance ?: HomePrefs(context.applicationContext).also { instance = it }
            }
    }
}
