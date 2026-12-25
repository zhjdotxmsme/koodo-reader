package com.koodoreader.reader.shell

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.koodoreader.core.data.KoodoDatabaseProvider
import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.core.importer.EpubChapterLoader
import com.koodoreader.core.importer.EpubWriter
import com.koodoreader.engine.text.Chapter
import com.koodoreader.engine.text.ChapterSplitter
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal fun defaultEditedBookTitle(bookTitle: String): String =
    if (bookTitle.isBlank()) "" else "$bookTitle (edited)"

internal fun canSaveEditedBook(title: String, text: String, saving: Boolean): Boolean =
    !saving && title.trim().isNotEmpty() && text.isNotBlank()

/** 会话草稿缓存键：绑定 holder 的 `putCounter` 与原始传入内容，换书/重新进入不会串稿。 */
internal fun chapterEditorDraftSessionKey(
    putCounter: Long,
    bookTitle: String,
    initialText: String,
): String = "$putCounter|${initialText.hashCode()}|$bookTitle"

/**
 * O(N) 一次性从已拆好的章节列表提取正文（严禁在 map 内重复调用 `ChapterSplitter.split`）。
 * 返回的 body 列表与 [chapters] 一一对应。
 */
internal fun extractChapterBodiesOnce(text: String, chapters: List<Chapter>): List<String> =
    chapters.map { it.extract(text) }

/** 用于把阅读器传入的章节纯文本与原书 EPUB 章节正文做空白不敏感匹配。 */
internal fun normalizeChapterTextForMatch(raw: String): String =
    raw.filterNot { it.isWhitespace() }

private object DraftCache {
    var text: String? = null
    var title: String? = null
    var key: String? = null

    fun clear() {
        text = null
        title = null
        key = null
    }
}

/**
 * Runs a freshly generated EPUB through [LibraryViewModel.importFiles] so the
 * file is copied into `filesDir/books` AND written to Room `books` (with MD5,
 * size, cover and measured stats) by the normal import pipeline.
 *
 * The staging file is placed under `cacheDir/data-export` (exposed by the app's
 * FileProvider) outside `filesDir/books`, so `AtomicBookStore.reconcile` never
 * treats the staging copy as an orphan. Deletes only the staging copy after the
 * import finishes; the original source file passed in is left untouched.
 *
 * @return null on success, or an error detail string on failure/timeout.
 */
internal suspend fun importEditedEpubIntoLibrary(
    context: Context,
    libraryViewModel: LibraryViewModel,
    epubFile: File,
): String? {
    var staged: File? = null
    return try {
        val exportDir = File(context.cacheDir, "data-export").apply { mkdirs() }
        val baseName = epubFile.nameWithoutExtension
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .take(60)
            .ifBlank { "book" }
        val stagedFile = File(exportDir, "$baseName-${System.currentTimeMillis()}.epub")
        staged = stagedFile
        withContext(Dispatchers.IO) {
            epubFile.copyTo(stagedFile, overwrite = true)
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            stagedFile,
        )

        val idleBefore = withTimeoutOrNull(60_000L) {
            libraryViewModel.importState.first { it !is ImportState.Running }
        } ?: return "Timed out waiting for the previous import to finish"

        withContext(Dispatchers.Main.immediate) {
            libraryViewModel.importFiles(listOf(uri))
        }

        val terminal = withTimeoutOrNull(300_000L) {
            libraryViewModel.importState.first { state ->
                state !== idleBefore && (state is ImportState.Finished || state is ImportState.Idle)
            }
        } ?: return "Import timed out"

        when (terminal) {
            is ImportState.Finished -> {
                if (terminal.error == null && (terminal.imported > 0 || terminal.overwritten > 0)) {
                    null
                } else {
                    terminal.error
                        ?: terminal.failures.firstOrNull()?.reason
                        ?: "Import produced no new book"
                }
            }
            else -> "Import was interrupted"
        }
    } catch (t: Throwable) {
        if (t is CancellationException) throw t
        t.message ?: t.javaClass.simpleName
    } finally {
        staged?.delete()
    }
}

private class LocatedRouteChapter(
    val plainEpubFile: File,
    val ownedTempCopy: File?,
    val chapterId: String,
    val originalHref: String,
    val chapterTitle: String,
)

/**
 * 在原书 EPUB 中定位待替换的章节（优先 `holder.bookKey` + `holder.chapterId`，
 * 其次按书名 + `initialText` 匹配原书章节正文）。找不到返回 null（走纯手动新建 EPUB 回退）。
 */
