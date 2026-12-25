package com.koodoreader.reader.reader

import com.koodoreader.core.data.dao.BookmarkDao
import com.koodoreader.core.data.dao.NoteDao
import com.koodoreader.core.data.entity.BookmarkEntity
import com.koodoreader.core.data.entity.NoteEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

/**
 * Per-book annotation CRUD over the existing Room DAOs (no parallel store).
 * Edits copy the entity so the CFI/range link and creation payload survive.
 */
class BookAnnotationsViewModel(
    private val noteDao: NoteDao,
    private val bookmarkDao: BookmarkDao,
    private val bookKey: String,
    scope: CoroutineScope,
    private val onDeletedNoteKeys: (Collection<String>) -> Unit = {},
    private val onDeletedBookmarkKeys: (Collection<String>) -> Unit = {},
) {
    val notes: StateFlow<List<NoteEntity>> = noteDao.observeForBook(bookKey)
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
    val bookmarks: StateFlow<List<BookmarkEntity>> = bookmarkDao.observeForBook(bookKey)
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    suspend fun editNote(noteKey: String, content: String): NoteEntity {
        val existing = noteDao.getByKey(noteKey)
            ?: throw NoSuchElementException("note $noteKey not found")
        val updated = existing.copy(notes = content.trim())
        noteDao.upsert(updated)
        return updated
    }

    suspend fun changeHighlightColor(noteKey: String, color: Long): NoteEntity {
        val existing = noteDao.getByKey(noteKey)
            ?: throw NoSuchElementException("note $noteKey not found")
        val updated = existing.copy(color = color)
        noteDao.upsert(updated)
        return updated
    }

    /** Standalone note, or linked to a highlight position when [cfi] is given. */
    suspend fun addNote(
        content: String,
        excerpt: String = "",
        chapter: String? = null,
        cfi: String? = null,
        color: Long? = null,
        chapterIndex: Long? = null,
        percentage: String? = null,
    ): NoteEntity {
        val entity = NoteEntity(
            key = nextRowKey(),
            bookKey = bookKey,
            date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()),
            chapter = chapter,
            chapterIndex = chapterIndex,
            text = excerpt,
            cfi = cfi,
            notes = content.trim(),
            percentage = percentage,
            color = color,
        )
        noteDao.upsert(entity)
        return entity
    }

    suspend fun deleteNote(noteKey: String) {
        noteDao.deleteByKey(noteKey)
        onDeletedNoteKeys(listOf(noteKey))
    }

    suspend fun deleteBookmark(key: String) {
        bookmarkDao.deleteByKey(key)
        onDeletedBookmarkKeys(listOf(key))
    }

    private companion object {
        val keySeq = java.util.concurrent.atomic.AtomicLong(0L)

        /** Strictly increasing numeric string keys so same-millisecond inserts never REPLACE each other. */
        fun nextRowKey(): String {
            val base = System.currentTimeMillis() * 1000L
            return keySeq.getAndUpdate { prev -> maxOf(prev + 1L, base) }.toString()
        }
    }
}
