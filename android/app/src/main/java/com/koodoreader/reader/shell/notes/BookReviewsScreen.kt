package com.koodoreader.reader.shell.notes

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import com.koodoreader.reader.shell.LibraryPrefs
import com.koodoreader.reader.shell.NoteKindSemantics
import com.koodoreader.reader.shell.NoteListItem
import com.koodoreader.reader.shell.NotesViewModel
import com.koodoreader.reader.shell.ShellDataHub
import com.koodoreader.reader.shell.mine.BookReviewEditorDialog
import com.koodoreader.reader.shell.mine.mineVisibleBooks
import com.koodoreader.reader.shell.org.BookOrgStore
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedBackBar
import com.koodoreader.reader.shell.ui.ReedIconButton
import com.koodoreader.reader.shell.ui.ReedMenuItem
import com.koodoreader.reader.shell.ui.ReedMoreButton
import com.koodoreader.reader.shell.ui.ReedPopupMenu
import com.koodoreader.reader.shell.ui.ReedSearchBar
import kotlinx.coroutines.launch

@Composable
fun BookReviewsScreen(
    onBack: () -> Unit,
    onJump: (bookKey: String, cfi: String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val viewModel: NotesViewModel = viewModel()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val hub = remember(context) { ShellDataHub.get(context.applicationContext as Application) }
    val orgStore = remember(context) { BookOrgStore.get(context) }

    val state by viewModel.state.collectAsStateWithLifecycle()
    val books by hub.books.collectAsStateWithLifecycle()
    val orgSnapshot by orgStore.snapshot.collectAsStateWithLifecycle()
    val settings = rememberNotesDisplayPrefs()

    LaunchedEffect(hub) { hub.refresh() }

    var query by remember { mutableStateOf("") }
    var order by remember { mutableStateOf(NoteOrderOption.NEWEST) }
    var sortSheetOpen by remember { mutableStateOf(false) }
    var moreOpen by remember { mutableStateOf(false) }

    var bookPickerOpen by remember { mutableStateOf(false) }
    var pickerQuery by remember { mutableStateOf("") }
    var reviewEditorBookKey by remember { mutableStateOf<String?>(null) }
    var reviewEditorInitial by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var reviewEditorTitle by remember { mutableStateOf("") }

    var editingItem by remember { mutableStateOf<NoteListItem?>(null) }
    var tagEditingItem by remember { mutableStateOf<NoteListItem?>(null) }
    val expandedMap = remember { mutableStateMapOf<String, Boolean>() }

    val booksByKey = remember(books) { books.associateBy { it.key } }

    // 书评/想法集只收「纯想法」（无划线原文摘录），带原文的划线批注不混入。
    val reviews = remember(state.items) {
        state.items.filter { NoteKindSemantics.isStandaloneThought(it) }
    }

    val filteredReviews = remember(reviews, query, order, state.titles) {
        order.apply(NotesCenterLogic.search(reviews, query, state.titles))
    }

    val groupedReviews = remember(filteredReviews) {
        filteredReviews.groupBy { it.bookKey }
    }

    val copiedMsg = t("Copied to clipboard")
    val noShareMsg = t("No notes to share")
    val shareErrorMsg = t("Share failed")
    val reviewSaveFailedMsg = t("Failed to save review")
    val reviewTagLabel = t("Book review")

    fun openReviewEditorForBook(key: String, knownTitle: String? = null) {
        scope.launch {
            val initial = loadBookReview(context, key)
            reviewEditorInitial = initial
            reviewEditorTitle = knownTitle?.takeIf { it.isNotBlank() }
                ?: booksByKey[key]?.name.orEmpty().ifBlank {
                    state.titles[key].orEmpty().ifBlank { key }
                }
            reviewEditorBookKey = key
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Reed.pageBg),
    ) {
        Column(Modifier.fillMaxSize()) {
            ReedBackBar(
                title = t("My Reviews"),
                onBack = onBack,
                actions = {
                    ReedIconButton(
                        R.drawable.ic_r_plus,
                        onClick = {
                            pickerQuery = ""
                            bookPickerOpen = true
                        },
                    )
                    ReedIconButton(R.drawable.ic_r_sort, onClick = { sortSheetOpen = true })
                    Box {
                        ReedMoreButton(onClick = { moreOpen = true }, circle = true)
                        ReedPopupMenu(
                            expanded = moreOpen,
                            onDismiss = { moreOpen = false },
                            anchorTopOffsetDp = 44,
                            items = listOf(
                                ReedMenuItem(
                                    label = t("Copy all"),
                                    onClick = {
                                        if (filteredReviews.isEmpty()) {
                                            toast(context, noShareMsg)
                                        } else {
                                            clipboard.setText(
                                                AnnotatedString(
                                                    NotesCenterLogic.plainText(filteredReviews, titles = state.titles),
                                                ),
                                            )
                                            toast(context, copiedMsg)
                                        }
                                    },
                                    icon = R.drawable.ic_r_copy,
                                ),
                                ReedMenuItem(
                                    label = t("Share"),
                                    onClick = {
                                        if (filteredReviews.isEmpty()) {
                                            toast(context, noShareMsg)
                                        } else {
                                            val body = NotesCenterLogic.plainText(filteredReviews, titles = state.titles)
                                            scope.launch {
                                                writeAndShareCacheText(context, "reviews-share.txt", body, shareErrorMsg)
                                            }
                                        }
                                    },
                                    icon = R.drawable.ic_r_share,
                                ),
                                ReedMenuItem(
                                    label = t("Export Markdown"),
                                    onClick = {
                                        if (filteredReviews.isEmpty()) {
                                            toast(context, noShareMsg)
                                        } else {
                                            val body = notesToMarkdown(
                                                filteredReviews,
                                                state.titles,
                                                reviewTagLabel = reviewTagLabel,
                                            )
                                            scope.launch {
                                                writeAndShareCacheText(context, "my-reviews.md", body, shareErrorMsg)
                                            }
                                        }
                                    },
                                    icon = R.drawable.ic_r_upload,
                                ),
                            ),
                        )
                    }
                },
            )

            ReedSearchBar(
                value = query,
                onValueChange = { query = it },
                placeholder = t("Search {count} notes").replace("{count}", reviews.size.toString()),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )

            if (groupedReviews.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = if (query.isNotBlank()) {
                                t("No results found")
                            } else {
                                t("No standalone thoughts yet. Write a thought without an excerpt to see it here.")
                            },
                            fontSize = 15.sp,
                            color = Reed.secondaryText,
                        )
                        if (query.isBlank()) {
                            TextButton(
                                onClick = {
                                    pickerQuery = ""
                                    bookPickerOpen = true
                                },
                                modifier = Modifier.padding(top = 12.dp),
                            ) {
                                Text("+ " + t("Write book review"))
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    groupedReviews.forEach { (key, list) ->
                        item(key = "header:$key") {
                            val starCount = orgSnapshot.bookRatings[key] ?: 0
                            val hasTaggedReview = list.any { BOOK_REVIEW_TAG in it.tags }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 4.dp, end = 4.dp, top = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = booksByKey[key]?.name.orEmpty()
                                            .ifBlank { state.titles[key].orEmpty().ifBlank { key } },
                                        fontSize = 17.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Reed.primaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (starCount in 1..5) {
                                        Text(
                                            text = "★".repeat(starCount) + "☆".repeat(5 - starCount),
                                            fontSize = 13.sp,
                                            color = Color(0xFFF5A623),
                                            modifier = Modifier.padding(top = 2.dp),
                                        )
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                TextButton(onClick = { openReviewEditorForBook(key) }) {
                                    Text(
                                        text = if (hasTaggedReview) t("Edit book review") else t("Write book review"),
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                    )
                                }
                                Text(
                                    text = t("{count} thoughts").replace("{count}", list.size.toString()),
                                    fontSize = 13.sp,
                                    color = Reed.secondaryText,
                                    maxLines = 1,
                                )
                            }
                        }
                        items(
                            items = list,
                            key = { it.uiKey },
                        ) { noteItem ->
                            ReedenNoteCard(
                                item = noteItem,
                                onJump = onJump,
                                onEdit = { editingItem = it },
                                onEditTags = { tagEditingItem = it },
                                onDelete = { viewModel.delete(it) },
                                compact = settings.compact,
                                showTags = settings.showTags,
                                showTime = settings.showTime,
                                expanded = expandedMap[noteItem.uiKey] ?: false,
                                onExpandedChange = { expandedMap[noteItem.uiKey] = it },
                            )
                        }
                    }
                }
            }
        }
    }

    if (sortSheetOpen) {
        SortOrderSheet(
            selected = order,
            onSelect = { order = it },
            onDismiss = { sortSheetOpen = false },
        )
    }

    if (bookPickerOpen) {
        val libraryPrefs = remember(context) { LibraryPrefs(context.applicationContext) }
        val visibleBooks = mineVisibleBooks(books, libraryPrefs.trashed(), libraryPrefs.showPrivate)
        val pickerResults = remember(visibleBooks, pickerQuery) {
            val q = pickerQuery.trim()
            val sorted = visibleBooks.sortedBy { it.name.orEmpty().lowercase() }
            if (q.isEmpty()) {
                sorted
            } else {
                sorted.filter {
                    it.name.orEmpty().contains(q, ignoreCase = true) ||
                        it.author.orEmpty().contains(q, ignoreCase = true)
                }
            }
        }
        AlertDialog(
            onDismissRequest = { bookPickerOpen = false },
            title = { Text(t("Select a book")) },
            text = {
                Column(modifier = Modifier.heightIn(max = 480.dp)) {
                    ReedSearchBar(
                        value = pickerQuery,
                        onValueChange = { pickerQuery = it },
                        placeholder = t("Search books"),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                    )
                    if (pickerResults.isEmpty()) {
                        Text(
                            text = t("No results found"),
                            fontSize = 14.sp,
                            color = Reed.secondaryText,
                            modifier = Modifier.padding(vertical = 20.dp),
                        )
                    } else {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            items(items = pickerResults, key = { it.key }) { book ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            bookPickerOpen = false
                                            openReviewEditorForBook(book.key, book.name.orEmpty())
                                        }
                                        .padding(horizontal = 4.dp, vertical = 10.dp),
                                ) {
                                    Text(
                                        text = book.name.orEmpty().ifBlank { book.key },
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = Reed.primaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (!book.author.isNullOrBlank()) {
                                        Text(
                                            text = book.author.orEmpty(),
                                            fontSize = 12.sp,
                                            color = Reed.secondaryText,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(top = 2.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { bookPickerOpen = false }) {
                    Text(t("Cancel"))
                }
            },
        )
    }

    reviewEditorBookKey?.let { targetKey ->
        val initial = reviewEditorInitial ?: return@let
        BookReviewEditorDialog(
            bookKey = targetKey,
            bookName = reviewEditorTitle,
            initialStars = initial.first,
            initialText = initial.second,
            onDismiss = {
                reviewEditorBookKey = null
                reviewEditorInitial = null
            },
            onSave = { stars, reviewText ->
                scope.launch {
                    val ok = saveBookReview(context, targetKey, stars, reviewText, orgStore)
                    if (ok) {
                        reviewEditorBookKey = null
                        reviewEditorInitial = null
                    } else {
                        toast(context, reviewSaveFailedMsg)
                    }
                }
            },
        )
    }

    editingItem?.let { item ->
        if (BOOK_REVIEW_TAG in item.tags) {
            BookReviewEditorDialog(
                bookKey = item.bookKey,
                bookName = booksByKey[item.bookKey]?.name.orEmpty()
                    .ifBlank { state.titles[item.bookKey].orEmpty() },
                initialStars = orgSnapshot.bookRatings[item.bookKey] ?: 0,
                initialText = item.noteText,
                onDismiss = { editingItem = null },
                onSave = { stars, reviewText ->
                    scope.launch {
                        val ok = saveBookReview(
                            context,
                            item.bookKey,
                            stars,
                            reviewText,
                            orgStore,
                            reviewRowKey = item.key,
                        )
                        if (ok) {
                            editingItem = null
                        } else {
                            toast(context, reviewSaveFailedMsg)
                        }
                    }
                },
            )
        } else if (item.kind != AnnotationKind.BOOKMARK) {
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
