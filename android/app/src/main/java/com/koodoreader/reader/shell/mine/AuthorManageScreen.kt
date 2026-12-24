package com.koodoreader.reader.shell.mine

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.LibraryPrefs
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedBackBar
import com.koodoreader.reader.shell.ui.ReedCard
import com.koodoreader.reader.shell.ui.ReedCover
import com.koodoreader.reader.shell.ui.ReedDivider
import com.koodoreader.reader.shell.ui.ReedIcon
import com.koodoreader.reader.shell.ui.ReedPopupMenu
import com.koodoreader.reader.shell.ui.ReedMenuItem
import com.koodoreader.reader.shell.ui.ReedMoreButton
import com.koodoreader.reader.shell.ui.ReedSearchBar
import kotlin.math.roundToInt

/** True when [author] or any book title inside the group matches [query]. */
internal fun authorGroupMatchesQuery(
    author: String,
    booksInGroup: List<BookEntity>,
    query: String,
): Boolean {
    val q = query.trim()
    if (q.isEmpty()) return true
    if (author.contains(q, ignoreCase = true)) return true
    return booksInGroup.any { it.name.orEmpty().contains(q, ignoreCase = true) }
}

/**
 * Books to show inside an expanded author group for [query]:
 * - author name matched (or blank query): show all books of the author;
 * - only book titles matched: show only matching titles.
 */
internal fun authorGroupVisibleBooks(
    author: String,
    booksInGroup: List<BookEntity>,
    query: String,
): List<BookEntity> {
    val q = query.trim()
    if (q.isEmpty() || author.contains(q, ignoreCase = true)) return booksInGroup
    return booksInGroup.filter { it.name.orEmpty().contains(q, ignoreCase = true) }
}

/** `matched/total` count label when only book titles matched, or null for the default count. */
internal fun authorGroupHitCountLabel(
    author: String,
    shownBooks: Int,
    totalBooks: Int,
    query: String,
): String? {
    val q = query.trim()
    return if (q.isNotEmpty() && !author.contains(q, ignoreCase = true)) "$shownBooks/$totalBooks" else null
}

