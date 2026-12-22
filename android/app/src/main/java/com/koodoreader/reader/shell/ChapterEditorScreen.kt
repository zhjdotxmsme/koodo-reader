package com.koodoreader.reader.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
 * The per-chapter text editor for EPUB books (D-EDIT-03 V1, overwrite route).
 *
 * Full-screen [Dialog] rather than a NavHost route: the shelf already models
 * "pick a book → do something to it" as overlay state ([BookMetadataDialog]
 * precedent), and a dialog needs no route-table churn.
 *
 * V1 semantics: plain-text rebuild of one chapter at a time (styles dropped,
 * paragraphs rebuilt from blank lines); saving rebuilds the whole package
 * through [EpubWriter] into a sibling `.part` file, then atomically swaps it
 * over the original. The user reopens the book to see the change.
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
                                saving = true
                                scope.launch {
                                    val message = withContext(Dispatchers.IO) {
                                        // Rebuild the whole package from the
                                        // chapter texts (edited + untouched):
                                        // EpubWriter emits mimetype/container/
                                        // OPF/NCX/chapters, so the result opens
                                        // like any book.
                                        val tmp = File(target.parentFile, target.name + ".repack.part")
                                        val chapters = hrefs.mapIndexed { index, _ ->
                                            val body = if (index == editingIndex) {
                                                editingText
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
                                            tmp,
                                            title = bookName,
                                            author = originalAuthor,
                                            chapters = chapters,
                                            language = originalLanguage,
                                            identifier = null,
                                            cover = originalCover,
                                        )
                                        val swapped =
                                            tmp.renameTo(target) || run {
                                                tmp.copyTo(target, overwrite = true)
                                                tmp.delete()
                                                true
                                            }
                                        if (swapped) viewModel.markRepacked(bookKey)
                                        "Saved — reopen the book to see changes"
                                    }
                                    saving = false
                                    savedMessage = message
                                    if (message.startsWith("Saved")) editingIndex = -1
                                }
                            },
                            enabled = !saving,
                        ) { Text(t("Save")) }
                    }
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
