package com.koodoreader.core.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Desktop table `books` (schema.lock). Column names are frozen by
 * `scripts/check-room-schema.js`; do not rename without updating the desktop
 * DDL and schema.lock in the same change.
 *
 * ## The three extra columns
 *
 * [totalChars], [totalChapters] and [createdAt] are **not** desktop columns.
 * They were added by migration 1→2 to carry the measurements the import
 * pipeline now computes (see `BookStats`) — without them the reader has no
 * character count, so no progress percentage and no "time left" estimate.
 *
 * They are nullable and default to null so a row written by an older build, by
 * the desktop, or restored from a backup still loads: the domain layer reads
 * null as "not measured yet" (0 / 0 / 0).
 *
 * The desktop `.db` bridge (`core/dbio`) is unaffected: it copies rows through
 * an explicit column list (`DesktopDdl.COLUMNS`), not through this entity, so
 * the desktop schema stays frozen.
 *
 * ## The private flag
 *
 * [isPrivate] (migration 2→3) marks a book as *private*: hidden from the
 * library shelf, excluded from statistics, and (when file encryption lands)
 * stored encrypted. It is an ANDROID-ONLY column, like the three above —
 * the desktop has no such concept and the backup bridge ignores it.
 */
@Entity(tableName = "books")
data class BookEntity(
    @PrimaryKey @ColumnInfo(name = "key") val key: String,
    @ColumnInfo(name = "name") val name: String? = null,
    @ColumnInfo(name = "author") val author: String? = null,
    @ColumnInfo(name = "description") val description: String? = null,
    @ColumnInfo(name = "md5") val md5: String? = null,
    @ColumnInfo(name = "cover") val cover: String? = null,
    @ColumnInfo(name = "format") val format: String? = null,
    @ColumnInfo(name = "publisher") val publisher: String? = null,
    @ColumnInfo(name = "size") val size: Long? = null,
    @ColumnInfo(name = "page") val page: Long? = null,
    @ColumnInfo(name = "path") val path: String? = null,
    @ColumnInfo(name = "charset") val charset: String? = null,
    /** Visible characters of body text; null = not measured. */
    @ColumnInfo(name = "total_chars") val totalChars: Int? = null,
    /** Chapters (TOC entries, spine items, or text headings); null = not measured. */
    @ColumnInfo(name = "total_chapters") val totalChapters: Int? = null,
    /** Epoch millis the book entered the library; null = unknown. */
    @ColumnInfo(name = "created_at") val createdAt: Long? = null,
    /** 私密书（P1-7）：书架默认隐藏 + 统计不计入；0 = 普通书。 */
    @ColumnInfo(name = "is_private", defaultValue = "0") val isPrivate: Boolean = false,
)
