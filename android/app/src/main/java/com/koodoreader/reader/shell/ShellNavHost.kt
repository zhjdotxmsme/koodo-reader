package com.koodoreader.reader.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.koodoreader.reader.epubhost.NativeEpubScreen
import com.koodoreader.reader.translate.TranslateSettingsRoute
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
            val viewModel: LibraryViewModel = viewModel()
            val book by viewModel.book(key).collectAsStateWithLifecycle(initialValue = null)
            val format = book?.format?.uppercase()
            when (format) {
                "PDF" -> NativePdfScreen(
                    bookKey = key,
                    onBack = { navController.popBackStack() },
                    assets = assets,
                    viewModel = viewModel,
                )
                "EPUB", "TXT", "MD", "MARKDOWN", "MOBI", "AZW", "AZW3",
                "HTML", "HTM", "XHTML", "XML", "MHTML", "MHT", "FB2", "DOCX", "CHM", "PHYSICAL",
                -> NativeEpubScreen(
                    bookKey = key,
                    onBack = { navController.popBackStack() },
                    viewModel = viewModel,
                    assets = assets,
                    onOpenTranslateSettings = { navController.navigate(ShellNav.TRANSLATE) },
                    onOpenChapterEditor = { navController.navigate(ShellNav.CHAPTER_EDITOR) },
                )
                "CBZ", "CBT", "CB7" -> ComicBookRoute(
                    bookKey = key,
                    book = book,
                    onBack = { navController.popBackStack() },
                )
                else -> ReaderPlaceholderScreen(
                    bookKey = key,
                    onBack = { navController.popBackStack() },
                    viewModel = viewModel,
                )
            }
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
            val viewModel: LibraryViewModel = viewModel()
            val book by viewModel.book(key).collectAsStateWithLifecycle(initialValue = null)
            val format = book?.format?.uppercase()
            when (format) {
                "PDF" -> NativePdfScreen(
                    bookKey = key,
                    onBack = { navController.popBackStack() },
                    assets = assets,
                    viewModel = viewModel,
                    initialCfi = cfi,
                )
                "EPUB", "TXT", "MD", "MARKDOWN", "MOBI", "AZW", "AZW3",
                "HTML", "HTM", "XHTML", "XML", "MHTML", "MHT", "FB2", "DOCX", "CHM", "PHYSICAL",
                -> NativeEpubScreen(
                    bookKey = key,
                    onBack = { navController.popBackStack() },
                    viewModel = viewModel,
                    initialCfi = cfi,
                    assets = assets,
                    onOpenTranslateSettings = { navController.navigate(ShellNav.TRANSLATE) },
                    onOpenChapterEditor = { navController.navigate(ShellNav.CHAPTER_EDITOR) },
                )
                "CBZ", "CBT", "CB7" -> ComicBookRoute(
                    bookKey = key,
                    book = book,
                    onBack = { navController.popBackStack() },
                )
                else -> ReaderPlaceholderScreen(
                    bookKey = key,
                    onBack = { navController.popBackStack() },
                    viewModel = viewModel,
                )
            }
        }
    }

    LaunchedEffect(initialBookKey) {
        initialBookKey?.let { key -> navController.navigate(ShellNav.reader(key)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ComicBookRoute(
    bookKey: String,
    book: com.koodoreader.core.data.entity.BookEntity?,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var launched by remember { mutableStateOf(false) }

    LaunchedEffect(book, bookKey) {
        if (launched) return@LaunchedEffect
        val b = book ?: return@LaunchedEffect
        val file = ReaderFiles.resolveBookFile(
            booksDir = java.io.File(context.filesDir, "books"),
            bookKey = b.key,
            format = b.format,
            recordedPath = b.path,
        )
        if (file != null && file.isFile) {
            launched = true
            context.startActivity(
                com.koodoreader.reader.imagehost.ComicViewerActivity.intent(context, file),
            )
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
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.Center,
        ) {
            Text(book?.name.orEmpty())
        }
    }
}

@Composable
private fun painterResourceIdBack() =
    androidx.compose.ui.res.painterResource(com.koodoreader.reader.R.drawable.ic_back)