private suspend fun locateOriginalChapterForRoute(
    context: Context,
    holderBookKey: String?,
    holderChapterId: String?,
    bookTitle: String,
    initialText: String,
): LocatedRouteChapter? = withContext(Dispatchers.IO) {
    val db = KoodoDatabaseProvider.get(context.applicationContext)
    val booksDir = File(context.filesDir, "books")

    val candidateBooks: List<BookEntity> = runCatching {
        val byKey = holderBookKey?.takeIf { it.isNotBlank() }?.let { db.bookDao().getByKey(it) }
        if (byKey != null) {
            listOf(byKey)
        } else if (bookTitle.isNotBlank()) {
            val all = db.bookDao().observeAll().first()
                .filter { it.format.isNullOrBlank() || it.format.equals("epub", ignoreCase = true) ||
                    it.path.orEmpty().contains(".epub", ignoreCase = true) }
            all.sortedWith(
                compareByDescending<BookEntity> { it.name == bookTitle }
                    .thenBy { kotlin.math.abs((it.name.orEmpty().length - bookTitle.length)) },
            ).take(5)
        } else {
            emptyList()
        }
    }.getOrDefault(emptyList())

    for (book in candidateBooks) {
        val resolved = runCatching {
            ReaderFiles.resolveBookFile(
                booksDir = booksDir,
                bookKey = book.key,
                format = book.format ?: "EPUB",
                recordedPath = book.path,
            ) ?: ReaderFiles.resolveBookFile(
                booksDir = booksDir,
                bookKey = book.key,
                format = "epub",
                recordedPath = book.path,
            )
        }.getOrNull() ?: continue

        val plain = runCatching {
            ReaderFiles.decryptForReading(booksDir, resolved, context.cacheDir)
        }.getOrNull() ?: continue

        // 私有副本隔离生命周期，避免清理时影响并发打开的同一本书。
        val ownedCopy: File? = if (runCatching { plain.canonicalPath != resolved.canonicalPath }.getOrDefault(false)) {
            runCatching {
                val dir = File(context.cacheDir, "chapter-editor").apply { mkdirs() }
                val copy = File(dir, "route-plain-${book.key}-${System.currentTimeMillis()}.epub")
                plain.copyTo(copy, overwrite = true)
                copy
            }.getOrNull()
        } else {
            null
        }
        val sourceFile = ownedCopy ?: plain

        val found = runCatching {
            EpubChapterLoader.open(sourceFile).use { loader ->
                val descriptors = loader.descriptors()
                val spineChapters = loader.epubSpine.chapters
                var targetIndex = -1

                if (!holderChapterId.isNullOrBlank()) {
                    val byId = descriptors.indexOfFirst { it.id == holderChapterId }
                    if (byId >= 0) {
                        targetIndex = byId
                    } else if (holderChapterId.startsWith("spine:")) {
                        val ord = holderChapterId.removePrefix("spine:").toIntOrNull()
                        if (ord != null && ord in descriptors.indices) targetIndex = ord
                    }
                }

                if (targetIndex < 0 && initialText.isNotBlank()) {
                    val targetNorm = normalizeChapterTextForMatch(initialText)
                    var fallbackIndex = -1
                    for (i in descriptors.indices) {
                        val rawText = runCatching {
                            loader.load(descriptors[i].id).blocks.joinToString("\n") { b -> b.text }
                        }.getOrNull() ?: continue
                        if (fallbackIndex < 0 && kotlin.math.abs(rawText.length - initialText.length) <= 64) {
                            val loadedNorm = normalizeChapterTextForMatch(rawText)
                            if (loadedNorm == targetNorm) {
                                targetIndex = i
                                break
                            }
                            val prefix = targetNorm.take(120)
                            if (fallbackIndex < 0 && prefix.length >= 20 && loadedNorm.contains(prefix)) {
                                fallbackIndex = i
                            }
                        }
                    }
                    if (targetIndex < 0) targetIndex = fallbackIndex
                }

                if (targetIndex in descriptors.indices) {
                    val zipHref = spineChapters.getOrNull(targetIndex)?.href
                    if (zipHref != null) {
                        LocatedRouteChapter(
                            plainEpubFile = sourceFile,
                            ownedTempCopy = ownedCopy,
                            chapterId = descriptors[targetIndex].id,
                            originalHref = zipHref,
                            chapterTitle = descriptors[targetIndex].title.orEmpty(),
                        )
                    } else {
                        null
                    }
                } else {
                    null
                }
            }
        }.getOrNull()

        if (found != null) return@withContext found
        // 本候选书未定位到目标章节：清理私有临时副本再试下一本。
        ownedCopy?.let { f -> runCatching { f.delete() } }
    }
    null
}

