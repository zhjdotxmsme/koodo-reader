package com.koodoreader.reader.pageengine

import com.koodoreader.engine.layout.page.ReadingPosition
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * 内存中的 [ProgressRepository] 实现。
 *
 * 模块⑥测试与预览使用；模块⑦会替换为持久化实现。所有操作都在内存完成，
 * 不引入 IO 延迟，因此也适合 Compose Preview。
 */
class InMemoryProgressRepository : ProgressRepository {

    private val store = mutableMapOf<String, ReadingPosition>()
    private val flows = mutableMapOf<String, MutableStateFlow<ReadingPosition?>>()

    override suspend fun load(bookId: String): ReadingPosition? = store[bookId]

    override suspend fun save(bookId: String, position: ReadingPosition) {
        store[bookId] = position
        flowFor(bookId).value = position
    }

    override fun flow(bookId: String): Flow<ReadingPosition?> = flowFor(bookId)

    override suspend fun delete(bookId: String) {
        store.remove(bookId)
        flowFor(bookId).value = null
    }

    private fun flowFor(bookId: String): MutableStateFlow<ReadingPosition?> =
        flows.getOrPut(bookId) { MutableStateFlow(store[bookId]) }
}