@Composable
fun AuthorManageScreen(
    onBack: () -> Unit,
    onOpenBook: (String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenBookDetail: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val hub = rememberMineHub()
    val books by hub.books.collectAsStateWithLifecycle()
    val fractions by hub.progressFractions.collectAsStateWithLifecycle()
    val libraryPrefs = remember(context) { LibraryPrefs(context) }

    var query by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf<Set<String>>(emptySet()) }
    var sortByCount by remember { mutableStateOf(false) }
    var moreOpen by remember { mutableStateOf(false) }
    var bookMenuFor by remember { mutableStateOf<String?>(null) }

    val unknownAuthorLabel = t("Unknown author")
    val visibleBooks = mineVisibleBooks(books, libraryPrefs.trashed(), libraryPrefs.showPrivate)
    val grouped = visibleBooks
        .groupBy { book -> book.author?.trim()?.takeIf { it.isNotBlank() } ?: unknownAuthorLabel }
        .entries
        .let { entries ->
            if (sortByCount) entries.sortedByDescending { it.value.size }.map { it.key to it.value }
            else entries.sortedBy { it.key.lowercase() }.map { it.key to it.value }
        }

    val q = query.trim()
    val displayed = grouped.filter { (author, booksInGroup) ->
        authorGroupMatchesQuery(author, booksInGroup, q)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Reed.pageBg),
    ) {
        ReedBackBar(title = t("Author Management"), onBack = onBack) {
            Box {
                ReedMoreButton(circle = true, onClick = { moreOpen = true })
                ReedPopupMenu(
                    expanded = moreOpen,
                    onDismiss = { moreOpen = false },
                    alignEnd = true,
                    anchorTopOffsetDp = 44,
                    items = listOf(
                        ReedMenuItem(
                            label = t("Expand all"),
                            onClick = { expanded = displayed.map { it.first }.toSet() },
                            icon = R.drawable.ic_r_chevron_down,
                        ),
                        ReedMenuItem(
                            label = t("Collapse all"),
                            onClick = { expanded = emptySet() },
                            icon = R.drawable.ic_r_chevron_up,
                        ),
                        ReedMenuItem(
                            label = t("Sort by name"),
                            onClick = { sortByCount = false },
                            checked = !sortByCount,
                            dividerBefore = true,
                        ),
                        ReedMenuItem(
                            label = t("Sort by book count"),
                            onClick = { sortByCount = true },
                            checked = sortByCount,
                        ),
                    ),
                )
            }
        }

        ReedSearchBar(
            value = query,
            onValueChange = { query = it },
            placeholder = t("Search authors or books"),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )

        Text(
            text = t("{count} authors").replace("{count}", grouped.size.toString()),
            fontSize = 13.sp,
            color = Reed.secondaryText,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        )

        if (displayed.isEmpty()) {
            MineEmptyState(
                title = if (q.isNotEmpty()) t("No matching authors") else t("No authors in your library yet"),
                modifier = Modifier.weight(1f),
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(displayed, key = { it.first }) { (author, authorBooks) ->
                    val isExpanded = author in expanded || (q.isNotEmpty() && authorGroupMatchesQuery(author, authorBooks, q))
                    val shownBooks = authorGroupVisibleBooks(author, authorBooks, q)
                    ReedCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    expanded = if (author in expanded) expanded - author else expanded + author
                                }
                                .padding(horizontal = 14.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ReedIcon(R.drawable.ic_r_user, Modifier.size(23.dp), Reed.primaryText)
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = author,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium,
                                color = Reed.primaryText,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            val hitCount = authorGroupHitCountLabel(author, shownBooks.size, authorBooks.size, q)
                            Text(
                                text = hitCount ?: t("{count} books").replace("{count}", authorBooks.size.toString()),
                                fontSize = 14.sp,
                                color = Reed.secondaryText,
                            )
                            Spacer(Modifier.width(6.dp))
                            ReedIcon(
                                resId = if (isExpanded) R.drawable.ic_r_chevron_down else R.drawable.ic_r_chevron_right,
                                modifier = Modifier.size(20.dp),
                                tint = Reed.secondaryText,
                            )
                        }
                        if (isExpanded) {
                            ReedDivider()
                            shownBooks.forEach { book ->
                                val fraction = fractions[book.key] ?: 0.0
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenBook(book.key) }
                                        .padding(start = 44.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    ReedCover(
                                        book,
                                        Modifier.width(36.dp).aspectRatio(5f / 7f),
                                        cornerDp = 4,
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = book.name.orEmpty().ifBlank { book.key },
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = Reed.primaryText,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "${(fraction.coerceIn(0.0, 1.0) * 100).roundToInt()}%",
                                            fontSize = 12.sp,
                                            color = Reed.secondaryText,
                                            modifier = Modifier.padding(top = 3.dp),
                                        )
                                    }
                                    Spacer(Modifier.width(4.dp))
                                    Box {
                                        ReedMoreButton(onClick = { bookMenuFor = book.key })
                                        ReedPopupMenu(
                                            expanded = bookMenuFor == book.key,
                                            onDismiss = { bookMenuFor = null },
                                            alignEnd = true,
                                            anchorTopOffsetDp = 36,
                                            items = listOf(
                                                ReedMenuItem(
                                                    label = t("Book details"),
                                                    onClick = {
                                                        val openDetail = onOpenBookDetail
                                                        if (openDetail != null) openDetail(book.key) else onOpenBook(book.key)
                                                    },
                                                    icon = R.drawable.ic_r_info,
                                                ),
                                                ReedMenuItem(
                                                    label = t("Open in reader"),
                                                    onClick = { onOpenBook(book.key) },
                                                    icon = R.drawable.ic_r_book_open,
                                                ),
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
