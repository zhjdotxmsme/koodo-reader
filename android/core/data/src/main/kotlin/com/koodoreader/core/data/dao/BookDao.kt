package com.koodoreader.core.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.koodoreader.core.data.entity.BookEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface BookDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(book: BookEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(books: List<BookEntity>)

    @Query("SELECT * FROM books")
    fun observeAll(): Flow<List<BookEntity>>

    @Query("SELECT * FROM books WHERE `key` = :key")
    suspend fun getByKey(key: String): BookEntity?

    @Query("SELECT * FROM books WHERE md5 = :md5")
    suspend fun getByMd5(md5: String): List<BookEntity>

    @Query("DELETE FROM books WHERE `key` = :key")
    suspend fun deleteByKey(key: String)

    @Query("SELECT COUNT(*) FROM books")
    suspend fun count(): Long

    /** 全部私密书的 key（P1-7：统计过滤 / 备份排除用）。 */
    @Query("SELECT `key` FROM books WHERE is_private = 1")
    suspend fun privateKeys(): List<String>

    /** 私密标记切换。 */
    @Query("UPDATE books SET is_private = :isPrivate WHERE `key` = :key")
    suspend fun setPrivate(key: String, isPrivate: Boolean)
}
