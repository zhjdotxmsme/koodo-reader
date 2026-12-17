package com.koodoreader.reader.shell

import android.app.Application
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import com.koodoreader.core.data.KoodoDatabaseProvider
import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.core.importer.BookImporter
import com.koodoreader.core.importer.ImportProgress
import com.koodoreader.core.importer.ImportRequest
import com.koodoreader.core.importer.ImportResult
import com.koodoreader.core.importer.ImportSource
import com.koodoreader.core.importer.PipelineBookImporter
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

/**
 * The app-side [BookImporter]: the one place a book enters the library.
 *
 * ## The six entry points
 *
 * | Entry | Where it starts | Source |
 * |---|---|---|
 * | 本机导入 (file picker) | [importFiles] | [ImportSource.FILE_PICKER] |
 * | 扫描文件夹 (folder scan) | [importFolder] | [ImportSource.FOLDER_SCAN] |
 * | 智能导入 (smart import) | [importSmart] | [ImportSource.SMART_PICK] |
 * | WiFi 传书 | [importUploadedFile] | [ImportSource.WIFI_UPLOAD] |
 * | 分享导入 (share sheet) | [importUri] | [ImportSource.EXTERNAL_INTENT] |
 * | 打开方式 (open with) | [importUri] | [ImportSource.EXTERNAL_INTENT] |
 *
 * They differ only in **how they obtain a stream**. From there on they are the
 * same code: copy the bytes into the app's private storage, detect the format,
 * parse it, measure it, write the row.
 *
 * ## Why the copy is not optional
 *
 * A SAF grant can be revoked at any time — by the user, by the system under
 * storage pressure, or when the document is deleted. A book that is only ever
 * read through its `content://` URI stops opening "randomly" later. Copying
 * into `filesDir/books/` (as [com.koodoreader.core.importer.AtomicBookStore]
 * does, with a `.part` rename so a crash never leaves a half file) is what
 * makes "kill the app, reopen it, the book is still there" true.
 */
