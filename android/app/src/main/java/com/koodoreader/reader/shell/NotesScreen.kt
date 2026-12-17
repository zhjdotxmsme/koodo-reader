package com.koodoreader.reader.shell

import androidx.compose.foundation.clickable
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
    val filters = NotesFilter.entries
    val i18n = LocalI18n.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val exportState by viewModel.exportState.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current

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
    val sections = remember(state.items, state.titles, selected, query) {
        NotesAggregation.group(
            NotesAggregation.search(
                NotesAggregation.filter(state.items, selected),
                query,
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
}

@Composable
private fun NoteRow(item: NoteListItem, onClick: () -> Unit, onDelete: () -> Unit) {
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
