// feature:stats 不合适——这是同步/备份域，放 :app shell 域会导致不可测。
// 按本仓惯例（BackupViewModel/SyncSnapshotBuilder 都在 app/shell 但纯逻辑
// 抽出可测类），本文件只放**纯 JVM 决策逻辑**，Room/URI 留给 ViewModel。
package com.koodoreader.reader.shell

import com.koodoreader.core.sync.SyncSnapshot

/**
 * 数据变少检测与恢复引导（P1-6，规格：「检测到数据变少时先停同步，再从
 * 最完整设备导出」）。
 *
 * 纯 JVM：输入是两侧的记录数（books/notes/bookmarks/annotations——与
 * [SyncSnapshot] 的四个集合一一对应），输出是可单测的决策。
 */
object DataLossGuard {

    /** 一次记录数快照（用于本地现状、上次备份、远端快照的对比）。 */
    data class RecordCounts(
        val books: Int,
        val notes: Int,
        val bookmarks: Int,
        val progress: Int,
    ) {
        /** 有记录的表总数——「最完整」的度量。 */
        val total: Int get() = books + notes + bookmarks + progress

        /** 从 [SyncSnapshot] 提取（pull 得到的远端快照）。 */
        companion object {
            fun of(s: SyncSnapshot): RecordCounts = RecordCounts(
                books = s.books.size,
                notes = s.annotations.size,
                bookmarks = s.bookmarks.size,
                progress = s.progress.size,
            )
        }
    }

    /** [DataLossGuard.judge] 的判定结果。 */
    sealed interface Verdict {
        /** 记录数没有回退——正常继续。 */
        data object Healthy : Verdict

        /**
         * 本地比参照少。先停自动同步，再引导从最完整来源恢复。
         * [missing] 是各表的差值（仅正项），[richerSource] 指向更完整的一侧。
         */
        data class Shrunk(
            val missing: RecordCounts,
            val richerSource: Source,
            /** 参照侧的记录数（导出引导 UI 显示"那边有这些数据"）。 */
            val reference: RecordCounts,
        ) : Verdict
    }

    /** 数据更完整的一侧。 */
    enum class Source { LAST_BACKUP, REMOTE_SNAPSHOT }

    /**
     * 判定本地 [current] 是否比 [reference] 少。
     *
     * 语义（宽松，避免误伤）：
     *  - 任一表"变少"都算 Shrunk，但 `missing` 只含真正的差值；
     *  - 参照为 null（没有上次备份/远端）时无法判定 → Healthy；
     *  - 差值按表取 `max(0, ref - cur)`，全 0 → Healthy。
     *
     * @param source 参照的来源（决定恢复引导指向哪个入口）。
     */
    fun judge(
        current: RecordCounts,
        reference: RecordCounts?,
        source: Source,
    ): Verdict {
        if (reference == null) return Verdict.Healthy
        val missing = RecordCounts(
            books = (reference.books - current.books).coerceAtLeast(0),
            notes = (reference.notes - current.notes).coerceAtLeast(0),
            bookmarks = (reference.bookmarks - current.bookmarks).coerceAtLeast(0),
            progress = (reference.progress - current.progress).coerceAtLeast(0),
        )
        if (missing.total <= 0) return Verdict.Healthy
        return Verdict.Shrunk(
            missing = missing,
            // 参照（上次备份/远端快照）就是更完整的那份——恢复要从它来。
            richerSource = source,
            reference = reference,
        )
    }

    /**
     * 「最完整设备」判定：在若干快照里选记录总数最多的一份。
     * [candidates] 为空或全空时返回 null（无从恢复，引导用户先手动备份）。
     */
    fun richest(
        candidates: Map<String, RecordCounts>,
    ): Pair<String, RecordCounts>? = candidates.entries
        .filter { it.value.total > 0 }
        .maxByOrNull { it.value.total }
        ?.let { it.key to it.value }
}
