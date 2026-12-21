package com.koodoreader.reader.shell

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.FilterChip
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.rememberScrollState
import com.koodoreader.core.dbio.DataExport
import com.koodoreader.reader.R
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.koodoreader.core.ui.component.koodoPressScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.koodoreader.core.designsystem.SpaceTokens
import com.koodoreader.engine.annotate.AnnotationKind

/**
 * Notes tab — cross-book highlights, notes and bookmarks (design doc §5).
 *
 * Aggregation comes from [NotesViewModel] (a `combine` over the existing
 * `observeAll()` DAOs — no schema change) and the list rules come from
 * [NotesAggregation], which is pure and unit-tested.
 *
 * Tapping a row opens the book at the annotation's CFI position (when one is
 * recorded) or at last-read position otherwise. The `onJump` callback is
 * supplied by the [ShellNavHost] route layer.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotesScreen(
    viewModel: NotesViewModel = viewModel(),
    /** Called when the user taps an annotation row: `(bookKey, cfi-or-null)`. */
    onJump: (bookKey: String, cfi: String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var filterIndex by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var exportDialogOpen by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf(NotesSort.DEFAULT) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var tagFilter by remember { mutableStateOf<String?>(null) }
    var editingItem by remember { mutableStateOf<NoteListItem?>(null) }
    // 间隔复习：每条笔记的复习状态存在 SharedPreferences，从未复习的视为到期。
    val reviewContext = androidx.compose.ui.platform.LocalContext.current
    val reviewPrefs = remember { ReviewPrefs(reviewContext) }
    var reviewStates by remember { mutableStateOf(reviewPrefs.loadAll()) }
    var reviewOpen by remember { mutableStateOf(false) }
    val filters = NotesFilter.entries
    val i18n = LocalI18n.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val exportState by viewModel.exportState.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current

    // A finished export becomes a share sheet; the ViewModel only knows about
    // files, not about activities.
    LaunchedEffect(exportState) {
        val done = exportState as? NotesViewModel.ExportState.Done ?: return@LaunchedEffect
        runCatching {
            val uri = androidx.core.content.FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                done.file,
            )
            val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = when (done.file.extension.lowercase()) {
                    "csv" -> "text/csv"
                    "json" -> "application/json"
                    "md" -> "text/markdown"
                    else -> "text/plain"
                }
                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(android.content.Intent.createChooser(intent, null))
        }
        viewModel.consumeExportState()
    }

    val selected = filters[filterIndex]
    val allTags = remember(state.items) { NotesAggregation.allTags(state.items) }
    val reviewable = remember(state.items) {
        state.items.filter { it.kind != AnnotationKind.BOOKMARK }
    }
    val dueKeys = remember(reviewable, reviewStates) {
        ReviewScheduler.dueKeys(
            reviewable.map { it.key },
            reviewStates,
            System.currentTimeMillis(),
        )
    }
    val sections = remember(state.items, state.titles, selected, query, tagFilter, sort) {
        NotesAggregation.group(
            NotesAggregation.sort(
                NotesAggregation.search(
                    NotesAggregation.filterByTag(
                        NotesAggregation.filter(state.items, selected),
                        tagFilter,
                    ),
                    query,
                ),
                sort,
            ),
            state.titles,
        )
    }
    val searched = query.isNotBlank()

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = SpaceTokens.SCREEN_HORIZONTAL.dp,
                    end = SpaceTokens.SCREEN_HORIZONTAL.dp,
                    top = SpaceTokens.lg.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = i18n.localization.t("Notes"),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.weight(1f),
            )
            // 排序：默认（原顺序）/ 最新在前 / 最早在前。
            Box {
                TextButton(onClick = { sortMenuOpen = true }) {
                    Text(
                        text = i18n.localization.t(sort.labelKey),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                DropdownMenu(expanded = sortMenuOpen, onDismissRequest = { sortMenuOpen = false }) {
                    NotesSort.entries.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(i18n.localization.t(option.labelKey)) },
                            onClick = { sort = option; sortMenuOpen = false },
                        )
                    }
                }
            }
            TextButton(
                onClick = { reviewOpen = true },
                enabled = dueKeys.isNotEmpty(),
            ) {
                Text("${i18n.localization.t("Review")} ${dueKeys.size}")
            }
            // Export used to live only under Settings → Backup; a reader
            // looking at their notes should be able to share them from here.
            IconButton(onClick = { exportDialogOpen = true }) {
                Icon(
                    painter = painterResource(R.drawable.ic_share),
                    contentDescription = i18n.localization.t("Export"),
                )
            }
        }
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = SpaceTokens.SCREEN_HORIZONTAL.dp,
                    vertical = SpaceTokens.md.dp,
                ),
        ) {
            filters.forEachIndexed { index, f ->
                SegmentedButton(
                    selected = index == filterIndex,
                    onClick = { filterIndex = index },
                    shape = SegmentedButtonDefaults.itemShape(index, filters.size),
                    colors = ShellChrome.segmentedColors(),
                    label = { Text(i18n.localization.t(f.labelKey)) },
                )
            }
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            placeholder = {
                Text(
                    text = i18n.localization.t("Search notes..."),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    TextButton(onClick = { query = "" }) {
                        Text(i18n.localization.t("Clear"))
                    }
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = SpaceTokens.SCREEN_HORIZONTAL.dp,
                    end = SpaceTokens.SCREEN_HORIZONTAL.dp,
                )
                .padding(bottom = SpaceTokens.md.dp),
        )

        // 标签筛选：只有存在标签时出现，选中一个标签即缩小列表。
        if (allTags.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(
                        horizontal = SpaceTokens.SCREEN_HORIZONTAL.dp,
                        vertical = SpaceTokens.xs.dp,
                    ),
                horizontalArrangement = Arrangement.spacedBy(SpaceTokens.sm.dp),
            ) {
                FilterChip(
                    selected = tagFilter == null,
                    onClick = { tagFilter = null },
                    label = { Text(i18n.localization.t("All tags")) },
                )
                allTags.forEach { tag ->
                    FilterChip(
                        selected = tagFilter == tag,
                        onClick = { tagFilter = if (tagFilter == tag) null else tag },
                        label = { Text(tag) },
                    )
                }
            }
        }

        if (sections.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(SpaceTokens.sm.dp),
                ) {
                    Text(
                        text = i18n.localization.t(
                            if (searched) "No results found" else "No notes yet",
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = SpaceTokens.xl.dp),
                    )
                }
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                sections.forEach { section ->
                    item(key = "header:${section.bookKey}") {
                        Text(
                            text = section.bookTitle,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(
                                start = SpaceTokens.SCREEN_HORIZONTAL.dp,
                                end = SpaceTokens.SCREEN_HORIZONTAL.dp,
                                top = SpaceTokens.lg.dp,
                                bottom = SpaceTokens.xs.dp,
                            ),
                        )
                    }
                    item(key = "group:${section.bookKey}") {
                        ShellSettingsGroup(
                            modifier = Modifier.padding(
                                horizontal = SpaceTokens.SCREEN_HORIZONTAL.dp,
                                vertical = SpaceTokens.xs.dp,
                            ),
                        ) {
                            section.items.forEach { item ->
                                NoteRow(
                                    item = item,
                                    onClick = { onJump(section.bookKey, item.cfi) },
                                    onDelete = { viewModel.delete(item) },
                                    onEdit = if (item.kind != AnnotationKind.BOOKMARK) {
                                        { editingItem = item }
                                    } else {
                                        null
                                    },
                                    onCopy = {
                                        clipboard.setText(
                                            AnnotatedString(
                                                buildString {
                                                    append(item.displayText)
                                                    if (item.hasNote && item.selectedText.isNotBlank()) {
                                                        append("\n\n").append(item.noteText)
                                                    }
                                                },
                                            ),
                                        )
                                    },
                                    onShare = { shareNote(context, item) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (exportDialogOpen) {
        AlertDialog(
            onDismissRequest = { exportDialogOpen = false },
            title = { Text(i18n.localization.t("Export")) },
            text = {
                Column {
                    // The same three formats Settings → Backup offers; the
                    // encoder is shared, so the files are interchangeable.
                    listOf(
                        DataExport.Format.CSV to "CSV",
                        DataExport.Format.JSON to "JSON",
                        DataExport.Format.MD to "Markdown",
                    ).forEach { (format, label) ->
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    exportDialogOpen = false
                                    viewModel.exportAnnotations(format)
                                }
                                .padding(vertical = SpaceTokens.sm.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { exportDialogOpen = false },
                    modifier = Modifier.koodoPressScale(),
                ) { Text(i18n.localization.t("Cancel")) }
            },
        )
    }

    (exportState as? NotesViewModel.ExportState.Failed)?.let { failed ->
        AlertDialog(
            onDismissRequest = { viewModel.consumeExportState() },
            title = { Text(i18n.localization.t("Export")) },
            text = { Text(failed.message) },
            confirmButton = {
                TextButton(
                    onClick = { viewModel.consumeExportState() },
                    modifier = Modifier.koodoPressScale(),
                ) { Text(i18n.localization.t("Confirm")) }
            },
        )
    }

    // 间隔复习对话框：一次最多 30 张到期卡片，三档评价写回 SharedPreferences。
    if (reviewOpen) {
        val queue = remember(reviewOpen) { dueKeys.take(30) }
        var index by remember { mutableIntStateOf(0) }
        val card = queue.getOrNull(index)?.let { key -> reviewable.firstOrNull { it.key == key } }
        fun rate(rating: ReviewRating) {
            val item = card ?: return
            val now = System.currentTimeMillis()
            val next = ReviewScheduler.next(reviewStates[item.key] ?: ReviewState(), rating, now)
            reviewPrefs.save(item.key, next)
            reviewStates = reviewStates + (item.key to next)
            index++
            if (index >= queue.size) reviewOpen = false
        }
        AlertDialog(
            onDismissRequest = { reviewOpen = false },
            title = { Text("${i18n.localization.t("Review")} ${(index + 1).coerceAtMost(queue.size)}/${queue.size}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(SpaceTokens.sm.dp)) {
                    if (card == null) {
                        Text(i18n.localization.t("All caught up"))
                    } else {
                        Text(card.displayText, style = MaterialTheme.typography.bodyMedium)
                        if (card.chapter.isNotBlank()) {
                            Text(
                                card.chapter,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                if (card != null) {
                    Row {
                        TextButton(onClick = { rate(ReviewRating.SOON) }) {
                            Text(i18n.localization.t("See soon"))
                        }
                        TextButton(onClick = { rate(ReviewRating.GOT_IT) }) {
                            Text(i18n.localization.t("Got it"))
                        }
                        TextButton(onClick = { rate(ReviewRating.KNOW_WELL) }) {
                            Text(i18n.localization.t("Know it well"))
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { reviewOpen = false }) {
                    Text(i18n.localization.t("Close"))
                }
            },
        )
    }

    // 编辑笔记：改“想法”正文与标签，高亮原文与位置不动（书签没有这两列）。
    editingItem?.let { item ->
        var noteText by remember(item.key) { mutableStateOf(item.noteText) }
        var tagsText by remember(item.key) { mutableStateOf(item.tags.joinToString(", ")) }
        AlertDialog(
            onDismissRequest = { editingItem = null },
            title = { Text(i18n.localization.t("Edit note")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(SpaceTokens.sm.dp)) {
                    OutlinedTextField(
                        value = noteText,
                        onValueChange = { noteText = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(i18n.localization.t("Note")) },
                        minLines = 3,
                    )
                    OutlinedTextField(
                        value = tagsText,
                        onValueChange = { tagsText = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(i18n.localization.t("Tags")) },
                        supportingText = { Text(i18n.localization.t("Comma separated")) },
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.updateNote(
                            item,
                            noteText,
                            tagsText.split(",").map { it.trim() }.filter { it.isNotEmpty() },
                        )
                        editingItem = null
                    },
                    modifier = Modifier.koodoPressScale(),
                ) { Text(i18n.localization.t("Save")) }
            },
            dismissButton = {
                TextButton(
                    onClick = { editingItem = null },
                    modifier = Modifier.koodoPressScale(),
                ) { Text(i18n.localization.t("Cancel")) }
            },
        )
    }
}

/** 分享一条笔记：摘录 + 想法（无摘录时用行内显示文本）。 */
private fun shareNote(context: android.content.Context, item: NoteListItem) {
    val text = buildString {
        if (item.selectedText.isNotBlank()) append(item.selectedText)
        if (item.hasNote) {
            if (isNotEmpty()) append("\n\n")
            append(item.noteText)
        }
    }.ifBlank { item.displayText }
    val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(android.content.Intent.EXTRA_TEXT, text)
    }
    context.startActivity(android.content.Intent.createChooser(intent, null))
}

@Composable
private fun NoteRow(
    item: NoteListItem,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    onEdit: (() -> Unit)? = null,
    onCopy: () -> Unit = {},
    onShare: () -> Unit = {},
) {
    val i18n = LocalI18n.current
    var menuOpen by remember { mutableStateOf(false) }
    Box {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(
                    start = SpaceTokens.SCREEN_HORIZONTAL.dp,
                    end = 40.dp,
                    top = SpaceTokens.sm.dp,
                    bottom = SpaceTokens.sm.dp,
                ),
        ) {
            Text(
                text = item.displayText,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = buildString {
                    append(kindLabel(item.kind, i18n))
                    if (item.chapter.isNotBlank()) append(" · ").append(item.chapter)
                    // The note body is already the primary line when there is no
                    // highlight, so only show it here as a secondary marker.
                    if (item.hasNote && item.selectedText.isNotBlank()) {
                        append(" · ").append(item.noteText)
                    }
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        // A per-row menu instead of a swipe: swiping competes with the vertical
        // scroll here, and the row's tap already means "jump to the passage".
        IconButton(
            onClick = { menuOpen = true },
            modifier = Modifier.align(Alignment.TopEnd).size(40.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_more),
                contentDescription = i18n.localization.t("More options"),
            )
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
                text = { Text(i18n.localization.t("Copy")) },
                onClick = { menuOpen = false; onCopy() },
            )
            DropdownMenuItem(
                text = { Text(i18n.localization.t("Share")) },
                onClick = { menuOpen = false; onShare() },
            )
            if (onEdit != null) {
                DropdownMenuItem(
                    text = { Text(i18n.localization.t("Edit")) },
                    onClick = { menuOpen = false; onEdit() },
                )
            }
            DropdownMenuItem(
                text = { Text(i18n.localization.t("Delete")) },
                onClick = { menuOpen = false; onDelete() },
            )
        }
    }
}

private fun kindLabel(kind: AnnotationKind, i18n: I18nState): String = when (kind) {
    AnnotationKind.HIGHLIGHT -> i18n.localization.t("Highlights")
    AnnotationKind.NOTE -> i18n.localization.t("Notes")
    AnnotationKind.BOOKMARK -> i18n.localization.t("Bookmarks")
}
