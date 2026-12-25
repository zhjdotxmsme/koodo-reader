package com.koodoreader.reader.shell.notes

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.koodoreader.core.data.KoodoDatabaseProvider
import com.koodoreader.core.data.entity.NoteEntity
import com.koodoreader.engine.annotate.AnnotationKind
import com.koodoreader.engine.annotate.HighlightColor
import com.koodoreader.feature.stats.IsoDay
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.NoteListItem
import com.koodoreader.reader.shell.NoteTags
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedCard
import com.koodoreader.reader.shell.ui.ReedChip
import com.koodoreader.reader.shell.ui.ReedDivider
import com.koodoreader.reader.shell.ui.ReedIcon
import com.koodoreader.reader.shell.ui.ReedIconButton
import com.koodoreader.reader.shell.ui.ReedMenuItem
import com.koodoreader.reader.shell.ui.ReedMoreButton
import com.koodoreader.reader.shell.ui.ReedNoteExcerpt
import com.koodoreader.reader.shell.ui.ReedPopupMenu
import com.koodoreader.reader.shell.ui.ReedRow
import com.koodoreader.reader.shell.ui.ReedSearchBar
import com.koodoreader.reader.shell.ui.ReedSheet
import com.koodoreader.reader.shell.ui.ReedSheetHeader
import com.koodoreader.reader.shell.ui.ReedSwitch
import com.koodoreader.reader.shell.ui.formatNoteTime
import com.koodoreader.reader.shell.ui.noteTimestampOrNull
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ── Display preferences ("notes_display") ───────────────────────────────────

private const val PREFS_FILE = "notes_display"
private const val KEY_SHOW_TAGS = "show_tags"
private const val KEY_SHOW_TIME = "show_time"
private const val KEY_COMPACT = "compact"

@Stable
internal class NotesDisplayPrefsState(
    private val prefs: SharedPreferences,
    initialShowTags: Boolean,
    initialShowTime: Boolean,
    initialCompact: Boolean,
) {
    var showTags by mutableStateOf(initialShowTags)
        private set
    var showTime by mutableStateOf(initialShowTime)
        private set
    var compact by mutableStateOf(initialCompact)
        private set

    fun updateShowTags(value: Boolean) {
        showTags = value
        prefs.edit().putBoolean(KEY_SHOW_TAGS, value).apply()
    }

    fun updateShowTime(value: Boolean) {
        showTime = value
        prefs.edit().putBoolean(KEY_SHOW_TIME, value).apply()
    }

    fun updateCompact(value: Boolean) {
        compact = value
        prefs.edit().putBoolean(KEY_COMPACT, value).apply()
    }
}

@Composable
internal fun rememberNotesDisplayPrefs(): NotesDisplayPrefsState {
    val context = LocalContext.current
    return remember {
        val prefs = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
        NotesDisplayPrefsState(
            prefs = prefs,
            initialShowTags = prefs.getBoolean(KEY_SHOW_TAGS, true),
            initialShowTime = prefs.getBoolean(KEY_SHOW_TIME, true),
            initialCompact = prefs.getBoolean(KEY_COMPACT, false),
        )
    }
}

// ── Small pure / composable helpers ─────────────────────────────────────────

@Composable
internal fun noteKindFilterLabel(filter: NoteKindFilter): String = when (filter) {
    NoteKindFilter.ALL -> t("All")
    NoteKindFilter.HIGHLIGHT -> t("Highlight")
    NoteKindFilter.NOTE -> t("Notes ideas")
    NoteKindFilter.BOOKMARK -> t("Bookmark")
}

/** 当前类型筛选对应的计数单位短语，保证「条数 + 单位」口径一致。 */
@Composable
internal fun noteKindUnitLabel(filter: NoteKindFilter): String = when (filter) {
    NoteKindFilter.ALL -> t("notes unit")
    NoteKindFilter.HIGHLIGHT -> t("highlights unit")
    NoteKindFilter.NOTE -> t("thoughts unit")
    NoteKindFilter.BOOKMARK -> t("bookmarks unit")
}

