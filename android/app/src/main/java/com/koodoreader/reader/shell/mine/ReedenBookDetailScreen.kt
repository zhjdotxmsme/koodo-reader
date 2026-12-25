package com.koodoreader.reader.shell.mine

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelStoreOwner
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.koodoreader.core.data.KoodoDatabaseProvider
import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.LibraryPrefs
import com.koodoreader.reader.shell.LibraryViewModel
import com.koodoreader.reader.shell.PrivateBooksGate
import com.koodoreader.reader.shell.org.BookOrgLogic
import com.koodoreader.reader.shell.org.BookOrgStore
import com.koodoreader.reader.shell.org.ShelfBookStatus
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedBackBar
import com.koodoreader.reader.shell.ui.ReedChip
import com.koodoreader.reader.shell.ui.ReedCover
import com.koodoreader.reader.shell.ui.ReedIcon
import com.koodoreader.reader.shell.ui.ReedMenuItem
import com.koodoreader.reader.shell.ui.ReedMoreButton
import com.koodoreader.reader.shell.ui.ReedPopupMenu
import com.koodoreader.reader.shell.ui.ReedRow
import com.koodoreader.reader.shell.ui.ReedUnderlineTabs
import com.koodoreader.reader.shell.ui.ReedSection
import com.koodoreader.reader.shell.ui.ReedSheet
import com.koodoreader.reader.shell.ui.ReedSheetHeader
import com.koodoreader.reader.shell.ui.ReedSheetScrollContent
import com.koodoreader.reader.shell.ui.formatNoteTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

