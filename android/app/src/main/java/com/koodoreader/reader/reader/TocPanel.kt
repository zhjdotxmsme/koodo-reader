package com.koodoreader.reader.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.koodoreader.core.importer.TocItem
import com.koodoreader.reader.shell.t

/**
 * The reader's directory panel.
 *
 * ## One shape for every format
 *
 * The panel takes [TocItem]s — the same type the importer's parsers produce —
 * so an EPUB's CFI-addressed entries, a TXT book's character offsets, a
 * comic's pages and a PDF's outline are rendered by the same code, with the
 * same indentation, the same highlight and the same tap behaviour.
 *
 * ## Indentation
 *
 * The nesting comes from the entry's [TocItem.level]. It is clamped: a
 * malformed book with a level of 40 would otherwise push its entry off the
 * screen.
 */
@Composable
fun TocPanel(
    items: List<TocItem>,
    currentId: String?,
    onJump: (TocItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    // 打开目录时定位到当前章（上方留两行上下文），书很长时不用手滑找。
    LaunchedEffect(currentId, items.size) {
        val index = items.indexOfFirst { it.id == currentId }
        if (index >= 0) listState.scrollToItem((index - 2).coerceAtLeast(0))
    }
    LazyColumn(state = listState, modifier = modifier) {
        if (items.isEmpty()) {
            item {
                Text(
                    text = t("No table of contents"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }
        items(items, key = { it.id }) { item ->
            TocRow(
                item = item,
                isCurrent = item.id == currentId,
                onJump = { onJump(item) },
            )
        }
    }
}

/** One directory row. */
@Composable
private fun TocRow(
    item: TocItem,
    isCurrent: Boolean,
    onJump: () -> Unit,
) {
    // A level of 0 would pull the row to the very edge; a level of 40 would
    // push it off the screen. Both are clamped.
    val indentDp = ((item.level - 1).coerceIn(0, 6)) * 12
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onJump)
            .padding(start = (12 + indentDp).dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = item.title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
            color = if (isCurrent) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
        )
    }
}

/**
 * The current chapter's title, for a header that shows where the reader is.
 *
 * Returns null when the chapter is unknown — a header that says "unknown"
 * is worse than one that says nothing.
 */
fun currentTocTitle(items: List<TocItem>, currentId: String?): String? =
    items.firstOrNull { it.id == currentId }?.title
