package com.koodoreader.reader.reader

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.koodoreader.core.designsystem.SpaceTokens
import com.koodoreader.core.designsystem.ThemeKind
import com.koodoreader.core.ui.theme.KoodoTheme
import com.koodoreader.reader.shell.ReaderChromeUiState
import com.koodoreader.reader.shell.ReaderFeatureCodec
import com.koodoreader.reader.shell.ReaderFeatureState
import com.koodoreader.reader.shell.ShellAppearancePrefs
import com.koodoreader.reader.shell.darkThemeOf
import com.koodoreader.reader.shell.t

@OptIn(
    ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
)
@Composable
fun ReaderControlCenterSheet(
    format: ReaderFormatKind,
    useFoliate: Boolean,
    initialTab: ReaderControlCenterTab? = null,
    readerThemeKind: ThemeKind,
    onTheme: (ThemeKind) -> Unit,
    fontScale: Float,
    onFontScale: (Float) -> Unit,
    state: ReaderFeatureState,
    onFeatureChange: (ReaderFeatureState) -> Unit,
    chromeState: ReaderChromeUiState,
    onChromeState: (ReaderChromeUiState) -> Unit,
    headerConfig: HeaderChromeConfig,
    onHeaderConfig: (HeaderChromeConfig) -> Unit,
    pageInfoSettings: com.koodoreader.reader.shell.ReaderPageInfoSettings =
        com.koodoreader.reader.shell.ReaderPageInfoSettings(),
    onPageInfoSettings: (com.koodoreader.reader.shell.ReaderPageInfoSettings) -> Unit = {},
    marginTop: Float = 0f,
    marginRight: Float = 0f,
    marginBottom: Float = 0f,
    marginLeft: Float = 0f,
    onMargins: (top: Float, right: Float, bottom: Float, left: Float) -> Unit = { _, _, _, _ -> },
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val appearance = remember { ShellAppearancePrefs(context) }
    val appMode by appearance.appThemeModeFlow.collectAsStateWithLifecycle()
    val accentPalette by appearance.accentPaletteFlow.collectAsStateWithLifecycle()
    androidx.compose.runtime.DisposableEffect(appearance) { onDispose { appearance.close() } }
    val appDark = appMode.darkThemeOf(isSystemInDarkTheme())
    val tabs = remember(format) { ReaderControlCenterTabs.forFormat(format) }
    var selectedTab by remember(format, initialTab) {
        mutableStateOf(ReaderControlCenterTabs.defaultTab(format, initialTab))
    }
    val maxSheetHeight = LocalConfiguration.current.screenHeightDp.dp * 0.78f
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val paperScheme = com.koodoreader.reader.shell.rememberReaderColorScheme(
        readerThemeKind,
        state.customBackgroundArgb,
    )
    androidx.compose.material3.MaterialTheme(colorScheme = paperScheme) {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            scrimColor = Color.Black.copy(alpha = 0.55f),
            containerColor = paperScheme.background,
            contentColor = paperScheme.onBackground,
            tonalElevation = 0.dp,
            dragHandle = { BottomSheetDefaults.DragHandle() },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxSheetHeight)
                    .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility)
                    .padding(horizontal = SpaceTokens.READER_HORIZONTAL_DEFAULT.dp)
                    .padding(bottom = SpaceTokens.md.dp),
            ) {
                Text(
                    t("Reading options"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                    color = paperScheme.onBackground,
                )
                Spacer(Modifier.height(SpaceTokens.sm.dp))
                PaperSegmented(
                    options = tabs.map { t(it.titleKey()) },
                    selectedIndex = tabs.indexOf(selectedTab).coerceAtLeast(0),
                    onSelect = { selectedTab = tabs[it] },
                )
                Spacer(Modifier.height(SpaceTokens.sm.dp))
                androidx.compose.material3.HorizontalDivider(color = paperScheme.onBackground.copy(alpha = 0.08f))
                Spacer(Modifier.height(SpaceTokens.sm.dp))
                when (selectedTab) {
                    ReaderControlCenterTab.APPEARANCE -> AppearanceSection(
                        format = format,
                        useFoliate = useFoliate,
                        readerThemeKind = readerThemeKind,
                        onTheme = onTheme,
                        fontScale = fontScale,
                        onFontScale = onFontScale,
                        lineHeight = ReaderFeatureCodec.clampedLineHeight(state),
                        onLineHeight = { onFeatureChange(state.copy(lineHeightRatio = it)) },
                        letterSpacingSp = ReaderFeatureCodec.clampedLetterSpacing(state),
                        onLetterSpacing = {
                            onFeatureChange(state.copy(letterSpacingSp = it))
                        },
                        marginTop = marginTop,
                        marginRight = marginRight,
                        marginBottom = marginBottom,
                        marginLeft = marginLeft,
                        onMargins = onMargins,
                        paragraphSpacing = ReaderFeatureCodec.effectiveParagraphSpacingDp(state),
                        onParagraphSpacing = { onFeatureChange(state.copy(paragraphSpacingPx = it)) },
                        customBackgroundArgb = state.customBackgroundArgb,
                        onResetCustomBackground = {
                            onFeatureChange(state.copy(customBackgroundArgb = null))
                        },
                        pdfReflow = state.pdfReflow,
                        brightness = state.brightness,
                        onBrightness = { onFeatureChange(state.copy(brightness = it)) },
                    )
                    ReaderControlCenterTab.LAYOUT -> LayoutSection(
                        format = format,
                        useFoliate = useFoliate,
                        state = state,
                        onChange = onFeatureChange,
                    )
                    ReaderControlCenterTab.PDF -> PdfDisplaySection(
                        state = state,
                        onChange = onFeatureChange,
                    )
                    ReaderControlCenterTab.ADVANCED -> Column {
                        AdvancedSection(
                            state = state,
                            onChange = onFeatureChange,
                            chromeState = chromeState,
                            onChromeState = onChromeState,
                        )
                        Spacer(Modifier.height(SpaceTokens.lg.dp))
                        PageInfoBarSection(
                            settings = pageInfoSettings,
                            onChange = { next ->
                                val (p, h) = HeaderFooterMutualExclusion.pageInfoChanged(next, headerConfig)
                                onPageInfoSettings(p)
                                if (h != headerConfig) onHeaderConfig(h)
                            },
                        )
                        Spacer(Modifier.height(SpaceTokens.lg.dp))
                        // P0-5: the configurable header/footer bar.
                        HeaderChromeSection(
                            config = headerConfig,
                            onChange = { next ->
                                val (h, p) = HeaderFooterMutualExclusion.legacyHeaderChanged(next, pageInfoSettings)
                                onHeaderConfig(h)
                                if (p != pageInfoSettings) onPageInfoSettings(p)
                            },
                        )
                    }
                }
            }
        }
    }
}


