package com.koodoreader.core.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Schema migrations for [KoodoDatabase].
 *
 * ## 1 → 2: the three enrichment columns on `books`
 *
 * `total_chars`, `total_chapters` and `created_at` carry the measurements the
 * import pipeline computes. They are added as nullable columns so every
 * existing row (from an older build, from the desktop, or from a restored
 * backup) keeps loading with "not measured yet" instead of a default that
 * would silently look like a real measurement.
 *
 * ## 2 → 3: the private flag (P1-7)
 *
 * `is_private` marks a book hidden from the shelf and excluded from stats.
 * NOT NULL DEFAULT 0 so every existing row (older build / desktop / backup)
 * reads as a normal book without a data pass. ANDROID-ONLY: the desktop
 * schema and the `core/dbio` bridge column list stay frozen.
 *
 * The desktop `.db` schema is untouched: `core/dbio` copies rows through an
 * explicit column list (`DesktopDdl.COLUMNS`), so the desktop's frozen DDL
 * and `schema.lock` stay valid.
 */
object KoodoMigrations {

    const val VERSION_1 = 1
    const val VERSION_2 = 2
    const val VERSION_3 = 3

    val MIGRATION_1_2 = object : Migration(VERSION_1, VERSION_2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `books` ADD COLUMN `total_chars` INTEGER")
            db.execSQL("ALTER TABLE `books` ADD COLUMN `total_chapters` INTEGER")
            db.execSQL("ALTER TABLE `books` ADD COLUMN `created_at` INTEGER")
        }
    }

    val MIGRATION_2_3 = object : Migration(VERSION_2, VERSION_3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE `books` ADD COLUMN `is_private` INTEGER NOT NULL DEFAULT 0",
            )
        }
    }

    /** Every migration, in order. */
    val ALL: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3)
}
