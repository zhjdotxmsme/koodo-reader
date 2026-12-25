package com.koodoreader.reader.shell

import android.content.Context
import android.content.SharedPreferences

/**
 * 阅读进度持久化（bookKey → 位置 CFI）。
 *
 * 与桌面一致的口径：桌面把阅读进度存在 ConfigService（`recordLocation`
 * 出去的 CFI），**不改 books 表**——原生侧同样放在 SharedPreferences，
 * 让 schema.lock 冻结的五张表保持逐字干净（同 [LibraryPrefs] 的理由）。
 *
 * 存的是 [com.koodoreader.engine.layout.CfiAddressing] 产出的位置 CFI；
 * 打开书时经 `ReaderSession.resumePage(cfi)` 还原到对应页，翻页时写回。
 */
class ReaderProgressPrefs(context: Context) {

    private val sp: SharedPreferences =
        context.getSharedPreferences("reader_progress", Context.MODE_PRIVATE)

    /** 该书最后阅读位置的 CFI；从未读过返回 null。 */
    fun cfiOf(bookKey: String): String? =
        sp.getString(key(bookKey), null)?.takeIf { it.isNotBlank() }

    /** 记录位置（翻页后调用）。 */
    fun save(bookKey: String, cfi: String) {
        save(bookKey, cfi, fractionOf(bookKey))
    }

    fun save(bookKey: String, cfi: String, fraction: Double) {
        save(bookKey, cfi, fraction, System.currentTimeMillis())
    }

    /**
     * 记录位置与写入时间。
     *
     * [updatedAt] 是同步冲突判定的唯一依据（见 `core:sync` 的 `SyncMerge`）：
     * 两处进度分叉时，只有「双方都有时间戳且远端更新」才允许把本地进度后退，
     * 否则一律弹窗由用户裁决。旧版本写入的进度没有该字段，读取时返回 null，
     * 合并逻辑会退化为「只前进、不后退」。
     */
    fun save(bookKey: String, cfi: String, fraction: Double, updatedAt: Long) {
        if (bookKey.isBlank() || cfi.isBlank()) return
        val editor = sp.edit()
            .putString(key(bookKey), cfi)
            .putString(fracKey(bookKey), fraction.coerceIn(0.0, 1.0).toString())
            .putLong(tsKey(bookKey), updatedAt)
            .remove(resetAtKey(bookKey))
        val dk = doneKey(bookKey)
        if (fraction >= 0.99 && sp.getLong(dk, 0L) <= 0L) {
            editor.putLong(dk, updatedAt)
        }
        editor.apply()
    }

    /** bookKey → 首次读完时间（epoch millis），持久化在 `done:` 键。 */
    fun allFinishedAt(): Map<String, Long> {
        val out = LinkedHashMap<String, Long>()
        sp.all.forEach { (k, v) ->
            if (!k.startsWith(DONE_PREFIX)) return@forEach
            val ms = (v as? Long) ?: (v as? Int)?.toLong() ?: return@forEach
            if (ms > 0L) out[k.removePrefix(DONE_PREFIX)] = ms
        }
        return out
    }

    /** 为升级前已经 100% 读完的老书补种完成时间（用最后阅读时间兜底）。 */
    fun migrateFinishedAt(nowMillis: Long = System.currentTimeMillis()) {
        val editor = sp.edit()
        var changed = false
        sp.all.forEach { (k, v) ->
            if (!k.startsWith(FRAC_PREFIX)) return@forEach
            val frac = (v as? String)?.toDoubleOrNull() ?: return@forEach
            if (frac < 0.99) return@forEach
            val bookKey = k.removePrefix(FRAC_PREFIX)
            if (sp.getLong(doneKey(bookKey), 0L) > 0L) return@forEach
            val ts = sp.getLong(tsKey(bookKey), 0L)
            editor.putLong(doneKey(bookKey), if (ts > 0L) ts else nowMillis)
            changed = true
        }
        if (changed) editor.apply()
    }

    /** 手动标记「读完」且无进度完成时间时调用，记录完成时间。 */
    fun markFinishedNow(bookKey: String, nowMillis: Long = System.currentTimeMillis()) {
        if (bookKey.isBlank()) return
        val dk = doneKey(bookKey)
        if (sp.getLong(dk, 0L) <= 0L) {
            sp.edit().putLong(dk, nowMillis).apply()
        }
    }

    /** 该书进度的最后写入时间；旧数据或从未写入时返回 null。 */
    fun updatedAtOf(bookKey: String): Long? =
        sp.getLong(tsKey(bookKey), 0L).takeIf { it > 0L }

