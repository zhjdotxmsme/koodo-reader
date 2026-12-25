package com.koodoreader.reader.shell.shelf

import android.content.Intent
import android.os.Environment
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.core.importer.BookRules
import com.koodoreader.core.importer.ImportStrategy
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.AiOrganizeState
import com.koodoreader.reader.shell.AppThemeMode
import com.koodoreader.reader.shell.AiOrganizeDialog
import com.koodoreader.reader.shell.BookCipher
import com.koodoreader.reader.shell.BookMetadataDialog
import com.koodoreader.reader.shell.BookMetadataUiState
import com.koodoreader.reader.shell.BookMetadataViewModel
import com.koodoreader.reader.shell.ChapterEditorDialog
import com.koodoreader.reader.shell.GroupBy
import com.koodoreader.reader.shell.ImportFailureSheet
import com.koodoreader.reader.shell.ImportSettingsDialog
import com.koodoreader.reader.shell.ImportState
import com.koodoreader.reader.shell.LibraryLogic
import com.koodoreader.reader.shell.LibraryPrefs
import com.koodoreader.reader.shell.LibraryViewModel
import com.koodoreader.reader.shell.LocalI18n
import com.koodoreader.reader.shell.mine.ManualBookCreateDialog
import com.koodoreader.reader.shell.PrivateBooksGate
import com.koodoreader.reader.shell.ReaderFiles
import com.koodoreader.reader.shell.ReaderProgressPrefs
import com.koodoreader.reader.shell.ReadingStatusFilter
import com.koodoreader.reader.shell.ShelfOrganizeSignal
import com.koodoreader.reader.shell.ShelfStatusFilterSignal
import com.koodoreader.reader.shell.ShellAppearancePrefs
import com.koodoreader.reader.shell.ShellDataHub
import com.koodoreader.reader.shell.SortChainSheet
import com.koodoreader.reader.shell.SortField
import com.koodoreader.reader.shell.SortOrder
import com.koodoreader.reader.shell.SyncAutoHolder
import com.koodoreader.reader.shell.WifiTransferSheet
import com.koodoreader.reader.shell.WifiTransferViewModel
import com.koodoreader.reader.shell.darkThemeOf
import com.koodoreader.reader.shell.org.BookOrgLogic
import com.koodoreader.reader.shell.org.BookOrgStore
import com.koodoreader.reader.shell.org.ShelfBookStatus
import com.koodoreader.reader.shell.org.ShelfSettings
import com.koodoreader.reader.shell.org.ShelfSettingsStore
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedBackArrow
import com.koodoreader.reader.shell.ui.ReedCard
import com.koodoreader.reader.shell.ui.ReedChip
import com.koodoreader.reader.shell.ui.ReedCover
import com.koodoreader.reader.shell.ui.ReedDivider
import com.koodoreader.reader.shell.ui.ReedHeader
import com.koodoreader.reader.shell.ui.ReedIcon
import com.koodoreader.reader.shell.ui.ReedIconButton
import com.koodoreader.reader.shell.ui.ReedMenuItem
import com.koodoreader.reader.shell.ui.ReedMoreButton
import com.koodoreader.reader.shell.ui.ReedPopupMenu
import com.koodoreader.reader.shell.ui.ReedSearchBar
import com.koodoreader.reader.shell.ui.ReedUnderlineTabs
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Reeden-style bookshelf:
 *  - 大标题「书架 ⌄」切换分组维度 + 月亮夜间模式快捷开关 + ⋯ 完整书架菜单
 *  - 下划线分类筛选栏（可切 分类 / 状态 / 标签）+ ⌄ 组合筛选面板
 *  - 胶囊搜索框（保留 Calibre 字段语法）
 *  - 网格 / 流式（瀑布）/ 列表 / 书脊 四种视图 + 2×2 封面拼贴分类卡
 *  - 书脊点击「抽出预览，再次点击打开」
 *  - 长按菜单（可在书架设置改为多选）与 ⋯ 统一操作弹窗
 *  - 完整保留旧书架的导入/去重/文件夹/Wi-Fi 传书/私密书生物识别/多键排序/AI 整理/撤销删除
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun ReedenLibraryScreen(
    onOpenBook: (String) -> Unit,
    onOpenBookDetail: (String) -> Unit,
    onOpenTagManage: () -> Unit,
    onOpenCategoryManage: () -> Unit,
    onOpenTrash: () -> Unit,
    onOpenBackup: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: LibraryViewModel = viewModel(),
    metadataViewModel: BookMetadataViewModel = viewModel(),
) {
    val context = LocalContext.current
    val i18n = LocalI18n.current
    val scope = rememberCoroutineScope()
    val hub = remember(context) { ShellDataHub.get(context.applicationContext as android.app.Application) }
    val shelfStore = remember { ShelfSettingsStore.get(context) }
    val settings by shelfStore.settings.collectAsStateWithLifecycle()
    val orgStore = remember { BookOrgStore.get(context) }
    val org by orgStore.snapshot.collectAsStateWithLifecycle()

    val books by viewModel.libraryBooks.collectAsStateWithLifecycle()
    val shelf by viewModel.shelf.collectAsStateWithLifecycle()
    val selection by viewModel.selection.collectAsStateWithLifecycle()
    val libraryLoading by viewModel.libraryLoading.collectAsStateWithLifecycle()
    val loadError by viewModel.loadError.collectAsStateWithLifecycle()
    val importState by viewModel.importState.collectAsStateWithLifecycle()
    val lastImportFolder by viewModel.lastImportFolder.collectAsStateWithLifecycle()
    val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()
    val showPrivate by viewModel.showPrivate.collectAsStateWithLifecycle()
    val unlockRequest by viewModel.unlockRequest.collectAsStateWithLifecycle()
    val importStrategy by viewModel.importStrategy.collectAsStateWithLifecycle()
    val importIgnoreRules by viewModel.importIgnoreRules.collectAsStateWithLifecycle()
    val aiOrganizeState by viewModel.aiOrganize.collectAsStateWithLifecycle()
    val metadataState by metadataViewModel.state.collectAsStateWithLifecycle()
    val metadataSearchState by metadataViewModel.searchState.collectAsStateWithLifecycle()
    val metadataDetailState by metadataViewModel.detailState.collectAsStateWithLifecycle()
    val fractions by hub.progressFractions.collectAsStateWithLifecycle()
    val recentMillisMap by hub.recentMillis.collectAsStateWithLifecycle()

    // Appearance prefs for moon quick-toggle
    val appearance = remember { ShellAppearancePrefs(context) }
    val appThemeMode by appearance.appThemeModeFlow.collectAsStateWithLifecycle()
    val isDarkShell = appThemeMode.darkThemeOf(androidx.compose.foundation.isSystemInDarkTheme())
    DisposableEffect(Unit) { onDispose { appearance.close() } }

    // Neutralize ViewModel-level filters we replace with richer Reeden local filters,
    // and re-sync shelves/pins/trash from prefs whenever returning from another screen.
    LaunchedEffect(Unit) {
        viewModel.setActiveShelf(null)
        viewModel.setGroupBy(GroupBy.NONE)
        viewModel.setStatusFilter(ReadingStatusFilter.ALL)
        viewModel.setFavoritesOnly(false)
        viewModel.setSearchQuery("")
        viewModel.refreshProgress()
    }
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                viewModel.refreshShelfFromPrefs()
                viewModel.refreshProgress()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // ── Import launchers & biometric gate ────────────────────────────────────
    val treeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let(viewModel::importFolder)
    }
    val filesLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) viewModel.importFiles(uris)
    }

    val activity = context as? androidx.fragment.app.FragmentActivity
    LaunchedEffect(unlockRequest) {
        if (unlockRequest && activity != null) {
            val gate = PrivateBooksGate.shared(LibraryPrefs(activity.applicationContext))
            if (gate.canAuthenticate(activity)) {
                gate.showUnlockPrompt(activity) { viewModel.onUnlockResult(it) }
            } else {
                gate.grantSessionUnlock()
                viewModel.onUnlockResult(true)
            }
        }
    }

    // Export / share book file
    var pendingExportBook by remember { mutableStateOf<BookEntity?>(null) }
    val exportDoneMsg = t("Export succeeded")
    val exportFailedMsg = t("Export failed")
    val exportSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val srcBook = pendingExportBook
        pendingExportBook = null
        if (uri != null && srcBook != null) {
            scope.launch(Dispatchers.IO) {
                val src = resolveBookFileOnDisk(context, srcBook)
                val ok = when {
                    src == null || !src.isFile -> false
                    BookCipher.isEncrypted(src) || src.name.endsWith(BookCipher.SUFFIX) -> {
                        // Never export ciphertext: decrypt in memory first, fail closed on error.
                        val plainBytes = BookCipher.decryptFile(src).getOrNull()
                        plainBytes != null && runCatching {
                            context.contentResolver.openOutputStream(uri)?.use { out ->
                                out.write(plainBytes)
                                out.flush()
                            } != null
                        }.getOrDefault(false)
                    }
                    else -> runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            src.inputStream().use { input -> input.copyTo(out) }
                        } != null
                    }.getOrDefault(false)
                }
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, if (ok) exportDoneMsg else exportFailedMsg, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // ── Local Reeden UI state ────────────────────────────────────────────────
    var query by remember { mutableStateOf("") }
    var searchOpen by remember { mutableStateOf(false) }
    var filterState by remember { mutableStateOf(ShelfFilterState()) }
    var openedCategory by remember { mutableStateOf<OpenedCategoryRoute?>(null) }
    var selectionModeRequested by remember { mutableStateOf(false) }
    var overviewSuppressed by remember { mutableStateOf(false) }

    var moreMenuOpen by remember { mutableStateOf(false) }
    var drillMenuOpen by remember { mutableStateOf(false) }
    var titleGroupMenuOpen by remember { mutableStateOf(false) }
    var filterSheetOpen by remember { mutableStateOf(false) }
    var sortSheetOpen by remember { mutableStateOf(false) }
    var shelfSettingsOpen by remember { mutableStateOf(false) }
    var importSettingsOpen by remember { mutableStateOf(false) }
    var searchHelpOpen by remember { mutableStateOf(false) }
    var aiOrganizeOpen by remember { mutableStateOf(false) }
    var showWifiTransfer by remember { mutableStateOf(false) }
    var showFailureDialog by remember { mutableStateOf(false) }
    var showManualBookCreate by remember { mutableStateOf(false) }

    var actionBookKey by remember { mutableStateOf<String?>(null) }
    var metadataBookKey by remember { mutableStateOf<String?>(null) }
    var editorBookKey by remember { mutableStateOf<String?>(null) }
    var pulledBookKey by remember { mutableStateOf<String?>(null) }

    // Dialog states
    var newCategoryDialogOpen by remember { mutableStateOf(false) }
    var renameCategoryTarget by remember { mutableStateOf<String?>(null) }
    var deleteCategoryTarget by remember { mutableStateOf<String?>(null) }
    var moveFolderDialogOpen by remember { mutableStateOf(false) }
    var moveFolderForSingleKey by remember { mutableStateOf<String?>(null) }
    var batchTagDialogOpen by remember { mutableStateOf(false) }
    var batchCategoryDialogOpen by remember { mutableStateOf(false) }
    var batchStatusDialogOpen by remember { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }
    val movedToTrashText = t("Moved to trash")
    val undoText = t("Undo")
    val tagReservedMsg = t("Tag name is reserved")

    // Surface ViewModel status messages once (consume before showing so rotation/recomposition never replays).
    LaunchedEffect(statusMessage) {
        val message = statusMessage ?: return@LaunchedEffect
        viewModel.consumeStatusMessage()
        Toast.makeText(context, i18n.localization.t(message), Toast.LENGTH_SHORT).show()
    }

    // Initial category passed when deep-linking from elsewhere (optional).
    val categories = shelf.shelves
    val selectedCategoryTab = filterState.categories.singleOrNull()
    val selectedStatus = filterState.statuses.singleOrNull()
    val selectedTag = filterState.tags.singleOrNull()
    val downloadedKeys = remember(books) {
        books.filter { isBookDownloaded(context, it) }.map { it.key }.toSet()
    }
    LaunchedEffect(categories.keys.toList()) {
        val stale = filterState.categories - categories.keys
        if (stale.isNotEmpty()) filterState = filterState.copy(categories = filterState.categories - stale)
    }

    // Import finished toast / failure detail
    LaunchedEffect(importState) {
        val st = importState as? ImportState.Finished ?: return@LaunchedEffect
        if (st.failed > 0 || st.error != null) {
            showFailureDialog = true
        } else {
            snackbarHostState.showSnackbar(
                message = "${i18n.localization.t("Import")} ${st.imported}" +
                    if (st.duplicates > 0) " · ${i18n.localization.t("Duplicate")} ${st.duplicates}" else "",
                duration = SnackbarDuration.Short,
            )
        }
    }

    BackHandler(enabled = selection.active || selectionModeRequested) {
        viewModel.clearSelection()
        selectionModeRequested = false
    }
    BackHandler(enabled = pulledBookKey != null) { pulledBookKey = null }
    BackHandler(enabled = pulledBookKey == null && !selection.active && !selectionModeRequested &&
        (openedCategory != null || !filterState.isEmpty || query.isNotBlank())
    ) {
        openedCategory = null
        filterState = ShelfFilterState()
        query = ""
        searchOpen = false
    }

    // ── Cross-page signals (「我的 → 书架整理」 and home status cards 「›」) ──────
    val organizePending by ShelfOrganizeSignal.pending.collectAsStateWithLifecycle()
    LaunchedEffect(organizePending) {
        if (!organizePending) return@LaunchedEffect
        ShelfOrganizeSignal.consume()
        // Exit overview & drill-in so a real book list with the multi-select toolbar shows.
        openedCategory = null
        overviewSuppressed = true
        selectionModeRequested = true
    }

    val externalStatus by ShelfStatusFilterSignal.statusKey.collectAsStateWithLifecycle()
    LaunchedEffect(externalStatus) {
        val st = externalStatus ?: return@LaunchedEffect
        ShelfStatusFilterSignal.consume()
        openedCategory = null
        overviewSuppressed = false
        val status = ShelfBookStatus.fromKey(st) ?: ShelfBookStatus.fromKey(st.trim().uppercase())
        if (status != null) {
            // Replace stale filters so the requested status books are not hidden by old chips.
            filterState = ShelfFilterState(statuses = setOf(status))
            query = ""
        }
    }

    // ── Derived lists ────────────────────────────────────────────────────────
    val visibleForOverview = remember(books, fractions, org, query, settings, filterState) {
        ShelfMultiFilterLogic.filter(
            books = books, state = filterState.copy(categories = emptySet()), org = org, fractions = fractions,
            categories = categories, query = query, settings = settings,
            favoriteKeys = shelf.favorites, isDownloaded = { it.key in downloadedKeys },
        )
    }

    val filteredBooks = remember(books, query, settings, org, fractions, filterState, categories, shelf.favorites, downloadedKeys) {
        ShelfMultiFilterLogic.filter(
            books = books, state = filterState, org = org, fractions = fractions,
            categories = categories, query = query, settings = settings,
            favoriteKeys = shelf.favorites, isDownloaded = { it.key in downloadedKeys },
        )
    }

    val uncategorizedLabel = t("Uncategorized")
    val overviewCards = remember(visibleForOverview, categories, org, settings.showEmptyGroups, uncategorizedLabel) {
        ShelfFilterLogic.categoryOverview(
            visibleForOverview, categories, org, settings.showEmptyGroups,
            ungroupedLabel = uncategorizedLabel,
        )
    }

    // Inside a category card drill-down or an active quick-filter tab, show books directly.
    // Synthetic 未分组 uses its own flag, never a magic name: a real category named
    // "__ungrouped__" or "Uncategorized" opens its own books, not the ungrouped list.
    val openedRealCategoryName: String? = openedCategory?.takeIf { !it.syntheticUngrouped }?.name
    val isUngroupedDetailOpen: Boolean = openedCategory?.syntheticUngrouped == true
    val activeCategoryDetail: String? = when {
        isUngroupedDetailOpen -> null
        else -> openedRealCategoryName ?: selectedCategoryTab
    }
    val isNonCategoryGrouping = openedCategory == null &&
        (settings.groupMode == "status" || settings.groupMode == "tag" || settings.groupMode == "author")
    val showOverview = settings.groupMode == "category" && openedCategory == null && selectedCategoryTab == null &&
        filterState.isEmpty && query.isBlank() && !overviewSuppressed

    // Single source of truth for the book list rendered in flat / drill-in modes, shared with 「全选」.
    val booksToShow = remember(
        books, isUngroupedDetailOpen, openedRealCategoryName, categories, filterState, org, fractions,
        query, settings, shelf.favorites, downloadedKeys,
    ) {
        when {
            isUngroupedDetailOpen -> {
                val grouped = categories.values.flatten().toSet()
                ShelfMultiFilterLogic.filter(
                    books = books.filter { it.key !in grouped },
                    state = filterState.copy(categories = emptySet()),
                    org = org, fractions = fractions, categories = categories, query = query,
                    settings = settings, favoriteKeys = shelf.favorites,
                    isDownloaded = { it.key in downloadedKeys },
                )
            }
            openedRealCategoryName != null -> {
                ShelfMultiFilterLogic.filter(
                    books = books,
                    state = filterState.copy(categories = setOf(openedRealCategoryName)),
                    org = org, fractions = fractions, categories = categories, query = query,
                    settings = settings, favoriteKeys = shelf.favorites,
                    isDownloaded = { it.key in downloadedKeys },
                )
            }
            else -> filteredBooks
        }
    }

    val unknownAuthorLabel = t("Unknown author")
    val untaggedLabel = t("Untagged")
    val nonCategorySections = remember(
        booksToShow, settings.groupMode, org, fractions, unknownAuthorLabel, untaggedLabel, isNonCategoryGrouping,
    ) {
        if (!isNonCategoryGrouping) {
            emptyList()
        } else {
            ShelfFilterLogic.groupNonCategory(
                books = booksToShow,
                groupMode = settings.groupMode,
                org = org,
                fractions = fractions,
                unknownAuthorLabel = unknownAuthorLabel,
                untaggedLabel = untaggedLabel,
            )
        }
    }

    val visibleKeysForSelectAll = remember(showOverview, overviewCards, booksToShow) {
        if (showOverview) {
            overviewCards.flatMap { group -> group.books.map { b -> b.key } }.distinct()
        } else {
            booksToShow.map { it.key }
        }
    }

    // Scroll states hoisted so frostedTopBar can react to real list scrolling.
    val overviewGridState = rememberLazyGridState()
    val spineOverviewListState = rememberLazyListState()
    val gridScrollState = rememberLazyGridState()
    val flowScrollState = rememberLazyStaggeredGridState()
    val listScrollState = rememberLazyListState()
    val spineScrollState = rememberLazyListState()
    val groupedGridState = rememberLazyGridState()
    val groupedListState = rememberLazyListState()

    val isShelfScrolled by remember {
        derivedStateOf {
            when {
                showOverview && settings.layoutMode == "spine" ->
                    spineOverviewListState.firstVisibleItemIndex > 0 || spineOverviewListState.firstVisibleItemScrollOffset > 0
                showOverview -> overviewGridState.firstVisibleItemIndex > 0 || overviewGridState.firstVisibleItemScrollOffset > 0
                isNonCategoryGrouping && settings.layoutMode == "list" ->
                    groupedListState.firstVisibleItemIndex > 0 || groupedListState.firstVisibleItemScrollOffset > 0
                isNonCategoryGrouping ->
                    groupedGridState.firstVisibleItemIndex > 0 || groupedGridState.firstVisibleItemScrollOffset > 0
                settings.layoutMode == "list" ->
                    listScrollState.firstVisibleItemIndex > 0 || listScrollState.firstVisibleItemScrollOffset > 0
                settings.layoutMode == "flow" ->
                    flowScrollState.firstVisibleItemIndex > 0 || flowScrollState.firstVisibleItemScrollOffset > 0
                settings.layoutMode == "spine" ->
                    spineScrollState.firstVisibleItemIndex > 0 || spineScrollState.firstVisibleItemScrollOffset > 0
                else -> gridScrollState.firstVisibleItemIndex > 0 || gridScrollState.firstVisibleItemScrollOffset > 0
            }
        }
    }

    val layoutLabelsForMode = mapOf(
        "grid" to t("Grid"),
        "flow" to t("Flow"),
        "list" to t("List"),
        "spine" to t("Spine"),
    )

    fun openBookForReading(key: String) {
        viewModel.markRecentOpened(key)
        onOpenBook(key)
    }

    fun handleBookClick(book: BookEntity) {
        if (selection.active || selectionModeRequested) {
            selectionModeRequested = true
            viewModel.toggleSelection(book.key)
            return
        }
        if (settings.coverTapAction == "open") openBookForReading(book.key)
        else onOpenBookDetail(book.key)
    }

    fun handleBookLongPress(book: BookEntity) {
        if (settings.longPressAction == "select" || selection.active || selectionModeRequested) {
            selectionModeRequested = true
            viewModel.toggleSelection(book.key)
        } else {
            actionBookKey = book.key
        }
    }

    fun handleSpineClick(book: BookEntity) {
        if (selection.active || selectionModeRequested) {
            selectionModeRequested = true
            viewModel.toggleSelection(book.key)
            return
        }
        if (settings.spineTapAction == "open") {
            openBookForReading(book.key)
        } else if (pulledBookKey == book.key) {
            pulledBookKey = null
            openBookForReading(book.key)
        } else {
            pulledBookKey = book.key
        }
    }

    fun setCategoriesForBook(bookKey: String, targetSet: Set<String>) {
        for ((cat, keys) in viewModel.shelf.value.shelves) {
            val has = bookKey in keys
            if (cat in targetSet && !has) viewModel.addToShelf(cat, bookKey)
            if (cat !in targetSet && has) viewModel.removeFromShelf(cat, listOf(bookKey))
        }
        for (cat in targetSet - viewModel.shelf.value.shelves.keys) {
            viewModel.addToShelf(cat, bookKey)
        }
        orgStore.setCategoryOrder(org.categoryOrder)
    }

    // ── Root layout ──────────────────────────────────────────────────────────
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Reed.pageBg),
    ) {
        Column(Modifier.fillMaxSize()) {
            val frostedActive = settings.frostedTopBar && isShelfScrolled
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (frostedActive) Reed.cardBg.copy(alpha = 0.92f) else Reed.pageBg),
            ) {
            // ── Top header (normal vs selection) ─────────────────────────────
            if (selection.active || selectionModeRequested) {
                ReedHeader(
                    title = t("Selected {count}").replace("{count}", selection.selected.size.toString()),
                    titleTrailing = null,
                    actions = {
                        ReedIconButton(R.drawable.ic_r_close, onClick = { viewModel.clearSelection(); selectionModeRequested = false })
                    },
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ReedChip(t("Select all"), false, { viewModel.selectVisibleKeys(visibleKeysForSelectAll) }, icon = R.drawable.ic_r_check_list)
                    ReedChip(t("Category"), false, { batchCategoryDialogOpen = true }, icon = R.drawable.ic_r_folder)
                    ReedChip(t("Tags"), false, { batchTagDialogOpen = true }, icon = R.drawable.ic_r_hash)
                    ReedChip(t("Mark"), false, { batchStatusDialogOpen = true }, icon = R.drawable.ic_r_check_circle)
                    ReedChip(t("Favorite"), false, { viewModel.toggleFavoriteSelected() }, icon = R.drawable.ic_r_star)
                    ReedChip(t("Move"), false, { moveFolderForSingleKey = null; moveFolderDialogOpen = true }, icon = R.drawable.ic_r_folder)
                    ReedChip(t("Delete"), false, {
                        if (selection.selected.isNotEmpty()) {
                            val batch = viewModel.trashBooks(selection.selected)
                            selectionModeRequested = false
                            scope.launch {
                                val r = snackbarHostState.showSnackbar(movedToTrashText, undoText, duration = SnackbarDuration.Long)
                                if (r == SnackbarResult.ActionPerformed) viewModel.undoTrashBatch(batch) else viewModel.commitTrashBatch(batch)
                            }
                        }
                    }, icon = R.drawable.ic_r_trash)
                }
            } else {
                // Big title 书架 ⌄ or ← 分类名
                if (openedCategory != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(60.dp)
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ReedBackArrow { openedCategory = null }
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (isUngroupedDetailOpen) t("Uncategorized") else openedRealCategoryName.orEmpty(),
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            color = Reed.primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        ReedIconButton(
                            resId = R.drawable.ic_r_search,
                            onClick = { searchOpen = !searchOpen },
                            iconSize = 24.dp,
                        )
                        ReedIconButton(
                            resId = R.drawable.ic_r_filter,
                            onClick = { filterSheetOpen = true },
                            iconSize = 24.dp,
                        )
                        Box {
                            ReedMoreButton(onClick = { drillMenuOpen = true }, circle = true)
                            ReedPopupMenu(
                                expanded = drillMenuOpen,
                                onDismiss = { drillMenuOpen = false },
                                alignEnd = true,
                                anchorTopOffsetDp = 40,
                                items = listOf(
                                    ReedMenuItem(t("Sort by"), { sortSheetOpen = true }, icon = R.drawable.ic_r_sort),
                                    ReedMenuItem(t("Filter"), { filterSheetOpen = true }, icon = R.drawable.ic_r_filter),
                                    ReedMenuItem(t("New book"), { showManualBookCreate = true }, icon = R.drawable.ic_r_plus),
                                    ReedMenuItem(t("Shelf settings"), { shelfSettingsOpen = true }, icon = R.drawable.ic_r_settings, dividerBefore = true),
                                ),
                            )
                        }
                    }
                } else {
                    ReedHeader(
                        title = t("Bookshelf"),
                        titleTrailing = {
                            Box {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { titleGroupMenuOpen = true }
                                        .padding(horizontal = 2.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    ReedIcon(R.drawable.ic_r_chevron_down, Modifier.size(24.dp), Reed.primaryText)
                                }
                                ReedPopupMenu(
                                    expanded = titleGroupMenuOpen,
                                    onDismiss = { titleGroupMenuOpen = false },
                                    alignEnd = false,
                                    anchorTopOffsetDp = 36,
                                    items = listOf(
                                        groupModeMenuItem(t("By category"), settings.groupMode == "category", "category", shelfStore, onAfterSelect = { overviewSuppressed = false }),
                                        groupModeMenuItem(t("No grouping"), settings.groupMode == "none", "none", shelfStore, onAfterSelect = { overviewSuppressed = false }),
                                        groupModeMenuItem(t("By reading status"), settings.groupMode == "status", "status", shelfStore, onAfterSelect = { overviewSuppressed = false }),
                                        groupModeMenuItem(t("By tag"), settings.groupMode == "tag", "tag", shelfStore, onAfterSelect = { overviewSuppressed = false }),
                                        groupModeMenuItem(t("By author"), settings.groupMode == "author", "author", shelfStore, onAfterSelect = { overviewSuppressed = false }),
                                    ),
                                )
                            }
                        },
                        actions = {
                            ReedIconButton(
                                resId = if (isDarkShell) R.drawable.ic_r_sun else R.drawable.ic_r_moon,
                                onClick = {
                                    appearance.appThemeMode = if (isDarkShell) AppThemeMode.LIGHT else AppThemeMode.DARK
                                },
                                iconSize = 24.dp,
                            )
                            Box {
                                ReedMoreButton(onClick = { moreMenuOpen = true }, circle = true)
                                ReedPopupMenu(
                                    expanded = moreMenuOpen,
                                    onDismiss = { moreMenuOpen = false },
                                    alignEnd = true,
                                    anchorTopOffsetDp = 40,
                                    items = listOf(
                                        ReedMenuItem(
                                            t("Select"),
                                            { selectionModeRequested = true },
                                            icon = R.drawable.ic_r_list_check,
                                        ),
                                        ReedMenuItem(t("Wi-Fi transfer"), { showWifiTransfer = true }, icon = R.drawable.ic_r_wifi),
                                        ReedMenuItem(t("Import books"), { filesLauncher.launch(BookRules.libraryImportMimeTypes()) }, icon = R.drawable.ic_r_download),
                                        ReedMenuItem(t("Import folder"), { treeLauncher.launch(null) }, icon = R.drawable.ic_r_folder),
                                        ReedMenuItem(t("New book"), { showManualBookCreate = true }, icon = R.drawable.ic_r_plus),
                                        ReedMenuItem(t("Shelf settings"), { shelfSettingsOpen = true }, icon = R.drawable.ic_r_sliders, dividerBefore = true),
                                        ReedMenuItem(t("Tag management"), onOpenTagManage, icon = R.drawable.ic_r_tag),
                                        ReedMenuItem(t("Category management"), onOpenCategoryManage, icon = R.drawable.ic_r_folder_cog),
                                        ReedMenuItem(t("Sort by"), { sortSheetOpen = true }, icon = R.drawable.ic_r_sort),
                                        ReedMenuItem(
                                            if (showPrivate) t("Hide private books") else t("Show private books"),
                                            { viewModel.toggleShowPrivate() },
                                            icon = R.drawable.ic_r_lock,
                                            checked = showPrivate,
                                            dividerBefore = true,
                                        ),
                                        ReedMenuItem(t("New category"), { newCategoryDialogOpen = true }, icon = R.drawable.ic_r_plus),
                                        ReedMenuItem(
                                            t("Rescan last folder"),
                                            { viewModel.rescanLastImportFolder() },
                                            icon = R.drawable.ic_r_refresh,
                                            enabled = lastImportFolder != null,
                                        ),
                                        ReedMenuItem(t("Import settings"), { importSettingsOpen = true }, icon = R.drawable.ic_r_settings),
                                        ReedMenuItem(
                                            t("AI organize"),
                                            { viewModel.organizeWithAi(); aiOrganizeOpen = true },
                                            icon = R.drawable.ic_r_wand,
                                        ),
                                        ReedMenuItem(
                                            t("Sync now"),
                                            { SyncAutoHolder.get(context).syncNow() },
                                            icon = R.drawable.ic_r_sync,
                                        ),
                                        ReedMenuItem(t("Trash"), onOpenTrash, icon = R.drawable.ic_r_trash),
                                        ReedMenuItem(t("Search syntax"), { searchHelpOpen = true }, icon = R.drawable.ic_r_help),
                                    ),
                                )
                            }
                        },
                    )
                }

                // Import progress strip
                when (val st = importState) {
                    is ImportState.Running -> {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${t("Importing")} ${st.done}/${st.total}",
                                fontSize = 12.sp,
                                color = Reed.secondaryText,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = t("Cancel"),
                                fontSize = 12.sp,
                                color = Reed.primary,
                                modifier = Modifier.clickable { viewModel.cancelImport() }.padding(4.dp),
                            )
                        }
                    }
                    else -> Unit
                }

                // Quick filter underline tabs + expand button
                var lastQuickTabIndex by remember(settings.quickFilterType) { mutableStateOf(0) }
                if (settings.showQuickFilter && openedCategory == null) {
                    val (labels, selectedIdx, onSelectIdx) = quickFilterTabs(
                        settings = settings,
                        categories = categories,
                        org = org,
                        selectedCategoryTab = selectedCategoryTab,
                        selectedStatus = selectedStatus,
                        selectedTag = selectedTag,
                        onSelectCategory = {
                            filterState = filterState.copy(
                                categories = if (it == null) emptySet() else setOf(it),
                            )
                        },
                        onSelectStatus = {
                            filterState = filterState.copy(
                                statuses = if (it == null) emptySet() else setOf(it),
                            )
                        },
                        onSelectTag = {
                            filterState = filterState.copy(
                                tags = if (it == null) emptySet() else setOf(it),
                            )
                        },
                    )
                    // Multi-select on the active quick-filter dimension must not fall back to highlighting 「全部」.
                    val multiCount = when (settings.quickFilterType) {
                        "status" -> filterState.statuses.size
                        "tag" -> filterState.tags.size
                        else -> filterState.categories.size
                    }
                    val effectiveTabIndex = if (multiCount > 1 && labels.size > 1) {
                        lastQuickTabIndex.takeIf { it in 1 until labels.size } ?: 1
                    } else {
                        selectedIdx.coerceIn(0, (labels.size - 1).coerceAtLeast(0))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.weight(1f)) {
                            ReedUnderlineTabs(
                                labels = labels,
                                selectedIndex = effectiveTabIndex,
                                onSelect = { i ->
                                    lastQuickTabIndex = i
                                    onSelectIdx(i)
                                },
                                fontSize = 16.sp,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .clickable { filterSheetOpen = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            ReedIcon(R.drawable.ic_r_chevron_down, Modifier.size(20.dp), Reed.primaryText)
                        }
                    }
                }

                // Active filter chips summary (multi-select removable chips).
                // A single quick-tab category is already highlighted by the
                // underline tab above — don't repeat it with a chip row.
                val onlyQuickFilterEcho = when (settings.quickFilterType) {
                    "category" -> filterState.categories.size == 1 && filterState.copy(categories = emptySet()).isEmpty
                    "status" -> filterState.statuses.size == 1 && filterState.copy(statuses = emptySet()).isEmpty
                    "tag" -> filterState.tags.size == 1 && filterState.copy(tags = emptySet()).isEmpty
                    else -> false
                }
                if (!filterState.isEmpty && !onlyQuickFilterEcho) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        filterState.categories.forEach { cat ->
                            ReedChip(label = "$cat ×", selected = true, onClick = {
                                filterState = filterState.copy(categories = filterState.categories - cat)
                            })
                        }
                        filterState.statuses.forEach { st ->
                            ReedChip(label = t(st.labelKey) + " ×", selected = true, onClick = {
                                filterState = filterState.copy(statuses = filterState.statuses - st)
                            })
                        }
                        filterState.tags.forEach { tag ->
                            ReedChip(label = "$tag ×", selected = true, onClick = {
                                filterState = filterState.copy(tags = filterState.tags - tag)
                            })
                        }
                        if (filterState.untaggedOnly) {
                            ReedChip(label = t("Untagged") + " ×", selected = true, onClick = {
                                filterState = filterState.copy(untaggedOnly = false)
                            })
                        }
                        filterState.authors.forEach { a ->
                            ReedChip(label = a.ifBlank { t("Unknown author") } + " ×", selected = true, onClick = {
                                filterState = filterState.copy(authors = filterState.authors - a)
                            })
                        }
                        filterState.formats.forEach { fmt ->
                            ReedChip(label = "$fmt ×", selected = true, onClick = {
                                filterState = filterState.copy(formats = filterState.formats - fmt)
                            })
                        }
                        filterState.ratings.forEach { r ->
                            val label = if (r == 0) t("Unrated") else t("{n} stars").replace("{n}", r.toString())
                            ReedChip(label = label + " ×", selected = true, onClick = {
                                filterState = filterState.copy(ratings = filterState.ratings - r)
                            })
                        }
                        if (filterState.favoritesOnly) {
                            ReedChip(label = t("Favorites") + " ×", selected = true, onClick = {
                                filterState = filterState.copy(favoritesOnly = false)
                            })
                        }
                        if (filterState.downloadState != "all" && filterState.downloadState.isNotBlank()) {
                            val dlLabel = when (filterState.downloadState) {
                                "downloaded" -> t("Downloaded")
                                "not_downloaded" -> t("Not downloaded")
                                else -> filterState.downloadState
                            }
                            ReedChip(label = dlLabel + " ×", selected = true, onClick = {
                                filterState = filterState.copy(downloadState = "all")
                            })
                        }
                        ReedChip(label = t("Clear filters"), selected = false, onClick = { filterState = ShelfFilterState() })
                    }
                }

                // Capsule search bar (rendered for both flat shelf and category drill-in)
                if (settings.alwaysShowSearch || searchOpen || query.isNotBlank()) {
                    ReedSearchBar(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = t("Search {count} books").replace("{count}", (if (filterState.isEmpty) books.size else filteredBooks.size).toString()),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                } else {
                    Row(Modifier.fillMaxWidth().padding(end = 12.dp), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { searchOpen = true }) {
                            ReedIcon(R.drawable.ic_r_search, Modifier.size(18.dp), Reed.secondaryText)
                            Spacer(Modifier.width(4.dp))
                            Text(t("Search"), color = Reed.secondaryText, fontSize = 14.sp)
                        }
                    }
                }
            }
            }

            if (frostedActive) {
                ReedDivider()
            }

            // ── Main content area ────────────────────────────────────────────
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    libraryLoading && books.isEmpty() -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = Reed.primary)
                        }
                    }
                    loadError != null && books.isEmpty() -> {
                        Column(
                            Modifier.fillMaxSize().padding(32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(loadError?.message.orEmpty(), color = Reed.secondaryText, textAlign = TextAlign.Center)
                            Spacer(Modifier.height(12.dp))
                            Button(onClick = { viewModel.retryLoad() }) { Text(t("Retry")) }
                        }
                    }
                    showOverview -> {
                        val openOverviewGroup: (ShelfCategoryGroup) -> Unit = { group ->
                            if (group.isSyntheticUncategorized) {
                                openedCategory = OpenedCategoryRoute(group.name, syntheticUngrouped = true)
                                filterState = filterState.copy(categories = emptySet())
                            } else {
                                openedCategory = OpenedCategoryRoute(group.name, syntheticUngrouped = false)
                            }
                        }
                        if (settings.layoutMode == "spine") {
                            // In 书脊 mode render category spine clusters with cream label bands
                            // instead of 2×2 cover-collage cards.
                            SpineCategoryWall(
                                groups = overviewCards,
                                settings = settings,
                                onOpenGroup = openOverviewGroup,
                                onRenameCategory = { renameCategoryTarget = it },
                                onDeleteCategory = { deleteCategoryTarget = it },
                                onMoveCategory = { name, up ->
                                    orgStore.moveCategory(name, up, categories.keys.toList())
                                },
                                state = spineOverviewListState,
                            )
                        } else {
                            CategoryOverviewGrid(
                                groups = overviewCards,
                                settings = settings,
                                gridState = overviewGridState,
                                onOpenGroup = openOverviewGroup,
                                onRenameCategory = { renameCategoryTarget = it },
                                onDeleteCategory = { deleteCategoryTarget = it },
                                onMoveCategory = { name, up ->
                                    orgStore.moveCategory(name, up, categories.keys.toList())
                                },
                                onCoverPick = { name, firstBookKey ->
                                    val keys = categories[name].orEmpty().toMutableList()
                                    if (firstBookKey in keys) {
                                        keys.remove(firstBookKey)
                                        keys.add(0, firstBookKey)
                                        viewModel.replaceShelves(LinkedHashMap(categories).apply { put(name, keys) })
                                    }
                                },
                                categories = categories,
                                orgStore = orgStore,
                            )
                        }
                    }
                    else -> {
                        val detailTitle = if (isUngroupedDetailOpen) t("Uncategorized") else activeCategoryDetail.orEmpty()
                        if (isUngroupedDetailOpen || activeCategoryDetail != null) {
                            // Title + count row for both quick-filter category tabs and category drill-in
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    detailTitle,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Reed.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    t("{count} books").replace("{count}", booksToShow.size.toString()),
                                    fontSize = 13.sp,
                                    color = Reed.secondaryText,
                                )
                            }
                        }
                        if (booksToShow.isEmpty()) {
                            EmptyShelfHint(hasAnyBooks = books.isNotEmpty(), onImport = { filesLauncher.launch(BookRules.libraryImportMimeTypes()) })
                        } else if (isNonCategoryGrouping) {
                            GroupedBooksSections(
                                sections = nonCategorySections,
                                groupMode = settings.groupMode,
                                settings = settings,
                                fractions = fractions,
                                orgTags = org.bookTags,
                                selection = selection,
                                onBookClick = ::handleBookClick,
                                onBookLongPress = ::handleBookLongPress,
                                onBookMore = { actionBookKey = it.key },
                                onSpineClick = ::handleSpineClick,
                                gridState = groupedGridState,
                                listState = groupedListState,
                            )
                        } else {
                            when (settings.layoutMode) {
                                "list" -> ShelfListView(
                                    books = booksToShow,
                                    settings = settings,
                                    fractions = fractions,
                                    orgTags = org.bookTags,
                                    selection = selection,
                                    onClick = ::handleBookClick,
                                    onLongPress = ::handleBookLongPress,
                                    onMore = { actionBookKey = it.key },
                                    state = listScrollState,
                                )
                                "flow" -> ShelfFlowView(
                                    books = booksToShow,
                                    settings = settings,
                                    fractions = fractions,
                                    selection = selection,
                                    onClick = ::handleBookClick,
                                    onLongPress = ::handleBookLongPress,
                                    onMore = { actionBookKey = it.key },
                                    state = flowScrollState,
                                )
                                "spine" -> SpineShelfView(
                                    books = booksToShow,
                                    settings = settings,
                                    onSpineClick = ::handleSpineClick,
                                    onSpineLongPress = { handleBookLongPress(it) },
                                    state = spineScrollState,
                                )
                                else -> ShelfGridView(
                                    books = booksToShow,
                                    settings = settings,
                                    fractions = fractions,
                                    selection = selection,
                                    onClick = ::handleBookClick,
                                    onLongPress = ::handleBookLongPress,
                                    onMore = { actionBookKey = it.key },
                                    state = gridScrollState,
                                    manualReorderEnabled = ShelfFilterLogic.isManualReorderAllowed(
                                        groupMode = settings.groupMode,
                                        flatList = openedCategory == null && selectedCategoryTab == null && !isNonCategoryGrouping,
                                        manualSort = shelf.sort.keys.firstOrNull()?.field == SortField.MANUAL,
                                        selectionMode = selection.active || selectionModeRequested,
                                    ),
                                    onMoveManual = { fromKey, targetKey -> viewModel.moveManual(fromKey, targetKey) },
                                )
                            }
                        }
                    }
                }

                // Floating recent reading shortcut
                if (settings.showRecentShortcut && !selection.active && !selectionModeRequested) {
                    val recentBook = remember(books, fractions, recentMillisMap) {
                        books.filter { (fractions[it.key] ?: 0.0) < 0.99 }
                            .maxByOrNull { recentMillisMap[it.key] ?: (ReaderProgressPrefs(context).updatedAtOf(it.key) ?: 0L) }
                    }
                    if (recentBook != null) {
                        Surface(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 16.dp)
                                .clip(RoundedCornerShape(28.dp))
                                .clickable { openBookForReading(recentBook.key) },
                            color = Reed.cardBg,
                            shadowElevation = 6.dp,
                            border = androidx.compose.foundation.BorderStroke(1.dp, Reed.cardBorder),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ReedCover(recentBook, Modifier.size(30.dp, 42.dp), cornerDp = 3)
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    recentBook.name.orEmpty(),
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 140.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(t("Continue"), color = Reed.primary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }

                SnackbarHost(hostState = snackbarHostState, modifier = Modifier.align(Alignment.BottomCenter))
            }
        }
    }

    // Reeden 「抽出预览」：抽出一本放大的封面立在书架前方，下方白色信息浮卡；不加黑遮罩。
    pulledBookKey?.let { pk ->
        val pulled = books.firstOrNull { it.key == pk }
        if (pulled != null) {
            val fraction = (fractions[pulled.key] ?: 0.0).coerceIn(0.0, 1.0)
            val authorLabel = pulled.author?.takeIf { it.isNotBlank() } ?: t("Unknown")
            val pctText = String.format(java.util.Locale.US, "%.2f%%", fraction * 100)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { pulledBookKey = null },
            ) {
                Column(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 28.dp, top = 96.dp),
                    horizontalAlignment = Alignment.Start,
                ) {
                    ReedCover(
                        book = pulled,
                        modifier = Modifier
                            .width(132.dp)
                            .aspectRatio(5f / 7f)
                            .shadow(8.dp, RoundedCornerShape(4.dp))
                            .clickable { pulledBookKey = null; openBookForReading(pulled.key) },
                        cornerDp = 3,
                        showSpineSheen = true,
                    )
                    Surface(
                        onClick = { pulledBookKey = null; openBookForReading(pulled.key) },
                        modifier = Modifier
                            .offset(x = 12.dp, y = (-6).dp)
                            .widthIn(min = 200.dp, max = 240.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = Reed.cardBg,
                        shadowElevation = 10.dp,
                        tonalElevation = 0.dp,
                    ) {
                        Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
                            Text(
                                pulled.name.orEmpty(),
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = Reed.primaryText,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "$authorLabel · ${t("Read to")} $pctText",
                                fontSize = 15.sp,
                                color = Reed.secondaryText,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(12.dp))
                            LinearProgressIndicator(
                                progress = { fraction.toFloat() },
                                modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                                color = Reed.primary,
                                trackColor = Reed.trackFill,
                            )
                        }
                    }
                }
            }
        }
    }

    // ── Sheets & dialogs ─────────────────────────────────────────────────────
    if (shelfSettingsOpen) {
        ShelfSettingsSheet(settings = settings, store = shelfStore, onDismiss = { shelfSettingsOpen = false })
    }

    if (showManualBookCreate) {
        val addedMsg = t("Added to shelf (paper books can record reading progress and time)")
        ManualBookCreateDialog(
            onDismiss = { showManualBookCreate = false },
            onCreate = { title, author, publisher, totalPages ->
                val row = BookEntity(
                    key = java.util.UUID.randomUUID().toString(),
                    name = title,
                    author = author.ifBlank { null },
                    publisher = publisher.ifBlank { null },
                    format = "physical",
                    path = "",
                    size = 0L,
                    page = totalPages.takeIf { it > 0 }?.toLong(),
                    createdAt = System.currentTimeMillis(),
                )
                showManualBookCreate = false
                scope.launch(Dispatchers.IO) {
                    runCatching {
                        com.koodoreader.core.data.KoodoDatabaseProvider.get(context).bookDao().upsert(row)
                    }
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, addedMsg, Toast.LENGTH_LONG).show()
                        hub.refresh()
                    }
                }
            },
        )
    }

    val bookFileNotFoundMsg = t("Book file not found")
    val shareActionTitle = t("Share")

    val actionBook = actionBookKey?.let { key -> books.firstOrNull { it.key == key } }
    if (actionBook != null) {
        ShelfBookActionSheet(
            book = actionBook,
            progressFraction = fractions[actionBook.key] ?: 0.0,
            categories = categories,
            activeCategory = activeCategoryDetail,
            onDismiss = { actionBookKey = null },
            onRead = ::openBookForReading,
            onOpenDetail = onOpenBookDetail,
            onSelectBook = { selectionModeRequested = true; viewModel.toggleSelection(it) },
            onEditMetadata = { metadataBookKey = it },
            onEditChapters = { editorBookKey = it },
            onTogglePin = { viewModel.togglePinned(it) },
            onToggleFavorite = { viewModel.toggleFavorite(it) },
            onSetPrivate = { key, p -> viewModel.setPrivate(key, p) },
            onTrash = { key ->
                val batch = viewModel.trashBooks(listOf(key))
                scope.launch {
                    val r = snackbarHostState.showSnackbar(movedToTrashText, undoText, duration = SnackbarDuration.Long)
                    if (r == SnackbarResult.ActionPerformed) viewModel.undoTrashBatch(batch) else viewModel.commitTrashBatch(batch)
                }
            },
            onExportBook = { book, share ->
                val src = resolveBookFileOnDisk(context, book)
                if (src == null || !src.isFile) {
                    Toast.makeText(context, bookFileNotFoundMsg, Toast.LENGTH_SHORT).show()
                } else {
                    val targetName = ShelfFilterLogic.exportFileName(
                        bookName = book.name,
                        bookKey = book.key,
                        format = book.format,
                        sourceFileName = src.name,
                    )
                    if (share) {
                        scope.launch(Dispatchers.IO) {
                            val dir = File(context.cacheDir, "data-export").apply { mkdirs() }
                            val target = File(dir, targetName)
                            val encrypted = BookCipher.isEncrypted(src) || src.name.endsWith(BookCipher.SUFFIX)
                            val writeOk = runCatching {
                                if (encrypted) {
                                    val plainBytes = BookCipher.decryptFile(src).getOrNull()
                                        ?: return@runCatching false
                                    target.writeBytes(plainBytes)
                                    true
                                } else {
                                    src.copyTo(target, overwrite = true)
                                    true
                                }
                            }.getOrDefault(false)
                            withContext(Dispatchers.Main) {
                                if (!writeOk) {
                                    Toast.makeText(context, exportFailedMsg, Toast.LENGTH_SHORT).show()
                                } else {
                                    runCatching {
                                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target)
                                        val intent = Intent(Intent.ACTION_SEND).apply {
                                            type = "application/octet-stream"
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(Intent.createChooser(intent, shareActionTitle))
                                    }.onFailure {
                                        Toast.makeText(context, exportFailedMsg, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        }
                    } else {
                        pendingExportBook = book
                        exportSaver.launch(targetName)
                    }
                }
            },
            onSetCategories = ::setCategoriesForBook,
            onRemoveFromCategory = { cat, key -> viewModel.removeFromShelf(cat, listOf(key)) },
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
            onDismiss = { metadataBookKey = null; metadataViewModel.reset() },
        )
    }
    LaunchedEffect(metadataState) {
        if (metadataState is BookMetadataUiState.Saved) {
            metadataBookKey = null
            metadataViewModel.reset()
        }
    }

    editorBookKey?.let { key ->
        val eb = books.firstOrNull { it.key == key }
        ChapterEditorDialog(
            bookKey = key,
            bookName = eb?.name.orEmpty(),
            booksDir = File(context.filesDir, "books"),
            onDismiss = { editorBookKey = null },
            viewModel = viewModel,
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
            onDismiss = { aiOrganizeOpen = false; viewModel.dismissAiOrganize() },
        )
    }

    if (showWifiTransfer) {
        val wifiViewModel: WifiTransferViewModel = viewModel()
        val wifiState by wifiViewModel.state.collectAsStateWithLifecycle()
        WifiTransferSheet(
            state = wifiState,
            onStart = { wifiViewModel.start() },
            onStop = { wifiViewModel.stop() },
            onDismiss = { showWifiTransfer = false; wifiViewModel.stop() },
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

    if (searchHelpOpen) {
        AlertDialog(
            onDismissRequest = { searchHelpOpen = false },
            title = { Text(t("Search syntax")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("author:herbert · title:=dune · format:epub", fontSize = 13.sp, color = Reed.secondaryText)
                    Text(t("Fields: title, author, format, publisher, description"), fontSize = 13.sp)
                }
            },
            confirmButton = { TextButton(onClick = { searchHelpOpen = false }) { Text(t("Confirm")) } },
        )
    }

    if (newCategoryDialogOpen) {
        ShelfTextInputDialog(
            title = t("New category"),
            label = t("Category name"),
            onConfirm = { name ->
                if (name.isNotEmpty()) {
                    viewModel.createShelf(name)
                    viewModel.setActiveShelf(null)
                    orgStore.setCategoryOrder((org.categoryOrder + name).distinct())
                }
                newCategoryDialogOpen = false
            },
            onDismiss = { newCategoryDialogOpen = false },
        )
    }

    renameCategoryTarget?.let { target ->
        ShelfTextInputDialog(
            title = t("Rename category"),
            label = t("Category name"),
            initial = target,
            onConfirm = { newName ->
                val cleanName = newName.trim()
                if (cleanName.isNotEmpty() && cleanName != target) {
                    val renamed: Boolean = viewModel.renameShelf(target, cleanName)
                    if (renamed) {
                        val newOrder = org.categoryOrder.map { if (it == target) cleanName else it }.distinct()
                        orgStore.setCategoryOrder(newOrder)
                        if (openedRealCategoryName == target) {
                            openedCategory = OpenedCategoryRoute(cleanName, syntheticUngrouped = false)
                        }
                        if (target in filterState.categories) {
                            filterState = filterState.copy(categories = (filterState.categories - target) + cleanName)
                        }
                    }
                }
                renameCategoryTarget = null
            },
            onDismiss = { renameCategoryTarget = null },
        )
    }

    deleteCategoryTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteCategoryTarget = null },
            title = { Text(t("Delete category")) },
            text = { Text(t("Delete this category? Books stay in your library.")) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteShelf(target)
                    orgStore.setCategoryOrder(org.categoryOrder - target)
                    if (openedRealCategoryName == target) openedCategory = null
                    if (target in filterState.categories) {
                        filterState = filterState.copy(categories = filterState.categories - target)
                    }
                    deleteCategoryTarget = null
                }) { Text(t("Delete"), color = Reed.danger) }
            },
            dismissButton = { TextButton(onClick = { deleteCategoryTarget = null }) { Text(t("Cancel")) } },
        )
    }

    if (moveFolderDialogOpen) {
        var folderName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { moveFolderDialogOpen = false },
            title = { Text(t("Move to folder")) },
            text = {
                OutlinedTextField(value = folderName, onValueChange = { folderName = it }, singleLine = true, label = { Text(t("Folder")) })
            },
            confirmButton = {
                TextButton(onClick = {
                    val clean = folderName.trim().trim('/', '\\')
                    val singleKey = moveFolderForSingleKey
                    if (clean.isNotEmpty() && !clean.contains("..")) {
                        if (singleKey != null) {
                            // Move single book by selecting exactly it (never sweeping along prior multi-select).
                            viewModel.selectVisibleKeys(setOf(singleKey))
                        }
                        viewModel.moveSelectedTo(File(File(context.filesDir, "books"), clean))
                        selectionModeRequested = false
                    }
                    moveFolderDialogOpen = false
                }) { Text(t("Confirm")) }
            },
            dismissButton = { TextButton(onClick = { moveFolderDialogOpen = false }) { Text(t("Cancel")) } },
        )
    }

    if (batchTagDialogOpen) {
        ShelfTextInputDialog(
            title = t("Add tag to selected"),
            label = t("Tag name"),
            onConfirm = { tag ->
                val clean = tag.trim().removePrefix("#").trim()
                if (clean.isNotEmpty()) {
                    if (BookOrgStore.isReservedTagName(clean)) {
                        Toast.makeText(context, tagReservedMsg, Toast.LENGTH_SHORT).show()
                    } else {
                        orgStore.addTagToBooks(selection.selected, clean)
                    }
                }
                batchTagDialogOpen = false
            },
            onDismiss = { batchTagDialogOpen = false },
        )
    }

    if (batchCategoryDialogOpen) {
        var newCat by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { batchCategoryDialogOpen = false },
            title = { Text(t("Add to category")) },
            text = {
                Column {
                    categories.keys.forEach { cat ->
                        ReedListOptionRow(label = cat) {
                            selection.selected.forEach { key -> viewModel.addToShelf(cat, key) }
                            batchCategoryDialogOpen = false
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = newCat, onValueChange = { newCat = it }, singleLine = true, placeholder = { Text(t("New category")) }, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            if (newCat.trim().isNotEmpty()) {
                                selection.selected.forEach { key -> viewModel.addToShelf(newCat.trim(), key) }
                            }
                            batchCategoryDialogOpen = false
                        }) { Text(t("Add")) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { batchCategoryDialogOpen = false }) { Text(t("Cancel")) } },
        )
    }

    if (batchStatusDialogOpen) {
        AlertDialog(
            onDismissRequest = { batchStatusDialogOpen = false },
            title = { Text(t("Mark as...")) },
            text = {
                Column {
                    ShelfBookStatus.entries.forEach { st ->
                        ReedListOptionRow(label = t(st.labelKey)) {
                            orgStore.setReadingStatusForBooks(selection.selected, st)
                            batchStatusDialogOpen = false
                        }
                    }
                    ReedListOptionRow(label = t("Auto (from progress)")) {
                        orgStore.setReadingStatusForBooks(selection.selected, null)
                        batchStatusDialogOpen = false
                    }
                }
            },
            confirmButton = { TextButton(onClick = { batchStatusDialogOpen = false }) { Text(t("Cancel")) } },
        )
    }

    if (filterSheetOpen) {
        ShelfFilterSheet(
            books = books,
            categories = categories,
            settings = settings,
            shelfStore = shelfStore,
            org = org,
            fractions = fractions,
            state = filterState,
            onStateChange = { filterState = it },
            isDownloaded = { it.key in downloadedKeys },
            onDismiss = { filterSheetOpen = false },
        )
    }
}