/** 搜索占位文案：按当前类型与「未搜索前」的类型总数生成，不串类型。 */
@Composable
internal fun noteKindSearchPlaceholder(filter: NoteKindFilter, count: Int): String = when (filter) {
    NoteKindFilter.ALL -> t("Search {count} notes").replace("{count}", count.toString())
    NoteKindFilter.HIGHLIGHT -> t("Search {count} highlights").replace("{count}", count.toString())
    NoteKindFilter.NOTE -> t("Search {count} thoughts").replace("{count}", count.toString())
    NoteKindFilter.BOOKMARK -> t("Search {count} bookmarks").replace("{count}", count.toString())
}

internal fun noteUnderlineColor(item: NoteListItem): Color {
    val fallback = Color(0xFFD79B52)
    val code = item.color ?: return fallback
    val hex = runCatching { HighlightColor.fromCode(code).hex }.getOrNull() ?: return fallback
    return runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)
}

@Composable
internal fun formatDurationText(seconds: Long): String {
    val safe = seconds.coerceAtLeast(0L)
    val hours = safe / 3600L
    val minutes = (safe % 3600L) / 60L
    val hourUnit = t("hours")
    val minUnit = t("min")
    return when {
        hours > 0L && minutes > 0L -> "$hours $hourUnit $minutes $minUnit"
        hours > 0L -> "$hours $hourUnit"
        else -> "$minutes $minUnit"
    }
}

internal fun formatIsoDayShort(day: IsoDay): String =
    String.format(Locale.getDefault(), "%02d/%02d/%02d", day.year % 100, day.month, day.day)

internal fun toast(context: Context, message: String) {
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

internal fun itemCopyText(item: NoteListItem): String {
    val sb = StringBuilder()
    if (item.selectedText.isNotBlank()) sb.append(item.selectedText)
    if (item.noteText.isNotBlank()) {
        if (sb.isNotEmpty()) sb.append("\n\n")
        sb.append(item.noteText)
    }
    if (item.kind == AnnotationKind.BOOKMARK && item.label.isNotBlank()) {
        if (sb.isNotEmpty()) sb.append("\n")
        sb.append(item.label)
    }
    return sb.toString().ifBlank { item.displayText }
}

/** 标签展示文案：`"书评"` 系统标签本地化显示，存储值不变；普通标签原样。 */
@Composable
internal fun noteTagDisplayLabel(tag: String): String =
    if (tag == BOOK_REVIEW_TAG) t("Book review") else tag

internal fun notesToMarkdown(
    items: List<NoteListItem>,
    titles: Map<String, String>,
    bookTitle: String? = null,
    reviewTagLabel: String = BOOK_REVIEW_TAG,
): String {
    val sb = StringBuilder()
    fun appendItems(list: List<NoteListItem>) {
        list.forEach { item ->
            if (item.selectedText.isNotBlank()) {
                sb.append("> ").append(item.selectedText.trim().replace("\n", "\n> ")).append("\n\n")
            }
            if (item.noteText.isNotBlank()) {
                sb.append(item.noteText.trim()).append("\n\n")
            }
            if (item.kind == AnnotationKind.BOOKMARK && item.label.isNotBlank()) {
                sb.append(item.label.trim()).append("\n\n")
            }
            val time = formatNoteTime(noteTimestampOrNull(item.date, item.key))
            val meta = buildList {
                if (item.chapter.isNotBlank()) add(item.chapter)
                if (time.isNotEmpty()) add(time)
                if (item.tags.isNotEmpty()) {
                    add(item.tags.joinToString(", ") { if (it == BOOK_REVIEW_TAG) reviewTagLabel else it })
                }
            }.joinToString(" · ")
            if (meta.isNotEmpty()) sb.append("— ").append(meta).append("\n\n")
        }
    }
    if (!bookTitle.isNullOrBlank()) {
        sb.append("# ").append(bookTitle.trim()).append("\n\n")
        appendItems(items)
    } else {
        val grouped = items.groupBy { it.bookKey }
        grouped.forEach { (key, list) ->
            val title = titles[key].orEmpty().ifBlank { key }
            if (title.isNotBlank()) sb.append("## ").append(title).append("\n\n")
            appendItems(list)
        }
    }
    return sb.toString().trim() + "\n"
}

internal fun shareText(context: Context, text: String, errorMessage: String) {
    runCatching {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(intent, null))
    }.onFailure { toast(context, errorMessage) }
}

