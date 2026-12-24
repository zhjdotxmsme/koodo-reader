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
import com.koodoreader.core.importer.EpubWriter
import com.koodoreader.engine.text.ChapterSplitter
import com.koodoreader.reader.shell.t
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal fun defaultEditedBookTitle(bookTitle: String): String =
    if (bookTitle.isBlank()) "" else "$bookTitle (edited)"

internal fun canSaveEditedBook(title: String, text: String, saving: Boolean): Boolean =
    !saving && title.trim().isNotEmpty() && text.isNotBlank()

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

        // Never attach to a different batch's state: wait until idle first.
        val idleBefore = withTimeoutOrNull(60_000L) {
            libraryViewModel.importState.first { it !is ImportState.Running }
        } ?: return "Timed out waiting for the previous import to finish"

        // Launch on Main. viewModelScope uses Main.immediate, so importFiles sets
        // state to a fresh Running instance before returning on Main.
        withContext(Dispatchers.Main.immediate) {
            libraryViewModel.importFiles(listOf(uri))
        }

        // Match a state instance emitted strictly after our call (all Running /
        // Finished emissions allocate fresh data instances), avoiding stale
        // Finished values from an earlier import.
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

/**
 * Chapter editor route (ShellNav.CHAPTER_EDITOR):
 * - when opened from a chapter with [initialText] present, edits that text and
 *   saves it as a NEW EPUB imported into Room (original file never modified);
 * - when opened from Settings with an empty holder, shows a friendly hint and
 *   lets the user type a new book title + text manually, then saves it as a new
 *   EPUB into the library.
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
    val defaultTitle = remember(bookTitle) { defaultEditedBookTitle(bookTitle) }
    var bookNameInput by remember { mutableStateOf(defaultTitle) }
    var text by remember { mutableStateOf(initialText) }
    var saving by remember { mutableStateOf(false) }
    var savedMessage by remember { mutableStateOf<String?>(null) }
    var saveFailed by remember { mutableStateOf(false) }

    val savedOkLabel = t("Saved as a new book on your bookshelf (original book unchanged)")
    val saveFailedLabel = t("Save failed")
    val untitledLabel = t("Untitled")
    val holderEmpty = initialText.isBlank()

    // 拆分预览：与保存时的切分完全一致（同一 ChapterSplitter + 用户正则）。
    val parserRegex = TxtChapterRules(context).parserRegex
    val splitRawTitles = remember(text, parserRegex) {
        ChapterSplitter.split(
            text,
            ChapterSplitter.Options(parserRegex = parserRegex),
        ).map { it.title }
    }
    val splitTitles = splitRawTitles.map { it.ifEmpty { untitledLabel } }

    fun save() {
        if (!canSaveEditedBook(bookNameInput, text, saving)) return
        saving = true
        scope.launch {
            var errorDetail: String? = null
            var outFile: File? = null
            try {
                val cleanTitle = bookNameInput.trim()
                val out = withContext(Dispatchers.IO) {
                    val stagingDir = File(context.cacheDir, "chapter-editor").apply { mkdirs() }
                    File(stagingDir, "manual-edited-${System.currentTimeMillis()}.epub").also { target ->
                        EpubWriter.write(
                            target,
                            title = cleanTitle,
                            author = null,
                            chapters = splitTitles.mapIndexed { i, title ->
                                EpubWriter.Chapter(title, bodyFor(text, parserRegex, i))
                            },
                        )
                    }
                }
                outFile = out
                errorDetail = importEditedEpubIntoLibrary(context, libraryViewModel, out)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorDetail = e.message ?: e.javaClass.simpleName
            } finally {
                outFile?.delete()
                saving = false
            }
            saveFailed = errorDetail != null
            savedMessage = if (errorDetail == null) {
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
                    savedMessage = null
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(360.dp),
                label = { Text(t("Chapter text")) },
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = t("Split preview") + " · " + splitTitles.size + " " + t("Chapters"),
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(4.dp))
            splitTitles.forEach { title ->
                Text(
                    title,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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

/** The body of the i-th split chapter (offsets from the same splitter). */
private fun bodyFor(text: String, parserRegex: String, index: Int): String {
    val chapters = ChapterSplitter.split(
        text,
        ChapterSplitter.Options(parserRegex = parserRegex),
    )
    val chapter = chapters.getOrNull(index) ?: return ""
    return chapter.extract(text)
}

/**
 * Passes the chapter being edited from the reader into the editor route:
 * a full chapter is far too large for navigation arguments, so it travels
 * through this process-wide slot (put on entry click, take on route entry).
 */
object ReaderChapterEditorHolder {
    var pending: Pair<String, String>? = null

    fun put(bookTitle: String, text: String) {
        pending = bookTitle to text
    }

    fun take(): Pair<String, String> =
        pending.also { pending = null } ?: ("" to "")
}
