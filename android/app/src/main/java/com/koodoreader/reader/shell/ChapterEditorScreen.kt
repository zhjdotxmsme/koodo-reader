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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import com.koodoreader.core.data.KoodoDatabaseProvider
import com.koodoreader.core.importer.EpubChapterLoader
import com.koodoreader.core.importer.EpubSpine
import com.koodoreader.core.importer.EpubToc
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 仅当至少一个章节被用户真正修改、且没有未恢复的章节读取错误时允许保存新书。
 * 纯函数，便于 JVM 单测锁定「读章失败禁止保存」与「未改动不整本重写」策略。
 */
internal fun canSaveEditedEpubChapters(
    hasLoadError: Boolean,
    hasChapterLoadError: Boolean,
    saving: Boolean,
    editedBodies: Map<Int, String>,
    chapterOpening: Boolean = false,
): Boolean =
    !hasLoadError && !hasChapterLoadError && !saving && !chapterOpening &&
        editedBodies.isNotEmpty() && editedBodies.values.all { it.isNotBlank() }

/**
 * Per-chapter text editor for EPUB books (D-EDIT-03, non-destructive copy).
 *
 * Uses the original EPUB (decrypted first if `.enc`) as the zip base via [EpubZipEditor]:
 * only chapters the user actually edited are replaced in place; every other chapter,
 * image, stylesheet, font and metadata entry is copied byte-for-byte from the original zip.
 * Saving imports the resulting EPUB as a NEW book — the original file is never modified.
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

    var loading by remember(bookKey) { mutableStateOf(true) }
    var loadError by remember(bookKey) { mutableStateOf<String?>(null) }
    var sourceFile by remember(bookKey) { mutableStateOf<File?>(null) }
    var tempPlainCopy by remember(bookKey) { mutableStateOf<File?>(null) }

    var labels by remember(bookKey) { mutableStateOf<List<String>>(emptyList()) }
    var chapterIds by remember(bookKey) { mutableStateOf<List<String>>(emptyList()) }
    var hrefs by remember(bookKey) { mutableStateOf<List<String>>(emptyList()) }

    var chapterTexts by remember(bookKey) { mutableStateOf<Map<Int, String>>(emptyMap()) }
    var editedBodies by remember(bookKey) { mutableStateOf<Map<Int, String>>(emptyMap()) }

    var editingIndex by remember(bookKey) { mutableStateOf(-1) }
    var editingText by remember(bookKey) { mutableStateOf("") }
    var chapterOpening by remember(bookKey) { mutableStateOf(false) }
    var chapterLoadError by remember(bookKey) { mutableStateOf<String?>(null) }
    var failedChapterIndex by remember(bookKey) { mutableStateOf<Int?>(null) }

    var saving by remember(bookKey) { mutableStateOf(false) }
    var savedMessage by remember(bookKey) { mutableStateOf<String?>(null) }

    // 清理本编辑器自己复制出的临时明文文件（绝不删用户原书或共享 open-decrypted 文件）。
    DisposableEffect(bookKey) {
        onDispose {
            tempPlainCopy?.let { f -> runCatching { if (f.exists()) f.delete() } }
        }
    }

    LaunchedEffect(bookKey) {
        loading = true
        loadError = null
        try {
            val resolvedBookEntity = withContext(Dispatchers.IO) {
                runCatching { KoodoDatabaseProvider.get(context.applicationContext).bookDao().getByKey(bookKey) }
                    .getOrNull()
            }
            val resolved = withContext(Dispatchers.IO) {
                ReaderFiles.resolveBookFile(
                    booksDir = booksDir,
                    bookKey = bookKey,
                    format = resolvedBookEntity?.format ?: "EPUB",
                    recordedPath = resolvedBookEntity?.path,
                ) ?: ReaderFiles.resolveBookFile(
                    booksDir = booksDir,
                    bookKey = bookKey,
                    format = null,
                    recordedPath = resolvedBookEntity?.path,
                )
            }
            if (resolved == null || !resolved.isFile) {
                loadError = "Book file unavailable"
                loading = false
                return@LaunchedEffect
            }

            val plaintext = withContext(Dispatchers.IO) {
                ReaderFiles.decryptForReading(booksDir, resolved, context.cacheDir)
            }
            if (plaintext == null || !plaintext.isFile) {
                loadError = "Failed to decrypt or read book file"
                loading = false
                return@LaunchedEffect
            }

            // 若来源是解密临时文件，再复制一份本编辑器私有副本，便于独立生命周期清理。
            val workingFile = if (plaintext.canonicalPath != resolved.canonicalPath) {
                withContext(Dispatchers.IO) {
                    val dir = File(context.cacheDir, "chapter-editor").apply { mkdirs() }
                    val copy = File(dir, "plain-$bookKey-${System.currentTimeMillis()}.epub")
                    plaintext.copyTo(copy, overwrite = true)
                    tempPlainCopy = copy
                    copy
                }
            } else {
                plaintext
            }

            withContext(Dispatchers.IO) {
                EpubSpine.open(workingFile).use { opened ->
                    hrefs = opened.chapters.map { it.href }
                    chapterIds = opened.chapters.mapIndexed { index, chapter ->
                        // Same id scheme EpubChapterLoader uses ("idref:<idref>" or "spine:<order>").
                        if (chapter.idref.isNotBlank()) "idref:${chapter.idref}" else "spine:$index"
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
            sourceFile = workingFile
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            loadError = t.message ?: t.javaClass.simpleName
        } finally {
            loading = false
        }
    }

    fun openChapterForEditing(index: Int) {
        val file = sourceFile
        val id = chapterIds.getOrNull(index)
        if (file == null || id == null) {
            failedChapterIndex = index
            chapterLoadError = "Book chapter source is not available"
            return
        }
        chapterOpening = true
        chapterLoadError = null
        scope.launch {
            val loaded = runCatching {
                withContext(Dispatchers.IO) {
                    EpubChapterLoader.open(file).use { loader ->
                        loader.load(id).blocks.joinToString("\n\n") { it.text }
                    }
                }
            }
            chapterOpening = false
            loaded.fold(
                onSuccess = { text ->
                    chapterTexts = chapterTexts + (index to text)
                    editingText = editedBodies[index] ?: text
                    editingIndex = index
                    chapterLoadError = null
                    failedChapterIndex = null
                    savedMessage = null
                },
                onFailure = { err ->
                    // 读取失败绝不以 "" 充当原文进入编辑或保存！
                    editingIndex = -1
                    failedChapterIndex = index
                    chapterLoadError = "$saveFailedLabel: ${err.message ?: err.javaClass.simpleName}"
                },
            )
        }
    }

    fun saveEditedBook() {
        val base = sourceFile ?: return
        if (!canSaveEditedEpubChapters(
                hasLoadError = loadError != null,
                hasChapterLoadError = chapterLoadError != null,
                saving = saving,
                editedBodies = editedBodies,
                chapterOpening = chapterOpening,
            )
        ) return

        val editsSnapshot = editedBodies.toMap()
        val hrefsSnapshot = hrefs.toList()
        val idsSnapshot = chapterIds.toList()
        val labelsSnapshot = labels.toList()
        saving = true
        savedMessage = null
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
                    val targets = hrefsSnapshot.mapIndexed { index, href ->
                        EpubZipEditor.ChapterTarget(
                            chapterId = idsSnapshot[index],
                            originalHref = href,
                            title = labelsSnapshot.getOrElse(index) { "" },
                        )
                    }
                    val edits = editsSnapshot.entries.sortedBy { it.key }.map { (index, body) ->
                        EpubZipEditor.ChapterEdit(
                            chapterId = idsSnapshot[index],
                            originalHref = hrefsSnapshot[index],
                            newChapters = listOf(
                                EpubZipEditor.NewChapter(
                                    title = labelsSnapshot.getOrElse(index) { "" }.ifBlank { "Chapter ${index + 1}" },
                                    bodyText = body,
                                    sourceChapterId = idsSnapshot[index],
                                ),
                            ),
                        )
                    }
                    EpubZipEditor.repack(
                        sourceEpub = base,
                        outFile = out,
                        edits = edits,
                        targets = targets,
                        newBookTitle = defaultEditedBookTitle(bookName).ifBlank { null },
                    )
                    out
                }
                tmpFile = tmp
                importEditedEpubIntoLibrary(context, viewModel, tmp)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                t.message ?: t.javaClass.simpleName
            } finally {
                tmpFile?.delete()
            }
            saving = false
            if (errorDetail == null) {
                tempPlainCopy?.let { runCatching { it.delete() } }
                tempPlainCopy = null
                Toast.makeText(context, savedToastText, Toast.LENGTH_LONG).show()
                onDismiss()
            } else {
                savedMessage = "$saveFailedLabel: $errorDetail"
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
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

                    editingIndex < 0 -> Column(modifier = Modifier.fillMaxSize()) {
                        chapterLoadError?.let { err ->
                            Text(err, color = MaterialTheme.colorScheme.error)
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                TextButton(
                                    onClick = {
                                        failedChapterIndex?.let { openChapterForEditing(it) }
                                    },
                                    enabled = !chapterOpening && failedChapterIndex != null,
                                ) { Text(t("Retry")) }
                                TextButton(onClick = { onDismiss() }, enabled = !saving) {
                                    Text(t("Back"))
                                }
                            }
                        }
                        LazyColumn(modifier = Modifier.weight(1f)) {
                            items(count = hrefs.size, key = { index -> "chapter:$index:${hrefs[index]}" }) { index ->
                                TextButton(
                                    onClick = { openChapterForEditing(index) },
                                    enabled = !chapterOpening,
                                ) {
                                    val editedMark = if (editedBodies.containsKey(index)) " *" else ""
                                    Text(labels.getOrNull(index).orEmpty() + editedMark)
                                }
                            }
                        }
                        if (chapterOpening) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp))
                        }
                        if (editedBodies.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TextButton(
                                    onClick = { saveEditedBook() },
                                    enabled = canSaveEditedEpubChapters(
                                        hasLoadError = loadError != null,
                                        hasChapterLoadError = chapterLoadError != null,
                                        saving = saving,
                                        editedBodies = editedBodies,
                                        chapterOpening = chapterOpening,
                                    ),
                                ) {
                                    Text(t("Save as new book") + " (" + editedBodies.size + ")")
                                }
                                TextButton(onClick = { onDismiss() }, enabled = !saving) {
                                    Text(t("Back"))
                                }
                            }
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
                            onValueChange = { newText ->
                                editingText = newText
                                val currentIndex = editingIndex
                                val updated = editedBodies.toMutableMap()
                                if (currentIndex >= 0) {
                                    if (newText == chapterTexts[currentIndex]) {
                                        updated.remove(currentIndex)
                                    } else {
                                        updated[currentIndex] = newText
                                    }
                                }
                                editedBodies = updated
                                savedMessage = null
                            },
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
                                onClick = { saveEditedBook() },
                                enabled = canSaveEditedEpubChapters(
                                    hasLoadError = loadError != null,
                                    hasChapterLoadError = chapterLoadError != null,
                                    saving = saving,
                                    editedBodies = editedBodies,
                                    chapterOpening = chapterOpening,
                                ),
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
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}