/** Pure mutual-exclusion policy for the two page header/footer implementations. */
object HeaderFooterMutualExclusion {
    /**
     * Enabling new always-on page info header/footer turns off the legacy
     * [HeaderChromeConfig.enabled] strip; turning page info off never force-enables legacy.
     */
    fun pageInfoChanged(
        next: com.koodoreader.reader.shell.ReaderPageInfoSettings,
        header: HeaderChromeConfig,
    ): Pair<com.koodoreader.reader.shell.ReaderPageInfoSettings, HeaderChromeConfig> {
        val legacy = if (next.showHeader || next.showFooter) header.copy(enabled = false) else header
        return next to legacy
    }

    /**
     * Enabling the legacy header/footer strip turns off new page info header
     * and footer (keeping `doubleTapLookup` untouched).
     */
    fun legacyHeaderChanged(
        next: HeaderChromeConfig,
        pageInfo: com.koodoreader.reader.shell.ReaderPageInfoSettings,
    ): Pair<HeaderChromeConfig, com.koodoreader.reader.shell.ReaderPageInfoSettings> {
        val info = if (next.enabled) pageInfo.copy(showHeader = false, showFooter = false) else pageInfo
        return next to info
    }
}

@Composable
private fun PageInfoBarSection(
    settings: com.koodoreader.reader.shell.ReaderPageInfoSettings,
    onChange: (com.koodoreader.reader.shell.ReaderPageInfoSettings) -> Unit,
) {
    Column {
        Text(t("Always-on page info"), style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(4.dp))
        ReaderSettingSwitch(
            label = t("Page header (chapter, battery, time)"),
            checked = settings.showHeader,
            onChange = { onChange(settings.copy(showHeader = it)) },
        )
        ReaderSettingSwitch(
            label = t("Page footer (time, page)"),
            checked = settings.showFooter,
            onChange = { onChange(settings.copy(showFooter = it)) },
        )
        ReaderSettingSwitch(
            label = t("Double-tap word to look up"),
            checked = settings.doubleTapLookup,
            onChange = { onChange(settings.copy(doubleTapLookup = it)) },
        )
    }
}

/** Track + white/surface selected pill selector following reader paper colours. */
@Composable
private fun PaperSegmented(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
            .background(scheme.onBackground.copy(alpha = 0.08f))
            .padding(4.dp),
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                    .background(if (selected) scheme.background else androidx.compose.ui.graphics.Color.Transparent)
                    .clickable { onSelect(index) }
                    .padding(vertical = 9.dp, horizontal = 4.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                Text(
                    text = label,
                    fontSize = 14.sp,
                    color = if (selected) scheme.onBackground else scheme.onBackground.copy(alpha = 0.65f),
                    fontWeight = if (selected) androidx.compose.ui.text.font.FontWeight.Medium else androidx.compose.ui.text.font.FontWeight.Normal,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
        }
    }
}