/**
 * Chapter editor route (ShellNav.CHAPTER_EDITOR):
 * - edits [initialText] (with rotation-safe draft cache and debounced split preview);
 * - when opened from an EPUB chapter, replaces (or splits in place) that chapter on the
 *   original EPUB zip base via [EpubZipEditor] (all other chapters/images/CSS kept byte-for-byte)
 *   and imports the result as a NEW book into the library;
 * - when opened manually (Settings, empty holder), builds a fresh EPUB via [EpubWriter].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChapterEditorRoute(
    bookTitle: String,
    initialText: String,
    onBack: () -> Unit,
    libraryViewModel: LibraryViewModel = viewModel(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sessionKey = remember(bookTitle, initialText) {
        chapterEditorDraftSessionKey(ReaderChapterEditorHolder.putCounter, bookTitle, initialText)
    }
    val defaultTitle = defaultEditedBookTitle(bookTitle)

    var bookNameInput by remember(sessionKey) {
        mutableStateOf(
            if (DraftCache.key == sessionKey && DraftCache.title != null) DraftCache.title.orEmpty() else defaultTitle,
        )
    }
    var text by remember(sessionKey) {
        mutableStateOf(
            if (DraftCache.key == sessionKey && DraftCache.text != null) DraftCache.text.orEmpty() else initialText,
        )
    }
    var saving by remember { mutableStateOf(false) }
    var savedMessage by remember { mutableStateOf<String?>(null) }
    var saveFailed by remember { mutableStateOf(false) }
    var routeTempCopy by remember { mutableStateOf<File?>(null) }

    DisposableEffect(sessionKey) {
        onDispose {
            // 若用户中途离开且临时副本已生成，清理私有临时明文。
            routeTempCopy?.let { f -> runCatching { if (f.exists()) f.delete() } }
        }
    }

    val savedOkLabel = t("Saved as a new book on your bookshelf (original book unchanged)")
    val saveFailedLabel = t("Save failed")
    val untitledLabel = t("Untitled")
    val holderEmpty = initialText.isBlank()

    val parserRegex = remember(context) { TxtChapterRules(context).parserRegex }

    // 防抖拆分预览：300ms 在 Default 线程只算一次 ChapterSplitter.split。
    var splitChapters by remember(sessionKey) { mutableStateOf<List<Chapter>>(emptyList()) }
    var splitSourceText by remember(sessionKey) { mutableStateOf<String?>(null) }
    LaunchedEffect(text, parserRegex, sessionKey) {
        val targetText = text
        delay(300L)
        val computed = withContext(Dispatchers.Default) {
            runCatching {
                ChapterSplitter.split(
                    targetText,
                    ChapterSplitter.Options(parserRegex = parserRegex),
                )
            }.getOrDefault(emptyList())
        }
        splitChapters = computed
        splitSourceText = targetText
    }

    val previewLimit = 100

    fun save() {
        if (!canSaveEditedBook(bookNameInput, text, saving)) return
        val currentText = text
        val currentParserRegex = parserRegex
        val cleanTitle = bookNameInput.trim()
        saving = true
        saveFailed = false
        scope.launch {
            var errorDetail: String? = null
            var outFile: File? = null
            var ownedCopy: File? = null
            try {
                val out = withContext(Dispatchers.IO) {
                    // 拆分只做一次（预览结果已匹配当前文本时直接复用），随后一次性提取正文。
                    val chapters = if (splitSourceText == currentText && splitChapters.isNotEmpty()) {
                        splitChapters
                    } else {
                        withContext(Dispatchers.Default) {
                            ChapterSplitter.split(
                                currentText,
                                ChapterSplitter.Options(parserRegex = currentParserRegex),
                            )
                        }
                    }
                    val bodies = extractChapterBodiesOnce(currentText, chapters)
                    val parts = chapters.zip(bodies).filter { (_, body) -> body.isNotBlank() }
                    require(parts.isNotEmpty()) { "Edited text produced no non-empty chapter content" }

                    val stagingDir = File(context.cacheDir, "chapter-editor").apply { mkdirs() }
                    val target = File(stagingDir, "edited-${System.currentTimeMillis()}.epub")

                    // 优先在原书 EPUB zip 基底上原位替换/拆章（其它章节原字节保留）。
                    val located = locateOriginalChapterForRoute(
                        context = context,
                        holderBookKey = ReaderChapterEditorHolder.bookKey,
                        holderChapterId = ReaderChapterEditorHolder.chapterId,
                        bookTitle = bookTitle,
                        initialText = initialText,
                    )
                    if (located != null) {
                        ownedCopy = located.ownedTempCopy
                        routeTempCopy = located.ownedTempCopy
                        try {
                            val newChapters = parts.map { (chapter, body) ->
                                EpubZipEditor.NewChapter(
                                    title = chapter.title.ifBlank { cleanTitle },
                                    bodyText = body,
                                    sourceChapterId = located.chapterId,
                                )
                            }
                            EpubZipEditor.repack(
                                sourceEpub = located.plainEpubFile,
                                outFile = target,
                                edits = listOf(
                                    EpubZipEditor.ChapterEdit(
                                        chapterId = located.chapterId,
                                        originalHref = located.originalHref,
                                        newChapters = newChapters,
                                    ),
                                ),
                                newBookTitle = cleanTitle.ifBlank { null },
                            )
                        } finally {
                            located.ownedTempCopy?.let { f -> runCatching { f.delete() } }
                            routeTempCopy = null
                        }
                    } else {
                        // 纯手动文本入口（或定位不到原书原章）回退新建独立 EPUB。
                        EpubWriter.write(
                            target,
                            title = cleanTitle,
                            author = null,
                            chapters = parts.map { (chapter, body) ->
                                EpubWriter.Chapter(title = chapter.title.ifBlank { cleanTitle }, body = body)
                            },
                        )
                    }
                    target
                }
                outFile = out
                errorDetail = importEditedEpubIntoLibrary(context, libraryViewModel, out)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorDetail = e.message ?: e.javaClass.simpleName
            } finally {
                outFile?.delete()
                ownedCopy?.let { runCatching { it.delete() } }
                routeTempCopy = null
                saving = false
            }
            saveFailed = errorDetail != null
            savedMessage = if (errorDetail == null) {
                DraftCache.clear()
                ReaderChapterEditorHolder.clear()
                savedOkLabel
            } else {
                "$saveFailedLabel: $errorDetail"
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(t("Chapter editor")) },
                navigationIcon = {
                    IconButton(onClick = onBack, enabled = !saving) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = t("Back"))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Spacer(Modifier.height(8.dp))
            if (holderEmpty) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            text = t("No chapter text was passed from a book. You can enter a book title and text below to create a brand-new EPUB in your library, or go back."),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                            TextButton(onClick = onBack, enabled = !saving) {
                                Text(t("Back"))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
            OutlinedTextField(
                value = bookNameInput,
                onValueChange = {
                    bookNameInput = it
                    DraftCache.title = it
                    DraftCache.text = text
                    DraftCache.key = sessionKey
                    savedMessage = null
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(t("Book title")) },
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    DraftCache.text = it
                    DraftCache.title = bookNameInput
                    DraftCache.key = sessionKey
                    savedMessage = null
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(360.dp),
                label = { Text(t("Chapter text")) },
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = t("Split preview") + " · " + splitChapters.size + " " + t("Chapters"),
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(4.dp))
            // 最多渲染前 100 个标题，避免无懒加载 Column 中渲染数万标题导致 OOM。
            splitChapters.take(previewLimit).forEach { chapter ->
                Text(
                    chapter.title.ifEmpty { untitledLabel },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (splitChapters.size > previewLimit) {
                Text(
                    text = t("Showing {shown} of {total}")
                        .replace("{shown}", previewLimit.toString())
                        .replace("{total}", splitChapters.size.toString()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(
                    onClick = { save() },
                    enabled = canSaveEditedBook(bookNameInput, text, saving),
                ) {
                    if (saving) {
                        CircularProgressIndicator(
                            modifier = Modifier.height(16.dp).width(16.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Text(t("Save as new book"))
                    }
                }
                TextButton(
                    onClick = {
                        text = initialText
                        bookNameInput = defaultTitle
                        DraftCache.clear()
                        savedMessage = null
                    },
                    enabled = !saving,
                ) {
                    Text(t("Reset"))
                }
            }
            savedMessage?.let { message ->
                Spacer(Modifier.height(8.dp))
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (saveFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = t("Saving creates a new EPUB book in the library — the original file is never modified."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}

/**
 * Passes the chapter being edited from the reader into the editor route:
 * a full chapter is far too large for navigation arguments, so it travels
 * through this process-wide slot.
 *
 * [take] is non-destructive so Activity recreation (rotation / dark-mode change)
 * in `ShellNavHost`'s `remember { ReaderChapterEditorHolder.take() }` still
 * receives `(bookTitle, chapterText)`. [put] clears any previous draft cache so
 * opening a new chapter never resurrects the previous chapter's edits.
 */
object ReaderChapterEditorHolder {
    var pending: Pair<String, String>? = null

    var bookKey: String? = null
        private set

    var chapterId: String? = null
        private set

    var putCounter: Long = 0L
        private set

    fun put(bookTitle: String, text: String, bookKey: String? = null, chapterId: String? = null) {
        pending = bookTitle to text
        this.bookKey = bookKey
        this.chapterId = chapterId
        putCounter++
        DraftCache.clear()
    }

    fun take(): Pair<String, String> = pending ?: ("" to "")

    fun clear() {
        pending = null
        bookKey = null
        chapterId = null
        putCounter++
        DraftCache.clear()
    }
}
