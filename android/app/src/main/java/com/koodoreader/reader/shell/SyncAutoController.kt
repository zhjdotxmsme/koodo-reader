package com.koodoreader.reader.shell

import android.content.Context
import com.koodoreader.core.data.KoodoDatabase
import com.koodoreader.core.sync.ProgressChoice
import com.koodoreader.core.sync.ProgressMergePlan
import com.koodoreader.core.sync.ReadingSessionSnapshot
import com.koodoreader.core.sync.SyncCoordinator
import com.koodoreader.core.sync.SyncMerge
import com.koodoreader.core.sync.SyncObfuscation
import com.koodoreader.core.sync.SyncSnapshot
import com.koodoreader.core.sync.SyncTarget
import com.koodoreader.feature.stats.IsoDay
import com.koodoreader.feature.stats.ReadingSessionEntity
import com.koodoreader.feature.stats.platform.StatsDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 自动同步策略层的执行体（P1-5 清单 [1][2][4][5][6]）。
 *
 *  - **串行与排队**：所有 IO 段统一由 [operationMutex] 串行化。自动轮询/阅读器
 *    触发的自动推拉使用 `tryLock`（忙时跳过本轮，避免堆积）；手动任务
 *    （[syncNow]/[pushNow]/[pullNow]）与删除即时推送（[onBooksDeleted]）走
 *    `withLock` **排队等待**当前操作完成后再执行，绝不因 `_busy` 静默丢弃。
 *  - **push 前先合并远端**：导出本地快照后先读取远端快照，做 tombstone +
 *    `updatedAt` LWW 并集合并，把合并结果写回远端并 `apply` 回本地，避免整包盲写
 *    覆盖其他设备刚推的笔记/删除。
 *  - **冲突挂起保护**：存在未裁决 `pendingConflict` 时，自动 pull/push 直接跳过；
 *    手动 `syncNow`/`pullNow` 重新发出 `Event.Conflict` 提醒用户裁决而不替换/绕过；
 *    push 成功也不把未裁决的 `Event.Conflict` 覆盖成 `Event.Pushed`。
 *  - **删除**：[onBooksDeleted] 不看 autoSync 开关、不受 wifiOnly 限制（仍要求有网），
 *    排队必达上传不含回收站书的快照。
 *  - **书籍文件不上传**：快照只含元数据/进度/笔记/书签/设置/统计。
 */
