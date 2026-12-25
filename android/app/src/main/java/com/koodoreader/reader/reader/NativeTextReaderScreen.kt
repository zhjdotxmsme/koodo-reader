package com.koodoreader.reader.reader

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import com.koodoreader.core.designsystem.PageTransition
import com.koodoreader.core.designsystem.MotionTokens
import com.koodoreader.reader.shell.ReaderContentInsets
import com.koodoreader.core.ui.theme.KoodoMotion

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.koodoreader.core.data.entity.NoteEntity
import com.koodoreader.engine.layout.PaginatorOptions
import com.koodoreader.engine.layout.reader.ChapterLoader
import com.koodoreader.engine.layout.reader.ReaderFrame
import com.koodoreader.engine.layout.reader.PageRenderMode
import com.koodoreader.engine.layout.reader.ReaderView
import com.koodoreader.engine.layout.reader.TextLocation
import com.koodoreader.reader.epubhost.AndroidTextMeasurer
import com.koodoreader.reader.font.RareFontPackStore
import com.koodoreader.reader.font.RareFontTypefaceChain
import com.koodoreader.engine.font.RarePackIndex

/**
 * Compose host for [TextReaderViewModel]: paged or scrolled native text from a [ChapterLoader].
 */
@Composable
fun NativeTextReaderScreen(
    loader: ChapterLoader,
    initialLocation: TextLocation,
    scrolled: Boolean,
    modifier: Modifier = Modifier,
    fontScale: Float = 1f,
    layoutOptions: PaginatorOptions = PaginatorOptions(),
    /** How a page turn is animated. */
    pageTransition: PageTransition = PageTransition.SLIDE,
    annotationStore: AnnotationStore = NoOpAnnotationStore,
    notesForHighlights: List<NoteEntity> = emptyList(),
    control: TextReaderScreenControl? = null,
    onLocationChanged: (TextLocation, ReaderFrame?) -> Unit = { _, _ -> },
    onLineSelected: (Offset) -> Unit = {},
    /** Visible top in layout coordinates while scrolled (P0-7 popup follow). */
    onScrollTopPx: (Float) -> Unit = {},
    onToggleChrome: () -> Unit = {},
    /**
     * Whether the reader page is in dark mode. Drives the highlight tint:
     * a 30%-alpha yellow over a near-black page is effectively invisible, so
     * dark mode uses a darker, more saturated tint table instead.
     */
    readerPageIsDark: Boolean = false,
    /**
     * The immersive insets to subtract from the viewport before paginating.
     *
     * The engine derives the page height from the viewport it is given, so the
     * status-bar and navigation-bar clearance must be removed here — otherwise
     * the last line of every page is laid out under the gesture bar.
     */
    contentInsets: ReaderContentInsets = ReaderContentInsets(0.dp, 0.dp),
    /** Block index of the sentence the TTS engine is speaking, or null. */
    ttsHighlightBlock: Int? = null,
    /** Reader font key; blank = platform default. */
    fontKey: String = "",
    /** Reeden-style selection extras from NativeEpubScreen. */
    doubleTapLookupEnabled: () -> Boolean = { true },
    rootBoxOriginInRoot: Offset = Offset.Zero,
    eink: Boolean = false,
) {
    val density = LocalDensity.current.density
    val haptics = LocalHapticFeedback.current
    val context = androidx.compose.ui.platform.LocalContext.current
    // TTS follows the same band rendering as note highlights; a translucent
    // primary tint tells it apart from a user's highlight colour.
    val ttsHighlightColor = (MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
        .toArgb().toLong() and 0xFFFFFFFFL)

    fun withTtsHighlight(colors: Map<Int, Long>): Map<Int, Long> =
        ttsHighlightBlock?.let { colors + (it to ttsHighlightColor) } ?: colors
    val readerTypeface = remember(context, fontKey) {
        com.koodoreader.reader.shell.FontManager.typefaceFor(
            context,
            fontKey.ifBlank { null },
        )
    }
    val fallbackResolver = remember { com.koodoreader.reader.shell.SystemFallbackResolver() }

    // P1 rare-font slices: scan current chapter for rare-Han code points, download missing
    // slices on demand (diffed against base chain via Paint.hasGlyph) and mount installed
    // slices into one CustomFallbackBuilder Typeface chain for measure and draw.
    val rareStore = remember { RareFontPackStore.get(context) }
    val rareState by rareStore.state.collectAsState()
    var chapterIdForRare by remember { mutableStateOf(initialLocation.chapterId) }
    var chapterRareCps by remember { mutableStateOf<Set<Int>>(emptySet()) }

    LaunchedEffect(loader, chapterIdForRare, rareState.enabled, rareState.autoDownload, rareState.wifiOnly, rareState.baseUrl, readerTypeface) {
        val chId = chapterIdForRare
        if (chId.isBlank()) return@LaunchedEffect
        val text = withContext(Dispatchers.IO) {
            runCatching {
                val desc = loader.descriptors().firstOrNull { it.id == chId }
                if (desc == null) null else loader.load(chId, false).blocks.joinToString(" ") { b -> b.text }
            }.getOrNull()
        } ?: return@LaunchedEffect
        val cps = RarePackIndex.extractRareHanCodePoints(text)
        chapterRareCps = cps
        if (cps.isNotEmpty() && rareState.enabled) {
            rareStore.ensureSlicesForCodePoints(cps, readerTypeface, limit = 60)
        }
    }

    val rareSlices = remember(chapterRareCps, rareState.version, rareState.enabled) {
        if (!rareState.enabled || chapterRareCps.isEmpty()) emptyList()
        else rareStore.activeInstalledSlicesForCodePoints(chapterRareCps, readerTypeface, limit = 60)
    }
    val chainTypeface = remember(readerTypeface, rareSlices) {
        if (rareSlices.isEmpty()) readerTypeface
        else RareFontTypefaceChain.build(
            context = context,
            primaryTypeface = readerTypeface,
            fontKey = fontKey.ifBlank { null },
            genericRole = "serif",
            activeSlices = rareSlices,
            sliceFileProvider = { s -> rareStore.sliceFile(s) },
        )
    }

    val measurer = remember(density, fontKey, chainTypeface, fallbackResolver) {
        com.koodoreader.engine.layout.MemoizingTextMeasurer(
            AndroidTextMeasurer(density, chainTypeface, fallbackResolver),
        )
    }
    val viewModel = remember(loader, measurer) {
        TextReaderViewModel(loader, annotationStore, measurer)
    }
    // D-LAY-03 on ChapterLoader track: observe disableAuthorCss setting and push to VM.
    val authorCssStore = remember(context) { com.koodoreader.reader.shell.ReaderSettingsStore(context) }
    val disableAuthorCssState = androidx.compose.runtime.produceState(initialValue = false, authorCssStore) {
        authorCssStore.settings.collect { value = it.disableAuthorCss }
    }
    LaunchedEffect(viewModel, disableAuthorCssState.value) {
        viewModel.setDisableAuthorCss(disableAuthorCssState.value)
    }
    // Published by the view model after each layout (background pagination):
    // the single source the screen renders from — no manual re-reads.
    val readerView by viewModel.readerViews.collectAsState()

    val resumeHolder = remember { arrayOf(initialLocation) }
    val openedOnce = remember { booleanArrayOf(false) }

    BoxWithConstraints(
        modifier
            .fillMaxSize()
            // The text is drawn inside the immersive area the engine
            // paginated for. `start`/`end` only ever clear a landscape
            // navigation bar or a display cutout — the portrait page margin
            // still belongs to the engine (marginHorizontalPx).
            .padding(
                start = contentInsets.left,
                end = contentInsets.right,
                top = contentInsets.top,
                bottom = contentInsets.bottom,
            ),
    ) {
        // The viewport the engine paginates for.
        //
        // `padding` above already removed the insets from these constraints —
        // BoxWithConstraints reports the constraints it was *measured* with,
        // after the padding modifier. Subtracting topPx/bottomPx a second time
        // (as this used to) made the engine paginate for a page ~2× the inset
        // shorter than the box it draws into, which showed up as a large blank
        // band under the last line.
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        LaunchedEffect(widthPx, heightPx, initialLocation, scrolled, fontScale, layoutOptions, viewModel) {
            if (widthPx <= 0f || heightPx <= 0f) return@LaunchedEffect
            viewModel.setViewport(widthPx, heightPx)
            viewModel.setLayoutOptions(layoutOptions)
            viewModel.setRenderMode(if (scrolled) PageRenderMode.SCROLL else PageRenderMode.PAGED)
            viewModel.setFontScale(fontScale)
            val targetLoc = if (openedOnce[0] && resumeHolder[0].chapterId.isNotEmpty()) resumeHolder[0] else initialLocation
            openedOnce[0] = true
            viewModel.openAsync(targetLoc)
        }
        // One callback per published layout (open, turn, chapter cross).
        LaunchedEffect(readerView) {
            val view = readerView ?: return@LaunchedEffect
            chapterIdForRare = viewModel.currentLocation.chapterId
            resumeHolder[0] = viewModel.currentLocation
            onLocationChanged(viewModel.currentLocation, viewModel.currentFrame)
            // Idle after a layout: warm the neighbouring chapters' cache.
            if (view.mode == PageRenderMode.PAGED) viewModel.prefetchNeighbors()
        }

        androidx.compose.runtime.DisposableEffect(viewModel) {
            onDispose { viewModel.close() }
        }

        androidx.compose.runtime.DisposableEffect(viewModel, control, loader) {
            // In-chapter turns are synchronous in the view model; the flow
            // publication drives the render, so nothing to re-read here. A
            // chapter-crossing turn publishes after the new layout lands.
            control?.goPrevious = { viewModel.goPrevious() }
            control?.goNext = { viewModel.goNext() }
            control?.jumpTo = { loc ->
                viewModel.openAsync(loc)
            }
            control?.chapterLabel = {
                ChapterLoaderProgress.chapterBarLabel(loader, viewModel.currentLocation.chapterId)
            }
            control?.currentChapterId = { viewModel.currentLocation.chapterId }
                onDispose {
                    control?.goPrevious = {}
                    control?.goNext = {}
                    control?.jumpTo = {}
                    control?.chapterLabel = { "" }
                    control?.currentChapterId = { "" }
                    control?.selectionLocation = null
                    control?.selectionText = ""
                    control?.onSelectionCardVisibilityChange = null
                    control?.onDoubleTapLookupRequest = null
                    control?.overlaysOpenProvider = null
                    control?.onDismissOverlaysRequest = null
                }
        }

        val view = readerView
        var pageImages by remember { mutableStateOf<Map<String, android.graphics.Bitmap?>>(emptyMap()) }
        LaunchedEffect(view, loader) {
            val v = view ?: run {
                pageImages = emptyMap()
                return@LaunchedEffect
            }
            val imageLines = when (v.mode) {
                PageRenderMode.PAGED -> v.layout.lines.filter { it.page == v.page && it.imageSrc != null }
                PageRenderMode.SCROLL -> v.layout.lines.filter { it.imageSrc != null }
            }
            if (imageLines.isEmpty()) {
                pageImages = emptyMap()
                return@LaunchedEffect
            }
            pageImages = withContext(Dispatchers.IO) { loader.loadInlineImages(imageLines) }
        }
        val widthDp = (constraints.maxWidth / density).toInt()
        val tocViewModel = remember(loader) { TocViewModel(loader) }
        // EXPANDED 侧栏改为可收起：状态提升到这里（旋转等配置变化后保持）。
        var sidebarOpen by rememberSaveable { mutableStateOf(true) }
        AdaptiveReaderLayout(
            widthDp = widthDp,
            sidebarOpen = sidebarOpen,
            sidebar = {
                TocSidebar(
                    viewModel = tocViewModel,
                    currentChapterId = viewModel.currentLocation.chapterId,
                    onJump = { id ->
                        viewModel.openAsync(TextLocation(id, 0))
                    },
                    onClose = { sidebarOpen = false },
                )
            },
        ) {
        if (view == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else when (view.mode) {
            PageRenderMode.PAGED -> {
                // 翻页过渡：250ms 轻微位移+淡入淡出，方向跟随前进/后退。
                // 自绘分页排版属引擎层，不引入 Pager；targetState 直接取
                // ReaderView，出场帧仍渲染旧页内容。
                var turnForward by remember { mutableStateOf(true) }
                // The page-turn controller: it decides what a tap means while
                // an animation is running, so a quick second tap is queued
                // rather than starting a second animation (which would draw
                // two pages at once — the after-image the acceptance case
                // forbids).
                val turnController = rememberPageTurnController(
                    transition = pageTransition,
                    onTurn = { forward ->
                        // Light tick per actual turn (a queued turn ticks when
                        // it runs, not when it is requested).
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        if (forward) viewModel.goNext() else viewModel.goPrevious()
                    },
                )
                // The turn is drawn by hand, so the old page and the new page
                // are on screen together and the offsets decide which one
                // moves. The old page is only available when it is in the
                // current layout — a turn that crosses a chapter rebuilds it,
                // and then only the new page is drawn.
                val previousView = remember(view) {
                    val previousPage = view.page - 1
                    if (previousPage < 0) {
                        null
                    } else {
                        view.layout.lines.firstOrNull { it.page == previousPage }?.let { _ ->
                            view.copy(page = previousPage)
                        }
                    }
                }
                PageTurnHost(
                    transition = pageTransition,
                    direction = if (turnForward) 1 else -1,
                    hasPrevious = previousView != null,
                    controller = turnController,
                    // Restarts the animation for every turn, including two in
                    // the same direction.
                    turnKey = viewModel.currentLocation,
                    previous = {
                        previousView?.let { old ->
                            TextPageView(
                                view = old,
                                canGoNext = false,
                                canGoPrevious = false,
                                highlightBlockColors = NativeNoteHighlights.blockColorsForPage(
                                    notesForHighlights,
                                    old.layout,
                                    old.page,
                                    readerPageIsDark,
                                ),
                                sidemarkColors = NativeNoteHighlights.noteMarkColorsForPage(
                                    notesForHighlights,
                                    old.layout,
                                    old.page,
                                    readerPageIsDark,
                                ),
                                pageImages = pageImages,
                                // The old page is on its way out: it must not
                                // turn the page itself.
                                onPageTurn = { },
                                typeface = chainTypeface,
                                fallback = fallbackResolver,
                            )
                        }
                    },
                    next = {
                    TextPageView(
                        view = view,
                        canGoNext = view.hasNextPage || viewModel.hasNextChapter(),
                        canGoPrevious = view.hasPrevPage || viewModel.hasPreviousChapter(),
                        highlightBlockColors = withTtsHighlight(
                            NativeNoteHighlights.blockColorsForPage(
                                notesForHighlights,
                                view.layout,
                                view.page,
                                readerPageIsDark,
                            ),
                        ),
                        sidemarkColors = NativeNoteHighlights.noteMarkColorsForPage(
                            notesForHighlights,
                            view.layout,
                            view.page,
                            readerPageIsDark,
                        ),
                        pageImages = pageImages,
                        onLongPressLine = if (control != null) null else ({ line, at ->
                            control?.selectionText = line.text
                            control?.selectionLocation = TextLocation(
                                viewModel.currentLocation.chapterId,
                                line.start,
                                line.end,
                            )
                            onLineSelected(at)
                        }),
                        onPageTurn = { forward ->
                            turnForward = forward
                            // The controller decides whether the turn happens
                            // now or is queued behind a running animation.
                            if (turnController.request(forward)) {
                                if (forward) viewModel.goNext() else viewModel.goPrevious()
                            }
                        },
                        onToggleChrome = onToggleChrome,
                        typeface = chainTypeface,
                        fallback = fallbackResolver,
                        control = control,
                        doubleTapLookupEnabled = doubleTapLookupEnabled,
                        rootBoxOriginInRoot = rootBoxOriginInRoot,
                        isDarkPage = readerPageIsDark,
                        eink = eink,
                    )
                    }
                )
            }
            PageRenderMode.SCROLL -> {
                val scrollHighlights = withTtsHighlight(
                    NativeNoteHighlights.blockColorsForLayout(
                        notesForHighlights,
                        view.layout,
                        readerPageIsDark,
                    ),
                )
                TextScrollView(
                    view = view,
                    highlightBlockColors = scrollHighlights,
                    sidemarkColors = NativeNoteHighlights.noteMarkColorsForLayout(
                        notesForHighlights,
                        view.layout,
                        readerPageIsDark,
                    ),
                    pageImages = pageImages,
                    onLongPressLine = if (control != null) null else ({ line, at ->
                        control?.selectionText = line.text
                        control?.selectionLocation = TextLocation(
                            viewModel.currentLocation.chapterId,
                            line.start,
                            line.end,
                        )
                        onLineSelected(at)
                    }),
                    onScrollTopPx = onScrollTopPx,
                    typeface = chainTypeface,
                    fallback = fallbackResolver,
                    control = control,
                    doubleTapLookupEnabled = doubleTapLookupEnabled,
                    rootBoxOriginInRoot = rootBoxOriginInRoot,
                    onToggleChrome = onToggleChrome,
                    onPageTurn = { forward ->
                        if (forward) viewModel.goNext() else viewModel.goPrevious()
                    },
                    isDarkPage = readerPageIsDark,
                    eink = eink,
                )
            }
        }
        }
    }
}
