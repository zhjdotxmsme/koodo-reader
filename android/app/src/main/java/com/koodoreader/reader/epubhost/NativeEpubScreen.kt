package com.koodoreader.reader.epubhost
import androidx.compose.foundation.layout.Arrangement
import com.koodoreader.reader.shell.BookmarkPullAction
import com.koodoreader.core.designsystem.ThemeKind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import com.koodoreader.reader.reader.foliateCurrentTocId
import com.koodoreader.reader.reader.ReaderTextRulesSheet
import com.koodoreader.reader.reader.ReaderBookImagesSheet
import com.koodoreader.reader.shell.BookTitleCleaner
import com.koodoreader.reader.shell.ReaderBottomControlBar
import com.koodoreader.reader.shell.ReaderChromeStatLabels
import com.koodoreader.reader.shell.ReaderChromeStatsFormatter
import com.koodoreader.reader.reader.ChapterNavigation

import android.content.Intent
import android.net.Uri
import android.view.MotionEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.koodoreader.core.data.KoodoDatabase
import com.koodoreader.core.data.KoodoDatabaseProvider
import com.koodoreader.core.data.entity.BookmarkEntity
import com.koodoreader.core.data.entity.NoteEntity
import com.koodoreader.core.designsystem.CssColor
import com.koodoreader.core.designsystem.PageTransition
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import com.koodoreader.engine.annotate.HighlightColor
import com.koodoreader.engine.annotate.HighlightPalette
import com.koodoreader.engine.annotate.SidemarkGeometry
import com.koodoreader.engine.feature.BionicConfig
import com.koodoreader.engine.feature.BionicReading
import com.koodoreader.engine.feature.ParagraphMode
import com.koodoreader.engine.feature.ReadingRuler
import com.koodoreader.engine.feature.ReadingRulerConfig
import com.koodoreader.engine.feature.SpeedReading
import com.koodoreader.engine.layout.CfiAddressing
import com.koodoreader.engine.layout.LayoutLine
import com.koodoreader.engine.layout.LayoutPosition
import com.koodoreader.engine.layout.PaginatorOptions
import com.koodoreader.engine.layout.reader.ChapterLoader
import com.koodoreader.engine.layout.reader.TextLocation
import com.koodoreader.reader.reader.TocMappings
import com.koodoreader.reader.reader.TocPanel
import com.koodoreader.reader.reader.PageTurnHost
import com.koodoreader.reader.reader.rememberPageTurnController
import com.koodoreader.reader.reader.ChapterLoaderProgress
import com.koodoreader.reader.reader.FormatChapterLoaders
import com.koodoreader.reader.reader.IncrementalBookSearch
import com.koodoreader.reader.reader.LayoutSelection
import com.koodoreader.reader.reader.NativeHighlightMatcher
import com.koodoreader.reader.reader.TextLineRenderer
import com.koodoreader.reader.reader.NativeTextReaderScreen
import com.koodoreader.reader.shell.ReaderContentInsetPolicy
import com.koodoreader.reader.shell.darkThemeOf
import com.koodoreader.reader.shell.resolveReaderTheme
import com.koodoreader.core.designsystem.ReaderSettings
import com.koodoreader.reader.shell.ReaderSettingsAdapter
import com.koodoreader.reader.shell.ReaderSettingsStore
import com.koodoreader.reader.shell.ReaderTypography
import com.koodoreader.reader.reader.NoOpAnnotationStore
import com.koodoreader.reader.reader.RoomNoteAnnotationStore
import com.koodoreader.reader.reader.TextSearchHit
import com.koodoreader.reader.reader.TextReaderScreenControl
import com.koodoreader.reader.reader.ReaderControlCenterSheet
import com.koodoreader.reader.reader.ReaderNativeSurfaceObscurer
import com.koodoreader.reader.reader.ReaderFormatKind
import com.koodoreader.reader.reader.ReaderMoreIconWithOverflow
import com.koodoreader.reader.reader.ReaderOverflowItems
import com.koodoreader.reader.reader.ReaderTocPage
import com.koodoreader.reader.reader.ReaderWindowController
import com.koodoreader.reader.reader.BookAnnotationsScreen
import com.koodoreader.reader.reader.BookAnnotationsViewModel
import com.koodoreader.reader.reader.HeaderChromeViewModel
import com.koodoreader.reader.reader.HeaderContext
import com.koodoreader.reader.reader.ChromePosition
import com.koodoreader.reader.reader.ReaderChromeBar
import com.koodoreader.reader.reader.ReadingPace
import com.koodoreader.reader.shell.ReaderFeatureCodec
import com.koodoreader.reader.shell.ReaderFeaturePrefs
import com.koodoreader.reader.shell.ReaderFeatureState
import com.koodoreader.reader.shell.SelectionMenuAction
import com.koodoreader.reader.shell.SelectionMenuActionPrefs
import com.koodoreader.reader.shell.SyncAutoHolder
import com.koodoreader.reader.shell.ReaderTextPipeline
import com.koodoreader.reader.shell.WordBank
import com.koodoreader.engine.link.LinkAction
import com.koodoreader.engine.link.LinkRouter
import com.koodoreader.engine.toc.ChapterText
import com.koodoreader.engine.toc.SearchHit
import com.koodoreader.engine.toc.SearchIndex
import com.koodoreader.engine.toc.SearchQuery
import com.koodoreader.feature.dictionary.DictRepository
import com.koodoreader.feature.translate.AiAssistant
import com.koodoreader.feature.translate.AiOutcome
import com.koodoreader.feature.translate.FullTextTranslationMode
import com.koodoreader.feature.translate.TranslationJobStatus
import com.koodoreader.feature.translate.TranslationPopup
import com.koodoreader.feature.translate.TranslationPopupLabels
import com.koodoreader.feature.tts.ForegroundTtsService
// ic_tts_notification 是 feature/tts 模块的资源（非转置 R：app 模块的 R 不含它），
// 这里用 alias 引用该模块的 R。
import com.koodoreader.feature.tts.R as TtsR
import com.koodoreader.feature.tts.TtsControlUiState
import com.koodoreader.feature.tts.TtsControlSheet
import com.koodoreader.feature.tts.TtsMediaCommand
import com.koodoreader.feature.tts.TtsConfig
import com.koodoreader.feature.tts.TtsHighlightFollower
import com.koodoreader.feature.tts.TtsPlaybackSnapshot
import com.koodoreader.feature.tts.TtsPlaybackState
import com.koodoreader.reader.shell.AiModelPrefs
import com.koodoreader.reader.shell.FontManager
import com.koodoreader.reader.shell.LibraryViewModel
import com.koodoreader.engine.docx.DocxDocument
import com.koodoreader.reader.AppLog
import com.koodoreader.reader.BuildConfig
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.LocalI18n
import com.koodoreader.reader.shell.HighlightReAnchor
import com.koodoreader.reader.shell.ReaderAppearance
import com.koodoreader.reader.shell.ReaderAssetHost
import com.koodoreader.reader.shell.ReaderBottomProgress
import com.koodoreader.reader.shell.ReaderChromeAction
import com.koodoreader.reader.shell.ReaderChromeRevealStrip
import com.koodoreader.reader.shell.ReaderChromeViewModel
import com.koodoreader.reader.shell.ReaderFiles
import com.koodoreader.reader.shell.ReaderHrefJump
import com.koodoreader.reader.shell.ReaderStatusFooter
import com.koodoreader.reader.shell.ReaderPageGesture
import com.koodoreader.reader.shell.ReaderGestureCodec
import com.koodoreader.reader.shell.ReaderGestureMetrics
import com.koodoreader.reader.shell.ReaderGestureRuntime
import com.koodoreader.reader.shell.ReaderPageGestures
import com.koodoreader.reader.shell.ReaderPageTurn
import com.koodoreader.reader.shell.ReaderFirstRunGuide
import com.koodoreader.reader.shell.rememberReaderFirstRunGuide
import com.koodoreader.reader.shell.ReaderProgressMath
import com.koodoreader.reader.shell.BookmarkLogic
import com.koodoreader.reader.shell.BookmarkRibbonOverlay
import com.koodoreader.reader.shell.PullBookmarkGate
import com.koodoreader.reader.shell.BookmarkPullIndicator
import com.koodoreader.reader.shell.pagePullBookmarkGesture
import com.koodoreader.reader.shell.rememberBookmarkPullUiState
import androidx.compose.ui.graphics.graphicsLayer
import com.koodoreader.reader.shell.ReaderProgressPrefs
import com.koodoreader.reader.shell.ReaderPageInfoPrefs
import com.koodoreader.reader.shell.ReaderPageInfoBars
import com.koodoreader.reader.shell.ReaderSelectionCard
import com.koodoreader.reader.shell.ReaderDictionaryBubble
import com.koodoreader.reader.shell.ReaderFootnoteBubble
import com.koodoreader.reader.shell.ReedenSelectionHandle
import com.koodoreader.reader.shell.SelectionLookupPolicy
import com.koodoreader.reader.shell.WebViewTapGate
import com.koodoreader.engine.layout.SelectionGeometry
import com.koodoreader.engine.layout.SelectionVisuals
import com.koodoreader.reader.reader.LineSelectionController
import com.koodoreader.reader.reader.detectReaderTextGestures
import com.koodoreader.reader.shell.ReaderSystemBars
import com.koodoreader.reader.shell.ReaderTapKind
import com.koodoreader.reader.shell.ReaderTapTarget
import com.koodoreader.reader.shell.ReaderTopBar
import com.koodoreader.reader.shell.RememberReadingSession
import com.koodoreader.reader.shell.ShellAppearancePrefs
import com.koodoreader.reader.shell.rememberReaderColorScheme
import com.koodoreader.reader.shell.rememberReaderContentInsets
import com.koodoreader.reader.translate.AppHttpTransport
import com.koodoreader.reader.translate.rememberFullTextTranslationEngine
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.translate.rememberTranslationPopupController
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import com.koodoreader.core.designsystem.MotionTokens
import com.koodoreader.core.designsystem.SpaceTokens
import com.koodoreader.core.ui.component.ErrorState
import com.koodoreader.core.ui.component.SelectionCountBadge
import com.koodoreader.core.ui.component.selectionCharacterCount
import com.koodoreader.core.ui.component.koodoPressScale
import com.koodoreader.core.ui.theme.KoodoChipShape
import com.koodoreader.core.ui.theme.KoodoMotion