class SyncAutoController(
    private val context: Context,
    private val db: KoodoDatabase,
    private val progressPrefs: ReaderProgressPrefs,
    private val prefs: SyncPrefs,
    private val scope: CoroutineScope,
    private val networkProbe: SyncGate.NetworkProbe,
) {

    /** 一次自动同步对用户可见的结果；UI 只拿结构化数据，不拼句子。 */
    sealed interface Event {
        data object Idle : Event
        data class Pushed(val at: Long) : Event

        /** 拉取完成且无冲突（远端已应用）。 */
        data class Pulled(val report: SyncSnapshotBuilder.ApplyReport) : Event

        /**
         * 拉取完成但有需手选的冲突。[at] 使每次主动提醒都是新的 StateFlow 值，
         * 保证重复提醒 `pendingConflict` 时收集方必定收到发射。
         */
        data class Conflict(val pending: PendingConflict, val at: Long = System.currentTimeMillis()) : Event

        /** 被 [SyncGate] 拦截（仅 Wi-Fi / 无网）。 */
        data object BlockedByNetwork : Event
        data class Failed(val message: String) : Event
    }

    /** 冲突待裁决时挂起的上下文。 */
    data class PendingConflict(
        val snapshot: SyncSnapshot,
        val plan: ProgressMergePlan,
        val titles: Map<String, String>,
    )

    private val _events = MutableStateFlow<Event>(Event.Idle)
    val events: StateFlow<Event> = _events

    private val _lastPushAt = MutableStateFlow(0L)
    val lastPushAt: StateFlow<Long> = _lastPushAt

    private val _busy = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _busy

    private val operationMutex = Mutex()
    private val pendingLock = Any()

    @Volatile
    private var pendingConflict: PendingConflict? = null

    private var pollJob: Job? = null
    private var debounceJob: Job? = null

    private val tombstones: SyncTombstoneStore by lazy { SyncTombstoneStore.get(context) }

    // ── 触发时机（规格第 2 条） ────────────────────────────────────────────

    /** 打开书 → 拉取云端进度（pull 不受 wifiOnly 限制）。 */
    fun onBookOpened() {
        if (!prefs.settings.autoSync) return
        scope.launch { pullAutomatic() }
    }

    /** 关闭书 → 上传进度。 */
    fun onBookClosed() {
        if (!prefs.settings.autoSync) return
        scope.launch { pushAutomatic() }
    }

    /** 进度变化 → 实时上传（自动同步开启时；3s 防抖）。 */
    fun onProgressChanged() {
        if (!prefs.settings.autoSync) return
        if (debounceJob?.isActive == true) return
        debounceJob = scope.launch {
            delay(DEBOUNCE_MS)
            pushAutomatic()
        }
    }

    /**
     * 删除书 → 无论自动同步是否开启、无论 wifiOnly，立即排队上传。
     * 若当前有 push/pull 在执行，删除推送等它完成后再用最新快照推一次（不吞任务）。
     */
    fun onBooksDeleted() {
        scope.launch {
            withBusyLock {
                performPush(bypassWifiOnly = true)
            }
        }
    }

    /** 开启自动同步时启动间隔轮询；关闭时停止。设置变更/启动时调用。 */
    fun startPolling() {
        stopPolling()
        val settings = prefs.settings
        if (!settings.autoSync) return
        pollJob = scope.launch {
            while (true) {
                delay(settings.intervalMinutesSafe * 60_000L)
                pullAutomatic()
                pushAutomatic()
            }
        }
    }

    fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    // ── 手动同步（首页/书架/阅读器标题栏按钮） ────────────────────────────

    /**
     * 手动「立即同步」：串行执行 pull（合并应用到本地）→ push（含远端合并写回）。
     * 若当前正有其他同步在跑则排队等待完成，绝不静默丢弃；若已有未裁决冲突，
     * 重新发出 `Event.Conflict` 提醒裁决而不覆盖。
     */
    fun syncNow() {
        scope.launch { syncNowInternal() }
    }

    /** 手动「上传」：与自动 push 同一条闸门与加密路径（不要求 autoSync 开启；排队执行）。 */
    fun pushNow() {
        scope.launch {
            withBusyLock { performPush(bypassWifiOnly = false) }
        }
    }

    /** 手动「下载」：pull 不受 wifiOnly 限制（排队执行，不静默丢弃）。 */
    fun pullNow() {
        scope.launch {
            withBusyLock {
                val pending = currentPendingConflict()
                if (pending != null) {
                    _events.value = Event.Conflict(pending)
                } else {
                    reportPull(performPull(SyncTransportFactory.target(prefs), missingRemoteIsError = true))
                }
            }
        }
    }

    // ── 冲突裁决 ───────────────────────────────────────────────────────────

    /** 是否有未裁决的冲突挂起。 */
    fun hasPendingConflict(): Boolean = currentPendingConflict() != null

    /** 冲突弹窗确认：按用户选择应用远端行。 */
    fun resolveConflicts(choices: Map<String, ProgressChoice>) {
        val pending = synchronized(pendingLock) {
            val p = pendingConflict ?: return
            pendingConflict = null
            p
        }
        // Close the dialog immediately on user action; apply runs serially.
        _events.value = Event.Idle
        scope.launch {
            withBusyLock {
                val report = runCatching {
                    withContext(Dispatchers.IO) {
                        val rows = SyncMerge.resolvedRows(pending.plan, choices)
                        applySnapshotInternal(pending.snapshot, rows)
                    }
                }
                report
                    .onSuccess { r ->
                        if (currentPendingConflict() == null) _events.value = Event.Pulled(r)
                    }
                    .onFailure { e ->
                        _events.value = Event.Failed(e.message ?: "sync apply failed")
                    }
            }
        }
    }

    /** 冲突弹窗取消：丢弃挂起的拉取，保持本地进度。 */
    fun cancelConflictResolution() {
        setPendingConflict(null)
        _events.value = Event.Idle
    }

    // ── 内部：串行调度 ─────────────────────────────────────────────────────

    private suspend fun <T> withBusyLock(block: suspend () -> T): T =
        operationMutex.withLock {
            _busy.value = true
            try {
                block()
            } finally {
                _busy.value = false
            }
        }

    /** Auto-triggered work never queues: skip when another sync holds the mutex or conflict pending. */
    private suspend fun withBusyTryLock(block: suspend () -> Unit) {
        if (currentPendingConflict() != null) return
        if (!operationMutex.tryLock()) return
        _busy.value = true
        try {
            if (currentPendingConflict() == null) block()
        } finally {
            _busy.value = false
            operationMutex.unlock()
        }
    }

    private suspend fun pullAutomatic() {
        if (!prefs.settings.autoSync) return
        withBusyTryLock {
            reportPull(performPull(SyncTransportFactory.target(prefs), missingRemoteIsError = true))
        }
    }

    private suspend fun pushAutomatic() {
        if (!prefs.settings.autoSync) return
        withBusyTryLock {
            performPush(bypassWifiOnly = false)
        }
    }

    private suspend fun syncNowInternal() {
        withBusyLock {
            val pending = currentPendingConflict()
            if (pending != null) {
                _events.value = Event.Conflict(pending)
                return@withBusyLock
            }
            val target = SyncTransportFactory.target(prefs)
            if (target == null) {
                _events.value = Event.Failed("Sync target is not configured")
                return@withBusyLock
            }
            val pulled = performPull(target, missingRemoteIsError = false)
            when (pulled) {
                is PullOutcome.Failed -> {
                    _events.value = Event.Failed(pulled.message)
                    return@withBusyLock
                }
                is PullOutcome.Conflict -> {
                    _events.value = Event.Conflict(pulled.pending)
                    // 挂起保护：冲突未裁决前不 push 覆盖远端。
                    return@withBusyLock
                }
                is PullOutcome.Applied, PullOutcome.NoRemote -> Unit
            }
            performPush(bypassWifiOnly = false)
        }
    }

    private fun reportPull(outcome: PullOutcome) {
        when (outcome) {
            is PullOutcome.Applied -> {
                if (currentPendingConflict() == null) _events.value = Event.Pulled(outcome.report)
            }
            is PullOutcome.Conflict -> _events.value = Event.Conflict(outcome.pending)
            is PullOutcome.NoRemote -> _events.value = Event.Failed("Remote snapshot missing")
            is PullOutcome.Failed -> {
                if (currentPendingConflict() == null) _events.value = Event.Failed(outcome.message)
            }
        }
    }

    // ── 内部：pull / push 执行体（调用方需持有 operationMutex） ─────────────

    private sealed interface PullOutcome {
        data class Applied(val report: SyncSnapshotBuilder.ApplyReport) : PullOutcome
        data class Conflict(val pending: PendingConflict) : PullOutcome
        data object NoRemote : PullOutcome
        data class Failed(val message: String) : PullOutcome
    }

    private fun decodeRemoteSnapshot(raw: ByteArray): SyncSnapshot {
        // 混淆快照带 magic header；旧明文快照照常解码（向后兼容）。
        val bytes = if (SyncObfuscation.isObfuscated(raw.toString(Charsets.UTF_8))) {
            SyncObfuscation.decode(raw, prefs.secret)
        } else {
            raw
        }
        return SyncSnapshotBuilder.decode(bytes)
    }

    private suspend fun performPull(target: SyncTarget?, missingRemoteIsError: Boolean): PullOutcome {
        if (target == null) return PullOutcome.Failed("Sync target is not configured")
        return withContext(Dispatchers.IO) {
            runCatching {
                val raw = SyncCoordinator.import(target)
                if (raw == null) {
                    return@runCatching if (missingRemoteIsError) {
                        PullOutcome.Failed("Remote snapshot missing")
                    } else {
                        PullOutcome.NoRemote
                    }
                }
                val snapshot = decodeRemoteSnapshot(raw)
                val trashed = LibraryPrefs(context).trashed()
                val plan = SyncMerge.planProgress(
                    local = SyncSnapshotBuilder.progressRows(db, progressPrefs, trashed),
                    remote = snapshot.progress,
                )
                if (!plan.isClean) {
                    val pending = PendingConflict(
                        snapshot = snapshot,
                        plan = plan,
                        titles = snapshot.books
                            .mapNotNull { b ->
                                b.name?.takeIf { it.isNotBlank() }?.let { b.bookKey to it }
                            }
                            .toMap(),
                    )
                    setPendingConflict(pending)
                    PullOutcome.Conflict(pending)
                } else {
                    val report = applySnapshotInternal(snapshot, plan.applyRemote)
                    PullOutcome.Applied(report)
                }
            }.getOrElse { e -> PullOutcome.Failed(e.message ?: "sync pull failed") }
        }
    }

    private suspend fun performPush(bypassWifiOnly: Boolean): Boolean {
        val settings = prefs.settings
        val network = networkProbe.current()
        if (bypassWifiOnly) {
            // 删除推送绕过 wifiOnly 与 autoSync，但仍要求有网络连接。
            if (network == SyncGate.NetworkKind.NONE) {
                if (currentPendingConflict() == null) _events.value = Event.BlockedByNetwork
                return false
            }
        } else if (!SyncGate.canUpload(settings, network)) {
            if (currentPendingConflict() == null) _events.value = Event.BlockedByNetwork
            return false
        }

        val result = withContext(Dispatchers.IO) {
            runCatching {
                val target = SyncTransportFactory.target(prefs)
                    ?: error("Sync target is not configured")
                val trashed = LibraryPrefs(context).trashed()
                val tombStore = tombstones
                val featureState = ReaderFeaturePrefs(context).load()
                val localSnapshot = SyncSnapshotBuilder.build(
                    db = db,
                    progress = progressPrefs,
                    settings = ReaderFeatureCodec.toMap(featureState),
                    trashedKeys = trashed,
                    tombstoneStore = tombStore,
                    statsProvider = { readLocalStatistics() },
                )

                // Push 前先合并远端（防整包盲写覆盖其他设备刚推的数据）。
                // 远端不存在 -> 直接上传本地；远端存在但无法解码 -> 抛错中止，
                // 绝不盲写覆盖可能完好的远端数据。
                val remoteRaw = SyncCoordinator.import(target)
                val merged: SyncSnapshot = if (remoteRaw == null) {
                    localSnapshot
                } else {
                    val remoteSnapshot = decodeRemoteSnapshot(remoteRaw)
                    SyncSnapshotBuilder.mergeSnapshots(
                        local = localSnapshot,
                        remote = remoteSnapshot,
                        localNoteUpdatedAt = tombStore.noteUpdatedAt(),
                        localBookmarkUpdatedAt = tombStore.bookmarkUpdatedAt(),
                        localNoteTombstones = tombStore.noteTombstones(),
                        localBookmarkTombstones = tombStore.bookmarkTombstones(),
                        trashedBookKeys = trashed,
                        unknownTombstoneAt = System.currentTimeMillis(),
                    ).snapshot
                }

                // 把合并结果 apply 回本地，让本机也获得远端较新的笔记/删除。
                // 冲突挂起期间不改写本地进度位置（进度行传空列表）。
                val rowsForLocal = if (currentPendingConflict() == null) merged.progress else emptyList()
                SyncSnapshotBuilder.apply(
                    db = db,
                    snapshot = merged,
                    progress = progressPrefs,
                    rows = rowsForLocal,
                    now = System.currentTimeMillis(),
                    tombstoneStore = tombStore,
                    applySettings = { applyRemoteSettings(it) },
                    statsWriter = { writeRemoteStatistics(it) },
                )

                var bytes = SyncSnapshotBuilder.encode(merged)
                if (settings.encryptBeforeUpload) {
                    bytes = SyncObfuscation.encode(bytes, prefs.secret)
                }
                SyncCoordinator.export(target, bytes)
            }
        }
        return result.fold(
            onSuccess = {
                _lastPushAt.value = System.currentTimeMillis()
                val pending = currentPendingConflict()
                if (pending != null) {
                    // 不把未裁决的冲突弹窗抢走。
                    _events.value = Event.Conflict(pending)
                } else {
                    _events.value = Event.Pushed(_lastPushAt.value)
                }
                true
            },
            onFailure = { e ->
                _events.value = Event.Failed(e.message ?: "sync push failed")
                false
            },
        )
    }

    private suspend fun applySnapshotInternal(
        snapshot: SyncSnapshot,
        progressRows: List<com.koodoreader.core.sync.ProgressSnapshot>,
    ): SyncSnapshotBuilder.ApplyReport =
        SyncSnapshotBuilder.apply(
            db = db,
            snapshot = snapshot,
            progress = progressPrefs,
            rows = progressRows,
            tombstoneStore = tombstones,
            applySettings = { applyRemoteSettings(it) },
            statsWriter = { writeRemoteStatistics(it) },
        )

    private fun applyRemoteSettings(remote: Map<String, String>) {
        if (remote.isEmpty()) return
        runCatching {
            val store = ReaderFeaturePrefs(context)
            val current = ReaderFeatureCodec.toMap(store.load())
            val merged = SyncSnapshotBuilder.mergeReaderSettings(current, remote, ReaderFeaturePrefs.KEYS)
            store.save(ReaderFeatureCodec.fromMap(merged))
        }
    }

    private suspend fun readLocalStatistics(): List<ReadingSessionSnapshot> =
        withContext(Dispatchers.IO) {
            runCatching {
                val rows = StatsDatabase.get(context.applicationContext).readingSessionDao().loadAll()
                rows.map { r -> ReadingSessionSnapshot(r.key, r.bookKey, r.day, r.seconds.coerceAtLeast(0L)) }
            }.getOrDefault(emptyList())
        }

    /**
     * Idempotent stats merge: only rows whose primary `key` is absent locally are
     * inserted (and DAO `upsertAll` uses REPLACE on the `key` primary key anyway),
     * so re-pulling never doubles reading seconds. Local `startMillis`/`endMillis`
     * of existing rows are never overwritten.
     */
    private suspend fun writeRemoteStatistics(remote: List<ReadingSessionSnapshot>): Int =
        withContext(Dispatchers.IO) {
            val dao = StatsDatabase.get(context.applicationContext).readingSessionDao()
            val existing = HashSet<String>(dao.loadAll().map { it.key })
            val fresh = SyncSnapshotBuilder.mergeSessionSnapshots(existing, remote)
            if (fresh.isNotEmpty()) {
                dao.upsertAll(
                    fresh.map { s ->
                        val dayStart = runCatching { IsoDay.parse(s.day).epochDay * 86_400_000L }.getOrDefault(0L)
                        ReadingSessionEntity(
                            key = s.key,
                            bookKey = s.bookKey,
                            day = s.day,
                            startMillis = dayStart,
                            endMillis = dayStart + s.seconds.coerceAtLeast(0L) * 1000L,
                            seconds = s.seconds.coerceAtLeast(0L),
                            words = 0L,
                            cfi = null,
                        )
                    },
                )
            }
            fresh.size
        }

    private fun currentPendingConflict(): PendingConflict? = synchronized(pendingLock) { pendingConflict }

    private fun setPendingConflict(value: PendingConflict?) {
        synchronized(pendingLock) { pendingConflict = value }
    }

    companion object {
        /** 翻页防抖：连续翻页只在停顿 3 秒后上传一次。 */
        const val DEBOUNCE_MS = 3_000L
    }
}

