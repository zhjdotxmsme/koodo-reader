package com.koodoreader.reader.shell.mine

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.koodoreader.core.common.ShelfLogic
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.LibraryPrefs
import com.koodoreader.reader.shell.org.BookOrgLogic
import com.koodoreader.reader.shell.org.BookOrgStore
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedBackBar
import com.koodoreader.reader.shell.ui.ReedDivider
import com.koodoreader.reader.shell.ui.ReedDropdownMenu
import com.koodoreader.reader.shell.ui.ReedIcon
import com.koodoreader.reader.shell.ui.ReedIconButton
import com.koodoreader.reader.shell.ui.ReedMenuItem
import com.koodoreader.reader.shell.ui.ReedMoreButton
import com.koodoreader.reader.shell.ui.ReedPopupMenu
import com.koodoreader.reader.shell.ui.ReedSearchBar

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CategoryManageScreen(
    onBack: () -> Unit,
    onOpenCategoryBooks: (String) -> Unit,
    onAdjustShelfOrder: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val orgStore = remember(context) { BookOrgStore.get(context) }
    val s by orgStore.snapshot.collectAsStateWithLifecycle()
    val (shelves, updateShelves) = rememberShelfCategories()

    var showSearch by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var createOpen by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<String?>(null) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    var adjustOrderOpen by remember { mutableStateOf(false) }

    val alreadyExistsMsg = t("A category with this name already exists")
    val orderedAll = BookOrgLogic.orderedCategoryNames(shelves, s, includeEmpty = true)
    val allNames = orderedAll.map { it.first }
    val q = query.trim()
    val displayed = orderedAll.filter { (name, _) -> q.isEmpty() || name.contains(q, ignoreCase = true) }

    fun moveCategory(name: String, up: Boolean) {
        orgStore.moveCategory(name, up, allNames)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Reed.pageBg),
    ) {
        ReedBackBar(title = t("Category Management"), onBack = onBack) {
            ReedIconButton(
                resId = R.drawable.ic_r_search,
                onClick = {
                    showSearch = !showSearch
                    if (!showSearch) query = ""
                },
            )
            ReedIconButton(resId = R.drawable.ic_r_plus, onClick = { createOpen = true })
        }

        if (showSearch) {
            ReedSearchBar(
                value = query,
                onValueChange = { query = it },
                placeholder = t("Search categories"),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }

        Text(
            text = t("{count} categories").replace("{count}", allNames.size.toString()),
            fontSize = 14.sp,
            color = Reed.secondaryText,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        )

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 8.dp),
        ) {
            if (displayed.isEmpty()) {
                item {
                    MineEmptyState(
                        title = if (q.isNotEmpty()) t("No matching categories") else t("No categories yet"),
                        subtitle = if (q.isEmpty()) t("Categories organize your bookshelf without duplicating book files") else null,
                        actionLabel = if (q.isEmpty()) t("New category") else null,
                        onAction = if (q.isEmpty()) ({ createOpen = true }) else null,
                    )
                }
            } else {
                itemsIndexed(displayed, key = { _, pair -> pair.first }) { displayIndex, pair ->
                    val (name, keys) = pair
                    val fullIndex = allNames.indexOf(name)
                    val upLabel = t("Move up")
                    val downLabel = t("Move down")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .combinedClickable(
                                onClick = { onOpenCategoryBooks(name) },
                                onLongClick = { renameTarget = name },
                            )
                            .padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ReedIcon(R.drawable.ic_r_folder, Modifier.size(26.dp), Reed.primaryText)
                        Spacer(Modifier.width(16.dp))
                        Text(
                            text = name,
                            fontSize = 18.sp,
                            color = Reed.primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = keys.size.toString(),
                            fontSize = 18.sp,
                            color = Reed.secondaryText,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                        Box {
                            ReedMoreButton(onClick = { menuFor = name })
                            ReedDropdownMenu(
                                expanded = menuFor == name,
                                onDismiss = { menuFor = null },
                                items = listOf(
                                    ReedMenuItem(
                                        label = t("View books"),
                                        onClick = { onOpenCategoryBooks(name) },
                                        icon = R.drawable.ic_r_book_open,
                                    ),
                                    ReedMenuItem(
                                        label = t("Rename"),
                                        onClick = { renameTarget = name },
                                        icon = R.drawable.ic_r_edit,
                                    ),
                                    ReedMenuItem(
                                        label = upLabel,
                                        onClick = { moveCategory(name, true) },
                                        icon = R.drawable.ic_r_chevron_up,
                                        enabled = q.isEmpty() && fullIndex > 0,
                                    ),
                                    ReedMenuItem(
                                        label = downLabel,
                                        onClick = { moveCategory(name, false) },
                                        icon = R.drawable.ic_r_chevron_down,
                                        enabled = q.isEmpty() && fullIndex in 0 until (allNames.size - 1),
                                    ),
                                    ReedMenuItem(
                                        label = t("Delete category"),
                                        onClick = { deleteTarget = name },
                                        icon = R.drawable.ic_r_trash,
                                        danger = true,
                                        dividerBefore = true,
                                    ),
                                ),
                            )
                        }
                    }
                    if (displayIndex < displayed.lastIndex) {
                        ReedDivider(Modifier.padding(start = 62.dp))
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = t("Long-press or tap ... to edit categories; order matches bookshelf categories"),
                fontSize = 12.sp,
                color = Reed.secondaryText,
            )
            Text(
                text = t("Adjust shelf order"),
                fontSize = 14.sp,
                color = Reed.primary,
                textDecoration = TextDecoration.Underline,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { adjustOrderOpen = true }
                    .padding(top = 8.dp),
            )
        }
    }

    if (adjustOrderOpen) {
        AlertDialog(
            onDismissRequest = { adjustOrderOpen = false },
            title = { Text(t("Adjust shelf order"), fontWeight = FontWeight.Medium) },
            text = {
                if (allNames.isEmpty()) {
                    Text(
                        text = t("No categories yet"),
                        fontSize = 14.sp,
                        color = Reed.secondaryText,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp),
                    ) {
                        itemsIndexed(allNames, key = { _, name -> name }) { index, name ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = name,
                                    fontSize = 15.sp,
                                    color = Reed.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(
                                    onClick = { orgStore.moveCategory(name, true, allNames) },
                                    enabled = index > 0,
                                ) {
                                    ReedIcon(
                                        resId = R.drawable.ic_r_chevron_up,
                                        modifier = Modifier.size(20.dp),
                                        tint = if (index > 0) Reed.primaryText else Reed.secondaryText.copy(alpha = 0.4f),
                                    )
                                }
                                IconButton(
                                    onClick = { orgStore.moveCategory(name, false, allNames) },
                                    enabled = index in 0 until (allNames.size - 1),
                                ) {
                                    ReedIcon(
                                        resId = R.drawable.ic_r_chevron_down,
                                        modifier = Modifier.size(20.dp),
                                        tint = if (index in 0 until (allNames.size - 1)) Reed.primaryText else Reed.secondaryText.copy(alpha = 0.4f),
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { adjustOrderOpen = false }) { Text(t("Done"), color = Reed.primary) }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        adjustOrderOpen = false
                        onAdjustShelfOrder()
                    },
                ) { Text(t("Go to bookshelf"), color = Reed.primary) }
            },
        )
    }

    if (createOpen) {
        MineTextInputDialog(
            title = t("New category"),
            placeholder = t("Category name"),
            confirmLabel = t("Create"),
            onDismiss = { createOpen = false },
            onConfirm = { name ->
                var existed = false
                updateShelves { current ->
                    val c = ShelfLogic.create(current, name)
                    existed = c.changed == 0
                    c.shelves
                }
                if (existed) showMineToast(context, alreadyExistsMsg)
            },
        )
    }

    renameTarget?.let { target ->
        MineTextInputDialog(
            title = t("Rename category"),
            initialValue = target,
            placeholder = t("Category name"),
            confirmLabel = t("Rename"),
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                val cleanNew = newName.trim()
                val orderBefore = allNames
                var collision = false
                var renamedKeys: Set<String>? = null
                updateShelves { current ->
                    val c = ShelfLogic.rename(current, target, cleanNew)
                    collision = c.changed == 0 && cleanNew != target
                    if (c.changed > 0) renamedKeys = c.shelves.keys
                    c.shelves
                }
                if (collision) {
                    showMineToast(context, alreadyExistsMsg)
                } else {
                    val keysAfter = renamedKeys
                    if (keysAfter != null && cleanNew != target) {
                        val renamedOrder = renameCategoryInOrder(orderBefore, target, cleanNew)
                        orgStore.setCategoryOrder(mergeCategoryOrderPreserving(renamedOrder, keysAfter))
                    }
                }
            },
        )
    }

    deleteTarget?.let { target ->
        MineConfirmDialog(
            title = t("Delete category"),
            message = t("Delete category \"{name}\"? Books in it stay in your library and are not deleted.")
                .replace("{name}", target),
            confirmLabel = t("Delete"),
            danger = true,
            onDismiss = { deleteTarget = null },
            onConfirm = {
                updateShelves { current -> ShelfLogic.delete(current, target).shelves }
            },
        )
    }
}

