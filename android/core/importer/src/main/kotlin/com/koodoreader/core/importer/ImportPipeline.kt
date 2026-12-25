package com.koodoreader.core.importer

import com.koodoreader.core.importer.metadata.MetadataParsers
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException

/** One import candidate with a fresh stream available per open. */
data class BookSource(
    val name: String,
    val openStream: () -> InputStream,
    val size: Long? = null,
    val mime: String? = null,
)

/** One imported book, column-for-column with `books` (schema.lock / BookEntity). */
data class BookRecord(
    val key: String,
    val name: String?,
    val author: String?,
    val description: String?,
    val md5: String,
    val cover: String? = null,
    val format: String?,
    val publisher: String?,
    val size: Long?,
    val page: Long?,
    val path: String?,
    val charset: String? = null,
)

/**
 * Per-book import outcome, enriched beyond the `books` row.
 *
 * [stats] and [createdAt] are the fields the row cannot hold (see [Book]); they
 * travel alongside the record so the persistence layer can write them to their
 * own columns without re-measuring the file.
 *
 * [failure] is set when the import failed; in that case [record] carries only
 * the file name, and nothing should be written to the library.
 */
data class ImportedBook(
    val record: BookRecord,
    val stats: BookStats.Stats = BookStats.Stats.UNKNOWN,
    val createdAt: Long = 0L,
    val cover: BookCover? = null,
    val failure: ImportFailure? = null,
) {
    /** Whether the import produced a book that can be stored. */
    val isSuccess: Boolean get() = failure == null

    /** Domain view of this import, for callers that want the [Book] shape. */
    fun toBook(coverPath: String? = null): Book = BookMapper.toBook(
        record = record,
        coverPath = coverPath,
        totalChars = stats.totalChars,
        totalChapters = stats.totalChapters,
        createdAt = createdAt,
    )
}

/** Per-book failure, isolated from the rest of the batch. */
data class BookFailure(
    val name: String,
    val reason: String,
    /** Typed cause for the UI; never null — an unclassifiable failure is [ImportError.UNKNOWN]. */
    val error: ImportError = ImportError.UNKNOWN,
)

/**
 * Batch outcome of [ImportPipeline.process].
 *
 * Named "batch" on purpose: [ImportResult] is the **single book** contract
 * (one book in, one result out), and this is the aggregate of a whole batch.
 */
data class BatchImportResult(
    val records: List<BookRecord>,
    /** bookKey -> cover image (the host writes these into its `cover/` dir). */
    val covers: Map<String, BookCover>,
    val duplicates: Int,
    val unsupported: Int,
    val failures: List<BookFailure>,
    /** bookKey -> measured stats, for the enrichment columns. */
    val stats: Map<String, BookStats.Stats> = emptyMap(),
    /** bookKey -> epoch millis the book was imported. */
    val createdAt: Map<String, Long> = emptyMap(),
    /** 被跳过的书及原因（导入记录对话框）。 */
    val skipped: List<SkippedBook> = emptyList(),
    /** 同名覆盖导入成功的书（旧行 + 更新后的行 + 测量值）。 */
    val overwritten: List<OverwrittenBook> = emptyList(),
) {
    val imported: Int get() = records.size
}

/**
 * Streaming native import. Format detection happens before copying; the copy
 * calculates MD5 in the same pass and commits through a `.part` rename.
 */
