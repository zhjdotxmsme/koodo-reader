package com.koodoreader.core.importer

/**
 * A book as the rest of the app reasons about it.
 *
 * ## Why this exists next to [BookRecord]
 *
 * [BookRecord] is a **row**: its field names are the desktop `books` table
 * columns, frozen by `schema.lock` so a `.db` file moves between desktop and
 * Android unchanged. That makes it a poor domain model — `key` instead of `id`,
 * `name` instead of `title`, no chapter or character counts, and no creation
 * time.
 *
 * [Book] is the domain model: the names the specification uses, plus the three
 * fields a reader actually needs and the row does not carry — [totalChars],
 * [totalChapters] and [createdAt]. [BookMapper] is the single conversion point,
 * so the row format and the domain model can evolve independently.
 *
 * Persistence note: [totalChars], [totalChapters] and [createdAt] are stored in
 * three nullable columns added to `books` (see `BookEntity`); a row written by
 * an older build maps to `0` / `0` / `0L` rather than failing to load.
 */
data class Book(
    val id: String,
    /** Absolute path inside the app's private storage — never a `content://` URI. */
    val filePath: String,
    val format: BookFormat,
    val title: String,
    val author: String,
    val coverPath: String?,
    /** Characters of body text, for progress and "time left" estimates. */
    val totalChars: Int,
    val totalChapters: Int,
    /** Epoch millis the book entered the library. */
    val createdAt: Long,
) {
    /** Whether the three enrichment fields have been computed for this book. */
    val isEnriched: Boolean get() = totalChars > 0 || totalChapters > 0 || createdAt > 0L
}

/**
 * Conversions between the `books` row and the [Book] domain model.
 *
 * Both directions are total: a row with missing or legacy values maps to a
 * [Book] with sensible defaults rather than throwing, because a library can
 * contain rows written by an older build, by the desktop, or by a restore from
 * a backup.
 */
object BookMapper {

    /**
     * Row → domain.
     *
     * @param coverPath absolute path to the cover file, or null when none was
     *   extracted. Callers that own a cover directory (the app's `CoverStore`)
     *   resolve it; the importer itself only knows the bytes it extracted.
     * @param totalChars character count, or 0 when not yet computed.
     * @param totalChapters chapter count, or 0 when not yet computed.
     * @param createdAt epoch millis, or 0 when the row predates the column.
     */
    fun toBook(
        record: BookRecord,
        coverPath: String? = null,
        totalChars: Int = 0,
        totalChapters: Int = 0,
        createdAt: Long = 0L,
    ): Book = Book(
        id = record.key,
        filePath = record.path.orEmpty(),
        format = BookFormat.ofColumnValue(record.format) ?: BookFormat.ofExtension(record.path) ?: BookFormat.TXT,
        title = record.name?.takeIf { it.isNotBlank() } ?: BookRules.bookNameFromFile(record.path.orEmpty()),
        author = record.author.orEmpty(),
        coverPath = coverPath,
        totalChars = totalChars.coerceAtLeast(0),
        totalChapters = totalChapters.coerceAtLeast(0),
        createdAt = createdAt.coerceAtLeast(0L),
    )

    /**
     * Domain → row, for the columns the desktop schema already has.
     *
     * The three enrichment fields are **not** written here: [BookRecord] has no
     * place for them, and adding one would change the frozen row shape. The
     * persistence layer writes them as separate columns alongside this row.
     *
     * @param existing the row this book replaced, when updating. Fields the
     *   domain model does not carry (md5, publisher, size, page, charset,
     *   description) are preserved from it instead of being blanked.
     */
    fun toRecord(book: Book, existing: BookRecord? = null): BookRecord = BookRecord(
        key = book.id,
        name = book.title.takeIf { it.isNotBlank() },
        author = book.author.takeIf { it.isNotBlank() },
        description = existing?.description,
        md5 = existing?.md5.orEmpty(),
        cover = existing?.cover,
        format = book.format.extension.uppercase(),
        publisher = existing?.publisher,
        size = existing?.size,
        page = existing?.page,
        path = book.filePath.takeIf { it.isNotBlank() },
        charset = existing?.charset,
    )
}
