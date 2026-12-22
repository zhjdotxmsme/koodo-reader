package com.koodoreader.reader.pageengine

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.koodoreader.engine.layout.page.ReadingPosition
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject

/**
 * 基于 DataStore Preferences 的 [ProgressRepository] 实现。
 *
 * 每本书的进度以 JSON 字符串形式存储在一个独立的 preference key 下：
 * `progress_<bookId>`。JSON 只包含 [ReadingPosition] 的四个字段，便于以后
 * 迁移到 Proto DataStore 或 Room 时保持兼容。
 *
 * @param dataStore 已初始化的 Preferences DataStore；调用方应保证每个文件
 *   只有一个 [DataStore] 实例。
 */
class DataStoreProgressRepository(
    private val dataStore: DataStore<Preferences>,
) : ProgressRepository {

    override suspend fun load(bookId: String): ReadingPosition? {
        val key = progressKey(bookId)
        val prefs = dataStore.data.first()
        val json = prefs[key] ?: return null
        return json.toReadingPosition()
    }

    override suspend fun save(bookId: String, position: ReadingPosition) {
        val key = progressKey(bookId)
        dataStore.edit { prefs ->
            prefs[key] = position.toJson()
        }
    }

    override fun flow(bookId: String): Flow<ReadingPosition?> {
        val key = progressKey(bookId)
        return dataStore.data.map { prefs ->
            prefs[key]?.toReadingPosition()
        }
    }

    override suspend fun delete(bookId: String) {
        val key = progressKey(bookId)
        dataStore.edit { prefs -> prefs.remove(key) }
    }

    private fun progressKey(bookId: String) =
        stringPreferencesKey("progress_${bookId}")

    private fun ReadingPosition.toJson(): String =
        JSONObject().apply {
            put("chapterHref", chapterHref)
            put("sectionIndex", sectionIndex)
            put("fraction", fraction.toDouble())
            put("cfi", cfi ?: JSONObject.NULL)
        }.toString()

    private fun String.toReadingPosition(): ReadingPosition? = try {
        val obj = JSONObject(this)
        ReadingPosition(
            chapterHref = obj.optString("chapterHref", ""),
            sectionIndex = obj.optInt("sectionIndex", 0),
            fraction = obj.optDouble("fraction", 0.0).toFloat(),
            cfi = obj.optString("cfi", "").takeIf { it.isNotBlank() && it != "null" },
        )
    } catch (_: Exception) {
        null
    }
}

/**
 * 全局单例的进度仓库入口。
 *
 * 避免为同一个 DataStore 文件创建多个 [DataStore] 实例，否则会在运行时抛出
 * `IllegalStateException`。通常在 `Application.onCreate()` 或 Composable 中
 * 通过 [rememberProgressRepository] 初始化一次。
 */
object ProgressRepositoryStore {

    @Volatile
    private var instance: ProgressRepository? = null

    /** 获取或创建与 [context] 关联的单例 [ProgressRepository]。 */
    fun get(context: Context): ProgressRepository = instance ?: synchronized(this) {
        instance ?: DataStoreProgressRepository(
            PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler {
                    emptyPreferences()
                },
                produceFile = { context.applicationContext.preferencesDataStoreFile("reader_progress") },
            )
        ).also { instance = it }
    }
}
