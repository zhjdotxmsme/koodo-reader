package com.koodoreader.reader.shell

import android.net.Uri

/**
 * Top-level navigation model of the native shell: five Reeden-style tabs
 * (书架 / 统计 / 首页 / 我的 / 笔记) plus full-screen reader and drill-down leaves.
 *
 * Everything here is data plus PURE functions, so the two decisions that matter
 * — which tab owns a route, and whether the bottom bar is visible — are
 * unit-testable on the JVM without Compose. The Compose layer ([ShellScaffold])
 * only renders what these return; no route string is compared inline in UI code.
 *
 * The old Settings tab moved into 我的 (「更多设置」), still mounted at
 * [ShellNav.SETTINGS] as a leaf so no setting is lost.
 */
enum class ShellTab(val route: String, val labelKey: String) {
    LIBRARY("library", "Bookshelf"),
    STATS("stats", "Stats Tab"),
    HOME("home", "Home"),
    MINE("mine", "Mine"),
    NOTES("notes", "Notes Tab"),
    ;

    companion object {
        /** The tab the shell opens on. */
        val START: ShellTab = HOME

        /** Tabs in bottom-bar order (Reeden order). */
        fun barOrder(): List<ShellTab> = listOf(LIBRARY, STATS, HOME, MINE, NOTES)

        fun fromRoute(route: String?): ShellTab? =
            route?.let { r -> entries.firstOrNull { it.route == r } }
    }
}

/**
 * Route constants and route predicates for the shell.
 *
 * Leaf routes deliberately KEEP the bottom bar: they are drills into a tab, and
 * hiding the bar there would force a back-press just to switch tabs.
 */
object ShellNav {

    // ── Top-level tab routes (kept in sync with [ShellTab.route]) ────────────
    const val LIBRARY = "library"
    const val STATS = "stats"
    const val HOME = "home"
    const val MINE = "mine"
    const val NOTES = "notes"

    /** Original full Settings screen, now a leaf under 我的 (「更多设置」). */
    const val SETTINGS = "settings"

    // ── Leaves under 我的 (data management / content sources) ────────────────
    const val BACKUP = "backup"
    const val TRASH = "trash"
    const val DICTIONARY = "dictionary"
    const val WORDBOOK = "wordbook"
    const val APPEARANCE = "appearance"
    const val READING = "reading"
    const val TRANSLATE = "translate"
    const val TTS = "tts"
    const val ABOUT = "about"
    const val LOGS = "logs"

    /** NavHost pattern; the chapter text travels through ReaderChapterEditorHolder. */
    const val CHAPTER_EDITOR = "chapter_editor"

    // ── New leaves ───────────────────────────────────────────────────────────
    const val TAG_MANAGE = "tag_manage"
    const val CATEGORY_MANAGE = "category_manage"
    const val BOOKLIST_MANAGE = "booklist_manage"
    const val MY_READING = "my_reading"
    const val REVIEW_LIST = "reviews"
    const val AUTHOR_MANAGE = "author_manage"
    const val STORAGE_MANAGE = "storage_manage"
    const val FONT_MANAGE = "font_manage"
    const val THEME_PALETTE = "theme_palette"
    const val PRIVACY = "privacy"
    const val HELP = "help"
    const val GOAL_RECORDS = "goal_records"
    const val ACHIEVEMENTS = "achievements"
    const val ANNUAL_REPORT = "annual_report"
    const val STATS_CLASSIC = "stats_classic"

    // ── Parameterized routes (query parameters use non-null StringType + "") ──
    const val BOOK_DETAIL_PATTERN = "book_detail/{bookKey}"
    const val TAG_BOOKS_PATTERN = "tag_books?tag={tag}"
    const val CATEGORY_BOOKS_PATTERN = "category_books?name={name}"
    const val BOOKLIST_BOOKS_PATTERN = "booklist_books?name={name}"
    const val NOTES_OF_BOOK_PATTERN = "notes_of_book?bookKey={bookKey}"

    fun bookDetail(bookKey: String): String = "book_detail/${Uri.encode(bookKey)}"
    fun tagBooks(tag: String): String = "tag_books?tag=${Uri.encode(tag)}"
    fun categoryBooks(name: String): String = "category_books?name=${Uri.encode(name)}"
    fun booklistBooks(name: String): String = "booklist_books?name=${Uri.encode(name)}"
    fun notesOfBook(bookKey: String): String = "notes_of_book?bookKey=${Uri.encode(bookKey)}"

    // ── Full-screen reader ───────────────────────────────────────────────────
    const val READER_PATTERN = "reader/{bookKey}"
    const val READER_WITH_CFI_PATTERN = "reader/{bookKey}?cfi={cfi}"
    private const val READER_PREFIX = "reader/"

    fun initialReaderRequest(bookKey: String?, restoring: Boolean): String? =
        bookKey.takeUnless { restoring }

    fun reader(bookKey: String): String = "$READER_PREFIX${Uri.encode(bookKey)}"

    fun readerWithCfi(bookKey: String, cfi: String): String =
        "$READER_PREFIX${Uri.encode(bookKey)}?cfi=${Uri.encode(cfi)}"

    fun isReader(route: String?): Boolean =
        route != null && (route == READER_PATTERN || route.startsWith(READER_PREFIX))

