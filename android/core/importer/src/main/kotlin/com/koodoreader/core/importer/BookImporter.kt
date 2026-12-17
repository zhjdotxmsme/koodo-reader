package com.koodoreader.core.importer

import java.io.File
import java.io.InputStream
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Where an import request came from.
 *
 * The source does not change *how* a book is imported — every source ends up
 * in the same pipeline (copy → detect → parse → store). It changes two things:
 * the copy policy (a SAF tree keeps its grant, a Wi-Fi upload is already a
 * local file) and what the UI shows while it runs.
 */
enum class ImportSource {
    /** The user picked files in the system picker. */
    FILE_PICKER,

    /** The user picked a folder; the app scans it. */
    FOLDER_SCAN,

    /** A book arrived through a VIEW/SEND intent (share sheet, "open with"). */
    EXTERNAL_INTENT,

    /** A book was uploaded over the local Wi-Fi HTTP endpoint. */
    WIFI_UPLOAD,

    /** A candidate list the user reviewed before importing (smart import). */
    SMART_PICK,
}

/**
 * One import request.
 *
 * @param uri the source identifier. For SAF sources this is a `content://` URI;
 *   for a Wi-Fi upload it is the file the server already wrote to the app's
 *   own directory.
 * @param displayName the name shown in the UI and used as the fallback title.
 * @param size known byte length, when the source can report it.
 * @param mime the source's declared MIME type, when it has one.
 * @param stream opens a **fresh** stream over the content. It is called more
 *   than once per import (detection, copy, preview), so it must not return a
 *   consumed stream.
 */
data class ImportRequest(
    val uri: String,
    val displayName: String,
    val source: ImportSource,
    val size: Long? = null,
    val mime: String? = null,
    val openStream: () -> InputStream,
)

/**
 * The outcome of importing one book.
 *
 * A failure always carries an [ImportError], so the UI can say what actually
 * went wrong — "the file is DRM-protected" rather than "import failed".
 */
sealed interface ImportResult {
    data class Success(val book: Book) : ImportResult

    data class Failure(val reason: ImportError, val detail: String = "") : ImportResult
}

/**
 * The single entry point every import path goes through.
 *
 * ## Why an interface at all
 *
 * The six entry points (file picker, folder scan, smart import, Wi-Fi upload,
 * share intent, "open with") differ only in *how they obtain a stream*. Once
 * they have one, the work is identical: copy the content into the app's
 * private storage (so a revoked SAF grant cannot break the book later),
 * detect the format, parse it, and write the row. Funnelling them through one
 * interface is what makes "all six entries use the same pipeline" a property
 * of the code rather than a convention.
 *
 * Implementations live in the app layer (they need a `ContentResolver`); the
 * contract and the pure parts live here so they can be tested on a JVM.
 */
interface BookImporter {

    /**
     * Import one book.
     *
     * @param booksDir the private directory the copied file is written to.
     * @param existingBook returns the row already stored for an MD5, so a
     *   duplicate is reported instead of imported twice.
     */
    suspend fun import(request: ImportRequest, booksDir: File): ImportResult

    /**
     * Import a batch, streaming the results as each book finishes.
     *
     * The default implementation runs the requests in order. A folder scan
     * overrides it to import **while** it enumerates, so a folder with 1000
     * books does not have to be fully walked before the first one appears in
     * the library.
     */
    suspend fun importAll(
        requests: List<ImportRequest>,
        booksDir: File,
    ): Flow<ImportProgress> = flow {
        val total = requests.size
        requests.forEachIndexed { index, request ->
            emit(ImportProgress(index, total, request.displayName, null))
            val result = import(request, booksDir)
            emit(ImportProgress(index + 1, total, request.displayName, result))
        }
    }
}

/**
 * Progress of a batch import.
 *
 * @param done how many books have finished.
 * @param total how many books the batch holds (0 when it is still unknown).
 * @param currentName the file being worked on, for "now importing X".
 * @param result the outcome of the book that just finished; null while the
 *   current one is still running.
 */
data class ImportProgress(
    val done: Int,
    val total: Int,
    val currentName: String,
    val result: ImportResult?,
) {
    val isFinished: Boolean get() = result != null
}