internal fun shareCacheFile(context: Context, file: File, errorMessage: String) {
    runCatching {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        val mime = when (file.extension.lowercase(Locale.US)) {
            "csv" -> "text/csv"
            "json" -> "application/json"
            "md" -> "text/markdown"
            "zip" -> "application/zip"
            "html" -> "text/html"
            else -> "text/plain"
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, null))
    }.onFailure { toast(context, errorMessage) }
}

internal suspend fun writeAndShareCacheText(
    context: Context,
    fileName: String,
    content: String,
    errorMessage: String,
) {
    val file = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.cacheDir, "data-export").apply { mkdirs() }
            NotesExport.uniqueFileIn(dir, fileName).apply { writeText(content, Charsets.UTF_8) }
        }.getOrNull()
    }
    if (file != null) {
        shareCacheFile(context, file, errorMessage)
    } else {
        toast(context, errorMessage)
    }
}

// ── Shared sheets & dialogs ─────────────────────────────────────────────────

@Composable
internal fun SortOrderSheet(
    selected: NoteOrderOption,
    onSelect: (NoteOrderOption) -> Unit,
    onDismiss: () -> Unit,
) {
    ReedSheet(onDismiss = onDismiss) {
        ReedSheetHeader(title = t("Sort order"))
        Column(Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) {
            ReedCard {
                NoteOrderOption.entries.forEachIndexed { index, option ->
                    if (index > 0) ReedDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSelect(option)
                                onDismiss()
                            }
                            .padding(horizontal = 16.dp, vertical = 15.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = t(option.labelKey),
                            fontSize = 16.sp,
                            color = Reed.primaryText,
                            modifier = Modifier.weight(1f),
                        )
                        if (option == selected) {
                            ReedIcon(R.drawable.ic_r_check, Modifier.size(20.dp), Reed.primary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun NoteDisplaySettingsSheet(
    settings: NotesDisplayPrefsState,
    tagLabel: String,
    showTimeOption: Boolean,
    showCompactOption: Boolean,
    onDismiss: () -> Unit,
) {
    ReedSheet(onDismiss = onDismiss) {
        ReedSheetHeader(title = t("Display settings"))
        Column(Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) {
            ReedCard {
                ReedRow(
                    title = tagLabel,
                    onClick = { settings.updateShowTags(!settings.showTags) },
                    showChevron = false,
                    trailing = {
                        ReedSwitch(checked = settings.showTags, onCheckedChange = { settings.updateShowTags(it) })
                    },
                )
                if (showTimeOption) {
                    ReedDivider()
                    ReedRow(
                        title = t("Show time"),
                        onClick = { settings.updateShowTime(!settings.showTime) },
                        showChevron = false,
                        trailing = {
                            ReedSwitch(checked = settings.showTime, onCheckedChange = { settings.updateShowTime(it) })
                        },
                    )
                }
                if (showCompactOption) {
                    ReedDivider()
                    ReedRow(
                        title = t("Compact spacing"),
                        onClick = { settings.updateCompact(!settings.compact) },
                        showChevron = false,
                        trailing = {
                            ReedSwitch(checked = settings.compact, onCheckedChange = { settings.updateCompact(it) })
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun EditNoteDialog(
    item: NoteListItem,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var draft by remember(item.uiKey) { mutableStateOf(item.noteText) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Edit note")) },
        text = {
            Column {
                if (item.selectedText.isNotBlank()) {
                    Text(
                        text = item.selectedText,
                        fontSize = 13.sp,
                        color = Reed.secondaryText,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(bottom = 10.dp),
                    )
                }
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text(t("Notes ideas")) },
                    singleLine = false,
                    minLines = 3,
                    maxLines = 10,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(draft)
                onDismiss()
            }) { Text(t("Save")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(t("Cancel")) }
        },
    )
}

private fun sanitizeTag(raw: String): String =
    raw.filter { !it.isISOControl() }.trim()

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NoteTagEditSheet(
    item: NoteListItem,
    suggestedTags: List<String>,
    onDismiss: () -> Unit,
    onSave: (List<String>) -> Unit,
) {
    var tags by remember(item.uiKey) { mutableStateOf(item.tags.map { sanitizeTag(it) }.filter { it.isNotEmpty() }.distinct()) }
    var input by remember(item.uiKey) { mutableStateOf("") }

    fun addRaw(raw: String) {
        val clean = sanitizeTag(raw)
        if (clean.isNotEmpty() && clean !in tags && clean != BOOK_REVIEW_TAG) {
            tags = (tags + clean).distinct()
        }
        input = ""
    }

    fun saveWithPending() {
        val pending = sanitizeTag(input)
        val finalTags = if (pending.isEmpty() || pending == BOOK_REVIEW_TAG) {
            tags
        } else {
            (tags + pending).distinct()
        }
        onSave(finalTags)
        onDismiss()
    }

    ReedSheet(onDismiss = onDismiss) {
        ReedSheetHeader(
            title = t("Tags"),
            trailing = {
                TextButton(onClick = { saveWithPending() }) { Text(t("Save")) }
            },
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            if (tags.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    tags.forEach { tag ->
                        Surface(
                            color = Reed.primary.copy(alpha = 0.10f),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                            ) {
                                Text(noteTagDisplayLabel(tag), fontSize = 14.sp, color = Reed.primary)
                                if (tag != BOOK_REVIEW_TAG) {
                                    Spacer(Modifier.width(6.dp))
                                    ReedIcon(
                                        R.drawable.ic_r_close,
                                        Modifier
                                            .size(16.dp)
                                            .clickable { tags = tags - tag },
                                        Reed.primary,
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    singleLine = true,
                    placeholder = { Text(t("Enter tag name")) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { addRaw(input) }),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                TextButton(
                    onClick = { addRaw(input) },
                    enabled = sanitizeTag(input).isNotEmpty() && sanitizeTag(input) != BOOK_REVIEW_TAG,
                ) { Text(t("Add")) }
            }

            val candidates = suggestedTags.map { sanitizeTag(it) }
                .filter { it.isNotEmpty() && it != BOOK_REVIEW_TAG && it !in tags }
                .distinct()
            if (candidates.isNotEmpty()) {
                Text(
                    text = t("Existing tags"),
                    fontSize = 14.sp,
                    color = Reed.secondaryText,
                    modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    candidates.forEach { suggestion ->
                        ReedChip(
                            label = suggestion,
                            selected = false,
                            onClick = {
                                val clean = sanitizeTag(suggestion)
                                if (clean.isNotEmpty() && clean !in tags) tags = (tags + clean).distinct()
                            },
                            icon = R.drawable.ic_r_plus,
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = { saveWithPending() },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
            ) { Text(t("Save")) }
        }
    }
}

/** Note-tag management: rename, merge, delete (notes themselves stay). Scoped to [bookKey] when non-null. */
@Composable
internal fun NoteTagManageSheet(
    onDismiss: () -> Unit,
    bookKey: String? = null,
) {
    val context = LocalContext.current
    val db = remember(context) { KoodoDatabaseProvider.get(context.applicationContext) }
    val notesFlow = remember(db, bookKey) {
        if (bookKey != null) db.noteDao().observeForBook(bookKey) else db.noteDao().observeAll()
    }
    val allNotes by notesFlow.collectAsStateWithLifecycle(initialValue = emptyList<NoteEntity>())
    val scope = rememberCoroutineScope()
    val saveFailedMsg = t("Save failed")

    var query by remember { mutableStateOf("") }
    var actionTag by remember { mutableStateOf<String?>(null) }
    var renameTarget by remember { mutableStateOf<String?>(null) }
    var mergeSource by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<String?>(null) }

    // 系统保留标签「书评」不进入用户重命名/合并/删除列表（也不能作为合并或重命名目标）。
    val tagCounts = remember(allNotes) {
        allNotes.flatMap { NoteTags.parse(it.tag) }
            .filter { it != BOOK_REVIEW_TAG }
            .groupingBy { it }
            .eachCount()
            .map { it.key to it.value }
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
    }
    val visibleTags = tagCounts.filter { (tag, _) ->
        query.isBlank() || tag.contains(query.trim(), ignoreCase = true)
    }

    fun applyTagTransform(predicate: (List<String>) -> Boolean, transform: (List<String>) -> List<String>) {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val fresh = notesFlow.first()
                    val updates = ArrayList<NoteEntity>()
                    for (entity in fresh) {
                        if (bookKey != null && entity.bookKey != bookKey) continue
                        val current = NoteTags.parse(entity.tag)
                        if (predicate(current)) {
                            val transformed = transform(current)
                            // 系统标签保护：转换绝不能给普通行新增「书评」，也不能剥掉已有行的「书评」。
                            val safeTags = transformed
                                .filter { it != BOOK_REVIEW_TAG || BOOK_REVIEW_TAG in current }
                                .let { next ->
                                    if (BOOK_REVIEW_TAG in current && BOOK_REVIEW_TAG !in next) {
                                        next + BOOK_REVIEW_TAG
                                    } else {
                                        next
                                    }
                                }
                            updates.add(entity.copy(tag = NoteTags.serialize(safeTags)))
                        }
                    }
                    if (updates.isNotEmpty()) db.noteDao().upsertAll(updates)
                }
            }
            // scope 回到主线程后提示失败，绝不静默吞掉异常。
            result.onFailure { toast(context, saveFailedMsg) }
        }
    }

    ReedSheet(onDismiss = onDismiss) {
        ReedSheetHeader(
            title = t("Note tags management"),
            subtitle = if (bookKey != null) {
                t("Scope: this book only")
            } else {
                t("Scope: all books (highlights and notes)")
            },
        )
        ReedSearchBar(
            value = query,
            onValueChange = { query = it },
            placeholder = t("Search tags"),
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 480.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 10.dp),
        ) {
            if (visibleTags.isEmpty()) {
                Text(
                    text = t("No tags yet"),
                    fontSize = 15.sp,
                    color = Reed.secondaryText,
                    modifier = Modifier.padding(20.dp),
                )
            } else {
                ReedCard {
                    visibleTags.forEachIndexed { index, pair ->
                        if (index > 0) ReedDivider()
                        ReedRow(
                            title = pair.first,
                            icon = R.drawable.ic_r_tag,
                            value = "${pair.second}",
                            onClick = { actionTag = pair.first },
                            showChevron = true,
                        )
                    }
                }
            }
        }
    }

    // Action chooser for one tag
    actionTag?.let { tag ->
        AlertDialog(
            onDismissRequest = { actionTag = null },
            title = { Text(tag, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                actionTag = null
                                renameTarget = tag
                            }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ReedIcon(R.drawable.ic_r_edit, Modifier.size(20.dp), Reed.primaryText)
                        Spacer(Modifier.width(12.dp))
                        Text(t("Rename"), fontSize = 16.sp, color = Reed.primaryText)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                actionTag = null
                                mergeSource = tag
                            }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ReedIcon(R.drawable.ic_r_hash, Modifier.size(20.dp), Reed.primaryText)
                        Spacer(Modifier.width(12.dp))
                        Text(t("Merge into another tag"), fontSize = 16.sp, color = Reed.primaryText)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                actionTag = null
                                deleteTarget = tag
                            }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ReedIcon(R.drawable.ic_r_trash, Modifier.size(20.dp), Reed.danger)
                        Spacer(Modifier.width(12.dp))
                        Text(t("Delete tag"), fontSize = 16.sp, color = Reed.danger)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { actionTag = null }) { Text(t("Cancel")) }
            },
        )
    }

    renameTarget?.let { oldTag ->
        var draft by remember(oldTag) { mutableStateOf(oldTag) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(t("Rename")) },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    label = { Text(t("Tag name")) },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val newName = sanitizeTag(draft)
                        if (newName.isNotEmpty() && newName != oldTag &&
                            newName != BOOK_REVIEW_TAG && oldTag != BOOK_REVIEW_TAG
                        ) {
                            applyTagTransform(
                                predicate = { oldTag in it },
                                transform = { list -> list.map { if (it == oldTag) newName else it }.distinct() },
                            )
                        }
                        renameTarget = null
                    },
                    enabled = sanitizeTag(draft).isNotEmpty() &&
                        sanitizeTag(draft) != BOOK_REVIEW_TAG && oldTag != BOOK_REVIEW_TAG,
                ) { Text(t("Save")) }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text(t("Cancel")) }
            },
        )
    }

    mergeSource?.let { source ->
        val others = tagCounts.map { it.first }.filter { it != source }
        var selectedDest by remember(source) { mutableStateOf<String?>(others.firstOrNull()) }
        AlertDialog(
            onDismissRequest = { mergeSource = null },
            title = { Text(t("Merge into another tag")) },
            text = {
                if (others.isEmpty()) {
                    Text(t("No other tags to merge into"), color = Reed.secondaryText)
                } else {
                    Column(
                        modifier = Modifier
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Text(
                            text = source,
                            fontSize = 14.sp,
                            color = Reed.secondaryText,
                            modifier = Modifier.padding(bottom = 6.dp),
                        )
                        others.forEach { candidate ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { selectedDest = candidate }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(
                                    selected = selectedDest == candidate,
                                    onClick = { selectedDest = candidate },
                                )
                                Text(candidate, fontSize = 16.sp, color = Reed.primaryText)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val dest = selectedDest
                        if (dest != null && dest != source && dest != BOOK_REVIEW_TAG && source != BOOK_REVIEW_TAG) {
                            applyTagTransform(
                                predicate = { source in it },
                                transform = { list -> list.map { if (it == source) dest else it }.distinct() },
                            )
                        }
                        mergeSource = null
                    },
                    enabled = selectedDest != null,
                ) { Text(t("Merge")) }
            },
            dismissButton = {
                TextButton(onClick = { mergeSource = null }) { Text(t("Cancel")) }
            },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(t("Delete tag")) },
            text = {
                Column {
                    Text(target, fontWeight = FontWeight.Medium, color = Reed.primaryText)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (bookKey != null) {
                            t("This tag will be removed from notes of this book only.")
                        } else {
                            t("This tag will be removed from notes in ALL books. The notes themselves will not be deleted.")
                        },
                        fontSize = 14.sp,
                        color = Reed.secondaryText,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    applyTagTransform(
                        predicate = { target in it },
                        transform = { list -> list.filter { it != target } },
                    )
                    deleteTarget = null
                }) { Text(t("Delete"), color = Reed.danger) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text(t("Cancel")) }
            },
        )
    }
}

// ── Note roaming / random review full-screen overlay ────────────────────────

@Composable
internal fun NoteRoamOverlay(
    pool: List<NoteListItem>,
    titles: Map<String, String>,
    title: String,
    onDismiss: () -> Unit,
    onJump: (bookKey: String, cfi: String?) -> Unit,
) {
    BackHandler(onBack = onDismiss)
    var current by remember { mutableStateOf(pool.randomOrNull()) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Reed.pageBg)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    color = Reed.primaryText,
                    modifier = Modifier.weight(1f),
                )
                ReedIconButton(R.drawable.ic_r_close, onClick = onDismiss, iconSize = 24.dp)
            }

            val card = current
            if (card == null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = t("No notes yet"),
                        fontSize = 16.sp,
                        color = Reed.secondaryText,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                ReedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(vertical = 20.dp),
                    onClick = {
                        onDismiss()
                        onJump(card.bookKey, card.cfi)
                    },
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Row(modifier = Modifier.height(IntrinsicSize.Min)) {
                            Box(
                                modifier = Modifier
                                    .width(4.dp)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(Reed.primary),
                            )
                            Spacer(Modifier.width(14.dp))
                            Text(
                                text = card.selectedText.ifBlank { card.displayText },
                                fontSize = 20.sp,
                                lineHeight = 30.sp,
                                color = Reed.primaryText,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (card.noteText.isNotBlank()) {
                            Surface(
                                color = Reed.chipFill,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 16.dp),
                            ) {
                                Text(
                                    text = card.noteText,
                                    fontSize = 16.sp,
                                    lineHeight = 24.sp,
                                    color = Reed.primaryText,
                                    modifier = Modifier.padding(14.dp),
                                )
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ReedIcon(R.drawable.ic_r_book_open, Modifier.size(20.dp), Reed.secondaryText)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = titles[card.bookKey].orEmpty().ifBlank { card.bookKey },
                                fontSize = 15.sp,
                                color = Reed.secondaryText,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(onClick = {
                                onDismiss()
                                onJump(card.bookKey, card.cfi)
                            }) {
                                Text(
                                    text = "${t("Back to original")} →",
                                    fontSize = 16.sp,
                                    color = Reed.primary,
                                )
                            }
                        }
                    }
                }
            }

            Button(
                onClick = {
                    if (pool.isNotEmpty()) {
                        current = if (pool.size == 1) {
                            pool.first()
                        } else {
                            pool.filter { it.uiKey != current?.uiKey }.randomOrNull() ?: pool.random()
                        }
                    }
                },
                enabled = pool.isNotEmpty(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                shape = RoundedCornerShape(27.dp),
            ) {
                Text(t("Another note"), fontSize = 17.sp)
            }
        }
    }
}

// ── Multi-select bottom action bar ──────────────────────────────────────────

internal class SelectionAction(
    val icon: Int,
    val label: String,
    val onClick: () -> Unit,
    val danger: Boolean = false,
    val enabled: Boolean = true,
)

@Composable
internal fun SelectionActionBar(actions: List<SelectionAction>) {
    Surface(color = Reed.cardBg, shadowElevation = 8.dp, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
        ) {
            actions.forEach { action ->
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = action.enabled, onClick = action.onClick)
                        .padding(vertical = 6.dp, horizontal = 4.dp),
                ) {
                    val fg = when {
                        !action.enabled -> Reed.secondaryText.copy(alpha = 0.4f)
                        action.danger -> Reed.danger
                        else -> Reed.primaryText
                    }
                    ReedIcon(action.icon, Modifier.size(22.dp), fg)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = action.label,
                        fontSize = 12.sp,
                        color = fg,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        lineHeight = 15.sp,
                    )
                }
            }
        }
    }
}

