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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FloatingActionButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.koodoreader.engine.annotate.AnnotationKind
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.NoteListItem
import com.koodoreader.reader.shell.NotesViewModel
import com.koodoreader.reader.shell.ReaderProgressPrefs
import com.koodoreader.reader.shell.ShellDataHub
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedBackBar
import com.koodoreader.reader.shell.ui.ReedCard
import com.koodoreader.reader.shell.ui.ReedChip
import com.koodoreader.reader.shell.ui.ReedCover
import com.koodoreader.reader.shell.ui.ReedIcon
import com.koodoreader.reader.shell.ui.ReedIconButton
import com.koodoreader.reader.shell.ui.ReedMenuItem
import com.koodoreader.reader.shell.ui.ReedMoreButton
import com.koodoreader.reader.shell.ui.ReedPopupMenu
import com.koodoreader.reader.shell.ui.ReedSearchBar
import com.koodoreader.reader.shell.ui.formatNoteTime
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun BookNotesScreen(
    bookKey: String,
    onBack: () -> Unit,
    onJump: (bookKey: String, cfi: String?) -> Unit,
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
    var showSearch by remember { mutableStateOf(false) }

    var selectionMode by remember { mutableStateOf(false) }
    var selectedKeys by remember { mutableStateOf<Set<String>>(hashSetOf()) }

    var headerMoreOpen by remember { mutableStateOf(false) }
    var sortSheetOpen by remember { mutableStateOf(false) }
    var displaySheetOpen by remember { mutableStateOf(false) }
    var tagManageOpen by remember { mutableStateOf(false) }
    var reviewOpen by remember { mutableStateOf(false) }
    var confirmBatchDelete by remember { mutableStateOf(false) }

    var editingItem by remember { mutableStateOf<NoteListItem?>(null) }
    var tagEditingItem by remember { mutableStateOf<NoteListItem?>(null) }
    val expandedMap = remember { mutableStateMapOf<String, Boolean>() }

    BackHandler(enabled = selectionMode) {
        selectionMode = false
        selectedKeys = hashSetOf()
    }

    val book = books.firstOrNull { it.key == bookKey }
    val bookTitle = book?.name.orEmpty().ifBlank {
        state.titles[bookKey].orEmpty().ifBlank { bookKey }
    }
    val fraction = fractions[bookKey] ?: 0.0

    val bookItems = remember(state.items, bookKey) {
        state.items.filter { it.bookKey == bookKey }
    }
    val bookTags = remember(bookItems) {
        bookItems.flatMap { it.tags }.distinct().sorted()
    }
    val bookSessions = remember(sessions, bookKey) {
        sessions.filter { it.bookKey == bookKey }
    }
    val totalSeconds = remember(sessions, manualEntries, bookKey) {
        hub.totalSecondsForBook(bookKey)
    }

    val progressPrefs = remember(context) { ReaderProgressPrefs(context) }
    val lastProgressUpdatedAt = remember(progressPrefs, bookKey) {
        progressPrefs.updatedAtOf(bookKey)
    }
    val readingDateText = run {
        val first = bookSessions.minByOrNull { it.day }
        when {
            first != null && first.startMillis > 0L -> formatNoteTime(first.startMillis)
            first != null -> formatIsoDayShort(first.day)
            lastProgressUpdatedAt != null -> formatNoteTime(lastProgressUpdatedAt)
            else -> ""
        }
    }
    val finishDateText = run {
        if (fraction < 0.99) {
            ""
        } else {
            val last = bookSessions.maxByOrNull { it.day }
            when {
                last != null && last.endMillis > 0L -> formatNoteTime(last.endMillis)
                last != null -> formatIsoDayShort(last.day)
                else -> ""
            }
        }
    }

    // 当前类型筛选后、未搜索/标签过滤前的集合（与 filteredItems 构成严格子集关系）。
    val baseScopeItems = remember(bookItems, kindFilter) {
        bookItems.filter { kindFilter.matches(it) }
    }

    val filteredItems = remember(baseScopeItems, query, tagFilter, order, state.titles) {
        val byTag = if (tagFilter == null) baseScopeItems else baseScopeItems.filter { tagFilter in it.tags }
        val searched = NotesCenterLogic.search(byTag, query, state.titles)
        order.apply(searched)
    }

    LaunchedEffect(kindFilter, tagFilter, query) {
        if (selectedKeys.isNotEmpty()) {
            selectedKeys = emptySet()
        }
    }

    val filtersLocked = selectionMode || selectedKeys.isNotEmpty()

    // 从未过滤的本条全集取回选中项，保证「已选 N 项」与批量操作集合一致。
    val selectedItems = remember(bookItems, selectedKeys) {
        NotesCenterLogic.selectedFromAll(bookItems, selectedKeys)
    }
    val allVisibleSelected = filteredItems.isNotEmpty() && filteredItems.all { it.uiKey in selectedKeys }

    val copiedMsg = t("Copied to clipboard")
    val noShareMsg = t("No notes to share")
    val shareErrorMsg = t("Share failed")
    val exportSuccessMsg = t("Export succeeded")
    val exportEmptyMsg = t("No items to export")
    val exportFailedMsg = t("Export failed")
    val bookmarkLabel = t("Bookmark")
    val bookAuthors = remember(books) { books.associate { it.key to it.author } }
    val searchPlaceholder = noteKindSearchPlaceholder(kindFilter, baseScopeItems.size)
    val scopeCountTotal = NoteAlignmentLogic.alignedTotalCount(baseScopeItems)
    val scopeCountText = t("Showing {shown} of {total}")
        .replace("{shown}", filteredItems.size.toString())
        .replace("{total}", scopeCountTotal.toString())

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
                    bookTitleSlug = bookTitle,
                    successMessage = exportSuccessMsg,
                    emptyMessage = exportEmptyMsg,
                    failureMessage = exportFailedMsg,
                    bookmarkLabel = bookmarkLabel,
                )
            }
        }
    }

    val moreMenuItems = listOf(
        ReedMenuItem(
            label = t("Select"),
            onClick = {
                selectionMode = true
                selectedKeys = hashSetOf()
            },
            icon = R.drawable.ic_r_check_list,
        ),
        ReedMenuItem(
            label = t("Sort order"),
            onClick = { sortSheetOpen = true },
            icon = R.drawable.ic_r_sort,
            chevron = true,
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
                            NotesCenterLogic.plainText(filteredItems, bookTitle = bookTitle, titles = state.titles),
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
                    val body = NotesCenterLogic.plainText(filteredItems, bookTitle = bookTitle, titles = state.titles)
                    scope.launch {
                        writeAndShareCacheText(context, "book-notes-share.txt", body, shareErrorMsg)
                    }
                }
            },
            icon = R.drawable.ic_r_share,
        ),
        ReedMenuItem(
            label = t("Review notes"),
            onClick = { reviewOpen = true },
            icon = R.drawable.ic_r_refresh,
            dividerBefore = true,
        ),
    )

    val listState = rememberLazyListState()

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
                        .height(60.dp)
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = t("Selected {count} items").replace("{count}", selectedItems.size.toString()),
                        fontSize = 20.sp,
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
                ReedBackBar(
                    title = t("Notes"),
                    onBack = onBack,
                    actions = {
                        ReedIconButton(
                            R.drawable.ic_r_search,
                            onClick = {
                                showSearch = !showSearch
                                if (!showSearch) query = ""
                            },
                        )
                        ReedIconButton(R.drawable.ic_r_sort, onClick = { sortSheetOpen = true })
                        Box {
                            ReedMoreButton(onClick = { headerMoreOpen = true }, circle = true)
                            ReedPopupMenu(
                                expanded = headerMoreOpen,
                                onDismiss = { headerMoreOpen = false },
                                anchorTopOffsetDp = 44,
                                items = moreMenuItems,
                            )
                        }
                    },
                )
            }

            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 10.dp, bottom = 4.dp)) {
                ReedCard {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.Top) {
                            if (book != null) {
                                ReedCover(
                                    book = book,
                                    modifier = Modifier
                                        .width(84.dp)
                                        .aspectRatio(5f / 7f),
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .width(84.dp)
                                        .aspectRatio(5f / 7f)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(Reed.chipFill),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    ReedIcon(R.drawable.ic_r_book, Modifier.size(30.dp), Reed.secondaryText)
                                }
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = bookTitle,
                                    fontSize = 19.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Reed.primaryText,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val author = book?.author.orEmpty()
                                if (author.isNotBlank()) {
                                    Text(
                                        text = author,
                                        fontSize = 15.sp,
                                        color = Reed.secondaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 6.dp),
                                    )
                                }
                                if (readingDateText.isNotEmpty()) {
                                    Text(
                                        text = t("Reading date {date}").replace("{date}", readingDateText),
                                        fontSize = 13.sp,
                                        color = Reed.secondaryText,
                                        modifier = Modifier.padding(top = 8.dp),
                                    )
                                }
                                if (finishDateText.isNotEmpty()) {
                                    Text(
                                        text = t("Finish date {date}").replace("{date}", finishDateText),
                                        fontSize = 13.sp,
                                        color = Reed.secondaryText,
                                        modifier = Modifier.padding(top = 4.dp),
                                    )
                                }
                            }
                        }

                        val totalChars = book?.totalChars ?: 0
                        val minutes = totalSeconds / 60L
                        val speedText = if (minutes >= 1L && totalChars > 0) {
                            val readChars = totalChars.toDouble() * fraction.coerceIn(0.0, 1.0)
                            "${(readChars / minutes).roundToInt()} ${t("chars")}/${t("min")}"
                        } else {
                            "—"
                        }
                        val durationText = formatDurationText(totalSeconds)
                        val recordedCaption = t("Recorded notes")
                        val durationCaption = t("Time spent reading")
                        val speedCaption = t("Reading speed")
                        val countValue = scopeCountTotal.toString()
                        val countUnit = t("notes unit")

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 18.dp),
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Box(Modifier.height(28.dp), contentAlignment = Alignment.BottomCenter) {
                                    Row(verticalAlignment = Alignment.Bottom) {
                                        Text(countValue, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Reed.primaryText)
                                        Spacer(Modifier.width(3.dp))
                                        Text(countUnit, fontSize = 13.sp, color = Reed.primaryText, modifier = Modifier.padding(bottom = 2.dp))
                                    }
                                }
                                Text(recordedCaption, fontSize = 12.sp, color = Reed.secondaryText, modifier = Modifier.padding(top = 4.dp))
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Box(Modifier.height(28.dp), contentAlignment = Alignment.BottomCenter) {
                                    Text(durationText, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, color = Reed.primaryText)
                                }
                                Text(durationCaption, fontSize = 12.sp, color = Reed.secondaryText, modifier = Modifier.padding(top = 4.dp))
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Box(Modifier.height(28.dp), contentAlignment = Alignment.BottomCenter) {
                                    Text(speedText, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, color = Reed.primaryText)
                                }
                                Text(speedCaption, fontSize = 12.sp, color = Reed.secondaryText, modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                    }
                }
            }

            // 吸顶筛选区：放在 LazyColumn 外的父 Column 中，滚动笔记时不随列表滚走。
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Reed.pageBg)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState())
                        .alpha(if (filtersLocked) 0.55f else 1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    NoteKindFilter.entries.forEach { filter ->
                        ReedChip(
                            label = noteKindFilterLabel(filter),
                            selected = kindFilter == filter,
                            onClick = { if (!filtersLocked) kindFilter = filter },
                        )
                    }
                }
            }

            if (showSearch) {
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
            }

            if (bookTags.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Reed.pageBg)
                        .horizontalScroll(rememberScrollState())
                        .alpha(if (filtersLocked) 0.55f else 1f)
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ReedChip(
                        label = t("All tags"),
                        selected = tagFilter == null,
                        onClick = { if (!filtersLocked) tagFilter = null },
                        capsuleBorder = true,
                    )
                    bookTags.forEach { tag ->
                        ReedChip(
                            label = noteTagDisplayLabel(tag),
                            selected = tagFilter == tag,
                            onClick = { if (!filtersLocked) tagFilter = if (tagFilter == tag) null else tag },
                            capsuleBorder = true,
                        )
                    }
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                item(key = "scope_count") {
                    Text(
                        text = scopeCountText,
                        fontSize = 12.sp,
                        color = Reed.secondaryText,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
                    )
                }

                if (filteredItems.isEmpty()) {
                    item(key = "empty") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(220.dp),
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
                } else {
                    items(
                        items = filteredItems,
                        key = { it.uiKey },
                    ) { noteItem ->
                        ReedenNoteCard(
                            item = noteItem,
                            onJump = onJump,
                            onEdit = { editingItem = it },
                            onEditTags = { tagEditingItem = it },
                            onDelete = { viewModel.delete(it) },
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                            compact = settings.compact,
                            showTags = settings.showTags,
                            showTime = settings.showTime,
                            expanded = expandedMap[noteItem.uiKey] ?: false,
                            onExpandedChange = { expandedMap[noteItem.uiKey] = it },
                            selectionMode = selectionMode,
                            selected = noteItem.uiKey in selectedKeys,
                            onToggleSelect = {
                                selectedKeys = HashSet(selectedKeys).apply {
                                    if (!add(noteItem.uiKey)) remove(noteItem.uiKey)
                                }
                            },
                        )
                    }
                    item(key = "bottom_spacer") { Spacer(Modifier.height(56.dp)) }
                }
            }

            if (selectionMode) {
                SelectionActionBar(
                    actions = listOf(
                        SelectionAction(
                            icon = R.drawable.ic_r_copy,
                            label = t("Copy"),
                            enabled = selectedItems.isNotEmpty(),
                            onClick = {
                                clipboard.setText(
                                    AnnotatedString(
                                        NotesCenterLogic.plainText(selectedItems, bookTitle = bookTitle, titles = state.titles),
                                    ),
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
                                            bookTitleSlug = bookTitle,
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
                            label = t("Delete"),
                            danger = true,
                            enabled = selectedItems.isNotEmpty(),
                            onClick = { confirmBatchDelete = true },
                        ),
                        SelectionAction(
                            icon = R.drawable.ic_r_close,
                            label = t("Cancel"),
                            onClick = {
                                selectionMode = false
                                selectedKeys = hashSetOf()
                            },
                        ),
                    ),
                )
            }
        }

        FloatingActionButton(
            onClick = {
                scope.launch {
                    val lastIndex = listState.layoutInfo.totalItemsCount - 1
                    if (lastIndex >= 0) listState.animateScrollToItem(lastIndex)
                }
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 20.dp, bottom = if (selectionMode) 84.dp else 24.dp)
                .size(40.dp),
            shape = CircleShape,
            containerColor = Color(0xFF6B2D90),
            contentColor = Color.White,
        ) {
            Text("↓", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }

        if (reviewOpen) {
            val reviewPool = remember(bookItems, order) {
                order.apply(
                    bookItems.filter {
                        it.kind != AnnotationKind.BOOKMARK && (it.selectedText.isNotBlank() || it.noteText.isNotBlank())
                    },
                )
            }
            NoteRoamOverlay(
                pool = reviewPool,
                titles = state.titles,
                title = t("Review notes"),
                onDismiss = { reviewOpen = false },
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

    if (displaySheetOpen) {
        NoteDisplaySettingsSheet(
            settings = settings,
            tagLabel = t("Show tags"),
            showTimeOption = true,
            showCompactOption = true,
            onDismiss = { displaySheetOpen = false },
        )
    }

    if (tagManageOpen) {
        NoteTagManageSheet(onDismiss = { tagManageOpen = false }, bookKey = bookKey)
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
            val editTagSuggestions = remember(bookTags) { bookTags.filter { it != BOOK_REVIEW_TAG } }
            NoteTagEditSheet(
                item = item,
                suggestedTags = editTagSuggestions,
                onDismiss = { tagEditingItem = null },
                onSave = { newTags -> viewModel.updateNote(item, item.noteText, newTags) },
            )
        }
    }
}
