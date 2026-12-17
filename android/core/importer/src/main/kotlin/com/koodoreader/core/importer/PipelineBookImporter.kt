package com.koodoreader.core.importer

import java.io.File

/**
 * The default [BookImporter]: every entry point ends up here.
 *
 * The work is done by [ImportPipeline] — copy into private storage, detect the
 * format, parse metadata and the cover, measure the book, write the row.
 * This class is the seam that turns a [ImportRequest] into that pipeline's
 * inputs and its outcome back into an [ImportResult].
 *
 * ## Why the failure is typed here and not deeper
 *
 * The pipeline reports *what* went wrong internally ([ImportFailure]); this
 * class converts it to the public [ImportError] the UI shows. The conversion
 * lives in one place ([toImportError]) so no entry point can produce a
 * different wording for the same problem.
 */
class PipelineBookImporter(
    private val pipeline: ImportPipeline = ImportPipeline(),
    /**
     * Cover images, keyed by book id. The pipeline extracts the bytes; who
     * writes them to disk is the host's business (the app keeps a `cover/`
     * directory).
     *
     * Suspend because writing the file is IO.
     */
    private val coverSink: suspend (String, BookCover) -> Unit = { _, _ -> },
    /**
     * Persist a successfully imported book. Returning false means the row was
     * not stored, which is reported as a failure rather than silently dropped.
     *
     * Suspend because storing a row is IO; the importer is called from a
     * coroutine and the host's DAO calls are suspending.
     */
    private val persist: suspend (Book) -> Boolean = { true },
) : BookImporter {

    override suspend fun import(request: ImportRequest, booksDir: File): ImportResult {
        val source = BookSource(
            name = request.displayName,
            openStream = request.openStream,
            size = request.size,
            mime = request.mime,
        )
        val imported = pipeline.importBookDetailed(
            book = source,
            booksOut = booksDir,
            existingBook = { null },
        )
        imported.failure?.let { reason ->
            return ImportResult.Failure(
                reason = reason.toImportError(),
                detail = reason.detail(),
            )
        }
        val book = imported.toBook()
        imported.cover?.let { coverSink(book.id, it) }
        return if (persist(book)) {
            ImportResult.Success(book)
        } else {
            ImportResult.Failure(ImportError.UNKNOWN, "could not store the book")
        }
    }
}

/**
 * A human-readable detail line for a failure.
 *
 * Kept next to the error mapping so a log line and the UI message cannot
 * drift apart. The UI shows the [ImportError]; this is what goes into the log
 * and into the "details" of an error dialog.
 */
fun ImportFailure.detail(): String = when (this) {
    is ImportFailure.Unsupported ->
        if (format != null) {
            "${format.extension.uppercase()} is not supported by this build"
        } else {
            reason
        }
    ImportFailure.Unknown -> "unknown format"
    is ImportFailure.InsufficientSpace ->
        "insufficient space: ${required} bytes required, ${available} available"
    is ImportFailure.Io -> message
    is ImportFailure.DrmProtected -> "DRM protected (encryptionType=${encryptionType})"
    is ImportFailure.EncodingUndecodable ->
        "text encoding not recognised (tried ${probed.joinToString()})"
    is ImportFailure.Corrupted -> "corrupted file: $detail"
    is ImportFailure.PermissionLost -> "source unreadable: $detail"
    is ImportFailure.BrokenToc -> "broken table of contents: $detail"
}
