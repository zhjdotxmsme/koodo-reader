package com.koodoreader.reader.shell

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.koodoreader.reader.epubhost.NativeEpubScreen
import com.koodoreader.reader.translate.TranslateSettingsRoute
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.koodoreader.reader.shell.home.ReedenHomeScreen
import com.koodoreader.reader.shell.mine.AuthorManageScreen
import com.koodoreader.reader.shell.mine.BooklistBooksScreen
import com.koodoreader.reader.shell.mine.BooklistManageScreen
import com.koodoreader.reader.shell.mine.CategoryBooksScreen
import com.koodoreader.reader.shell.mine.CategoryManageScreen
import com.koodoreader.reader.shell.mine.FontManageScreen
import com.koodoreader.reader.shell.mine.HelpCenterScreen
import com.koodoreader.reader.shell.mine.PrivacySettingsScreen
import com.koodoreader.reader.shell.mine.ReedenBookDetailScreen
import com.koodoreader.reader.shell.mine.ReedenMineScreen
import com.koodoreader.reader.shell.mine.StorageManageScreen
import com.koodoreader.reader.shell.mine.TagBooksScreen
import com.koodoreader.reader.shell.mine.TagManageScreen
import com.koodoreader.reader.shell.mine.ThemePaletteScreen
import com.koodoreader.reader.shell.notes.BookNotesScreen
import com.koodoreader.reader.shell.notes.BookReviewsScreen
import com.koodoreader.reader.shell.notes.ReedenNotesScreen
import com.koodoreader.reader.shell.shelf.ReedenLibraryScreen
import com.koodoreader.reader.shell.stats.AchievementsScreen
import com.koodoreader.reader.shell.stats.AnnualReportScreen
import com.koodoreader.reader.shell.stats.GoalRecordsScreen
import com.koodoreader.reader.shell.stats.MyReadingScreen
import com.koodoreader.reader.shell.stats.ReedenStatsScreen

/**
 * Route table of the native shell (Reeden five-tab layout).
 *
 * Route strings and ownership / bottom-bar predicates live in [ShellNav] as
 * pure unit-tested functions; this file only mounts composables.
 */