private data class OpenedCategoryRoute(val name: String, val syntheticUngrouped: Boolean = false)

@Composable
private fun groupModeMenuItem(
    label: String,
    selected: Boolean,
    mode: String,
    store: ShelfSettingsStore,
    onAfterSelect: () -> Unit = {},
): ReedMenuItem =
    ReedMenuItem(
        label = label,
        onClick = {
            store.update { it.copy(groupMode = mode) }
            onAfterSelect()
        },
        checked = selected,
    )

@Composable
private fun ReedListOptionRow(label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 12.dp),
    ) {
        Text(label, fontSize = 16.sp, color = Reed.primaryText)
    }
}

@Composable
private fun quickFilterTabs(
    settings: ShelfSettings,
    categories: Map<String, List<String>>,
    org: com.koodoreader.reader.shell.org.BookOrgSnapshot,
    selectedCategoryTab: String?,
    selectedStatus: ShelfBookStatus?,
    selectedTag: String?,
    onSelectCategory: (String?) -> Unit,
    onSelectStatus: (ShelfBookStatus?) -> Unit,
    onSelectTag: (String?) -> Unit,
): Triple<List<String>, Int, (Int) -> Unit> {
    return when (settings.quickFilterType) {
        "status" -> {
            val statuses = listOf<ShelfBookStatus?>(null) + ShelfBookStatus.entries.toList()
            val labels = statuses.map { it?.let { s -> t(s.labelKey) } ?: t("All") }
            val idx = statuses.indexOf(selectedStatus).coerceAtLeast(0)
            Triple(labels, idx) { i -> onSelectStatus(statuses[i]) }
        }
        "tag" -> {
            val tags = listOf<String?>(null) + BookOrgLogic.sortedUserTags(org).map { it.first }
            val labels = tags.map { it ?: t("All") }
            val idx = tags.indexOf(selectedTag).coerceAtLeast(0)
            Triple(labels, idx) { i -> onSelectTag(tags[i]) }
        }
        else -> {
            val cats = listOf<String?>(null) + BookOrgLogic.orderedCategoryNames(categories, org, includeEmpty = true).map { it.first }
            val labels = cats.map { it ?: t("All") }
            val idx = cats.indexOf(selectedCategoryTab).coerceAtLeast(0)
            Triple(labels, idx) { i -> onSelectCategory(cats[i]) }
        }
    }
}