@Composable
fun CategoryBooksScreen(
    categoryName: String,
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
    val (shelves, updateShelves) = rememberShelfCategories()

    var currentName by remember(categoryName) { mutableStateOf(categoryName) }
    var showSearch by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(MineBookSort.DEFAULT) }
    var sortDialogOpen by remember { mutableStateOf(false) }
    var addBooksOpen by remember { mutableStateOf(false) }
    var moreOpen by remember { mutableStateOf(false) }
    var renameOpen by remember { mutableStateOf(false) }
    var removeAllConfirmOpen by remember { mutableStateOf(false) }
    var pinTick by remember { mutableIntStateOf(0) }

    val alreadyExistsMsg = t("A category with this name already exists")
    val categoryKeys = shelves[currentName].orEmpty().distinct()
    val byKey = books.associateBy { it.key }
    val categoryBooks = categoryKeys.mapNotNull { byKey[it] }
    val visibleCategoryBooks = mineVisibleBooks(categoryBooks, libraryPrefs.trashed(), libraryPrefs.showPrivate)

    val q = query.trim()
    val pinnedKeys = remember(libraryPrefs, pinTick) { libraryPrefs.pinned() }
    val displayed = MineBookSort.sorted(
        list = visibleCategoryBooks.filter { book ->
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
                            label = t("Rename category"),
                            onClick = { renameOpen = true },
                            icon = R.drawable.ic_r_edit,
                        ),
                        ReedMenuItem(
                            label = t("Sort by"),
                            onClick = { sortDialogOpen = true },
                            icon = R.drawable.ic_r_sort,
                        ),
                        ReedMenuItem(
                            label = t("Remove all books from category"),
                            onClick = { removeAllConfirmOpen = true },
                            icon = R.drawable.ic_r_minus,
                            danger = true,
                            enabled = categoryKeys.isNotEmpty(),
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
                title = if (q.isNotEmpty()) t("No matching books") else t("No books in this category yet"),
                subtitle = if (q.isEmpty()) t("Add books from your library to this category") else null,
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
                        removeLabel = t("Remove from this category"),
                        onRemoveFromCurrent = {
                            updateShelves { current ->
                                ShelfLogic.removeBooks(current, currentName, listOf(book.key)).shelves
                            }
                        },
                        onPinChanged = { pinTick++ },
                        pinTick = pinTick,
                    )
                }
            }
        }
    }

    if (addBooksOpen) {
        val existing = shelves[currentName].orEmpty().toSet()
        val candidates = mineVisibleBooks(books, libraryPrefs.trashed(), libraryPrefs.showPrivate)
            .filter { it.key !in existing }
        MineBookPickerDialog(
            title = t("Add books"),
            books = candidates,
            confirmLabel = t("Add"),
            onDismiss = { addBooksOpen = false },
            onConfirm = { chosen ->
                updateShelves { current ->
                    val created = ShelfLogic.create(current, currentName)
                    ShelfLogic.addBooks(created.shelves, currentName, chosen).shelves
                }
            },
        )
    }

    if (renameOpen) {
        MineTextInputDialog(
            title = t("Rename category"),
            initialValue = currentName,
            placeholder = t("Category name"),
            confirmLabel = t("Rename"),
            onDismiss = { renameOpen = false },
            onConfirm = { newName ->
                val cleanNew = newName.trim()
                val orderBefore = BookOrgLogic.orderedCategoryNames(shelves, s, includeEmpty = true).map { it.first }
                var collision = false
                var renamedKeys: Set<String>? = null
                updateShelves { current ->
                    val c = ShelfLogic.rename(current, currentName, cleanNew)
                    collision = c.changed == 0 && cleanNew != currentName
                    if (c.changed > 0) renamedKeys = c.shelves.keys
                    c.shelves
                }
                if (collision) {
                    showMineToast(context, alreadyExistsMsg)
                } else {
                    val keysAfter = renamedKeys
                    if (keysAfter != null && cleanNew != currentName) {
                        val renamedOrder = renameCategoryInOrder(orderBefore, currentName, cleanNew)
                        orgStore.setCategoryOrder(mergeCategoryOrderPreserving(renamedOrder, keysAfter))
                        currentName = cleanNew
                    }
                }
            },
        )
    }

    if (sortDialogOpen) {
        MineChoiceDialog(
            title = t("Sort by"),
            options = listOf(
                t("Category order"),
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
            title = t("Remove all books from category"),
            message = t("Remove all {count} books from this category? Books stay in your library.")
                .replace("{count}", categoryKeys.size.toString()),
            confirmLabel = t("Remove"),
            danger = true,
            onDismiss = { removeAllConfirmOpen = false },
            onConfirm = {
                updateShelves { current ->
                    ShelfLogic.removeBooks(current, currentName, current[currentName].orEmpty().distinct()).shelves
                }
            },
        )
    }
}
