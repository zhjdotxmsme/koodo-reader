package com.koodoreader.reader.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import com.koodoreader.core.importer.BookSource
import com.koodoreader.core.importer.EpubWriter
import com.koodoreader.core.importer.ImportOutcome
import com.koodoreader.core.importer.ImportPipeline
import com.koodoreader.engine.text.ChapterSplitter
import com.koodoreader.reader.shell.t
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Chapter editor (D-EDIT-03): edit a chapter's text, split it into chapters
 * (custom regex from [TxtChapterRules], or the built-in title rules), and
 * save the result as a NEW EPUB book through the normal import pipeline.
 *
 * The original book file is never modified: the output is a fresh EPUB whose
 * MD5 necessarily differs, so it lands as a separate library entry — that is
 * what makes "reopen and it still reads" hold by construction.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChapterEditorRoute(
    bookTitle: String,
    initialText: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf(initialText) }
    var saving by remember { mutableStateOf(false) }
    var savedMessage by remember { mutableStateOf<String?>(null) }

    // 拆分预览：与保存时的切分完全一致（同一 ChapterSplitter + 用户正则）。
    // t() 是 Composable：remember 的计算块里只算原始标题，本地化在组合层做。
    val parserRegex = TxtChapterRules(context).parserRegex
    val splitRawTitles = remember(text, parserRegex) {
        ChapterSplitter.split(
            text,
            ChapterSplitter.Options(parserRegex = parserRegex),
        ).map { it.title }
    }
    val splitTitles = splitRawTitles.map { it.ifEmpty { "Untitled" } }

    fun save() {
        if (saving || text.isBlank()) return
        saving = true
        scope.launch {
            // t() 是 Composable，不能进 try-catch：保存的是原始串/键，本地化
            // 在组合层完成。
            var outcomeText: String? = null
            var failureKey: String? = null
            try {
                val out = File(
                    context.cacheDir,
                    "repack-${System.currentTimeMillis()}.epub",
                )
                withContext(Dispatchers.IO) {
                    EpubWriter.write(
                        out,
                        title = "$bookTitle (edited)",
                        author = null,
                        chapters = splitTitles.mapIndexed { i, title ->
                            // Titles carry the split text via Chapter.extract;
                            // rebuild the body from the split offsets instead.
                            EpubWriter.Chapter(title, bodyFor(text, parserRegex, i))
                        },
                    )
                }
                val booksOut = File(context.filesDir, "books")
                val pipeline = ImportPipeline()
                val outcome = withContext(Dispatchers.IO) {
                    pipeline.importBook(
                        BookSource(
                            name = out.name,
                            openStream = { out.inputStream() },
                            size = out.length(),
                        ),
                        booksOut,
                    )
                }
                when (outcome) {
                    is ImportOutcome.Success -> outcomeText =
                        "Saved as a new book" + ": " + outcome.record.name.orEmpty()
                    is ImportOutcome.Failure -> failureKey = "Save failed"
                    else -> failureKey = "Save failed"
                }
                out.delete()
            } catch (e: Exception) {
                failureKey = "Save failed"
                outcomeText = e.message ?: e.javaClass.simpleName
            } finally {
                saving = false
                // t() 是 Composable，不能出现在 launch/try-catch 里：这里只
                // 存原始键/文本，本地化发生在下面的组合层。
                savedMessage = when {
                    outcomeText != null && failureKey == null -> "SAVED: $outcomeText"
                    failureKey != null -> "FAILED: $failureKey" +
                        (outcomeText?.let { ": $it" } ?: "")
                    else -> null
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(t("Chapter editor")) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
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
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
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
                    enabled = !saving && text.isNotBlank(),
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
                TextButton(onClick = { text = initialText; savedMessage = null }) {
                    Text(t("Reset"))
                }
            }
            savedMessage?.let { message ->
                val localized = if (message.startsWith("SAVED: ")) {
                    t("Saved as a new book") + ": " + message.removePrefix("SAVED: ")
                } else if (message.startsWith("FAILED: ")) {
                    t("Save failed") + message.removePrefix("FAILED: ")
                } else {
                    message
                }
                Spacer(Modifier.height(8.dp))
                Text(localized, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = t(
                    "Saving creates a new EPUB book in the library — the " +
                        "original file is never modified.",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
