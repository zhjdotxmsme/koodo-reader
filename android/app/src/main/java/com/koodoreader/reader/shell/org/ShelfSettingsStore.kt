package com.koodoreader.reader.shell.org

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Persistent, process-shared 「书架设置」 state. */
class ShelfSettingsStore private constructor(context: Context) {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<ShelfSettings> = _settings.asStateFlow()

    @Synchronized
    fun update(transform: (ShelfSettings) -> ShelfSettings) {
        val next = transform(_settings.value).sanitized()
        val encoded = ShelfSettingsCodec.encode(next)
        sp.edit().apply {
            for ((k, v) in encoded) putString(k, v)
        }.apply()
        _settings.value = next
    }

    private fun read(): ShelfSettings = ShelfSettingsCodec.decode(sp.all.mapValues { it.value as? String })

    companion object {
        private const val FILE_NAME = "shelf_settings"
        @Volatile private var instance: ShelfSettingsStore? = null

        fun get(context: Context): ShelfSettingsStore =
            instance ?: synchronized(this) {
                instance ?: ShelfSettingsStore(context.applicationContext).also { instance = it }
            }
    }
}