    fun hidesBottomBar(route: String?): Boolean =
        route != null && (isReader(route) || IMMERSIVE_DRILL_PREFIXES.any { route.startsWith(it) })

    fun usesOuterContentPadding(route: String?): Boolean = !isReader(route)

    fun isTopLevel(route: String?): Boolean = ShellTab.fromRoute(route) != null

    /**
     * Drill-in pages (book detail, tag/category/booklist books, per-book notes)
     * render full-screen like Reeden — no bottom tab bar competing for vertical
     * space. Management lists under 我的 keep the bar so switching tabs is easy.
     */
    private val IMMERSIVE_DRILL_PREFIXES = listOf(
        "book_detail/",
        "tag_books",
        "category_books",
        "booklist_books",
        "notes_of_book",
    )

    private val LEAF_OWNERS: Map<String, ShellTab> = buildMap {
        // Settings leaves → 我的
        put(SETTINGS, ShellTab.MINE)
        put(BACKUP, ShellTab.MINE)
        put(TRASH, ShellTab.MINE)
        put(DICTIONARY, ShellTab.MINE)
        put(WORDBOOK, ShellTab.MINE)
        put(APPEARANCE, ShellTab.MINE)
        put(READING, ShellTab.MINE)
        put(TRANSLATE, ShellTab.MINE)
        put(TTS, ShellTab.MINE)
        put(ABOUT, ShellTab.MINE)
        put(LOGS, ShellTab.MINE)
        put(CHAPTER_EDITOR, ShellTab.MINE)
        put(TAG_MANAGE, ShellTab.MINE)
        put(CATEGORY_MANAGE, ShellTab.MINE)
        put(BOOKLIST_MANAGE, ShellTab.MINE)
        put(BOOKLIST_BOOKS_PATTERN, ShellTab.MINE)
        put(MY_READING, ShellTab.MINE)
        put(REVIEW_LIST, ShellTab.MINE)
        put(AUTHOR_MANAGE, ShellTab.MINE)
        put(STORAGE_MANAGE, ShellTab.MINE)
        put(FONT_MANAGE, ShellTab.MINE)
        put(THEME_PALETTE, ShellTab.MINE)
        put(PRIVACY, ShellTab.MINE)
        put(HELP, ShellTab.MINE)

        // Browsing books by tag / category belongs to the bookshelf
        put(BOOK_DETAIL_PATTERN, ShellTab.LIBRARY)
        put(TAG_BOOKS_PATTERN, ShellTab.LIBRARY)
        put(CATEGORY_BOOKS_PATTERN, ShellTab.LIBRARY)

        // Notes drills
        put(NOTES_OF_BOOK_PATTERN, ShellTab.NOTES)

        // Stats drills
        put(GOAL_RECORDS, ShellTab.STATS)
        put(ACHIEVEMENTS, ShellTab.STATS)
        put(ANNUAL_REPORT, ShellTab.STATS)
        put(STATS_CLASSIC, ShellTab.STATS)
    }

    /** Prefix fallbacks so concrete parameterized URLs also resolve an owner. */
    private val OWNER_PREFIXES: List<Pair<String, ShellTab>> = listOf(
        "book_detail/" to ShellTab.LIBRARY,
        "tag_books" to ShellTab.LIBRARY,
        "category_books" to ShellTab.LIBRARY,
        "booklist_books" to ShellTab.MINE,
        "notes_of_book" to ShellTab.NOTES,
    )

    fun topLevelFor(route: String?): ShellTab? = when {
        route == null -> null
        isReader(route) -> null
        else -> ShellTab.fromRoute(route)
            ?: LEAF_OWNERS[route]
            ?: OWNER_PREFIXES.firstOrNull { (prefix, _) -> route.startsWith(prefix) }?.second
    }

    fun allRoutes(): List<String> = listOf(
        LIBRARY, STATS, HOME, MINE, NOTES,
        SETTINGS, BACKUP, TRASH, DICTIONARY, WORDBOOK,
        APPEARANCE, READING, TRANSLATE, TTS, ABOUT, LOGS, CHAPTER_EDITOR,
        TAG_MANAGE, CATEGORY_MANAGE, BOOKLIST_MANAGE, MY_READING, REVIEW_LIST,
        AUTHOR_MANAGE, STORAGE_MANAGE, FONT_MANAGE, THEME_PALETTE, PRIVACY, HELP,
        GOAL_RECORDS, ACHIEVEMENTS, ANNUAL_REPORT, STATS_CLASSIC,
        BOOK_DETAIL_PATTERN, TAG_BOOKS_PATTERN, CATEGORY_BOOKS_PATTERN,
        BOOKLIST_BOOKS_PATTERN, NOTES_OF_BOOK_PATTERN,
        READER_PATTERN, READER_WITH_CFI_PATTERN,
    )

    fun routesHidingBottomBar(): List<String> =
        listOf(READER_PATTERN, READER_WITH_CFI_PATTERN) +
            listOf(
                BOOK_DETAIL_PATTERN,
                TAG_BOOKS_PATTERN,
                CATEGORY_BOOKS_PATTERN,
                BOOKLIST_BOOKS_PATTERN,
                NOTES_OF_BOOK_PATTERN,
            )
}
