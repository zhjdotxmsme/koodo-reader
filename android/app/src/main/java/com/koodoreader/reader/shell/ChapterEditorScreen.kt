package com.koodoreader.reader.shell

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.koodoreader.core.importer.BookCover
import com.koodoreader.core.importer.EpubBook
import com.koodoreader.core.importer.EpubChapterLoader
import com.koodoreader.core.importer.EpubSpine
import com.koodoreader.core.importer.EpubToc
import com.koodoreader.core.importer.EpubWriter
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Per-chapter text editor for EPUB books (D-EDIT-03 V1, non-destructive copy).
 *
 * The original EPUB file is NEVER overwritten (so images, links, inline styles
 * and original CFI/bookmarks stay intact). Saving rebuilds the chapter texts
 * (with the edited chapter's text) via [EpubWriter] into a new
 * `-edited-<timestamp>.epub` file and runs it through
 * [LibraryViewModel.importFiles] — which copies it into `filesDir/books` and
 * inserts a real Room `books` row. On success it toasts that a new book was
 * added and closes; on failure it keeps the dialog and the user's text open.
 */
@Composable
fun ChapterEditorDialog(
    bookKey: String,
    bookName: String,
    booksDir: File,
    onDismiss: () -> Unit,
    viewModel: LibraryViewModel,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val savedToastText = t("Saved as a new book on your bookshelf (original book unchanged)")
    val saveFailedLabel = t("Save failed")
    val resolved = remember(bookKey) {
        ReaderFiles.resolveBookFile(
            booksDir = booksDir,
            bookKey = bookKey,
            format = "EPUB",
            recordedPath = null,
        )
    }
    val file: File? = resolved

    var loading by remember { mutableStateOf(file != null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var hrefs by remember { mutableStateOf<List<String>>(emptyList()) }
    var labels by remember { mutableStateOf<List<String>>(emptyList()) }
    var chapterIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var editingIndex by remember { mutableStateOf(-1) }
    var editingText by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var savedMessage by remember { mutableStateOf<String?>(null) }
    var originalAuthor by remember { mutableStateOf<String?>(null) }
    var originalLanguage by remember { mutableStateOf<String?>(null) }
    var originalCover by remember { mutableStateOf<BookCover?>(null) }

    LaunchedEffect(file) {
        val target = file ?: run {
            loadError = "Book file unavailable"
            loading = false
            return@LaunchedEffect
        }
        runCatching {
            withContext(Dispatchers.IO) {
                val parsed = EpubBook.parse(target)
                originalAuthor = parsed.metadata.creator
                originalCover = parsed.cover
                originalLanguage = readLanguage(target)
                EpubSpine.open(target).use { opened ->
                    hrefs = opened.chapters.map { it.href }
                    chapterIds = opened.chapters.mapIndexed { index, chapter ->
                        // Same id scheme EpubChapterLoader uses.
                        "idref:" + chapter.idref.ifBlank { "spine:$index" }
                    }
                    val tocByHref = EpubToc.parse(opened)
                        .filter { it.href.isNotBlank() }
                        .associateBy { it.href }
                    labels = opened.chapters.map { chapter ->
                        tocByHref[chapter.href]?.label
                            ?: chapter.href.substringAfterLast('/')
                    }
                }
            }
        }.onFailure { loadError = it.message ?: it.javaClass.simpleName }
        loading = false
    }

    Dialog(
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        // Dialog 全屏时自身没有背景：不加 Surface 会透出下面的书架内容。
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
            ) {
            Text(bookName, style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))

            when {
                loading -> Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator()
                }

                loadError != null -> Text(
                    loadError.orEmpty(),
                    color = MaterialTheme.colorScheme.error,
                )

                editingIndex < 0 -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(hrefs.size) { index ->
                        TextButton(onClick = {
                            scope.launch {
                                val id = chapterIds.getOrNull(index) ?: return@launch
                                editingText = runCatching {
                                    withContext(Dispatchers.IO) {
                                        EpubChapterLoader.open(file!!).use { loader ->
                                            loader.load(id).blocks
                                                .joinToString("\n\n") { it.text }
                                        }
                                    }
                                }.getOrDefault("")
                                editingIndex = index
                            }
                        }) { Text(labels.getOrNull(index).orEmpty()) }
                    }
                }

                else -> {
                    Text(
                        labels.getOrNull(editingIndex).orEmpty(),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = editingText,
                        onValueChange = { editingText = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    )
                    Row {
                        TextButton(
                            onClick = { editingIndex = -1 },
                            enabled = !saving,
                        ) { Text(t("Back")) }
                        Spacer(Modifier.width(8.dp))
                        TextButton(
                            onClick = {
                                val target = file ?: return@TextButton
                                if (saving) return@TextButton
                                saving = true
                                savedMessage = null
                                val editedChapterIndex = editingIndex
                                val editedBody = editingText
                                scope.launch {
                                    var tmpFile: File? = null
                                    val errorDetail: String? = try {
                                        val tmp = withContext(Dispatchers.IO) {
                                            val stagingDir = File(context.cacheDir, "chapter-editor").apply { mkdirs() }
                                            val safeBase = bookName.ifBlank { "book" }
                                                .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                                                .take(50)
                                            val out = File(
                                                stagingDir,
                                                "$safeBase-edited-${System.currentTimeMillis()}.epub",
                                            )
                                            val chapters = hrefs.mapIndexed { index, _ ->
                                                val body = if (index == editedChapterIndex) {
                                                    editedBody
                                                } else {
                                                    runCatching {
                                                        EpubChapterLoader.open(target).use { loader ->
                                                            loader.load(chapterIds[index]).blocks
                                                                .joinToString("\n\n") { it.text }
                                                        }
                                                    }.getOrDefault("")
                                                }
                                                EpubWriter.Chapter(
                                                    title = labels.getOrNull(index).orEmpty(),
                                                    body = body,
                                                )
                                            }
                                            EpubWriter.write(
                                                out,
                                                title = "$bookName (edited)",
                                                author = originalAuthor,
                                                chapters = chapters.ifEmpty {
                                                    listOf(EpubWriter.Chapter(bookName.ifBlank { "Chapter" }, editedBody))
                                                },
                                                language = originalLanguage,
                                                identifier = null,
                                                cover = originalCover,
                                            )
                                            out
                                        }
                                        tmpFile = tmp
                                        importEditedEpubIntoLibrary(context, viewModel, tmp)
                                    } catch (t: Throwable) {
                                        if (t is kotlinx.coroutines.CancellationException) throw t
                                        t.message ?: t.javaClass.simpleName
                                    } finally {
                                        tmpFile?.delete()
                                    }
                                    saving = false
                                    if (errorDetail == null) {
                                        Toast.makeText(context, savedToastText, Toast.LENGTH_LONG).show()
                                        onDismiss()
                                    } else {
                                        savedMessage = "$saveFailedLabel: $errorDetail"
                                    }
                                }
                            },
                            enabled = !saving,
                        ) {
                            if (saving) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Text(t("Save as new book"))
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = t("A new edited EPUB will be saved to your bookshelf; the original book file is not changed."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    savedMessage?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            }
        }
    }
}

/** Read the first `dc:language` value from [file], if any. */
private fun readLanguage(file: File): String? = runCatching {
    EpubSpine.open(file).use { spine ->
        val opf = spine.readTextResource(spine.opfHref) ?: return@use null
        Regex("""<dc:language[^>]*>(.*?)</dc:language>""", RegexOption.IGNORE_CASE)
            .find(opf)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }
    }
}.getOrNull()
