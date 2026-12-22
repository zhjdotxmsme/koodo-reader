package com.koodoreader.reader.pageengine

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * 获取与当前上下文关联的单例 [ProgressRepository]（DataStore 实现）。
 *
 * 该 Composable 只负责缓存实例；真正的初始化延迟到首次调用
 * [ProgressRepositoryStore.get]。
 */
@Composable
fun rememberProgressRepository(
    context: Context = LocalContext.current,
): ProgressRepository = remember {
    ProgressRepositoryStore.get(context)
}