@Composable
private fun DetailHeroStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, fontSize = 12.sp, color = Reed.secondaryText, maxLines = 1)
        Spacer(Modifier.height(4.dp))
        Text(
            value,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = Reed.primaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun formatCompactCount(value: Long): String = when {
    value >= 10_000L -> String.format(Locale.CHINA, "%.1f 万", value / 10_000.0).replace(".0 万", "万")
    else -> String.format(Locale.US, "%,d", value)
}

@Composable
private fun DetailBadge(label: String, icon: Int? = null) {
    Surface(
        shape = RoundedCornerShape(7.dp),
        color = Reed.chipFill,
        contentColor = Reed.primaryText,
        border = null,
        shadowElevation = 0.dp,
        tonalElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                ReedIcon(icon, Modifier.size(15.dp), Reed.secondaryText)
                Spacer(Modifier.width(4.dp))
            }
            Text(label, fontSize = 12.sp, color = Reed.secondaryText)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReedenBookDetailScreen(
    bookKey: String,
    onBack: () -> Unit,
    onOpenBook: (String) -> Unit,
    onOpenBookNotes: (String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenTagBooks: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val db = remember(context) { KoodoDatabaseProvider.get(context) }
    val orgStore = remember(context) { BookOrgStore.get(context) }
    val s by orgStore.snapshot.collectAsStateWithLifecycle()
    val hub = rememberMineHub()
    val books by hub.books.collectAsStateWithLifecycle()
    val fractions by hub.progressFractions.collectAsStateWithLifecycle()
    val sessions by hub.sessions.collectAsStateWithLifecycle()
    val manualEntries by hub.manualEntries.collectAsStateWithLifecycle()

    var localBook by remember(bookKey) { mutableStateOf<BookEntity?>(null) }
    var loaded by remember(bookKey) { mutableStateOf(false) }

    LaunchedEffect(bookKey) {
        localBook = withContext(Dispatchers.IO) {
            runCatching { db.bookDao().getByKey(bookKey) }.getOrNull()
        }
        loaded = true
    }

    val book = books.firstOrNull { it.key == bookKey } ?: localBook
    val privateGate = remember(context) {
        PrivateBooksGate.shared(LibraryPrefs(context.applicationContext))
    }
    val gateUnlocked by privateGate.unlockedFlow.collectAsStateWithLifecycle()
    val bookLocked = book?.isPrivate == true && !gateUnlocked

    var moreOpen by remember { mutableStateOf(false) }
    var statusDialogOpen by remember { mutableStateOf(false) }
    var tagDialogOpen by remember { mutableStateOf(false) }
    var editOpen by remember { mutableStateOf(false) }
    var trashConfirmOpen by remember { mutableStateOf(false) }
    var ratingDialogOpen by remember { mutableStateOf(false) }
    var booklistDialogOpen by remember { mutableStateOf(false) }
    var categoryDialogOpen by remember { mutableStateOf(false) }

    val libraryPrefs = remember(context) { LibraryPrefs(context.applicationContext) }
    var isFavorite by remember(bookKey) { mutableStateOf(bookKey in libraryPrefs.favorites()) }
    val favoriteListener = remember(libraryPrefs, bookKey) {
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "favoriteBooks") isFavorite = bookKey in libraryPrefs.favorites()
        }
    }
    DisposableEffect(libraryPrefs, bookKey) {
        val sp = context.applicationContext.getSharedPreferences("library_prefs", Context.MODE_PRIVATE)
        sp.registerOnSharedPreferenceChangeListener(favoriteListener)
        onDispose { sp.unregisterOnSharedPreferenceChangeListener(favoriteListener) }
    }
    // Reactive mirror of LibraryPrefs.shelves (updates via SharedPreferences listener).
    val (shelves) = rememberShelfCategories()

    var pendingPrivateTarget by remember { mutableStateOf<Boolean?>(null) }
    val activityVmOwner = context as? ViewModelStoreOwner
    val libraryViewModel: LibraryViewModel = if (activityVmOwner != null) {
        viewModel(viewModelStoreOwner = activityVmOwner)
    } else {
        viewModel()
    }

    val privateMarkedMsg = t("Marked as private")
    val privateUnmarkedMsg = t("Private mark removed")
    val privateChangeFailedMsg = t("Private status could not be changed; please try again")
    val movedToTrashMsg = t("Moved to trash")
    val moveToTrashTitle = t("Move to Trash")
    val moveToTrashMessage = t("Move this book to the Trash? You can restore it from Trash later.")
    val trashConfirmLabel = t("Move to Trash")

    val detailScope = rememberCoroutineScope()
    val rereadStore = remember(context) { com.koodoreader.reader.shell.org.BookRereadStore(context) }
    var rereadTick by remember { mutableStateOf(0) }
    val charStore = remember(context) { com.koodoreader.reader.shell.org.BookCharacterStore(context) }
    var charList by remember(book?.key) { mutableStateOf(book?.key?.let { charStore.list(it) }.orEmpty()) }
    var detailTab by remember(book?.key) { mutableStateOf(0) }
    var reviewDialogOpen by remember { mutableStateOf(false) }
    var reviewTextLoaded by remember(book?.key) { mutableStateOf("") }
    var reviewRefreshTick by remember { mutableStateOf(0) }
    var rereadConfirmOpen by remember { mutableStateOf(false) }
    var manualStatsOpen by remember { mutableStateOf(false) }
    var resetDataConfirmOpen by remember { mutableStateOf(false) }
    var localProgressOverride by remember(book?.key) { mutableStateOf<Double?>(null) }
    LaunchedEffect(book?.key, reviewRefreshTick, bookLocked) {
        if (bookLocked) {
            reviewTextLoaded = ""
            return@LaunchedEffect
        }
        val k = book?.key ?: return@LaunchedEffect
        reviewTextLoaded = com.koodoreader.reader.shell.notes.loadBookReview(context, k).second
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Reed.pageBg),
    ) {
        ReedBackBar(title = t("Book Details"), onBack = onBack) {
            if (!bookLocked) {
            Box {
                ReedMoreButton(circle = true, onClick = { moreOpen = true })
                ReedPopupMenu(
                    expanded = moreOpen,
                    onDismiss = { moreOpen = false },
                    alignEnd = true,
                    anchorTopOffsetDp = 44,
                    items = listOf(
                        ReedMenuItem(
                            label = t("Add reading manually"),
                            onClick = { manualStatsOpen = true },
                            icon = R.drawable.ic_r_clock,
                            enabled = book != null,
                        ),
                        ReedMenuItem(
                            label = t("Start reread"),
                            onClick = { rereadConfirmOpen = true },
                            icon = R.drawable.ic_r_sync,
                            enabled = book != null,
                        ),
                        ReedMenuItem(
                            label = t("Reset reading data"),
                            onClick = { resetDataConfirmOpen = true },
                            icon = R.drawable.ic_r_refresh,
                            enabled = book != null,
                            dividerBefore = true,
                        ),
                        ReedMenuItem(
                            label = t("Mark as..."),
                            onClick = { statusDialogOpen = true },
                            icon = R.drawable.ic_r_check_circle,
                            enabled = book != null,
                        ),
                        ReedMenuItem(
                            label = if (book?.isPrivate == true) t("Unmark as private") else t("Mark as private"),
                            onClick = {
                                val target = book
                                if (target != null && pendingPrivateTarget == null && !bookLocked) {
                                    val nextPrivate = !target.isPrivate
                                    pendingPrivateTarget = nextPrivate
                                    detailScope.launch {
                                        val ok = libraryViewModel.setPrivateNow(target.key, nextPrivate)
                                        pendingPrivateTarget = null
                                        val msg = if (ok) {
                                            if (nextPrivate) privateMarkedMsg else privateUnmarkedMsg
                                        } else {
                                            privateChangeFailedMsg
                                        }
                                        showMineToast(context, msg)
                                    }
                                }
                            },
                            icon = R.drawable.ic_r_lock,
                            enabled = book != null && pendingPrivateTarget == null,
                        ),
                        ReedMenuItem(
                            label = t("Edit information"),
                            onClick = { editOpen = true },
                            icon = R.drawable.ic_r_edit,
                            enabled = book != null,
                        ),
                        ReedMenuItem(
                            label = t("Edit tags"),
                            onClick = { tagDialogOpen = true },
                            icon = R.drawable.ic_r_tag,
                            enabled = book != null,
                            dividerBefore = true,
                        ),
                        ReedMenuItem(
                            label = t("Add to booklist"),
                            onClick = { booklistDialogOpen = true },
                            icon = R.drawable.ic_r_bookmark,
                            enabled = book != null,
                        ),
                        ReedMenuItem(
                            label = t("Add to category"),
                            onClick = { categoryDialogOpen = true },
                            icon = R.drawable.ic_r_folder,
                            enabled = book != null,
                        ),
                        ReedMenuItem(
                            label = if (isFavorite) t("Remove from favorites") else t("Favorite"),
                            onClick = {
                                val target = book
                                if (target != null) {
                                    val current = libraryPrefs.favorites()
                                    val next = if (target.key in current) current - target.key else current + target.key
                                    libraryPrefs.setFavorites(next)
                                    isFavorite = target.key in next
                                }
                            },
                            icon = R.drawable.ic_r_star,
                            checked = isFavorite,
                            enabled = book != null,
                        ),
                        ReedMenuItem(
                            label = moveToTrashTitle,
                            onClick = { trashConfirmOpen = true },
                            icon = R.drawable.ic_r_trash,
                            danger = true,
                            enabled = book != null,
                            dividerBefore = true,
                        ),
                    ),
                )
            }
            }
        }

        if (book == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = if (!loaded && books.isEmpty()) t("Loading...") else t("Book not found"),
                    fontSize = 15.sp,
                    color = Reed.secondaryText,
                )
            }
            return@Column
        }

        if (bookLocked) {
            // Generic lock card only: never render cover, title, author, description,
            // review, character list or notes of a locked private book.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ReedIcon(
                        R.drawable.ic_r_lock,
                        Modifier.size(40.dp),
                        Reed.secondaryText,
                    )
                    Text(
                        text = PrivateBooksGate.UNLOCK_TITLE,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = Reed.primaryText,
                    )
                    Text(
                        text = "Unlock to view this private book's details.",
                        fontSize = 14.sp,
                        color = Reed.secondaryText,
                        textAlign = TextAlign.Center,
                    )
                    Button(
                        onClick = { requestDetailPrivateUnlock(context, privateGate) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(PrivateBooksGate.UNLOCK_TITLE) }
                    OutlinedButton(
                        onClick = onBack,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(t("Back")) }
                }
            }
            return@Column
        }

        rereadTick // read state so round display recomposes after starting a new round
        val fraction = localProgressOverride ?: (fractions[book.key] ?: 0.0)
        val status = BookOrgLogic.effectiveStatus(book.key, s, fraction)
        val tags = s.bookTags[book.key].orEmpty()
        val booklistNames = s.booklists.filterValues { book.key in it }.keys.toList()
        val categoryNames = BookOrgLogic.orderedCategoryNames(shelves, s, includeEmpty = false)
            .map { it.first }
            .filter { book.key in shelves[it].orEmpty() }
        val totalSeconds = sessions.filter { it.bookKey == book.key }.sumOf { it.seconds } +
            manualEntries.filter { it.bookKey == book.key }.sumOf { it.seconds }
        val percentText = "${(fraction.coerceIn(0.0, 1.0) * 100).roundToInt()}%"
        val isPrivateBook = book.isPrivate

        val cleaned = com.koodoreader.reader.shell.BookTitleCleaner.clean(book.name)
        val wordCountText = book.totalChars?.takeIf { it > 0 }?.let { formatCompactCount(it.toLong()) } ?: "-"
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 28.dp),
        ) {
            // Compact Reeden-style hero: cover on the left, title/author/category/format
            // on the right, followed by a 3-column summary strip and primary CTAs
            // all visible on the first screen (no 6-line marketing title pushing
            // the buttons below the fold).
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp),
                verticalAlignment = Alignment.Top,
            ) {
                ReedCover(
                    book = book,
                    modifier = Modifier
                        .width(96.dp)
                        .aspectRatio(5f / 7f),
                    cornerDp = 8,
                    showSpineSheen = true,
                )
                Spacer(Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = cleaned.main.ifBlank { t("Untitled") },
                        fontSize = 18.sp,
                        lineHeight = 25.sp,
                        fontWeight = FontWeight.Bold,
                        color = Reed.primaryText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = book.author?.takeIf { it.isNotBlank() } ?: t("Unknown author"),
                        fontSize = 14.sp,
                        color = Reed.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (categoryNames.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { categoryDialogOpen = true }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ReedIcon(R.drawable.ic_r_folder, Modifier.size(14.dp), Reed.primary)
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = categoryNames.joinToString(" · "),
                                fontSize = 13.sp,
                                color = Reed.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = buildList {
                            book.format?.uppercase()?.takeIf { it.isNotBlank() }?.let { add(it) }
                            book.size?.takeIf { it > 0L }?.let { add(formatBytes(it)) }
                        }.joinToString(" · ") + if (isPrivateBook) " · ${t("Private book")}" else "",
                        fontSize = 12.sp,
                        color = Reed.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // 3-column summary strip: progress / total words / reading time
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DetailHeroStat(label = t("Progress"), value = percentText, modifier = Modifier.weight(1f))
                Box(Modifier.width(1.dp).height(30.dp).background(Reed.cardBorder))
                DetailHeroStat(label = t("Total word count"), value = wordCountText, modifier = Modifier.weight(1f))
                Box(Modifier.width(1.dp).height(30.dp).background(Reed.cardBorder))
                DetailHeroStat(label = t("Total reading time"), value = mineDurationLabel(totalSeconds), modifier = Modifier.weight(1f))
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = { onOpenBook(book.key) },
                    modifier = Modifier
                        .weight(1.2f)
                        .height(46.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Reed.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                ) {
                    ReedIcon(
                        R.drawable.ic_r_book_open,
                        Modifier.size(18.dp),
                        MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (fraction > 0.005) t("Continue reading") else t("Start reading"),
                        fontSize = 14.sp,
                        maxLines = 1,
                    )
                }
                OutlinedButton(
                    onClick = { onOpenBookNotes(book.key) },
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Reed.cardBorder),
                ) {
                    ReedIcon(R.drawable.ic_r_note, Modifier.size(18.dp), Reed.primaryText)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = t("Book notes"),
                        fontSize = 14.sp,
                        color = Reed.primaryText,
                        maxLines = 1,
                    )
                }
            }

            ReedUnderlineTabs(
                labels = listOf(t("Tab overview"), t("Tab info"), t("Book review"), t("Characters")),
                selectedIndex = detailTab,
                onSelect = { detailTab = it },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                fontSize = 15.sp,
            )
            Spacer(Modifier.height(6.dp))
            when (detailTab) {
                0 -> Column {
            ReedSection(
                title = t("Reading Progress"),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = t("Progress"),
                            fontSize = 14.sp,
                            color = Reed.secondaryText,
                            modifier = Modifier.weight(1f),
                        )
                        Text(text = percentText, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Reed.primaryText)
                    }
                    LinearProgressIndicator(
                        progress = { fraction.toFloat().coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = Reed.primary,
                        trackColor = Reed.trackFill,
                    )
                }
                ReedRow(
                    title = t("Total reading time"),
                    icon = R.drawable.ic_r_clock,
                    value = mineDurationLabel(totalSeconds),
                    onClick = null,
                    showChevron = false,
                )
                ReedRow(
                    title = t("Reading status"),
                    icon = R.drawable.ic_r_bookmark,
                    value = t(status.labelKey),
                    onClick = { statusDialogOpen = true },
                )
                val myRating = s.bookRatings[book.key] ?: 0
                ReedRow(
                    title = t("My rating"),
                    icon = R.drawable.ic_r_star,
                    value = if (myRating == 0) t("Unrated") else "★".repeat(myRating),
                    onClick = { ratingDialogOpen = true },
                )
                ReedRow(
                    title = t("Tags"),
                    icon = R.drawable.ic_r_tag,
                    value = if (tags.isEmpty()) t("None") else t("{count} tags").replace("{count}", tags.size.toString()),
                    onClick = { tagDialogOpen = true },
                )
                ReedRow(
                    title = t("Categories"),
                    icon = R.drawable.ic_r_folder,
                    value = if (categoryNames.isEmpty()) t("None") else categoryNames.size.toString(),
                    onClick = { categoryDialogOpen = true },
                )
                ReedRow(
                    title = t("Booklists"),
                    icon = R.drawable.ic_r_bookmark,
                    value = if (booklistNames.isEmpty()) t("None") else booklistNames.size.toString(),
                    onClick = { booklistDialogOpen = true },
                )
            }

                    // Reading rounds & re-read action (Reeden 开始二刷)
                    val currentRound = rereadStore.currentRound(book.key)
                    ReedSection(
                        title = t("Reading rounds label"),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = t("Current round label").replace("{n}", currentRound.toString()),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Reed.primaryText,
                                )
                                val doneCount = rereadStore.completedRoundsCount(book.key)
                                if (doneCount > 0) {
                                    Text(
                                        text = t("Completed rounds: {n}").replace("{n}", doneCount.toString()),
                                        fontSize = 12.sp,
                                        color = Reed.secondaryText,
                                    )
                                }
                            }
                            TextButton(onClick = { rereadConfirmOpen = true }) {
                                Text(t("Start new round"), color = Reed.primary, fontSize = 14.sp)
                            }
                        }
                    }
                    if (status == ShelfBookStatus.FINISHED || fraction >= 0.99) {
                        Button(
                            onClick = { rereadConfirmOpen = true },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).height(48.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Reed.primary),
                        ) {
                            Text("↺  " + t("Start reread"), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
                1 -> Column {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                tags.forEach { tag ->
                    ReedChip(
                        label = tag,
                        selected = false,
                        onClick = {
                            val openTag = onOpenTagBooks
                            if (openTag != null) openTag(tag) else tagDialogOpen = true
                        },
                        icon = R.drawable.ic_r_tag,
                        capsuleBorder = true,
                    )
                }
                ReedChip(
                    label = if (tags.isEmpty()) t("Add tags") else t("Edit tags"),
                    selected = false,
                    onClick = { tagDialogOpen = true },
                    icon = if (tags.isEmpty()) R.drawable.ic_r_plus else R.drawable.ic_r_edit,
                    capsuleBorder = true,
                )
            }

            if (booklistNames.isNotEmpty()) {
                Text(
                    text = t("In booklists: {names}").replace("{names}", booklistNames.joinToString(" · ")),
                    fontSize = 12.sp,
                    color = Reed.primary,
                    textAlign = TextAlign.Start,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { booklistDialogOpen = true }
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                )
            }

            ReedSection(
                title = t("Book Information"),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                ReedRow(
                    title = t("Format"),
                    value = book.format?.uppercase().orEmpty().ifBlank { "-" },
                    onClick = null,
                    showChevron = false,
                )
                ReedRow(
                    title = t("File size"),
                    value = book.size?.takeIf { it > 0L }?.let { formatBytes(it) } ?: t("Unknown"),
                    onClick = null,
                    showChevron = false,
                )
                book.totalChars?.let { tc ->
                    if (tc > 0) {
                        ReedRow(
                            title = t("Total word count"),
                            value = String.format(Locale.US, "%,d", tc),
                            onClick = null,
                            showChevron = false,
                        )
                    }
                }
                book.totalChapters?.let { ch ->
                    if (ch > 0) {
                        ReedRow(
                            title = t("Chapters"),
                            value = ch.toString(),
                            onClick = null,
                            showChevron = false,
                        )
                    }
                }
                if (!book.publisher.isNullOrBlank()) {
                    ReedRow(
                        title = t("Publisher"),
                        value = book.publisher.orEmpty(),
                        onClick = null,
                        showChevron = false,
                    )
                }
                book.createdAt?.let { ts ->
                    if (ts > 0L) {
                        ReedRow(
                            title = t("Date added"),
                            value = formatNoteTime(ts),
                            onClick = null,
                            showChevron = false,
                        )
                    }
                }
            }

            ReedSection(
                title = t("Description"),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                val effectiveDesc = book.description?.takeIf { it.isNotBlank() } ?: cleaned.promo
                val hasDescription = !effectiveDesc.isNullOrBlank()
                Text(
                    text = if (hasDescription) effectiveDesc.orEmpty() else t("No description yet"),
                    fontSize = 15.sp,
                    lineHeight = 23.sp,
                    color = if (hasDescription) Reed.primaryText else Reed.secondaryText,
                    modifier = Modifier.padding(16.dp),
                )
            }

            OutlinedButton(
                onClick = { editOpen = true },
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .fillMaxWidth()
                    .height(46.dp),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, Reed.cardBorder),
            ) {
                ReedIcon(R.drawable.ic_r_edit, Modifier.size(18.dp), Reed.primaryText)
                Spacer(Modifier.width(8.dp))
                Text(t("Edit information"), color = Reed.primaryText)
            }
                }
                2 -> Column {
                    val myStars = s.bookRatings[book.key] ?: 0
                    ReedSection(
                        title = t("Book review"),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = if (myStars > 0) "★".repeat(myStars) + "☆".repeat(5 - myStars) else t("Unrated"),
                                fontSize = 18.sp,
                                color = Reed.primary,
                                fontWeight = FontWeight.Medium,
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = reviewTextLoaded.ifBlank { t("No review yet hint") },
                                fontSize = 14.sp,
                                lineHeight = 21.sp,
                                color = if (reviewTextLoaded.isBlank()) Reed.secondaryText else Reed.primaryText,
                            )
                            Spacer(Modifier.height(14.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = { reviewDialogOpen = true },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(containerColor = Reed.primary),
                                ) {
                                    Text(if (reviewTextLoaded.isBlank()) t("Write book review") else t("Edit review"), fontSize = 13.sp)
                                }
                                OutlinedButton(
                                    onClick = { ratingDialogOpen = true },
                                    modifier = Modifier.weight(1f),
                                    border = BorderStroke(1.dp, Reed.cardBorder),
                                ) {
                                    Text(t("My rating"), fontSize = 13.sp, color = Reed.primaryText)
                                }
                            }
                        }
                    }
                }
                else -> {
                    BookCharacterPanel(
                        bookKey = book.key,
                        characters = charList,
                        onUpsert = { c ->
                            charStore.upsert(book.key, c)
                            charList = charStore.list(book.key)
                        },
                        onDelete = { id ->
                            charStore.remove(book.key, id)
                            charList = charStore.list(book.key)
                        },
                        onFindInBook = { name ->
                            com.koodoreader.reader.shell.PendingReaderSearch.offer(name, book.key)
                            onOpenBook(book.key)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }

    val msgSaveFailed = t("Save failed")
    val msgRereadStarted = t("Reread started toast")
    val msgResetDone = t("Reading data reset toast")
    if (manualStatsOpen && book != null && !bookLocked) {
        com.koodoreader.reader.shell.stats.ManualStatsSheet(
            initialBookKey = book.key,
            onDismiss = { manualStatsOpen = false },
        )
    }

    if (reviewDialogOpen && book != null && !bookLocked) {
        com.koodoreader.reader.shell.mine.BookReviewEditorDialog(
            bookKey = book.key,
            bookName = com.koodoreader.reader.shell.BookTitleCleaner.shortTitle(book.name).ifBlank { book.name.orEmpty() },
            initialStars = s.bookRatings[book.key] ?: 0,
            initialText = reviewTextLoaded,
            onDismiss = { reviewDialogOpen = false },
            onSave = { stars, text ->
                detailScope.launch {
                    val ok = com.koodoreader.reader.shell.notes.saveBookReview(context, book.key, stars, text, orgStore)
                    if (ok) {
                        reviewRefreshTick++
                        reviewDialogOpen = false
                    } else {
                        showMineToast(context, msgSaveFailed)
                    }
                }
            },
        )
    }

    if (rereadConfirmOpen && book != null && !bookLocked) {
        val b = book!!
        AlertDialog(
            onDismissRequest = { rereadConfirmOpen = false },
            title = { Text(t("Reread confirm title")) },
            text = { Text(t("Reread confirm message")) },
            confirmButton = {
                TextButton(onClick = {
                    rereadConfirmOpen = false
                    detailScope.launch(Dispatchers.IO) {
                        rereadStore.startNewRound(b.key)
                        orgStore.setReadingStatus(b.key, ShelfBookStatus.READING)
                        kotlinx.coroutines.withContext(Dispatchers.Main) {
                            localProgressOverride = 0.0
                            rereadTick++
                            showMineToast(context, msgRereadStarted)
                        }
                    }
                }) { Text(t("Start reread"), color = Reed.primary) }
            },
            dismissButton = {
                TextButton(onClick = { rereadConfirmOpen = false }) { Text(t("Cancel")) }
            },
        )
    }

    if (resetDataConfirmOpen && book != null && !bookLocked) {
        val b = book!!
        AlertDialog(
            onDismissRequest = { resetDataConfirmOpen = false },
            title = { Text(t("Reset data confirm title")) },
            text = { Text(t("Reset data confirm message")) },
            confirmButton = {
                TextButton(onClick = {
                    resetDataConfirmOpen = false
                    detailScope.launch(Dispatchers.IO) {
                        com.koodoreader.reader.shell.ReaderProgressPrefs(context).resetPositionOnly(b.key)
                        orgStore.setReadingStatus(b.key, ShelfBookStatus.UNREAD)
                        runCatching {
                            com.koodoreader.feature.stats.platform.StatsDatabase.get(context).readingSessionDao().deleteForBook(b.key)
                        }
                        kotlinx.coroutines.withContext(Dispatchers.Main) {
                            localProgressOverride = 0.0
                            rereadTick++
                            showMineToast(context, msgResetDone)
                        }
                    }
                }) { Text(t("Reset reading data"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { resetDataConfirmOpen = false }) { Text(t("Cancel")) }
            },
        )
    }

    if (statusDialogOpen && book != null && !bookLocked) {
        val overrideStatus = ShelfBookStatus.fromKey(s.statusOverrides[book.key])
        MineStatusDialog(
            current = overrideStatus,
            allowAuto = true,
            onDismiss = { statusDialogOpen = false },
            onSelect = { chosen -> orgStore.setReadingStatus(book.key, chosen) },
        )
    }

    if (ratingDialogOpen && book != null && !bookLocked) {
        val currentStars = s.bookRatings[book.key] ?: 0
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { ratingDialogOpen = false },
            title = { Text(t("My rating")) },
            text = {
                Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                    for (stars in 5 downTo 1) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    orgStore.setBookRating(book.key, stars)
                                    ratingDialogOpen = false
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("★".repeat(stars), color = Reed.primary, fontSize = 20.sp)
                            Spacer(Modifier.weight(1f))
                            if (currentStars == stars) {
                                Text("✓", color = Reed.primary, fontSize = 18.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    orgStore.setBookRating(book.key, 0)
                    ratingDialogOpen = false
                }) { Text(t("Unrated")) }
            },
            dismissButton = {
                TextButton(onClick = { ratingDialogOpen = false }) { Text(t("Cancel")) }
            },
        )
    }

    if (tagDialogOpen && book != null && !bookLocked) {
        BookDetailTagsDialog(bookKey = book.key, onDismiss = { tagDialogOpen = false })
    }

    if (categoryDialogOpen && book != null && !bookLocked) {
        MineBookCategoriesDialog(book = book, onDismiss = { categoryDialogOpen = false })
    }

    if (booklistDialogOpen && book != null && !bookLocked) {
        MineBookBooklistsDialog(book = book, onDismiss = { booklistDialogOpen = false })
    }

    if (editOpen && book != null && !bookLocked) {
        BookEditInfoSheet(book = book, onDismiss = { editOpen = false })
    }

    if (trashConfirmOpen && book != null && !bookLocked) {
        MineConfirmDialog(
            title = moveToTrashTitle,
            message = moveToTrashMessage,
            confirmLabel = trashConfirmLabel,
            danger = true,
            onDismiss = { trashConfirmOpen = false },
            onConfirm = {
                val prefs = LibraryPrefs(context)
                prefs.setTrashed(prefs.trashed() + book.key)
                prefs.setFavorites(prefs.favorites() - book.key)
                libraryViewModel.moveToTrash(book.key)
                showMineToast(context, movedToTrashMsg)
                onBack()
            },
        )
    }
}

private fun requestDetailPrivateUnlock(context: Context, gate: PrivateBooksGate) {
    val activity = context.findDetailFragmentActivity()
    when {
        gate.mayShowPrivate() -> Unit
        activity == null -> showMineToast(context, "Unlock is unavailable on this screen")
        gate.canAuthenticate(activity) -> gate.showUnlockPrompt(activity) { }
        else -> gate.grantSessionUnlock()
    }
}

private tailrec fun Context.findDetailFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> {
        val base = baseContext
        if (base === this) null else base.findDetailFragmentActivity()
    }
    else -> null
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BookDetailTagsDialog(bookKey: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val orgStore = remember(context) { BookOrgStore.get(context) }
    val s by orgStore.snapshot.collectAsStateWithLifecycle()
    var draft by remember { mutableStateOf(s.bookTags[bookKey].orEmpty()) }
    var input by remember { mutableStateOf("") }
    val reservedTagMsg = t("Tag name is reserved")

    fun cleanTagParts(raw: String): List<String> {
        val parts = raw.split(',', '，', '、')
            .map { it.trim().removePrefix("#") }
            .filter { it.isNotEmpty() }
        if (parts.any { BookOrgStore.isReservedTagName(it) }) {
            showMineToast(context, reservedTagMsg)
        }
        return parts.filterNot { BookOrgStore.isReservedTagName(it) }
    }

    fun addInputTags() {
        val parts = cleanTagParts(input)
        draft = BookOrgLogic.normalizedTags(draft + parts)
        input = ""
    }

    val suggestions = BookOrgLogic.sortedUserTags(s).map { it.first }.filter { it !in draft }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Edit tags"), fontWeight = FontWeight.Medium) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        singleLine = true,
                        placeholder = { Text(t("Tag name"), fontSize = 14.sp) },
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = { addInputTags() },
                        enabled = input.trim().isNotEmpty(),
                    ) { Text(t("Add")) }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(top = 8.dp),
                ) {
                    Text(t("Current tags"), fontSize = 12.sp, color = Reed.secondaryText)
                    FlowRow(
                        modifier = Modifier.padding(top = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (draft.isEmpty()) {
                            Text(t("None"), fontSize = 13.sp, color = Reed.secondaryText)
                        } else {
                            draft.forEach { tag ->
                                ReedChip(
                                    label = tag,
                                    selected = true,
                                    onClick = { draft = draft - tag },
                                    capsuleBorder = false,
                                )
                            }
                        }
                    }
                    if (suggestions.isNotEmpty()) {
                        Text(
                            text = t("All tags"),
                            fontSize = 12.sp,
                            color = Reed.secondaryText,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                        FlowRow(
                            modifier = Modifier.padding(top = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            suggestions.take(40).forEach { tag ->
                                ReedChip(
                                    label = tag,
                                    selected = false,
                                    onClick = { draft = BookOrgLogic.normalizedTags(draft + tag) },
                                    capsuleBorder = true,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val extra = cleanTagParts(input)
                    orgStore.setBookTags(bookKey, BookOrgLogic.normalizedTags(draft + extra))
                    onDismiss()
                },
            ) { Text(t("Save"), color = Reed.primary) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(t("Cancel")) }
        },
    )
}

@Composable
private fun BookEditInfoSheet(book: BookEntity, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = remember(context) { KoodoDatabaseProvider.get(context) }

    var name by remember { mutableStateOf(book.name.orEmpty()) }
    var author by remember { mutableStateOf(book.author.orEmpty()) }
    var publisher by remember { mutableStateOf(book.publisher.orEmpty()) }
    var description by remember { mutableStateOf(book.description.orEmpty()) }
    var saving by remember { mutableStateOf(false) }

    val savedMsg = t("Book information saved")
    val saveFailedMsg = t("Save failed")

    ReedSheet(onDismiss = onDismiss) {
        ReedSheetHeader(title = t("Edit information"), subtitle = book.name.orEmpty())
        ReedSheetScrollContent {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = { Text(t("Book title")) },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = author,
                onValueChange = { author = it },
                singleLine = true,
                label = { Text(t("Author")) },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = publisher,
                onValueChange = { publisher = it },
                singleLine = true,
                label = { Text(t("Publisher")) },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                minLines = 3,
                maxLines = 7,
                label = { Text(t("Description")) },
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = {
                    if (saving) return@Button
                    saving = true
                    val updated = book.copy(
                        name = name.trim().ifEmpty { book.name.orEmpty() },
                        author = author.trim().takeIf { it.isNotEmpty() },
                        publisher = publisher.trim().takeIf { it.isNotEmpty() },
                        description = description.trim().takeIf { it.isNotEmpty() },
                    )
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching { db.bookDao().upsert(updated) }
                        }
                        saving = false
                        if (result.isSuccess) {
                            showMineToast(context, savedMsg)
                            onDismiss()
                        } else {
                            showMineToast(context, saveFailedMsg)
                        }
                    }
                },
                enabled = !saving,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Reed.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            ) {
                Text(if (saving) t("Saving...") else t("Save"), fontSize = 16.sp)
            }
        }
    }
}