// ── Category overview cards (2×2 cover collage) ──────────────────────────────

@Composable
private fun CategoryOverviewGrid(
    groups: List<ShelfCategoryGroup>,
    settings: ShelfSettings,
    onOpenGroup: (ShelfCategoryGroup) -> Unit,
    onRenameCategory: (String) -> Unit,
    onDeleteCategory: (String) -> Unit,
    onMoveCategory: (String, Boolean) -> Unit,
    onCoverPick: (String, String) -> Unit,
    categories: Map<String, List<String>>,
    orgStore: BookOrgStore,
    gridState: LazyGridState = rememberLazyGridState(),
) {
    if (groups.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
                Text(t("No categories yet"), fontSize = 18.sp, fontWeight = FontWeight.Medium, color = Reed.primaryText)
                Spacer(Modifier.height(8.dp))
                Text(t("Add categories from the ⋯ menu, or switch to flat view."), fontSize = 14.sp, color = Reed.secondaryText, textAlign = TextAlign.Center)
            }
        }
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        state = gridState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(groups, key = { group -> ShelfFilterLogic.categoryGroupLazyKey(group) }) { group ->
            var menuOpen by remember { mutableStateOf(false) }
            var coverPickOpen by remember { mutableStateOf(false) }
            ReedCard(onClick = { onOpenGroup(group) }) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 10.dp, top = 10.dp)
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Reed.chipFill),
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            for (i in 0..1) CoverCell(group.books.getOrNull(i), settings, Modifier.weight(1f).aspectRatio(1f))
                        }
                        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            for (i in 2..3) CoverCell(group.books.getOrNull(i), settings, Modifier.weight(1f).aspectRatio(1f))
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = group.name,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium,
                    color = Reed.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 4.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = t("{count} books in group").replace("{count}", group.count.toString()),
                        fontSize = 14.sp,
                        color = Reed.secondaryText,
                    )
                    Spacer(Modifier.weight(1f))
                    if (!group.isSyntheticUncategorized) {
                        Box {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .clickable { menuOpen = true },
                                contentAlignment = Alignment.Center,
                            ) {
                                ReedIcon(R.drawable.ic_r_more_h, Modifier.size(22.dp), Reed.primaryText)
                            }
                            ReedPopupMenu(
                                expanded = menuOpen,
                                onDismiss = { menuOpen = false },
                                anchorTopOffsetDp = 26,
                                items = listOf(
                                    ReedMenuItem(t("Edit category"), { onRenameCategory(group.name) }, icon = R.drawable.ic_r_edit),
                                    ReedMenuItem(t("Category cover"), { coverPickOpen = true }, icon = R.drawable.ic_r_image, chevron = true),
                                    ReedMenuItem(t("Move category up"), { onMoveCategory(group.name, true) }, icon = R.drawable.ic_r_chevron_up, dividerBefore = true),
                                    ReedMenuItem(t("Move category down"), { onMoveCategory(group.name, false) }, icon = R.drawable.ic_r_chevron_down),
                                    ReedMenuItem(t("Delete"), { onDeleteCategory(group.name) }, icon = R.drawable.ic_r_trash, danger = true, dividerBefore = true),
                                ),
                            )
                        }
                    }
                }
            }
            if (coverPickOpen) {
                AlertDialog(
                    onDismissRequest = { coverPickOpen = false },
                    title = { Text(t("Choose category cover")) },
                    text = {
                        LazyVerticalGrid(columns = GridCells.Fixed(3), modifier = Modifier.heightIn(max = 320.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(group.books, key = { it.key }) { b ->
                                ReedCover(b, Modifier.fillMaxWidth().aspectRatio(3f / 4f).clickable {
                                    onCoverPick(group.name, b.key)
                                    coverPickOpen = false
                                }, cornerDp = 4)
                            }
                        }
                    },
                    confirmButton = { TextButton(onClick = { coverPickOpen = false }) { Text(t("Cancel")) } },
                )
            }
        }
    }
}

