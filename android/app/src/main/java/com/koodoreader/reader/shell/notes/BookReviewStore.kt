package com.koodoreader.reader.shell.notes

import android.content.Context
import com.koodoreader.core.data.KoodoDatabaseProvider
import com.koodoreader.core.data.dao.NoteDao
import com.koodoreader.core.data.entity.NoteEntity
import com.koodoreader.reader.shell.NoteTags
import com.koodoreader.reader.shell.org.BookOrgStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Visible tag marking the one canonical book-review note of a book. */
const val BOOK_REVIEW_TAG: String = "书评"
const val BOOK_REVIEW_CHAPTER: String = "书评"

/** True when this notes-table row is the book's tagged review note. */
fun isBookReviewNote(entity: NoteEntity): Boolean =
    BOOK_REVIEW_TAG in NoteTags.parse(entity.tag)

/** Pure predicate on NoteEntity: text excerpt blank + non-blank thought body. */
fun isStandaloneReviewEntity(entity: NoteEntity): Boolean =
    entity.text.isNullOrBlank() && !entity.notes.isNullOrBlank()

/**
 * Pure NoteEntity construction/update for a book review.
 *
 * Room `notes` stores the excerpt in `text` and the thought body in `notes`
 * (see `AnnotationCodec.noteRowToAnnotation`). Keeping `text = ""` and putting
 * the review body in `notes` makes `NoteKindSemantics.isStandaloneThought`
 * true once mapped to `NoteListItem`. Updating reuses the existing row `key`
 * and merges existing user tags with `"书评"` so no duplicate row is created.
 */
fun buildBookReviewEntity(
    existing: NoteEntity?,
    bookKey: String,
    reviewText: String,
    newKey: String,
    dateText: String,
): NoteEntity {
    val clean = reviewText.trim()
    val mergedTags = ((existing?.let { NoteTags.parse(it.tag) } ?: emptyList()) + BOOK_REVIEW_TAG)
        .distinct()
        .filter { it.isNotEmpty() }
    return if (existing != null) {
        existing.copy(
            bookKey = bookKey,
            text = "",
            notes = clean,
            chapter = BOOK_REVIEW_CHAPTER,
            tag = NoteTags.serialize(mergedTags),
            cfi = null,
            range = null,
        )
    } else {
        NoteEntity(
            key = newKey,
            bookKey = bookKey,
            date = dateText,
            chapter = BOOK_REVIEW_CHAPTER,
            chapterIndex = null,
            text = "",
            cfi = null,
            range = null,
            notes = clean,
            percentage = "0",
            color = null,
            tag = NoteTags.serialize(mergedTags),
        )
    }
}

internal fun formatReviewDate(nowMillis: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(nowMillis))

private suspend fun nextReviewRowKey(noteDao: NoteDao, nowMillis: Long = System.currentTimeMillis()): String {
    var candidate = nowMillis
    while (noteDao.getByKey(candidate.toString()) != null) {
        candidate++
    }
    return candidate.toString()
}

/**
 * Saves a book's star rating (1..5, 0 clears) into [BookOrgStore] and keeps at
 * most one `"书评"` tagged standalone-thought note in Room `notes`.
 *
 * - Non-blank [reviewText]: updates the first existing review row (same key) or
 *   inserts a new one, removing any legacy duplicate review rows.
 * - Blank [reviewText]: removes review note rows (so clearing a review in the
 *   editor does not resurrect old text), while still applying the star rating.
 *
 * Returns true when persistence succeeded.
 */
suspend fun saveBookReview(
    context: Context,
    bookKey: String,
    stars: Int,
    reviewText: String,
    orgStore: BookOrgStore,
): Boolean {
    if (bookKey.isBlank()) return false
    val clean = reviewText.trim()
    try {
        orgStore.setBookRating(bookKey, stars)
        return withContext(Dispatchers.IO) {
            val noteDao = KoodoDatabaseProvider.get(context.applicationContext).noteDao()
            val rows = noteDao.observeForBook(bookKey).first()
            val reviewRows = rows.filter { isBookReviewNote(it) }
            if (clean.isNotEmpty()) {
                val existing = reviewRows.minByOrNull { it.key }
                val entity = buildBookReviewEntity(
                    existing = existing,
                    bookKey = bookKey,
                    reviewText = clean,
                    newKey = existing?.key ?: nextReviewRowKey(noteDao),
                    dateText = existing?.date?.takeIf { it.isNotBlank() } ?: formatReviewDate(System.currentTimeMillis()),
                )
                noteDao.upsert(entity)
                reviewRows.filter { it.key != entity.key }.forEach { noteDao.deleteByKey(it.key) }
            } else {
                reviewRows.forEach { noteDao.deleteByKey(it.key) }
            }
            true
        }
    } catch (t: Throwable) {
        if (t is CancellationException) throw t
        return false
    }
}

/**
 * Loads `(stars, reviewText)` for a book: rating from the shared
 * [BookOrgStore] singleton and text from the first `"书评"` tagged note row.
 */
suspend fun loadBookReview(context: Context, bookKey: String): Pair<Int, String> {
    val appContext = context.applicationContext
    val stars = BookOrgStore.get(appContext).snapshot.value.bookRatings[bookKey] ?: 0
    if (bookKey.isBlank()) return stars to ""
    val text = withContext(Dispatchers.IO) {
        runCatching {
            KoodoDatabaseProvider.get(appContext).noteDao()
                .observeForBook(bookKey).first()
                .firstOrNull { isBookReviewNote(it) }
                ?.notes.orEmpty()
        }.getOrDefault("")
    }
    return stars to text
}