/**
 * EPUB 原生阅读屏（步骤③）：Canvas 绘制 [EpubBookSession] 的分页行，
 * 点区翻页（左 1/3 上页 / 右 1/3 下页 / 中 1/3 呼出进度条），进度 = 章 +
 * 百分比，位置 CFI 经 [EpubBookSession.cfiForPage] 读取（翻页即得，后续
 * 标注/书签卡挂持久化）。
 *
 * 分页会话随「文件 + 视口尺寸」重建（旋转/改字号时重新分页）；退出时
 * close 释放归档句柄。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NativeEpubScreen(
    bookKey: String,
    onBack: () -> Unit,
    viewModel: LibraryViewModel = viewModel(),
    /**
     * Optional CFI target to jump to directly (from Notes tab annotation).
     * Takes priority over the stored reading position. Null → resume last-read.
     */
    initialCfi: String? = null,
    /**
     * Navigation to the translation credentials form (设置 → 翻译与 AI).
     * Shown by the popup when no API key is configured; null → hide the link.
     */
    onOpenTranslateSettings: (() -> Unit)? = null,
    /** Opens the chapter editor for the current chapter (native text track). */
    onOpenChapterEditor: (() -> Unit)? = null,
    assets: ReaderAssetHost = ReaderAssetHost.NONE,
) {
    val context = LocalContext.current
    val chromeViewModel: ReaderChromeViewModel = viewModel(
        factory = ReaderChromeViewModel.Factory(context),
    )
    val chromeState by chromeViewModel.state.collectAsStateWithLifecycle()
    val headerViewModel: HeaderChromeViewModel = viewModel(
        factory = HeaderChromeViewModel.Factory(context),
    )
    val headerConfig by headerViewModel.config.collectAsStateWithLifecycle()
    val contentInsets = rememberReaderContentInsets()
    // Right-to-left reading order (manga / Arabic / Hebrew) mirrors the
    // horizontal tap bands once, in the geometry layer.
    val readerLayoutDirection = LocalLayoutDirection.current
    // Display density: converts the reader's sp/dp typography defaults into
    // the pixel values the layout engine and the CSS injection need.
    val density = LocalDensity.current.density
    // The reader-page theme lives here (early in the composable) because the
    // highlight painters below need to know whether the page is dark: the
    // 30%-alpha highlight tints are chosen per mode so a yellow band stays
    // visible on a night page.
    val appearancePrefs = remember(context) { ShellAppearancePrefs(context) }
    DisposableEffect(appearancePrefs) { onDispose { appearancePrefs.close() } }
    // The stored choice (what the theme selector shows) vs the rendered one:
    // while "follow app theme" is on, DEFAULT renders as NIGHT in dark mode.
    val storedReaderThemeKind by appearancePrefs.readerThemeKindFlow.collectAsStateWithLifecycle()
    val readerThemeFollowsApp by appearancePrefs.readerThemeFollowsAppFlow.collectAsStateWithLifecycle()
    val appThemeMode by appearancePrefs.appThemeModeFlow.collectAsStateWithLifecycle()
    val readerThemeKind = resolveReaderTheme(
        storedReaderThemeKind,
        readerThemeFollowsApp,
        appThemeMode.darkThemeOf(isSystemInDarkTheme()),
    )
    val book by viewModel.book(bookKey).collectAsStateWithLifecycle(initialValue = null)
    // 阅读进度（bookKey → 位置 CFI）：非 Room 键值存储，schema.lock 五表保持干净。
    val progressPrefs = remember(context) { ReaderProgressPrefs(context) }
    // P1-5 自动同步：共享进程级控制器；打开书拉取、翻页/关书上传。
    val syncAuto = remember(context) { SyncAutoHolder.get(context) }
    RememberReadingSession(bookKey)
    val file = remember(book?.key, book?.path, book?.format) {
        val b = book ?: return@remember null
        val resolved = ReaderFiles.resolveBookFile(
            booksDir = File(context.filesDir, "books"),
            bookKey = b.key,
            format = b.format,
            recordedPath = b.path,
        ) ?: return@remember null
        // P1-7：私密书密文解到临时文件再打开（明文原样返回）。
        ReaderFiles.decryptForReading(
            booksDir = File(context.filesDir, "books"),
            resolved = resolved,
            cacheDir = context.cacheDir,
        )
    }

    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val featurePrefs = remember(context) { ReaderFeaturePrefs(context) }
    var features by remember { mutableStateOf(featurePrefs.load()) }
    fun commitFeatures(next: ReaderFeatureState) {
        features = next
        featurePrefs.save(next)
        ReaderTextPipeline.setRulesJson(next.textRulesJson, bookKey)
    }
    fun setFontScale(v: Float) {
        commitFeatures(features.copy(fontScale = ReaderFeatureCodec.snappedFontScale(v)))
    }
    val fontScale = features.fontScale
    // The typography the engine and the WebView track both read. The stored
    // settings carry what the old feature state cannot express (the four
    // independent margins, the alignment, the column gap, the author-CSS
    // switch); everything else comes from the feature state, which stays
    // authoritative for the desktop-compatible values.
    val settingsStore = remember(context) { ReaderSettingsStore(context) }
    val settingsScope = rememberCoroutineScope()
    val storedSettings by remember { settingsStore.settings }
        .collectAsStateWithLifecycle(initialValue = ReaderSettings())
    val marginsPrefStore = remember(context) {
        context.getSharedPreferences(ReaderFeaturePrefs.PREFS_NAME, android.content.Context.MODE_PRIVATE)
    }
    var marginsExplicit by remember {
        mutableStateOf(marginsPrefStore.getBoolean(KEY_MARGINS_EXPLICIT, false))
    }
    val readerSettings = remember(features, chromeState.firstLineIndent, storedSettings, marginsExplicit) {
        ReaderSettingsAdapter.toSettings(
            features = features,
            firstLineIndent = chromeState.firstLineIndent,
            stored = storedSettings,
            marginsExplicit = marginsExplicit,
        )
    }

    val readerScheme = rememberReaderColorScheme(readerThemeKind, features.customBackgroundArgb)
    // Whether the reader PAGE is dark. The highlight painters need this: a
    // 30%-alpha yellow over a near-black page is nearly invisible, so the
    // dark-mode tint table is applied instead.
    val readerPageIsDark = readerScheme.background.luminance() < 0.5f
    // One resolver for both pagination and drawing, so a glyph that falls back
    // during measurement is drawn with the same typeface.
    val fontFallback = remember { com.koodoreader.reader.shell.SystemFallbackResolver() }
    DisposableEffect(featurePrefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            features = featurePrefs.load()
            ReaderTextPipeline.setRulesJson(features.textRulesJson, bookKey)
        }
        featurePrefs.register(listener)
        onDispose { featurePrefs.unregister(listener) }
    }
    val format = book?.format?.lowercase()
    // A pre-paginated EPUB (picture book / comic) must be rendered by the
    // WebView track, which implements the author's fixed layout. The reflow
    // engine can only approximate it, so it is the fallback, not the default.
    val fixedLayoutEpub = remember(file, format) {
        val epub = file
        format == "epub" && epub != null && runCatching {
            com.koodoreader.core.importer.EpubChapterLoader.layoutKindOf(epub) ==
                com.koodoreader.core.importer.EpubLayoutKind.FIXED_LAYOUT
        }.getOrDefault(false)
    }
    val useFoliate = ReaderEnginePolicy.useFoliate(format, BuildConfig.READER_ENGINE) || fixedLayoutEpub
    val useNativeTextReader = !fixedLayoutEpub &&
        ReaderEnginePolicy.useChapterLoaderCanvas(format, BuildConfig.READER_ENGINE)
    var chapterLoader by remember { mutableStateOf<ChapterLoader?>(null) }
    var nativeInitialLocation by remember { mutableStateOf(TextLocation("", 0)) }
    var nativeCurrentLocation by remember { mutableStateOf(TextLocation("", 0)) }
    var nativeChapterBar by remember { mutableStateOf("") }
    var nativeFraction by remember { mutableStateOf(0.0) }
    var nativePageLabel by remember { mutableStateOf("") }
    val textReaderControl = remember { TextReaderScreenControl() }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var foliateCfi by remember { mutableStateOf("") }
    var foliateFraction by remember { mutableStateOf(0.0) }
    var foliateLabel by remember { mutableStateOf("") }
    var foliatePageLabel by remember { mutableStateOf("") }
    var foliateLocCurrent by remember { mutableIntStateOf(-1) }
    var foliateLocTotal by remember { mutableIntStateOf(0) }
    var foliateToc by remember { mutableStateOf<List<FoliateHostBridge.TocItem>>(emptyList()) }
    var foliateReady by remember { mutableStateOf(false) }
    var foliateSearchHits by remember { mutableStateOf<List<FoliateHostBridge.SearchHit>>(emptyList()) }
    var foliateSearchJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val searchRequestSeq = remember { java.util.concurrent.atomic.AtomicLong(0L) }
    var selectionExcerpt by remember { mutableStateOf("") }
    // Live character count of the selection while a handle is being dragged.
    // 0 = no live selection (the badge is hidden).
    var selectionCharCount by remember { mutableStateOf(0) }
    var selectionCfi by remember { mutableStateOf("") }
    var showSelectionMenu by remember { mutableStateOf(false) }
    var selectionAdjusting by remember { mutableStateOf(false) }
    var foliateSelectionTouchActive by remember { mutableStateOf(false) }
    var foliateViewBounds by remember { mutableStateOf(Rect.Zero) }
    var nativeViewBounds by remember { mutableStateOf(Rect.Zero) }
    var nativePressLocal by remember { mutableStateOf(Offset.Zero) }
    var footnoteText by remember { mutableStateOf<String?>(null) }
    var pendingFootnoteHref by remember { mutableStateOf<String?>(null) }
    // P0-7: a highlight tap from the WebView is queued here; it is resolved
    // against `bookNotes` in a LaunchedEffect below.
    var pendingAnnotationTap by remember { mutableStateOf<JSONObject?>(null) }
    // P0-7: the open annotation popup (tap an existing highlight band → popup).
    var openAnnotationKey by remember { mutableStateOf<String?>(null) }
    var annotationPopupAnchor by remember {
        mutableStateOf<com.koodoreader.engine.annotate.PopupAnchorRect?>(null)
    }
    var nativeScrollTopPx by remember { mutableStateOf(0f) }
    val showChromeState = remember { mutableStateOf(ReaderPageGestures.CHROME_VISIBLE_ON_OPEN) }
    var showChrome by showChromeState

    // ── Reeden-style persistent header/footer & self-drawn selection state ──
    val pageInfoPrefs = remember(context) { ReaderPageInfoPrefs(context) }
    var pageInfoSettings by remember(pageInfoPrefs) { mutableStateOf(pageInfoPrefs.load()) }
    // New always-on page info and legacy HeaderChromeBar must never render on
    // top of each other (or stack bands over the first line).
    val effectiveHeaderConfig = if (
        headerConfig.enabled && (pageInfoSettings.showHeader || pageInfoSettings.showFooter)
    ) headerConfig.copy(enabled = false) else headerConfig
    LaunchedEffect(headerConfig.enabled, pageInfoSettings.showHeader, pageInfoSettings.showFooter) {
        if (headerConfig.enabled && (pageInfoSettings.showHeader || pageInfoSettings.showFooter)) {
            headerViewModel.update(headerConfig.copy(enabled = false))
        }
    }
    // Dedicated band for Compose page header/footer between system bars and body.
    val bodyDensityPx = LocalDensity.current.density
    val bodyContentInsets = remember(contentInsets, pageInfoSettings.showHeader, pageInfoSettings.showFooter, bodyDensityPx) {
        val extraTopDp = if (pageInfoSettings.showHeader) 22f else 0f
        val extraBottomDp = if (pageInfoSettings.showFooter) 20f else 0f
        contentInsets.copy(
            top = contentInsets.top + androidx.compose.ui.unit.Dp(extraTopDp),
            bottom = contentInsets.bottom + androidx.compose.ui.unit.Dp(extraBottomDp),
            topPx = contentInsets.topPx + (extraTopDp * bodyDensityPx).toInt(),
            bottomPx = contentInsets.bottomPx + (extraBottomDp * bodyDensityPx).toInt(),
        )
    }
    val tapGate = remember { WebViewTapGate() }
    var rootBoxOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    var rootBoxSizePx by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    var foliateSecPage by remember { mutableIntStateOf(0) }
    var foliateSecPages by remember { mutableIntStateOf(0) }
    var foliateSelGeometry by remember { mutableStateOf<FoliateSelectionMenu.RootSelectionGeometry?>(null) }
    var foliateGeomRevision by remember { mutableIntStateOf(0) }
    var foliateLineBoundsPx by remember { mutableStateOf<FloatArray?>(null) }
    var doubleTapLookupSeq by remember { mutableIntStateOf(0) }
    var footnoteBubbleAnchor by remember { mutableStateOf<Rect?>(null) }
    var footnoteJumpHref by remember { mutableStateOf<String?>(null) }
    // Callback slots filled via SideEffect once all states/functions exist, so
    // WebView's touch/event callbacks (created above) can invoke them safely.
    val webOverlayCheckState = remember { mutableStateOf<() -> Boolean>({ false }) }
    val dismissOverlaysAction = remember { mutableStateOf<() -> Unit>({}) }
    val webSingleTapAction = remember { mutableStateOf<(Float, Float) -> Unit>({ _, _ -> }) }
    val rareFontController = remember(context, assets) {
        com.koodoreader.reader.font.RareFontFoliateController(context) { assets }
    }
    DisposableEffect(rareFontController) {
        onDispose { rareFontController.close() }
    }
    val pendingRareGlyphs = remember { mutableStateOf<JSONObject?>(null) }
    val foliateBridge = remember(useFoliate, assets.baseUrl, file) {
        if (!useFoliate || file == null || !assets.available) null
        else FoliateHostBridge(
            context = context,
            baseUrl = assets.baseUrl,
            eventSink = object : FoliateHostBridge.EventSink {
                override fun onEvent(name: String, payload: JSONObject) {
                    when (name) {
                        "relocate" -> {
                            val cfi = payload.optString("cfi", "")
                            val frac = payload.optDouble("fraction", 0.0)
                            val label = payload.optString("label", "")
                            val pageLabel = payload.optString("pageLabel", "")
                            val locCurrent = payload.optInt("locCurrent", -1)
                            val locTotal = payload.optInt("locTotal", 0)
                            val secPage = payload.optInt("secPage", 0)
                            val secPages = payload.optInt("secPages", 0)
                            mainHandler.post {
                                foliateCfi = cfi
                                foliateFraction = frac
                                if (label.isNotBlank()) foliateLabel = label
                                foliatePageLabel = pageLabel
                                foliateLocCurrent = locCurrent
                                foliateLocTotal = locTotal
                                foliateSecPage = secPage
                                foliateSecPages = secPages
                            }
                        }
                        "annotationTap" -> {
                            // P0-7: WebView-track highlight tap. Queue it; the
                            // LaunchedEffect below resolves it against notes.
                            mainHandler.post {
                                tapGate.cancelPendingTap()
                                pendingAnnotationTap = payload
                            }
                        }
                        "selection" -> {
                            val excerpt = payload.optString("excerpt", "")
                            val cfi = payload.optString("cfi", "")
                            val phase = payload.optString("phase", "end")
                            val reason = payload.optString("reason", "longPress")
                            if (phase == "cancel" || reason == "cancel") {
                                mainHandler.post {
                                    tapGate.cancelPendingTap()
                                    // Cancel never opens a card and never wipes
                                    // an already saved highlight; only touch state closes.
                                    foliateSelectionTouchActive = false
                                    showSelectionMenu = false
                                }
                                return
                            }
                            if (!FoliateSelectionMenu.visible(excerpt)) return
                            mainHandler.post {
                                tapGate.cancelPendingTap()
                                selectionExcerpt = excerpt
                                selectionCfi = cfi
                                foliateGeomRevision++
                                when (phase) {
                                    // Finger still down: update highlight/handles ONLY.
                                    "start" -> {
                                        foliateSelectionTouchActive = true
                                        showSelectionMenu = false
                                    }
                                    "update" -> showSelectionMenu = false
                                    // Finger lifted (or double-tap word): show card / dictionary.
                                    else -> {
                                        foliateSelectionTouchActive = false
                                        if (reason == "doubleTap") {
                                            doubleTapLookupSeq++
                                        } else {
                                            showSelectionMenu = true
                                        }
                                    }
                                }
                            }
                        }
                        "interactiveTap" -> {
                            mainHandler.post { tapGate.cancelPendingTap() }
                        }
                        "rareGlyphs" -> {
                            mainHandler.post { pendingRareGlyphs.value = payload }
                        }
                        "footnote" -> {
                            val excerpt = payload.optString("excerpt", "")
                            val href = payload.optString("href", "")
                            val l = payload.optDouble("left", Double.NaN)
                            val t = payload.optDouble("top", Double.NaN)
                            val r = payload.optDouble("right", Double.NaN)
                            val b = payload.optDouble("bottom", Double.NaN)
                            mainHandler.post {
                                tapGate.cancelPendingTap()
                                val originX = foliateViewBounds.left - rootBoxOriginInRoot.x
                                val originY = foliateViewBounds.top - rootBoxOriginInRoot.y
                                val dens = context.resources.displayMetrics.density
                                footnoteBubbleAnchor = if (l.isFinite() && t.isFinite()) {
                                    Rect(
                                        (originX + l * dens).toFloat(),
                                        (originY + t * dens).toFloat(),
                                        (originX + (if (r.isFinite()) r else l) * dens).toFloat(),
                                        (originY + (if (b.isFinite()) b else t) * dens).toFloat(),
                                    )
                                } else null
                                when (val decision = FoliateFootnote.decide(excerpt, href)) {
                                    is FoliateFootnote.Decision.Show -> {
                                        footnoteText = decision.text
                                        footnoteJumpHref = href.takeIf { it.contains('#') || it.endsWith(".xhtml", true) }
                                        showSelectionMenu = false
                                    }
                                    is FoliateFootnote.Decision.Navigate -> {
                                        footnoteText = null
                                        pendingFootnoteHref = decision.href
                                    }
                                    FoliateFootnote.Decision.Ignore -> Unit
                                }
                            }
                        }
                        "toggleChrome" -> mainHandler.post {
                            showChromeState.value = !showChromeState.value
                        }
                    }
                }
            },
        )
    }
    LaunchedEffect(pendingRareGlyphs.value, foliateBridge, foliateReady, rareFontController, features.fontKey) {
        val payload = pendingRareGlyphs.value ?: return@LaunchedEffect
        if (!useFoliate || !foliateReady) return@LaunchedEffect
        rareFontController.onFoliateEvent(payload, { foliateBridge }, features.fontKey)
    }
    DisposableEffect(foliateBridge) {
        val view = foliateBridge?.view
        if (view == null) {
            onDispose { }
        } else {
            var downX = 0f
            var downY = 0f
            view.setOnTouchListener { v, event ->
                val dens = v.resources.displayMetrics.density
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.x
                        downY = event.y
                        val consume = tapGate.onDown(
                            x = event.x,
                            y = event.y,
                            eventTimeMs = event.eventTime,
                            selectionOpen = webOverlayCheckState.value(),
                        )
                        return@setOnTouchListener consume
                    }
                    MotionEvent.ACTION_MOVE -> {
                        return@setOnTouchListener tapGate.shouldConsumeMotionEvent()
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        tapGate.onCancel()
                        return@setOnTouchListener false
                    }
                    MotionEvent.ACTION_UP -> {
                        val upX = event.x
                        val upY = event.y
                        val wasDismissing = tapGate.shouldConsumeMotionEvent()
                        val gestureCfg = ReaderGestureRuntime.config
                        when (
                            val decision = tapGate.onUp(
                                x = upX,
                                y = upY,
                                eventTimeMs = event.eventTime,
                                slopPx = ReaderGestureMetrics.tapSlopPx(dens),
                            )
                        ) {
                            is WebViewTapGate.UpDecision.ConsumeDismiss -> {
                                dismissOverlaysAction.value()
                                return@setOnTouchListener true
                            }
                            is WebViewTapGate.UpDecision.Ignore -> return@setOnTouchListener false
                            is WebViewTapGate.UpDecision.CheckSwipe -> {
                                val swipe = ReaderPageGestures.onHorizontalSwipe(
                                    dx = upX - downX,
                                    dy = upY - downY,
                                    minDx = ReaderGestureMetrics.swipeMinPx(dens),
                                    enabled = gestureCfg.swipePageTurn,
                                )
                                when (swipe) {
                                    ReaderPageGesture.PREV_PAGE -> {
                                        dismissOverlaysAction.value()
                                        v?.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                                        v.post { foliateBridge?.prevPage() }
                                    }
                                    ReaderPageGesture.NEXT_PAGE -> {
                                        dismissOverlaysAction.value()
                                        v?.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                                        v.post { foliateBridge?.nextPage() }
                                    }
                                    else -> Unit
                                }
                                return@setOnTouchListener false
                            }
                            is WebViewTapGate.UpDecision.ScheduleSingleTap -> {
                                val token = decision.token
                                v.postDelayed({
                                    if (tapGate.tryConsumeTap(token, webOverlayCheckState.value())) {
                                        webSingleTapAction.value(upX, upY)
                                    }
                                }, decision.delayMs)
                                return@setOnTouchListener false
                            }
                        }
                    }
                }
                false
            }
            // Android 10+ edge-back would otherwise swallow the left page-turn band.
            val exclusion = com.koodoreader.reader.shell.ReaderGestureExclusion.install(view)
            onDispose {
                view.removeOnLayoutChangeListener(exclusion)
                com.koodoreader.reader.shell.ReaderGestureExclusion.clear(view)
                view.setOnTouchListener(null)
            }
        }
    }
    // 会话按 (文件, 格式, 视口, 字号) 重建：尺寸/字号变化时重新分页。
    //
    // P9-anr (round-2 真机根因): 分页 open 不能跑在主 UI 线程。原实现在
    // remember {} 里内联执行 ReaderSessionFactory.open(...) —— 整本 EPUB
    // 解包 + 逐页分页 + 逐字符 Paint 测量都压在 Compose 的 UI 线程上。JVM
    // 单测用 10 章小 fixture + 确定性 measurer 且 JVM 已热，毫秒级全绿；真机
    // (OPPO PKT110)上冷启动 JIT + 几百页的书要数十秒 → 系统在 5s
    // "Input dispatching timed out" 后强杀进程 (ANR logcat: "MotionEvent
    // action=DOWN ... Waited 5000ms")，即「点开书就 ANR 闪退」。
    // 修复：open 挪进 LaunchedEffect 的 withContext(Dispatchers.IO)。
    // Paint.measureText 走 TextSizeCache (synchronized) — 纯读跨线程安全；
    // UI 线程保持响应，分页期间显示进度条，session 落地后首帧渲染页面。
    // 旧 session 在新 session 替换时关闭，避免归档句柄泄漏。
    var session by remember { mutableStateOf<ReaderSession?>(null) }
    // One light tick per page turn; Compose's haptics respect the OS setting.
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    var epubLayoutRevision by remember { mutableIntStateOf(0) }
    var opening by remember { mutableStateOf(true) }
    // 0f..1f while a TXT/MD streaming index builds (C9); -1 = not indexing.
    var indexingProgress by remember { mutableStateOf(-1f) }
    var openError by remember { mutableStateOf<String?>(null) }
    // 打开失败重试：ErrorState 的 onRetry 递增，作为三个 open LaunchedEffect 的
    // key，使重试重跑打开流程（换书/清错不经过这里）。
    var retryKey by remember { mutableIntStateOf(0) }
    var expandingEpub by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    var showControlCenter by remember { mutableStateOf(false) }
    var showBookAnnotations by remember { mutableStateOf(false) }
    var bookmarkSheetOpen by remember { mutableStateOf(false) }
    val annotationScope = rememberCoroutineScope()
    val bookAnnotations = remember(bookKey) {
        val db = KoodoDatabaseProvider.get(context)
        BookAnnotationsViewModel(
            db.noteDao(),
            db.bookmarkDao(),
            bookKey,
            annotationScope,
            onDeletedNoteKeys = { keys -> com.koodoreader.reader.shell.SyncTombstoneStore.get(context).recordDeletedNoteKeys(keys) },
            onDeletedBookmarkKeys = { keys -> com.koodoreader.reader.shell.SyncTombstoneStore.get(context).recordDeletedBookmarkKeys(keys) },
        )
    }
    val annotationNotes by bookAnnotations.notes.collectAsStateWithLifecycle()
    val annotationBookmarks by bookAnnotations.bookmarks.collectAsStateWithLifecycle()
    val readerActivity = context as? android.app.Activity
    DisposableEffect(readerActivity) {
        onDispose { readerActivity?.let(ReaderWindowController::reset) }
    }
    LaunchedEffect(features.brightness, features.keepScreenOn, features.orientation) {
        readerActivity?.let { ReaderWindowController.apply(it, features) }
    }
    // openKey 变化（翻页不触发；旋转/字号/换文件触发）→ 重新分页。
    val openKey = Triple(
        file,
        viewport,
        listOf(
            format,
            features.fontScale,
            features.lineHeightRatio,
            features.letterSpacingSp,
            features.marginHorizontalPx,
            features.textRulesJson,
            features.columnsPerPage,
            features.fontKey,
            features.paragraphSpacingPx,
            readerSettings.disableAuthorCss,
        ),
    )
    LaunchedEffect(openKey, retryKey, useNativeTextReader) {
        if (useFoliate || useNativeTextReader) {
            if (useNativeTextReader) {
                session?.close()
                session = null
            }
            return@LaunchedEffect
        }
        val (f, vp, rest) = openKey
        val fmt = rest[0] as String?
        if (f == null || vp.width == 0 || vp.height == 0 || fmt == null) {
            session = null
            opening = false
            return@LaunchedEffect
        }
        opening = true
        openError = null
        ReaderTextPipeline.setRulesJson(features.textRulesJson, bookKey)
        val prev = session
        val density = context.resources.displayMetrics.density
        val margin = ReaderFeatureCodec.clampedMargin(features)
        val opened = withContext(Dispatchers.IO) {
            // "openBook" trace section: what OpenEpubBenchmark measures.
            android.os.Trace.beginSection("openBook")
            try {
                runCatching {
                    ReaderSessionFactory.open(
                        format = fmt,
                        file = f,
                        viewportWidthPx = vp.width.toFloat(),
                        viewportHeightPx = vp.height.toFloat(),
                        measurer = com.koodoreader.engine.layout.MemoizingTextMeasurer(
                            AndroidTextMeasurer(
                                density,
                                FontManager.typefaceFor(context, features.fontKey.ifBlank { null }),
                                fontFallback,
                            ),
                        ),
                        // The typography comes from one object, so the four
                        // margins, the column gap and the alignment reach the
                        // engine instead of being lost on the way.
                        options = ReaderTypography.paginatorOptions(
                            density = density,
                            settings = readerSettings,
                        ),
                        progressiveEpub = fmt.equals("epub", ignoreCase = true),
                        disableAuthorCss = readerSettings.disableAuthorCss,
                    )
                }
            } finally {
                android.os.Trace.endSection()
            }
        }
        opened.exceptionOrNull()?.let { err ->
            AppLog.e("NativeEpub", "paginate failed: ${f.name}", err)
            openError = err.message ?: err.javaClass.simpleName
        }
        val s = opened.getOrNull()
        if (s != null) {
            session = s
            prev?.close()
        } else {
            session = null
        }
        opening = false
    }

    LaunchedEffect(openKey, retryKey, useNativeTextReader, initialCfi, book?.key) {
        if (!useNativeTextReader) {
            chapterLoader?.close()
            chapterLoader = null
            return@LaunchedEffect
        }
        val (f, vp, rest) = openKey
        val fmt = rest[0] as String?
        if (f == null || vp.width == 0 || vp.height == 0 || fmt == null) {
            chapterLoader?.close()
            chapterLoader = null
            opening = false
            return@LaunchedEffect
        }
        opening = true
        openError = null
        indexingProgress = if (fmt.equals("txt", true) || fmt.equals("md", true) ||
            fmt.equals("markdown", true)
        ) 0f else -1f
        val prevLoader = chapterLoader
        val opened = withContext(Dispatchers.IO) {
            // Same "openBook" section: the native-text track's open cost.
            android.os.Trace.beginSection("openBook")
            try {
                runCatching {
                    FormatChapterLoaders.open(
                        fmt,
                        f,
                        onIndexingProgress = { progress -> indexingProgress = progress },
                        context = context,
                    )
                }
            } finally {
                android.os.Trace.endSection()
            }
        }
        indexingProgress = -1f
        opened.exceptionOrNull()?.let { err ->
            AppLog.e("NativeEpub", "chapter loader open failed: ${f.name}", err)
            openError = err.message ?: err.javaClass.simpleName
        }
        val loader = opened.getOrNull()
        if (loader != null) {
            prevLoader?.close()
            // D-EDIT-02: wrap the loader so the text rules (regex replace/
            // delete with group references and arithmetic) apply to the
            // native text track's pagination too, not just TTS/foliate.
            chapterLoader = if (features.textRulesJson.isNotBlank()) {
                com.koodoreader.reader.reader.TextRulesChapterLoader(loader, features.textRulesJson, bookKey)
            } else {
                loader
            }
            val resume = initialCfi?.takeIf { it.isNotBlank() }
                ?: book?.key?.let { progressPrefs.cfiOf(it) }
            val explicitNonNative = initialCfi?.takeIf { target ->
                val point = NativeHighlightMatcher.startPointOrNull(target)
                point == null || CfiAddressing.fromCfi(point) == null
            }
            nativeInitialLocation = if (explicitNonNative != null) {
                val frac = withContext(Dispatchers.IO) {
                    storedFractionForCfiFromDb(
                        KoodoDatabaseProvider.get(context),
                        bookKey,
                        explicitNonNative,
                    )
                } ?: progressPrefs.fractionOf(bookKey)
                BookmarkLogic.textLocationForFraction(
                    loader.descriptors().map { it.id to it.charCount },
                    frac,
                )
            } else {
                ChapterLoaderProgress.initialLocation(loader, resume)
            }
            nativeChapterBar = ChapterLoaderProgress.chapterBarLabel(
                loader,
                nativeInitialLocation.chapterId,
            )
        } else {
            chapterLoader = null
        }
        opening = false
    }

    DisposableEffect(chapterLoader) {
        // 捕获 effect key 对应的值：onDispose 必须关「这个 effect 当时看到的
        // loader」，而不是状态变量的当前值——否则 loader 从 null → 新实例时
        // （每次打开书都会发生），旧 effect 的 disposal 会把刚打开的新 zip
        // 关掉，阅读器第一次读章就抛 "zip file closed"（真机必现崩溃）。
        val openedLoader = chapterLoader
        onDispose { openedLoader?.close() }
    }

    LaunchedEffect(foliateBridge, file, format, initialCfi, useFoliate, retryKey) {
        if (!useFoliate) return@LaunchedEffect
        if (foliateBridge == null || file == null || format == null) {
            if (file != null && !assets.available) {
                openError = "engine unavailable"
            }
            opening = false
            return@LaunchedEffect
        }
        opening = true
        openError = null
        foliateReady = false
        val opened = withContext(Dispatchers.IO) {
            runCatching {
                val published = if (format == "docx") {
                    val html = DocxDocument.htmlFromFile(file)
                    val tmp = File(context.cacheDir, "$bookKey.html")
                    tmp.writeText(html)
                    assets.publish(tmp) ?: error("publish failed")
                } else {
                    assets.publish(file) ?: error("publish failed")
                }
                foliateBridge.bootstrap()
                foliateBridge.open(
                    published,
                    format,
                    txtChapterRegex = com.koodoreader.reader.shell.TxtChapterRules(context).parserRegex,
                )
                val items = foliateBridge.toc()
                val resume = initialCfi?.takeIf { it.isNotBlank() }
                    ?: progressPrefs.cfiOf(bookKey)
                if (!resume.isNullOrBlank()) {
                    if (BookmarkLogic.isNativeKernelCfi(resume)) {
                        // Foliate's DOM CFI parser cannot resolve native [2,0] CFIs.
                        val frac = withContext(Dispatchers.IO) {
                            storedFractionForCfiFromDb(
                                KoodoDatabaseProvider.get(context),
                                bookKey,
                                resume,
                            )
                        } ?: progressPrefs.fractionOf(bookKey)
                        foliateBridge.goToFraction(frac)
                    } else {
                        foliateBridge.goTo(resume)
                        // A stale CFI (the book was re-imported, or the spine
                        // changed) resolves to an out-of-range index, and the
                        // engine then navigates nowhere — fall back to stored
                        // note percentage or the start of the book.
                        if (!foliateBridge.hasContent()) {
                            val fallbackFrac = if (initialCfi != null) {
                                withContext(Dispatchers.IO) {
                                    storedFractionForCfiFromDb(
                                        KoodoDatabaseProvider.get(context),
                                        bookKey,
                                        initialCfi,
                                    )
                                } ?: 0.0
                            } else {
                                0.0
                            }
                            AppLog.w("NativeEpub", "resume cfi did not resolve, using fraction fallback")
                            if (fallbackFrac > 0.0) foliateBridge.goToFraction(fallbackFrac)
                            else foliateBridge.goToIndex(0)
                        }
                    }
                }
                items
            }
        }
        opened.exceptionOrNull()?.let { err ->
            AppLog.e("NativeEpub", "foliate open failed: ${file.name}", err)
            openError = err.message ?: err.javaClass.simpleName
            foliateToc = emptyList()
            foliateReady = false
        }
        opened.getOrNull()?.let {
            foliateToc = it
            foliateReady = true
        }
        opening = false
    }

    DisposableEffect(foliateBridge, file) {
        onDispose {
            foliateBridge?.close()
            file?.let { assets.release(it) }
        }
    }
    LaunchedEffect(foliateCfi, foliateFraction, useFoliate, book?.key) {
        if (!useFoliate) return@LaunchedEffect
        val key = book?.key ?: return@LaunchedEffect
        if (foliateCfi.isNotBlank()) {
            progressPrefs.save(key, foliateCfi, foliateFraction)
            // P1-5：进度变化 → 实时上传（防抖，仅自动同步开启时生效）。
            syncAuto.onProgressChanged()
        }
    }

    // P1-5：打开书 → 拉取云端进度；离开阅读器（关闭书）→ 上传进度。
    LaunchedEffect(book?.key) {
        val key = book?.key ?: return@LaunchedEffect
        syncAuto.onBookOpened()
    }
    DisposableEffect(Unit) {
        onDispose { syncAuto.onBookClosed() }
    }

    val currentPageState = remember { mutableIntStateOf(0) }
    // The page being left, so the turn can draw it under the new one.
    var previousPage by remember { mutableIntStateOf(0) }
    var currentPage by currentPageState


    // Canvas EPUB：首章快开 → 后台按批补章；CFI 锚点保持当前页，并尽早恢复书签/进度 CFI。
    LaunchedEffect(session, openKey, useFoliate, initialCfi, book?.key) {
        if (useFoliate) return@LaunchedEffect
        val epub = session as? EpubBookSession ?: return@LaunchedEffect
        if (epub.isFullyLoaded) {
            expandingEpub = false
            return@LaunchedEffect
        }
        val targetCfi = initialCfi?.takeIf { it.isNotBlank() }
            ?: book?.key?.let { progressPrefs.cfiOf(it) }
        expandingEpub = true
        while (!epub.isFullyLoaded) {
            if (targetCfi != null) {
                val jump = withContext(Dispatchers.IO) { epub.pageForCfi(targetCfi) }
                if (jump != null) {
                    currentPage = jump.coerceIn(0, (epub.pageCount - 1).coerceAtLeast(0))
                }
            }
            val anchorCfi = withContext(Dispatchers.IO) {
                epub.cfiForPage(currentPageState.intValue)
            }
            val more = withContext(Dispatchers.IO) {
                epub.expandRemaining(batchSize = 6)
            }
            epubLayoutRevision = epub.layoutRevision()
            if (anchorCfi != null) {
                val restored = withContext(Dispatchers.IO) { epub.pageForCfi(anchorCfi) }
                if (restored != null) {
                    currentPage = restored.coerceIn(0, (epub.pageCount - 1).coerceAtLeast(0))
                }
            }
            if (!more) break
        }
        if (targetCfi != null) {
            val pg = withContext(Dispatchers.IO) { epub.pageForCfi(targetCfi) }
            if (pg != null) {
                currentPage = pg.coerceIn(0, (epub.pageCount - 1).coerceAtLeast(0))
            } else {
                val fraction = if (initialCfi.isNullOrBlank()) {
                    book?.key?.let { progressPrefs.fractionOf(it) } ?: 0.0
                } else {
                    withContext(Dispatchers.IO) {
                        storedFractionForCfiFromDb(
                            KoodoDatabaseProvider.get(context),
                            bookKey,
                            targetCfi,
                        )
                    } ?: 0.0
                }
                if (fraction > 0.0) {
                    currentPage = (fraction * epub.pageCount).toInt()
                        .coerceIn(0, (epub.pageCount - 1).coerceAtLeast(0))
                }
            }
        }
        expandingEpub = false
    }

    // 打开恢复：优先用 initialCfi（笔记跳转），否则按上次位置 CFI 落页（无进度 → 第 0 页）。
    // P9-anr (round-2): resumePage 是**扫描全书找目标 CFI → 页**，几百页的书
    // 在主线程跑会再次 ANR — 与 session.open 同理，放 IO。
    var progressArmed by remember { mutableStateOf(false) }
    LaunchedEffect(session, epubLayoutRevision) {
        progressArmed = false
        val s = session ?: return@LaunchedEffect
        if (s is EpubBookSession && !s.isFullyLoaded) return@LaunchedEffect
        val explicitTarget = initialCfi?.takeIf { it.isNotBlank() }
        val target = explicitTarget
            ?: book?.key?.let { progressPrefs.cfiOf(it) }
        // CFI 失效时按保存的百分比（或目标笔记/书签自带 percentage）兜底。
        val pg = withContext(Dispatchers.IO) {
            val fallbackFraction = if (explicitTarget == null) {
                book?.key?.let { progressPrefs.fractionOf(it) } ?: 0.0
            } else {
                storedFractionForCfiFromDb(
                    KoodoDatabaseProvider.get(context),
                    bookKey,
                    explicitTarget,
                ) ?: 0.0
            }
            s.resumePage(target, fallbackFraction)
        }
        currentPage = pg
        progressArmed = true
    }
    // 翻页写回进度。重新分页完成前不写，避免旧页码覆盖已保存的 CFI。
    LaunchedEffect(session, currentPage, progressArmed) {
        if (!progressArmed) return@LaunchedEffect
        val key = book?.key ?: return@LaunchedEffect
        val s = session ?: return@LaunchedEffect
        if (s.pageCount > 0) {
            s.cfiForPage(currentPage)?.let { cfi ->
                progressPrefs.save(key, cfi, ReaderProgressMath.fraction(currentPage, s.pageCount))
                // P1-5：Canvas 轨进度变化 → 实时上传（防抖）。
                syncAuto.onProgressChanged()
            }
        }
    }

    val pageCount = remember(session, epubLayoutRevision) { session?.pageCount ?: 0 }
    // The page-turn controller: it decides what a tap means while an animation
    // is running. A tap during an animation is queued, not started, so the two
    // pages are never drawn at once — the after-image the acceptance case
    // forbids.
    val turnController = rememberPageTurnController(
        transition = if (features.eink) PageTransition.NONE else readerSettings.pageTransition,
        onTurn = { forward ->
            val target = if (forward) currentPage + 1 else currentPage - 1
            if (target in 0 until pageCount) {
                previousPage = currentPage
                currentPage = target
            }
        },
    )
    DisposableEffect(foliateBridge, useFoliate, useNativeTextReader, pageCount) {
        ReaderPageTurn.bind { gesture ->
            when (gesture) {
                ReaderPageGesture.PREV_PAGE -> {
                    haptics.performHapticFeedback(
                        androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove,
                    )
                    tapGate.cancelPendingTap()
                    dismissOverlaysAction.value()
                    when {
                        useFoliate -> foliateBridge?.prevPage()
                        useNativeTextReader -> textReaderControl.goPrevious()
                        currentPageState.intValue > 0 -> currentPageState.intValue--
                    }
                    true
                }
                ReaderPageGesture.NEXT_PAGE -> {
                    haptics.performHapticFeedback(
                        androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove,
                    )
                    tapGate.cancelPendingTap()
                    dismissOverlaysAction.value()
                    when {
                        useFoliate -> foliateBridge?.nextPage()
                        useNativeTextReader -> textReaderControl.goNext()
                        currentPageState.intValue < pageCount - 1 -> currentPageState.intValue++
                    }
                    true
                }
                else -> false
            }
        }
        onDispose { ReaderPageTurn.unbind() }
    }
    val lines = session?.pageLines(currentPage) ?: emptyList()
    val cfi = if (pageCount > 0) session?.cfiForPage(currentPage) else null

    // ── 书签 ──────────────────────────────────────────────────────────────
    val db: KoodoDatabase = KoodoDatabaseProvider.get(context)
    var bookmarkFlash by remember { mutableStateOf(false) }

    // P9-r3-T-mv0hf34m-3j1k07: 替换 9 处 MainScope().launch → readerScope.launch.
    // readerScope 由 Composition 持有，离开 Composition (Activity finish 或导航离开)
    // 时自动取消 —— 避免 Activity 泄漏与配置变更 (旋转/字号) 时协程错过取消时机。
    val readerScope = rememberCoroutineScope()
    // 保存/返回提示 snackbar。
    val snackbarHostState = remember { SnackbarHostState() }
    val i18nState = LocalI18n.current
    val nativeAnnotationStore = remember(chapterLoader, bookKey, readerScope) {
        val loader = chapterLoader ?: return@remember null
        RoomNoteAnnotationStore(bookKey, loader, db.noteDao(), readerScope, db.bookmarkDao())
    }
    LaunchedEffect(pendingFootnoteHref) {
        val href = pendingFootnoteHref ?: return@LaunchedEffect
        if (href.isBlank()) return@LaunchedEffect
        withContext(Dispatchers.IO) { runCatching { foliateBridge?.goTo(href) } }
        pendingFootnoteHref = null
    }

    val bookmarkAddedMsg = t("Bookmark added")
    val bookmarkRemovedMsg = t("Bookmark removed")
    val bookmarkExistsMsg = t("Bookmark already on this page")
    val noteEmptyMsg = t("Please enter a note")
    val noteSavedMsg = t("Note saved")

    fun showReaderMessage(message: String) {
        readerScope.launch {
            snackbarHostState.showSnackbar(message = message, duration = SnackbarDuration.Short)
        }
    }

    fun nativeWholeBookFraction(loader: ChapterLoader, loc: TextLocation): Double {
        val descs = loader.descriptors()
        val idx = descs.indexOfFirst { it.id == loc.chapterId }
        if (idx < 0 || descs.isEmpty()) return nativeFraction.coerceIn(0.0, 1.0)
        val totalChars = descs.sumOf { it.charCount.coerceAtLeast(0).toLong() }
        if (totalChars > 0L) {
            val before = descs.take(idx).sumOf { it.charCount.coerceAtLeast(0).toLong() }
            return ((before + loc.start.coerceAtLeast(0)) / totalChars.toDouble()).coerceIn(0.0, 1.0)
        }
        return ChapterLoaderProgress.progressFraction(loader, loc).coerceIn(0.0, 1.0)
    }

    fun currentBookmarkAnchor(): Triple<String, String, String>? {
        when {
            useFoliate -> {
                if (foliateCfi.isBlank()) return null
                return Triple(foliateCfi, foliateLabel, foliateFraction.coerceIn(0.0, 1.0).toString())
            }
            useNativeTextReader -> {
                val loader = chapterLoader ?: return null
                val loc = nativeCurrentLocation.takeIf { it.chapterId.isNotBlank() }
                    ?: nativeInitialLocation.takeIf { it.chapterId.isNotBlank() }
                    ?: return null
                val c = ChapterLoaderProgress.cfiForLocation(loader, loc) ?: return null
                val chapter = ChapterLoaderProgress.chapterBarLabel(loader, loc.chapterId)
                return Triple(c, chapter, nativeWholeBookFraction(loader, loc).toString())
            }
            else -> {
                val s = session ?: return null
                if (s.pageCount <= 0) return null
                val c = s.cfiForPage(currentPage) ?: return null
                val chapterIdx = if (s is PagedDocumentSession) s.chapterOf(currentPage)
                    else (0 until s.chapterCount)
                        .lastOrNull { ch -> s.pageOfChapter(ch) <= currentPage } ?: 0
                return Triple(
                    c,
                    s.chapterLabel(chapterIdx),
                    ((currentPage + 1).toFloat() / s.pageCount).toString(),
                )
            }
        }
    }

    val bookmarkAnchor = remember(
        useFoliate,
        useNativeTextReader,
        foliateCfi,
        foliateLabel,
        foliateFraction,
        nativeCurrentLocation,
        nativeInitialLocation,
        chapterLoader,
        session,
        currentPage,
    ) {
        currentBookmarkAnchor()
    }
    val bookmarkedEntity = annotationBookmarks.firstOrNull {
        bookmarkAnchor != null && BookmarkLogic.bookmarkMatchesPosition(it.cfi, bookmarkAnchor.first)
    }

    fun bookmarkAutoLabel(anchor: Triple<String, String, String>): String? {
        return when {
            useFoliate -> anchor.second.ifBlank { null }
            useNativeTextReader -> {
                val loader = chapterLoader ?: return anchor.second.ifBlank { null }
                val loc = nativeCurrentLocation.takeIf { it.chapterId.isNotBlank() }
                    ?: nativeInitialLocation
                ChapterLoaderProgress.excerptAt(loader, loc, maxLen = 40)
                    .trim()
                    .let { com.koodoreader.core.common.Utf16Clusters.takeSafe(it, 20) }
                    .ifBlank { anchor.second }
                    .ifBlank { null }
            }
            else -> lines.firstOrNull { it.text.isNotBlank() }
                ?.text?.trim()?.let { com.koodoreader.core.common.Utf16Clusters.takeSafe(it, 20) }?.ifBlank { null }
                ?: anchor.second.ifBlank { null }
        }
    }

    fun ensureBookmarkPresent(showFeedback: Boolean = true) {
        val anchor = currentBookmarkAnchor() ?: return
        val existing = annotationBookmarks.firstOrNull {
            BookmarkLogic.bookmarkMatchesPosition(it.cfi, anchor.first)
        }
        if (existing != null) {
            if (showFeedback) showReaderMessage(bookmarkExistsMsg)
            return
        }
        val entity = BookmarkEntity(
            key = System.currentTimeMillis().toString(),
            bookKey = bookKey,
            cfi = anchor.first,
            label = bookmarkAutoLabel(anchor),
            percentage = anchor.third,
            chapter = anchor.second,
        )
        readerScope.launch {
            db.bookmarkDao().upsert(entity)
            if (showFeedback) {
                bookmarkFlash = true
                snackbarHostState.showSnackbar(message = bookmarkAddedMsg, duration = SnackbarDuration.Short)
                delay(1500)
                bookmarkFlash = false
            }
        }
    }

    fun toggleBookmarkAtCurrentPage() {
        val anchor = currentBookmarkAnchor()
        val existing = if (anchor != null) {
            annotationBookmarks.firstOrNull { BookmarkLogic.bookmarkMatchesPosition(it.cfi, anchor.first) }
        } else {
            bookmarkedEntity
        }
        if (existing != null) {
            com.koodoreader.reader.shell.SyncTombstoneStore.get(context).recordDeletedBookmarkKeys(listOf(existing.key))
            readerScope.launch {
                db.bookmarkDao().deleteByKey(existing.key)
                bookmarkFlash = false
                snackbarHostState.showSnackbar(message = bookmarkRemovedMsg, duration = SnackbarDuration.Short)
            }
        } else {
            ensureBookmarkPresent()
        }
    }

    /** Pull-to-bookmark commit: toggles bookmark on this page (add when absent, remove when present). */
    fun toggleBookmarkFromPull() {
        val anchor = currentBookmarkAnchor()
        val existing = if (anchor != null) {
            annotationBookmarks.firstOrNull { BookmarkLogic.bookmarkMatchesPosition(it.cfi, anchor.first) }
        } else {
            bookmarkedEntity
        }
        when (BookmarkLogic.pullBookmarkAction(commit = true, alreadyBookmarked = existing != null)) {
            BookmarkPullAction.REMOVE -> {
                if (existing != null) {
                    com.koodoreader.reader.shell.SyncTombstoneStore.get(context).recordDeletedBookmarkKeys(listOf(existing.key))
                    readerScope.launch { db.bookmarkDao().deleteByKey(existing.key) }
                }
            }
            BookmarkPullAction.ADD -> ensureBookmarkPresent(showFeedback = false)
            BookmarkPullAction.NONE -> Unit
        }
    }

    fun applyReaderThemeChoice(kind: ThemeKind) {
        appearancePrefs.readerThemeFollowsApp = false
        // Save custom-background cleanup under the OLD theme key first so
        // recordFont records the outgoing theme's font, not the incoming one.
        if (features.customBackgroundArgb != null) {
            val next = features.copy(customBackgroundArgb = null)
            features = next
            featurePrefs.save(next)
        }
        appearancePrefs.readerThemeKind = kind
        com.koodoreader.reader.shell.FontThemeScope.restoreForTheme(context, kind)
    }

    // ── 全页高亮集合（blockIndex → 是否需要画背景色） ─────────────────────────
    // 监听 noteDao：新增/删除笔记都自动触发重渲染
    val bookNotes by db.noteDao().observeForBook(bookKey)
        .collectAsStateWithLifecycle(initialValue = emptyList())

    fun fallbackFractionForCfi(targetCfi: String): Double {
        val s = session
        val nativePage = if (!useFoliate && !useNativeTextReader && s != null) {
            runCatching { s.pageForCfi(targetCfi) }.getOrNull()
        } else {
            null
        }
        val stored = bookNotes.map { it.cfi to it.percentage } +
            annotationBookmarks.map { it.cfi to it.percentage }
        return BookmarkLogic.fallbackFractionForCfi(
            targetCfi = targetCfi,
            stored = stored,
            nativePage = nativePage,
            nativePageCount = s?.pageCount ?: 0,
        )
    }

    // P0-7: resolve a queued WebView highlight tap now that `bookNotes`,
    // `density` and the view bounds are all in scope.
    LaunchedEffect(pendingAnnotationTap, bookNotes, foliateViewBounds, density) {
        val tap = pendingAnnotationTap ?: return@LaunchedEffect
        pendingAnnotationTap = null
        val tapCfi = tap.optString("cfi", "")
        val match = bookNotes.firstOrNull { note ->
            note.cfi == tapCfi ||
                com.koodoreader.reader.reader.NativeHighlightMatcher.matches(
                    tapCfi, note.cfi.orEmpty(),
                )
        } ?: return@LaunchedEffect
        val start = FoliateSelectionMenu.anchorPx(
            androidx.compose.ui.geometry.Offset(
                tap.optDouble("left", 0.0).toFloat(),
                tap.optDouble("top", 0.0).toFloat(),
            ),
            foliateViewBounds.left, foliateViewBounds.top, density,
        )
        val end = FoliateSelectionMenu.anchorPx(
            androidx.compose.ui.geometry.Offset(
                tap.optDouble("right", 0.0).toFloat(),
                tap.optDouble("bottom", 0.0).toFloat(),
            ),
            foliateViewBounds.left, foliateViewBounds.top, density,
        )
        openAnnotationKey = match.key
        annotationPopupAnchor = com.koodoreader.engine.annotate.PopupAnchorRect(
            start.x, start.y, end.x, end.y,
        )
    }

    val highlightBlockColors: Map<Int, Long> = remember(bookNotes, session, currentPage) {
        val s = session ?: return@remember emptyMap()
        val layout = s.layoutResult() ?: return@remember emptyMap()
        bookNotes.mapNotNull { note ->
            val cfi = note.cfi ?: return@mapNotNull null
            val point = NativeHighlightMatcher.startPointOrNull(cfi) ?: return@mapNotNull null
            val pos = CfiAddressing.fromCfi(point, layout) ?: return@mapNotNull null
            val line = layout.lineAt(pos) ?: return@mapNotNull null
            if (line.page == currentPage) {
                line.blockIndex to HighlightPalette.paintArgb(note.color, readerPageIsDark)
            } else {
                null
            }
        }.toMap()
    }

    // ── 全文搜索 ──────────────────────────────────────────────────────────────
    var showSearch by remember { mutableStateOf(false) }
    // P9-anr (round-3): 全书文本拼接 + SearchIndex 构建在**首次组合**时跑在主
    // 线程 —— 几百章的书上可能 1s+ 卡顿；挪 IO + IO-dispatched LaunchedEffect
    // 让构建期间 searchIndex 暂为空（搜索按钮在 ready 后自动可用，
    // remember key = bookKey/session 不变则不重复构建）。
    var searchIndex by remember { mutableStateOf<SearchIndex?>(null) }
    LaunchedEffect(bookKey, session) {
        val s = session ?: run { searchIndex = null; return@LaunchedEffect }
        if (s.chapterCount == 0) { searchIndex = null; return@LaunchedEffect }
        searchIndex = withContext(Dispatchers.IO) {
            val chapters = (0 until s.chapterCount).map { i ->
                ChapterText(
                    spineIndex = i,
                    title = s.chapterLabel(i),
                    text = s.chapterText(i),
                    cfiStart = "epubcfi(/6/${i + 1})",
                )
            }
            SearchIndex.build(bookKey, chapters)
        }
    }
    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
    var nativeSearchHits by remember { mutableStateOf<List<TextSearchHit>>(emptyList()) }

    fun clearFoliateSearch() {
        runCatching { foliateBridge?.clearSearch() }
    }

    fun closeSearchPanel() {
        showSearch = false
        foliateSearchJob?.cancel()
        foliateSearchJob = null
        searchRequestSeq.incrementAndGet()
        clearFoliateSearch()
    }

    LaunchedEffect(showSearch) {
        if (!showSearch) {
            foliateSearchJob?.cancel()
            foliateSearchJob = null
            clearFoliateSearch()
        }
    }

    fun doSearch(overrideQuery: String? = null) {
        val q = (overrideQuery ?: searchQuery).trim()
        val seq = searchRequestSeq.incrementAndGet()
        if (q.isEmpty()) {
            foliateSearchJob?.cancel()
            foliateSearchJob = null
            clearFoliateSearch()
            return
        }
        if (useNativeTextReader) {
            val loader = chapterLoader ?: return
            readerScope.launch {
                val hitsFound = withContext(Dispatchers.Default) {
                    val hits = mutableListOf<TextSearchHit>()
                    IncrementalBookSearch.search(q, loader).collect { hits += it }
                    hits
                }
                if (seq == searchRequestSeq.get()) nativeSearchHits = hitsFound
            }
            return
        }
        if (useFoliate) {
            val bridge = foliateBridge ?: return
            foliateSearchJob?.cancel()
            clearFoliateSearch()
            foliateSearchJob = readerScope.launch {
                val hitsFound = withContext(Dispatchers.IO) {
                    runCatching { bridge.search(q) }.getOrDefault(emptyList())
                }
                if (seq == searchRequestSeq.get() && q == searchQuery.trim()) {
                    foliateSearchHits = hitsFound
                }
            }
            return
        }
        val index = searchIndex ?: return
        readerScope.launch {
            val found = withContext(Dispatchers.Default) {
                index.search(SearchQuery(bookKey, q))
            }
            if (seq == searchRequestSeq.get()) searchResults = found
        }
    }

    // One-shot search handoff: wait until THIS track is ready, and only consume
    // an offer belonging to this book (never consume while track is not ready).
    val searchTrackReady = when {
        useFoliate -> foliateReady
        useNativeTextReader -> chapterLoader != null
        else -> searchIndex != null
    }
    LaunchedEffect(bookKey, searchTrackReady) {
        if (!searchTrackReady) return@LaunchedEffect
        val pending = com.koodoreader.reader.shell.PendingReaderSearch.consumeFor(bookKey) ?: return@LaunchedEffect
        if (pending.isBlank()) return@LaunchedEffect
        dismissOverlaysAction.value()
        val q = pending.trim()
        searchQuery = q
        showSearch = true
        doSearch(q)
    }

    fun jumpToCfi(cfi: String) {
        if (cfi.isBlank()) return
        dismissOverlaysAction.value()
        when {
            useFoliate -> readerScope.launch(Dispatchers.IO) {
                runCatching {
                    val bridge = foliateBridge ?: return@runCatching
                    if (BookmarkLogic.isNativeKernelCfi(cfi)) {
                        bridge.goToFraction(fallbackFractionForCfi(cfi))
                    } else {
                        bridge.goTo(cfi)
                    }
                }
            }
            useNativeTextReader -> {
                val loader = chapterLoader ?: return
                val point = NativeHighlightMatcher.startPointOrNull(cfi)
                if (point != null && CfiAddressing.fromCfi(point) != null) {
                    val loc = ChapterLoaderProgress.initialLocation(loader, point)
                    nativeInitialLocation = loc
                    textReaderControl.jumpTo(loc)
                } else {
                    val loc = BookmarkLogic.textLocationForFraction(
                        loader.descriptors().map { it.id to it.charCount },
                        fallbackFractionForCfi(cfi),
                    )
                    nativeInitialLocation = loc
                    textReaderControl.jumpTo(loc)
                }
            }
            else -> {
                val s = session ?: return
                val point = NativeHighlightMatcher.startPointOrNull(cfi) ?: cfi
                val frac = fallbackFractionForCfi(cfi)
                readerScope.launch {
                    val page = withContext(Dispatchers.IO) {
                        s.resumePage(point, fallbackFraction = frac)
                    }
                    currentPage = page
                }
            }
        }
    }

    fun jumpToHit(hit: SearchHit) {
        dismissOverlaysAction.value()
        val s = session
        if (s == null || hit.cfiTarget.isBlank()) {
            if (s != null) currentPage = s.pageOfChapter(hit.spineIndex)
        } else {
            readerScope.launch {
                val page = withContext(Dispatchers.IO) {
                    s.resumePage(hit.cfiTarget) ?: s.pageOfChapter(hit.spineIndex)
                }
                currentPage = page
            }
        }
        closeSearchPanel()
    }

    fun jumpToFoliateHit(hit: FoliateHostBridge.SearchHit) {
        val target = hit.cfi.ifBlank { hit.href }
        if (target.isBlank()) return
        dismissOverlaysAction.value()
        readerScope.launch(Dispatchers.IO) { runCatching { foliateBridge?.goTo(target) } }
        clearFoliateSearch()
        closeSearchPanel()
    }

    fun jumpToNativeSearchHit(hit: TextSearchHit) {
        closeSearchPanel()
        dismissOverlaysAction.value()
        nativeInitialLocation = TextLocation(hit.chapterId, hit.start)
        textReaderControl.jumpTo(nativeInitialLocation)
    }

    // ── 双击选词 + 高亮/笔记 ────────────────────────────────────────────────
    var selectedLine: LayoutLine? by remember { mutableStateOf(null) }
    val selectionMeasurePaint = remember { android.graphics.Paint() }
    // Unique, non-overlapping document-global coordinate space across blocks:
    // (block.globalStart + line.start). `line.position.charOffset` is the line's
    // block-local start offset (`l.start`), so CFI offsets add local line offset.
    val lineSel = remember(session) {
        val layoutBlocks = session?.layoutResult()?.blocks.orEmpty()
        LineSelectionController(lineStartOf = { l ->
            val blockBase = layoutBlocks.getOrNull(l.blockIndex)?.globalStart ?: l.start
            blockBase + l.start
        })
    }
    var lineSelRevision by remember { mutableIntStateOf(0) }
    var nativeSelectingInProgress by remember { mutableStateOf(false) }
    var nativeHandleDragging by remember { mutableStateOf(false) }
    var imagePreview by remember { mutableStateOf<LayoutLine?>(null) }
    var footnoteBody by remember { mutableStateOf<String?>(null) }
    var showAi by remember { mutableStateOf(false) }
    var aiQuestion by remember { mutableStateOf("") }
    var aiAnswer by remember { mutableStateOf("") }
    var aiBusy by remember { mutableStateOf(false) }
    // The in-flight AI request; cancelling it stops the stream/HTTP call
    // (D-AI-02: 生成中可取消).
    var aiJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var showNoteDialog by remember { mutableStateOf(false) }
    var noteText by remember { mutableStateOf("") }
    // P1-12: which secondary actions the selection menu offers. Read once per
    // screen and refreshed from Settings; the colour row and Delete stay fixed.
    val selectionActionPrefs = remember(context) { SelectionMenuActionPrefs(context) }
    var selectionActions by remember(selectionActionPrefs) {
        mutableStateOf(selectionActionPrefs.load())
    }
    // The user can change the set in Settings while a book stays open; the
    // screen is not recreated on return, so re-read when the menu opens.
    LaunchedEffect(showSelectionMenu) {
        if (showSelectionMenu) selectionActions = selectionActionPrefs.load()
    }
    // 字典
    val dictRepo = remember(context) {
        DictRepository(context.applicationContext.filesDir)
    }
    var showDictDialog by remember { mutableStateOf(false) }
    var dictResultText by remember { mutableStateOf("") }
    var dictLoading by remember { mutableStateOf(false) }
    /** The word the current popup is about, and whether it is in the word list. */
    var dictHeadword by remember { mutableStateOf("") }
    var dictSaved by remember { mutableStateOf(false) }
    // 翻译弹窗（P6 feature/translate）：弹窗本身 stateless，这里是选词源宿主。
    // 控制器持有加密凭据库 + 历史库，选词菜单一键触发翻译。
    val translateController = rememberTranslationPopupController(context)
    val translateState by translateController.state.collectAsStateWithLifecycle()
    // 全文翻译（P1-2 feature/translate）：段级编排引擎（并发限流 + 段落缓存 +
    // 失败降级 + 续译）。凭据/缓存库在此绑定，屏幕只提供章节文本并渲染图层。
    val fullTextEngine = rememberFullTextTranslationEngine(context)
    val fullTextState by fullTextEngine.state.collectAsStateWithLifecycle()
    // 目录
    var showToc by remember { mutableStateOf(false) }
    // 高亮颜色（0 = 黄色 default）
    // 0=yellow 1=green 2=pink 3=blue
    var selectedHighlightColor by remember { mutableStateOf(0) }

    // ── 全文翻译（Foliate 轨道：DOM 级段后插译 / 对照 / 仅译文替换） ──────────────
    val ftSpineIndex = BookmarkLogic.foliateSpineIndex(foliateCfi)
    val ftMode = features.fullTextTranslationMode
    // Trigger chapter translation job on chapter/mode change (engine caches paragraphs).
    LaunchedEffect(useFoliate, ftMode, ftSpineIndex, bookKey) {
        if (!useFoliate) return@LaunchedEffect
        val bridge = foliateBridge ?: return@LaunchedEffect
        if (ftMode.isEmpty()) {
            withContext(Dispatchers.IO) {
                runCatching { bridge.applyChapterTranslations("[]", "", -1) }
            }
            return@LaunchedEffect
        }
        val rawText = withContext(Dispatchers.IO) {
            runCatching { bridge.currentChapterText(ftSpineIndex?.toString() ?: foliateCfi) }.getOrDefault("")
        }
        // Engine currentChapterText already runs the same DOM text rules as screen.
        val purified = rawText
        if (purified.isBlank()) return@LaunchedEffect
        val modeEnum = FullTextTranslationMode.fromName(ftMode) ?: FullTextTranslationMode.INLINE
        fullTextEngine.translateChapter(
            bookKey = bookKey,
            chapterIndex = ftSpineIndex ?: 0,
            chapterLabel = foliateLabel.ifBlank { i18nState.localization.t("Chapter") },
            text = purified,
            mode = modeEnum,
        )
    }
    // Push completed/cached translated segments into Foliate DOM as they arrive (debounced).
    LaunchedEffect(useFoliate, ftMode, ftSpineIndex, fullTextState.segments) {
        if (!useFoliate || ftMode.isEmpty()) return@LaunchedEffect
        val bridge = foliateBridge ?: return@LaunchedEffect
        kotlinx.coroutines.delay(220)
        val translated = fullTextState.segments.filter { !it.translatedText.isNullOrBlank() }
        val arr = org.json.JSONArray()
        for (seg in translated) {
            arr.put(org.json.JSONObject().put("orig", seg.text).put("trans", seg.translatedText ?: ""))
        }
        withContext(Dispatchers.IO) {
            runCatching { bridge.applyChapterTranslations(arr.toString(), ftMode, ftSpineIndex ?: -1) }
        }
    }

    // ── TTS 朗读 ─────────────────────────────────────────────────────────────
    var showTtsControl by remember { mutableStateOf(false) }
    var showBookImages by remember { mutableStateOf(false) }
    var offlineReviewOpen by remember { mutableStateOf(false) }
    var offlineReviewInitialText by remember { mutableStateOf("") }
    val offlineProgressPrefs = remember(context) { com.koodoreader.reader.shell.ReaderProgressPrefs(context) }
    var offlineFraction by remember(bookKey) { mutableStateOf(offlineProgressPrefs.fractionOf(bookKey).toFloat()) }
    val isOfflinePhysicalBook = book?.format.equals("physical", ignoreCase = true)
    var showTextRules by remember { mutableStateOf(false) }
    var ttsSessionActive by remember { mutableStateOf(false) }
    val ttsSpineRef = remember { java.util.concurrent.atomic.AtomicInteger(0) }
    var connectedTtsSvc by remember { mutableStateOf<ForegroundTtsService?>(null) }
    // Block index of the sentence being spoken, for the native text highlight.
    var ttsHighlightBlock by remember { mutableStateOf<Int?>(null) }

    // TTS 长任务用了 ServiceConnection 30 次重试循环，明显长于 readerScope 的平均寿命，
    // 单独的 ttsScope 拿 cancellation 语义专门驱动 (含 setHostCommandListener 嵌套回调 line 313)。
    val ttsScope = rememberCoroutineScope()

    val ttsServiceConn = remember(context) {
        object : android.content.ServiceConnection {
            override fun onServiceConnected(
                name: android.content.ComponentName,
                service: android.os.IBinder,
            ) {
                connectedTtsSvc = (service as ForegroundTtsService.LocalBinder).service()
            }
            override fun onServiceDisconnected(name: android.content.ComponentName) {
                connectedTtsSvc = null
            }
        }
    }

    fun startTts() {
        if (useFoliate) {
            val bridge = foliateBridge ?: return
            if (ttsSessionActive && connectedTtsSvc != null) {
                showTtsControl = true
                return
            }
            if (connectedTtsSvc == null) {
                context.bindService(
                    android.content.Intent(context, ForegroundTtsService::class.java),
                    ttsServiceConn,
                    android.content.Context.BIND_AUTO_CREATE,
                )
            }
            ttsScope.launch {
                val initialCfi = foliateCfi
                ttsSpineRef.set(BookmarkLogic.foliateSpineIndex(initialCfi) ?: 0)
                val rawInitial = withContext(Dispatchers.IO) { bridge.currentChapterText(initialCfi) }
                // Already purified by engine's DOM text-rule pipeline.
                val chapterText = rawInitial
                if (chapterText.isBlank()) {
                    android.widget.Toast.makeText(context, i18nState.localization.t("No readable text for TTS"), android.widget.Toast.LENGTH_SHORT).show()
                    return@launch
                }
                for (i in 0 until 30) { if (connectedTtsSvc != null) break; delay(100) }
                val svc = connectedTtsSvc ?: return@launch

                fun loadAdjacentTtsChapter(forward: Boolean) {
                    ttsScope.launch {
                        delay(200)
                        val res = withContext(Dispatchers.IO) {
                            bridge.adjacentChapterText(ttsSpineRef.get().toString(), forward)
                        }
                        if (res.first >= 0 && res.second.isNotBlank()) {
                            val clean = res.second
                            if (clean.isNotBlank()) {
                                ttsSpineRef.set(res.first)
                                val label = res.third.ifBlank { i18nState.localization.t("Reading") }
                                // Load audio queue first, then move Foliate screen (fixed
                                // numeric goToIndex), then start speaking.
                                svc.loadChapter(bookKey, BookTitleCleaner.shortTitle(book?.name), label, clean)
                                withContext(Dispatchers.IO) {
                                    runCatching { bridge.goToIndex(res.first) }
                                }
                                svc.play()
                                ttsSessionActive = true
                            }
                        }
                    }
                }
                svc.setHostCommandListener { cmd ->
                    if (cmd == TtsMediaCommand.NEXT) loadAdjacentTtsChapter(true)
                    else if (cmd == TtsMediaCommand.PREVIOUS) loadAdjacentTtsChapter(false)
                }
                svc.loadChapter(
                    bookKey,
                    BookTitleCleaner.shortTitle(book?.name),
                    foliateLabel.ifBlank { i18nState.localization.t("Reading") },
                    chapterText,
                )
                svc.play()
                ttsSessionActive = true
                showTtsControl = true
            }
            return
        }
        if (useNativeTextReader) {
            val loader = chapterLoader ?: return
            val chapterId = nativeCurrentLocation.chapterId.ifBlank { return }
            if (connectedTtsSvc == null) {
                context.bindService(
                    android.content.Intent(context, ForegroundTtsService::class.java),
                    ttsServiceConn,
                    android.content.Context.BIND_AUTO_CREATE,
                )
            }
            ttsScope.launch {
                // chapterLoader is already wrapped by TextRulesChapterLoader.
                val chapterText = withContext(Dispatchers.IO) {
                    loader.load(chapterId).blocks.joinToString("\n") { it.text }
                }
                if (chapterText.isBlank()) return@launch
                for (i in 0 until 30) { if (connectedTtsSvc != null) break; delay(100) }
                val svc = connectedTtsSvc ?: return@launch
                val label = ChapterLoaderProgress.chapterBarLabel(loader, chapterId)
                svc.setHostCommandListener { cmd ->
                    if (cmd == TtsMediaCommand.NEXT) {
                        readerScope.launch {
                            delay(300)
                            textReaderControl.goNext()
                            val nextId = textReaderControl.currentChapterId()
                            if (nextId.isBlank()) return@launch
                            val nextText = withContext(Dispatchers.IO) {
                                loader.load(nextId).blocks.joinToString("\n") { it.text }
                            }
                            if (nextText.isNotBlank()) {
                                svc.loadChapter(
                                    bookKey,
                                    book?.name ?: "",
                                    ChapterLoaderProgress.chapterBarLabel(loader, nextId),
                                    nextText,
                                )
                                svc.play()
                            }
                        }
                    }
                }
                svc.loadChapter(bookKey, book?.name ?: "", label, chapterText)
                svc.play()
                ttsSessionActive = true
                showTtsControl = true
            }
            return
        }
        val s = session ?: return
        val chapterIdx = (0 until s.chapterCount)
            .lastOrNull { c -> s.pageOfChapter(c) <= currentPage } ?: 0
        val chapterText = s.chapterText(chapterIdx) // session spine already applies textTransform
        if (chapterText.isBlank()) return
        if (connectedTtsSvc == null) {
            context.bindService(
                android.content.Intent(context, ForegroundTtsService::class.java),
                ttsServiceConn,
                android.content.Context.BIND_AUTO_CREATE,
            )
        }
        ttsScope.launch {
            for (i in 0 until 30) { if (connectedTtsSvc != null) break; delay(100) }
            val svc = connectedTtsSvc ?: return@launch
            svc.setHostCommandListener { cmd ->
                if (cmd == TtsMediaCommand.NEXT) {
                    readerScope.launch {
                        delay(300)
                        if (currentPage < s.pageCount - 1) {
                            currentPage++
                            val nextIdx = (0 until s.chapterCount)
                                .lastOrNull { c -> s.pageOfChapter(c) <= currentPage }
                                ?: s.chapterCount - 1
                            val nextText = s.chapterText(nextIdx)
                            if (nextText.isNotBlank()) {
                                svc.loadChapter(bookKey, book?.name ?: "", s.chapterLabel(nextIdx), nextText)
                                svc.play()
                            }
                        }
                    }
                }
            }
            svc.loadChapter(bookKey, book?.name ?: "", s.chapterLabel(chapterIdx), chapterText)
            svc.play()
            ttsSessionActive = true
            showTtsControl = true
        }
    }

    fun stopTts() {
        connectedTtsSvc?.stop()
        showTtsControl = false
        ttsSessionActive = false
    }

    DisposableEffect(ttsServiceConn) {
        onDispose { runCatching { context.unbindService(ttsServiceConn) } }
    }

    fun isAlreadyHighlighted(line: LayoutLine): Boolean =
        line.blockIndex in highlightBlockColors

    fun currentSelectionCfi(): String {
        if (selectionCfi.isNotBlank()) return selectionCfi
        if (useNativeTextReader) {
            val loc = textReaderControl.selectionLocation ?: return ""
            val loader = chapterLoader ?: return ""
            return ChapterLoaderProgress.cfiRangeForLocation(loader, loc).orEmpty()
        }
        val line = selectedLine ?: return if (useFoliate) foliateCfi else ""
        return CfiAddressing.toCfi(LayoutPosition(
            line.position.spineIndex,
            line.position.elementIndex,
            line.position.charOffset,
        ))
    }

    fun currentSelectionText(): String {
        if (useNativeTextReader && textReaderControl.selectionText.isNotBlank()) {
            return textReaderControl.selectionText
        }
        return selectionExcerpt.ifBlank { selectedLine?.text.orEmpty() }
    }

    /**
     * Whether the current selection already carries a highlight.
     *
     * The Foliate/WebView path can answer this from the selection line
     * ([isAlreadyHighlighted]) or by comparing CFIs. The NATIVE text-reader
     * path has no [selectedLine] — its highlights live in the `notes` table
     * keyed by a range CFI (legacy rows: the start point), so the selection's
     * own range CFI is matched exactly against the stored CFIs.
     *
     * Without this branch the native path always reported "not highlighted",
     * so re-highlighting an already-highlighted range inserted a SECOND,
     * overlapping highlight instead of offering "Delete".
     */
    fun isSelectionHighlighted(): Boolean {
        val cfi = currentSelectionCfi()
        if (cfi.isNotBlank()) {
            val storedCfis = bookNotes.mapNotNull { it.cfi }
            if (storedCfis.any { NativeHighlightMatcher.matches(cfi, it) }) return true
        }
        return selectionCfi.isBlank() && selectedLine?.let { isAlreadyHighlighted(it) } == true
    }

    fun highlightCss(color: Long): String = HighlightPalette.readerCss(color, readerPageIsDark)

    fun noteMetaForCurrentPosition(): NoteMeta {
        when {
            useFoliate -> {
                val spineIdx = BookmarkLogic.foliateSpineIndex(foliateCfi)
                    ?: foliateToc.indexOfFirst { it.label == foliateLabel }.takeIf { it >= 0 }
                    ?: 0
                return NoteMeta(
                    chapter = foliateLabel,
                    chapterIndex = spineIdx.toLong(),
                    percentage = foliateFraction.coerceIn(0.0, 1.0).toString(),
                )
            }
            useNativeTextReader -> {
                val loc = textReaderControl.selectionLocation ?: nativeCurrentLocation
                val loader = chapterLoader
                if (loader != null) {
                    val idx = loader.descriptors().indexOfFirst { it.id == loc.chapterId }.coerceAtLeast(0)
                    return NoteMeta(
                        chapter = ChapterLoaderProgress.chapterBarLabel(loader, loc.chapterId)
                            .ifBlank { loc.chapterId },
                        chapterIndex = idx.toLong(),
                        percentage = nativeWholeBookFraction(loader, loc).toString(),
                    )
                }
                return NoteMeta(
                    chapter = nativeChapterBar,
                    chapterIndex = 0L,
                    percentage = nativeFraction.coerceIn(0.0, 1.0).toString(),
                )
            }
            else -> {
                val s = session
                val chapterIdx = when {
                    s is PagedDocumentSession -> s.chapterOf(currentPage)
                    s != null -> (0 until s.chapterCount)
                        .lastOrNull { c -> s.pageOfChapter(c) <= currentPage } ?: 0
                    else -> 0
                }
                return NoteMeta(
                    chapter = s?.chapterLabel(chapterIdx).orEmpty().ifBlank { foliateLabel },
                    chapterIndex = chapterIdx.toLong(),
                    percentage = ((currentPage + 1).toFloat() / (s?.pageCount ?: 1).coerceAtLeast(1)).toString(),
                )
            }
        }
    }

    fun matchingNotesForCfi(cfi: String): List<NoteEntity> {
        if (cfi.isBlank()) return emptyList()
        return bookNotes.filter { e ->
            val stored = e.cfi
            stored != null && (
                stored == cfi ||
                    NativeHighlightMatcher.matches(cfi, stored) ||
                    NativeHighlightMatcher.matches(stored, cfi)
                )
        }
    }

    fun saveHighlight(colorIdx: Int = 0) {
        val excerpt = currentSelectionText().trim()
        val cfi = currentSelectionCfi()
        if (excerpt.isEmpty() && cfi.isBlank()) return
        val palette = listOf(
            HighlightColor.YELLOW,
            HighlightColor.GREEN,
            HighlightColor.PINK,
            HighlightColor.BLUE,
        )
        val color = palette.getOrElse(colorIdx) { HighlightColor.YELLOW }.code.toLong()
        // D-NT-01: never overwrite an existing thought or partially-overlapping highlight.
        // Only recolor an exact pure-highlight row; otherwise insert a new independent row.
        val existingPlain = if (cfi.isNotBlank()) {
            bookNotes.firstOrNull { it.cfi == cfi && it.notes.isNullOrBlank() }
        } else {
            null
        }
        val meta = noteMetaForCurrentPosition()
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val entity = if (existingPlain != null) {
            existingPlain.copy(color = color)
        } else {
            NoteEntity(
                key = nextLocalAnnotationKey(),
                bookKey = bookKey,
                date = today,
                chapter = meta.chapter,
                chapterIndex = meta.chapterIndex,
                text = excerpt,
                cfi = cfi.ifBlank { null },
                notes = "",  // empty = plain highlight
                percentage = meta.percentage,
                color = color,
            )
        }
        readerScope.launch {
            db.noteDao().upsert(entity)
            snackbarHostState.showSnackbar(
                message = i18nState.localization.t("Highlight saved"),
                duration = SnackbarDuration.Short,
            )
            val targetCfi = entity.cfi.orEmpty()
            if (useFoliate && targetCfi.isNotBlank()) {
                withContext(Dispatchers.IO) {
                    runCatching { foliateBridge?.addHighlight(targetCfi, highlightCss(color)) }
                }
            }
        }
        showSelectionMenu = false
        if (useNativeTextReader) {
            textReaderControl.selectionLocation = null
            textReaderControl.selectionText = ""
        }
    }

    fun deleteHighlight() {
        val cfi = currentSelectionCfi()
        if (cfi.isBlank()) {
            showSelectionMenu = false
            return
        }
        // Only remove plain-highlight rows. Rows that carry a written thought must
        // never lose their thought text because the user tapped "delete highlight".
        val matching = matchingNotesForCfi(cfi)
        val plainRows = matching.filter { it.notes.isNullOrBlank() }
        val keptThoughtRows = matching.filter { !it.notes.isNullOrBlank() }
        if (plainRows.isNotEmpty()) {
            com.koodoreader.reader.shell.SyncTombstoneStore.get(context)
                .recordDeletedNoteKeys(plainRows.map { it.key })
        }
        readerScope.launch {
            plainRows.forEach { db.noteDao().deleteByKey(it.key) }
            if (useNativeTextReader) {
                textReaderControl.selectionLocation = null
                textReaderControl.selectionText = ""
            }
            if (useFoliate) {
                val keptCfis = keptThoughtRows.mapNotNull { it.cfi }.toSet()
                val toRemove = plainRows.mapNotNull { it.cfi }.distinct().filter { it !in keptCfis }
                withContext(Dispatchers.IO) {
                    toRemove.forEach { target ->
                        runCatching { foliateBridge?.removeHighlight(target) }
                    }
                    for (t in keptThoughtRows) {
                        val tc = t.cfi.orEmpty()
                        if (tc.isNotBlank()) {
                            runCatching {
                                foliateBridge?.addHighlight(tc, HighlightPalette.readerCss(t.color, readerPageIsDark))
                            }
                        }
                    }
                }
            }
            showSelectionMenu = false
        }
    }

    fun lookupDictionary() {
        val word = currentSelectionText().trim().takeIf { it.isNotEmpty() } ?: return
        dictHeadword = word
        dictSaved = false
        dictResultText = ""
        dictLoading = true
        // Show the non-modal dictionary bubble right away (selection highlight
        // stays alive behind it) instead of a modal AlertDialog.
        showSelectionMenu = false
        showDictDialog = true
        readerScope.launch {
            val lookup = withContext(Dispatchers.IO) {
                com.koodoreader.reader.reader.ReaderDictionaryLookup.lookup(dictRepo, word)
            }
            dictResultText = when (lookup) {
                com.koodoreader.reader.reader.DictionaryLookupResult.Empty -> ""
                is com.koodoreader.reader.reader.DictionaryLookupResult.Found ->
                    lookup.definition.trim().ifEmpty { "【${lookup.headword}】" }
                is com.koodoreader.reader.reader.DictionaryLookupResult.Suggestions ->
                    lookup.suggestions.joinToString(" · ").ifBlank {
                        i18nState.localization.t("No dictionary installed")
                    }
                is com.koodoreader.reader.reader.DictionaryLookupResult.NotFound -> {
                    val hasDict = dictRepo.dicts().any { it.enabled }
                    if (hasDict) {
                        i18nState.localization.t("Word not found in dictionary")
                    } else {
                        i18nState.localization.t("No dictionary installed")
                    }
                }
            }
            dictLoading = false
        }
    }

    fun startTranslation() {
        val raw = currentSelectionText().trim().takeIf { it.isNotEmpty() } ?: return
        // Display text is already purified once by its render pipeline.
        val cfi = currentSelectionCfi()
        translateController.show(raw, bookKey = bookKey, cfi = cfi)
        showSelectionMenu = false
        showDictDialog = false
        readerScope.launch { translateController.translate() }
    }

    fun saveNote() {
        val cleanNote = noteText.trim()
        if (cleanNote.isEmpty()) {
            showReaderMessage(noteEmptyMsg)
            return
        }
        val excerpt = currentSelectionText().trim()
        val cfi = currentSelectionCfi().ifBlank {
            when {
                useFoliate -> foliateCfi
                useNativeTextReader -> chapterLoader?.let { l ->
                    textReaderControl.selectionLocation?.let { loc ->
                        ChapterLoaderProgress.cfiForLocation(l, loc)
                    }
                }.orEmpty()
                else -> session?.cfiForPage(currentPage).orEmpty()
            }
        }
        // D-NT-01: each new thought on the same passage is its own row so overlapping
        // notes remain viewable and exportable separately. Editing of an existing note
        // happens by explicit row key in notes center / per-book notes panel.
        val meta = noteMetaForCurrentPosition()
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val entity = NoteEntity(
            key = nextLocalAnnotationKey(),
            bookKey = bookKey,
            date = today,
            chapter = meta.chapter,
            chapterIndex = meta.chapterIndex,
            text = excerpt,
            cfi = cfi.ifBlank { null },
            notes = cleanNote,
            percentage = meta.percentage,
            color = HighlightColor.YELLOW.code.toLong(),
        )
        readerScope.launch {
            db.noteDao().upsert(entity)
            val targetCfi = entity.cfi.orEmpty()
            if (useFoliate && targetCfi.isNotBlank()) {
                val css = HighlightPalette.readerCss(entity.color, readerPageIsDark)
                withContext(Dispatchers.IO) {
                    runCatching { foliateBridge?.addHighlight(targetCfi, css) }
                }
            }
            snackbarHostState.showSnackbar(
                message = noteSavedMsg,
                duration = SnackbarDuration.Short,
            )
        }
        showNoteDialog = false
        noteText = ""
        showSelectionMenu = false
        if (useNativeTextReader) {
            textReaderControl.selectionLocation = null
            textReaderControl.selectionText = ""
        }
    }

    /**
     * Runs one configurable selection action (P1-12).
     *
     * Every branch is the exact body the menu used to hardcode, so making the
     * row configurable cannot change what an action does — only whether it is
     * offered.
     */
    fun runSelectionAction(action: SelectionMenuAction, clipboard: ClipboardManager) {
        when (action) {
            SelectionMenuAction.COPY -> {
                clipboard.setText(AnnotatedString(currentSelectionText()))
                showSelectionMenu = false
            }
            SelectionMenuAction.SEARCH -> {
                val q = currentSelectionText()
                dismissOverlaysAction.value()
                searchQuery = q
                showSearch = true
                doSearch(q)
            }
            SelectionMenuAction.DICTIONARY -> lookupDictionary()
            SelectionMenuAction.TRANSLATE -> startTranslation()
            SelectionMenuAction.NOTE -> {
                // Start a fresh note entry so stacking multiple notes on the same
                // passage creates separate entries rather than duplicating/overwriting.
                noteText = ""
                showSelectionMenu = false
                showNoteDialog = true
            }
            // 快速高亮：直接上默认黄色高亮（色点行可选其它颜色）。
            SelectionMenuAction.HIGHLIGHT -> {
                saveHighlight(0)
            }
            SelectionMenuAction.SHARE -> {
                val text = currentSelectionText().trim()
                if (text.isNotEmpty()) {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, text)
                    }
                    context.startActivity(Intent.createChooser(intent, null))
                }
                showSelectionMenu = false
            }
            // 引用卡片：摘录渲染成图片分享（纯文本布局可单测）。
            SelectionMenuAction.QUOTE_CARD -> {
                val cardContent = QuoteCardText.build(currentSelectionText(), book?.name, book?.author)
                val shared = if (cardContent != null) QuoteCardRenderer.share(context, cardContent) else false
                if (!shared) {
                    android.widget.Toast.makeText(context, i18nState.localization.t("Export failed"), android.widget.Toast.LENGTH_SHORT).show()
                }
                showSelectionMenu = false
            }
        }
    }

    /**
     * P0-7: the note whose stored CFI starts at [line]'s block, if any.
     *
     * The tap handler asks this before deciding the tap is a plain page turn:
     * a tap on a highlighted line opens the annotation popup, and a tap on an
     * un-highlighted line falls through to the normal gesture.
     */
    fun annotationOnLine(line: LayoutLine): com.koodoreader.core.data.entity.NoteEntity? {
        val s = session ?: return null
        val layout = s.layoutResult() ?: return null
        return bookNotes.firstOrNull { note ->
            val cfi = note.cfi ?: return@firstOrNull false
            val point = com.koodoreader.reader.reader.NativeHighlightMatcher.startPointOrNull(cfi)
                ?: return@firstOrNull false
            val pos = com.koodoreader.engine.layout.CfiAddressing.fromCfi(point, layout)
                ?: return@firstOrNull false
            val noteLine = layout.lineAt(pos)
            noteLine != null && noteLine.blockIndex == line.blockIndex && noteLine.page == line.page
        }
    }

    /**
     * The anchor rect for [note]'s popup, in the canvas's local coordinates.
     *
     * Resolves the note's CFI to the line it starts on and returns that line's
     * rect; null when the anchor cannot be resolved (the note points at a line
     * that is not in the current layout).
     */
    fun annotationAnchorRect(
        note: com.koodoreader.core.data.entity.NoteEntity,
    ): com.koodoreader.engine.annotate.PopupAnchorRect? {
        val s = session ?: return null
        val layout = s.layoutResult() ?: return null
        val cfi = note.cfi ?: return null
        val point = com.koodoreader.reader.reader.NativeHighlightMatcher.startPointOrNull(cfi)
            ?: return null
        val pos = com.koodoreader.engine.layout.CfiAddressing.fromCfi(point, layout) ?: return null
        val line = layout.lineAt(pos) ?: return null
        if (line.page != currentPage) return null
        return com.koodoreader.engine.annotate.PopupAnchorRect(
            left = line.x,
            top = line.y,
            right = line.rightPx,
            bottom = line.y + line.height,
        )
    }

    fun openAnnotationPopup(note: com.koodoreader.core.data.entity.NoteEntity) {
        val rect = annotationAnchorRect(note) ?: return
        openAnnotationKey = note.key
        annotationPopupAnchor = rect
    }

    fun openUri(uri: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)))
        }
    }

    fun handleLink(href: String) {
        when (val action = LinkRouter.DEFAULT.route(href)) {
            is LinkAction.OpenBrowser -> openUri(action.uri)
            is LinkAction.OpenBrowserIntent -> openUri(action.uri)
            is LinkAction.InternalJump -> {
                val s = session ?: return
                currentPage = s.resumePage(action.sourceHref)
            }
            is LinkAction.Footnote -> footnoteBody = action.text
            LinkAction.None -> {
                val s = session ?: return
                val hrefs = (0 until s.chapterCount).map { s.chapterHref(it) }
                // Fragment-only hrefs ("#note1") need the chapter we are in.
                val currentChapter = if (s is PagedDocumentSession) {
                    s.chapterOf(currentPage)
                } else {
                    (0 until s.chapterCount)
                        .lastOrNull { c -> s.pageOfChapter(c) <= currentPage } ?: 0
                }
                val target = ReaderHrefJump.resolve(href, hrefs, currentChapter)
                if (target != null) {
                    currentPage = target.fragment
                        ?.let { s.pageOfAnchor(target.chapterIndex, it) }
                        ?: s.pageOfChapter(target.chapterIndex)
                } else {
                    openUri(href)
                }
            }
        }
    }

    fun lookupFootnote(number: Int): String {
        val s = session ?: return "[$number]"
        val idx = if (s is PagedDocumentSession) s.chapterOf(currentPage)
        else (0 until s.chapterCount).lastOrNull { c -> s.pageOfChapter(c) <= currentPage } ?: 0
        val text = s.chapterText(idx)
        val match = Regex("\\[$number\\]\\s*([^\\[]{8,800})").find(text)
        return match?.groupValues?.getOrNull(1)?.trim() ?: "[$number]"
    }

    fun runAi(summarize: Boolean) {
        aiJob?.cancel()
        aiJob = readerScope.launch {
            aiBusy = true
            try {
                if (!summarize && aiQuestion.isBlank()) {
                    aiAnswer = "Please enter a question"
                    return@launch
                }
                val chapterText = withContext(Dispatchers.IO) {
                    when {
                        useFoliate -> {
                            val bridge = foliateBridge
                            if (bridge == null) {
                                ""
                            } else {
                                val target = foliateCfi.ifBlank {
                                    (BookmarkLogic.foliateSpineIndex(foliateCfi) ?: 0).toString()
                                }
                                runCatching { bridge.currentChapterText(target) }.getOrDefault("")
                            }
                        }
                        useNativeTextReader -> {
                            val loader = chapterLoader
                            val id = nativeCurrentLocation.chapterId.ifBlank { nativeInitialLocation.chapterId }
                            if (loader == null || id.isBlank()) {
                                ""
                            } else {
                                runCatching {
                                    loader.load(id).blocks.joinToString("\n") { b -> b.text }
                                }.getOrDefault("")
                            }
                        }
                        else -> {
                            val s = session
                            if (s == null) {
                                ""
                            } else {
                                val idx = if (s is PagedDocumentSession) s.chapterOf(currentPage)
                                    else (0 until s.chapterCount).lastOrNull { c -> s.pageOfChapter(c) <= currentPage } ?: 0
                                s.chapterText(idx)
                            }
                        }
                    }
                }
                // All three tracks already apply rules once in their own pipeline
                // (engine DOM rules / TextRulesChapterLoader / session textTransform).
                val excerpt = com.koodoreader.core.common.Utf16Clusters.takeSafe(chapterText, 6_000)
                if (excerpt.isBlank()) {
                    aiAnswer = "No readable chapter text"
                    return@launch
                }
                val assistant = AiAssistant(AiModelPrefs(context).load(), AppHttpTransport())
                val out = if (summarize) {
                    assistant.summarize(excerpt)
                } else {
                    assistant.ask(aiQuestion, excerpt)
                }
                aiAnswer = when (out) {
                    is AiOutcome.Success -> out.text
                    AiOutcome.NotConfigured -> "Configure an AI service"
                    is AiOutcome.Failure -> out.detail
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                aiAnswer = e.message ?: e.javaClass.simpleName
            } finally {
                aiBusy = false
            }
        }
    }

    /** Cancels the in-flight AI request (D-AI-02). */
    fun cancelAi() {
        aiJob?.cancel()
        aiJob = null
        aiBusy = false
    }

    val lineMeasure: (LayoutLine, String) -> Float = remember(selectionMeasurePaint, features.fontKey, context) {
        { line, text ->
            selectionMeasurePaint.textSize = line.fontSizePx
            selectionMeasurePaint.typeface = FontManager.typefaceFor(context, features.fontKey.ifBlank { null })
            selectionMeasurePaint.measureText(text)
        }
    }

    fun syncNativePagedSelection() {
        val s = session ?: return
        val lines = s.pageLines(currentPage)
        val excerpt = lineSel.excerpt(lines)
        selectionExcerpt = excerpt
        lineSelRevision++
        selectionCharCount = if (nativeSelectingInProgress) excerpt.length else 0
        val firstLine = lines.firstOrNull { lineSel.intersects(it) }
            ?: lines.firstOrNull { it.imageSrc == null && lineSel.start in lineSel.globalStartOf(it)..lineSel.globalEndOf(it) }
            ?: lines.firstOrNull { it.imageSrc == null }
        if (firstLine != null && lineSel.hasSelection) {
            selectedLine = firstLine
            val localInLine = lineSel.localStartIn(firstLine)
            // position.charOffset is the line's start offset inside its block;
            // localInLine is the selection's offset relative to the line start.
            val blockCharOffset = (firstLine.position.charOffset + localInLine)
                .coerceIn(0, firstLine.end)
            selectionCfi = CfiAddressing.toCfi(
                LayoutPosition(firstLine.position.spineIndex, firstLine.position.elementIndex, blockCharOffset),
            )
        } else {
            selectionCfi = ""
        }
    }

    fun clearActiveSelection() {
        showSelectionMenu = false
        showDictDialog = false
        selectionAdjusting = false
        nativeSelectingInProgress = false
        nativeHandleDragging = false
        selectionCharCount = 0
        selectionExcerpt = ""
        selectionCfi = ""
        selectedLine = null
        lineSel.clear()
        lineSelRevision++
        textReaderControl.selectionText = ""
        textReaderControl.selectionLocation = null
        textReaderControl.selectionClearRequest = textReaderControl.selectionClearRequest + 1
        foliateSelGeometry = null
        foliateLineBoundsPx = null
        if (useFoliate && foliateBridge != null) {
            foliateBridge?.clearSelection()
        }
    }

    fun closeFloatingOverlays() {
        clearActiveSelection()
        footnoteText = null
        footnoteBody = null
        footnoteBubbleAnchor = null
        footnoteJumpHref = null
        openAnnotationKey = null
        annotationPopupAnchor = null
    }

    // Typography / text-rule changes reflow lines and invalidate selection offsets.
    val selectionTypographyKey = listOf<Any?>(
        features.fontScale, features.lineHeightRatio, features.letterSpacingSp,
        features.marginHorizontalPx, features.columnsPerPage, features.fontKey,
        features.paragraphSpacingPx, features.scrolled, features.doublePage,
        features.textRulesJson, readerSettings.marginTop, readerSettings.marginRight,
        readerSettings.marginBottom, readerSettings.marginLeft, readerSettings.alignment,
    )
    var typographyKeyPrimed by remember { mutableStateOf(false) }
    LaunchedEffect(selectionTypographyKey) {
        if (!typographyKeyPrimed) {
            typographyKeyPrimed = true
        } else {
            closeFloatingOverlays()
        }
    }
    var lastSessionForSelection by remember { mutableStateOf(session) }
    LaunchedEffect(session) {
        val prev = lastSessionForSelection
        lastSessionForSelection = session
        if (prev != null && prev !== session) closeFloatingOverlays()
    }

    fun handleDoubleTapLookupFlow() {
        val word = currentSelectionText().trim()
        if (pageInfoSettings.doubleTapLookup && SelectionLookupPolicy.isLookupTerm(word)) {
            lookupDictionary()
        } else {
            showSelectionMenu = true
        }
    }

    // Foliate double-tap from JS (word already selected in DOM): decide directly.
    LaunchedEffect(doubleTapLookupSeq) {
        if (doubleTapLookupSeq > 0) handleDoubleTapLookupFlow()
    }

    // Keep Foliate handle anchors + selection bounds in sync with JS selection.
    LaunchedEffect(foliateGeomRevision, useFoliate) {
        if (!useFoliate) return@LaunchedEffect
        if (selectionExcerpt.isBlank()) {
            foliateSelGeometry = null
            foliateLineBoundsPx = null
            return@LaunchedEffect
        }
        val originLeft = foliateViewBounds.left - rootBoxOriginInRoot.x
        val originTop = foliateViewBounds.top - rootBoxOriginInRoot.y
        val details = withContext(Dispatchers.IO) {
            runCatching { foliateBridge?.selectionGeometryRoot(originLeft, originTop, density) }.getOrNull()
        }
        foliateSelGeometry = details?.root
        foliateLineBoundsPx = details?.let {
            floatArrayOf(it.startLineTop, it.startLineBottom, it.endLineTop, it.endLineBottom)
        }
    }

    // Conflated off-main-thread handle dragging for the Foliate track: main
    // thread never blocks on JS round trips, and stale drag points coalesce.
    val foliateHandleMoves = remember {
        kotlinx.coroutines.channels.Channel<FoliateHandleMove>(
            kotlinx.coroutines.channels.Channel.CONFLATED,
        )
    }
    LaunchedEffect(foliateBridge) {
        val b = foliateBridge ?: return@LaunchedEffect
        for (move in foliateHandleMoves) {
            val originLeft = foliateViewBounds.left - rootBoxOriginInRoot.x
            val originTop = foliateViewBounds.top - rootBoxOriginInRoot.y
            val (r, details) = withContext(Dispatchers.IO) {
                b.extendSelectionSync(move.xCss, move.yCss, move.startEdge)
                Pair(b.selectedRange(), b.selectionGeometryRoot(originLeft, originTop, density))
            }
            if (r != null && r.excerpt.isNotBlank()) {
                selectionExcerpt = r.excerpt
                selectionCfi = r.cfi
            }
            if (details != null) {
                foliateSelGeometry = details.root
                foliateLineBoundsPx = floatArrayOf(
                    details.startLineTop, details.startLineBottom, details.endLineTop, details.endLineBottom,
                )
            }
            if (move.isLast) {
                nativeHandleDragging = false
                selectionAdjusting = false
            }
        }
    }

    // 当前页所有图片位图（spineIndex:"src" → Bitmap），一次性解码避免每帧 IO。
    // P9-anr (round-2): 大图 PNG/JPEG 解码在 remember{} 主线程跑会再卡 5s+，
    // 挪 Dispatchers.IO；页码切换时新 effect 取消旧 effect（LaunchedEffect
    // key 含 currentPage 自动取消），避免累积解码。
    var pageImages by remember { mutableStateOf<Map<String, android.graphics.Bitmap?>>(emptyMap()) }
    LaunchedEffect(session, currentPage) {
        val s = session ?: run { pageImages = emptyMap(); return@LaunchedEffect }
        val lines = s.pageLines(currentPage).filter { it.imageSrc != null }
        if (lines.isEmpty()) { pageImages = emptyMap(); return@LaunchedEffect }
        pageImages = withContext(Dispatchers.IO) {
            lines.associate { line ->
                "${line.position.spineIndex}:${line.imageSrc}" to loadBitmap(s, line)
            }
        }
    }

    // 在 composable 上下文捕获颜色：阅读页配色独立于 App 主题
    // （settings-page spec §8.3）——取「外观」设置选定的 ThemeKind 预设，
    // 未设置的默认预设 = 白底黑字（与桌面 themeUtil 默认一致）。
    // Canvas 的 DrawScope lambda 不是 composable 上下文，不能直接读 MaterialTheme。
    val bgColor = readerScheme.background
    val fgColor = readerScheme.onBackground
    val foliateFontDecl = remember(context, features.fontKey, assets.baseUrl, assets.available, fixedLayoutEpub) {
        FontManager.foliateFontDeclaration(context, features.fontKey, assets, fixedLayoutEpub)
    }
    val publishedFontPathRef = remember { arrayOfNulls<String>(1) }
    androidx.compose.runtime.SideEffect {
        val curPath = foliateFontDecl?.virtualPath
        if (publishedFontPathRef[0] != curPath) {
            val old = publishedFontPathRef[0]
            if (old != null) assets.releaseFontPath(old)
            publishedFontPathRef[0] = curPath
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            val lastPath = publishedFontPathRef[0]
            if (lastPath != null) assets.releaseFontPath(lastPath)
            publishedFontPathRef[0] = null
        }
    }
    val viewSettings = remember(
        readerThemeKind, features.fontScale, features.fontKey,
        readerSettings, features.scrolled, features.doublePage,
        features.textRulesJson, features.customBookCss, features.customBookCssEnabled,
        features.perfTier, foliateFontDecl, bookKey, fixedLayoutEpub,
        chromeState.horizontalMarginDp, contentInsets,
    ) {
        // The same settings the native track reads: one object, so the two
        // tracks cannot disagree about the typography.
        ReadestViewSettings.from(
            readerThemeKind,
            readerSettings,
            foliateFontFamily = foliateFontDecl?.family,
            extraUserStylesheet = foliateFontDecl?.css.orEmpty(),
            density = density,
            isFixedLayout = fixedLayoutEpub,
            scrolled = features.scrolled,
            doublePage = features.doublePage,
            // Same page colour the Compose chrome uses: a custom background
            // must not stop at the WebView's edge.
            customBackgroundArgb = features.customBackgroundArgb,
        ).copy(
            // Book-scoped rules are filtered for this book before crossing JS;
            // JS also receives bookKey for rule-level scope checks.
            textRulesJson = com.koodoreader.reader.shell.filterRulesJsonForBook(features.textRulesJson, bookKey),
        )
    }
    // Every push re-paginates the whole book, and a slider emits dozens of
    // values per drag. `LaunchedEffect(viewSettings)` cancels the pending push
    // when the value changes again, so the trailing delay collapses a drag to
    // one re-layout. The first push after the view is ready stays immediate so
    // opening a book never waits on the debounce.
    var appearanceApplied by remember(bookKey, foliateReady) { mutableStateOf(false) }
    val selectionTintCss = remember(fgColor) {
        val r = (fgColor.red * 255f).toInt().coerceIn(0, 255)
        val g = (fgColor.green * 255f).toInt().coerceIn(0, 255)
        val b = (fgColor.blue * 255f).toInt().coerceIn(0, 255)
        "rgba($r, $g, $b, 0.28)"
    }
    LaunchedEffect(useFoliate, foliateReady, viewSettings, selectionTintCss) {
        if (!useFoliate || !foliateReady) return@LaunchedEffect
        val host = foliateBridge ?: return@LaunchedEffect
        if (appearanceApplied) delay(ReaderAppearance.SETTLE_MS)
        val bgArgb = CssColor.parse(viewSettings.bg).toInt()
        withContext(Dispatchers.IO) {
            runCatching { host.setViewSettings(viewSettings, bgArgb, selectionColor = selectionTintCss, bookKey = bookKey) }
        }
        appearanceApplied = true
    }
    // Anchor every highlight once the engine can resolve CFIs. A CFI dies when
    // the book file is re-imported or replaced; the engine repairs those by
    // locating the saved excerpt inside the same section, and the repaired CFI
    // is persisted so the repair happens once. Notes that cannot be repaired
    // stay in the list untouched — re-anchoring never deletes user data.
    var renderedHighlightCfis by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(useFoliate, foliateReady, bookNotes, foliateBridge) {
        if (!useFoliate || !foliateReady) return@LaunchedEffect
        val host = foliateBridge ?: return@LaunchedEffect
        val currentCfiSet = bookNotes.mapNotNull { it.cfi?.trim()?.takeIf { c -> c.isNotEmpty() } }.toSet()
        // Remove bands whose note/highlight row was deleted from Room.
        val removedCfis = renderedHighlightCfis - currentCfiSet
        if (removedCfis.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                removedCfis.forEach { old ->
                    runCatching { host.removeHighlight(old) }
                }
            }
        }
        val requests = HighlightReAnchor.requests(bookNotes) { note ->
            highlightCss(note.color ?: HighlightColor.YELLOW.code.toLong())
        }
        if (requests.isNotEmpty()) {
            val report = withContext(Dispatchers.IO) {
                runCatching { host.reAnchorHighlights(requests) }.getOrNull()
            }
            if (report != null) {
                val remapped = HighlightReAnchor.applyRemaps(bookNotes, report.remaps)
                if (remapped.isNotEmpty()) {
                    withContext(Dispatchers.IO) {
                        remapped.forEach { note -> runCatching { db.noteDao().upsert(note) } }
                    }
                }
            }
        }
        renderedHighlightCfis = currentCfiSet
    }
    val chapterInfo = remember(session, currentPage, useNativeTextReader, nativeChapterBar) {
        if (useNativeTextReader) nativeChapterBar
        else session?.let { s ->
            // P9-anr (round-3): 原实现 O(chapters×log pages)（每次 currentPage
            // 变更都 lastOrNull 扫描）；现用 PagedDocumentSession.chapterOf
            // 一次 O(log chapters) binary search。
            val idx = if (s is PagedDocumentSession) s.chapterOf(currentPage)
                      else (0 until s.chapterCount)
                          .lastOrNull { c -> s.pageOfChapter(c) <= currentPage } ?: 0
            "c ${idx + 1}/${s.chapterCount} · ${s.chapterLabel(idx)}"
        } ?: ""
    }

    val canvasLayoutOptions = remember(readerSettings, density) {
        ReaderTypography.paginatorOptions(
            density = density,
            settings = readerSettings,
        )
    }

    // ── 返回键链（后注册且 enabled 优先）：选区菜单 > 目录 > chrome > 直接退出 ──
    // 兜底层始终启用：阅读页返回直接退出，无双击守卫（误触由系统手势边缘成本兜底）。
    BackHandler { onBack() }
    BackHandler(enabled = showChrome) { showChrome = false }
    BackHandler(enabled = showToc) { showToc = false }
    BackHandler(enabled = showSelectionMenu || showDictDialog || selectionAdjusting) {
        if (selectionAdjusting) selectionAdjusting = false else closeFloatingOverlays()
    }
    BackHandler(enabled = footnoteText != null || footnoteBody != null) {
        footnoteText = null
        footnoteBody = null
        footnoteBubbleAnchor = null
        footnoteJumpHref = null
    }

    // All floating surfaces closed → drop selection highlight and handles.
    LaunchedEffect(showSelectionMenu, showDictDialog, nativeSelectingInProgress, showNoteDialog, foliateSelectionTouchActive) {
        if (!showSelectionMenu && !showDictDialog && !nativeSelectingInProgress && !showNoteDialog && !foliateSelectionTouchActive) {
            if (lineSel.hasSelection || selectionExcerpt.isNotBlank() || selectionCfi.isNotBlank() ||
                textReaderControl.selectionText.isNotBlank() || foliateSelGeometry != null
            ) {
                clearActiveSelection()
            }
        }
    }

    // Page turn always dismisses selection (old offsets belong to the old page).
    LaunchedEffect(currentPage) {
        clearActiveSelection()
    }

    androidx.compose.runtime.SideEffect {
        webOverlayCheckState.value = {
            showSelectionMenu || showDictDialog || footnoteText != null || footnoteBody != null ||
                openAnnotationKey != null
        }
        dismissOverlaysAction.value = { closeFloatingOverlays() }
        webSingleTapAction.value = { upX: Float, upY: Float ->
            if (webOverlayCheckState.value()) {
                closeFloatingOverlays()
            } else {
                val v = foliateBridge?.view
                val vw = (v?.width ?: 0).toFloat()
                val vh = (v?.height ?: 0).toFloat()
                if (vw > 0f && vh > 0f) {
                    when (
                        ReaderPageGestures.onTapAt(
                            x = upX,
                            y = upY,
                            widthPx = vw,
                            heightPx = vh,
                            config = ReaderGestureRuntime.config,
                            mirrored = v?.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL,
                        )
                    ) {
                        ReaderPageGesture.TOGGLE_CHROME -> showChrome = !showChrome
                        ReaderPageGesture.PREV_PAGE -> {
                            v?.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                            foliateBridge?.prevPage()
                        }
                        ReaderPageGesture.NEXT_PAGE -> {
                            v?.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                            foliateBridge?.nextPage()
                        }
                        ReaderPageGesture.SELECT -> Unit
                    }
                }
            }
        }
        textReaderControl.onSelectionCardVisibilityChange = { open -> showSelectionMenu = open }
        textReaderControl.onDoubleTapLookupRequest = { handleDoubleTapLookupFlow() }
        textReaderControl.overlaysOpenProvider = {
            showSelectionMenu || showDictDialog || footnoteText != null || footnoteBody != null ||
                openAnnotationKey != null
        }
        textReaderControl.onDismissOverlaysRequest = { closeFloatingOverlays() }
    }

    // Precomputed native paged selection visuals (Canvas-local coordinates) so
    // both the page Canvas draw loop and the overlay handles read one value.
    val nativePagedLinesForSel = session?.pageLines(currentPage).orEmpty()
    val nativePagedSelVisuals = if (lineSelRevision >= 0 && lineSel.hasSelection && !useFoliate && !useNativeTextReader) {
        lineSel.visuals(nativePagedLinesForSel, lineMeasure, rtl = readerLayoutDirection == LayoutDirection.Rtl)
    } else {
        null
    }
    val selectionTintColor = if (features.eink) Color(0xFFC8C8C8)
        else Color(0xFF4C9A6C).copy(alpha = if (readerPageIsDark) 0.34f else 0.26f)
    val currentParagraphModeState by rememberUpdatedState(features.paragraphMode)
    val nativeSingleTapAction = rememberUpdatedState<(Offset, Float, Float) -> Unit> { offset, viewW, viewH ->
        fun runTap() {
            if (openAnnotationKey != null) {
                openAnnotationKey = null
                annotationPopupAnchor = null
                return
            }
            if (showSelectionMenu || showDictDialog || footnoteText != null || footnoteBody != null) {
                closeFloatingOverlays()
                return
            }
            val s = session
            val hit = s?.pageLines(currentPage)?.firstOrNull { line ->
                if (!line.containsY(offset.y)) return@firstOrNull false
                if (offset.x in line.x..line.rightPx) return@firstOrNull true
                val tickLeft = com.koodoreader.engine.annotate.SidemarkGeometry
                    .tickLeftPxOrNull(
                        lineLeftPx = line.x,
                        lineRightPx = line.rightPx,
                        indentPx = line.indentPx,
                        rtl = readerLayoutDirection == LayoutDirection.Rtl,
                        pageWidthPx = viewW,
                    ) ?: return@firstOrNull false
                offset.x in tickLeft..(tickLeft +
                    com.koodoreader.engine.annotate.SidemarkGeometry.WIDTH_PX + 6f)
            }
            if (hit != null) {
                annotationOnLine(hit)?.let { note ->
                    openAnnotationPopup(note)
                    return
                }
                when (val kind = ReaderTapTarget.classify(hit.imageSrc, hit.text, hit.linkHref)) {
                    is ReaderTapKind.Image -> {
                        imagePreview = hit
                        return
                    }
                    is ReaderTapKind.Link -> {
                        handleLink(kind.href)
                        return
                    }
                    is ReaderTapKind.Footnote -> {
                        val ox = nativeViewBounds.left - rootBoxOriginInRoot.x
                        val oy = nativeViewBounds.top - rootBoxOriginInRoot.y
                        footnoteBubbleAnchor = Rect(
                            hit.x + ox,
                            hit.y + oy,
                            hit.rightPx + ox,
                            hit.y + hit.height + oy,
                        )
                        footnoteJumpHref = null
                        footnoteText = null
                        footnoteBody = lookupFootnote(kind.number)
                        return
                    }
                    ReaderTapKind.None -> Unit
                }
            }
            when (
                ReaderPageGestures.onTapAt(
                    x = offset.x,
                    y = offset.y,
                    widthPx = viewW,
                    heightPx = viewH,
                    config = ReaderGestureRuntime.config,
                    mirrored = readerLayoutDirection == LayoutDirection.Rtl,
                )
            ) {
                ReaderPageGesture.PREV_PAGE -> turnController.request(forward = false)
                ReaderPageGesture.NEXT_PAGE -> turnController.request(forward = true)
                ReaderPageGesture.TOGGLE_CHROME -> showChrome = !showChrome
                ReaderPageGesture.SELECT -> Unit
            }
        }
        runTap()
    }

    MaterialTheme(colorScheme = readerScheme) {
    // The root paints the reader page colour: the system-bar areas are part of
    // this full-screen window, and leaving them to the window background showed
    // a dark strip above a bright page (the "dark frame").
    val bookmarkPullUi = rememberBookmarkPullUiState()
    val bookmarkPullGate = remember { PullBookmarkGate() }
    val pullPageDensity = LocalDensity.current.density
    val pullCanStart: () -> Boolean = {
        openError == null && !showSelectionMenu && !showChrome &&
            (when {
                useFoliate -> foliateReady
                useNativeTextReader -> chapterLoader != null
                else -> session != null && pageCount > 0
            })
    }
    androidx.compose.runtime.SideEffect {
        val bridge = foliateBridge
        if (useFoliate && bridge != null) {
            bridge.setBookmarkPullGesture(
                enabled = {
                    openError == null && foliateReady && !showChrome &&
                        !showSelectionMenu && !foliateSelectionTouchActive &&
                        !webOverlayCheckState.value() &&
                        (!features.scrolled || bridge.isAtScrollTop())
                },
                onMove = { damped, _, armedNow ->
                    android.util.Log.i("KoodoPull", "UI.onMove damped=$damped armed=$armedNow")
                    bookmarkPullUi.onPullMove(damped, armedNow, bookmarkedEntity != null, readerScope) {
                        bridge.view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                    }
                },
                onEnd = { commit ->
                    android.util.Log.i("KoodoPull", "UI.onEnd commit=$commit")
                    bookmarkPullUi.onPullEnd(commit, readerScope) {}
                    if (commit) {
                        bridge.view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                        toggleBookmarkFromPull()
                    }
                },
                onClaimed = {
                    tapGate.cancelPendingTap()
                    if (showSelectionMenu) closeFloatingOverlays()
                },
            )
        }
    }
    androidx.compose.runtime.DisposableEffect(foliateBridge, useFoliate) {
        onDispose { foliateBridge?.clearBookmarkPullGesture() }
    }

    // Reading duration accumulates only while app is STARTED and this reader has
    // no modal/dialog/panel covering the page; keyed by bookKey so switching
    // books never mixes timers.
    var readerElapsedSec by remember(bookKey) { androidx.compose.runtime.mutableLongStateOf(0L) }
    val timerLifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    var timerLifecycleState by remember(timerLifecycleOwner) {
        mutableStateOf(timerLifecycleOwner.lifecycle.currentState)
    }
    androidx.compose.runtime.DisposableEffect(timerLifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, _ ->
            timerLifecycleState = timerLifecycleOwner.lifecycle.currentState
        }
        timerLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { timerLifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var foliateTotalChars by remember(bookKey) { androidx.compose.runtime.mutableLongStateOf(0L) }
    androidx.compose.runtime.LaunchedEffect(useFoliate, foliateReady, foliateBridge, bookKey) {
        if (useFoliate && foliateReady) {
            val bridge = foliateBridge
            if (bridge != null) {
                val n = withContext(Dispatchers.IO) { bridge.computeTotalChars() }
                if (n > 0L) foliateTotalChars = n
            }
        }
    }
    val timerReadingActive = timerLifecycleState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) &&
        !opening && openError == null && !showSearch && !showControlCenter && !showTtsControl &&
        !showToc && !showBookAnnotations && !showBookImages && !showTextRules && !showAi &&
        !showNoteDialog && imagePreview == null
    androidx.compose.runtime.LaunchedEffect(timerReadingActive) {
        while (timerReadingActive) {
            kotlinx.coroutines.delay(1000L)
            readerElapsedSec++
        }
    }

    // Page pull translation: WebView needs View.translationY (handled via bridge);
    // Compose tracks translate the content Box directly.
    val pullOffsetDpNow = bookmarkPullUi.offsetDp.value
    androidx.compose.runtime.SideEffect {
        if (useFoliate) {
            val px = if (pullOffsetDpNow > 0f) pullOffsetDpNow * pullPageDensity * 0.85f else 0f
            foliateBridge?.setPullPageOffsetPx(px)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor)
            .onGloballyPositioned { coords ->
                rootBoxOriginInRoot = coords.boundsInRoot().topLeft
                rootBoxSizePx = coords.size
            }
            .then(
                if (!useFoliate) {
                    Modifier.pagePullBookmarkGesture(
                        gate = bookmarkPullGate,
                        ui = bookmarkPullUi,
                        canStart = pullCanStart,
                        atScrollTop = { !features.scrolled },
                        alreadyBookmarked = { bookmarkedEntity != null },
                        onCommit = { toggleBookmarkFromPull() },
                    )
                } else {
                    Modifier
                },
            ),
    ) {
    ReaderSystemBars(
        fullScreen = chromeState.fullScreen,
        chromeVisible = showChrome || showToc,
        readerBackground = bgColor,
    )
    Scaffold(
        modifier = Modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = bgColor,
        contentColor = fgColor,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            ReaderTopBar(
                visible = showChrome,
                title = {
                    Text(
                        BookTitleCleaner.shortTitle(book?.name).ifBlank { t("Reading") },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                },
                onBack = onBack,
                onClose = { showChrome = false },
                barColor = bgColor,
                contentColor = fgColor,
                showCloseButton = true,
                actions = {
                    if (ReaderChromeAction.SEARCH in ReaderChromeAction.PRIMARY) {
                        IconButton(onClick = { showSearch = true }) {
                            Icon(
                                painterResource(R.drawable.ic_search),
                                contentDescription = t("Search"),
                                tint = fgColor,
                            )
                        }
                    }
                    ReaderMoreIconWithOverflow(
                        menuExpanded = moreMenu,
                        onMenuExpandedChange = { moreMenu = it },
                        items = buildList {
                            val baseItems = ReaderOverflowItems.forEpub(
                                useFoliate = useFoliate,
                                features = features,
                                onReadingOptions = { showControlCenter = true },
                                onBookmark = { toggleBookmarkAtCurrentPage() },
                                onNotes = { showBookAnnotations = true },
                                onTts = {
                                    val s = connectedTtsSvc
                                    val activeInFlow = if (s != null) {
                                        runCatching { s.uiStateFlow.value.let { u -> u.isPlaying || u.canPlay } }.getOrDefault(false)
                                    } else {
                                        false
                                    }
                                    if (ttsSessionActive || showTtsControl || activeInFlow) {
                                        showTtsControl = !showTtsControl
                                    } else {
                                        startTts()
                                    }
                                },
                                onAskAi = { showAi = true },
                                onSyncNow = {
                                    syncAuto.syncNow()
                                },
                                onCommitFeatures = { commitFeatures(it) },
                                isBookmarked = bookmarkedEntity != null,
                            )
                            // Bookmarks are added/removed by pull-down on the page, never by menu tap.
                            addAll(baseItems.filter { it.id != com.koodoreader.reader.reader.ReaderOverflowActionId.BOOKMARK })
                            if (useFoliate) {
                                add(
                                    com.koodoreader.reader.reader.ReaderOverflowItem(
                                        id = com.koodoreader.reader.reader.ReaderOverflowActionId.BOOK_IMAGES,
                                        label = t("Book illustrations"),
                                        leadingIcon = R.drawable.ic_r_image,
                                        onClick = { showBookImages = true },
                                    ),
                                )
                            }
                            add(
                                com.koodoreader.reader.reader.ReaderOverflowItem(
                                    id = com.koodoreader.reader.reader.ReaderOverflowActionId.TEXT_RULES,
                                    label = t("Text rules & highlights"),
                                    leadingIcon = R.drawable.ic_highlight,
                                    onClick = { showTextRules = true },
                                ),
                            )
                            if (useNativeTextReader && chapterLoader != null) {
                                add(
                                    com.koodoreader.reader.reader.ReaderOverflowItem(
                                        com.koodoreader.reader.reader.ReaderOverflowActionId.EDIT_CHAPTER,
                                        t("Edit chapter"),
                                        onClick = {
                                            readerScope.launch {
                                                val chapterId = nativeCurrentLocation.chapterId
                                                val loader = chapterLoader ?: return@launch
                                                val text = withContext(Dispatchers.IO) {
                                                    runCatching {
                                                        loader.load(chapterId).blocks
                                                            .joinToString("\n") { it.text }
                                                    }.getOrDefault("")
                                                }
                                                if (text.isNotBlank()) {
                                                    com.koodoreader.reader.shell.ReaderChapterEditorHolder.put(
                                                        book?.name.orEmpty(),
                                                        text,
                                                        bookKey = bookKey,
                                                        chapterId = chapterId,
                                                    )
                                                    onOpenChapterEditor?.invoke()
                                                }
                                            }
                                        },
                                    ),
                                )
                            }
                        },
                    )
                },
            )
        },
        bottomBar = {
            val curFrac = when {
                useFoliate -> foliateFraction
                useNativeTextReader -> nativeFraction
                pageCount > 0 -> (currentPage + 1).toDouble() / pageCount
                else -> 0.0
            }.coerceIn(0.0, 1.0)
            val effTotalChars: Long? = book?.totalChars?.toLong()?.takeIf { it > 0L }
                ?: foliateTotalChars.takeIf { it > 0L }
            val statLabels = ReaderChromeStatLabels(
                hourUnit = t("hours"),
                minuteUnit = t("Minute"),
                secondUnit = t("Seconds"),
                speedTemplate = t("Reader cpm value"),
                remainingHourMinTemplate = t("Reader remaining hm"),
                remainingHourOnlyTemplate = t("Reader remaining h"),
                remainingMinTemplate = t("Reader remaining m"),
                remainingSoonLabel = t("Almost finished"),
                unavailableLabel = "—",
                progressLabel = t("Reader stat progress"),
            )
            val remainMinutes = ReaderChromeStatsFormatter.estimateRemainingMinutes(
                fraction = curFrac,
                totalChars = effTotalChars,
                charsPerMinute = ReaderFeatureCodec.clampedWpm(features),
            )
            val remainCompact = ReaderChromeStatsFormatter.formatRemainingCompact(remainMinutes, statLabels)
            val remainDisplay = if (remainMinutes != null && remainMinutes > 0) "~$remainCompact" else remainCompact
            val bottomStats = listOf<Triple<String, String, (() -> Unit)?>>(
                Triple(ReaderChromeStatsFormatter.formatDurationCompact(readerElapsedSec, statLabels), t("Reader stat duration"), null),
                Triple("${kotlin.math.round(curFrac * 100.0).toInt()}%", t("Reader stat progress"), null),
                Triple(remainDisplay, t("Reader remaining label"), null),
                Triple(bookNotes.size.coerceAtLeast(0).toString(), t("Notes Tab"), { showBookAnnotations = true }),
            )
            fun goToAdjacentChapter(forward: Boolean) {
                closeFloatingOverlays()
                tapGate.cancelPendingTap()
                if (useFoliate) {
                    val mapped = TocMappings.fromFoliate(foliateToc)
                    val entries = mapped.map {
                        ChapterNavigation.Entry(it.title, it.href.orEmpty(), it.cfi.orEmpty(), it.level)
                    }
                    val spineIdx = BookmarkLogic.foliateSpineIndex(foliateCfi)
                    val boundary = ChapterNavigation.boundaryState(
                        entries, foliateLabel, foliateCfi, forward, spineIdx,
                    )
                    when (boundary) {
                        ChapterNavigation.NavBoundary.FOUND -> {
                            val target = ChapterNavigation.adjacentTarget(
                                entries, foliateLabel, foliateCfi, forward, spineIdx,
                            )?.href
                            if (!target.isNullOrBlank()) {
                                readerScope.launch(Dispatchers.IO) {
                                    runCatching { foliateBridge?.goTo(target) }
                                }
                            }
                        }
                        ChapterNavigation.NavBoundary.AT_START_OR_END -> {
                            // Already at first/last chapter: never turn a page blindly.
                        }
                        ChapterNavigation.NavBoundary.UNKNOWN -> {
                            readerScope.launch(Dispatchers.IO) {
                                val b = foliateBridge ?: return@launch
                                if (spineIdx != null) {
                                    b.goToIndex(if (forward) spineIdx + 1 else spineIdx - 1)
                                } else if (forward) {
                                    b.nextPage()
                                } else {
                                    b.prevPage()
                                }
                            }
                        }
                    }
                } else if (useNativeTextReader) {
                    val loader = chapterLoader ?: return
                    val descs = loader.descriptors()
                    if (descs.isEmpty()) return
                    val curId = nativeCurrentLocation.chapterId.ifBlank { textReaderControl.currentChapterId() }
                        .ifBlank { nativeInitialLocation.chapterId }
                    val targetIdx = ChapterNavigation.adjacentIndexById(descs.map { it.id }, curId, forward)
                        ?: return
                    val loc = TextLocation(descs[targetIdx].id, 0)
                    nativeInitialLocation = loc
                    textReaderControl.jumpTo(loc)
                } else {
                    val s = session ?: return
                    if (s.chapterCount <= 0) return
                    val curCh = if (s is PagedDocumentSession) s.chapterOf(currentPage)
                        else (0 until s.chapterCount).lastOrNull { c -> s.pageOfChapter(c) <= currentPage } ?: 0
                    val targetCh = if (forward) curCh + 1 else curCh - 1
                    if (targetCh !in 0 until s.chapterCount) return
                    currentPage = s.pageOfChapter(targetCh).coerceIn(0, (s.pageCount - 1).coerceAtLeast(0))
                }
            }
            ReaderBottomControlBar(
                visible = showChrome && (pageCount > 0 || (useFoliate && foliateReady) || (useNativeTextReader && chapterLoader != null)),
                fraction = curFrac.toFloat(),
                onSeekFraction = { f ->
                    tapGate.cancelPendingTap()
                    closeFloatingOverlays()
                    when {
                        useFoliate -> foliateBridge?.goToFraction(f.toDouble())
                        useNativeTextReader -> {
                            val descs = chapterLoader?.descriptors().orEmpty()
                            if (descs.isNotEmpty()) {
                                val idx = (f * (descs.size - 1)).toInt().coerceIn(0, descs.lastIndex)
                                textReaderControl.jumpTo(com.koodoreader.engine.layout.reader.TextLocation(descs[idx].id, 0))
                            }
                        }
                        else -> {
                            val s = session
                            if (s != null && s.pageCount > 0) {
                                currentPage = (f * (s.pageCount - 1)).toInt().coerceIn(0, s.pageCount - 1)
                            }
                        }
                    }
                },
                stats = bottomStats,
                prevLabel = t("Previous chapter"),
                nextLabel = t("Next chapter"),
                onPrevChapter = { goToAdjacentChapter(false) },
                onNextChapter = { goToAdjacentChapter(true) },
                tocLabel = t("Content"),
                notesLabel = t("Notes Tab"),
                nightLabel = t("Night"),
                settingsLabel = t("Settings"),
                isNight = readerPageIsDark,
                onOpenToc = { showToc = true },
                onOpenNotes = { showBookAnnotations = true },
                onToggleNight = { applyReaderThemeChoice(if (readerPageIsDark) ThemeKind.PAPER else ThemeKind.NIGHT) },
                onOpenSettings = { showControlCenter = true },
                barColor = bgColor,
                contentColor = fgColor,
                accentColor = if (readerPageIsDark) fgColor.copy(alpha = 0.85f) else MaterialTheme.colorScheme.primary,
            )
        },
    ) { _ ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                // Chrome overlays the content with opaque reader-paper bars so
                // the foliate viewport never re-paginates on chrome toggle.
                .graphicsLayer {
                    translationY = if (!useFoliate) pullOffsetDpNow * pullPageDensity * 0.85f else 0f
                }
                .background(
                    if (bookmarkPullUi.visible && pullOffsetDpNow > 0.2f) {
                        androidx.compose.ui.graphics.lerp(bgColor, fgColor, if (readerPageIsDark) 0.12f else 0.08f)
                    } else {
                        bgColor
                    },
                )
                // 视口尺寸必须在这里捕获：session 的创建依赖 viewport 非零，而
                // Canvas（原来唯一设置 viewport 的地方）只在 session 非空时才
                // 组合——挂在 Canvas 上是鸡生蛋死锁，首帧后永远空白。挂在
                // 常驻的 Box 上，任何分支都能拿到尺寸并触发重组。
                .onSizeChanged { size ->
                    // The pagination engine derives the page height from the
                    // viewport. The window is edge-to-edge, so the raw size
                    // would let the last line of every page be laid out under
                    // the navigation bar. Subtracting the immersive insets
                    // keeps the page break and the drawn text in agreement.
                    val (w, h) = ReaderContentInsetPolicy.contentSize(
                        widthPx = size.width,
                        heightPx = size.height,
                        topPx = bodyContentInsets.topPx,
                        bottomPx = bodyContentInsets.bottomPx,
                        leftPx = contentInsets.startPx,
                        rightPx = contentInsets.endPx,
                    )
                    viewport = IntSize(w, h)
                },
        ) {
            when {
                isOfflinePhysicalBook -> {
                    com.koodoreader.reader.shell.mine.OfflineBookRecordScreen(
                        bookTitle = BookTitleCleaner.shortTitle(book?.name).ifBlank { t("Untitled") },
                        author = book?.author?.takeIf { !it.isNullOrBlank() } ?: t("Unknown author"),
                        fraction = offlineFraction,
                        totalPages = book?.page?.toInt() ?: 0,
                        onProgressChange = { f ->
                            offlineFraction = f
                            offlineProgressPrefs.saveFractionOnly(bookKey, f.toDouble())
                        },
                        onBack = onBack,
                        onOpenNotes = { showBookAnnotations = true },
                        onWriteReview = { offlineReviewOpen = true },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                useFoliate && book == null -> Unit
                useFoliate && file == null -> Box(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    ErrorState(
                        message = t("Book file unavailable on device."),
                        onRetry = { retryKey++ },
                        retryText = t("Retry"),
                    )
                }
                useFoliate && !assets.available -> Box(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    ErrorState(
                        message = t("The local reflow engine is unavailable for this book.") +
                            "\n(book key: $bookKey)\n\n" +
                            t("The loopback asset server must be running."),
                        onRetry = { retryKey++ },
                        retryText = t("Retry"),
                    )
                }
                useFoliate && openError != null -> Box(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    ErrorState(
                        message = t("Could not open this book.") +
                            "\n(${openError})\n" +
                            t("Import it again or use the web viewer."),
                        onRetry = { retryKey++ },
                        retryText = t("Retry"),
                    )
                }
                FoliateReaderLayout.attachWebView(
                    useFoliate = useFoliate,
                    hasFile = file != null,
                    assetsAvailable = assets.available,
                ) -> BoxWithConstraints(Modifier.fillMaxSize()) {
                    // E-Ink：WebView 走软件层，避免 GPU 合成的残影/闪烁。
                    LaunchedEffect(features.eink) {
                        foliateBridge?.view?.setLayerType(
                            if (features.eink) {
                                android.view.View.LAYER_TYPE_SOFTWARE
                            } else {
                                android.view.View.LAYER_TYPE_HARDWARE
                            },
                            null,
                        )
                    }
                    AndroidView(
                        factory = { foliateBridge?.view ?: android.view.View(it) },
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                start = bodyContentInsets.left,
                                end = bodyContentInsets.right,
                                top = bodyContentInsets.top,
                                bottom = bodyContentInsets.bottom,
                            )
                            .onGloballyPositioned { foliateViewBounds = it.boundsInRoot() },
                    )
                    if (FoliateReaderLayout.showLoadingOverlay(foliateReady, openError)) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.background),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator()
                                Spacer(Modifier.height(16.dp))
                                Text(t("Loading"), style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
                useNativeTextReader && chapterLoader != null -> {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .onGloballyPositioned { nativeViewBounds = it.boundsInRoot() },
                    ) {
                    NativeTextReaderScreen(
                        loader = chapterLoader!!,
                        initialLocation = nativeInitialLocation,
                        scrolled = features.scrolled,
                        fontScale = fontScale,
                        layoutOptions = canvasLayoutOptions,
                        pageTransition = if (features.eink) PageTransition.NONE else readerSettings.pageTransition,
                        readerPageIsDark = readerPageIsDark,
                        contentInsets = bodyContentInsets,
                        annotationStore = nativeAnnotationStore ?: NoOpAnnotationStore,
                        notesForHighlights = bookNotes,
                        control = textReaderControl,
                        ttsHighlightBlock = ttsHighlightBlock,
                        fontKey = features.fontKey,
                        onLocationChanged = { loc, frame ->
                            val loader = chapterLoader ?: return@NativeTextReaderScreen
                            nativeCurrentLocation = loc
                            nativeChapterBar = ChapterLoaderProgress.chapterBarLabel(loader, loc.chapterId)
                            nativeFraction = ChapterLoaderProgress.progressFraction(loader, loc)
                            nativePageLabel = frame?.let(ChapterLoaderProgress::pageLabel).orEmpty()
                            val key = book?.key ?: return@NativeTextReaderScreen
                            val f = frame ?: return@NativeTextReaderScreen
                            ChapterLoaderProgress.cfiForFrame(loader, f)?.let { cfi ->
                                progressPrefs.save(key, cfi, nativeFraction)
                                // P1-5：原生文本轨进度变化 → 实时上传（防抖）。
                                syncAuto.onProgressChanged()
                            }
                        },
                        onLineSelected = { at ->
                            showSelectionMenu = true
                        },
                        onScrollTopPx = { visibleTop ->
                            // P0-7: keep an open popup locked to its anchor while
                            // the scroll view moves.
                            nativeScrollTopPx = visibleTop
                        },
                        onToggleChrome = { showChrome = !showChrome },
                        doubleTapLookupEnabled = { pageInfoSettings.doubleTapLookup },
                        rootBoxOriginInRoot = rootBoxOriginInRoot,
                        eink = features.eink,
                    )
                    }
                }
                useNativeTextReader && opening && file != null -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(16.dp))
                        Text(t("Loading"), style = MaterialTheme.typography.bodyLarge)
                    }
                }
                useNativeTextReader && chapterLoader == null -> Box(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    ErrorState(
                        message = if (file == null) {
                            t("Book file unavailable on device.")
                        } else {
                            val detail = openError?.let { "\n($it)" } ?: ""
                            t("Could not open this book.") + detail
                        },
                        onRetry = { retryKey++ },
                        retryText = t("Retry"),
                    )
                }
                session == null && viewport == IntSize.Zero -> Unit // 首帧：等尺寸
                session == null && opening && file != null -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    // P9-anr (round-2): 分页期间显示进度条，UI 线程保持响应。
                    // TXT 建索引时（C9）用百分比取代无限转圈。
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (indexingProgress >= 0f) {
                            Text(
                                text = "${t("Indexing")} ${(indexingProgress * 100).toInt()}%",
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Spacer(Modifier.height(12.dp))
                            androidx.compose.ui.viewinterop.AndroidView(
                                factory = { ctx ->
                                    android.widget.ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
                                        max = 100
                                    }
                                },
                                update = { bar -> bar.progress = (indexingProgress * 100).toInt() },
                                modifier = Modifier.fillMaxWidth(0.6f),
                            )
                        } else {
                            CircularProgressIndicator()
                            Spacer(Modifier.height(16.dp))
                            Text(
                                t("Loading"),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    }
                }
                session == null -> Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    ErrorState(
                        message = if (file == null) {
                            t("Book file unavailable on device.")
                        } else {
                            val detail = openError?.let { "\n($it)" } ?: ""
                            t("Could not paginate this EPUB.") + detail + "\n" +
                                t("Import it again or use the web viewer.")
                        },
                        onRetry = { retryKey++ },
                        retryText = t("Retry"),
                    )
                }
                else -> Box(
                    Modifier
                        .fillMaxSize()
                        // Immersive margins: status bar + 8dp above, gesture
                        // bar + 16dp below. The engine already reserved this
                        // room (see the viewport calculation), so the text
                        // lands exactly where the page break says it does.
                        .padding(
                            start = bodyContentInsets.left,
                            end = bodyContentInsets.right,
                            top = bodyContentInsets.top,
                            bottom = bodyContentInsets.bottom,
                        ),
                ) {
                    if (expandingEpub) {
                        Surface(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(8.dp),
                            tonalElevation = 2.dp,
                        ) {
                            Text(
                                t("Loading"),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                    // 翻页过渡：250ms 轻微位移+淡入淡出，页码比较定方向。
                    // 出场帧按自己的页码取行与高亮；手势始终作用在实时页码上。
                    // The turn is drawn by hand: the old page and the new
                    // page are on screen at the same time, and the offsets
                    // decide which one moves. `AnimatedContent` cannot do the
                    // cover (it moves both pages) and it keeps the outgoing
                    // page alive after a second tap — the after-image the
                    // acceptance case forbids.
                    PageTurnHost(
                        transition = if (features.eink) PageTransition.NONE else readerSettings.pageTransition,
                        direction = if (currentPage >= previousPage) 1 else -1,
                        hasPrevious = previousPage in 0 until pageCount,
                        turnKey = currentPage,
                        previous = {
                            // The page being left is drawn with ITS OWN
                            // highlights: a note on the old page must not
                            // jump to the new one.
                            val previousLines = session?.pageLines(previousPage) ?: emptyList()
                            val previousHighlights = pageHighlightsFor(
                                bookNotes = bookNotes,
                                session = session,
                                page = previousPage,
                                isDarkPage = readerPageIsDark,
                            )
                            val previousLineSpans = lineSpanTintsForPage(
                                bookNotes = bookNotes,
                                session = session,
                                page = previousPage,
                                isDarkPage = readerPageIsDark,
                            )
                            val previousSidemarks = remember(previousHighlights, readerPageIsDark) {
                                SidemarkGeometry.tickColors(previousHighlights, readerPageIsDark)
                            }
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                drawRect(color = bgColor)
                                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                                    color = fgColor.toArgb()
                                    typeface = FontManager.typefaceFor(context, features.fontKey.ifBlank { null })
                                }
                                for (line in previousLines) {
                                    drawLayoutLine(
                                        line,
                                        paint,
                                        pageImages,
                                        previousHighlights,
                                        lineSpans = previousLineSpans,
                                        bionic = features.bionic,
                                        sidemarkColors = previousSidemarks,
                                        rtl = readerLayoutDirection == LayoutDirection.Rtl,
                                    )
                                }
                            }
                        },
                        controller = turnController,
                        next = {
                    val pageLines = session?.pageLines(currentPage) ?: emptyList()
                    // Computed once per turn (the host lambda runs on turn
                    // frames, not every frame), NOT inside remember: this
                    // trailing lambda is not a composable context.
                    val pageHighlights: Map<Int, Long> = pageHighlightsFor(
                        bookNotes = bookNotes,
                        session = session,
                        page = currentPage,
                        isDarkPage = readerPageIsDark,
                    )
                    val pageLineSpans = lineSpanTintsForPage(
                        bookNotes = bookNotes,
                        session = session,
                        page = currentPage,
                        isDarkPage = readerPageIsDark,
                    )
                    val pageSidemarks: Map<Int, Long> = remember(pageHighlights, readerPageIsDark) {
                        SidemarkGeometry.tickColors(pageHighlights, readerPageIsDark)
                    }
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .onGloballyPositioned { nativeViewBounds = it.boundsInRoot() }
                            .pointerInput(pageCount, currentPage) {
                                detectReaderTextGestures(
                                    tapSlopPx = ReaderGestureMetrics.tapSlopPx(density),
                                    doubleTapSlopPx = ReaderGestureMetrics.tapSlopPx(density) * 2.5f,
                                    selectionEnabled = { !currentParagraphModeState },
                                    hadOverlayOnDown = {
                                        webOverlayCheckState.value() || openAnnotationKey != null
                                    },
                                    onDismissOverlays = {
                                        openAnnotationKey = null
                                        annotationPopupAnchor = null
                                        closeFloatingOverlays()
                                    },
                                    onLongPressStart = { pos ->
                                        val lines = session?.pageLines(currentPage).orEmpty()
                                        if (!lineSel.startLongPressAt(lines, pos.x, pos.y, lineMeasure)) {
                                            false
                                        } else {
                                            nativeSelectingInProgress = true
                                            showSelectionMenu = false
                                            showDictDialog = false
                                            syncNativePagedSelection()
                                            true
                                        }
                                    },
                                    onLongPressExtend = { pos ->
                                        val lines = session?.pageLines(currentPage).orEmpty()
                                        lineSel.extendLongPressTo(lines, pos.x, pos.y, lineMeasure)
                                        syncNativePagedSelection()
                                    },
                                    onLongPressEnd = {
                                        nativeSelectingInProgress = false
                                        syncNativePagedSelection()
                                        showSelectionMenu = lineSel.hasSelection
                                    },
                                    onDoubleTap = { pos ->
                                        val lines = session?.pageLines(currentPage).orEmpty()
                                        if (lineSel.startLongPressAt(lines, pos.x, pos.y, lineMeasure)) {
                                            syncNativePagedSelection()
                                            handleDoubleTapLookupFlow()
                                        }
                                    },
                                    onSingleTap = { pos ->
                                        nativeSingleTapAction.value(pos, size.width.toFloat(), size.height.toFloat())
                                    },
                                    onSwipe = { dx, dy ->
                                        when (
                                            ReaderPageGestures.onHorizontalSwipe(
                                                dx, dy,
                                                minDx = ReaderGestureMetrics.swipeMinPx(density),
                                                enabled = ReaderGestureRuntime.config.swipePageTurn,
                                            )
                                        ) {
                                            ReaderPageGesture.PREV_PAGE -> turnController.request(forward = false)
                                            ReaderPageGesture.NEXT_PAGE -> turnController.request(forward = true)
                                            else -> Unit
                                        }
                                    },
                                )
                            },
                    ) {
                        drawRect(color = bgColor)
                        nativePagedSelVisuals?.rects?.forEach { r ->
                            drawRect(
                                color = selectionTintColor,
                                topLeft = Offset(r.left, r.top),
                                size = androidx.compose.ui.geometry.Size(r.width, r.height),
                            )
                        }
                        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                        paint.color = fgColor.toArgb()
                        paint.typeface = FontManager.typefaceFor(context, features.fontKey.ifBlank { null })
                        for (line in pageLines) {
                            drawLayoutLine(
                                line,
                                paint,
                                pageImages,
                                pageHighlights,
                                lineSpans = pageLineSpans,
                                bionic = features.bionic,
                                sidemarkColors = pageSidemarks,
                                rtl = readerLayoutDirection == LayoutDirection.Rtl,
                                fallback = fontFallback,
                            )
                        }
                        if (features.ruler) {
                            val area = ReadingRuler.resolve(
                                fingerY = size.height / 2f,
                                viewportHeight = size.height,
                                config = ReadingRulerConfig(
                                    lineHeight = features.rulerLineHeight,
                                    lineHeightPx = pageLines.firstOrNull()?.height ?: 24f,
                                    followFinger = false,
                                ),
                            )
                            drawRect(
                                color = fgColor.copy(alpha = 0.12f),
                                topLeft = Offset(0f, area.top),
                                size = Size(size.width, area.height),
                            )
                        }
                    }
                    }
                    )
                    if (features.paragraphMode && session != null) {
                        ParagraphModeLayer(
                            session = session!!,
                            currentPage = currentPage,
                            onPrevPage = { turnController.request(forward = false) },
                            onNextPage = { turnController.request(forward = true) },
                            onToggleChrome = { showChrome = !showChrome },
                        )
                    }
                    // P1-2: full-text translation — 对照(段后插译/双栏) 或 替换(整章换文).
                    if (features.fullTextTranslationMode.isNotEmpty() && session != null) {
                        val ftSession = session!!
                        val ftChapter = remember(ftSession, currentPage) {
                            (0 until ftSession.chapterCount)
                                .lastOrNull { c -> ftSession.pageOfChapter(c) <= currentPage } ?: 0
                        }
                        // Translate the visible chapter on entry / chapter change.
                        // Re-running is the resume path: cached paragraphs return
                        // instantly and never re-issue a request (P1-2 验收#4).
                        if (fullTextState.status != TranslationJobStatus.RUNNING) {
                            LaunchedEffect(ftSession, ftChapter, features.fullTextTranslationMode) {
                                val raw = ftSession.chapterText(ftChapter)
                                if (raw.isBlank()) return@LaunchedEffect
                                val text = raw
                                val mode = FullTextTranslationMode.fromName(features.fullTextTranslationMode)
                                    ?: FullTextTranslationMode.INLINE
                                fullTextEngine.translateChapter(
                                    bookKey = bookKey,
                                    chapterIndex = ftChapter,
                                    chapterLabel = ftSession.chapterLabel(ftChapter),
                                    text = text,
                                    mode = mode,
                                )
                            }
                        }
                        FullTextTranslationLayer(
                            session = ftSession,
                            chapter = ftChapter,
                            state = fullTextState,
                            onPrevChapter = {
                                closeFloatingOverlays()
                                if (ftChapter > 0) {
                                    currentPage = ftSession.pageOfChapter(ftChapter - 1)
                                }
                            },
                            onNextChapter = {
                                closeFloatingOverlays()
                                if (ftChapter + 1 < ftSession.chapterCount) {
                                    currentPage = ftSession.pageOfChapter(ftChapter + 1)
                                }
                            },
                            onToggleChrome = { showChrome = !showChrome },
                            onOpenTranslateSettings = { onOpenTranslateSettings?.invoke() },
                        )
                    }
                    if (features.speedReading && lines.isNotEmpty()) {
                        SpeedReadingLayer(
                            text = lines.joinToString(" ") { it.text },
                            wpm = ReaderFeatureCodec.clampedWpm(features),
                            onTap = { showChrome = !showChrome },
                        )
                    }
                }
            }
        }
    }

    // Top pull-down is reserved for pull-to-bookmark; tap center toggles chrome.
    ReaderChromeRevealStrip(
        chromeVisible = showChrome,
        modifier = Modifier.align(Alignment.TopCenter),
        enabled = false,
        onReveal = { showChrome = true },
    )

    // ── P0-5 configurable header / footer ─────────────────────────────────────
    // A thin always-on strip (not part of the toggleable chrome) that renders
    // the variables the user configured. It overlays the page rather than
    // resizing it — the viewport the engine paginated for must not change
    // when the bar is switched on, or every page break moves.
    ReaderChromeBar(
        config = effectiveHeaderConfig,
        contextProvider = {
            val s = session
            val chapterIdx = if (s is PagedDocumentSession) {
                s.chapterOf(currentPage)
            } else {
                s?.let { session2 ->
                    (0 until session2.chapterCount)
                        .lastOrNull { c -> session2.pageOfChapter(c) <= currentPage } ?: 0
                } ?: 0
            }
            val chapterStart = s?.pageOfChapter(chapterIdx) ?: 0
            val chapterEnd = s?.let { session2 ->
                if (chapterIdx + 1 < session2.chapterCount) {
                    session2.pageOfChapter(chapterIdx + 1)
                } else {
                    session2.pageCount
                }
            } ?: 0
            HeaderContext(
                bookTitle = book?.name,
                // Foliate reports the chapter through its own label channel; the
                // paged tracks resolve it from the session.
                chapterTitle = if (useFoliate) {
                    foliateLabel.takeIf { it.isNotBlank() }
                } else {
                    s?.chapterLabel(chapterIdx)?.takeIf { it.isNotBlank() }
                },
                currentPage = if (pageCount > 0) currentPage + 1 else null,
                totalPages = pageCount.takeIf { it > 0 },
                chapterCharsRemaining = if (useFoliate) {
                    null
                } else {
                    s?.let { session2 ->
                        ReadingPace.charsRemainingInChapter(
                            chapterChars = session2.chapterText(chapterIdx).length,
                            pageWithinChapter = currentPage - chapterStart,
                            chapterPages = chapterEnd - chapterStart,
                        )
                    }
                },
                bookCharsRemaining = book?.totalChars?.let { total ->
                    ReadingPace.charsRemainingInBook(total, currentPage, pageCount)
                },
            )
        },
        modifier = Modifier
            .align(
                when (headerConfig.position) {
                    ChromePosition.TOP -> Alignment.TopCenter
                    ChromePosition.BOTTOM -> Alignment.BottomCenter
                },
            )
            .padding(top = bodyContentInsets.top, bottom = contentInsets.bottom),
    )

    // ── 章节切换提示 pill ─────────────────────────────────────────────────────
    // 只接有现成章节索引的轨道：chapterInfo 非空 ⟺ native chapter loader
    // （nativeChapterBar）或 Canvas 分页（chapterOf(currentPage)）。Foliate/CFI
    // 轨道没有独立章节索引，chapterInfo 恒为空串，此提示自动跳过。
    var chapterTipVisible by remember { mutableStateOf(false) }
    var chapterTipText by remember { mutableStateOf("") }
    var lastTipChapter by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(chapterInfo) {
        if (chapterInfo.isBlank()) return@LaunchedEffect
        if (lastTipChapter == null) {
            // 首次进入（打开书）不提示，只在「切换」时提示。
            lastTipChapter = chapterInfo
            return@LaunchedEffect
        }
        if (chapterInfo == lastTipChapter) return@LaunchedEffect
        lastTipChapter = chapterInfo
        chapterTipText = chapterInfo
        chapterTipVisible = true
        delay(MotionTokens.HINT.toLong())
        chapterTipVisible = false
    }

    // ── “欢迎回来”回顾卡（借鉴 Vayana）：离开超过 6 小时再打开时，
    // 显示离开时长、上次章节与上次高亮，点一下即关。每本书每次打开只弹一次。
    var recapVisible by remember { mutableStateOf(false) }
    var recapLines by remember { mutableStateOf<List<String>>(emptyList()) }
    var recapShown by remember(book?.key) { mutableStateOf(false) }
    LaunchedEffect(book?.key, bookNotes) {
        val key = book?.key ?: return@LaunchedEffect
        if (recapShown) return@LaunchedEffect
        val lastRead = progressPrefs.updatedAtOf(key) ?: return@LaunchedEffect
        val away = System.currentTimeMillis() - lastRead
        if (away < RECAP_MIN_AWAY_MS) return@LaunchedEffect
        recapShown = true
        val hours = away / 3_600_000L
        val awayText = if (hours >= 24) {
            "${hours / 24} " + i18nState.localization.t("days ago")
        } else {
            "$hours " + i18nState.localization.t("hours ago")
        }
        val lastNote = bookNotes.maxByOrNull { it.date.orEmpty() }
        recapLines = listOfNotNull(
            i18nState.localization.t("Last read") + ": " + awayText,
            lastNote?.chapter?.takeIf { it.isNotBlank() },
            lastNote?.text?.let { com.koodoreader.core.common.Utf16Clusters.takeSafe(it, 80) }?.takeIf { it.isNotBlank() },
        )
        recapVisible = true
    }
    androidx.compose.runtime.LaunchedEffect(recapVisible) {
        if (recapVisible) {
            delay(4500L)
            recapVisible = false
        }
    }
    androidx.compose.runtime.LaunchedEffect(showChrome) {
        if (showChrome) recapVisible = false
    }
    // Live selection counter, shown while a selection handle is dragged.
    // Sits at the bottom centre, clear of the drag finger.
    SelectionCountBadge(
        visible = selectionCharCount > 0,
        characterCount = selectionCharCount,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = SpaceTokens.xl.dp),
    )

    AnimatedVisibility(
        visible = chapterTipVisible,
        enter = fadeIn(tween(MotionTokens.NORMAL, easing = KoodoMotion.Emphasized)),
        exit = fadeOut(tween(MotionTokens.SLOW)),
        modifier = Modifier.align(Alignment.TopCenter),
    ) {
        Surface(
            shape = KoodoChipShape,
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
            shadowElevation = 2.dp,
        ) {
            Text(
                chapterTipText,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                modifier = Modifier.padding(
                    horizontal = SpaceTokens.md.dp,
                    vertical = SpaceTokens.sm.dp,
                ),
            )
        }
    }

    // ── “欢迎回来”回顾卡：点任意处关闭 ──
    AnimatedVisibility(
        visible = recapVisible,
        enter = fadeIn(tween(MotionTokens.NORMAL)) + slideInVertically(tween(MotionTokens.NORMAL)) { -it / 4 },
        exit = fadeOut(tween(MotionTokens.FAST)),
        modifier = Modifier.align(Alignment.TopCenter),
    ) {
        Surface(
            onClick = { recapVisible = false },
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 3.dp,
            modifier = Modifier
                .padding(
                    horizontal = SpaceTokens.lg.dp,
                    vertical = SpaceTokens.sm.dp,
                )
                .padding(top = contentInsets.top),
        ) {
            Column(
                modifier = Modifier.padding(
                    horizontal = SpaceTokens.lg.dp,
                    vertical = SpaceTokens.md.dp,
                ),
            ) {
                Text(
                    t("Welcome back"),
                    style = MaterialTheme.typography.titleSmall,
                )
                recapLines.forEach { line ->
                    Text(
                        line,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    // ── 首次进入阅读页引导：一次性、点任意处可跳过 ──
    val (guideVisible, dismissGuide) = rememberReaderFirstRunGuide()
    ReaderFirstRunGuide(
        visible = guideVisible,
        onDismiss = dismissGuide,
        modifier = Modifier.fillMaxSize(),
    )

    // ── P0-7：注释弹层（纸片/气泡/便签/经典）。点击高亮行 → 取锚点屏幕坐标 →
    // Popup 展示；靠近边缘自动翻转；翻页/滚动时随锚点重算（同一 code path）。 ──
    val openAnnotation = openAnnotationKey?.let { key ->
        bookNotes.firstOrNull { it.key == key }
    }
    val popupAnchorRect = annotationPopupAnchor
    if (openAnnotation != null && popupAnchorRect != null) {
        val popupDensity = LocalDensity.current.density
        val configuration = LocalConfiguration.current
        val screenW = with(LocalDensity.current) { configuration.screenWidthDp.dp.toPx() }
        val screenH = with(LocalDensity.current) { configuration.screenHeightDp.dp.toPx() }
        // In the native scrolled track the anchor is in layout coordinates;
        // subtract the visible top so the popup sticks to the moving text.
        val effectiveAnchor = if (useNativeTextReader && features.scrolled) {
            popupAnchorRect.copy(
                top = popupAnchorRect.top - nativeScrollTopPx,
                bottom = popupAnchorRect.bottom - nativeScrollTopPx,
            )
        } else {
            popupAnchorRect
        }
        val style = com.koodoreader.engine.annotate.AnnotationPopupStyle.fromKey(
            features.annotationPopupStyle,
        )
        val maxW = com.koodoreader.engine.annotate.AnnotationPopupGeometry.maxCardWidthPx(
            style, screenW, popupDensity,
        )
        // Two-pass measure: place with a height estimate first so the card can
        // report its real height, then place again with the measured value.
        var measuredHeightPx by remember(openAnnotationKey) { mutableStateOf(0f) }
        val placement = com.koodoreader.engine.annotate.AnnotationPopupGeometry.place(
            anchor = effectiveAnchor,
            cardWidthPx = maxW,
            cardHeightPx = measuredHeightPx,
            viewportLeftPx = 0f,
            viewportTopPx = 0f,
            viewportRightPx = screenW,
            viewportBottomPx = screenH,
            style = style,
            density = popupDensity,
        )
        // Dismiss when the anchor scrolled well outside the visible page.
        if (com.koodoreader.engine.annotate.AnnotationPopupGeometry.shouldDismiss(
                effectiveAnchor, 0f, screenH,
            )
        ) {
            openAnnotationKey = null
            annotationPopupAnchor = null
        } else {
            androidx.compose.ui.window.Popup(
                popupPositionProvider = object : androidx.compose.ui.window.PopupPositionProvider {
                    override fun calculatePosition(
                        anchorBounds: androidx.compose.ui.unit.IntRect,
                        windowSize: androidx.compose.ui.unit.IntSize,
                        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
                        popupContentSize: androidx.compose.ui.unit.IntSize,
                    ): androidx.compose.ui.unit.IntOffset = androidx.compose.ui.unit.IntOffset(
                        placement.left.toInt(),
                        placement.top.toInt(),
                    )
                },
                onDismissRequest = {
                    openAnnotationKey = null
                    annotationPopupAnchor = null
                },
            ) {
                com.koodoreader.reader.reader.AnnotationPopupCard(
                    content = com.koodoreader.reader.reader.AnnotationPopupContent(
                        excerpt = openAnnotation.text.orEmpty(),
                        noteText = openAnnotation.notes.orEmpty(),
                        storedColor = openAnnotation.color,
                        tags = runCatching {
                            org.json.JSONArray(openAnnotation.tag.orEmpty())
                                .let { arr -> (0 until arr.length()).map { arr.getString(it) } }
                        }.getOrDefault(emptyList()),
                        chapter = openAnnotation.chapter.orEmpty(),
                    ),
                    placement = placement,
                    style = style,
                    onDismiss = {
                        openAnnotationKey = null
                        annotationPopupAnchor = null
                    },
                    onStyleChange = { next ->
                        featurePrefs.save(
                            features.copy(annotationPopupStyle = next.key),
                        )
                    },
                )
            }
        }
    }

    // ── 常驻页眉 / 页脚（非菜单态显示，严格在上下边距带内，不拦截触摸） ──
    val pageHeaderTitle = when {
        useFoliate -> foliateLabel.ifBlank { book?.name.orEmpty() }
        useNativeTextReader -> nativeChapterBar.ifBlank { chapterInfo }.ifBlank { book?.name.orEmpty() }
        else -> chapterInfo.ifBlank { book?.name.orEmpty() }
    }
    val infoCurrentPage: Int?
    val infoTotalPages: Int?
    val infoFraction: Float
    val infoPageLabel: String
    when {
        useFoliate -> {
            infoCurrentPage = foliateSecPage.takeIf { it > 0 }
            infoTotalPages = foliateSecPages.takeIf { it > 0 }
            infoFraction = foliateFraction.toFloat()
            infoPageLabel = ""
        }
        useNativeTextReader -> {
            infoCurrentPage = null
            infoTotalPages = null
            infoFraction = nativeFraction.toFloat()
            infoPageLabel = nativePageLabel
        }
        else -> {
            infoCurrentPage = if (pageCount > 0) currentPage + 1 else null
            infoTotalPages = pageCount.takeIf { it > 0 }
            infoFraction = if (pageCount > 0) (currentPage + 1).toFloat() / pageCount else 0f
            infoPageLabel = ""
        }
    }
    ReaderPageInfoBars(
        settings = pageInfoSettings,
        chromeVisible = showChrome || bookmarkPullUi.visible,
        chapterTitle = pageHeaderTitle,
        currentPage = infoCurrentPage,
        totalPages = infoTotalPages,
        fraction = infoFraction,
        pageLabel = infoPageLabel,
        contentInsets = contentInsets,
        textColor = fgColor,
        horizontalPadding = maxOf(20.dp, readerSettings.marginLeft.coerceAtLeast(0f).dp),
        headerTopOffsetDp = contentInsets.top,
        footerBottomOffsetDp = contentInsets.bottom,
    )

    val cardSurface = if (readerPageIsDark) {
        androidx.compose.ui.graphics.lerp(readerScheme.background, Color(0xFF2A332C), 0.35f)
    } else {
        androidx.compose.ui.graphics.lerp(readerScheme.background, Color(0xFFFCFBF4), 0.65f)
    }
    val cardContent = fgColor
    val handleGreen = if (readerPageIsDark) Color(0xFF67B883) else Color(0xFF3E8E5A)
    val vpW = if (rootBoxSizePx.width > 0) rootBoxSizePx.width.toFloat()
        else LocalConfiguration.current.screenWidthDp.dp.value * density
    val vpH = if (rootBoxSizePx.height > 0) rootBoxSizePx.height.toFloat()
        else LocalConfiguration.current.screenHeightDp.dp.value * density

    val nativeSelOffsetX = nativeViewBounds.left - rootBoxOriginInRoot.x
    val nativeSelOffsetY = nativeViewBounds.top - rootBoxOriginInRoot.y
    val unifiedHandles: FloatArray? = when {
        useFoliate -> foliateSelGeometry
            ?.takeIf { selectionExcerpt.isNotBlank() }
            ?.let { floatArrayOf(it.startDotX, it.startLineTop, it.endDotX, it.endLineBottom) }
        useNativeTextReader -> null
        else -> nativePagedSelVisuals?.let {
            floatArrayOf(
                it.start.x + nativeSelOffsetX,
                it.start.lineTop + nativeSelOffsetY,
                it.end.x + nativeSelOffsetX,
                it.end.lineBottom + nativeSelOffsetY,
            )
        }
    }
    if (unifiedHandles != null) {
        val handles = unifiedHandles
        val textLines = if (!useFoliate && !useNativeTextReader && lineSel.hasSelection) {
            nativePagedLinesForSel.filter { lineSel.intersects(it) }
        } else {
            emptyList()
        }
        val firstSelLine = textLines.minWithOrNull(compareBy({ it.column }, { it.y }))
        val lastSelLine = textLines.maxWithOrNull(compareBy({ it.column }, { it.y }))
        val lineBounds: HandleLineBounds? = when {
            useFoliate -> {
                val arr = foliateLineBoundsPx
                if (arr != null && arr.size >= 4) {
                    HandleLineBounds(arr[0], arr[1], arr[2], arr[3])
                } else {
                    foliateSelGeometry?.let {
                        HandleLineBounds(
                            it.startLineTop, it.startLineTop + 24f * density,
                            it.endLineBottom - 24f * density, it.endLineBottom,
                        )
                    }
                }
            }
            firstSelLine != null && lastSelLine != null -> HandleLineBounds(
                firstSelLine.y + nativeSelOffsetY,
                firstSelLine.y + firstSelLine.height + nativeSelOffsetY,
                lastSelLine.y + nativeSelOffsetY,
                lastSelLine.y + lastSelLine.height + nativeSelOffsetY,
            )
            else -> null
        }
        if (lineBounds != null) {
            val lb = lineBounds
            val halfHandleBoxPx = 22f * density
            val handleEdgeGapPx = 2f * density
            val minHandleCenterX = halfHandleBoxPx
            val maxHandleCenterX = (vpW - halfHandleBoxPx).coerceAtLeast(minHandleCenterX)
            val minHandleCenterY = bodyContentInsets.topPx.toFloat() + halfHandleBoxPx + handleEdgeGapPx
            val maxHandleCenterY = (
                vpH - bodyContentInsets.bottomPx.toFloat() - halfHandleBoxPx - handleEdgeGapPx
            ).coerceAtLeast(minHandleCenterY)
            val startProbe = remember { floatArrayOf(0f, 0f) }
            val endProbe = remember { floatArrayOf(0f, 0f) }
            var startProbed by remember { mutableStateOf(false) }
            var endProbed by remember { mutableStateOf(false) }
            ReedenSelectionHandle(
                anchorX = handles[0],
                lineTop = lb.startTop,
                lineBottom = lb.startBottom,
                isStartHandle = true,
                color = handleGreen,
                minCenterXPx = minHandleCenterX,
                maxCenterXPx = maxHandleCenterX,
                minCenterYPx = minHandleCenterY,
                maxCenterYPx = maxHandleCenterY,
                onDragStart = {
                    startProbe[0] = handles[0]; startProbe[1] = lb.startTop
                    startProbed = false
                    nativeHandleDragging = true
                    selectionAdjusting = true
                },
                onDragProbe = { px, py ->
                    startProbe[0] = px; startProbe[1] = py
                    startProbed = true
                    if (useFoliate) {
                        val cssX = (px + rootBoxOriginInRoot.x - foliateViewBounds.left) / density
                        val cssY = (py + rootBoxOriginInRoot.y - foliateViewBounds.top) / density
                        foliateHandleMoves.trySend(FoliateHandleMove(cssX, cssY, startEdge = true, isLast = false))
                    } else {
                        lineSel.dragHandleTo(
                            true, nativePagedLinesForSel,
                            px - nativeSelOffsetX, py - nativeSelOffsetY, lineMeasure,
                        )
                        syncNativePagedSelection()
                    }
                },
                onDragEnd = {
                    if (useFoliate && startProbed) {
                        val cssX = (startProbe[0] + rootBoxOriginInRoot.x - foliateViewBounds.left) / density
                        val cssY = (startProbe[1] + rootBoxOriginInRoot.y - foliateViewBounds.top) / density
                        foliateHandleMoves.trySend(FoliateHandleMove(cssX, cssY, startEdge = true, isLast = true))
                    } else {
                        nativeHandleDragging = false
                        selectionAdjusting = false
                    }
                },
            )
            ReedenSelectionHandle(
                anchorX = handles[2],
                lineTop = lb.endTop,
                lineBottom = lb.endBottom,
                isStartHandle = false,
                color = handleGreen,
                minCenterXPx = minHandleCenterX,
                maxCenterXPx = maxHandleCenterX,
                minCenterYPx = minHandleCenterY,
                maxCenterYPx = maxHandleCenterY,
                onDragStart = {
                    endProbe[0] = handles[2]; endProbe[1] = lb.endBottom
                    endProbed = false
                    nativeHandleDragging = true
                    selectionAdjusting = true
                },
                onDragProbe = { px, py ->
                    endProbe[0] = px; endProbe[1] = py
                    endProbed = true
                    if (useFoliate) {
                        val cssX = (px + rootBoxOriginInRoot.x - foliateViewBounds.left) / density
                        val cssY = (py + rootBoxOriginInRoot.y - foliateViewBounds.top) / density
                        foliateHandleMoves.trySend(FoliateHandleMove(cssX, cssY, startEdge = false, isLast = false))
                    } else {
                        lineSel.dragHandleTo(
                            false, nativePagedLinesForSel,
                            px - nativeSelOffsetX, py - nativeSelOffsetY, lineMeasure,
                        )
                        syncNativePagedSelection()
                    }
                },
                onDragEnd = {
                    if (useFoliate && endProbed) {
                        val cssX = (endProbe[0] + rootBoxOriginInRoot.x - foliateViewBounds.left) / density
                        val cssY = (endProbe[1] + rootBoxOriginInRoot.y - foliateViewBounds.top) / density
                        foliateHandleMoves.trySend(FoliateHandleMove(cssX, cssY, startEdge = false, isLast = true))
                    } else {
                        nativeHandleDragging = false
                        selectionAdjusting = false
                    }
                },
            )
        }
    }

    val cardAnchorRect: Rect? = when {
        useFoliate -> foliateSelGeometry?.let { Rect(it.boundsLeft, it.boundsTop, it.boundsRight, it.boundsBottom) }
        useNativeTextReader -> textReaderControl.selectionAnchorRect.takeIf { it != Rect.Zero }
        else -> nativePagedSelVisuals?.bounds?.let {
            Rect(
                it.left + nativeSelOffsetX, it.top + nativeSelOffsetY,
                it.right + nativeSelOffsetX, it.bottom + nativeSelOffsetY,
            )
        }
    }
    val cardArrowX: Float = when {
        useFoliate -> foliateSelGeometry?.startDotX ?: 0f
        useNativeTextReader -> textReaderControl.selectionArrowX
        else -> nativePagedSelVisuals?.start?.x?.plus(nativeSelOffsetX) ?: 0f
    }

    if (showSelectionMenu && !selectionAdjusting && !nativeHandleDragging &&
        !nativeSelectingInProgress && cardAnchorRect != null &&
        FoliateSelectionMenu.visible(currentSelectionText())
    ) {
        val anchor = cardAnchorRect
        val clipboard = LocalClipboardManager.current
        ReaderSelectionCard(
            anchorLeft = anchor.left,
            anchorTop = anchor.top,
            anchorRight = anchor.right,
            anchorBottom = anchor.bottom,
            arrowTargetX = cardArrowX,
            viewportWidthPx = vpW,
            viewportHeightPx = vpH,
            safeTopPx = bodyContentInsets.topPx.toFloat(),
            safeBottomPx = bodyContentInsets.bottomPx.toFloat(),
            highlighted = isSelectionHighlighted(),
            actions = selectionActions,
            surfaceColor = cardSurface,
            contentColor = cardContent,
            eink = features.eink,
            onColorHighlight = { saveHighlight(it) },
            onDeleteHighlight = { deleteHighlight() },
            onAction = { runSelectionAction(it, clipboard) },
        )
    }

    if (showDictDialog) {
        val anchor = cardAnchorRect ?: Rect(vpW * 0.15f, vpH * 0.3f, vpW * 0.85f, vpH * 0.3f + 30f)
        ReaderDictionaryBubble(
            anchorLeft = anchor.left,
            anchorTop = anchor.top,
            anchorRight = anchor.right,
            anchorBottom = anchor.bottom,
            arrowTargetX = if (cardArrowX > 0f) cardArrowX else (anchor.left + anchor.right) / 2f,
            viewportWidthPx = vpW,
            viewportHeightPx = vpH,
            safeTopPx = bodyContentInsets.topPx.toFloat(),
            safeBottomPx = bodyContentInsets.bottomPx.toFloat(),
            headword = dictHeadword,
            body = dictResultText,
            loading = dictLoading,
            saved = dictSaved,
            surfaceColor = cardSurface,
            contentColor = cardContent,
            eink = features.eink,
            onSaveWord = {
                if (!dictSaved && dictHeadword.isNotBlank()) {
                    dictSaved = true
                    val entry = dictHeadword
                    val sentence = currentSelectionText().trim()
                    readerScope.launch {
                        withContext(Dispatchers.IO) {
                            WordBank.add(
                                db = db,
                                bookKey = bookKey,
                                word = entry,
                                sentence = sentence,
                            )
                        }
                    }
                }
            },
            onTranslate = { startTranslation() },
            onClose = { clearActiveSelection() },
        )
    }

    val footnoteBubbleText = footnoteText ?: footnoteBody
    if (!footnoteBubbleText.isNullOrBlank()) {
        val fa = footnoteBubbleAnchor ?: Rect(vpW * 0.2f, vpH * 0.35f, vpW * 0.8f, vpH * 0.35f + 24f)
        ReaderFootnoteBubble(
            anchorLeft = fa.left,
            anchorTop = fa.top,
            anchorRight = fa.right,
            anchorBottom = fa.bottom,
            viewportWidthPx = vpW,
            viewportHeightPx = vpH,
            safeTopPx = bodyContentInsets.topPx.toFloat(),
            safeBottomPx = bodyContentInsets.bottomPx.toFloat(),
            text = footnoteBubbleText,
            darkPage = readerPageIsDark,
            surfaceColor = cardSurface,
            onJump = if (footnoteText != null && !footnoteJumpHref.isNullOrBlank()) {
                {
                    val href = footnoteJumpHref
                    footnoteText = null
                    footnoteJumpHref = null
                    footnoteBubbleAnchor = null
                    if (!href.isNullOrBlank()) handleLink(href)
                }
            } else null,
        )
    }

    val readerRibbonColor = if (readerPageIsDark) {
        Color(0xFFE8E4D8).copy(alpha = 0.88f)
    } else {
        androidx.compose.ui.graphics.lerp(fgColor, bgColor, 0.12f)
    }
    BookmarkRibbonOverlay(
        visible = bookmarkedEntity != null && !bookmarkPullUi.visible,
        bookmarked = bookmarkedEntity != null,
        ribbonColor = readerRibbonColor,
    )
    BookmarkPullIndicator(
        visible = bookmarkPullUi.visible,
        ui = bookmarkPullUi,
        ribbonColor = readerRibbonColor,
    )

    } // Box wrapping Scaffold + selection overlay

    // ── 翻译弹窗（选词翻译，P6 feature/translate 接线点） ──────────────────────
    if (translateState.visible) {
        val i18n = LocalI18n.current
        val clipboard = LocalClipboardManager.current
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            TranslationPopup(
                state = translateState,
                sources = translateController.sources(),
                onSourceSelected = { id ->
                    readerScope.launch { translateController.switchProviderAndTranslate(id) }
                },
                onRetry = { readerScope.launch { translateController.translate() } },
                onCopy = { payload -> clipboard.setText(AnnotatedString(payload)) },
                onDismiss = { translateController.dismiss() },
                onOpenSettings = onOpenTranslateSettings,
                labels = TranslationPopupLabels.from { key -> i18n.localization.t(key) },
            )
        }
    }

    // ── TTS 句级高亮跟随 ─────────────────────────────────────────────────────
    // Polls the sentence being spoken and maps its char offsets to a block index
    // (the native text renderer highlights whole blocks). The foliate WebView
    // track is not covered: P1-3 scopes the highlight to the text renderer.
    LaunchedEffect(
        ttsSessionActive,
        connectedTtsSvc,
        useNativeTextReader,
        chapterLoader,
        nativeCurrentLocation.chapterId,
    ) {
        val svc = connectedTtsSvc
        val loader = chapterLoader
        val chapterId = nativeCurrentLocation.chapterId
        if (!ttsSessionActive || svc == null || loader == null || !useNativeTextReader ||
            chapterId.isBlank()
        ) {
            ttsHighlightBlock = null
            return@LaunchedEffect
        }
        // loader is TextRulesChapterLoader when rules exist: block text already
        // matches what startTts handed to svc.loadChapter (purified once).
        val blocks = withContext(Dispatchers.IO) { loader.load(chapterId).blocks }
        val follower = TtsHighlightFollower.fromBlocks(
            blocks.mapIndexed { index, block ->
                index to block.text
            },
        )
        while (isActive) {
            ttsHighlightBlock = follower.follow(svc.sessionController().current)
            delay(300)
        }
    }

    // ── 可收起悬浮 TTS 迷你播放条（收起不停播） ─────────────────────────────────
    if (ttsSessionActive && !showTtsControl && connectedTtsSvc != null) {
        val miniSvc = connectedTtsSvc!!
        val miniUi = miniSvc.uiStateFlow.collectAsStateWithLifecycle().value
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            androidx.compose.material3.Surface(
                modifier = Modifier.padding(bottom = if (showChrome) 205.dp else 56.dp),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
                color = bgColor,
                shadowElevation = 8.dp,
                border = androidx.compose.foundation.BorderStroke(1.dp, fgColor.copy(alpha = 0.14f)),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    IconButton(onClick = { miniSvc.previous() }, modifier = Modifier.size(36.dp)) {
                        Text("‹", fontSize = 22.sp, color = fgColor, fontWeight = FontWeight.Bold)
                    }
                    IconButton(onClick = { if (miniUi.isPlaying) miniSvc.pause() else miniSvc.play() }, modifier = Modifier.size(38.dp)) {
                        Icon(
                            painter = painterResource(if (miniUi.isPlaying) R.drawable.ic_r_pause else R.drawable.ic_r_play),
                            contentDescription = t("Play"),
                            tint = fgColor,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    IconButton(onClick = { miniSvc.next() }, modifier = Modifier.size(36.dp)) {
                        Text("›", fontSize = 22.sp, color = fgColor, fontWeight = FontWeight.Bold)
                    }
                    androidx.compose.material3.TextButton(onClick = { showTtsControl = true }) {
                        val statusText = miniUi.progressLabel.ifBlank { i18nState.localization.t(miniUi.primaryLabelKey) }
                        Text(
                            "${i18nState.localization.t("Controls")}" + if (statusText.isNotBlank()) " · $statusText" else "",
                            fontSize = 12.sp,
                            color = fgColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = { stopTts() }, modifier = Modifier.size(34.dp)) {
                        Icon(painter = painterResource(R.drawable.ic_r_close), contentDescription = t("Close"), tint = fgColor, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }

    // ── TTS 控制栏（底部） ────────────────────────────────────────────────────
    if (showTtsControl) {
        val svc = connectedTtsSvc
        if (svc != null) {
            val uiState = svc.uiStateFlow.collectAsStateWithLifecycle().value
            TtsControlSheet(
                state = uiState,
                onCommand = { cmd ->
                    when (cmd) {
                        TtsMediaCommand.PLAY        -> svc.play()
                        TtsMediaCommand.PAUSE       -> svc.pause()
                        TtsMediaCommand.STOP        -> stopTts()
                        TtsMediaCommand.NEXT        -> svc.next()
                        TtsMediaCommand.PREVIOUS    -> svc.previous()
                        TtsMediaCommand.PLAY_PAUSE  -> if (uiState.isPlaying) svc.pause() else svc.play()
                        TtsMediaCommand.FAST_FORWARD -> svc.next()
                        TtsMediaCommand.REWIND      -> svc.previous()
                        else -> {}
                    }
                },
                onDismiss = { showTtsControl = false },
                onVoiceClick = {
                    runCatching {
                        context.startActivity(android.content.Intent("android.settings.TTS_SETTINGS"))
                    }
                },
                onSpeedChange = { value -> svc.updateConfig { it.copy(voiceSpeed = value) } },
                onPitchChange = { value -> svc.updateConfig { it.copy(pitch = value) } },
                onVolumeChange = { value -> svc.updateConfig { it.copy(volume = value) } },
                onSleepTimer = { minutes -> svc.armSleepTimer(minutes) },
                onStopAtChapterEnd = { enabled -> svc.setStopAtChapterEnd(enabled) },
                translate = { key -> i18nState.localization.t(key) },
            )
        }
    }

    // ── 目录底部抽屉（含「目录 / 笔记」切换、当前章高亮、搜索） ─────────────────────
    if (showToc) {
        val tocItems = when {
            useFoliate -> TocMappings.fromFoliate(foliateToc)
            useNativeTextReader -> chapterLoader
                ?.descriptors()
                ?.let(TocMappings::fromChapterDescriptors)
                .orEmpty()
            else -> session?.let { s ->
                if (s is EpubBookSession) s.tocFlatItems()
                else TocMappings.fromSessionChapters(s.chapterCount) { s.chapterLabel(it) }
            }.orEmpty()
        }
        val tocCurrentId = when {
            useFoliate -> foliateCurrentTocId(tocItems, foliateLabel, foliateCfi)
            useNativeTextReader -> nativeCurrentLocation.chapterId
            else -> null
        }
        var tocDrawerTab by remember { androidx.compose.runtime.mutableIntStateOf(0) }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.30f))
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                ) { showToc = false },
        )
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            androidx.compose.material3.Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.80f),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                color = bgColor,
                contentColor = fgColor,
                shadowElevation = 12.dp,
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Spacer(Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .width(36.dp)
                            .height(4.dp)
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(2.dp))
                            .background(fgColor.copy(alpha = 0.25f))
                            .align(Alignment.CenterHorizontally),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = BookTitleCleaner.shortTitle(book?.name),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = fgColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { showToc = false }) {
                            Icon(painter = painterResource(R.drawable.ic_r_close), contentDescription = t("Close"), tint = fgColor)
                        }
                    }
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val tabsList = listOf(t("Content"), t("Notes Tab"))
                        tabsList.forEachIndexed { idx, label ->
                            val selected = tocDrawerTab == idx
                            Box(
                                modifier = Modifier
                                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                                    .background(if (selected) fgColor.copy(alpha = 0.14f) else MaterialTheme.colorScheme.primary.copy(alpha = 0.10f))
                                    .clickable { tocDrawerTab = idx }
                                    .padding(horizontal = 16.dp, vertical = 7.dp),
                            ) {
                                Text(
                                    label,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) fgColor else MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    androidx.compose.material3.HorizontalDivider(color = fgColor.copy(alpha = 0.08f))
                    if (tocDrawerTab == 0) {
                        TocPanel(
                            items = tocItems,
                            currentId = tocCurrentId,
                            onJump = { item ->
                                closeFloatingOverlays()
                                tapGate.cancelPendingTap()
                                when {
                                    useFoliate -> {
                                        val target = item.cfi?.takeIf { it.isNotBlank() } ?: item.href.orEmpty()
                                        readerScope.launch(Dispatchers.IO) {
                                            runCatching { foliateBridge?.goTo(target) }
                                        }
                                    }
                                    useNativeTextReader -> textReaderControl.jumpTo(TextLocation(item.id, 0))
                                    else -> session?.let { s ->
                                        val target = item.cfi?.let { s.pageForCfi(it) }
                                            ?: item.href?.let { href ->
                                                (0 until s.chapterCount).firstOrNull { s.chapterHref(it) == href }
                                                    ?.let { s.pageOfChapter(it) }
                                            }
                                            ?: item.id.toIntOrNull()?.let { s.pageOfChapter(it) }
                                        if (target != null) currentPage = target
                                    }
                                }
                                showToc = false
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        BookAnnotationsScreen(
                            notes = annotationNotes,
                            bookmarks = annotationBookmarks,
                            onJump = { cfi ->
                                showToc = false
                                jumpToCfi(cfi)
                            },
                            onRecolor = { note, color ->
                                annotationScope.launch {
                                    bookAnnotations.changeHighlightColor(note.key, color)
                                    val cfi = note.cfi
                                    if (useFoliate && !cfi.isNullOrBlank()) {
                                        withContext(Dispatchers.IO) {
                                            runCatching { foliateBridge?.addHighlight(cfi, HighlightPalette.readerCss(color, readerPageIsDark)) }
                                        }
                                    }
                                }
                            },
                            onAddNote = { content ->
                                if (content.isNotBlank()) {
                                    val meta = noteMetaForCurrentPosition()
                                    val pageCfi = currentBookmarkAnchor()?.first
                                    annotationScope.launch {
                                        bookAnnotations.addNote(
                                            content = content.trim(),
                                            chapter = meta.chapter,
                                            cfi = pageCfi,
                                            color = HighlightColor.YELLOW.code.toLong(),
                                            chapterIndex = meta.chapterIndex,
                                            percentage = meta.percentage,
                                        )
                                    }
                                }
                            },
                            onEditNote = { note, content ->
                                annotationScope.launch { bookAnnotations.editNote(note.key, content) }
                            },
                            onDeleteNote = { note ->
                                annotationScope.launch { bookAnnotations.deleteNote(note.key) }
                            },
                            onDeleteBookmark = { bookmark ->
                                annotationScope.launch { bookAnnotations.deleteBookmark(bookmark.key) }
                            },
                        )
                    }
                }
            }
        }
    }

    // ── 笔记输入对话框 ─────────────────────────────────────────────────────────
    if (showNoteDialog) {
        val previewText = com.koodoreader.core.common.Utf16Clusters.takeSafe(currentSelectionText(), 120)
        AlertDialog(
            onDismissRequest = { showNoteDialog = false },
            title = { Text(t("Note")) },
            text = {
                Column {
                    if (previewText.isNotBlank()) {
                        Text(previewText, style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = noteText,
                        onValueChange = { noteText = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = false,
                        minLines = 4,
                        maxLines = 10,
                        label = { Text(t("Note")) },
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { saveNote() },
                    enabled = noteText.isNotBlank(),
                    modifier = Modifier.koodoPressScale(),
                ) { Text(t("Save")) }
            },
            dismissButton = {
                TextButton(onClick = { showNoteDialog = false }, modifier = Modifier.koodoPressScale()) { Text(t("Cancel")) }
            },
        )
    }

    imagePreview?.let { preview ->
        val bmp = pageImages["${preview.position.spineIndex}:${preview.imageSrc}"]
        AlertDialog(
            onDismissRequest = { imagePreview = null },
            title = { Text(t("Image")) },
            text = {
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = preview.text,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Text(preview.imageSrc.orEmpty())
                }
            },
            confirmButton = {
                TextButton(onClick = { imagePreview = null }, modifier = Modifier.koodoPressScale()) { Text(t("Close")) }
            },
        )
    }
    if (showAi) {
        AlertDialog(
            onDismissRequest = { showAi = false },
            title = { Text(t("Ask AI")) },
            text = {
                Column {
                    OutlinedTextField(
                        value = aiQuestion,
                        onValueChange = { aiQuestion = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(t("Ask a question")) },
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (aiBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .height(20.dp)
                                    .width(20.dp),
                            )
                            Spacer(Modifier.width(12.dp))
                            TextButton(
                                onClick = { cancelAi() },
                                modifier = Modifier.koodoPressScale(),
                            ) {
                                Text(t("Cancel"))
                            }
                        }
                    }
                    if (aiAnswer.isNotBlank()) {
                        Text(
                            if (aiAnswer == "Configure an AI service") t("Configure an AI service") else aiAnswer,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { runAi(summarize = false) }, enabled = !aiBusy, modifier = Modifier.koodoPressScale()) {
                    Text(t("Ask AI"))
                }
            },
            dismissButton = {
                TextButton(onClick = { runAi(summarize = true) }, enabled = !aiBusy, modifier = Modifier.koodoPressScale()) {
                    Text(t("Summarize this chapter"))
                }
            },
        )
    }

    // ── 搜索对话框 ──────────────────────────────────────────────────────────────
    if (showSearch) {
        AlertDialog(
            onDismissRequest = { closeSearchPanel() },
            title = { Text(t("Search in book")) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(t("Search")) },
                        singleLine = true,
                    )
                    Spacer(Modifier.height(12.dp))
                    if (useFoliate && foliateSearchHits.isNotEmpty()) {
                        Text("${foliateSearchHits.size}", style = MaterialTheme.typography.labelSmall)
                        Spacer(Modifier.height(4.dp))
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(280.dp),
                        ) {
                            items(foliateSearchHits) { hit ->
                                Text(
                                    hit.excerpt.ifBlank { hit.href },
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { jumpToFoliateHit(hit) }
                                        .padding(horizontal = SpaceTokens.LIST_ITEM_HORIZONTAL.dp, vertical = SpaceTokens.LIST_ITEM_VERTICAL.dp),
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    } else if (useNativeTextReader && nativeSearchHits.isNotEmpty()) {
                        Text("${nativeSearchHits.size}", style = MaterialTheme.typography.labelSmall)
                        Spacer(Modifier.height(4.dp))
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(280.dp),
                        ) {
                            items(nativeSearchHits) { hit ->
                                Text(
                                    listOf(hit.title, hit.excerpt).filter { it.isNotBlank() }.joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { jumpToNativeSearchHit(hit) }
                                        .padding(horizontal = SpaceTokens.LIST_ITEM_HORIZONTAL.dp, vertical = SpaceTokens.LIST_ITEM_VERTICAL.dp),
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    } else if (searchResults.isEmpty() && nativeSearchHits.isEmpty()) {
                        Text(
                            t("Search in book"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Text("${searchResults.size}", style = MaterialTheme.typography.labelSmall)
                        Spacer(Modifier.height(4.dp))
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(280.dp),
                        ) {
                            items(searchResults) { hit ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { jumpToHit(hit) }
                                        .padding(horizontal = SpaceTokens.LIST_ITEM_HORIZONTAL.dp, vertical = SpaceTokens.LIST_ITEM_VERTICAL.dp),
                                ) {
                                    Row {
                                        Text(
                                            hit.contextBefore,
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                        Text(
                                            hit.matchedText,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        Text(
                                            hit.contextAfter,
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                    Spacer(Modifier.height(SpaceTokens.xs.dp))
                                    Text(
                                        hit.chapterTitle.ifBlank {
                                            session?.chapterLabel(hit.spineIndex).orEmpty()
                                        }.ifBlank { "${hit.spineIndex + 1}" },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { doSearch() }, modifier = Modifier.koodoPressScale()) { Text(t("Search")) }
            },
            dismissButton = {
                TextButton(onClick = { closeSearchPanel() }, modifier = Modifier.koodoPressScale()) { Text(t("Close")) }
            },
        )
    }

    if (bookmarkSheetOpen) {
        val bookmarkListTitle = t("Bookmarks")
        val emptyBookmarkListText = t("No bookmarks yet")
        val deleteBookmarkText = t("Delete")
        ModalBottomSheet(onDismissRequest = { bookmarkSheetOpen = false }) {
            Column(modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                Text(
                    bookmarkListTitle,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                if (annotationBookmarks.isEmpty()) {
                    Text(
                        emptyBookmarkListText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                        items(
                            annotationBookmarks.sortedBy { it.key.toLongOrNull() ?: 0L },
                            key = { it.key },
                        ) { b ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable {
                                            bookmarkSheetOpen = false
                                            b.cfi?.let { jumpToCfi(it) }
                                        },
                                ) {
                                    Text(
                                        b.label?.takeIf { it.isNotBlank() } ?: b.chapter.orEmpty(),
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val timeText = b.key.toLongOrNull()?.let { ts ->
                                        SimpleDateFormat("yy/MM/dd HH:mm", Locale.US).format(Date(ts))
                                    }.orEmpty()
                                    Text(
                                        listOf(b.chapter.orEmpty(), timeText)
                                            .filter { it.isNotBlank() }
                                            .joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                TextButton(
                                    onClick = {
                                        com.koodoreader.reader.shell.SyncTombstoneStore.get(context).recordDeletedBookmarkKeys(listOf(b.key))
                                        readerScope.launch { db.bookmarkDao().deleteByKey(b.key) }
                                    },
                                    modifier = Modifier.koodoPressScale(),
                                ) { Text(deleteBookmarkText) }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showBookAnnotations) {
        ModalBottomSheet(onDismissRequest = { showBookAnnotations = false }) {
            BookAnnotationsScreen(
                notes = annotationNotes,
                bookmarks = annotationBookmarks,
                onJump = { cfi ->
                    showBookAnnotations = false
                    jumpToCfi(cfi)
                },
                onRecolor = { note, color ->
                    annotationScope.launch {
                        bookAnnotations.changeHighlightColor(note.key, color)
                        val cfi = note.cfi
                        if (useFoliate && !cfi.isNullOrBlank()) {
                            withContext(Dispatchers.IO) {
                                runCatching { foliateBridge?.addHighlight(cfi, HighlightPalette.readerCss(color, readerPageIsDark)) }
                            }
                        }
                    }
                },
                onAddNote = { content ->
                    if (content.isNotBlank()) {
                        val meta = noteMetaForCurrentPosition()
                        val pageCfi = currentBookmarkAnchor()?.first
                        annotationScope.launch {
                            bookAnnotations.addNote(
                                content = content.trim(),
                                chapter = meta.chapter,
                                cfi = pageCfi,
                                color = HighlightColor.YELLOW.code.toLong(),
                                chapterIndex = meta.chapterIndex,
                                percentage = meta.percentage,
                            )
                        }
                    }
                },
                onEditNote = { note, content ->
                    annotationScope.launch { bookAnnotations.editNote(note.key, content) }
                },
                onDeleteNote = { note ->
                    annotationScope.launch { bookAnnotations.deleteNote(note.key) }
                },
                onDeleteBookmark = { bookmark ->
                    annotationScope.launch { bookAnnotations.deleteBookmark(bookmark.key) }
                },
            )
        }
    }
    // The selection sheet deliberately does NOT obscure the page: the reader is
    // choosing what to do with words they must still see, and a selection
    // highlight lives inside the WebView — hiding it hides the selection too.
    val readerModalObscured =
        showControlCenter || showBookAnnotations || showToc || showSearch || showBookImages || showTextRules
    ReaderNativeSurfaceObscurer(readerModalObscured, foliateBridge?.view)

    if (showBookImages && foliateBridge != null) {
        val bridgeForImages = foliateBridge!!
        ReaderBookImagesSheet(
            loadImages = { bridgeForImages.listBookImages() },
            loadThumb = { id -> bridgeForImages.getImageThumb(id, 260) },
            onSelectImage = { id ->
                showBookImages = false
                readerScope.launch(Dispatchers.IO) {
                    runCatching { bridgeForImages.goToBookImage(id) }
                }
            },
            onDismiss = { showBookImages = false },
        )
    }

    if (offlineReviewOpen) {
        val orgStoreForReview = remember(context) { com.koodoreader.reader.shell.org.BookOrgStore.get(context) }
        val offlineOrgSnap by orgStoreForReview.snapshot.collectAsStateWithLifecycle()
        androidx.compose.runtime.LaunchedEffect(bookKey, offlineReviewOpen) {
            offlineReviewInitialText = runCatching {
                com.koodoreader.reader.shell.notes.loadBookReview(context, bookKey).second
            }.getOrDefault("")
        }
        com.koodoreader.reader.shell.mine.BookReviewEditorDialog(
            bookKey = bookKey,
            bookName = BookTitleCleaner.shortTitle(book?.name),
            initialStars = offlineOrgSnap.bookRatings[bookKey] ?: 0,
            initialText = offlineReviewInitialText,
            onDismiss = { offlineReviewOpen = false },
            onSave = { stars, text ->
                readerScope.launch {
                    val ok = com.koodoreader.reader.shell.notes.saveBookReview(context, bookKey, stars, text, orgStoreForReview)
                    if (ok) offlineReviewOpen = false
                }
            },
        )
    }

    if (showTextRules) {
        ReaderTextRulesSheet(
            rulesJson = features.textRulesJson,
            onSave = { nextJson -> commitFeatures(features.copy(textRulesJson = nextJson)) },
            onDismiss = { showTextRules = false },
            bookKey = bookKey,
        )
    }

    if (showControlCenter) {
        ReaderControlCenterSheet(
            format = ReaderFormatKind.REFLOW,
            useFoliate = useFoliate,
            // The selector shows the stored choice, not the resolved render
            // (follow-app renders DEFAULT as NIGHT without rewriting it).
            readerThemeKind = storedReaderThemeKind,
            onTheme = { applyReaderThemeChoice(it) },
            fontScale = fontScale,
            onFontScale = { setFontScale(it) },
            state = features,
            onFeatureChange = { commitFeatures(it) },
            chromeState = chromeState,
            onChromeState = chromeViewModel::update,
            headerConfig = headerConfig,
            onHeaderConfig = headerViewModel::update,
            pageInfoSettings = pageInfoSettings,
            onPageInfoSettings = { next ->
                pageInfoSettings = next
                pageInfoPrefs.save(next)
            },
            marginTop = readerSettings.marginTop,
            marginRight = readerSettings.marginRight,
            marginBottom = readerSettings.marginBottom,
            marginLeft = readerSettings.marginLeft,
            onMargins = { top, right, bottom, left ->
                marginsExplicit = true
                marginsPrefStore.edit().putBoolean(KEY_MARGINS_EXPLICIT, true).apply()
                if (features.marginHorizontalPx != 0f) {
                    commitFeatures(features.copy(marginHorizontalPx = 0f))
                }
                settingsScope.launch {
                    settingsStore.save(
                        storedSettings.copy(
                            marginTop = top,
                            marginRight = right,
                            marginBottom = bottom,
                            marginLeft = left,
                        ),
                    )
                }
            },
            onDismiss = { showControlCenter = false },
        )
    }
    }
}

private data class NoteMeta(
    val chapter: String,
    val chapterIndex: Long,
    val percentage: String,
)

private suspend fun storedFractionForCfiFromDb(
    db: KoodoDatabase,
    bookKey: String,
    targetCfi: String,
): Double? {
    if (targetCfi.isBlank()) return null
    return try {
        val notes = db.noteDao().observeForBook(bookKey).first()
        val fromNote = notes.firstOrNull { it.cfi == targetCfi }?.percentage?.toDoubleOrNull()
        if (fromNote != null && fromNote.isFinite() && fromNote in 0.0..1.0) {
            fromNote
        } else {
            val marks = db.bookmarkDao().observeForBook(bookKey).first()
            marks.firstOrNull { it.cfi == targetCfi }?.percentage?.toDoubleOrNull()
                ?.takeIf { it.isFinite() && it in 0.0..1.0 }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}

/**
 * 绘制一行：纯文字走 Canvas drawText；图片行 (imageSrc != null, text 空白)
 * 从 [pageImages] 取 Bitmap，缩放到页宽以内居中绘制。
 */
/**
 * The highlight colours of the notes on [page].
 *
 * A note belongs to the page its CFI points into, so a page turn draws the
 * old page with the **old page's** notes — a highlight must not jump to the
 * page being turned into.
 *
 * @param bookNotes the book's notes, as the reader screen holds them.
 * @param session the open session, or null before it is ready.
 * @param page the page whose notes are wanted.
 * @param isDarkPage whether the page is dark, so the colours are painted for
 *   the right background.
 */
@Composable
private fun pageHighlightsFor(
    bookNotes: List<NoteEntity>,
    session: ReaderSession?,
    page: Int,
    isDarkPage: Boolean,
): Map<Int, Long> = remember(bookNotes, session, page) {
    val s = session ?: return@remember emptyMap()
    val layout = s.layoutResult() ?: return@remember emptyMap()
    bookNotes.mapNotNull { note ->
        val cfi = note.cfi ?: return@mapNotNull null
        val point = NativeHighlightMatcher.startPointOrNull(cfi) ?: return@mapNotNull null
        val pos = CfiAddressing.fromCfi(point, layout) ?: return@mapNotNull null
        val line = layout.lineAt(pos) ?: return@mapNotNull null
        if (line.page == page) {
            line.blockIndex to HighlightPalette.paintArgb(note.color, isDarkPage)
        } else {
            null
        }
    }.toMap()
}

@Composable
private fun lineSpanTintsForPage(
    bookNotes: List<NoteEntity>,
    session: ReaderSession?,
    page: Int,
    isDarkPage: Boolean,
): Map<String, List<com.koodoreader.reader.reader.NativeNoteHighlights.LineSpanTint>> =
    remember(bookNotes, session, page, isDarkPage) {
        val s = session ?: return@remember emptyMap()
        val layout = s.layoutResult() ?: return@remember emptyMap()
        com.koodoreader.reader.reader.NativeNoteHighlights.lineSpanTintsFor(bookNotes, layout, page, isDarkPage)
    }

private val localAnnotationKeySeq = java.util.concurrent.atomic.AtomicLong(0L)

/** Strictly increasing numeric string key per process so same-ms inserts never REPLACE each other. */
private fun nextLocalAnnotationKey(): String {
    val base = System.currentTimeMillis() * 1000L
    return localAnnotationKeySeq.getAndUpdate { prev -> maxOf(prev + 1L, base) }.toString()
}

private fun DrawScope.drawLayoutLine(
    line: LayoutLine,
    paint: android.graphics.Paint,
    pageImages: Map<String, android.graphics.Bitmap?> = emptyMap(),
    highlightColors: Map<Int, Long> = emptyMap(),
    bionic: Boolean = false,
    sidemarkColors: Map<Int, Long> = emptyMap(),
    rtl: Boolean = false,
    fallback: com.koodoreader.reader.shell.FontFallbackResolver? = null,
    lineSpans: Map<String, List<com.koodoreader.reader.reader.NativeNoteHighlights.LineSpanTint>> = emptyMap(),
) {
    // 高亮背景色：优先按精确选区字符区间绘制（多条笔记/多色/重叠各自独立保留），
    // 未传区间表时回退旧的块级整行底色以兼容其它调用。
    if (line.imageSrc == null) {
        val spans = lineSpans[com.koodoreader.reader.reader.NativeNoteHighlights.spanLineKey(line)]
        val canvas = drawContext.canvas.nativeCanvas
        if (spans != null) {
            val measureSpan: (com.koodoreader.engine.layout.LayoutLine, String) -> Float = { l, txt ->
                val savedSize = paint.textSize
                paint.textSize = l.fontSizePx * this@drawLayoutLine.density
                val w = paint.measureText(txt)
                paint.textSize = savedSize
                w
            }
            val bg = android.graphics.Paint()
            bg.style = android.graphics.Paint.Style.FILL
            for (sp in spans) {
                if (sp.toLocal <= sp.fromLocal) continue
                val x1 = com.koodoreader.engine.layout.SelectionGeometry.charXAt(line, sp.fromLocal, measureSpan)
                val x2 = com.koodoreader.engine.layout.SelectionGeometry.charXAt(line, sp.toLocal, measureSpan)
                bg.color = sp.colorArgb.toInt()
                canvas.drawRect(
                    minOf(x1, x2) - 1f,
                    line.y,
                    maxOf(x1, x2) + 1f,
                    line.y + line.height,
                    bg,
                )
            }
        } else {
            val color = highlightColors[line.blockIndex]
            if (color != null) {
                val bg = android.graphics.Paint()
                bg.color = color.toInt()
                bg.style = android.graphics.Paint.Style.FILL
                canvas.drawRect(
                    line.x - 2f,
                    line.y,
                    line.rightPx + 2f,
                    line.y + line.height,
                    bg,
                )
            }
        }
        run {
            sidemarkColors[line.blockIndex]?.let { mark ->
                // The column edge, not the ink edge: an indented first line
                // must not drag the tick right with it.
                SidemarkGeometry.tickLeftPxOrNull(
                    lineLeftPx = line.x,
                    lineRightPx = line.rightPx,
                    indentPx = line.indentPx,
                    rtl = rtl,
                    pageWidthPx = size.width,
                )?.let { left ->
                    val tick = android.graphics.Paint()
                    tick.color = mark.toInt()
                    tick.style = android.graphics.Paint.Style.FILL
                    canvas.drawRect(
                        left,
                        line.y,
                        left + SidemarkGeometry.WIDTH_PX,
                        line.y + line.height,
                        tick,
                    )
                }
            }
        }
    }
    if (line.imageSrc != null && line.text.isEmpty()) {
        val bmp = pageImages["${line.position.spineIndex}:${line.imageSrc}"]
        if (bmp != null) {
            val canvas = drawContext.canvas.nativeCanvas
            val maxW = size.width.toInt()
            val scale = kotlin.math.min(1f, maxW.toFloat() / bmp.width)
            val drawW = (bmp.width * scale).toInt()
            val drawH = (bmp.height * scale).toInt()
            val left = ((size.width - drawW) / 2f).toInt()
            val top = line.y.toInt()
            val src = android.graphics.Rect(0, 0, bmp.width, bmp.height)
            val dst = android.graphics.Rect(left, top, left + drawW, top + drawH)
            canvas.drawBitmap(bmp, src, dst, null)
        }
        return
    }
    paint.textSize = line.fontSizePx * this.density
    val canvas = drawContext.canvas.nativeCanvas
    if (bionic && line.text.isNotEmpty()) {
        var x = line.x
        for (run in BionicReading.split(line.text, BionicConfig.DESKTOP_PARITY)) {
            paint.isFakeBoldText = run.emphasized
            canvas.drawText(run.text, x, line.baselineY, paint)
            x += paint.measureText(run.text)
        }
        paint.isFakeBoldText = false
    } else {
        // Drawn through the shared renderer so the glyphs land exactly where
        // the engine measured them: the same letter spacing, and the same
        // justification slack. `Canvas.drawText` alone would apply neither,
        // so a justified Chinese column would never reach the right edge.
        TextLineRenderer.drawLine(
            canvas = canvas,
            text = line.text,
            x = line.x,
            baselineY = line.baselineY,
            paint = paint,
            letterSpacingPx = line.letterSpacingPx,
            stretchPx = line.justifyStretchPx,
            wordGaps = line.wordGaps,
            ideographGaps = line.ideographGaps,
            fallback = fallback,
        )
    }
}

/** Decode an image line's bitmap from the session (EPUB zip / file). Returns null if missing. */
private fun loadBitmap(session: ReaderSession, line: LayoutLine): android.graphics.Bitmap? {
    val src = line.imageSrc?.takeIf { it.isNotBlank() } ?: return null
    val baseHref = session.chapterHref(line.position.spineIndex)
    val bytes = session.readImage(baseHref, src) ?: return null
    return android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}

/** 绘制一行：字体按行字号，位置用引擎产出的 x/baseline（同一测量口径）。 */
// private (removed — merged into the drawLine above)

@Composable
private fun ParagraphModeLayer(
    session: ReaderSession,
    currentPage: Int,
    onPrevPage: () -> Unit,
    onNextPage: () -> Unit,
    onToggleChrome: () -> Unit,
) {
    val chapter = remember(session, currentPage) {
        (0 until session.chapterCount)
            .lastOrNull { c -> session.pageOfChapter(c) <= currentPage } ?: 0
    }
    val paragraphs = remember(session, chapter) {
        ParagraphMode.split(session.chapterText(chapter))
    }
    var startAtEnd by remember { mutableStateOf(false) }
    var index by remember { mutableIntStateOf(0) }
    LaunchedEffect(chapter, paragraphs.size) {
        index = if (startAtEnd) (paragraphs.size - 1).coerceAtLeast(0) else 0
        startAtEnd = false
    }
    val text = paragraphs.getOrElse(index) { "" }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .pointerInput(index, paragraphs.size) {
                detectTapGestures { offset ->
                    when (ReaderPageGestures.onTap(offset.x, size.width.toFloat())) {
                        ReaderPageGesture.PREV_PAGE -> {
                            if (index > 0) {
                                index--
                            } else if (currentPage > 0) {
                                startAtEnd = true
                                onPrevPage()
                            }
                        }
                        ReaderPageGesture.NEXT_PAGE -> {
                            if (index < paragraphs.lastIndex) {
                                index++
                            } else {
                                startAtEnd = false
                                onNextPage()
                            }
                        }
                        ReaderPageGesture.TOGGLE_CHROME -> onToggleChrome()
                        ReaderPageGesture.SELECT -> Unit
                    }
                }
            }
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text.ifBlank { t("Empty") },
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.verticalScroll(rememberScrollState()),
        )
    }
}

@Composable
private fun SpeedReadingLayer(
    text: String,
    wpm: Int,
    onTap: () -> Unit,
) {
    val engine = remember(wpm) { SpeedReading(wpm) }
    val chunks = remember(text, engine) { engine.chunks(text) }
    var index by remember(chunks) { mutableIntStateOf(0) }
    LaunchedEffect(chunks) {
        index = 0
        while (index < chunks.size) {
            delay(chunks[index].durationMs.toLong().coerceAtLeast(1L))
            if (index >= chunks.lastIndex) break
            index++
        }
    }
    val chunk = chunks.getOrNull(index)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .pointerInput(Unit) {
                detectTapGestures { onTap() }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (chunk == null) {
            Text(t("Empty"), style = MaterialTheme.typography.headlineSmall)
        } else {
            val (before, pivot, after) = com.koodoreader.engine.feature.SpeedReading.splitAtPivot(chunk.text, chunk.orpIndex)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(before, style = MaterialTheme.typography.headlineMedium)
                Text(
                    pivot,
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(after, style = MaterialTheme.typography.headlineMedium)
            }
        }
    }
}


private data class FoliateHandleMove(
    val xCss: Float,
    val yCss: Float,
    val startEdge: Boolean,
    val isLast: Boolean,
)

private data class HandleLineBounds(
    val startTop: Float,
    val startBottom: Float,
    val endTop: Float,
    val endBottom: Float,
)

private const val KEY_MARGINS_EXPLICIT = "readerMarginsExplicit"

/** 离开多久才弹“欢迎回来”回顾卡（6 小时）。 */
private const val RECAP_MIN_AWAY_MS: Long = 6L * 60 * 60 * 1000
