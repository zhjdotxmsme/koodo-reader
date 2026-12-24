package com.koodoreader.reader.reader

import com.koodoreader.core.data.dao.BookmarkDao
import com.koodoreader.core.data.dao.NoteDao
import com.koodoreader.core.data.entity.BookmarkEntity
import com.koodoreader.core.data.entity.NoteEntity
import com.koodoreader.engine.layout.reader.ChapterLoader
import com.koodoreader.engine.layout.reader.TextLocation
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Persists text anchors to Room `notes` (desktop-compatible CFI column) and
 * bookmarks to Room `bookmarks`.
 */
class RoomNoteAnnotationStore(
    private val bookKey: String,
    private val loader: ChapterLoader,
    private val noteDao: NoteDao,
    private val scope: CoroutineScope,
    private val bookmarkDao: BookmarkDao,
) : AnnotationStore {

    /** In-memory snapshot for synchronous [isHighlighted] checks (no runBlocking on UI thread). */
    private val notesSnapshot: StateFlow<List<NoteEntity>> = noteDao.observeForBook(bookKey)
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    override fun saveHighlight(bookKey: String, location: TextLocation, color: Long) {
        if (bookKey != this.bookKey) return
        persist(location, excerpt = ChapterLoaderProgress.excerptAt(loader, location), notes = "", color = color)
    }

    override fun saveNote(bookKey: String, location: TextLocation, text: String, color: Long) {
        if (bookKey != this.bookKey) return
        persist(
            location,
            excerpt = ChapterLoaderProgress.excerptAt(loader, location),
            notes = text,
            color = color,
        )
    }

    override fun addBookmark(bookKey: String, location: TextLocation, label: String) {
        if (bookKey != this.bookKey) return
        val chapterLabel = ChapterLoaderProgress.chapterBarLabel(loader, location.chapterId)
            .substringAfter("· ", "")
            .ifBlank { location.chapterId }
        val cfi = ChapterLoaderProgress.cfiForLocation(loader, location)
        val percentage = ChapterLoaderProgress.progressFraction(loader, location).toString()
        scope.launch {
            bookmarkDao.upsert(
                BookmarkEntity(
                    key = System.currentTimeMillis().toString(),
                    bookKey = bookKey,
                    cfi = cfi,
                    label = label.trim().ifBlank { null },
                    percentage = percentage,
                    chapter = chapterLabel,
                ),
            )
        }
    }

    /**
     * Whether the selection already carries a highlight row (empty `notes`).
     * Reads the cached StateFlow snapshot — never blocks the main thread.
     */
    override fun isHighlighted(bookKey: String, location: TextLocation): Boolean {
        if (bookKey != this.bookKey) return false
        val selectionCfi = ChapterLoaderProgress.cfiRangeForLocation(loader, location) ?: return false
        return notesSnapshot.value.any { entity ->
            if (!entity.notes.isNullOrBlank()) return@any false
            val stored = entity.cfi ?: return@any false
            stored == selectionCfi || NativeHighlightMatcher.matches(selectionCfi, stored)
        }
    }

    private fun persist(
        location: TextLocation,
        excerpt: String,
        notes: String,
        color: Long?,
    ) {
        val cfi = if (color == null) {
            ChapterLoaderProgress.cfiForLocation(loader, location)
        } else {
            ChapterLoaderProgress.cfiRangeForLocation(loader, location)
        } ?: return
        val chapterIdx = loader.descriptors().indexOfFirst { it.id == location.chapterId }.coerceAtLeast(0)
        val chapterLabel = ChapterLoaderProgress.chapterBarLabel(loader, location.chapterId)
            .substringAfter("· ", "")
            .ifBlank { location.chapterId }
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val percentage = ChapterLoaderProgress.progressFraction(loader, location).toString()
        val existing = notesSnapshot.value.firstOrNull { row ->
            val stored = row.cfi
            stored != null && (
                stored == cfi ||
                    NativeHighlightMatcher.matches(cfi, stored) ||
                    NativeHighlightMatcher.matches(stored, cfi)
                )
        }
        val entity = if (existing != null) {
            existing.copy(
                notes = if (notes.isNotEmpty()) notes else existing.notes,
                color = color ?: existing.color,
                date = existing.date ?: today,
                percentage = percentage,
                chapter = chapterLabel,
                chapterIndex = chapterIdx.toLong(),
                text = existing.text?.takeIf { it.isNotBlank() } ?: excerpt,
            )
        } else {
            NoteEntity(
                key = System.currentTimeMillis().toString(),
                bookKey = bookKey,
                date = today,
                chapter = chapterLabel,
                chapterIndex = chapterIdx.toLong(),
                text = excerpt,
                cfi = cfi,
                notes = notes,
                percentage = percentage,
                color = color,
            )
        }
        scope.launch { noteDao.upsert(entity) }
    }
}
