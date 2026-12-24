package com.koodoreader.reader.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koodoreader.core.importer.TocItem
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.t

/**
 * The reader's directory panel (one shape for every format) with:
 * - chapter count header and collapsible title search field;
 * - current chapter highlighted (tinted band + left accent bar + bold primary),
 *   auto-scrolled into view on open;
 * - level-aware typography (L1 bold-ish 15sp, L2 14sp, L3+ 13sp with indent);
 * - already-read chapters (before current position) muted like Reeden.
 */
@Composable
fun TocPanel(
    items: List<TocItem>,
    currentId: String?,
    onJump: (TocItem) -> Unit,
    modifier: Modifier = Modifier,
    searchEnabled: Boolean = true,
) {
    val listState = rememberLazyListState()
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val currentIndex = items.indexOfFirst { it.id == currentId }
    val visibleItems = remember(items, query) {
        if (query.isBlank()) items else items.filter { it.title.contains(query.trim(), ignoreCase = true) }
    }

    // 打开目录时定位到当前章（上方留两行上下文），书很长时不用手滑找。
    LaunchedEffect(currentId, items.size, query.isBlank()) {
        if (query.isBlank() && currentIndex >= 0) {
            listState.scrollToItem((currentIndex - 2).coerceAtLeast(0))
        }
    }

    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${t("Chapters")} · ${items.size}",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (searchEnabled) {
                IconButton(onClick = {
                    searchOpen = !searchOpen
                    if (!searchOpen) query = ""
                }) {
                    Icon(
                        painter = androidx.compose.ui.res.painterResource(R.drawable.ic_r_search),
                        contentDescription = t("Search"),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(20.dp).height(20.dp),
                    )
                }
            }
        }
        if (searchOpen) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text(t("Search contents"), fontSize = 13.sp) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().weight(1f)) {
            if (visibleItems.isEmpty()) {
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
            items(visibleItems, key = { it.id }) { item ->
                val isCurrent = item.id == currentId
                val origIndex = items.indexOfFirst { it.id == item.id }
                val isRead = currentIndex >= 0 && origIndex in 0 until currentIndex
                TocRow(
                    item = item,
                    isCurrent = isCurrent,
                    isRead = isRead,
                    onJump = { onJump(item) },
                )
            }
        }
    }
}

/** One directory row. */
@Composable
private fun TocRow(
    item: TocItem,
    isCurrent: Boolean,
    isRead: Boolean,
    onJump: () -> Unit,
) {
    val indentDp = ((item.level - 1).coerceIn(0, 6)) * 16
    val bg = if (isCurrent) MaterialTheme.colorScheme.primary.copy(alpha = 0.10f) else androidx.compose.ui.graphics.Color.Transparent
    val textColor = when {
        isCurrent -> MaterialTheme.colorScheme.primary
        isRead -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
        else -> MaterialTheme.colorScheme.onSurface
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(bg)
            .clickable(onClick = onJump)
            .height(androidx.compose.foundation.layout.IntrinsicSize.Min)
            .padding(start = (16 + indentDp).dp, end = 16.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(18.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(if (isCurrent) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = item.title,
            fontSize = when {
                item.level <= 1 -> 15.sp
                item.level == 2 -> 14.sp
                else -> 13.sp
            },
            fontWeight = when {
                isCurrent -> FontWeight.Bold
                item.level <= 1 -> FontWeight.Medium
                else -> FontWeight.Normal
            },
            color = textColor,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The current chapter's title, for a header that shows where the reader is.
 */
fun currentTocTitle(items: List<TocItem>, currentId: String?): String? =
    items.firstOrNull { it.id == currentId }?.title

/**
 * Resolves the mapped [TocItem] id for the reader's current Foliate position
 * (handles inferred L1/L2 flat-TOC chapters by CFI or label).
 */
fun foliateCurrentTocId(
    items: List<TocItem>,
    currentLabel: String,
    currentCfi: String,
): String? {
    val entries = items.map { ChapterNavigation.Entry(it.title, it.href.orEmpty(), it.cfi.orEmpty(), it.level) }
    val idx = ChapterNavigation.findCurrentIndex(entries, currentLabel, currentCfi) ?: return null
    return items.getOrNull(idx)?.id
}
