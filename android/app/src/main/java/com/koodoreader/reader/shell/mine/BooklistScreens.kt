package com.koodoreader.reader.shell.mine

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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.LibraryPrefs
import com.koodoreader.reader.shell.org.BookOrgLogic
import com.koodoreader.reader.shell.org.BookOrgStore
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedBackBar
import com.koodoreader.reader.shell.ui.ReedCard
import com.koodoreader.reader.shell.ui.ReedCover
import com.koodoreader.reader.shell.ui.ReedDropdownMenu
import com.koodoreader.reader.shell.ui.ReedIcon
import com.koodoreader.reader.shell.ui.ReedIconButton
import com.koodoreader.reader.shell.ui.ReedMenuItem
import com.koodoreader.reader.shell.ui.ReedMoreButton
import com.koodoreader.reader.shell.ui.ReedPopupMenu
import com.koodoreader.reader.shell.ui.ReedSearchBar

@Composable
fun BooklistManageScreen(
    onBack: () -> Unit,
    onOpenBooklist: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val orgStore = remember(context) { BookOrgStore.get(context) }
    val s by orgStore.snapshot.collectAsStateWithLifecycle()
    val hub = rememberMineHub()
    val books by hub.books.collectAsStateWithLifecycle()
    val libraryPrefs = remember(context) { LibraryPrefs(context) }

    var query by remember { mutableStateOf("") }
    var createOpen by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<String?>(null) }
    var menuFor by remember { mutableStateOf<String?>(null) }

    val alreadyExistsMsg = t("A booklist with this name already exists")
    val byKey = books.associateBy { it.key }
    val visibleIds = mineVisibleBooks(books, libraryPrefs.trashed(), libraryPrefs.showPrivate)
        .map { it.key }
        .toSet()
    val lists = BookOrgLogic.orderedBooklists(s).map { (name, keys) ->
        name to keys.filter { it in visibleIds }.distinct()
    }
    val q = query.trim()
    val displayed = lists.filter { (name, _) -> q.isEmpty() || name.contains(q, ignoreCase = true) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Reed.pageBg),
    ) {
        ReedBackBar(title = t("Booklist Management"), onBack = onBack) {
            ReedIconButton(resId = R.drawable.ic_r_plus, onClick = { createOpen = true })
        }

        ReedSearchBar(
            value = query,
            onValueChange = { query = it },
            placeholder = t("Search booklists"),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )

        Text(
            text = t("{count} booklists").replace("{count}", lists.size.toString()),
            fontSize = 13.sp,
            color = Reed.secondaryText,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        )

        if (displayed.isEmpty()) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.Center,
            ) {
                MineEmptyState(
                    title = if (q.isNotEmpty()) t("No matching booklists") else t("No booklists yet"),
                    subtitle = if (q.isEmpty()) t("Group books into custom reading lists such as to-buy or rereads") else null,
                )
                if (q.isEmpty()) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Button(
                            onClick = { createOpen = true },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Reed.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                        ) { Text(t("Create booklist")) }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(displayed, key = { it.first }) { (name, keys) ->
                    ReedCard(onClick = { onOpenBooklist(name) }) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                val covers = keys.take(3).mapNotNull { byKey[it] }
                                if (covers.isEmpty()) {
                                    Box(
                                        modifier = Modifier
                                            .width(40.dp)
                                            .aspectRatio(5f / 7f)
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(Reed.chipFill),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        ReedIcon(R.drawable.ic_r_bookmark, Modifier.size(20.dp), Reed.secondaryText)
                                    }
                                } else {
                                    covers.forEach { book ->
                                        ReedCover(book, Modifier.width(40.dp).aspectRatio(5f / 7f), cornerDp = 4)
                                    }
                                }
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = name,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Reed.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = t("{count} books").replace("{count}", keys.size.toString()),
                                    fontSize = 13.sp,
                                    color = Reed.secondaryText,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                                val summary = keys.take(3).mapNotNull { byKey[it]?.name }.joinToString(" · ")
                                if (summary.isNotEmpty()) {
                                    Text(
                                        text = summary,
                                        fontSize = 12.sp,
                                        color = Reed.secondaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 3.dp),
                                    )
                                }
                            }
                            Box {
                                ReedMoreButton(onClick = { menuFor = name })
                                ReedDropdownMenu(
                                    expanded = menuFor == name,
                                    onDismiss = { menuFor = null },
                                    items = listOf(
                                        ReedMenuItem(
                                            label = t("View books"),
                                            onClick = { onOpenBooklist(name) },
                                            icon = R.drawable.ic_r_book_open,
                                        ),
                                        ReedMenuItem(
                                            label = t("Rename"),
                                            onClick = { renameTarget = name },
                                            icon = R.drawable.ic_r_edit,
                                        ),
                                        ReedMenuItem(
                                            label = t("Delete booklist"),
                                            onClick = { deleteTarget = name },
                                            icon = R.drawable.ic_r_trash,
                                            danger = true,
                                            dividerBefore = true,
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

    if (createOpen) {
        MineTextInputDialog(
            title = t("New booklist"),
            placeholder = t("Booklist name"),
            confirmLabel = t("Create"),
            onDismiss = { createOpen = false },
            onConfirm = { name ->
                if (name in s.booklists) {
                    showMineToast(context, alreadyExistsMsg)
                } else {
                    orgStore.createBooklist(name)
                }
            },
        )
    }

    renameTarget?.let { target ->
        MineTextInputDialog(
            title = t("Rename booklist"),
            initialValue = target,
            placeholder = t("Booklist name"),
            confirmLabel = t("Rename"),
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                if (newName != target && newName in s.booklists) {
                    showMineToast(context, alreadyExistsMsg)
                } else {
                    orgStore.renameBooklist(target, newName)
                }
            },
        )
    }

    deleteTarget?.let { target ->
        MineConfirmDialog(
            title = t("Delete booklist"),
            message = t("Delete booklist \"{name}\"? Books themselves are not deleted.").replace("{name}", target),
            confirmLabel = t("Delete"),
            danger = true,
            onDismiss = { deleteTarget = null },
            onConfirm = { orgStore.deleteBooklist(target) },
        )
    }
}

@Composable
fun BooklistBooksScreen(
    listName: String,
    onBack: () -> Unit,
    onOpenBook: (String) -> Unit,
    onOpenBookDetail: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val orgStore = remember(context) { BookOrgStore.get(context) }
    val s by orgStore.snapshot.collectAsStateWithLifecycle()
    val hub = rememberMineHub()
    val books by hub.books.collectAsStateWithLifecycle()
    val fractions by hub.progressFractions.collectAsStateWithLifecycle()
    val libraryPrefs = remember(context) { LibraryPrefs(context) }

    var currentName by remember(listName) { mutableStateOf(listName) }
    var query by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf(MineBookSort.DEFAULT) }
    var sortDialogOpen by remember { mutableStateOf(false) }
    var addBooksOpen by remember { mutableStateOf(false) }
    var moreOpen by remember { mutableStateOf(false) }
    var renameOpen by remember { mutableStateOf(false) }
    var removeAllConfirmOpen by remember { mutableStateOf(false) }
    var pinTick by remember { mutableIntStateOf(0) }

    val alreadyExistsMsg = t("A booklist with this name already exists")
    val visibleBooks = mineVisibleBooks(books, libraryPrefs.trashed(), libraryPrefs.showPrivate)
    val visibleIds = visibleBooks.map { it.key }.toSet()
    val byKey = visibleBooks.associateBy { it.key }
    val allListKeys = s.booklists[currentName].orEmpty().distinct()
    val listKeys = allListKeys.filter { it in visibleIds }
    val listBooks = listKeys.mapNotNull { byKey[it] }

    val q = query.trim()
    val pinnedKeys = remember(libraryPrefs, pinTick) { libraryPrefs.pinned() }
    val displayed = MineBookSort.sorted(
        list = listBooks.filter { book ->
            q.isEmpty() || book.name.orEmpty().contains(q, ignoreCase = true) ||
                book.author.orEmpty().contains(q, ignoreCase = true)
        },
        sort = sort,
        fractions = fractions,
        pinned = pinnedKeys,
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Reed.pageBg),
    ) {
        ReedBackBar(title = currentName, onBack = onBack) {
            ReedIconButton(
                resId = R.drawable.ic_r_search,
                onClick = {
                    showSearch = !showSearch
                    if (!showSearch) query = ""
                },
            )
            ReedIconButton(resId = R.drawable.ic_r_plus, onClick = { addBooksOpen = true })
            Box {
                ReedMoreButton(circle = true, onClick = { moreOpen = true })
                ReedPopupMenu(
                    expanded = moreOpen,
                    onDismiss = { moreOpen = false },
                    alignEnd = true,
                    anchorTopOffsetDp = 44,
                    items = listOf(
                        ReedMenuItem(
                            label = t("Add books"),
                            onClick = { addBooksOpen = true },
                            icon = R.drawable.ic_r_plus,
                        ),
                        ReedMenuItem(
                            label = t("Rename booklist"),
                            onClick = { renameOpen = true },
                            icon = R.drawable.ic_r_edit,
                        ),
                        ReedMenuItem(
                            label = t("Sort by"),
                            onClick = { sortDialogOpen = true },
                            icon = R.drawable.ic_r_sort,
                        ),
                        ReedMenuItem(
                            label = t("Remove all books from booklist"),
                            onClick = { removeAllConfirmOpen = true },
                            icon = R.drawable.ic_r_minus,
                            danger = true,
                            enabled = allListKeys.isNotEmpty(),
                            dividerBefore = true,
                        ),
                    ),
                )
            }
        }

        if (showSearch) {
            ReedSearchBar(
                value = query,
                onValueChange = { query = it },
                placeholder = t("Search books"),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }

        Text(
            text = t("{count} books").replace("{count}", displayed.size.toString()),
            fontSize = 13.sp,
            color = Reed.secondaryText,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
        )

        if (displayed.isEmpty()) {
            MineEmptyState(
                title = if (q.isNotEmpty()) t("No matching books") else t("No books in this booklist yet"),
                subtitle = if (q.isEmpty()) t("Pick books from your library to add to this booklist") else null,
                actionLabel = if (q.isNotEmpty()) t("Clear search") else t("Add books"),
                onAction = if (q.isNotEmpty()) ({ query = "" }) else ({ addBooksOpen = true }),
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
                items(displayed, key = { it.key }) { book ->
                    val fraction = fractions[book.key] ?: 0.0
                    MineBookRow(
                        book = book,
                        fraction = fraction,
                        tags = s.bookTags[book.key].orEmpty(),
                        statusLabel = t(BookOrgLogic.effectiveStatus(book.key, s, fraction).labelKey),
                        onClick = { onOpenBookDetail(book.key) },
                        onOpenRead = { onOpenBook(book.key) },
                        onOpenDetail = { onOpenBookDetail(book.key) },
                        removeLabel = t("Remove from this booklist"),
                        onRemoveFromCurrent = {
                            orgStore.removeFromBooklist(currentName, listOf(book.key))
                        },
                        onPinChanged = { pinTick++ },
                        pinTick = pinTick,
                    )
                }
            }
        }
    }

    if (addBooksOpen) {
        val existing = s.booklists[currentName].orEmpty().toSet()
        val candidates = visibleBooks.filter { it.key !in existing }
        MineBookPickerDialog(
            title = t("Add books"),
            books = candidates,
            confirmLabel = t("Add"),
            onDismiss = { addBooksOpen = false },
            onConfirm = { chosen ->
                orgStore.addToBooklist(currentName, chosen)
            },
        )
    }

    if (renameOpen) {
        MineTextInputDialog(
            title = t("Rename booklist"),
            initialValue = currentName,
            placeholder = t("Booklist name"),
            confirmLabel = t("Rename"),
            onDismiss = { renameOpen = false },
            onConfirm = { newName ->
                if (newName != currentName && newName in s.booklists) {
                    showMineToast(context, alreadyExistsMsg)
                } else {
                    orgStore.renameBooklist(currentName, newName)
                    currentName = newName
                }
            },
        )
    }

    if (sortDialogOpen) {
        MineChoiceDialog(
            title = t("Sort by"),
            options = listOf(
                t("Booklist order"),
                t("Sort by title"),
                t("Sort by author"),
                t("Sort by progress"),
            ),
            selectedIndex = sort.ordinal,
            onSelect = { index -> sort = MineBookSort.entries[index] },
            onDismiss = { sortDialogOpen = false },
        )
    }

    if (removeAllConfirmOpen) {
        MineConfirmDialog(
            title = t("Remove all books from booklist"),
            message = t("Remove all {count} books from this booklist? Books stay in your library.")
                .replace("{count}", allListKeys.size.toString()),
            confirmLabel = t("Remove"),
            danger = true,
            onDismiss = { removeAllConfirmOpen = false },
            onConfirm = {
                orgStore.removeFromBooklist(currentName, allListKeys)
            },
        )
    }
}