class ImportPipeline(
    /** Injectable clock (tests): ms since epoch for [BookRules.buildBookKey]. */
    private val clock: () -> Long = { System.currentTimeMillis() },
    /** Injectable 0..999 random (tests): suffix of [BookRules.buildBookKey]. */
    private val random: () -> Int = { (0..999).random() },
    /** Host-provided cover extractors for formats requiring Android APIs. */
    private val extraCoverExtractors: Map<String, (File) -> BookCover?> = emptyMap(),
    /** PDF Document Info supplied by the Android/PDFium host, never loaded by this JVM module. */
    private val pdfMetadataExtractor: ((File) -> BookMetadata?)? = null,
    /** Injectable EPUB package read; one result supplies both metadata and cover. */
    private val epubParser: (File) -> EpubResult = EpubBook::parse,
    /**
     * Measure character and chapter counts for each imported book.
     *
     * Injectable so tests can pin the numbers and so a future setting can turn
     * the (potentially slow) full-text scan off. [BookStats.measure] never
     * throws; a book it cannot measure is imported with unknown stats.
     */
    private val statsMeasurer: (File, BookFormat) -> BookStats.Stats = BookStats::measure,
    /**
     * Whether a missing table of contents fails the import.
     *
     * Off by default: an EPUB whose TOC cannot be resolved is still readable —
     * the reader falls back to file-name chapter labels — so refusing it would
     * cost the user a readable book. The verdict is still reported through
     * [BookFailure.error] when this is on.
     */
    private val rejectBrokenToc: Boolean = false,
    /**
     * Host-provided encryptor for replacing an encrypted (`.enc` / KDPV1) private
     * book during `TITLE_OVERWRITE`. Writes ciphertext for [plainFile] into
     * `encDestFile` and returns true on success; must never mutate `plainFile`.
     * Optional/defaulted so pure-JVM callers and tests stay source-compatible.
     */
    private val privateFileEncryptor: (suspend (plainFile: File, encDestFile: File) -> Boolean)? = null,
) {
    private data class PreparedImport(
        val outcome: ImportOutcome,
        val cover: BookCover? = null,
        val stats: BookStats.Stats = BookStats.Stats.UNKNOWN,
        val createdAt: Long = 0L,
    )

    /**
     * Import one book and return the existing row unchanged for a duplicate.
     *
     * Kept as-is for the existing callers and tests; [importBookDetailed] is
     * the variant that also carries the measurements and the cover bytes.
     */
    suspend fun importBook(
        book: BookSource,
        booksOut: File,
        existingBook: (suspend (String) -> BookRecord?) = { null },
    ): ImportOutcome = importInternal(book, booksOut, existingBook).outcome

    /**
     * Import one book, returning the row plus the measurements and the cover
     * bytes, so the caller can persist all of it without re-reading the file.
     *
     * A duplicate comes back as a success carrying the **existing** row — the
     * book is already in the library, which is not an error.
     */
    suspend fun importBookDetailed(
        book: BookSource,
        booksOut: File,
        existingBook: (suspend (String) -> BookRecord?) = { null },
    ): ImportedBook {
        val prepared = importInternal(book, booksOut, existingBook)
        val outcome = prepared.outcome
        return when (outcome) {
            is ImportOutcome.Success -> ImportedBook(
                record = outcome.record,
                stats = prepared.stats,
                createdAt = prepared.createdAt,
                cover = prepared.cover,
            )
            is ImportOutcome.Failure -> ImportedBook(
                // A failure has no row; the record carries the file name, so
                // the caller can still report which file failed.
                record = BookRecord(
                    key = "",
                    name = book.name,
                    author = null,
                    description = null,
                    md5 = "",
                    format = null,
                    publisher = null,
                    size = null,
                    page = null,
                    path = null,
                ),
                failure = outcome.reason,
            )
        }
    }

    /**
     * Import a batch while retaining the original result shape. [existingMd5]
     * remains for callers that only need duplicate counts; [existingRecord]
     * additionally preserves and returns the existing row for navigation.
     */
    suspend fun process(
        pending: List<BookSource>,
        booksOut: File,
        existingMd5: (suspend (String) -> Boolean) = { false },
        onProgress: ((processed: Int, total: Int) -> Unit)? = null,
        existingRecord: (suspend (String) -> BookRecord?)? = null,
        /**
         * Called with the file's display name before it is processed, so the
         * host can show "now importing X" instead of a bare counter. Optional
         * and defaulted so existing call sites and tests are unaffected.
         */
        onBookStarted: ((name: String) -> Unit)? = null,
        /** 导入比对策略（见 [ImportStrategy]）。 */
        strategy: ImportStrategy = ImportStrategy.CONTENT_DEDUPE,
        /** 同名判断的归一函数（宿主可注入自定义忽略规则）。 */
        normalizeTitle: (String) -> String = { TitleMatcher.normalize(it) },
        /** 按归一后的书名 + 格式查库中已有书（同名策略使用）。 */
        existingByTitle: (suspend (normalizedTitle: String, format: String) -> BookRecord?)? = null,
        /** 已有书的字数（覆盖导入时判断“新文件字数更少则跳过”）。 */
        existingWordCount: (suspend (BookRecord) -> Long?)? = null,
    ): BatchImportResult {
        val seenThisBatch = HashMap<String, BookRecord>(minOf(pending.size, BookRules.MAX_FILES))
        val seenTitles = HashMap<String, BookRecord>(minOf(pending.size, BookRules.MAX_FILES))
        val records = ArrayList<BookRecord>(pending.size)
        val covers = LinkedHashMap<String, BookCover>(pending.size)
        val stats = LinkedHashMap<String, BookStats.Stats>(pending.size)
        val createdAt = LinkedHashMap<String, Long>(pending.size)
        val failures = ArrayList<BookFailure>()
        val skipped = ArrayList<SkippedBook>()
        val overwritten = ArrayList<OverwrittenBook>()
        var duplicates = 0
        var unsupported = 0
        var taken = 0

        for (book in pending) {
            if (taken >= BookRules.MAX_FILES) continue
            taken++
            onBookStarted?.invoke(book.name)
            var uncommitted: BookRecord? = null
            try {
                val prepared = importInternal(book, booksOut) { md5 ->
                    existingRecord?.invoke(md5) ?: seenThisBatch[md5]
                }
                when (val outcome = prepared.outcome) {
                    is ImportOutcome.Failure -> {
                        when (outcome.reason) {
                            is ImportFailure.Unsupported, ImportFailure.Unknown -> unsupported++
                            else -> failures.add(
                                BookFailure(
                                    name = book.name,
                                    reason = failureMessage(outcome.reason),
                                    error = outcome.reason.toImportError(),
                                ),
                            )
                        }
                    }
                    is ImportOutcome.Success -> {
                        val record = outcome.record
                        if (outcome.duplicate) {
                            duplicates++
                            skipped += SkippedBook(book.name, SkipReason.CONTENT_DUPLICATE)
                        } else {
                            uncommitted = record
                            if (existingMd5(record.md5)) {
                                deleteCopiedFile(record)
                                duplicates++
                                skipped += SkippedBook(book.name, SkipReason.CONTENT_DUPLICATE)
                            } else {
                                val titleKey = titleKeyOf(record, normalizeTitle)
                                val titleExisting = if (strategy != ImportStrategy.CONTENT_DEDUPE) {
                                    existingByTitle?.invoke(
                                        normalizeTitle(record.name.orEmpty()),
                                        record.format.orEmpty(),
                                    ) ?: seenTitles[titleKey]
                                } else {
                                    null
                                }
                                when {
                                    titleExisting == null -> {
                                        seenThisBatch[record.md5] = record
                                        seenTitles[titleKey] = record
                                        records.add(record)
                                        prepared.cover?.let { covers[record.key] = it }
                                        if (prepared.stats.isKnown) stats[record.key] = prepared.stats
                                        if (prepared.createdAt > 0L) createdAt[record.key] = prepared.createdAt
                                    }
                                    strategy == ImportStrategy.TITLE_DEDUPE -> {
                                        deleteCopiedFile(record)
                                        duplicates++
                                        skipped += SkippedBook(book.name, SkipReason.TITLE_DUPLICATE)
                                    }
                                    else -> { // TITLE_OVERWRITE
                                        val oldWords = existingWordCount?.invoke(titleExisting)
                                        val tooFewWords = oldWords != null &&
                                            prepared.stats.isKnown &&
                                            prepared.stats.totalChars <= oldWords
                                        if (tooFewWords) {
                                            deleteCopiedFile(record)
                                            duplicates++
                                            skipped += SkippedBook(book.name, SkipReason.FEWER_WORDS)
                                        } else {
                                            val replaced = replaceBoundFile(titleExisting, record)
                                            val updated = replaced.record
                                            if (updated == null) {
                                                // Failed .enc overwrite never touches old ciphertext or leaks plaintext.
                                                uncommitted = null
                                                failures.add(
                                                    BookFailure(
                                                        name = book.name,
                                                        reason = replaced.failureReason
                                                            ?: "Failed to replace private book file",
                                                        error = ImportFailure.Io(
                                                            replaced.failureReason
                                                                ?: "Failed to replace private book file",
                                                        ).toImportError(),
                                                    ),
                                                )
                                            } else {
                                                seenTitles[titleKey] = updated
                                                overwritten += OverwrittenBook(
                                                    existing = titleExisting,
                                                    record = updated,
                                                    stats = prepared.stats,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            uncommitted = null
                        }
                    }
                }
            } catch (e: CancellationException) {
                uncommitted?.let { record ->
                    runCatching { deleteCopiedFile(record) }.exceptionOrNull()?.let(e::addSuppressed)
                }
                throw e
            } catch (e: Exception) {
                uncommitted?.let { record ->
                    runCatching { deleteCopiedFile(record) }.exceptionOrNull()?.let(e::addSuppressed)
                }
                failures.add(
                    BookFailure(
                        name = book.name,
                        reason = e.message?.take(200) ?: "error",
                        error = ImportFailure.Io(e.message ?: "error").toImportError(),
                    ),
                )
            }
            onProgress?.invoke(taken, pending.size)
        }

        return BatchImportResult(
            records, covers, duplicates, unsupported, failures, stats, createdAt,
            skipped = skipped, overwritten = overwritten,
        )
    }

    private fun titleKeyOf(record: BookRecord, normalizeTitle: (String) -> String): String =
        normalizeTitle(record.name.orEmpty()) + "|" + record.format.orEmpty()

    /**
     * 同名覆盖导入的文件替换：新文件覆盖旧路径，旧行保留 key 与元数据，
     * 只把文件相关字段（path/md5/size/page）换成新值。旧文件已不存在时
     * 直接用新文件路径，行仍然沿用旧 key（进度/笔记/书架归属不丢）。
     */
    private data class ReplaceOutcome(
        val record: BookRecord?,
        val failureReason: String? = null,
    )

    private suspend fun replaceBoundFile(existing: BookRecord, incoming: BookRecord): ReplaceOutcome {
        val oldPath = existing.path
        val newFile = incoming.path?.let(::File)
        val merged = incoming.copy(
            key = existing.key,
            name = existing.name ?: incoming.name,
            author = existing.author ?: incoming.author,
            description = existing.description ?: incoming.description,
            publisher = existing.publisher ?: incoming.publisher,
        )
        if (oldPath == null || newFile == null || !newFile.exists()) return ReplaceOutcome(merged)
        val oldFile = File(oldPath)
        val encryptedTarget = oldFile.name.endsWith(".enc", ignoreCase = true) ||
            (oldFile.isFile && hasKdpv1Magic(oldFile))

        if (encryptedTarget) {
            val encryptor = privateFileEncryptor
            if (encryptor == null) {
                // Never overwrite a .enc ciphertext with plaintext. Keep the
                // incoming file intact at its own path and hand it to the caller.
                return ReplaceOutcome(merged.copy(path = newFile.absolutePath))
            }
            val parent = oldFile.parentFile
            if (parent != null && !parent.isDirectory && !parent.mkdirs()) {
                deleteQuietly(newFile)
                return ReplaceOutcome(null, "Cannot create directory for private book file")
            }
            val tmpEnc = File(parent, ".${oldFile.name}.${System.nanoTime()}.tmp")
            return try {
                val ok = encryptor(newFile, tmpEnc) &&
                    tmpEnc.isFile && tmpEnc.length() > 0L &&
                    atomicReplaceFile(tmpEnc, oldFile)
                if (ok) {
                    newFile.delete()
                    ReplaceOutcome(merged.copy(path = oldPath))
                } else {
                    // Leave the previous ciphertext untouched and remove plaintext copies.
                    deleteQuietly(tmpEnc)
                    deleteQuietly(newFile)
                    ReplaceOutcome(null, "Failed to encrypt replacement for private book")
                }
            } catch (e: CancellationException) {
                deleteQuietly(tmpEnc)
                throw e
            } catch (e: Exception) {
                deleteQuietly(tmpEnc)
                deleteQuietly(newFile)
                ReplaceOutcome(null, e.message ?: "Failed to encrypt replacement for private book")
            }
        }

        oldFile.parentFile?.mkdirs()
        return try {
            val tmpPlain = File(oldFile.parentFile, ".${oldFile.name}.${System.nanoTime()}.tmp")
            newFile.copyTo(tmpPlain, overwrite = true)
            if (atomicReplaceFile(tmpPlain, oldFile)) {
                newFile.delete()
                ReplaceOutcome(merged.copy(path = oldPath))
            } else {
                deleteQuietly(tmpPlain)
                // Old plaintext was not replaced; point at the intact new copy instead.
                ReplaceOutcome(merged.copy(path = newFile.absolutePath))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ReplaceOutcome(merged.copy(path = newFile.absolutePath))
        }
    }

    private fun atomicReplaceFile(source: File, target: File): Boolean {
        if (!source.isFile) return false
        try {
            java.nio.file.Files.move(
                source.toPath(),
                target.toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
            return target.isFile
        } catch (_: Exception) {
            // Fall through to non-atomic move.
        }
        try {
            java.nio.file.Files.move(
                source.toPath(),
                target.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
            return target.isFile
        } catch (_: Exception) {
            // Fall through to renameTo.
        }
        if (source.renameTo(target)) return target.isFile
        return try {
            val expected = source.length()
            source.copyTo(target, overwrite = true)
            val ok = target.isFile && target.length() == expected
            if (ok) source.delete()
            ok
        } catch (_: Exception) {
            false
        }
    }

    private fun hasKdpv1Magic(file: File): Boolean = runCatching {
        file.inputStream().use { input ->
            val magic = ByteArray(5)
            val read = input.read(magic)
            read == magic.size && magic.contentEquals("KDPV1".toByteArray(Charsets.US_ASCII))
        }
    }.getOrDefault(false)

    private fun deleteQuietly(file: File?) {
        if (file != null && file.exists()) runCatching { file.delete() }
    }

    private suspend fun importInternal(
        book: BookSource,
        booksOut: File,
        existingBook: (suspend (String) -> BookRecord?),
    ): PreparedImport {
        var copied: File? = null
        try {
            if (!booksOut.isDirectory && !booksOut.mkdirs()) {
                throw IOException("cannot create books dir: ${booksOut.path}")
            }
            val available = booksOut.usableSpace
            book.size?.let { required ->
                if (required > available) {
                    return PreparedImport(
                        ImportOutcome.Failure(ImportFailure.InsufficientSpace(required, available)),
                    )
                }
            }
            val detection = try {
                BookFormat.detect(book.name, book.mime, book.openStream)
            } catch (e: IOException) {
                if (!BookRules.isBookName(book.name)) {
                    return PreparedImport(
                        ImportOutcome.Failure(ImportFailure.Unsupported("unsupported format")),
                    )
                }
                throw e
            }
            val format = when (detection) {
                is FormatDetection.Supported -> detection.format
                is FormatDetection.Unsupported -> return PreparedImport(
                    ImportOutcome.Failure(ImportFailure.Unsupported(detection.reason, detection.format)),
                )
                FormatDetection.Unknown -> return PreparedImport(
                    ImportOutcome.Failure(ImportFailure.Unknown),
                )
            }

            val key = BookRules.buildBookKey(clock(), random())
            val stored = AtomicBookStore(booksOut).copy(book.openStream(), "$key.${format.extension}")
            copied = stored.file
            val existing = existingBook(stored.md5)
            if (existing != null) {
                deleteFile(stored.file)
                copied = null
                return PreparedImport(ImportOutcome.Success(existing, duplicate = true))
            }

            // Typed pre-checks on the copied file: DRM, encoding, container
            // integrity. Each returns null when it has no verdict, so a book is
            // only refused on positive evidence.
            val diagnostic = ImportDiagnostics.probeDrm(stored.file)
                ?: if (ImportDiagnostics.needsEncodingProbe(format)) {
                    ImportDiagnostics.probeEncoding(stored.file)
                } else {
                    null
                }
                ?: ImportDiagnostics.probeCorrupted(stored.file, format)
            if (diagnostic != null) {
                deleteFile(stored.file)
                copied = null
                return PreparedImport(ImportOutcome.Failure(diagnostic))
            }

            val fallbackName = BookRules.bookNameFromFile(book.name)
            var epub: EpubResult? = null
            val metadata = when (format) {
                BookFormat.PDF -> {
                    val extracted = try {
                        pdfMetadataExtractor?.invoke(stored.file)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    extracted ?: BookMetadata(fallbackName, null, null, null)
                }
                BookFormat.EPUB -> {
                    val parsed = runCatching { epubParser(stored.file) }.getOrNull()
                    epub = parsed
                    parsed?.metadata?.let {
                        BookMetadata(it.title, it.creator, it.description, it.publisher)
                    } ?: BookMetadata(fallbackName, null, null, null)
                }
                else -> MetadataParsers.parse(format, stored.file, fallbackName)
            }
            var record = BookRecord(
                key = key,
                name = metadata.name?.takeIf { it.isNotBlank() } ?: fallbackName,
                author = metadata.author?.takeIf { it.isNotBlank() },
                description = metadata.description?.takeIf { it.isNotBlank() },
                md5 = stored.md5,
                format = format.extension.uppercase(Locale.ROOT),
                publisher = metadata.publisher?.takeIf { it.isNotBlank() },
                size = stored.file.length(),
                page = null,
                path = stored.file.path,
            )
            var cover: BookCover? = null
            when (format.extension) {
                "epub" -> {
                    cover = epub?.cover
                }
                "cbz" -> {
                    ComicCover.extract(stored.file)?.let { comic ->
                        if (comic.pageCount > 0) record = record.copy(page = comic.pageCount.toLong())
                        cover = comic.cover
                    }
                }
                "mobi", "azw", "azw3" -> cover = MobiCover.extract(stored.file)
                else -> extraCoverExtractors[format.extension]?.let { extractor ->
                    cover = runCatching { extractor(stored.file) }.getOrNull()
                }
            }
            copied = null
            // TOC verdict: only fatal when the caller asked for it (see
            // [rejectBrokenToc]). A book with an unreadable TOC is still
            // readable — the reader falls back to file-name chapter labels.
            if (rejectBrokenToc && format == BookFormat.EPUB) {
                ImportDiagnostics.probeToc(stored.file)?.let { broken ->
                    deleteFile(stored.file)
                    return PreparedImport(ImportOutcome.Failure(broken))
                }
            }
            val measured = runCatching { statsMeasurer(stored.file, format) }
                .getOrElse { BookStats.Stats.UNKNOWN }
            return PreparedImport(
                outcome = ImportOutcome.Success(record, duplicate = false),
                cover = cover,
                stats = measured,
                createdAt = clock(),
            )
        } catch (e: CancellationException) {
            copied?.let { file ->
                runCatching { deleteFile(file) }.exceptionOrNull()?.let(e::addSuppressed)
            }
            throw e
        } catch (e: Exception) {
            copied?.let { file ->
                runCatching { deleteFile(file) }.exceptionOrNull()?.let(e::addSuppressed)
            }
            return PreparedImport(
                ImportOutcome.Failure(
                    ImportFailure.Io(e.message?.take(200) ?: e::class.simpleName ?: "error"),
                ),
            )
        }
    }

    private fun deleteCopiedFile(record: BookRecord) {
        record.path?.let { deleteFile(File(it)) }
    }

    private fun deleteFile(file: File) {
        if (file.exists() && !file.delete()) throw IOException("cannot delete book file: ${file.path}")
    }

    private fun failureMessage(failure: ImportFailure): String = when (failure) {
        is ImportFailure.Unsupported -> failure.reason
        ImportFailure.Unknown -> "unknown format"
        is ImportFailure.InsufficientSpace ->
            "insufficient space: ${failure.required} bytes required, ${failure.available} available"
        is ImportFailure.Io -> failure.message
        is ImportFailure.DrmProtected ->
            "DRM protected (encryptionType=${failure.encryptionType})"
        is ImportFailure.EncodingUndecodable ->
            "text encoding not recognised (tried ${failure.probed.joinToString()})"
        is ImportFailure.Corrupted -> "corrupted file: ${failure.detail}"
        is ImportFailure.PermissionLost -> "source unreadable: ${failure.detail}"
        is ImportFailure.BrokenToc -> "broken table of contents: ${failure.detail}"
    }
}