// ── Shared note card ────────────────────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReedenNoteCard(
    item: NoteListItem,
    onJump: (bookKey: String, cfi: String?) -> Unit,
    onEdit: (NoteListItem) -> Unit,
    onEditTags: (NoteListItem) -> Unit,
    onDelete: (NoteListItem) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    showTags: Boolean = true,
    showTime: Boolean = true,
    expanded: Boolean = false,
    onExpandedChange: (Boolean) -> Unit = {},
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: () -> Unit = {},
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var menuOpen by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    val copiedMessage = t("Copied to clipboard")
    val shareErrorMessage = t("Share failed")
    val handleOpen: () -> Unit = {
        if (selectionMode) onToggleSelect() else onJump(item.bookKey, item.cfi)
    }
    val isBookmark = item.kind == AnnotationKind.BOOKMARK
    val timeText = if (showTime) formatNoteTime(noteTimestampOrNull(item.date, item.key)) else ""

    ReedCard(modifier = modifier, onClick = handleOpen) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(if (compact) 12.dp else 16.dp),
            verticalAlignment = Alignment.Top,
        ) {
            if (selectionMode) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = { onToggleSelect() },
                    modifier = Modifier.padding(end = 8.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                if (!isBookmark && item.selectedText.isNotBlank()) {
                    ReedNoteExcerpt(
                        text = item.selectedText,
                        underlineColor = noteUnderlineColor(item),
                        expanded = expanded,
                        onExpandedChange = onExpandedChange,
                        onClick = handleOpen,
                        fontSize = if (compact) 16.sp else 18.sp,
                    )
                }

                if (isBookmark || (item.selectedText.isBlank() && item.label.isNotBlank())) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        ReedIcon(R.drawable.ic_r_bookmark, Modifier.size(20.dp), Reed.primary)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = item.label.ifBlank { item.chapter }.ifBlank { t("Bookmark") },
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                            color = Reed.primaryText,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (item.noteText.isNotBlank()) {
                    // 想法正文独立成引用块展示在原文摘录下方：稍小字号 + 左侧竖条。
                    Surface(
                        color = Reed.chipFill,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = if ((!isBookmark && item.selectedText.isNotBlank()) || isBookmark) 10.dp else 0.dp)
                            .clickable(onClick = handleOpen),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Min),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .fillMaxHeight()
                                    .background(Reed.primary),
                            )
                            Text(
                                text = item.noteText,
                                fontSize = if (compact) 13.sp else 14.sp,
                                lineHeight = if (compact) 20.sp else 22.sp,
                                color = Reed.secondaryText,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 10.dp, vertical = 10.dp),
                            )
                        }
                    }
                }

                if (showTags && item.tags.isNotEmpty()) {
                    FlowRow(
                        modifier = Modifier.padding(top = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        item.tags.forEach { tag ->
                            Surface(
                                color = Reed.primary.copy(alpha = 0.10f),
                                shape = RoundedCornerShape(6.dp),
                            ) {
                                Text(
                                    text = noteTagDisplayLabel(tag),
                                    fontSize = 12.sp,
                                    color = Reed.primary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    when {
                        isBookmark -> ReedIcon(R.drawable.ic_r_bookmark, Modifier.size(18.dp), Reed.secondaryText)
                        item.noteText.isNotBlank() -> ReedIcon(R.drawable.ic_r_quote, Modifier.size(18.dp), Reed.secondaryText)
                        else -> Text(
                            text = "U",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            textDecoration = TextDecoration.Underline,
                            color = noteUnderlineColor(item),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.width(18.dp),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = item.chapter.ifBlank { t("Unknown chapter") },
                        fontSize = 14.sp,
                        color = Reed.secondaryText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .clickable(onClick = handleOpen),
                    )
                    if (timeText.isNotEmpty()) {
                        Text(
                            text = timeText,
                            fontSize = 13.sp,
                            maxLines = 1,
                            color = Reed.secondaryText,
                            modifier = Modifier
                                .padding(start = 8.dp)
                                .clickable(onClick = handleOpen),
                        )
                    }
                    if (!selectionMode) {
                        val editLabel = t("Edit")
                        val copyLabel = t("Copy")
                        val tagsLabel = t("Tags")
                        val shareLabel = t("Share")
                        val backLabel = t("Back to original")
                        val deleteLabel = t("Delete")
                        val menuItems = ArrayList<ReedMenuItem>()
                        if (!isBookmark) {
                            menuItems.add(
                                ReedMenuItem(
                                    label = editLabel,
                                    onClick = { onEdit(item) },
                                    icon = R.drawable.ic_r_edit,
                                ),
                            )
                        }
                        menuItems.add(
                            ReedMenuItem(
                                label = copyLabel,
                                onClick = {
                                    clipboard.setText(AnnotatedString(itemCopyText(item)))
                                    toast(context, copiedMessage)
                                },
                                icon = R.drawable.ic_r_copy,
                            ),
                        )
                        if (!isBookmark) {
                            menuItems.add(
                                ReedMenuItem(
                                    label = tagsLabel,
                                    onClick = { onEditTags(item) },
                                    icon = R.drawable.ic_r_hash,
                                ),
                            )
                        }
                        menuItems.add(
                            ReedMenuItem(
                                label = shareLabel,
                                onClick = {
                                    shareText(
                                        context,
                                        NotesCenterLogic.plainText(listOf(item)),
                                        shareErrorMessage,
                                    )
                                },
                                icon = R.drawable.ic_r_share,
                            ),
                        )
                        menuItems.add(
                            ReedMenuItem(
                                label = backLabel,
                                onClick = { onJump(item.bookKey, item.cfi) },
                                icon = R.drawable.ic_r_book_open,
                            ),
                        )
                        menuItems.add(
                            ReedMenuItem(
                                label = deleteLabel,
                                onClick = { confirmDelete = true },
                                icon = R.drawable.ic_r_trash,
                                danger = true,
                                dividerBefore = true,
                            ),
                        )
                        Box {
                            ReedMoreButton(
                                onClick = { menuOpen = true },
                                modifier = Modifier.size(36.dp),
                            )
                            ReedPopupMenu(
                                expanded = menuOpen,
                                onDismiss = { menuOpen = false },
                                anchorTopOffsetDp = 36,
                                items = menuItems,
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(t("Delete note")) },
            text = { Text(t("Are you sure you want to delete this note?")) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete(item)
                }) { Text(t("Delete"), color = Reed.danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(t("Cancel")) }
            },
        )
    }
}
