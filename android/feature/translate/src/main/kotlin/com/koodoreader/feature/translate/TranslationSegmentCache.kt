package com.koodoreader.feature.translate

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import java.security.MessageDigest

/**
 * Per-paragraph translation cache (P1-2 「缓存命中直接返回 + 中断后可续」).
 *
 * One row per (provider, target language, paragraph text) — the same
 * deterministic key convention as [TranslationHistoryEntity], so a paragraph
 * already translated in one book is served from cache in every book without a
 * round trip. [sourceText] is stored (not the raw hash) so rows are inspectable
 * in the DB dump; the key itself never contains book content.
 *
 * Lives in the same [TranslationHistoryDatabase] file as the selection-
 * translation history (v1 → v2), keeping the module self-contained — the P6
 * design contract in docs/p6-translate-architecture.md §5.
 */
@Entity(
    tableName = "translated_segment_cache",
    indices = [
        Index(value = ["createdAt"]),
        Index(value = ["bookKey"]),
    ],
)
data class TranslationSegmentCacheEntity(
    @PrimaryKey @ColumnInfo(name = "key") val key: String,
    @ColumnInfo(name = "sourceText") val sourceText: String,
    @ColumnInfo(name = "translatedText") val translatedText: String,
    @ColumnInfo(name = "sourceLang") val sourceLang: String? = null,
    @ColumnInfo(name = "targetLang") val targetLang: String,
    /** [TranslationSourceId.pluginKey] — survives provider renames. */
    @ColumnInfo(name = "provider") val provider: String,
    /** The book the translation was first requested for (book-scoped clearing). */
    @ColumnInfo(name = "bookKey") val bookKey: String? = null,
    @ColumnInfo(name = "createdAt") val createdAt: Long,
)

@Dao
interface TranslationSegmentCacheDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: TranslationSegmentCacheEntity)

    @Query("SELECT * FROM translated_segment_cache WHERE `key` = :key LIMIT 1")
    suspend fun findByKey(key: String): TranslationSegmentCacheEntity?

    @Query("SELECT * FROM translated_segment_cache WHERE bookKey = :bookKey ORDER BY createdAt DESC LIMIT :limit")
    suspend fun forBook(bookKey: String, limit: Int): List<TranslationSegmentCacheEntity>

    /** The book's own entries (re-request protection when the source text changes). */
    @Query("SELECT * FROM translated_segment_cache WHERE bookKey = :bookKey")
    suspend fun allForBook(bookKey: String): List<TranslationSegmentCacheEntity>

    @Query("DELETE FROM translated_segment_cache WHERE bookKey = :bookKey")
    suspend fun clearBook(bookKey: String)

    @Query("SELECT COUNT(*) FROM translated_segment_cache")
    suspend fun count(): Long
}

/**
 * Cache key derivation: SHA-256 over `provider|target|text` (trimmed,
 * case-folded) — the exact [TranslationHistoryRepository.stableKey] semantics
 * so a cache row and a history row for the same paragraph agree on identity.
 */
object SegmentCacheKeys {

    fun key(provider: TranslationSourceId, targetLang: String, text: String): String {
        val material = "${provider.pluginKey}|${targetLang.trim().lowercase()}|${text.trim().lowercase()}"
        val digest = MessageDigest.getInstance("SHA-256").digest(material.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        return "${provider.pluginKey.take(12)}-${hex.take(32)}"
    }
}

/**
 * v1 → v2: add the segment cache table. The DDL mirrors what Room derives from
 * [TranslationSegmentCacheEntity] (camelCase quoted columns, INTEGER NOT NULL
 * for [Long], nullable TEXT without NOT NULL).
 */
val SEGMENT_CACHE_MIGRATION_1_2: Migration = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `translated_segment_cache` (" +
                "`key` TEXT NOT NULL, " +
                "`sourceText` TEXT NOT NULL, " +
                "`translatedText` TEXT NOT NULL, " +
                "`sourceLang` TEXT, " +
                "`targetLang` TEXT NOT NULL, " +
                "`provider` TEXT NOT NULL, " +
                "`bookKey` TEXT, " +
                "`createdAt` INTEGER NOT NULL, " +
                "PRIMARY KEY(`key`))",
        )
        db.execSQL(
            "CREATE INDEX `index_translated_segment_cache_createdAt` " +
                "ON `translated_segment_cache` (`createdAt`)",
        )
        db.execSQL(
            "CREATE INDEX `index_translated_segment_cache_bookKey` " +
                "ON `translated_segment_cache` (`bookKey`)",
        )
    }
}
