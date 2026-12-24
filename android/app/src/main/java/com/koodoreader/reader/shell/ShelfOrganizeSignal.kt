package com.koodoreader.reader.shell

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** 跨 Tab 请求书架进入多选/整理模式（如「我的 → 书架整理」）。 */
object ShelfOrganizeSignal {
    private val _pending = MutableStateFlow(false)
    val pending: StateFlow<Boolean> = _pending

    fun request() { _pending.value = true }
    fun consume() { _pending.value = false }
}

/**
 * 跨页请求书架预置阅读状态筛选（如首页「想读 ›」「即将读完 ›」）。
 * value 为 [org.ShelfBookStatus] 的 key（`WANT_TO_READ` / `READING` 等）。
 */
object ShelfStatusFilterSignal {
    private val _statusKey = MutableStateFlow<String?>(null)
    val statusKey: StateFlow<String?> = _statusKey

    fun request(statusKey: String) { _statusKey.value = statusKey }
    fun consume() { _statusKey.value = null }
}