    fun fractionOf(bookKey: String): Double =
        sp.getString(fracKey(bookKey), null)?.toDoubleOrNull()?.coerceIn(0.0, 1.0) ?: 0.0

    /** bookKey → 0..1, for the /stats `progressByBook` fold. */
    fun allFractions(): Map<String, Double> {
        val out = LinkedHashMap<String, Double>()
        sp.all.forEach { (k, v) ->
            if (!k.startsWith(FRAC_PREFIX)) return@forEach
            val frac = (v as? String)?.toDoubleOrNull() ?: return@forEach
            out[k.removePrefix(FRAC_PREFIX)] = frac.coerceIn(0.0, 1.0)
        }
        return out
    }

    /**
     * 二刷/重读/重置数据时只重置当前阅读位置（`cfi:` 与 `frac:` 键）。
     *
     * 刻意保留 `done:` 首次读完完成时间（年度/首读统计口径依赖它，且 `done:`
     * 只在未写过时写入，不会被后续读完覆盖）。
     *
     * 同步防回灌（D-SYN / 二刷回灌修复）：旧实现保留旧 `ts:`，导致下次 pull 时云端
     * 旧进度（如 99%）时间戳比本地更新而直接盖回本地。现在重置同时把 `ts:` 更新为
     * 重置时刻并写入 `resetAt:` 标记，使 [com.koodoreader.core.sync.SyncMerge] 能凭
     * 更新的时间戳保留本地 0% 重置，并把重置（cfi=null, fraction=0.0, updatedAt=ts）
     * 推上云端。传 [preserveTimestamp] 用于应用远端重置行时保持远端原始时间戳。
     */
    fun resetPositionOnly(bookKey: String, preserveTimestamp: Long? = null) {
        if (bookKey.isBlank()) return
        val ts = preserveTimestamp ?: System.currentTimeMillis()
        sp.edit()
            .remove(key(bookKey))
            .remove(fracKey(bookKey))
            .putLong(tsKey(bookKey), ts)
            .putLong(resetAtKey(bookKey), ts)
            .apply()
    }

    /** 该书最近一次位置重置的时间戳（epoch millis）；无重置标记时返回 null。 */
    fun resetAtOf(bookKey: String): Long? =
        sp.getLong(resetAtKey(bookKey), 0L).takeIf { it > 0L }

    fun clearResetAt(bookKey: String) {
        if (bookKey.isBlank()) return
        sp.edit().remove(resetAtKey(bookKey)).apply()
    }

    /** 本地是否显式记录过 `frac:` 分数（含纸书 `saveFractionOnly` 写入的 0.0）。 */
    fun hasFraction(bookKey: String): Boolean =
        bookKey.isNotBlank() && sp.contains(fracKey(bookKey))

    /** Save progress fraction without a CFI (manual / physical books without local file). */
    fun saveFractionOnly(bookKey: String, fraction: Double, updatedAt: Long? = null) {
        if (bookKey.isBlank()) return
        val now = updatedAt ?: System.currentTimeMillis()
        val editor = sp.edit()
            .putString(fracKey(bookKey), fraction.coerceIn(0.0, 1.0).toString())
            .putLong(tsKey(bookKey), now)
            .remove(resetAtKey(bookKey))
        val dk = doneKey(bookKey)
        if (fraction >= 0.99 && sp.getLong(dk, 0L) <= 0L) {
            editor.putLong(dk, now)
        }
        editor.apply()
    }

    /** 清除某本书的进度（删除书籍/清除数据时）。 */
    fun clear(bookKey: String) {
        sp.edit()
            .remove(key(bookKey))
            .remove(fracKey(bookKey))
            .remove(tsKey(bookKey))
            .remove(doneKey(bookKey))
            .remove(resetAtKey(bookKey))
            .apply()
    }

    private fun key(bookKey: String): String = "cfi:$bookKey"

    private fun fracKey(bookKey: String): String = FRAC_PREFIX + bookKey

    private fun tsKey(bookKey: String): String = TS_PREFIX + bookKey

    private fun doneKey(bookKey: String): String = DONE_PREFIX + bookKey

    private fun resetAtKey(bookKey: String): String = RESET_AT_PREFIX + bookKey

    private companion object {
        const val FRAC_PREFIX = "frac:"
        const val TS_PREFIX = "ts:"
        const val DONE_PREFIX = "done:"
        const val RESET_AT_PREFIX = "resetAt:"
    }
}