@Composable
fun ShellNavHost(
    navController: NavHostController,
    assets: ReaderAssetHost = ReaderAssetHost.NONE,
    initialBookKey: String? = null,
    modifier: Modifier = Modifier,
) {
    val jumpToAnnotation: (String, String?) -> Unit = { bookKey, cfi ->
        val route = if (cfi.isNullOrBlank()) ShellNav.reader(bookKey) else ShellNav.readerWithCfi(bookKey, cfi)
        navController.navigate(route)
    }

    NavHost(
        navController = navController,
        startDestination = ShellTab.START.route,
        modifier = modifier,
    ) {
        composable(ShellNav.LIBRARY) {
            ReedenLibraryScreen(
                onOpenBook = { key -> navController.navigate(ShellNav.reader(key)) },
                onOpenBookDetail = { key -> navController.navigate(ShellNav.bookDetail(key)) },
                onOpenTagManage = { navController.navigate(ShellNav.TAG_MANAGE) },
                onOpenCategoryManage = { navController.navigate(ShellNav.CATEGORY_MANAGE) },
                onOpenTrash = { navController.navigate(ShellNav.TRASH) },
                onOpenBackup = { navController.navigate(ShellNav.BACKUP) },
            )
        }

        composable(ShellNav.STATS) {
            ReedenStatsScreen(
                onOpenMyReading = { navController.navigate(ShellNav.MY_READING) },
                onOpenGoalRecords = { navController.navigate(ShellNav.GOAL_RECORDS) },
                onOpenAchievements = { navController.navigate(ShellNav.ACHIEVEMENTS) },
                onOpenAnnualReport = { navController.navigate(ShellNav.ANNUAL_REPORT) },
                onOpenBackup = { navController.navigate(ShellNav.BACKUP) },
                onOpenBook = { key -> navController.navigate(ShellNav.reader(key)) },
                onOpenClassicStats = { navController.navigate(ShellNav.STATS_CLASSIC) },
                onOpenTagBooks = { tag -> navController.navigate(ShellNav.tagBooks(tag)) },
            )
        }

        composable(ShellNav.HOME) {
            ReedenHomeScreen(
                onOpenBook = { key -> navController.navigate(ShellNav.reader(key)) },
                onSwitchTab = { tab -> navController.switchToTab(tab) },
                onOpenGoalRecords = { navController.navigate(ShellNav.GOAL_RECORDS) },
                onOpenAchievements = { navController.navigate(ShellNav.ACHIEVEMENTS) },
                onOpenAnnualReport = { navController.navigate(ShellNav.ANNUAL_REPORT) },
                onOpenTags = { navController.navigate(ShellNav.TAG_MANAGE) },
                onOpenCategories = { navController.navigate(ShellNav.CATEGORY_MANAGE) },
                onJumpToAnnotation = jumpToAnnotation,
            )
        }

        composable(ShellNav.MINE) {
            ReedenMineScreen(
                onNavigate = { route -> navController.navigate(route) },
                onSwitchTab = { tab -> navController.switchToTab(tab) },
            )
        }

        composable(ShellNav.NOTES) {
            ReedenNotesScreen(
                onJump = jumpToAnnotation,
                onOpenNotesOfBook = { bookKey -> navController.navigate(ShellNav.notesOfBook(bookKey)) },
                onOpenSyncSettings = { navController.navigate(ShellNav.BACKUP) },
            )
        }

        // Original full Settings screen — preserved as 我的 → 更多设置.
        composable(ShellNav.SETTINGS) {
            SettingsScreen(
                onOpenBackup = { navController.navigate(ShellNav.BACKUP) },
                onOpenTrash = { navController.navigate(ShellNav.TRASH) },
                onOpenDictionary = { navController.navigate(ShellNav.DICTIONARY) },
                onOpenWordbook = { navController.navigate(ShellNav.WORDBOOK) },
                onOpenAppearance = { navController.navigate(ShellNav.APPEARANCE) },
                onOpenReading = { navController.navigate(ShellNav.READING) },
                onOpenTranslate = { navController.navigate(ShellNav.TRANSLATE) },
                onOpenTts = { navController.navigate(ShellNav.TTS) },
                onOpenAbout = { navController.navigate(ShellNav.ABOUT) },
                onOpenLogs = { navController.navigate(ShellNav.LOGS) },
                onOpenChapterEditor = { navController.navigate(ShellNav.CHAPTER_EDITOR) },
                onOpenDebugTools = {
                    com.koodoreader.reader.debug.DoKitInitializer.showToolPanel()
                },
            )
        }

        composable(ShellNav.STATS_CLASSIC) {
            StatsRoute(onBack = { navController.popBackStack() }, showClose = true)
        }

        // ── Existing settings leaves ─────────────────────────────────────────
        composable(ShellNav.BACKUP) {
            BackupScreen(onBack = { navController.popBackStack() })
        }
        composable(ShellNav.TRASH) {
            TrashScreen(onBack = { navController.popBackStack() })
        }
        composable(ShellNav.DICTIONARY) {
            DictionaryRoute(onBack = { navController.popBackStack() })
        }
        composable(ShellNav.WORDBOOK) {
            WordbookScreen(
                onBack = { navController.popBackStack() },
                onOpenBook = { bookKey -> navController.navigate(ShellNav.reader(bookKey)) },
            )
        }
        composable(ShellNav.APPEARANCE) {
            AppearanceRoute(onBack = { navController.popBackStack() })
        }
        composable(ShellNav.READING) {
            ReadingSettingsRoute(onBack = { navController.popBackStack() })
        }
        composable(ShellNav.TRANSLATE) {
            TranslateSettingsRoute(onBack = { navController.popBackStack() })
        }
        composable(ShellNav.TTS) {
            TtsSettingsRoute(onBack = { navController.popBackStack() })
        }
        composable(ShellNav.ABOUT) {
            AboutRoute(onBack = { navController.popBackStack() })
        }
        composable(ShellNav.LOGS) {
            LogScreen(onBack = { navController.popBackStack() })
        }
        composable(ShellNav.CHAPTER_EDITOR) {
            val editorArgs = remember { ReaderChapterEditorHolder.take() }
            ChapterEditorRoute(
                bookTitle = editorArgs.first,
                initialText = editorArgs.second,
                onBack = { navController.popBackStack() },
            )
        }

        // ── New leaves under 我的 / 笔记 / 统计 ───────────────────────────────
        composable(ShellNav.TAG_MANAGE) {
            TagManageScreen(
                onBack = { navController.popBackStack() },
                onOpenTagBooks = { tag -> navController.navigate(ShellNav.tagBooks(tag)) },
            )
        }
        composable(ShellNav.CATEGORY_MANAGE) {
            CategoryManageScreen(
                onBack = { navController.popBackStack() },
                onOpenCategoryBooks = { name -> navController.navigate(ShellNav.categoryBooks(name)) },
                onAdjustShelfOrder = { navController.switchToTab(ShellTab.LIBRARY) },
            )
        }
        composable(ShellNav.BOOKLIST_MANAGE) {
            BooklistManageScreen(
                onBack = { navController.popBackStack() },
                onOpenBooklist = { name -> navController.navigate(ShellNav.booklistBooks(name)) },
            )
        }
        composable(ShellNav.MY_READING) {
            MyReadingScreen(
                onBack = { navController.popBackStack() },
                onOpenBook = { key -> navController.navigate(ShellNav.reader(key)) },
            )
        }
        composable(ShellNav.REVIEW_LIST) {
            BookReviewsScreen(
                onBack = { navController.popBackStack() },
                onJump = jumpToAnnotation,
            )
        }
        composable(ShellNav.AUTHOR_MANAGE) {
            AuthorManageScreen(
                onBack = { navController.popBackStack() },
                onOpenBook = { key -> navController.navigate(ShellNav.reader(key)) },
                onOpenBookDetail = { key -> navController.navigate(ShellNav.bookDetail(key)) },
            )
        }
        composable(ShellNav.STORAGE_MANAGE) {
            StorageManageScreen(
                onBack = { navController.popBackStack() },
                onOpenTrash = { navController.navigate(ShellNav.TRASH) },
            )
        }
        composable(ShellNav.FONT_MANAGE) {
            FontManageScreen(onBack = { navController.popBackStack() })
        }
        composable(ShellNav.THEME_PALETTE) {
            ThemePaletteScreen(onBack = { navController.popBackStack() })
        }
        composable(ShellNav.PRIVACY) {
            PrivacySettingsScreen(
                onBack = { navController.popBackStack() },
                onOpenTrash = { navController.navigate(ShellNav.TRASH) },
            )
        }
        composable(ShellNav.HELP) {
            HelpCenterScreen(
                onBack = { navController.popBackStack() },
                onOpenLogs = { navController.navigate(ShellNav.LOGS) },
            )
        }
        composable(ShellNav.GOAL_RECORDS) {
            GoalRecordsScreen(onBack = { navController.popBackStack() })
        }
        composable(ShellNav.ACHIEVEMENTS) {
            AchievementsScreen(onBack = { navController.popBackStack() })
        }
        composable(ShellNav.ANNUAL_REPORT) {
            AnnualReportScreen(
                onBack = { navController.popBackStack() },
                onOpenBook = { key -> navController.navigate(ShellNav.reader(key)) },
            )
        }

        // ── Parameterized drill routes (non-null StringType + "" defaults) ────
        composable(
            route = ShellNav.BOOK_DETAIL_PATTERN,
            arguments = listOf(navArgument("bookKey") { type = NavType.StringType }),
        ) { entry ->
            val key = entry.arguments?.getString("bookKey").orEmpty()
            ReedenBookDetailScreen(
                bookKey = key,
                onBack = { navController.popBackStack() },
                onOpenBook = { k -> navController.navigate(ShellNav.reader(k)) },
                onOpenBookNotes = { k -> navController.navigate(ShellNav.notesOfBook(k)) },
                onOpenTagBooks = { tag -> navController.navigate(ShellNav.tagBooks(tag)) },
            )
        }

        composable(
            route = ShellNav.TAG_BOOKS_PATTERN,
            arguments = listOf(navArgument("tag") { type = NavType.StringType; defaultValue = "" }),
        ) { entry ->
            val tag = entry.arguments?.getString("tag").orEmpty()
            TagBooksScreen(
                tag = tag,
                onBack = { navController.popBackStack() },
                onOpenBook = { k -> navController.navigate(ShellNav.reader(k)) },
                onOpenBookDetail = { k -> navController.navigate(ShellNav.bookDetail(k)) },
            )
        }

        composable(
            route = ShellNav.CATEGORY_BOOKS_PATTERN,
            arguments = listOf(navArgument("name") { type = NavType.StringType; defaultValue = "" }),
        ) { entry ->
            val name = entry.arguments?.getString("name").orEmpty()
            CategoryBooksScreen(
                categoryName = name,
                onBack = { navController.popBackStack() },
                onOpenBook = { k -> navController.navigate(ShellNav.reader(k)) },
                onOpenBookDetail = { k -> navController.navigate(ShellNav.bookDetail(k)) },
            )
        }

        composable(
            route = ShellNav.BOOKLIST_BOOKS_PATTERN,
            arguments = listOf(navArgument("name") { type = NavType.StringType; defaultValue = "" }),
        ) { entry ->
            val name = entry.arguments?.getString("name").orEmpty()
            BooklistBooksScreen(
                listName = name,
                onBack = { navController.popBackStack() },
                onOpenBook = { k -> navController.navigate(ShellNav.reader(k)) },
                onOpenBookDetail = { k -> navController.navigate(ShellNav.bookDetail(k)) },
            )
        }

        composable(
            route = ShellNav.NOTES_OF_BOOK_PATTERN,
            arguments = listOf(navArgument("bookKey") { type = NavType.StringType; defaultValue = "" }),
        ) { entry ->
            val key = entry.arguments?.getString("bookKey").orEmpty()
            BookNotesScreen(
                bookKey = key,
                onBack = { navController.popBackStack() },
                onJump = jumpToAnnotation,
            )
        }

        // ── Full-screen reader (unchanged format dispatch contract) ──────────
        composable(
            route = ShellNav.READER_PATTERN,
            arguments = listOf(navArgument("bookKey") { type = NavType.StringType }),
        ) { entry ->
            val key = entry.arguments?.getString("bookKey").orEmpty()
            ReaderRouteEntry(
                key = key,
                initialCfi = null,
                assets = assets,
                navController = navController,
            )
        }

        composable(
            route = ShellNav.READER_WITH_CFI_PATTERN,
            arguments = listOf(
                navArgument("bookKey") { type = NavType.StringType },
                navArgument("cfi") {
                    type = NavType.StringType
                    defaultValue = ""
                },
            ),
        ) { entry ->
            val key = entry.arguments?.getString("bookKey").orEmpty()
            val cfi = entry.arguments?.getString("cfi")
            ReaderRouteEntry(
                key = key,
                initialCfi = cfi,
                assets = assets,
                navController = navController,
            )
        }
    }

    LaunchedEffect(initialBookKey) {
        initialBookKey?.let { key -> navController.navigate(ShellNav.reader(key)) }
    }
}

