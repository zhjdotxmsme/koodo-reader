package com.koodoreader.reader.shell

import androidx.activity.compose.BackHandler
import java.io.File
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.koodoreader.core.importer.BookRules
import com.koodoreader.core.importer.ImportStrategy
import com.koodoreader.core.importer.SkipReason
import com.koodoreader.core.importer.SkippedBook
import com.koodoreader.core.importer.TitleMatcher
import com.koodoreader.reader.shell.LocalI18n
import com.koodoreader.core.designsystem.MotionTokens
import com.koodoreader.core.designsystem.SpaceTokens
import com.koodoreader.core.ui.component.ErrorState
import com.koodoreader.core.ui.component.koodoPressScale
import com.koodoreader.core.ui.component.staggeredEntrance
import com.koodoreader.core.ui.theme.KoodoMotion
import com.koodoreader.reader.R
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Bookshelf (P1): Room-backed grid/list of `books` rows, SAF import entry,
 * sort/view/favorites/trash (desktop manager parity, [LibraryLogic]) and
 * long-press drag reorder in grid mode.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
fun LibraryScreen(
    onOpenBook: (String) -> Unit,
    viewModel: LibraryViewModel = viewModel(),
    metadataViewModel: BookMetadataViewModel = viewModel(),
) {
    val books by viewModel.libraryBooks.collectAsStateWithLifecycle()
    val groups by viewModel.libraryGroups.collectAsStateWithLifecycle()
    val lastImportFolder by viewModel.lastImportFolder.collectAsStateWithLifecycle()
    val shelf by viewModel.shelf.collectAsStateWithLifecycle()
    // P1-7：私密书显示开关（导入菜单里切换）。
    val showPrivate by viewModel.showPrivate.collectAsStateWithLifecycle()
    val unlockRequest by viewModel.unlockRequest.collectAsStateWithLifecycle()
    val selection by viewModel.selection.collectAsStateWithLifecycle()
    val libraryLoading by viewModel.libraryLoading.collectAsStateWithLifecycle()
    val importState by viewModel.importState.collectAsStateWithLifecycle()
    val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()
    val metadataState by metadataViewModel.state.collectAsStateWithLifecycle()
    val metadataSearchState by metadataViewModel.searchState.collectAsStateWithLifecycle()
    val metadataDetailState by metadataViewModel.detailState.collectAsStateWithLifecycle()
    val importStrategy by viewModel.importStrategy.collectAsStateWithLifecycle()
    val importIgnoreRules by viewModel.importIgnoreRules.collectAsStateWithLifecycle()
    val aiOrganizeState by viewModel.aiOrganize.collectAsStateWithLifecycle()
    val wifiViewModel: WifiTransferViewModel = viewModel()
    val syncViewModel: BackupViewModel = viewModel()
    val syncAuto = syncViewModel.syncAuto
    val syncRunning by syncAuto.running.collectAsStateWithLifecycle()
    val i18n = LocalI18n.current
    val treeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri -> uri?.let(viewModel::importFolder) }
    val filesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris -> if (uris.isNotEmpty()) viewModel.importFiles(uris) }
    // Bumped after every finished import so card covers re-resolve
    // (cover files are written by the import, not the row).
    val coverVersion = (importState as? ImportState.Finished)?.hashCode() ?: 0
    var menuOpen by remember { mutableStateOf(false) }
    var importMenuOpen by remember { mutableStateOf(false) }
    var showWifiTransfer by remember { mutableStateOf(false) }
    var groupByOpen by remember { mutableStateOf(false) }
    var searchHelpOpen by remember { mutableStateOf(false) }
    var newShelfOpen by remember { mutableStateOf(false) }
    var newShelfTitle by remember { mutableStateOf("") }
    // Rename and delete need their own state: rename reuses the new-shelf text
    // dialog but must keep the original title, and delete asks first — a shelf
    // vanished on a single tap before.
    var renameShelfOpen by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<String?>(null) }
    var deleteShelfConfirm by remember { mutableStateOf<String?>(null) }
    var shelfPickKeys by remember { mutableStateOf<List<String>>(emptyList()) }
    var batchMenuOpen by remember { mutableStateOf(false) }
    var aiOrganizeOpen by remember { mutableStateOf(false) }
    // D-EDIT-03：正在编辑章节的书 key（仅 EPUB 显示入口）。
    var editorBookKey by remember { mutableStateOf<String?>(null) }
    var metadataBookKey by remember { mutableStateOf<String?>(null) }
    var moveDialogOpen by remember { mutableStateOf(false) }
    var moveFolderName by remember { mutableStateOf("") }
    var importSettingsOpen by remember { mutableStateOf(false) }
    var viewModeSheetOpen by remember { mutableStateOf(false) }
    // 顶部筛选行只显示一种：书架分组或阅读状态，可切换；下滑时整行自动隐藏，
    // 把高度让给书籍区域。
    var filterRow by remember { mutableStateOf(FilterRow.SHELF) }
    val context = androidx.compose.ui.platform.LocalContext.current
    // P1-7：私密书解锁——解锁请求到达时弹 BiometricPrompt（会话级解锁）。
    val activity = context as? androidx.fragment.app.FragmentActivity
    androidx.compose.runtime.LaunchedEffect(unlockRequest) {
        if (unlockRequest && activity != null) {
            val gate = PrivateBooksGate.shared(
                com.koodoreader.reader.shell.LibraryPrefs(activity.applicationContext),
            )
            if (gate.canAuthenticate(activity)) {
                gate.showUnlockPrompt(activity) { viewModel.onUnlockResult(it) }
            } else {
                // 设备无生物识别/凭据：按规格退化为直接放行（无锁可验证，
                // 与"设备没有锁屏则无从保护"一致），不无限弹错误。
                viewModel.onUnlockResult(true)
            }
        }
    }

    val gridState = rememberLazyGridState()
    val listState = rememberLazyListState()
    var firstEntranceKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(gridState) {
        if (firstEntranceKeys.isEmpty()) {
            firstEntranceKeys = snapshotFlow {
                gridState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String }.toSet()
            }.first { it.isNotEmpty() }
        }
    }
    // The reading progress is written by the reader screens, so the shelf has
    // to pull it again whenever it comes back to the foreground — otherwise a
    // "reading progress" sort would still show the values from the last
    // visit to the library.
    LaunchedEffect(Unit) {
        viewModel.refreshProgress()
    }
    var draggingKey by remember { mutableStateOf<String?>(null) }

    val loadError by viewModel.loadError.collectAsStateWithLifecycle()
    // Reading progress per book, for the cover badge. Read once per library
    // load: the fractions change as the user reads, and the library is not
    // on screen then, so there is no need to observe them live here.
    val progressFractions = remember(books) {
        val prefs = ReaderProgressPrefs(context)
        books.associate { book -> book.key to prefs.fractionOf(book.key).toFloat() }
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showFailureDialog by remember { mutableStateOf(false) }
    var sortSheetOpen by remember { mutableStateOf(false) }
    val movedToTrashText = t("Moved to trash")
    val undoText = t("Undo")

    // P1-5：删除操作无论自动同步是否开启，都立即同步到云端（PushSnapshot）。
    LaunchedEffect(Unit) {
        viewModel.bookDeletions.collect { syncAuto.onBooksDeleted() }
    }

    BackHandler(enabled = selection.active) { viewModel.clearSelection() }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            // The selection bar enters and leaves symmetrically: 200ms of
            // fade + a half-height slide. An asymmetric exit (fade only)
            // makes the bar feel like it is being torn off rather than
            // dismissed.
            AnimatedVisibility(
                visible = selection.active,
                enter = fadeIn(tween(MotionTokens.NORMAL, easing = KoodoMotion.Emphasized)) +
                    slideInVertically(tween(MotionTokens.NORMAL, easing = KoodoMotion.Decelerate)) { -it / 2 },
                exit = fadeOut(tween(MotionTokens.NORMAL, easing = KoodoMotion.Accelerate)) +
                    slideOutVertically(tween(MotionTokens.NORMAL, easing = KoodoMotion.Accelerate)) { -it / 2 },
            ) {
                // 外层 ShellScaffold 已做状态栏避让；置零 TopAppBar 自带 windowInsets，
                // 否则 56dp 总高还要再扣一遍状态栏内边距，标题行被压扁。
                TopAppBar(
                    modifier = Modifier.height(SpaceTokens.TOP_BAR_HEIGHT.dp),
                    windowInsets = WindowInsets(0, 0, 0, 0),
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onBackground,
                    ),
                    navigationIcon = {
                        IconButton(onClick = viewModel::clearSelection, modifier = Modifier.koodoPressScale()) {
                            Icon(
                                painterResource(R.drawable.ic_close),
                                contentDescription = t("Cancel"),
                            )
                        }
                    },
                    title = {
                        Text(
                            "${selection.selected.size}",
                            style = MaterialTheme.typography.titleLarge,
                        )
                    },
                    actions = {
                        TextButton(onClick = viewModel::selectAllVisible, modifier = Modifier.koodoPressScale()) { Text(t("Select all")) }
                        Box {
                            IconButton(
                                onClick = { batchMenuOpen = true },
                                modifier = Modifier.koodoPressScale(),
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_more),
                                    contentDescription = t("More"),
                                )
                            }
                            DropdownMenu(
                                expanded = batchMenuOpen,
                                onDismissRequest = { batchMenuOpen = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text(t("Add to shelf")) },
                                    onClick = {
                                        batchMenuOpen = false
                                        shelfPickKeys = selection.selected.toList()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(t("Favorite")) },
                                    onClick = {
                                        batchMenuOpen = false
                                        viewModel.toggleFavoriteSelected()
                                    },
                                )
                            }
                        }
                        TextButton(onClick = { moveDialogOpen = true }, modifier = Modifier.koodoPressScale()) { Text(t("Move")) }
                        TextButton(onClick = {
                            viewModel.deleteSelected()
                            scope.launch {
                                val result = snackbarHostState.showSnackbar(
                                    message = movedToTrashText,
                                    actionLabel = undoText,
                                    duration = SnackbarDuration.Long,
                                )
                                if (result == SnackbarResult.ActionPerformed) {
                                    viewModel.undoDelete()
                                } else {
                                    viewModel.commitDelete()
                                }
                            }
                        }, modifier = Modifier.koodoPressScale()) { Text(t("Delete")) }
                    },
                )
            }
            AnimatedVisibility(
                visible = !selection.active,
                enter = fadeIn(tween(MotionTokens.NORMAL, easing = KoodoMotion.Emphasized)) +
                    slideInVertically(tween(MotionTokens.NORMAL)) { -it / 2 },
                exit = fadeOut(tween(MotionTokens.FAST)),
            ) {
            // 同上方选择栏：外层已避让状态栏，这里置零 TopAppBar 自带 windowInsets。
            TopAppBar(
                modifier = Modifier.height(SpaceTokens.TOP_BAR_HEIGHT.dp),
                windowInsets = WindowInsets(0, 0, 0, 0),
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground,
                ),
                title = {
                    Text(
                        t("Library"),
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                actions = {
                    when (val state = importState) {
                        is ImportState.Running -> Text(
                            text = t("Import") + " ${state.done}/${state.total}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(end = 12.dp),
                        )
                        is ImportState.Finished -> Text(
                            text = buildString {
                                if (state.error != null) {
                                    append(t("Import failed")).append(": ").append(state.error)
                                } else {
                                    append(t("Import")).append(" ${state.imported}")
                                    if (state.duplicates > 0) append(" · ").append(t("Duplicate")).append(' ').append(state.duplicates)
                                    if (state.failed > 0) append(" · ").append(t("Import failed")).append(' ').append(state.failed)
                                }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(end = 12.dp),
                        )
                        ImportState.Idle -> Unit
                    }
                    // ONE import affordance with both sources inside, instead of
                    // two icon buttons whose glyphs said something else (the file
                    // picker wore a hamburger, backup wore a list icon).
                    Box {
                        IconButton(onClick = { importMenuOpen = true }, modifier = Modifier.koodoPressScale()) {
                            Icon(painterResource(R.drawable.ic_import), contentDescription = t("Import"))
                        }
                        DropdownMenu(
                            expanded = importMenuOpen,
                            onDismissRequest = { importMenuOpen = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text(t("Import")) },
                                onClick = {
                                    filesLauncher.launch(BookRules.libraryImportMimeTypes())
                                    importMenuOpen = false
                                },
                                modifier = Modifier.koodoPressScale(),
                            )
                            DropdownMenuItem(
                                text = { Text(t("Import books from folder")) },
                                onClick = {
                                    treeLauncher.launch(null)
                                    importMenuOpen = false
                                },
                                modifier = Modifier.koodoPressScale(),
                            )
                            // Wi-Fi transfer: the phone serves an upload page
                            // and the book lands in the library through the
                            // same pipeline as every other entry.
                            DropdownMenuItem(
                                text = { Text(t("Send books over Wi-Fi")) },
                                onClick = {
                                    showWifiTransfer = true
                                    importMenuOpen = false
                                },
                                modifier = Modifier.koodoPressScale(),
                            )
                            // Only when a folder was imported before: rescanning
                            // it is one tap instead of navigating the picker
                            // from the root every time.
                            if (lastImportFolder != null) {
                                DropdownMenuItem(
                                    text = { Text(t("Scan last import folder")) },
                                    onClick = {
                                        viewModel.rescanLastImportFolder()
                                        importMenuOpen = false
                                    },
                                    modifier = Modifier.koodoPressScale(),
                                )
                            }
                            // P1-7：私密书显示开关（默认隐藏；开启需生物识别）。
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (showPrivate) t("Hide private books")
                                        else t("Show private books"),
                                    )
                                },
                                onClick = {
                                    viewModel.toggleShowPrivate()
                                    importMenuOpen = false
                                },
                                modifier = Modifier.koodoPressScale(),
                            )
                        }
                    }
                    // The library's OWN view options (grid/list, sort, favourites)
                    // are what is left of the old seven-group menu. Everything
                    // global moved out: Trash / Backup / Dictionary → Settings,
                    // Stats → its own tab, Language → Settings › Language.
                    Box {
                        IconButton(onClick = { menuOpen = true }, modifier = Modifier.koodoPressScale()) {
                            Icon(painterResource(R.drawable.ic_more), contentDescription = t("View"))
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            // P1-5：手动同步入口（上传快照 + 拉取合并）。
                            DropdownMenuItem(
                                text = { Text(t("Sync now")) },
                                onClick = {
                                    menuOpen = false
                                    syncAuto.pullNow()
                                    syncAuto.pushNow()
                                },
                                enabled = !syncRunning,
                                modifier = Modifier.koodoPressScale(),
                            )
                            DropdownMenuItem(
                                text = { Text(t("View mode")) },
                                onClick = { menuOpen = false; viewModeSheetOpen = true },
                                modifier = Modifier.koodoPressScale(),
                            )
                            DropdownMenuItem(
                                text = { Text(t("Sort by")) },
                                onClick = { menuOpen = false; sortSheetOpen = true },
                                modifier = Modifier.koodoPressScale(),
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        t("Group by") + ": " +
                                            t(shelf.groupBy.labelKey),
                                    )
                                },
                                onClick = { menuOpen = false; groupByOpen = true },
                                modifier = Modifier.koodoPressScale(),
                            )
                            // Only meaningful in grid mode; hiding it in list
                            // mode stops a tap that would change nothing.
                            if (shelf.viewGrid) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (shelf.coverOnly) t("Show book details")
                                            else t("Covers only")
                                        )
                                    },
                                    onClick = {
                                        viewModel.setCoverOnly(!shelf.coverOnly)
                                        menuOpen = false
                                    },
                                    modifier = Modifier.koodoPressScale(),
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(if (shelf.favoritesOnly) t("Show all books") else t("Show favorites")) },
                                onClick = { viewModel.setFavoritesOnly(!shelf.favoritesOnly); menuOpen = false },
                                modifier = Modifier.koodoPressScale(),
                            )
                            DropdownMenuItem(
                                text = { Text(t("New shelf")) },
                                onClick = { menuOpen = false; newShelfOpen = true },
                                modifier = Modifier.koodoPressScale(),
                            )
                            DropdownMenuItem(
                                text = { Text(t("Import settings")) },
                                onClick = { menuOpen = false; importSettingsOpen = true },
                                modifier = Modifier.koodoPressScale(),
                            )
                            DropdownMenuItem(
                                text = { Text(t("AI organize")) },
                                onClick = {
                                    menuOpen = false
                                    aiOrganizeOpen = true
                                    viewModel.organizeWithAi()
                                },
                                modifier = Modifier.koodoPressScale(),
                            )
                            if (shelf.activeShelf != null) {
                                DropdownMenuItem(
                                    text = { Text(t("Rename")) },
                                    onClick = {
                                        renameTarget = shelf.activeShelf
                                        newShelfTitle = shelf.activeShelf.orEmpty()
                                        menuOpen = false
                                        renameShelfOpen = true
                                    },
                                    modifier = Modifier.koodoPressScale(),
                                )
                                DropdownMenuItem(
                                    text = { Text(t("Delete")) },
                                    onClick = {
                                        menuOpen = false
                                        deleteShelfConfirm = shelf.activeShelf
                                    },
                                    modifier = Modifier.koodoPressScale(),
                                )
                            }
                        }
                    }
                },
            )
            }
        },
    ) { padding ->
        Column(modifier = Modifier.padding(padding)) {
            val keyboard = LocalSoftwareKeyboardController.current
            TextField(
                value = shelf.searchQuery,
                onValueChange = viewModel::setSearchQuery,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = SpaceTokens.SCREEN_HORIZONTAL.dp,
                        vertical = SpaceTokens.sm.dp,
                    ),
                singleLine = true,
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // The fielded syntax (author:, title:=, ~regex,
                        // and/or/not) is invisible unless the reader already
                        // knows it — a help affordance is the difference
                        // between "hidden feature" and "discoverable feature".
                        IconButton(onClick = { searchHelpOpen = true }) {
                            Icon(
                                imageVector = Icons.Outlined.Info,
                                contentDescription = t("Search syntax"),
                            )
                        }
                        if (shelf.searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    viewModel.setSearchQuery("")
                                    keyboard?.hide()
                                },
                                modifier = Modifier.koodoPressScale(),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = t("Clear"),
                                )
                            }
                        }
                    }
                },
                placeholder = { Text(t("Search or author:name")) },
                leadingIcon = {
                    Icon(
                        painterResource(R.drawable.ic_search),
                        contentDescription = t("Search"),
                    )
                },
                shape = ShellChrome.searchCorner,
                colors = ShellChrome.searchFieldColors(),
            )
            // 书架数据视图：总数 / 收藏 / 在读（0 < 进度 < 1），随当前筛选与排序变化。
            val favoriteCount = books.count { it.key in shelf.favorites }
            val readingCount = books.count { book ->
                val fraction = progressFractions[book.key] ?: 0f
                fraction > 0.01f && fraction < 0.99f
            }
            Text(
                text = "${books.size} ${t("Books")} · ${t("Favorites")} $favoriteCount · ${t("Reading")} $readingCount",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(
                    horizontal = SpaceTokens.SCREEN_HORIZONTAL.dp,
                    vertical = SpaceTokens.xs.dp,
                ),
            )
            // 筛选行：书架分组与阅读状态合并为一行，可切换；下滑浏览时自动
            // 收起（回到顶部或上滑时展开），把高度让给书籍区域。
            val collapsedGrid = rememberCollapsedOnScrollDown(gridState)
            val collapsedList = rememberCollapsedOnScrollDown(listState)
            val usingListView = shelf.viewMode != "minimal" && !shelf.viewGrid
            val filtersCollapsed = if (usingListView) collapsedList else collapsedGrid
            AnimatedVisibility(
                visible = !filtersCollapsed,
                enter = fadeIn(tween(MotionTokens.FAST)),
                exit = fadeOut(tween(MotionTokens.FAST)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(
                            horizontal = SpaceTokens.SCREEN_HORIZONTAL.dp,
                            vertical = SpaceTokens.xs.dp,
                        ),
                    horizontalArrangement = Arrangement.spacedBy(SpaceTokens.sm.dp),
                ) {
                    when (filterRow) {
                        FilterRow.SHELF -> {
                            FilterChip(
                                selected = shelf.activeShelf == null,
                                onClick = { viewModel.setActiveShelf(null) },
                                modifier = Modifier.koodoPressScale(),
                                label = { Text(t("All books")) },
                                colors = ShellChrome.shelfChipColors(),
                                border = ShellChrome.shelfChipBorder(shelf.activeShelf == null),
                                shape = CircleShape,
                            )
                            shelf.shelves.keys.forEach { title ->
                                FilterChip(
                                    selected = shelf.activeShelf == title,
                                    onClick = { viewModel.setActiveShelf(title) },
                                    modifier = Modifier.koodoPressScale(),
                                    label = { Text(title) },
                                    colors = ShellChrome.shelfChipColors(),
                                    border = ShellChrome.shelfChipBorder(shelf.activeShelf == title),
                                    shape = CircleShape,
                                )
                            }
                            FilterRowToggle(
                                label = t("Reading status"),
                                highlight = shelf.statusFilter != ReadingStatusFilter.ALL,
                                onClick = { filterRow = FilterRow.STATUS },
                            )
                        }

                        FilterRow.STATUS -> {
                            ReadingStatusFilter.entries.forEach { filter ->
                                val selected = shelf.statusFilter == filter
                                FilterChip(
                                    selected = selected,
                                    onClick = { viewModel.setStatusFilter(filter) },
                                    modifier = Modifier.koodoPressScale(),
                                    label = { Text(t(filter.labelKey)) },
                                    colors = ShellChrome.shelfChipColors(),
                                    border = ShellChrome.shelfChipBorder(selected),
                                    shape = CircleShape,
                                )
                            }
                            FilterRowToggle(
                                label = t("Shelves"),
                                highlight = shelf.activeShelf != null,
                                onClick = { filterRow = FilterRow.SHELF },
                            )
                        }
                    }
                }
            }
            val running = importState as? ImportState.Running
            if (running != null) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (running.total > 0) {
                        LinearProgressIndicator(
                            progress = running.done.toFloat() / running.total,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = SpaceTokens.SCREEN_HORIZONTAL.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // The counter alone does not say WHAT is slow; naming
                        // the file turns a stuck number into an explanation.
                        // Before enumeration finishes (total == 0) there is no
                        // name yet, so show the counter instead.
                        Text(
                            text = running.currentName?.takeIf { it.isNotBlank() }
                                ?: "${t("Import")} ${running.done}/${running.total}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(vertical = 2.dp),
                        )
                        // A 1000-file folder otherwise cannot be stopped.
                        TextButton(
                            onClick = { viewModel.cancelImport() },
                            modifier = Modifier.koodoPressScale(),
                        ) {
                            Text(t("Cancel"))
                        }
                    }
                }
            }
            val finished = importState as? ImportState.Finished
            val importFailedText = t("Import failed")
            val importText = t("Import")
            val duplicateText = t("Duplicate")
            val overwrittenText = t("Overwritten")
            val viewDetailsText = t("View details")
            LaunchedEffect(statusMessage) {
                val message = statusMessage ?: return@LaunchedEffect
                snackbarHostState.showSnackbar(
                    message = i18n.localization.t(message),
                    duration = SnackbarDuration.Long,
                )
                viewModel.consumeStatusMessage()
            }
            LaunchedEffect(finished) {
                val state = finished ?: return@LaunchedEffect
                val message = buildString {
                    if (state.error != null) {
                        append(importFailedText).append(": ").append(state.error)
                    } else {
                        append(importText).append(' ').append(state.imported)
                        if (state.overwritten > 0) append(" · ").append(overwrittenText).append(' ').append(state.overwritten)
                        if (state.duplicates > 0) append(" · ").append(duplicateText).append(' ').append(state.duplicates)
                        if (state.failed > 0) append(" · ").append(importFailedText).append(' ').append(state.failed)
                    }
                }
                val needsDetail = state.error != null || state.failed > 0 ||
                    state.skipped.isNotEmpty() || state.overwritten > 0
                val result = snackbarHostState.showSnackbar(
                    message = message,
                    actionLabel = if (needsDetail) viewDetailsText else null,
                    duration = SnackbarDuration.Long,
                )
                if (needsDetail && result == SnackbarResult.ActionPerformed) {
                    showFailureDialog = true
                }
            }
            if (libraryLoading) {
                LibraryLoadingSkeleton()
            } else if (loadError != null) {
                ErrorState(
                    message = t("Can't load library"),
                    onRetry = viewModel::retryLoad,
                    retryText = t("Retry"),
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (books.isEmpty()) {
                when {
                    shelf.searchQuery.isNotEmpty() ->
                        EmptyLibraryHint(message = t("No matching books"))
                    shelf.favoritesOnly ->
                        EmptyLibraryHint(message = t("No favorite books"))
                    shelf.activeShelf != null ->
                        EmptyLibraryHint(message = t("This shelf is empty"))
                    else -> EmptyLibraryHint(
                        message = t("Library is empty"),
                        showImport = true,
                        onImportClick = { filesLauncher.launch(arrayOf("*/*")) },
                    )
                }
            } else if (shelf.viewMode == "spine") {
                // 书脊视图（D-SHELF-03）：每本书一根竖直书脊，厚度按字数映射
                //（像真实书架），点击开书。厚度映射书脊的字符数（DB 已有的
                // totalChars，稳定的每书测量值）。
                val spineWidths = remember(groups) {
                    groups.flatMap { g -> g.books }.associate { book ->
                        val chars = book.totalChars ?: 0
                        book.key to (36 + ((chars % 400_000) / 400_000f * 40f))
                            .toInt().coerceIn(36, 76)
                    }
                }
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(6),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = SpaceTokens.SCREEN_HORIZONTAL.dp,
                        end = SpaceTokens.SCREEN_HORIZONTAL.dp,
                        top = SpaceTokens.sm.dp,
                        bottom = SpaceTokens.lg.dp,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    groups.forEach { group ->
                        if (shelf.groupBy != GroupBy.NONE) {
                            item(
                                key = "group:${group.label ?: "ungrouped"}",
                                span = { GridItemSpan(maxLineSpan) },
                            ) {
                                GroupHeader(
                                    label = group.label ?: t("Ungrouped"),
                                    count = group.books.size,
                                )
                            }
                        }
                        itemsIndexed(group.books, key = { _, book -> book.key }) { _, book ->
                            val width = spineWidths[book.key] ?: 44
                            val coverPainter = (rememberCoverState(book.cover, book.key, coverVersion)
                                as? CoverState.Ready)?.painter
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .clickable {
                                        viewModel.markRecentOpened(book.key)
                                        onOpenBook(book.key)
                                    }
                                    .padding(vertical = 6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(width.dp)
                                        .height(140.dp)
                                        .background(
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
                                            RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp),
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (coverPainter != null) {
                                        androidx.compose.foundation.Image(
                                            painter = coverPainter,
                                            contentDescription = book.name,
                                            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    } else {
                                        Text(
                                            book.name.orEmpty(),
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 3,
                                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(4.dp),
                                        )
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    book.name.orEmpty(),
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            } else if (shelf.viewMode == "minimal") {
                // Minimal view: a dense wall of covers, no title/author lines
                // (D-SHELF-02). Narrower tiles than the grid so more books fit.
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Adaptive(minSize = 64.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = SpaceTokens.SCREEN_HORIZONTAL.dp,
                        end = SpaceTokens.SCREEN_HORIZONTAL.dp,
                        top = SpaceTokens.sm.dp,
                        bottom = SpaceTokens.lg.dp,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    groups.forEach { group ->
                        if (shelf.groupBy != GroupBy.NONE) {
                            item(
                                key = "group:${group.label ?: "ungrouped"}",
                                span = { GridItemSpan(maxLineSpan) },
                            ) {
                                GroupHeader(
                                    label = group.label ?: t("Ungrouped"),
                                    count = group.books.size,
                                )
                            }
                        }
                        itemsIndexed(group.books, key = { _, book -> book.key }) { _, book ->
                            BookCard(
                                book = book,
                                coverVersion = coverVersion,
                                isFavorite = book.key in shelf.favorites,
                                onToggleFavorite = { viewModel.toggleFavorite(book.key) },
                                onMoveToTrash = { viewModel.moveToTrash(book.key) },
                                onAddToShelf = { shelfPickKeys = listOf(book.key) },
                                onRemoveFromShelf = shelf.activeShelf?.let { title ->
                                    { viewModel.removeFromShelf(title, listOf(book.key)) }
                                },
                                onTogglePrivate = {
                                    viewModel.setPrivate(book.key, !book.isPrivate)
                                },
                                onEditChapters =
                                    if (book.format == "EPUB") {
                                        { editorBookKey = book.key }
                                    } else {
                                        null
                                    },
                                onShowDetails = {
                                    metadataViewModel.reset()
                                    metadataBookKey = book.key
                                },
                                selectionActive = selection.active,
                                selected = book.key in selection.selected,
                                onToggleSelection = { viewModel.toggleSelection(book.key) },
                                onLongPressSelection = if (selection.active) {
                                    { viewModel.extendSelectionTo(book.key) }
                                } else {
                                    null
                                },
                                isPinned = book.key in shelf.pinned,
                                onTogglePinned = { viewModel.togglePinned(book.key) },
                                progressFraction = progressFractions[book.key],
                                coverOnly = true,
                                onClick = {
                                    viewModel.markRecentOpened(book.key)
                                    onOpenBook(book.key)
                                },
                            )
                        }
                    }
                }
            } else if (shelf.viewGrid) {
                LazyVerticalGrid(
                    state = gridState,
                    // 104dp minimum, not 80dp: with an 80dp floor a 360dp
                    // phone fits FOUR columns (~74dp each), which is too
                    // narrow for a title line plus the author — the tile
                    // dropped to the compact tier, lost the progress badge
                    // and showed the title in a smaller style. Three columns
                    // of ~104dp is the readable minimum.
                    columns = GridCells.Adaptive(minSize = 104.dp),
                    modifier = Modifier.fillMaxSize(),
                    // Grid metrics: 16dp screen margin, 12dp between
                    // columns, 16dp between rows (a cover is a tall block, so
                    // rows need more separation than columns).
                    contentPadding = PaddingValues(
                        start = SpaceTokens.SCREEN_HORIZONTAL.dp,
                        end = SpaceTokens.SCREEN_HORIZONTAL.dp,
                        top = SpaceTokens.sm.dp,
                        bottom = SpaceTokens.lg.dp,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(SpaceTokens.GRID_GAP_HORIZONTAL.dp),
                    verticalArrangement = Arrangement.spacedBy(SpaceTokens.GRID_GAP_VERTICAL.dp),
                ) {
                    groups.forEach { group ->
                        // When grouping is on, EVERY section gets a header —
                        // including the bucket of books with no value for the
                        // field, or they would read as part of the section
                        // above them.
                        if (shelf.groupBy != GroupBy.NONE) {
                            item(
                                key = "group:${group.label ?: "ungrouped"}",
                                span = { GridItemSpan(maxLineSpan) },
                            ) {
                                GroupHeader(
                                    label = group.label ?: t("Ungrouped"),
                                    count = group.books.size,
                                )
                            }
                        }
                        itemsIndexed(group.books, key = { _, book -> book.key }) { index, book ->
                        val itemInfo = gridState.layoutInfo.visibleItemsInfo
                            .firstOrNull { it.key == book.key }
                        BookCard(
                            book = book,
                            coverVersion = coverVersion,
                            isFavorite = book.key in shelf.favorites,
                            onToggleFavorite = { viewModel.toggleFavorite(book.key) },
                            onMoveToTrash = { viewModel.moveToTrash(book.key) },
                            onAddToShelf = { shelfPickKeys = listOf(book.key) },
                            onRemoveFromShelf = shelf.activeShelf?.let { title ->
                                { viewModel.removeFromShelf(title, listOf(book.key)) }
                            },
                            onTogglePrivate = {
                                viewModel.setPrivate(book.key, !book.isPrivate)
                            },
                                onEditChapters =
                                    if (book.format == "EPUB") {
                                        { editorBookKey = book.key }
                                    } else {
                                        null
                                    },
                            onShowDetails = {
                                metadataViewModel.reset()
                                metadataBookKey = book.key
                            },
                            selectionActive = selection.active,
                            selected = book.key in selection.selected,
                            onToggleSelection = { viewModel.toggleSelection(book.key) },
                                onLongPressSelection = if (selection.active) {
                                    { viewModel.extendSelectionTo(book.key) }
                                } else {
                                    null
                                },
                                isPinned = book.key in shelf.pinned,
                                onTogglePinned = { viewModel.togglePinned(book.key) },
                            progressFraction = progressFractions[book.key],
                            coverOnly = shelf.coverOnly,
                            onClick = {
                                viewModel.markRecentOpened(book.key)
                                onOpenBook(book.key)
                            },
                            modifier = Modifier.staggeredEntrance(
                                index = index,
                                play = book.key in firstEntranceKeys,
                                onConsumed = { firstEntranceKeys = firstEntranceKeys - book.key },
                            ).then(
                                // Manual drag-reorder only means something on a
                                // flat, manually-sorted shelf; inside groups a
                                // drop across sections would be ambiguous.
                                if (shelf.groupBy == GroupBy.NONE) {
                                    Modifier.pointerInput(book.key, selection.active) {
                                        if (selection.active) return@pointerInput
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = { draggingKey = book.key },
                                            onDragEnd = { draggingKey = null },
                                            onDragCancel = { draggingKey = null },
                                            onDrag = { change, _ ->
                                                change.consume()
                                                val drag = draggingKey ?: return@detectDragGesturesAfterLongPress
                                                val info = itemInfo ?: return@detectDragGesturesAfterLongPress
                                                val x = info.offset.x + change.position.x
                                                val y = info.offset.y + change.position.y
                                                val hover = gridState.layoutInfo.visibleItemsInfo
                                                    .firstOrNull { i ->
                                                        x >= i.offset.x && x <= i.offset.x + i.size.width &&
                                                            y >= i.offset.y && y <= i.offset.y + i.size.height
                                                    }
                                                    ?.key as? String
                                                if (hover != null && hover != drag) {
                                                    viewModel.moveManual(drag, hover)
                                                }
                                            },
                                        )
                                    }
                                } else {
                                    Modifier
                                },
                            ),
                        )
                        }
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(SpaceTokens.SCREEN_HORIZONTAL.dp),
                    verticalArrangement = Arrangement.spacedBy(SpaceTokens.GROUP_GAP.dp),
                ) {
                    groups.forEach { group ->
                        if (shelf.groupBy != GroupBy.NONE) {
                            item(key = "group:${group.label ?: "ungrouped"}") {
                                GroupHeader(
                                    label = group.label ?: t("Ungrouped"),
                                    count = group.books.size,
                                )
                            }
                        }
                        items(group.books, key = { it.key }) { book ->
                        ShellSettingsGroup {
                            BookListRow(
                                book = book,
                                isFavorite = book.key in shelf.favorites,
                                coverVersion = coverVersion,
                                onToggleFavorite = { viewModel.toggleFavorite(book.key) },
                                onMoveToTrash = { viewModel.moveToTrash(book.key) },
                                onAddToShelf = { shelfPickKeys = listOf(book.key) },
                                onRemoveFromShelf = shelf.activeShelf?.let { title ->
                                    { viewModel.removeFromShelf(title, listOf(book.key)) }
                                },
                                onTogglePrivate = {
                                    viewModel.setPrivate(book.key, !book.isPrivate)
                                },
                                onShowDetails = {
                                    metadataViewModel.reset()
                                    metadataBookKey = book.key
                                },
                                selectionActive = selection.active,
                                selected = book.key in selection.selected,
                                onToggleSelection = { viewModel.toggleSelection(book.key) },
                                onLongPressSelection = if (selection.active) {
                                    { viewModel.extendSelectionTo(book.key) }
                                } else {
                                    null
                                },
                                isPinned = book.key in shelf.pinned,
                                onTogglePinned = { viewModel.togglePinned(book.key) },
                                progressFraction = progressFractions[book.key],
                                onClick = {
                                    viewModel.markRecentOpened(book.key)
                                    onOpenBook(book.key)
                                },
                                modifier = Modifier.padding(
                                    horizontal = SpaceTokens.LIST_ITEM_HORIZONTAL.dp,
                                    vertical = SpaceTokens.LIST_ITEM_VERTICAL.dp,
                                ),
                            )
                        }
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(metadataState) {
        if (metadataState is BookMetadataUiState.Saved) {
            metadataBookKey = null
            metadataViewModel.reset()
        }
    }
    val editorBooksDir = remember { File(context.filesDir, "books") }
    editorBookKey?.let { key ->
        val editorBook = books.firstOrNull { it.key == key }
        ChapterEditorDialog(
            bookKey = key,
            bookName = editorBook?.name.orEmpty(),
            booksDir = editorBooksDir,
            onDismiss = { editorBookKey = null },
            viewModel = viewModel,
        )
    }
    val metadataBook = books.firstOrNull { it.key == metadataBookKey }
    if (metadataBook != null) {
        BookMetadataDialog(
            book = metadataBook,
            state = metadataState,
            searchState = metadataSearchState,
            detailState = metadataDetailState,
            onSearch = metadataViewModel::searchOnline,
            onFetchDetail = metadataViewModel::fetchDoubanDetail,
            onSave = { draft, coverUrl -> metadataViewModel.save(metadataBook.key, draft, coverUrl) },
            onDismiss = {
                metadataBookKey = null
                metadataViewModel.reset()
            },
        )
    }
    if (renameShelfOpen) {
        AlertDialog(
            onDismissRequest = { renameShelfOpen = false; renameTarget = null },
            title = { Text(t("Rename")) },
            text = {
                OutlinedTextField(
                    value = newShelfTitle,
                    onValueChange = { newShelfTitle = it },
                    singleLine = true,
                    label = { Text(t("Shelf")) },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val target = renameTarget
                        val title = newShelfTitle.trim()
                        if (target != null && title.isNotEmpty()) {
                            viewModel.renameShelf(target, title)
                        }
                        newShelfTitle = ""
                        renameTarget = null
                        renameShelfOpen = false
                    },
                    modifier = Modifier.koodoPressScale(),
                ) { Text(t("Confirm")) }
            },
            dismissButton = {
                TextButton(
                    onClick = { renameShelfOpen = false; renameTarget = null },
                    modifier = Modifier.koodoPressScale(),
                ) { Text(t("Cancel")) }
            },
        )
    }
    val shelfToDelete = deleteShelfConfirm
    if (shelfToDelete != null) {
        AlertDialog(
            onDismissRequest = { deleteShelfConfirm = null },
            title = { Text(t("Delete")) },
            text = { Text(t("Delete shelf? The books stay in the library.")) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteActiveShelf()
                        deleteShelfConfirm = null
                    },
                    modifier = Modifier.koodoPressScale(),
                ) { Text(t("Confirm")) }
            },
            dismissButton = {
                TextButton(
                    onClick = { deleteShelfConfirm = null },
                    modifier = Modifier.koodoPressScale(),
                ) { Text(t("Cancel")) }
            },
        )
    }
    if (newShelfOpen) {
        AlertDialog(
            onDismissRequest = { newShelfOpen = false },
            title = { Text(t("New shelf")) },
            text = {
                OutlinedTextField(
                    value = newShelfTitle,
                    onValueChange = { newShelfTitle = it },
                    singleLine = true,
                    label = { Text(t("Shelf")) },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val title = newShelfTitle.trim()
                        if (title.isNotEmpty()) viewModel.createShelf(title)
                        newShelfTitle = ""
                        newShelfOpen = false
                    },
                    modifier = Modifier.koodoPressScale(),
                ) { Text(t("Confirm")) }
            },
            dismissButton = {
                TextButton(onClick = { newShelfOpen = false }, modifier = Modifier.koodoPressScale()) { Text(t("Cancel")) }
            },
        )
    }
    if (shelfPickKeys.isNotEmpty()) {
        val pickKeys = shelfPickKeys
        AlertDialog(
            onDismissRequest = { shelfPickKeys = emptyList() },
            title = { Text(t("Add to shelf")) },
            text = {
                Column {
                    if (shelf.shelves.isEmpty()) {
                        Text(t("New shelf"))
                    }
                    shelf.shelves.keys.forEach { title ->
                        TextButton(
                            onClick = {
                                if (pickKeys.size == 1) {
                                    viewModel.addToShelf(title, pickKeys.first())
                                } else {
                                    viewModel.addSelectedToShelf(title)
                                }
                                shelfPickKeys = emptyList()
                            },
                            modifier = Modifier.koodoPressScale(),
                        ) { Text(title) }
                    }
                    TextButton(
                        onClick = {
                            shelfPickKeys = emptyList()
                            newShelfOpen = true
                        },
                        modifier = Modifier.koodoPressScale(),
                    ) { Text(t("New shelf")) }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { shelfPickKeys = emptyList() }, modifier = Modifier.koodoPressScale()) { Text(t("Cancel")) }
            },
        )
    }
    if (moveDialogOpen) {
        AlertDialog(
            onDismissRequest = { moveDialogOpen = false },
            title = { Text(t("Move to folder")) },
            text = {
                OutlinedTextField(
                    value = moveFolderName,
                    onValueChange = { moveFolderName = it },
                    singleLine = true,
                    label = { Text(t("Folder")) },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val name = moveFolderName.trim().trim('/', '\\')
                        if (name.isNotEmpty() && !name.contains("..")) {
                            viewModel.moveSelectedTo(
                                java.io.File(java.io.File(context.filesDir, "books"), name),
                            )
                        }
                        moveFolderName = ""
                        moveDialogOpen = false
                    },
                    modifier = Modifier.koodoPressScale(),
                ) { Text(t("Confirm")) }
            },
            dismissButton = {
                TextButton(onClick = { moveDialogOpen = false }, modifier = Modifier.koodoPressScale()) { Text(t("Cancel")) }
            },
        )
    }
    if (viewModeSheetOpen) {
        ViewModeSheet(
            current = shelf.viewMode,
            onSelect = {
                viewModel.setViewMode(it)
                viewModeSheetOpen = false
            },
            onDismiss = { viewModeSheetOpen = false },
        )
    }
    if (sortSheetOpen) {
        SortChainSheet(
            order = shelf.sort,
            onSetPrimary = viewModel::setSortField,
            onToggleDirection = viewModel::toggleSortKeyDirection,
            onAddKey = viewModel::addSortKey,
            onRemoveKey = viewModel::removeSortKey,
            onMoveKey = viewModel::moveSortKey,
            onDismiss = { sortSheetOpen = false },
        )
    }
    if (groupByOpen) {
        AlertDialog(
            onDismissRequest = { groupByOpen = false },
            title = { Text(t("Group by")) },
            text = {
                Column {
                    GroupBy.entries.forEach { option ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .selectable(
                                    selected = shelf.groupBy == option,
                                    role = Role.RadioButton,
                                    onClick = {
                                        viewModel.setGroupBy(option)
                                        groupByOpen = false
                                    },
                                )
                                .padding(vertical = SpaceTokens.sm.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = shelf.groupBy == option, onClick = null)
                            Text(
                                text = t(option.labelKey),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(start = SpaceTokens.md.dp),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { groupByOpen = false },
                    modifier = Modifier.koodoPressScale(),
                ) { Text(t("Cancel")) }
            },
        )
    }
    if (searchHelpOpen) {
        AlertDialog(
            onDismissRequest = { searchHelpOpen = false },
            title = { Text(t("Search syntax")) },
            text = {
                Column {
                    // Each row is "what to type" + "what it does"; the examples
                    // use the real field names the parser accepts.
                    SearchSyntaxRow("author:herbert", t("books whose author contains herbert"))
                    SearchSyntaxRow("title:=dune", t("books titled exactly dune"))
                    SearchSyntaxRow("title:~^the", t("title matches the regular expression ^the"))
                    SearchSyntaxRow(
                        "format:epub and not author:simmons",
                        t("epub books, except ones by simmons"),
                    )
                    SearchSyntaxRow(
                        "(author:herbert or author:gibson) title:dune",
                        t("parentheses group; a bare word matches any field"),
                    )
                    Text(
                        text = t("Fields: title, author, format, publisher, description"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = SpaceTokens.sm.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { searchHelpOpen = false },
                    modifier = Modifier.koodoPressScale(),
                ) { Text(t("Confirm")) }
            },
        )
    }
    if (showFailureDialog) {
        val state = importState as? ImportState.Finished
        ImportFailureSheet(
            error = state?.error,
            failedCount = state?.failed ?: 0,
            failures = state?.failures.orEmpty(),
            skipped = state?.skipped.orEmpty(),
            overwritten = state?.overwritten ?: 0,
            translate = { key -> i18n.localization.t(key) },
            onDismiss = { showFailureDialog = false },
        )
    }
    if (importSettingsOpen) {
        ImportSettingsDialog(
            strategy = importStrategy,
            ignoreRules = importIgnoreRules,
            onStrategy = viewModel::setImportStrategy,
            onIgnoreRules = viewModel::setImportIgnoreRules,
            onDismiss = { importSettingsOpen = false },
        )
    }
    if (aiOrganizeOpen) {
        AiOrganizeDialog(
            state = aiOrganizeState,
            onRetry = { viewModel.organizeWithAi() },
            onApply = { suggestion, shelfTitles, renameKeys ->
                viewModel.applyAiProposal(suggestion, shelfTitles, renameKeys)
            },
            onDismiss = {
                aiOrganizeOpen = false
                viewModel.dismissAiOrganize()
            },
        )
    }
    if (showWifiTransfer) {
        val wifiState by wifiViewModel.state.collectAsStateWithLifecycle()
        WifiTransferSheet(
            state = wifiState,
            onStart = { wifiViewModel.start() },
            onStop = { wifiViewModel.stop() },
            onDismiss = {
                showWifiTransfer = false
                wifiViewModel.stop()
            },
        )
    }
}

/**
 * The import result detail: the error (if the batch died early), and the
 * per-file failures with the file's name and the reason.
 *
 * Before this the detail was one sentence — "Import failed 30" — because the
 * pipeline's [BookFailure] list was reduced to a count before it reached the
 * UI. A user who imported 500 books and lost 30 had no way to learn which
 * ones, or why.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImportFailureSheet(
    error: String?,
    failedCount: Int,
    failures: List<ImportFailure>,
    skipped: List<SkippedBook>,
    overwritten: Int,
    /** Looks a locale key up in the current language. */
    translate: (String) -> String,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = SpaceTokens.lg.dp)
                .padding(bottom = SpaceTokens.lg.dp),
        ) {
            Text(
                text = if (failedCount > 0 || error != null) t("Import failed") else t("Import result"),
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(SpaceTokens.sm.dp))
            if (error != null) {
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            } else if (failures.isEmpty()) {
                // Covers the "some files were skipped before processing" case,
                // where we know the count but not the names.
                Text(
                    text = "${t("Import failed")} $failedCount",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                // Cap the rendered rows: a 1000-file batch should not build a
                // 1000-row column. The rest is summarised.
                val shown = failures.take(MAX_FAILURE_ROWS)
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(SpaceTokens.xs.dp),
                ) {
                    items(shown) { failure ->
                        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text(
                                text = failure.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            // The typed cause, when there is one: the reader
                            // learns what went wrong, not just that it did.
                            val typed = failure.error
                            if (typed != null) {
                                Text(
                                    text = ImportErrorMessages.message(
                                        typed,
                                        translate,
                                        failure.reason,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            } else {
                                Text(
                                    text = failure.reason,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    if (failures.size > shown.size) {
                        item {
                            Text(
                                text = "+${failures.size - shown.size}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = SpaceTokens.xs.dp),
                            )
                        }
                    }
                }
            }
            if (overwritten > 0) {
                Spacer(Modifier.height(SpaceTokens.sm.dp))
                Text(
                    text = "${t("Overwritten")}: $overwritten",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (skipped.isNotEmpty()) {
                Spacer(Modifier.height(SpaceTokens.sm.dp))
                Text(
                    text = t("Skipped"),
                    style = MaterialTheme.typography.titleSmall,
                )
                val shownSkips = skipped.take(MAX_FAILURE_ROWS)
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(SpaceTokens.xs.dp),
                ) {
                    items(shownSkips) { skippedBook ->
                        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text(
                                text = skippedBook.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = skipReasonLabel(skippedBook.reason),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (skipped.size > shownSkips.size) {
                        item {
                            Text(
                                text = "+${skipped.size - shownSkips.size}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(SpaceTokens.md.dp))
            Button(
                onClick = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .koodoPressScale(),
            ) {
                Text(t("Confirm"))
            }
        }
    }
}

/** How many failed rows the detail sheet renders before summarising. */
private const val MAX_FAILURE_ROWS = 100

/** 顶部筛选行当前显示哪一组：书架分组或阅读状态。 */
private enum class FilterRow { SHELF, STATUS }

/**
 * 书架视图切换（对照 Reeden 的集中式视图选择）：底部弹出、单选、
 * 当前视图高亮，取代原先散在菜单里的四个“切换到…视图”条目。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ViewModeSheet(
    current: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = SpaceTokens.lg.dp)
                .padding(bottom = SpaceTokens.lg.dp),
        ) {
            Text(t("View mode"), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(SpaceTokens.sm.dp))
            val modes = listOf(
                "grid" to t("Grid view"),
                "minimal" to t("Covers only"),
                "list" to t("List view"),
                "spine" to t("Spine view"),
            )
            modes.forEach { (mode, label) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(mode) }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = current == mode, onClick = { onSelect(mode) })
                    Text(label, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

/**
 * 列表下滑时返回 true（收起顶部筛选），回到顶部或上滑时恢复。
 * 书籍区域因此在下滑浏览时占满高度。
 */
@Composable
private fun rememberCollapsedOnScroll(
    key: Any,
    index: () -> Int,
    offset: () -> Int,
): Boolean {
    var collapsed by remember { mutableStateOf(false) }
    LaunchedEffect(key) {
        var lastIndex = index()
        var lastOffset = offset()
        snapshotFlow { index() to offset() }.collect { (i, o) ->
            when {
                i == 0 && o == 0 -> collapsed = false
                i > lastIndex || (i == lastIndex && o > lastOffset) -> collapsed = true
                i < lastIndex || (i == lastIndex && o < lastOffset) -> collapsed = false
            }
            lastIndex = i
            lastOffset = o
        }
    }
    return collapsed
}

@Composable
private fun rememberCollapsedOnScrollDown(state: LazyListState): Boolean =
    rememberCollapsedOnScroll(
        state,
        { state.firstVisibleItemIndex },
        { state.firstVisibleItemScrollOffset },
    )

@Composable
private fun rememberCollapsedOnScrollDown(state: LazyGridState): Boolean =
    rememberCollapsedOnScroll(
        state,
        { state.firstVisibleItemIndex },
        { state.firstVisibleItemScrollOffset },
    )

/** 切换筛选行的 chip；[highlight] 表示另一组里有生效的筛选。 */
@Composable
private fun FilterRowToggle(label: String, highlight: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = highlight,
        onClick = onClick,
        modifier = Modifier.koodoPressScale(),
        label = { Text(label) },
        colors = ShellChrome.shelfChipColors(),
        border = ShellChrome.shelfChipBorder(highlight),
        shape = CircleShape,
    )
}

/** 跳过原因的本地化标签（导入记录）。 */
@Composable
private fun skipReasonLabel(reason: SkipReason): String = when (reason) {
    SkipReason.CONTENT_DUPLICATE -> t("Skipped: same content")
    SkipReason.TITLE_DUPLICATE -> t("Skipped: same title")
    SkipReason.FEWER_WORDS -> t("Skipped: fewer words")
}

/**
 * 导入比对设置（对照 Reeden「导入书籍策略」）：策略三选一、自定义忽略规则、
 * “试一试”实时预览归一后的比较结果。
 */
@Composable
private fun ImportSettingsDialog(
    strategy: ImportStrategy,
    ignoreRules: String,
    onStrategy: (ImportStrategy) -> Unit,
    onIgnoreRules: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var rules by remember(ignoreRules) { mutableStateOf(ignoreRules) }
    var preview by remember { mutableStateOf("") }
    val normalized = remember(preview, rules) {
        TitleMatcher.normalize(preview, TitleMatcher.parseCustomRules(rules))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Import settings")) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(t("Import strategy"), style = MaterialTheme.typography.titleSmall)
                StrategyOption(
                    value = ImportStrategy.CONTENT_DEDUPE,
                    title = t("Dedupe by file content"),
                    description = t("Skip only when the file content is identical."),
                    current = strategy,
                    onSelect = onStrategy,
                )
                StrategyOption(
                    value = ImportStrategy.TITLE_DEDUPE,
                    title = t("Dedupe by title"),
                    description = t("Skip when the title matches an existing book, even if the file differs."),
                    current = strategy,
                    onSelect = onStrategy,
                )
                StrategyOption(
                    value = ImportStrategy.TITLE_OVERWRITE,
                    title = t("Overwrite by title"),
                    description = t("Replace the existing book's file when the title matches and the new file has more words. Reading progress and notes are kept."),
                    current = strategy,
                    onSelect = onStrategy,
                )
                Spacer(Modifier.height(SpaceTokens.sm.dp))
                OutlinedTextField(
                    value = rules,
                    onValueChange = { rules = it; onIgnoreRules(it) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(t("Custom ignore rules")) },
                    supportingText = { Text(t("One regular expression per line; invalid lines are ignored.")) },
                    minLines = 2,
                )
                OutlinedTextField(
                    value = preview,
                    onValueChange = { preview = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(t("Try a file name")) },
                    singleLine = true,
                )
                if (preview.isNotBlank()) {
                    Text(
                        text = "${t("Compared as")}: ${normalized.ifEmpty { "—" }}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onIgnoreRules(rules)
                    onDismiss()
                },
                modifier = Modifier.koodoPressScale(),
            ) { Text(t("Done")) }
        },
    )
}

@Composable
private fun StrategyOption(
    value: ImportStrategy,
    title: String,
    description: String,
    current: ImportStrategy,
    onSelect: (ImportStrategy) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onSelect(value) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = current == value, onClick = { onSelect(value) })
        Column(modifier = Modifier.padding(start = 4.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * AI 整理书架的预览确认框：AI 只给建议，用户逐项勾选后才应用。
 * Running 显示进度，Failed 显示原因并可重试，Proposal 显示分组与改名清单。
 */
@Composable
private fun AiOrganizeDialog(
    state: AiOrganizeState,
    onRetry: () -> Unit,
    onApply: (AiShelfOrganizer.Suggestion, Set<String>, Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val suggestion = (state as? AiOrganizeState.Proposal)?.suggestion
    // 默认全部勾选；建议变化（重试成功）时重置。
    var checkedShelves by remember(suggestion) {
        mutableStateOf(suggestion?.shelves?.map { it.title }?.toSet().orEmpty())
    }
    var checkedRenames by remember(suggestion) {
        mutableStateOf(suggestion?.renames?.map { it.key }?.toSet().orEmpty())
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("AI organize")) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                when (state) {
                    AiOrganizeState.Idle, AiOrganizeState.Running -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(t("Organizing with AI…"))
                    }

                    is AiOrganizeState.Failed -> {
                        Text(
                            text = t(state.reasonKey),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (state.detail.isNotBlank()) {
                            Text(
                                text = state.detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = onRetry, modifier = Modifier.koodoPressScale()) {
                            Text(t("Retry"))
                        }
                    }

                    is AiOrganizeState.Proposal -> {
                        val proposal = state.suggestion
                        Text(
                            t("Review the suggestions, then apply the checked ones."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        proposal.shelves.forEach { shelf ->
                            CheckRow(
                                checked = shelf.title in checkedShelves,
                                title = "${shelf.title} (${shelf.books.size})",
                                subtitle = shelf.books.joinToString("、") {
                                    it.name.orEmpty()
                                }.take(120),
                                onToggle = {
                                    checkedShelves = checkedShelves.toggle(shelf.title)
                                },
                            )
                        }
                        if (proposal.renames.isNotEmpty()) {
                            Spacer(Modifier.height(SpaceTokens.sm.dp))
                            Text(t("Title fixes"), style = MaterialTheme.typography.titleSmall)
                            proposal.renames.forEach { rename ->
                                CheckRow(
                                    checked = rename.key in checkedRenames,
                                    title = rename.newName,
                                    subtitle = rename.oldName,
                                    onToggle = {
                                        checkedRenames = checkedRenames.toggle(rename.key)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (suggestion != null) {
                TextButton(
                    onClick = { onApply(suggestion, checkedShelves, checkedRenames) },
                    enabled = checkedShelves.isNotEmpty() || checkedRenames.isNotEmpty(),
                    modifier = Modifier.koodoPressScale(),
                ) { Text(t("Apply")) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.koodoPressScale()) {
                Text(t("Cancel"))
            }
        },
    )
}

private fun Set<String>.toggle(value: String): Set<String> =
    if (value in this) this - value else this + value

@Composable
private fun CheckRow(
    checked: Boolean,
    title: String,
    subtitle: String,
    onToggle: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggle() }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = { onToggle() })
        Column(modifier = Modifier.padding(start = 4.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            if (subtitle.isNotBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Priority sort sheet (readest's `SortPriorityList`, adapted).
 *
 * The chain is edited in place: tap a row to flip its direction, the arrows
 * move it up or down the priority order, ✕ drops it. Fields not in the chain
 * sit under "Add sort key" and append at the lowest priority. Arrow buttons
 * rather than drag handles: the sheet is short, drag would fight the sheet's
 * own swipe-to-dismiss, and buttons are reachable for switch users.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SortChainSheet(
    order: SortOrder,
    onSetPrimary: (SortField) -> Unit,
    onToggleDirection: (SortField) -> Unit,
    onAddKey: (SortField) -> Unit,
    onRemoveKey: (SortField) -> Unit,
    onMoveKey: (SortField, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(modifier = Modifier.padding(bottom = SpaceTokens.lg.dp)) {
            Text(
                text = t("Sort by"),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(
                    horizontal = SpaceTokens.lg.dp,
                    vertical = SpaceTokens.sm.dp,
                ),
            )
            // 主排序：全部字段单选（与视图面板一致的交互），当前项高亮；
            // 在链中的字段行尾显示方向箭头，点击翻转。
            val primary = order.keys.firstOrNull()
            SortField.entries.forEach { field ->
                val key = order.keys.firstOrNull { it.field == field }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSetPrimary(field) }
                        .padding(horizontal = SpaceTokens.lg.dp)
                        .heightIn(min = 44.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = primary?.field == field,
                        onClick = { onSetPrimary(field) },
                    )
                    Text(
                        text = t(field.labelKey),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    if (key != null) {
                        IconButton(onClick = { onToggleDirection(field) }) {
                            Icon(
                                imageVector = if (key.ascending) {
                                    Icons.Default.KeyboardArrowUp
                                } else {
                                    Icons.Default.KeyboardArrowDown
                                },
                                contentDescription = if (key.ascending) {
                                    t("Ascending")
                                } else {
                                    t("Descending")
                                },
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
            // 多条件链：主排序之外的键按优先级排列，可翻转/调序/移除。
            if (order.keys.size > 1) {
                Text(
                    text = t("Priority order"),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(
                        horizontal = SpaceTokens.lg.dp,
                        vertical = SpaceTokens.xs.dp,
                    ),
                )
            }
            order.keys.drop(1).forEachIndexed { offset, key ->
                val index = offset + 1
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .padding(horizontal = SpaceTokens.lg.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Priority badge: "1", "2"… — the whole point of the chain
                    // is that position IS meaning, so show it.
                    Text(
                        text = "${index + 1}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(end = SpaceTokens.sm.dp),
                    )
                    Text(
                        text = t(key.field.labelKey),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onToggleDirection(key.field) }
                            .padding(vertical = SpaceTokens.sm.dp),
                    )
                    Icon(
                        imageVector = if (key.ascending) {
                            Icons.Default.KeyboardArrowUp
                        } else {
                            Icons.Default.KeyboardArrowDown
                        },
                        contentDescription = if (key.ascending) t("Ascending") else t("Descending"),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { onToggleDirection(key.field) },
                    )
                    IconButton(
                        onClick = { onMoveKey(key.field, true) },
                        enabled = index > 0,
                    ) {
                        Icon(
                            Icons.Default.KeyboardArrowUp,
                            contentDescription = t("Move up"),
                            tint = if (index > 0) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                            },
                        )
                    }
                    IconButton(
                        onClick = { onMoveKey(key.field, false) },
                        enabled = index < order.keys.lastIndex,
                    ) {
                        Icon(
                            Icons.Default.KeyboardArrowDown,
                            contentDescription = t("Move down"),
                            tint = if (index < order.keys.lastIndex) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                            },
                        )
                    }
                    IconButton(
                        onClick = { onRemoveKey(key.field) },
                        enabled = order.keys.size > 1,
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = t("Remove"),
                            tint = if (order.keys.size > 1) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                            },
                        )
                    }
                }
            }
            val remaining = SortField.entries.filter { field ->
                order.keys.none { it.field == field }
            }
            if (remaining.isNotEmpty()) {
                Text(
                    text = t("Add sort key"),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(
                        horizontal = SpaceTokens.lg.dp,
                        vertical = SpaceTokens.xs.dp,
                    ),
                )
                remaining.forEach { field ->
                    Text(
                        text = t(field.labelKey),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onAddKey(field) }
                            .padding(
                                horizontal = SpaceTokens.lg.dp,
                                vertical = SpaceTokens.sm.dp,
                            ),
                    )
                }
            }
            Text(
                text = t("Tap a field to sort by it; tap the arrow to reverse. Secondary keys are ordered below."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(
                    horizontal = SpaceTokens.lg.dp,
                    vertical = SpaceTokens.sm.dp,
                ),
            )
        }
    }
}

/** One "syntax → meaning" line in the search help dialog. */
@Composable
private fun SearchSyntaxRow(syntax: String, meaning: String) {
    Column(modifier = Modifier.padding(vertical = SpaceTokens.xs.dp)) {
        Text(
            text = syntax,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = FontFamily.Monospace,
        )
        Text(
            text = meaning,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Section heading for a grouped shelf: the group name and how many books it holds. */
@Composable
private fun GroupHeader(label: String, count: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = SpaceTokens.xs.dp,
                end = SpaceTokens.xs.dp,
                top = SpaceTokens.sm.dp,
                bottom = SpaceTokens.xs.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "$count",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun EmptyLibraryHint(    message: String,
    showImport: Boolean = false,
    onImportClick: () -> Unit = {},
) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                painterResource(R.drawable.ic_import),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = SpaceTokens.md.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (showImport) {
                Button(
                    onClick = onImportClick,
                    modifier = Modifier.padding(top = SpaceTokens.md.dp).koodoPressScale(),
                ) {
                    Text(t("Import"))
                }
            }
        }
    }
}

/** Language names are shown in their own language by convention (untranslated). */
internal fun languageLabel(code: String): String = when (code) {
    I18nState.SYSTEM -> "System"
    "en" -> "English"
    "zh-CN" -> "中文"
    "zh-TW" -> "繁體中文"
    "ja" -> "日本語"
    "ko" -> "한국어"
    "es" -> "Español"
    "fr" -> "Français"
    "de" -> "Deutsch"
    "ru" -> "Русский"
    "pt" -> "Português"
    "it" -> "Italiano"
    else -> code
}