class AndroidBookImporter(
    private val app: Application,
    private val booksDir: File = File(app.filesDir, "books"),
) {

    private val dao by lazy { KoodoDatabaseProvider.get(app).bookDao() }

    /**
     * The pipeline-backed importer.
     *
     * [persist] writes the row **and** the cover, so a book that reaches the
     * library is complete: a row without its cover image shows a blank
     * placeholder, and the cover bytes are already in memory.
     */
    private val importer: BookImporter by lazy {
        PipelineBookImporter(
            coverSink = { key, cover -> coverStore.save(key, cover) },
            persist = { book -> persistBook(book.id, book.filePath, book.title, book.author, book.format.extension.uppercase()) },
        )
    }

    private val coverStore by lazy { CoverStore(app) }

    // ------------------------------------------------------------------
    // Entry points
    // ------------------------------------------------------------------

    /** Files the user picked in the system picker. */
    fun importFiles(uris: List<Uri>): Flow<ImportProgress> =
        importRequests(uris, ImportSource.FILE_PICKER)

    /** A book that arrived through a VIEW/SEND intent. */
    fun importUri(uri: Uri, source: ImportSource = ImportSource.EXTERNAL_INTENT): ImportResult =
        runBlockingImport(requestFor(uri, source))

    /** A book the Wi-Fi server already wrote into the app's own directory. */
    fun importUploadedFile(file: File): ImportResult =
        runBlockingImport(
            ImportRequest(
                uri = file.absolutePath,
                displayName = file.name,
                source = ImportSource.WIFI_UPLOAD,
                size = file.length().takeIf { it > 0 },
                mime = null,
                openStream = { file.inputStream() },
            ),
        )

    /**
     * Smart import: a list the user reviewed, imported in one go.
     *
     * The preview (see `BookPreviewer`) already read the metadata; this only
     * has to move the bytes, which the same pipeline does.
     */
    fun importSmart(requests: List<ImportRequest>): Flow<ImportProgress> = flow {
        importer.importAll(requests, booksDir).collect { emit(it) }
    }.flowOn(Dispatchers.IO)

    /**
     * A folder scan: walk the SAF tree and import **while** walking it.
     *
     * The enumeration is a generator, so the first book reaches the library
     * while the scan is still running. Waiting for the whole tree first would
     * mean a 1000-book folder shows nothing for as long as the walk takes.
     */
    fun importFolder(treeUri: Uri): Flow<ImportProgress> = flow {
        val resolver = app.contentResolver
        persistReadPermission(resolver, treeUri)
        val requests = enumerateRequests(resolver, treeUri)
        var index = 0
        var total = 0
        for (request in requests) {
            total++
            emit(
                ImportProgress(
                    done = index,
                    total = total,
                    currentName = request.displayName,
                    result = null,
                ),
            )
            val result = importer.import(request, booksDir)
            index++
            emit(
                ImportProgress(
                    done = index,
                    total = total,
                    currentName = request.displayName,
                    result = result,
                ),
            )
        }
    }.flowOn(Dispatchers.IO)

    // ------------------------------------------------------------------
    // Requests
    // ------------------------------------------------------------------

    private fun importRequests(
        uris: List<Uri>,
        source: ImportSource,
    ): Flow<ImportProgress> = flow {
        val resolver = app.contentResolver
        val requests = uris.map { uri ->
            persistReadPermission(resolver, uri)
            requestFor(uri, source)
        }
        importer.importAll(requests, booksDir).collect { emit(it) }
    }.flowOn(Dispatchers.IO)

    /**
     * Turn a URI into an import request.
     *
     * The stream is opened **lazily** and freshly on every call: the pipeline
     * reads the source more than once (detection, then the copy), and a SAF
     * stream is forward-only.
     */
    private fun requestFor(uri: Uri, source: ImportSource): ImportRequest {
        val resolver = app.contentResolver
        val name = displayName(resolver, uri)
            ?: uri.lastPathSegment?.substringAfterLast('/')
            ?: "book"
        return ImportRequest(
            uri = uri.toString(),
            displayName = name,
            source = source,
            size = sizeOf(resolver, uri),
            mime = runCatching { resolver.getType(uri) }.getOrNull(),
            openStream = {
                resolver.openInputStream(uri)
                    ?: throw IOException("Cannot read $name")
            },
        )
    }

    /**
     * Enumerate the books under a SAF tree, as import requests.
     *
     * Reuses [FolderEnumerator] so the depth cap ([BookRules.FOLDER_DEPTH]) and
     * the file cap ([BookRules.MAX_FILES]) stay in one place.
     */
    private fun enumerateRequests(
        resolver: ContentResolver,
        treeUri: Uri,
    ): Sequence<ImportRequest> {
        val files = com.koodoreader.reader.FolderEnumerator.enumerate(
            resolver = resolver,
            treeUri = treeUri,
            depth = com.koodoreader.core.importer.BookRules.FOLDER_DEPTH,
            limit = com.koodoreader.core.importer.BookRules.MAX_FILES,
        )
        return files.asSequence()
            .filter { com.koodoreader.core.importer.BookRules.isLibraryImportName(it.name) }
            .map { file ->
                ImportRequest(
                    uri = file.uri.toString(),
                    displayName = file.name,
                    source = ImportSource.FOLDER_SCAN,
                    size = file.size,
                    mime = file.mime,
                    openStream = {
                        resolver.openInputStream(file.uri)
                            ?: throw IOException("stream missing for ${file.name}")
                    },
                )
            }
    }

    // ------------------------------------------------------------------
    // Persistence
    // ------------------------------------------------------------------

    /**
     * Write the row for a freshly imported book.
     *
     * @return false when the row could not be written, which the importer
     *   reports as a failure rather than losing the book silently.
     */
    private suspend fun persistBook(
        id: String,
        filePath: String,
        title: String,
        author: String,
        format: String,
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            dao.upsert(
                BookEntity(
                    key = id,
                    name = title.takeIf { it.isNotBlank() },
                    author = author.takeIf { it.isNotBlank() },
                    format = format,
                    path = filePath.takeIf { it.isNotBlank() },
                    createdAt = System.currentTimeMillis(),
                    // P1-7：可选「导入即私密」开关（默认关）。
                    isPrivate = LibraryPrefs(app).autoPrivateImport,
                ),
            )
        }.isSuccess
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private fun runBlockingImport(request: ImportRequest): ImportResult =
        kotlinx.coroutines.runBlocking { importer.import(request, booksDir) }

    private fun displayName(resolver: ContentResolver, uri: Uri): String? = runCatching {
        resolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        }
    }.getOrNull()

    private fun sizeOf(resolver: ContentResolver, uri: Uri): Long? = runCatching {
        resolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (index >= 0 && cursor.moveToFirst()) cursor.getLong(index).takeIf { it > 0 } else null
        }
    }.getOrNull()

    /**
     * Persist the read permission for a picked document.
     *
     * The copy does not need the permission to survive — the bytes are in
     * private storage afterwards — but keeping it means the same document can
     * be re-read later (for example to restore a cover).
     */
    private fun persistReadPermission(resolver: ContentResolver, uri: Uri) {
        runCatching {
            resolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
    }
}
