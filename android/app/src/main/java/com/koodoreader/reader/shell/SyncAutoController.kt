package com.koodoreader.reader.shell

import android.content.Context
import com.koodoreader.core.data.KoodoDatabase
import com.koodoreader.core.sync.ProgressChoice
import com.koodoreader.core.sync.ProgressMergePlan
import com.koodoreader.core.sync.SyncCoordinator
import com.koodoreader.core.sync.SyncMerge
import com.koodoreader.core.sync.SyncObfuscation
import com.koodoreader.core.sync.SyncSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 自动同步策略层的执行体（P1-5 清单 [1][2][4][5][6]）。
 *
 * 决策与 IO 分离：调度/闸门逻辑可由 JVM 测试注入 [SyncGate.NetworkProbe]
 * 假探针验证；真实 IO 走 [SyncTransportFactory] + core:sync。
 *
 *  - **时机**（规格第 2 条）：打开书 → 拉取云端进度；关闭书 / 进度变化 →
 *    上传（仅 autoSync 开启时）；再叠加 [SyncSettings.intervalMinutesSafe]
 *    间隔轮询（[startPolling]）。
 *  - **仅 Wi-Fi**（第 4 条）：每次 push 前过 [SyncGate.canUpload]；
 *    pull 不限网络。
 *  - **删除**（第 3 条）：[onBooksDeleted] 不看 autoSync 开关，立即上传。
 *  - **混淆**（第 5 条）：push 时 `encryptBeforeUpload` 开启则快照先过
 *    SyncObfuscation；pull 侧按 magic header 自适应解码，新旧快照都能读。
 *  - **书籍文件不上传**（全局约束）：快照只含元数据/进度/笔记/书签/设置/
 *    统计，由 [SyncSnapshotBuilder] 的结构保证。
 *
 * 冲突暂停：pull 命中无法自动裁决的进度分歧时，快照与合并计划存放在
 * [pendingConflict]，UI 弹手动选择后调 [resolveConflicts]（复用备份页
 * SyncConflictDialog 的语义）。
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

        /** 拉取完成但有需手选的冲突。 */
        data class Conflict(val pending: PendingConflict) : Event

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

    private var pollJob: Job? = null
    private var debounceJob: Job? = null
    private var pendingConflict: PendingConflict? = null

    // ── 触发时机（规格第 2 条） ────────────────────────────────────────────

    /** 打开书 → 拉取云端进度（pull 不受 wifiOnly 限制）。 */
    fun onBookOpened() {
        if (!prefs.settings.autoSync) return
        scope.launch { pull() }
    }

    /** 关闭书 → 上传进度。 */
    fun onBookClosed() {
        if (!prefs.settings.autoSync) return
        scope.launch { push(reason = "book-closed") }
    }

    /** 进度变化 → 实时上传（自动同步开启时；3s 防抖）。 */
    fun onProgressChanged() {
        if (!prefs.settings.autoSync) return
        if (debounceJob?.isActive == true) return
        debounceJob = scope.launch {
            delay(DEBOUNCE_MS)
            push(reason = "progress-changed")
        }
    }

    /** 删除书 → 无论自动同步是否开启，立即同步到云端（规格第 3 条）。 */
    fun onBooksDeleted() {
        scope.launch { push(reason = "deletion", allowOnCellular = true) }
    }

    /** 开启自动同步时启动间隔轮询；关闭时停止。设置变更/启动时调用。 */
    fun startPolling() {
        stopPolling()
        val settings = prefs.settings
        if (!settings.autoSync) return
        pollJob = scope.launch {
            while (true) {
                delay(settings.intervalMinutesSafe * 60_000L)
                pull()
                push(reason = "interval")
            }
        }
    }

    fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    // ── 手动同步（首页/书架/阅读器标题栏按钮） ────────────────────────────

    /** 手动「上传」：与自动 push 同一条闸门与加密路径（不要求 autoSync 开启）。 */
    fun pushNow() {
        scope.launch { push(reason = "manual") }
    }

    /** 手动「下载」：pull 不受 wifiOnly 限制。 */
    fun pullNow() {
        scope.launch { pull() }
    }

    // ── 冲突裁决 ───────────────────────────────────────────────────────────

    /** 冲突弹窗确认：按用户选择应用远端行。 */
    fun resolveConflicts(choices: Map<String, ProgressChoice>) {
        val pending = pendingConflict ?: return
        pendingConflict = null
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val rows = SyncMerge.resolvedRows(pending.plan, choices)
                    SyncSnapshotBuilder.apply(db, pending.snapshot, progressPrefs, rows)
                }
            }.onSuccess { _events.value = Event.Pulled(it) }
                .onFailure { _events.value = Event.Failed(it.message ?: "sync apply failed") }
        }
    }

    /** 冲突弹窗取消：丢弃挂起的拉取，保持本地进度。 */
    fun cancelConflictResolution() {
        pendingConflict = null
        _events.value = Event.Idle
    }

    // ── 内部 ───────────────────────────────────────────────────────────────

    private suspend fun push(reason: String, allowOnCellular: Boolean = false) {
        if (_busy.value) return
        val settings = prefs.settings
        val network = networkProbe.current()
        if (!SyncGate.canUpload(settings, network)) {
            // 删除触发的 push 可越过「仅 Wi-Fi」（规格第 3 条），但仍不能在
            // 无网时白跑；蜂窝允许 —— 删除是显式用户动作，比流量偏好更具体。
            if (!allowOnCellular || network == SyncGate.NetworkKind.NONE) {
                _events.value = Event.BlockedByNetwork
                return
            }
        }
        if (!_busy.compareAndSet(expect = false, update = true)) return
        try {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val target = SyncTransportFactory.target(prefs)
                        ?: error("Sync target is not configured")
                    val featureState = ReaderFeaturePrefs(context).load()
                    val snapshot = SyncSnapshotBuilder.build(
                        db,
                        progressPrefs,
                        ReaderFeatureCodec.toMap(featureState),
                    )
                    var bytes = SyncSnapshotBuilder.encode(snapshot)
                    if (settings.encryptBeforeUpload) {
                        bytes = SyncObfuscation.encode(bytes, prefs.secret)
                    }
                    SyncCoordinator.export(target, bytes)
                }
            }
            result
                .onSuccess {
                    _lastPushAt.value = System.currentTimeMillis()
                    _events.value = Event.Pushed(_lastPushAt.value)
                }
                .onFailure { _events.value = Event.Failed(it.message ?: "sync push failed") }
        } finally {
            _busy.value = false
        }
    }

    private suspend fun pull() {
        if (!_busy.compareAndSet(expect = false, update = true)) return
        try {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val target = SyncTransportFactory.target(prefs)
                        ?: error("Sync target is not configured")
                    val raw = SyncCoordinator.import(target)
                        ?: error("Remote snapshot missing")
                    // 混淆快照带 magic header；旧明文快照照常解码（向后兼容）。
                    val bytes = if (SyncObfuscation.isObfuscated(raw.toString(Charsets.UTF_8))) {
                        SyncObfuscation.decode(raw, prefs.secret)
                    } else {
                        raw
                    }
                    val snapshot = SyncSnapshotBuilder.decode(bytes)
                    val plan = SyncMerge.planProgress(
                        local = SyncSnapshotBuilder.progressRows(db, progressPrefs),
                        remote = snapshot.progress,
                    )
                    if (plan.isClean) {
                        val report = SyncSnapshotBuilder.apply(
                            db, snapshot, progressPrefs, plan.applyRemote,
                        )
                        null to report
                    } else {
                        val pending = PendingConflict(
                            snapshot = snapshot,
                            plan = plan,
                            titles = snapshot.books
                                .mapNotNull { b ->
                                    b.name?.takeIf { it.isNotBlank() }?.let { b.bookKey to it }
                                }
                                .toMap(),
                        )
                        pendingConflict = pending
                        pending to null
                    }
                }
            }
            result
                .onSuccess { (pending, report) ->
                    when {
                        pending != null -> _events.value = Event.Conflict(pending)
                        report != null -> _events.value = Event.Pulled(report)
                    }
                }
                .onFailure { _events.value = Event.Failed(it.message ?: "sync pull failed") }
        } finally {
            _busy.value = false
        }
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
