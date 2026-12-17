package com.koodoreader.reader.shell

import android.content.Context

/** Persisted sync transport settings (local folder / WebDAV / S3 presigned URL). */
class SyncPrefs(context: Context) {
    private val sp = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    enum class TargetKind { LOCAL, WEBDAV, S3 }

    var kind: TargetKind
        get() = TargetKind.entries.getOrElse(sp.getInt(KEY_KIND, 0)) { TargetKind.LOCAL }
        set(v) = sp.edit().putInt(KEY_KIND, v.ordinal).apply()

    var localSnapshotPath: String
        get() = sp.getString(KEY_LOCAL_PATH, "").orEmpty()
        set(v) = sp.edit().putString(KEY_LOCAL_PATH, v).apply()

    var webDavUrl: String
        get() = sp.getString(KEY_WEBDAV_URL, "").orEmpty()
        set(v) = sp.edit().putString(KEY_WEBDAV_URL, v).apply()

    var webDavUser: String
        get() = sp.getString(KEY_WEBDAV_USER, "").orEmpty()
        set(v) = sp.edit().putString(KEY_WEBDAV_USER, v).apply()

    var webDavPassword: String
        get() = sp.getString(KEY_WEBDAV_PASS, "").orEmpty()
        set(v) = sp.edit().putString(KEY_WEBDAV_PASS, v).apply()

    var s3Url: String
        get() = sp.getString(KEY_S3_URL, "").orEmpty()
        set(v) = sp.edit().putString(KEY_S3_URL, v).apply()

    var s3HeadersJson: String
        get() = sp.getString(KEY_S3_HEADERS, "").orEmpty()
        set(v) = sp.edit().putString(KEY_S3_HEADERS, v).apply()

    // ── P1-5 自动同步策略层 ────────────────────────────────────────────────

    /** 自动同步策略设置（键名由 [SyncSettingsCodec] 固定，可 map round-trip）。 */
    var settings: SyncSettings
        get() = SyncSettingsCodec.decode(
            SyncSettingsCodec.KEYS.associate { it to sp.getString(it, null).orEmpty() },
        )
        set(v) {
            SyncSettingsCodec.encode(v).forEach { (key, value) ->
                sp.edit().putString(key, value).apply()
            }
        }

    /**
     * 混淆加密密钥。首次读取时生成随机密钥并落盘，同一安装内稳定；
     * 换机重新安装后密钥不同，无法解码旧快照——这是可接受的（快照可重建）。
     */
    val secret: String
        get() = sp.getString(KEY_SECRET, null) ?: java.util.UUID.randomUUID().toString()
            .also { sp.edit().putString(KEY_SECRET, it).apply() }

    // ── P1-6 数据变少检测 ─────────────────────────────────────────────────

    /** 本机最近一次「健康」时的记录数（books/notes/bookmarks/progress），null = 从未记录。 */
    var lastHealthyCounts: DataLossGuard.RecordCounts?
        get() {
            val b = sp.getString(KEY_HC_BOOKS, null)?.toIntOrNull() ?: return null
            return DataLossGuard.RecordCounts(
                books = b,
                notes = sp.getString(KEY_HC_NOTES, null)?.toIntOrNull() ?: 0,
                bookmarks = sp.getString(KEY_HC_BOOKMARKS, null)?.toIntOrNull() ?: 0,
                progress = sp.getString(KEY_HC_PROGRESS, null)?.toIntOrNull() ?: 0,
            )
        }
        set(v) {
            if (v == null) {
                sp.edit()
                    .remove(KEY_HC_BOOKS).remove(KEY_HC_NOTES)
                    .remove(KEY_HC_BOOKMARKS).remove(KEY_HC_PROGRESS)
                    .apply()
            } else {
                sp.edit()
                    .putString(KEY_HC_BOOKS, v.books.toString())
                    .putString(KEY_HC_NOTES, v.notes.toString())
                    .putString(KEY_HC_BOOKMARKS, v.bookmarks.toString())
                    .putString(KEY_HC_PROGRESS, v.progress.toString())
                    .apply()
            }
        }

    /** 数据变少被检出后置 true：自动同步暂停，直到用户显式恢复。 */
    var syncPausedByDataLoss: Boolean
        get() = sp.getBoolean(KEY_SYNC_PAUSED, false)
        set(v) = sp.edit().putBoolean(KEY_SYNC_PAUSED, v).apply()

    companion object {
        private const val NAME = "koodo_sync_prefs"
        private const val KEY_KIND = "kind"
        private const val KEY_LOCAL_PATH = "localPath"
        private const val KEY_WEBDAV_URL = "webdavUrl"
        private const val KEY_WEBDAV_USER = "webdavUser"
        private const val KEY_WEBDAV_PASS = "webdavPass"
        private const val KEY_S3_URL = "s3Url"
        private const val KEY_S3_HEADERS = "s3Headers"
        private const val KEY_SECRET = "obfuscationSecret"
        private const val KEY_HC_BOOKS = "hc:books"
        private const val KEY_HC_NOTES = "hc:notes"
        private const val KEY_HC_BOOKMARKS = "hc:bookmarks"
        private const val KEY_HC_PROGRESS = "hc:progress"
        private const val KEY_SYNC_PAUSED = "syncPausedByDataLoss"
    }
}