// ── Grid / Flow / List / Spine views ─────────────────────────────────────────

@Composable
private fun BookSelectionRing(selected: Boolean, content: @Composable () -> Unit) {
    Box {
        content()
        if (selected) {
            Box(
                Modifier
                    .size(24.dp)
                    .align(Alignment.TopStart)
                    .offset(6.dp, 6.dp)
                    .background(Reed.primary, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                ReedIcon(R.drawable.ic_r_check, Modifier.size(15.dp), Color.White)
            }
        }
    }
}

@Composable
private fun CoverCell(book: BookEntity?, settings: ShelfSettings, modifier: Modifier) {
    if (book != null) {
        ReedCover(
            book = book,
            modifier = modifier,
            cornerDp = 4,
            showSpineSheen = settings.coverSpineSheen, contentScale = if (settings.coverFit) ContentScale.Fit else ContentScale.Crop,
        )
    } else {
        Box(modifier.background(Reed.chipFill))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShelfGridView(
    books: List<BookEntity>,
    settings: ShelfSettings,
    fractions: Map<String, Double>,
    selection: com.koodoreader.reader.shell.LibrarySelection,
    onClick: (BookEntity) -> Unit,
    onLongPress: (BookEntity) -> Unit,
    onMore: (BookEntity) -> Unit,
    state: LazyGridState = rememberLazyGridState(),
    manualReorderEnabled: Boolean = false,
    onMoveManual: (String, String) -> Unit = { _, _ -> },
) {
    var gridRootOffset by remember { mutableStateOf(Offset.Zero) }
    LazyVerticalGrid(
        columns = if (settings.adaptiveColumns) GridCells.Adaptive(106.dp) else GridCells.Fixed(settings.gridColumns),
        state = state,
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { gridRootOffset = it.localToRoot(Offset.Zero) },
        contentPadding = PaddingValues(horizontal = settings.horizontalMarginDp.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(settings.columnSpacingDp.dp),
        verticalArrangement = Arrangement.spacedBy(settings.rowSpacingDp.dp),
    ) {
        items(books, key = { it.key }) { book ->
            ShelfGridItem(
                book = book,
                settings = settings,
                fractions = fractions,
                isSelected = book.key in selection.selected,
                onClick = onClick,
                onLongPress = onLongPress,
                onMore = onMore,
                manualReorderEnabled = manualReorderEnabled,
                gridRootOffset = { gridRootOffset },
                gridState = state,
                onMoveManual = onMoveManual,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShelfGridItem(
    book: BookEntity,
    settings: ShelfSettings,
    fractions: Map<String, Double>,
    isSelected: Boolean,
    onClick: (BookEntity) -> Unit,
    onLongPress: (BookEntity) -> Unit,
    onMore: (BookEntity) -> Unit,
    manualReorderEnabled: Boolean = false,
    gridRootOffset: () -> Offset = { Offset.Zero },
    gridState: LazyGridState? = null,
    onMoveManual: (String, String) -> Unit = { _, _ -> },
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(settings.coverCornerDp.dp + 4.dp))
            .then(if (isSelected) Modifier.border(2.dp, Reed.primary, RoundedCornerShape(settings.coverCornerDp.dp + 4.dp)) else Modifier)
            .combinedClickable(onClick = { onClick(book) }, onLongClick = { onLongPress(book) })
            .padding(4.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(settings.aspectRatioFloat)) {
            ReedCover(
                book = book,
                modifier = Modifier.fillMaxSize(),
                cornerDp = settings.coverCornerDp,
                showSpineSheen = settings.coverSpineSheen, contentScale = if (settings.coverFit) ContentScale.Fit else ContentScale.Crop,
            )
            if (isSelected) {
                Box(
                    Modifier.align(Alignment.TopStart).offset(5.dp, 5.dp).size(22.dp)
                        .background(Reed.primary, CircleShape),
                    contentAlignment = Alignment.Center,
                ) { ReedIcon(R.drawable.ic_r_check, Modifier.size(14.dp), Color.White) }
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(28.dp)
                    .background(Reed.cardBg.copy(alpha = 0.88f), CircleShape)
                    .clickable { onMore(book) },
                contentAlignment = Alignment.Center,
            ) {
                ReedIcon(R.drawable.ic_r_more_h, Modifier.size(18.dp), Reed.primaryText)
            }
            if (manualReorderEnabled) {
                // Drag handle in manual order mode: reorders via moveManual without
                // stealing long-press menu / multi-select gestures on the card itself.
                var handleRootOffset by remember { mutableStateOf(Offset.Zero) }
                var dragging by remember { mutableStateOf(false) }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Reed.cardBg.copy(alpha = 0.92f))
                        .onGloballyPositioned { handleRootOffset = it.localToRoot(Offset.Zero) }
                        .graphicsLayer { alpha = if (dragging) 0.55f else 1f }
                        .pointerInput(book.key, gridState) {
                            detectDragGestures(
                                onDragStart = { dragging = true },
                                onDragEnd = { dragging = false },
                                onDragCancel = { dragging = false },
                            ) { change, _ ->
                                change.consume()
                                val gs = gridState ?: return@detectDragGestures
                                val handlePos = handleRootOffset
                                val gridPos = gridRootOffset()
                                val px = handlePos.x - gridPos.x + change.position.x
                                val py = handlePos.y - gridPos.y + change.position.y
                                val bounds = gs.layoutInfo.visibleItemsInfo.mapNotNull { info ->
                                    val k = info.key as? String ?: return@mapNotNull null
                                    ShelfFilterLogic.GridItemBounds(
                                        key = k,
                                        left = info.offset.x.toFloat(),
                                        top = info.offset.y.toFloat(),
                                        width = info.size.width.toFloat(),
                                        height = info.size.height.toFloat(),
                                    )
                                }
                                val targetKey = ShelfFilterLogic.gridKeyAt(bounds, px, py)
                                if (targetKey != null && targetKey != book.key) {
                                    onMoveManual(book.key, targetKey)
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("⠿", fontSize = 16.sp, color = Reed.primaryText, maxLines = 1)
                }
            }
        }
        if (!settings.showCoversOnly) {
            Spacer(Modifier.height(6.dp))
            Text(
                book.name.orEmpty(),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = Reed.primaryText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 17.sp,
            )
            if (settings.showAuthorInGrid && !book.author.isNullOrBlank()) {
                Text(book.author.orEmpty(), fontSize = 11.sp, color = Reed.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (settings.showProgressBar) {
                val f = (fractions[book.key] ?: 0.0).toFloat().coerceIn(0f, 1f)
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { f },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = Reed.primary,
                    trackColor = Reed.trackFill,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShelfFlowView(
    books: List<BookEntity>,
    settings: ShelfSettings,
    fractions: Map<String, Double>,
    selection: com.koodoreader.reader.shell.LibrarySelection,
    onClick: (BookEntity) -> Unit,
    onLongPress: (BookEntity) -> Unit,
    onMore: (BookEntity) -> Unit,
    state: LazyStaggeredGridState = rememberLazyStaggeredGridState(),
) {
    LazyVerticalStaggeredGrid(
        columns = if (settings.adaptiveColumns) StaggeredGridCells.Adaptive(118.dp) else StaggeredGridCells.Fixed(settings.gridColumns.coerceIn(2, 4)),
        state = state,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = settings.horizontalMarginDp.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(settings.columnSpacingDp.dp),
        verticalItemSpacing = settings.rowSpacingDp.dp,
    ) {
        items(books, key = { it.key }) { book ->
            val isSelected = book.key in selection.selected
            ReedCard(
                modifier = Modifier
                    .then(if (isSelected) Modifier.border(2.dp, Reed.primary, RoundedCornerShape(Reed.cardRadius)) else Modifier),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .combinedClickable(onClick = { onClick(book) }, onLongClick = { onLongPress(book) })
                        .padding(10.dp),
                ) {
                    Box(Modifier.fillMaxWidth().aspectRatio(settings.aspectRatioFloat)) {
                        ReedCover(book, Modifier.fillMaxSize(), cornerDp = settings.coverCornerDp, showSpineSheen = settings.coverSpineSheen, contentScale = if (settings.coverFit) ContentScale.Fit else ContentScale.Crop)
                        if (isSelected) {
                            Box(
                                Modifier.align(Alignment.TopStart).offset(4.dp, 4.dp).size(22.dp)
                                    .background(Reed.primary, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) { ReedIcon(R.drawable.ic_r_check, Modifier.size(14.dp), Color.White) }
                        }
                        if (settings.showCoversOnly) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(4.dp)
                                    .size(28.dp)
                                    .background(Reed.cardBg.copy(alpha = 0.88f), CircleShape)
                                    .clickable { onMore(book) },
                                contentAlignment = Alignment.Center,
                            ) {
                                ReedIcon(R.drawable.ic_r_more_h, Modifier.size(18.dp), Reed.primaryText)
                            }
                        }
                    }
                    if (!settings.showCoversOnly) {
                        Spacer(Modifier.height(8.dp))
                        Text(book.name.orEmpty(), fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, color = Reed.primaryText)
                        if (settings.showAuthorInGrid && !book.author.isNullOrBlank()) {
                            Text(book.author.orEmpty(), fontSize = 12.sp, color = Reed.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (!book.description.isNullOrBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(book.description.orEmpty(), fontSize = 11.sp, color = Reed.secondaryText, maxLines = 4, overflow = TextOverflow.Ellipsis, lineHeight = 16.sp)
                        }
                        if (settings.showProgressBar) {
                            val f = (fractions[book.key] ?: 0.0).toFloat().coerceIn(0f, 1f)
                            Spacer(Modifier.height(6.dp))
                            LinearProgressIndicator(
                                progress = { f },
                                modifier = Modifier.fillMaxWidth().height(2.dp),
                                color = Reed.primary,
                                trackColor = Reed.trackFill,
                            )
                        }
                        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (settings.showProgressBar) {
                                Text(
                                    "${((fractions[book.key] ?: 0.0) * 100).toInt()}%",
                                    fontSize = 11.sp,
                                    color = Reed.primary,
                                    modifier = Modifier.weight(1f),
                                )
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                            Text(
                                t("More"),
                                fontSize = 12.sp,
                                color = Reed.secondaryText,
                                modifier = Modifier.clickable { onMore(book) }.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun ShelfListView(
    books: List<BookEntity>,
    settings: ShelfSettings,
    fractions: Map<String, Double>,
    orgTags: Map<String, List<String>>,
    selection: com.koodoreader.reader.shell.LibrarySelection,
    onClick: (BookEntity) -> Unit,
    onLongPress: (BookEntity) -> Unit,
    onMore: (BookEntity) -> Unit,
    state: LazyListState = rememberLazyListState(),
) {
    LazyColumn(
        state = state,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = settings.horizontalMarginDp.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(settings.rowSpacingDp.dp),
    ) {
        items(books, key = { it.key }) { book ->
            ShelfListRowItem(
                book = book,
                settings = settings,
                fractions = fractions,
                orgTags = orgTags,
                isSelected = book.key in selection.selected,
                onClick = onClick,
                onLongPress = onLongPress,
                onMore = onMore,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun ShelfListRowItem(
    book: BookEntity,
    settings: ShelfSettings,
    fractions: Map<String, Double>,
    orgTags: Map<String, List<String>>,
    isSelected: Boolean,
    onClick: (BookEntity) -> Unit,
    onLongPress: (BookEntity) -> Unit,
    onMore: (BookEntity) -> Unit,
) {
    ReedCard(
        modifier = Modifier.then(
            if (isSelected) Modifier.border(1.6.dp, Reed.primary, RoundedCornerShape(Reed.cardRadius)) else Modifier,
        ),
    ) {
        Row(
            modifier = Modifier
                .combinedClickable(onClick = { onClick(book) }, onLongClick = { onLongPress(book) })
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReedCover(
                book = book,
                modifier = Modifier.width(62.dp).aspectRatio(settings.aspectRatioFloat),
                cornerDp = settings.coverCornerDp,
                showSpineSheen = settings.coverSpineSheen, contentScale = if (settings.coverFit) ContentScale.Fit else ContentScale.Crop,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(book.name.orEmpty(), fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Reed.primaryText, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!settings.showCoversOnly) {
                    if (!book.author.isNullOrBlank()) {
                        Text(book.author.orEmpty(), fontSize = 13.sp, color = Reed.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                    }
                    Text(
                        "${book.format.orEmpty().uppercase()} · ${String.format(java.util.Locale.US, "%.1f", (fractions[book.key] ?: 0.0) * 100)}%",
                        fontSize = 12.sp,
                        color = Reed.secondaryText,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    if (settings.showProgressBar) {
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { (fractions[book.key] ?: 0.0).toFloat().coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(0.85f).height(3.dp).clip(RoundedCornerShape(2.dp)),
                            color = Reed.primary,
                            trackColor = Reed.trackFill,
                        )
                    }
                    if (settings.showTagsInList) {
                        val tags = orgTags[book.key].orEmpty()
                        if (tags.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 6.dp)) {
                                tags.take(4).forEach { tag ->
                                    Surface(color = Reed.chipFill, shape = RoundedCornerShape(4.dp)) {
                                        Text(tag, fontSize = 11.sp, color = Reed.primary, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Box(
                modifier = Modifier.size(38.dp).clip(CircleShape).clickable { onMore(book) },
                contentAlignment = Alignment.Center,
            ) {
                ReedIcon(R.drawable.ic_r_more_h, Modifier.size(22.dp), Reed.primaryText)
            }
        }
    }
}

// ShelfSpineView and SpineBookCard live in SpineShelfView.kt (internal, same package).

// ── Non-category grouped sections (groupMode = status / tag / author) ─────────

@Composable
private fun GroupSectionHeader(title: String, count: Int) {
    if (title.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = Reed.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = count.toString(),
                fontSize = 14.sp,
                color = Reed.secondaryText,
            )
        }
        ReedDivider()
    }
}

@Composable
private fun GroupedBooksSections(
    sections: List<Pair<String, List<BookEntity>>>,
    groupMode: String,
    settings: ShelfSettings,
    fractions: Map<String, Double>,
    orgTags: Map<String, List<String>>,
    selection: com.koodoreader.reader.shell.LibrarySelection,
    onBookClick: (BookEntity) -> Unit,
    onBookLongPress: (BookEntity) -> Unit,
    onBookMore: (BookEntity) -> Unit,
    onSpineClick: (BookEntity) -> Unit,
    gridState: LazyGridState,
    listState: LazyListState,
) {
    val isStatusGroup = groupMode == "status"
    // status groups carry labelKey (e.g. "Unread") and must be translated via t(...).
    val resolvedSections = sections.map { (rawTitle, list) ->
        Pair(if (isStatusGroup) t(rawTitle) else rawTitle, list)
    }

    when (settings.layoutMode) {
        "list" -> {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = settings.horizontalMarginDp.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(settings.rowSpacingDp.dp),
            ) {
                resolvedSections.forEachIndexed { index, (title, list) ->
                    if (title.isNotEmpty()) {
                        item(key = "group-header-$index") {
                            GroupSectionHeader(title = title, count = list.size)
                        }
                    }
                    items(list, key = { book -> "group-$index-book-${book.key}" }) { book ->
                        ShelfListRowItem(
                            book = book,
                            settings = settings,
                            fractions = fractions,
                            orgTags = orgTags,
                            isSelected = book.key in selection.selected,
                            onClick = onBookClick,
                            onLongPress = onBookLongPress,
                            onMore = onBookMore,
                        )
                    }
                }
            }
        }
        "spine" -> {
            SpineShelfSectionsView(
                sections = resolvedSections,
                settings = settings,
                onSpineClick = onSpineClick,
                onSpineLongPress = onBookLongPress,
            )
        }
        else -> {
            LazyVerticalGrid(
                columns = if (settings.adaptiveColumns) {
                    GridCells.Adaptive(if (settings.layoutMode == "flow") 118.dp else 106.dp)
                } else {
                    GridCells.Fixed(
                        if (settings.layoutMode == "flow") settings.gridColumns.coerceIn(2, 4)
                        else settings.gridColumns.coerceIn(2, 6),
                    )
                },
                state = gridState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = settings.horizontalMarginDp.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(settings.columnSpacingDp.dp),
                verticalArrangement = Arrangement.spacedBy(settings.rowSpacingDp.dp),
            ) {
                resolvedSections.forEachIndexed { index, (title, list) ->
                    if (title.isNotEmpty()) {
                        item(key = "group-header-$index", span = { GridItemSpan(maxLineSpan) }) {
                            GroupSectionHeader(title = title, count = list.size)
                        }
                    }
                    items(list, key = { book -> "group-$index-book-${book.key}" }) { book ->
                        ShelfGridItem(
                            book = book,
                            settings = settings,
                            fractions = fractions,
                            isSelected = book.key in selection.selected,
                            onClick = onBookClick,
                            onLongPress = onBookLongPress,
                            onMore = onBookMore,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyShelfHint(hasAnyBooks: Boolean, onImport: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
            Text(
                if (hasAnyBooks) t("No books match the current filter") else t("Your shelf is empty"),
                fontSize = 17.sp,
                color = Reed.primaryText,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                if (hasAnyBooks) t("Clear filters or try another keyword.") else t("Import EPUB, PDF, MOBI and TXT books to start reading."),
                fontSize = 14.sp,
                color = Reed.secondaryText,
                textAlign = TextAlign.Center,
            )
            if (!hasAnyBooks) {
                Spacer(Modifier.height(18.dp))
                Button(onClick = onImport, colors = ButtonDefaults.buttonColors(containerColor = Reed.primary)) {
                    Text(t("Import books"))
                }
            }
        }
    }
}

private fun isBookDownloaded(context: android.content.Context, book: BookEntity): Boolean =
    resolveBookFileOnDisk(context, book)?.isFile == true

private fun resolveBookFileOnDisk(context: android.content.Context, book: BookEntity): File? =
    ReaderFiles.resolveBookFile(
        booksDir = File(context.filesDir, "books"),
        bookKey = book.key,
        format = book.format,
        recordedPath = book.path,
    )
