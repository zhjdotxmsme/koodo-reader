package com.koodoreader.reader.pageengine

import com.koodoreader.engine.layout.page.ReadingPosition
import kotlinx.coroutines.flow.Flow

/**
 * 阅读进度持久化抽象。
 *
 * 模块⑦将提供基于 SharedPreferences/DataStore 的真正实现；模块⑥的 [ReaderView]
 * 只依赖此接口，所以两边可以独立演进。
 */
interface ProgressRepository {

    /** 加载某本书的最后阅读位置；从未读过返回 null。 */
    suspend fun load(bookId: String): ReadingPosition?

    /** 保存阅读位置。 */
    suspend fun save(bookId: String, position: ReadingPosition)

    /** 观察某本书的位置变化。 */
    fun flow(bookId: String): Flow<ReadingPosition?>

    /** 删除某本书的进度（删除书籍时调用）。 */
    suspend fun delete(bookId: String)
}