/**
 * Shared reader dispatch for both reader route patterns. The private-books
 * gate runs BEFORE mounting any reader/placeholder composable so neither a
 * reader nor a child collector can flash title/cover/body while locked.
 */
@Composable
private fun ReaderRouteEntry(
    key: String,
    initialCfi: String?,
    assets: ReaderAssetHost,
    navController: NavHostController,
) {
    val context = LocalContext.current
    val viewModel: LibraryViewModel = viewModel()
    val libraryPrefs = remember(context) { LibraryPrefs(context.applicationContext) }
    val gate = remember(libraryPrefs) { PrivateBooksGate.shared(libraryPrefs) }
    val gateUnlocked by gate.unlockedFlow.collectAsStateWithLifecycle()
    val bookFlow = remember(viewModel, key) { viewModel.book(key) }
    val book by bookFlow.collectAsStateWithLifecycle(initialValue = null)
    val onBack: () -> Unit = { navController.popBackStack() }

    val b = book
    if (b != null && b.isPrivate && !gateUnlocked) {
        PrivateBookLockedScreen(
            onUnlock = { requestPrivateGateUnlock(context, gate) },
            onBack = onBack,
        )
        return
    }
    if (b == null) {
        // Neutral loading box: never mount ReaderPlaceholderScreen (it runs its own
        // book collector and could briefly render a private row's fields).
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    val format = b.format?.uppercase()
    when (format) {
        "PDF" -> NativePdfScreen(
            bookKey = key,
            onBack = onBack,
            assets = assets,
            viewModel = viewModel,
            initialCfi = initialCfi,
        )
        "EPUB", "TXT", "MD", "MARKDOWN", "MOBI", "AZW", "AZW3",
        "HTML", "HTM", "XHTML", "XML", "MHTML", "MHT", "FB2", "DOCX", "CHM", "PHYSICAL",
        -> NativeEpubScreen(
            bookKey = key,
            onBack = onBack,
            viewModel = viewModel,
            initialCfi = initialCfi,
            assets = assets,
            onOpenTranslateSettings = { navController.navigate(ShellNav.TRANSLATE) },
            onOpenChapterEditor = { navController.navigate(ShellNav.CHAPTER_EDITOR) },
        )
        "CBZ", "CBT", "CB7" -> ComicBookRoute(
            bookKey = key,
            book = b,
            onBack = onBack,
        )
        else -> ReaderPlaceholderScreen(
            bookKey = key,
            onBack = onBack,
            viewModel = viewModel,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PrivateBookLockedScreen(
    onUnlock: () -> Unit,
    onBack: () -> Unit,
) {
    BackHandler { onBack() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(PrivateBooksGate.UNLOCK_TITLE, maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResourceIdBack(), contentDescription = t("Back"))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(text = PrivateBooksGate.UNLOCK_TITLE, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(12.dp))
            Text(
                text = "This book is private. Unlock to view its cover, title and content.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(20.dp))
            Button(onClick = onUnlock) { Text(PrivateBooksGate.UNLOCK_TITLE) }
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onBack) { Text(t("Back")) }
        }
    }
}

private fun requestPrivateGateUnlock(
    context: Context,
    gate: PrivateBooksGate,
) {
    val activity = context.findFragmentActivity()
    when {
        gate.mayShowPrivate() -> Unit
        activity == null -> Unit
        gate.canAuthenticate(activity) -> gate.showUnlockPrompt(activity) { }
        else -> gate.grantSessionUnlock()
    }
}

private tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> {
        val base = baseContext
        if (base === this) null else base.findFragmentActivity()
    }
    else -> null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ComicBookRoute(
    bookKey: String,
    book: com.koodoreader.core.data.entity.BookEntity?,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val libraryPrefs = remember(context) { LibraryPrefs(context.applicationContext) }
    val gate = remember(libraryPrefs) { PrivateBooksGate.shared(libraryPrefs) }
    val gateUnlocked by gate.unlockedFlow.collectAsStateWithLifecycle()
    val locked = book?.isPrivate == true && !gateUnlocked
    var launched by remember(bookKey) { mutableStateOf(false) }
    var failed by remember(bookKey) { mutableStateOf(false) }
    var attempt by remember(bookKey) { mutableStateOf(0) }

    if (locked) {
        PrivateBookLockedScreen(
            onUnlock = { requestPrivateGateUnlock(context, gate) },
            onBack = onBack,
        )
        return
    }

    LaunchedEffect(book, bookKey, gateUnlocked, attempt) {
        if (launched) return@LaunchedEffect
        val b = book ?: return@LaunchedEffect
        if (b.isPrivate && !gate.mayShowPrivate()) return@LaunchedEffect
        failed = false
        val booksDir = File(context.filesDir, "books")
        val openFile = withContext(Dispatchers.IO) {
            val file = ReaderFiles.resolveBookFile(
                booksDir = booksDir,
                bookKey = b.key,
                format = b.format,
                recordedPath = b.path,
            ) ?: return@withContext null
            if (!file.isFile) return@withContext null
            // Decrypt `.enc` into cacheDir/open-decrypted/... for ComicViewerActivity.
            // Do NOT delete after startActivity — the separate activity reads it later;
            // stale copies are reclaimed on cold start via ReaderFiles.cleanDecryptedCache.
            ReaderFiles.decryptForReading(booksDir, file, context.cacheDir)
        }
        if (openFile != null && openFile.isFile) {
            val started = runCatching {
                launched = true
                context.startActivity(
                    com.koodoreader.reader.imagehost.ComicViewerActivity.intent(context, openFile),
                )
                true
            }.getOrDefault(false)
            if (!started) {
                launched = false
                failed = true
            }
        } else {
            failed = true
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(book?.name.orEmpty()) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResourceIdBack(), contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            if (failed) {
                Text(t("Could not open this book"))
                Spacer(Modifier.height(12.dp))
                TextButton(onClick = { attempt++ }) { Text(t("Retry")) }
            } else {
                Text(book?.name.orEmpty())
            }
        }
    }
}

@Composable
private fun painterResourceIdBack() =
    androidx.compose.ui.res.painterResource(com.koodoreader.reader.R.drawable.ic_back)
