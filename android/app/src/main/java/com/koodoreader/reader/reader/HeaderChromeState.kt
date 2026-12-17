package com.koodoreader.reader.reader

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.content.IntentFilter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * State of the P0-5 configurable header/footer: the persisted
 * [HeaderChromeConfig]. The live battery percent is attached where it is
 * rendered (see [rememberBatteryPercent]) rather than stored here — a config
 * store that chases the battery would write on every charge tick.
 */
data class HeaderChromeUiState(
    val config: HeaderChromeConfig = HeaderChromeConfig(),
)

interface HeaderChromePreferenceStore {
    fun load(): HeaderChromeConfig
    fun save(config: HeaderChromeConfig)
}

class HeaderChromeViewModel(private val store: HeaderChromePreferenceStore) : ViewModel() {
    private val mutableState = MutableStateFlow(store.load().sanitized())
    val config: StateFlow<HeaderChromeConfig> = mutableState.asStateFlow()

    /** Replace the whole config (the settings section edits whole configs). */
    fun update(config: HeaderChromeConfig) {
        val next = config.sanitized()
        if (next == mutableState.value) return
        mutableState.value = next
        store.save(next)
    }

    class Factory(context: Context) : ViewModelProvider.Factory {
        private val appContext = context.applicationContext
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            val store = SharedPreferencesHeaderChromeStore(appContext)
            return modelClass.getConstructor(HeaderChromePreferenceStore::class.java)
                .newInstance(store)
        }
    }
}

private class SharedPreferencesHeaderChromeStore(context: Context) : HeaderChromePreferenceStore {
    private val prefs = context.getSharedPreferences("reader_header_chrome", Context.MODE_PRIVATE)
    override fun load() = HeaderChrome.Codec.decode(prefs.getString("config", null))
    override fun save(config: HeaderChromeConfig) {
        prefs.edit().putString("config", HeaderChrome.Codec.encode(config)).apply()
    }
}

/**
 * Live battery percent as Compose state, or null when the platform did not
 * answer.
 *
 * Uses the sticky ACTION_BATTERY_CHANGED intent: registering a receiver
 * yields the current level immediately, and runtime charge changes re-fire
 * it, so the header's "87%" follows plug/unplug without a service or a
 * timer — spec item 4.
 */
@Composable
fun rememberBatteryPercent(): Int? {
    val context = LocalContext.current
    val value = remember { androidx.compose.runtime.mutableIntStateOf(-1) }

    fun readLevel(): Int {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return -1
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        return if (level in 0..255 && scale > 0) level * 100 / scale else -1
    }

    val receiver = object : BroadcastReceiver() {
        override fun onReceive(receiverContext: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_BATTERY_CHANGED) {
                value.intValue = readLevel()
            }
        }
    }

    DisposableEffect(context) {
        value.intValue = readLevel()
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    return if (value.intValue >= 0) value.intValue else null
}
