package com.koodoreader.feature.translate

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Room database holding [TranslationHistoryEntity].
 *
 * Design note (see docs/p6-translate-architecture.md §5): the table lives in its
 * own database file so `:feature:translate` stays self-contained and does not
 * require editing `core/data`'s `KoodoDatabase` (P6 is not allowed to touch the
 * P1 data layer). Because `KoodoDatabase` is a Room database with a fixed entity
 * list, merging this table into it is an additive `@Database(entities = [...,
 * TranslationHistoryEntity::class], version = n + 1)` change plus a
 * `Migration(n, n + 1)` containing the same `CREATE TABLE` Room derives here —
 * the DAO compiles against either database.
 */
@Database(
    entities = [
        TranslationHistoryEntity::class,
        // P1-2: per-paragraph cache behind the full-text translation engine
        // (「缓存命中直接返回 + 中断后可续，已翻译段落不重复请求」).
        TranslationSegmentCacheEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class TranslationHistoryDatabase : RoomDatabase() {

    abstract fun historyDao(): TranslationHistoryDao

    abstract fun segmentCacheDao(): TranslationSegmentCacheDao

    companion object {
        const val NAME = "koodo_translation_history.db"

        @Volatile
        private var instance: TranslationHistoryDatabase? = null

        fun get(context: Context): TranslationHistoryDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    TranslationHistoryDatabase::class.java,
                    NAME,
                )
                    // v1 devices (P6 build) get the segment cache table
                    // additively — no history data is touched.
                    .addMigrations(SEGMENT_CACHE_MIGRATION_1_2)
                    .build().also { instance = it }
            }
    }
}
