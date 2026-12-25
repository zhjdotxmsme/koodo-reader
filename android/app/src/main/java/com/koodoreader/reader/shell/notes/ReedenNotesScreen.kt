package com.koodoreader.reader.shell.notes

import android.app.Application
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.engine.annotate.AnnotationKind
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.NoteListItem
import com.koodoreader.reader.shell.NotesViewModel
import com.koodoreader.reader.shell.ShellDataHub
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedCard
import com.koodoreader.reader.shell.ui.ReedChip
import com.koodoreader.reader.shell.ui.ReedCover
import com.koodoreader.reader.shell.ui.ReedHeader
import com.koodoreader.reader.shell.ui.ReedIcon
import com.koodoreader.reader.shell.ui.ReedIconButton
import com.koodoreader.reader.shell.ui.ReedMenuItem
import com.koodoreader.reader.shell.ui.ReedMoreButton
import com.koodoreader.reader.shell.ui.ReedPopupMenu
import com.koodoreader.reader.shell.ui.ReedSearchBar
import com.koodoreader.reader.shell.ui.ReedSheet
import com.koodoreader.reader.shell.ui.ReedSheetHeader
import kotlinx.coroutines.launch

@Composable
fun ReedenNotesScreen(
    onJump: (bookKey: String, cfi: String?) -> Unit,
    onOpenNotesOfBook: (bookKey: String) -> Unit,
    onOpenSyncSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val viewModel: NotesViewModel = viewModel()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val hub = remember(context) { ShellDataHub.get(context.applicationContext as Application) }

    val state by viewModel.state.collectAsStateWithLifecycle()
    val books by hub.books.collectAsStateWithLifecycle()
    val sessions by hub.sessions.collectAsStateWithLifecycle()
    val manualEntries by hub.manualEntries.collectAsStateWithLifecycle()
    val fractions by hub.progressFractions.collectAsStateWithLifecycle()
    val settings = rememberNotesDisplayPrefs()

    LaunchedEffect(hub) { hub.refresh() }

    var kindFilter by remember { mutableStateOf(NoteKindFilter.ALL) }
    var order by remember { mutableStateOf(NoteOrderOption.DEFAULT) }
    var query by remember { mutableStateOf("") }
    var tagFilter by remember { mutableStateOf<String?>(null) }

    var selectionMode by remember { mutableStateOf(false) }
    var selectedKeys by remember { mutableStateOf<Set<String>>(hashSetOf()) }

    var sortMenuOpen by remember { mutableStateOf(false) }
    var moreMenuOpen by remember { mutableStateOf(false) }
    var sortSheetOpen by remember { mutableStateOf(false) }
    var filterSheetOpen by remember { mutableStateOf(false) }
    var displaySheetOpen by remember { mutableStateOf(false) }
    var tagManageOpen by remember { mutableStateOf(false) }
    var roamOpen by remember { mutableStateOf(false) }
    var confirmBatchDelete by remember { mutableStateOf(false) }

    var editingItem by remember { mutableStateOf<NoteListItem?>(null) }
    var tagEditingItem by remember { mutableStateOf<NoteListItem?>(null) }
    val expandedMap = remember { mutableStateMapOf<String, Boolean>() }

    BackHandler(enabled = selectionMode) {
        selectionMode = false
        selectedKeys = hashSetOf()
    }

    // 普通笔记中心排除独立书评行（书评统一在「我的书评」管理与统计，避免双重计数/重复导出）。
    val noteItems = remember(state.items) { state.items.filterNot { isBookReviewListItem(it) } }
    val allTags = remember(noteItems) { noteItems.flatMap { it.tags }.distinct().sorted() }
    val booksByKey = remember(books) { books.associateBy { it.key } }
    val bookAuthors = remember(books) { books.associate { it.key to it.author } }

    // 当前类型筛选后、未搜索/标签过滤前的集合（用于类型总数、搜索占位与组内计数口径）。
    val kindScopedItems = remember(noteItems, kindFilter) {
        noteItems.filter { kindFilter.matches(it) }
    }

    val filteredItems = remember(kindScopedItems, state.titles, query, tagFilter, order) {
        val byTag = if (tagFilter == null) kindScopedItems else kindScopedItems.filter { tagFilter in it.tags }
        val searched = NotesCenterLogic.search(byTag, query, state.titles)
        order.apply(searched)
    }

    val groups = remember(filteredItems, books, order) {
        val authors = books.associate { it.key to it.author }
        NotesCenterLogic.groupByBook(filteredItems, books, authors, query = "", order = order)
    }

    val secondsByBook = remember(groups, sessions, manualEntries) {
        groups.associate { it.bookKey to hub.totalSecondsForBook(it.bookKey) }
    }

    LaunchedEffect(kindFilter, tagFilter, query) {
        if (selectedKeys.isNotEmpty()) {
            selectedKeys = emptySet()
        }
    }

    val filtersLocked = selectionMode || selectedKeys.isNotEmpty()

    // 从未过滤全集取回选中项，保证「已选 N 项」与删除/导出/复制集合严格一致。
    val selectedItems = remember(noteItems, selectedKeys) {
        NotesCenterLogic.selectedFromAll(noteItems, selectedKeys)
    }
    val allVisibleSelected = filteredItems.isNotEmpty() && filteredItems.all { it.uiKey in selectedKeys }

    val copiedMsg = t("Copied to clipboard")
    val noShareMsg = t("No notes to share")
    val shareErrorMsg = t("Share failed")
    val exportSuccessMsg = t("Export succeeded")
    val exportEmptyMsg = t("No items to export")
    val exportFailedMsg = t("Export failed")
    val bookmarkLabel = t("Bookmark")
    val groupUnitLabel = noteKindUnitLabel(kindFilter)
    val searchPlaceholder = noteKindSearchPlaceholder(kindFilter, kindScopedItems.size)

    val onExportFormat: (NotesExportFormat) -> Unit = { format ->
        if (filteredItems.isEmpty()) {
            toast(context, exportEmptyMsg)
        } else {
            scope.launch {
                NotesExportSharer.exportAndShare(
                    context = context,
                    format = format,
                    items = filteredItems,
                    bookTitles = state.titles,
                    bookAuthors = bookAuthors,
                    bookTitleSlug = null,
                    successMessage = exportSuccessMsg,
                    emptyMessage = exportEmptyMsg,
                    failureMessage = exportFailedMsg,
                    bookmarkLabel = bookmarkLabel,
                )
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Reed.pageBg),
    ) {
        Column(Modifier.fillMaxSize()) {
            if (selectionMode) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = t("Selected {count} items").replace("{count}", selectedItems.size.toString()),
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = Reed.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            selectedKeys = if (allVisibleSelected) {
                                hashSetOf()
                            } else {
                                HashSet(filteredItems.map { it.uiKey })
                            }
                        },
                    ) {
                        Text(
                            text = if (allVisibleSelected) t("Deselect all") else t("Select all"),
                            color = Reed.primary,
                            maxLines = 1,
                        )
                    }
                    TextButton(
                        onClick = {
                            selectionMode = false
                            selectedKeys = hashSetOf()
                        },
                    ) { Text(t("Cancel"), maxLines = 1) }
                }
            } else {
                ReedHeader(
                    title = t("Notes"),
                    actions = {
                        ReedIconButton(R.drawable.ic_r_copy_plus, onClick = { roamOpen = true })
                        Box {
                            ReedIconButton(R.drawable.ic_r_sort_desc, onClick = { sortMenuOpen = true })
                            ReedPopupMenu(
                                expanded = sortMenuOpen,
                                onDismiss = { sortMenuOpen = false },
                                anchorTopOffsetDp = 48,
                                items = NoteOrderOption.entries.map { option ->
                                    ReedMenuItem(
                                        label = t(option.labelKey),
                                        onClick = { order = option },
                                        checked = option == order,
                                    )
                                },
                            )
                        }
                        Box {
                            ReedMoreButton(onClick = { moreMenuOpen = true }, circle = true)
                            ReedPopupMenu(
                                expanded = moreMenuOpen,
                                onDismiss = { moreMenuOpen = false },
                                anchorTopOffsetDp = 48,
                                items = listOf(
                                    ReedMenuItem(
                                        label = t("Select"),
                                        onClick = {
                                            selectionMode = true
                                            selectedKeys = hashSetOf()
                                        },
                                        icon = R.drawable.ic_r_check_list,
                                    ),
                                    ReedMenuItem(
                                        label = t("Note roaming"),
                                        onClick = { roamOpen = true },
                                        icon = R.drawable.ic_r_copy_plus,
                                    ),
                                    ReedMenuItem(
                                        label = t("Filter notes by type"),
                                        onClick = { filterSheetOpen = true },
                                        icon = R.drawable.ic_r_filter,
                                        trailing = noteKindFilterLabel(kindFilter),
                                        chevron = true,
                                        dividerBefore = true,
                                    ),
                                    ReedMenuItem(
                                        label = t("Sort order"),
                                        onClick = { sortSheetOpen = true },
                                        icon = R.drawable.ic_r_sort,
                                        chevron = true,
                                        dividerBefore = true,
                                    ),
                                    ReedMenuItem(
                                        label = t("Display settings"),
                                        onClick = { displaySheetOpen = true },
                                        icon = R.drawable.ic_r_type,
                                    ),
                                    ReedMenuItem(
                                        label = t("Note tags management"),
                                        onClick = { tagManageOpen = true },
                                        icon = R.drawable.ic_r_hash,
                                    ),
                                    ReedMenuItem(
                                        label = t("Copy to clipboard"),
                                        onClick = {
                                            if (filteredItems.isEmpty()) {
                                                toast(context, noShareMsg)
                                            } else {
                                                clipboard.setText(
                                                    AnnotatedString(
                                                        NotesCenterLogic.plainText(filteredItems, titles = state.titles),
                                                    ),
                                                )
                                                toast(context, copiedMsg)
                                            }
                                        },
                                        icon = R.drawable.ic_r_copy,
                                        dividerBefore = true,
                                    ),
                                    ReedMenuItem(
                                        label = t("Export CSV"),
                                        onClick = { onExportFormat(NotesExportFormat.CSV) },
                                        icon = R.drawable.ic_r_upload,
                                    ),
                                    ReedMenuItem(
                                        label = t("Export JSON"),
                                        onClick = { onExportFormat(NotesExportFormat.JSON) },
                                        icon = R.drawable.ic_r_upload,
                                    ),
                                    ReedMenuItem(
                                        label = t("Export Markdown"),
                                        onClick = { onExportFormat(NotesExportFormat.MARKDOWN) },
                                        icon = R.drawable.ic_r_upload,
                                    ),
                                    ReedMenuItem(
                                        label = t("Share"),
                                        onClick = {
                                            if (filteredItems.isEmpty()) {
                                                toast(context, noShareMsg)
                                            } else {
                                                val body = NotesCenterLogic.plainText(filteredItems, titles = state.titles)
                                                scope.launch {
                                                    writeAndShareCacheText(context, "notes-share.txt", body, shareErrorMsg)
                                                }
                                            }
                                        },
                                        icon = R.drawable.ic_r_share,
                                    ),
                                    ReedMenuItem(
                                        label = t("Sync and backup"),
                                        onClick = onOpenSyncSettings,
                                        icon = R.drawable.ic_r_sync,
                                        chevron = true,
                                        dividerBefore = true,
                                    ),
                                ),
                            )
                        }
                    },
                )
            }

            Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                ReedSearchBar(
                    value = query,
                    onValueChange = { if (!filtersLocked) query = it },
                    placeholder = searchPlaceholder,
                    modifier = Modifier.alpha(if (filtersLocked) 0.55f else 1f),
                )
                if (filtersLocked) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {},
                            ),
                    )
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (groups.isEmpty()) {
                    item(key = "empty") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(280.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (query.isNotBlank() || kindFilter != NoteKindFilter.ALL || tagFilter != null) {
                                    t("No results found")
                                } else {
                                    t("No notes yet")
                                },
                                fontSize = 15.sp,
                                color = Reed.secondaryText,
                            )
                        }
                    }
                } else if (!selectionMode) {
                    groups.forEach { group ->
                        item(key = "group:${group.bookKey}") {
                            val book = booksByKey[group.bookKey]
                            BookNoteGroupCard(
                                group = group,
                                book = book,
                                unitLabel = groupUnitLabel,
                                totalSeconds = secondsByBook[group.bookKey] ?: 0L,
                                fraction = fractions[group.bookKey] ?: 0.0,
                                onClick = { onOpenNotesOfBook(group.bookKey) },
                            )
                        }
                    }
                } else {
                    groups.forEach { group ->
                        item(key = "group_header:${group.bookKey}") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 4.dp, end = 4.dp, top = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = group.bookTitle,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Reed.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = "${group.count}",
                                    fontSize = 14.sp,
                                    color = Reed.secondaryText,
                                )
                            }
                        }
                        items(
                            items = group.items,
                            key = { it.uiKey },
                        ) { item ->
                            ReedenNoteCard(
                                item = item,
                                onJump = onJump,
                                onEdit = { editingItem = it },
                                onEditTags = { tagEditingItem = it },
                                onDelete = { viewModel.delete(it) },
                                compact = settings.compact,
                                showTags = settings.showTags,
                                showTime = settings.showTime,
                                expanded = expandedMap[item.uiKey] ?: false,
                                onExpandedChange = { expandedMap[item.uiKey] = it },
                                selectionMode = true,
                                selected = item.uiKey in selectedKeys,
                                onToggleSelect = {
                                    selectedKeys = HashSet(selectedKeys).apply {
                                        if (!add(item.uiKey)) remove(item.uiKey)
                                    }
                                },
                            )
                        }
                    }
                }
            }

            if (selectionMode) {
                SelectionActionBar(
                    actions = listOf(
                        SelectionAction(
                            icon = R.drawable.ic_r_copy,
                            label = t("Copy selected"),
                            enabled = selectedItems.isNotEmpty(),
                            onClick = {
                                clipboard.setText(
                                    AnnotatedString(NotesCenterLogic.plainText(selectedItems, titles = state.titles)),
                                )
                                toast(context, copiedMsg)
                            },
                        ),
                        SelectionAction(
                            icon = R.drawable.ic_r_upload,
                            label = t("Export selected Markdown"),
                            enabled = selectedItems.isNotEmpty(),
                            onClick = {
                                if (selectedItems.isEmpty()) {
                                    toast(context, exportEmptyMsg)
                                } else {
                                    scope.launch {
                                        NotesExportSharer.exportAndShare(
                                            context = context,
                                            format = NotesExportFormat.MARKDOWN,
                                            items = selectedItems,
                                            bookTitles = state.titles,
                                            bookAuthors = bookAuthors,
                                            bookTitleSlug = null,
                                            successMessage = exportSuccessMsg,
                                            emptyMessage = exportEmptyMsg,
                                            failureMessage = exportFailedMsg,
                                            bookmarkLabel = bookmarkLabel,
                                        )
                                    }
                                }
                            },
                        ),
                        SelectionAction(
                            icon = R.drawable.ic_r_trash,
                            label = t("Delete selected"),
                            danger = true,
                            enabled = selectedItems.isNotEmpty(),
                            onClick = { confirmBatchDelete = true },
                        ),
                    ),
                )
            }
        }

        if (roamOpen) {
            val roamPool = remember(noteItems, kindFilter, tagFilter, query, state.titles) {
                val byKind = noteItems.filter { kindFilter.matches(it) && it.kind != AnnotationKind.BOOKMARK }
                val byTag = if (tagFilter == null) byKind else byKind.filter { tagFilter in it.tags }
                NotesCenterLogic.search(byTag, query, state.titles)
                    .filter { it.selectedText.isNotBlank() || it.noteText.isNotBlank() }
            }
            NoteRoamOverlay(
                pool = roamPool,
                titles = state.titles,
                title = t("Note roaming"),
                onDismiss = { roamOpen = false },
                onJump = onJump,
            )
        }
    }

    if (sortSheetOpen) {
        SortOrderSheet(
            selected = order,
            onSelect = { order = it },
            onDismiss = { sortSheetOpen = false },
        )
    }

    if (filterSheetOpen) {
        ReedSheet(onDismiss = { filterSheetOpen = false }) {
            ReedSheetHeader(title = t("Filter notes by type"))
            Column(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                Text(
                    text = t("Note type"),
                    fontSize = 14.sp,
                    color = Reed.secondaryText,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .alpha(if (filtersLocked) 0.55f else 1f)
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    NoteKindFilter.entries.forEach { filter ->
                        ReedChip(
                            label = noteKindFilterLabel(filter),
                            selected = kindFilter == filter,
                            onClick = { if (!filtersLocked) kindFilter = filter },
                        )
                    }
                }
                if (allTags.isNotEmpty()) {
                    Text(
                        text = t("Tags"),
                        fontSize = 14.sp,
                        color = Reed.secondaryText,
                        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .alpha(if (filtersLocked) 0.55f else 1f)
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ReedChip(
                            label = t("All tags"),
                            selected = tagFilter == null,
                            onClick = { if (!filtersLocked) tagFilter = null },
                            capsuleBorder = true,
                        )
                        allTags.forEach { tag ->
                            ReedChip(
                                label = noteTagDisplayLabel(tag),
                                selected = tagFilter == tag,
                                onClick = { if (!filtersLocked) tagFilter = if (tagFilter == tag) null else tag },
                                capsuleBorder = true,
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        onClick = {
                            if (!filtersLocked) {
                                kindFilter = NoteKindFilter.ALL
                                tagFilter = null
                            }
                        },
                        enabled = !filtersLocked,
                    ) { Text(t("Reset")) }
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = { filterSheetOpen = false }) { Text(t("Done")) }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    if (displaySheetOpen) {
        NoteDisplaySettingsSheet(
            settings = settings,
            tagLabel = t("Show tag capsules"),
            showTimeOption = true,
            showCompactOption = true,
            onDismiss = { displaySheetOpen = false },
        )
    }

    if (tagManageOpen) {
        NoteTagManageSheet(onDismiss = { tagManageOpen = false }, bookKey = null)
    }

    if (confirmBatchDelete) {
        AlertDialog(
            onDismissRequest = { confirmBatchDelete = false },
            title = { Text(t("Delete selected")) },
            text = { Text(t("Are you sure you want to delete the selected notes?")) },
            confirmButton = {
                TextButton(onClick = {
                    confirmBatchDelete = false
                    viewModel.deleteAll(selectedItems)
                    selectedKeys = hashSetOf()
                    selectionMode = false
                }) { Text(t("Delete"), color = Reed.danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmBatchDelete = false }) { Text(t("Cancel")) }
            },
        )
    }

    editingItem?.let { item ->
        if (item.kind != AnnotationKind.BOOKMARK) {
            EditNoteDialog(
                item = item,
                onDismiss = { editingItem = null },
                onSave = { text -> viewModel.updateNote(item, text, item.tags) },
            )
        }
    }

    tagEditingItem?.let { item ->
        if (item.kind != AnnotationKind.BOOKMARK) {
            val bookTags = remember(state.items, item.bookKey) {
                state.items.filter { it.bookKey == item.bookKey }
                    .flatMap { it.tags }
                    .filter { it != BOOK_REVIEW_TAG }
                    .distinct()
            }
            NoteTagEditSheet(
                item = item,
                suggestedTags = bookTags,
                onDismiss = { tagEditingItem = null },
                onSave = { newTags -> viewModel.updateNote(item, item.noteText, newTags) },
            )
        }
    }
}

@Composable
private fun BookNoteGroupCard(
    group: BookNoteGroup,
    book: BookEntity?,
    unitLabel: String,
    totalSeconds: Long,
    fraction: Double,
    onClick: () -> Unit,
) {
    val durPart = if (totalSeconds >= 60L) formatDurationText(totalSeconds) else ""
    // 只展示真实统计的阅读时长；没有可靠的「已读字数」单列数据时绝不拿总字数×进度伪造已读字数。
    val detail = durPart

    ReedCard(onClick = onClick) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = "${group.count}",
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = Reed.primaryText,
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = unitLabel,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = Reed.primaryText,
                        modifier = Modifier.padding(bottom = 2.dp),
                    )
                }
                Text(
                    text = group.bookTitle,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                    color = Reed.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
                if (detail.isNotEmpty()) {
                    Text(
                        text = t("Read {detail}").replace("{detail}", detail),
                        fontSize = 12.sp,
                        color = Reed.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
            if (book != null) {
                Box(Modifier.padding(start = 10.dp)) {
                    ReedCover(
                        book = book,
                        modifier = Modifier
                            .width(68.dp)
                            .aspectRatio(5f / 7f),
                    )
                }
            } else {
                Box(Modifier.padding(start = 10.dp)) {
                    Box(
                        modifier = Modifier
                            .width(68.dp)
                            .aspectRatio(5f / 7f)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Reed.chipFill),
                        contentAlignment = Alignment.Center,
                    ) {
                        ReedIcon(R.drawable.ic_r_book, Modifier.size(24.dp), Reed.secondaryText)
                    }
                }
            }
        }
    }
}
