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

/** Visible tag marking the canonical book-review note row of a book. */
const val BOOK_REVIEW_TAG: String = "书评"
const val BOOK_REVIEW_CHAPTER: String = "书评"

/**
 * True only for a standalone book-review row: carries `"书评"` tag AND has
 * neither an excerpt (`text`) nor a position (`cfi`). A highlight or underline
 * that happens to carry the tag must never be mistaken for a review row (or be
 * overwritten/cleared as one).
 */
fun isBookReviewNote(entity: NoteEntity): Boolean =
    BOOK_REVIEW_TAG in NoteTags.parse(entity.tag) &&
        entity.text.isNullOrBlank() &&
        entity.cfi.isNullOrBlank()

/** Pure predicate on NoteEntity: text excerpt blank + non-blank thought body. */
fun isStandaloneReviewEntity(entity: NoteEntity): Boolean =
    entity.text.isNullOrBlank() && entity.cfi.isNullOrBlank() && !entity.notes.isNullOrBlank()

/** Whether [entity] is safe for this store to use as an update base (no excerpt, no CFI). */
internal fun isSafeReviewBase(entity: NoteEntity?): Boolean =
    entity != null && entity.text.isNullOrBlank() && entity.cfi.isNullOrBlank()

/**
 * Deterministic canonical review row selection shared by [loadBookReview] and
 * [saveBookReview] so an open-then-save round trip edits the exact same row.
 * Prefers rows with a non-blank review body, then stable key order. Rows with an
 * excerpt or CFI are never eligible.
 */
internal fun selectCanonicalReviewRow(rows: List<NoteEntity>): NoteEntity? =
    rows.asSequence()
        .filter { isBookReviewNote(it) }
        .sortedWith(
            compareBy<NoteEntity>(
                { it.notes.isNullOrBlank() },
                { it.key.toLongOrNull() ?: Long.MAX_VALUE },
                { it.key },
            ),
        )
        .firstOrNull()

/**
 * Pure NoteEntity construction/update for a book review.
 *
 * Room `notes` stores the excerpt in `text` and the thought body in `notes`.
 * Review rows keep `text = ""`, `cfi = null`, `range = null` and the review body
 * in `notes`. If [existing] is null OR carries any excerpt (`text`) or `cfi`
 * (i.e. is actually a highlight/underline), a brand-new row with [newKey] is
 * constructed instead — never copy-and-clear a real annotation row.
 */
fun buildBookReviewEntity(
    existing: NoteEntity?,
    bookKey: String,
    reviewText: String,
    newKey: String,
    dateText: String,
): NoteEntity {
    val clean = reviewText.trim()
    val safeExisting = existing?.takeIf { isSafeReviewBase(it) }
    val mergedTags = ((safeExisting?.let { NoteTags.parse(it.tag) } ?: emptyList()) + BOOK_REVIEW_TAG)
        .distinct()
        .filter { it.isNotEmpty() }
    return if (safeExisting != null) {
        safeExisting.copy(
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
 * Saves a book's star rating (1..5, 0 clears) into [BookOrgStore] and updates
 * the targeted standalone book-review note in Room `notes`.
 *
 * Data-protection guarantees:
 * - NEVER physically deletes any `notes` row (no `deleteByKey`), and never
 *   touches rows with an excerpt (`text`) or `cfi`.
 * - When [reviewRowKey] is supplied, updates exactly that row (if it is a valid
 *   excerpt-less review row of [bookKey]); otherwise updates the canonical
 *   review row chosen by [selectCanonicalReviewRow] (same row [loadBookReview]
 *   returns), or inserts a fresh row when none exists.
 * - Blank [reviewText] clears ONLY the single target review row's body in place
 *   (keeps its key and `"书评"` tag), while still applying the star rating.
 *
 * Returns true when persistence succeeded.
 */
suspend fun saveBookReview(
    context: Context,
    bookKey: String,
    stars: Int,
    reviewText: String,
    orgStore: BookOrgStore,
    reviewRowKey: String? = null,
): Boolean {
    if (bookKey.isBlank()) return false
    val clean = reviewText.trim()
    try {
        orgStore.setBookRating(bookKey, stars)
        return withContext(Dispatchers.IO) {
            val noteDao = KoodoDatabaseProvider.get(context.applicationContext).noteDao()
            val rows = noteDao.observeForBook(bookKey).first()
            val target = if (reviewRowKey != null) {
                rows.firstOrNull { it.key == reviewRowKey && it.bookKey == bookKey && isBookReviewNote(it) }
                    ?: selectCanonicalReviewRow(rows)
            } else {
                selectCanonicalReviewRow(rows)
            }
            val existingForUpdate = target?.takeIf { isSafeReviewBase(it) && it.bookKey == bookKey }
            if (clean.isNotEmpty() || existingForUpdate != null) {
                val entity = buildBookReviewEntity(
                    existing = existingForUpdate,
                    bookKey = bookKey,
                    reviewText = clean,
                    newKey = existingForUpdate?.key ?: nextReviewRowKey(noteDao),
                    dateText = existingForUpdate?.date?.takeIf { it.isNotBlank() }
                        ?: formatReviewDate(System.currentTimeMillis()),
                )
                noteDao.upsert(entity)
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
 * [BookOrgStore] singleton and text from the canonical `"书评"` review row
 * (same [selectCanonicalReviewRow] used by [saveBookReview]).
 */
suspend fun loadBookReview(context: Context, bookKey: String): Pair<Int, String> {
    val appContext = context.applicationContext
    val stars = BookOrgStore.get(appContext).snapshot.value.bookRatings[bookKey] ?: 0
    if (bookKey.isBlank()) return stars to ""
    val text = withContext(Dispatchers.IO) {
        runCatching {
            val rows = KoodoDatabaseProvider.get(appContext).noteDao()
                .observeForBook(bookKey).first()
            selectCanonicalReviewRow(rows)?.notes.orEmpty()
        }.getOrDefault("")
    }
    return stars to text
}