/**
 * 进程级持有者：书架（打开书）、阅读器（进度变化/关闭书）、备份页（手动同步
 * 与冲突弹窗）必须共享同一个 [SyncAutoController]，否则轮询与 busy 状态会
 * 各自为政。Application onCreate 时 [attach] 一次；各入口直接 [get]。
 */
object SyncAutoHolder {

    @Volatile
    private var controller: SyncAutoController? = null

    fun attach(app: Context, scope: kotlinx.coroutines.CoroutineScope): SyncAutoController =
        controller ?: synchronized(this) {
            controller ?: SyncAutoController(
                context = app.applicationContext,
                db = com.koodoreader.core.data.KoodoDatabaseProvider.get(app),
                progressPrefs = ReaderProgressPrefs(app),
                prefs = SyncPrefs(app),
                scope = scope,
                networkProbe = SyncGate.defaultProbe(app),
            ).also { controller = it }
        }

    /** 已 attach 时返回实例；否则 lazily 创建并绑定一个自带的作用域。 */
    fun get(app: Context): SyncAutoController =
        controller ?: synchronized(this) {
            controller ?: SyncAutoController(
                context = app.applicationContext,
                db = com.koodoreader.core.data.KoodoDatabaseProvider.get(app),
                progressPrefs = ReaderProgressPrefs(app),
                prefs = SyncPrefs(app),
                scope = kotlinx.coroutines.CoroutineScope(
                    kotlinx.coroutines.Dispatchers.Default + kotlinx.coroutines.SupervisorJob(),
                ),
                networkProbe = SyncGate.defaultProbe(app),
            ).also { controller = it }
        }
}
