package com.koodoreader.reader.shell

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.koodoreader.core.designsystem.ReaderSettings
import com.koodoreader.core.designsystem.SpaceTokens
import com.koodoreader.engine.feature.TextRule
import com.koodoreader.engine.feature.TextRuleJson
import com.koodoreader.engine.gesture.TapZoneLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import kotlin.math.roundToInt
import com.koodoreader.core.ui.theme.KoodoShapes

/**
 * Settings → Reading: font, line height, margin, and the P6 enhancements
 * (bionic, ruler, paragraph mode, RSVP, text rules).
 *
 * One [ReaderFeatureState] persisted by [ReaderFeaturePrefs] — the same store
 * the reader screen reads, so A−/A+ and these sliders cannot drift.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadingSettingsRoute(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { ReaderFeaturePrefs(context) }
    val gestureStore = remember(context) { ReaderGesturePrefs(context) }
    var state by remember { mutableStateOf(store.load()) }
    var gesture by remember { mutableStateOf(gestureStore.load()) }
    var pattern by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    val readerSettingsStore = remember(context) { ReaderSettingsStore(context) }
    val storedSettings by readerSettingsStore.settings
        .collectAsStateWithLifecycle(initialValue = ReaderSettings())
    // The panel shows the MERGED view: the old state owns the values the
    // desktop's wire format carries (size, spacing), the stored settings own
    // the rest (the four margins, the alignment, the column gap, the
    // author-CSS switch). Showing only one of them would hide half the
    // controls.
    val mergedSettings = remember(state, storedSettings) {
        ReaderSettingsAdapter.toSettings(
            features = state,
            // The indent is one of the values the old state cannot express,
            // so it comes from the stored half.
            firstLineIndent = storedSettings.textIndent,
            stored = storedSettings,
        )
    }
    val scope = rememberCoroutineScope()
    val txtRules = remember { TxtChapterRules(context) }
    var txtRegex by remember { mutableStateOf(txtRules.parserRegex) }
    var txtRegexSaved by remember { mutableStateOf(false) }
    val selectionActionPrefs = remember(context) { SelectionMenuActionPrefs(context) }
    var selectionActions by remember(selectionActionPrefs) {
        mutableStateOf(selectionActionPrefs.load())
    }

    fun commitSelectionActions(next: List<SelectionMenuAction>) {
        selectionActions = next
        selectionActionPrefs.save(next)
    }

    fun commit(next: ReaderFeatureState) {
        state = next
        store.save(next)
        ReaderTextPipeline.setRulesJson(next.textRulesJson)
    }

    fun commitGesture(next: ReaderGestureConfig) {
        gesture = next
        gestureStore.save(next)
    }

    val fontPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val item = FontManager.importFont(context, uri) ?: return@rememberLauncherForActivityResult
        commit(state.copy(fontKey = item.id))
    }

    val rules = remember(state.textRulesJson) {
        if (state.textRulesJson.isBlank()) emptyList()
        else TextRuleJson.importRules(state.textRulesJson).rules
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(t("Reading")) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = t("Back"))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Spacer(Modifier.height(8.dp))

            Text(
                t("Default for new sessions"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(SpaceTokens.sm.dp))
            Text(t("Performance profile"), style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                TextButton(onClick = {
                    commit(state.copy(perfTier = ReaderPerformancePolicy.TIER_NORMAL))
                }) {
                    Text(
                        t("Normal") +
                            if (state.perfTier == ReaderPerformancePolicy.TIER_NORMAL) " ✓" else "",
                    )
                }
                TextButton(onClick = {
                    commit(
                        state.copy(
                            perfTier = ReaderPerformancePolicy.TIER_LITE,
                            columnsPerPage = 1,
                        ),
                    )
                }) {
                    Text(
                        t("Lite (low memory)") +
                            if (state.perfTier == ReaderPerformancePolicy.TIER_LITE) " ✓" else "",
                    )
                }
            }

            Text(t("Reader gestures"), style = MaterialTheme.typography.titleMedium)

            Text(t("Tap zone layout"), style = MaterialTheme.typography.bodyMedium)
            val layoutLabels = listOf(
                TapZoneLayout.EDGES to t("Left and right edges"),
                TapZoneLayout.TOP_BOTTOM to t("Top back, bottom forward"),
                TapZoneLayout.BOTTOM_TOP to t("Top forward, bottom back"),
                TapZoneLayout.DESKTOP to t("Desktop grid"),
            )
            layoutLabels.forEach { (layout, label) ->
                TextButton(
                    onClick = { commitGesture(gesture.copy(tapZoneLayout = layout)) },
                    contentPadding = PaddingValues(0.dp),
                ) {
                    Text(label + if (gesture.tapZoneLayout == layout) " ✓" else "")
                }
            }

            val forwardPercent = ReaderGestureCodec.clampedTapEdge(gesture) * 100
            Text(
                text = "${t("Next page band")} · ${"%.0f".format(forwardPercent)}%",
                style = MaterialTheme.typography.bodyMedium,
            )
            Slider(
                value = gesture.tapEdgeFraction,
                onValueChange = {
                    commitGesture(gesture.copy(tapEdgeFraction = it))
                },
                valueRange = ReaderGestureCodec.TAP_EDGE_MIN..ReaderGestureCodec.TAP_EDGE_MAX,
                steps = 5,
            )

            // Independent previous-page band: reading back is a different
            // gesture in the hand (thumb reaches one edge more comfortably),
            // so KOReader lets the two bands differ. 0 keeps them equal.
            val backRatio = ReaderGestureCodec.clampedTapBack(gesture)
                .takeIf { it > 0f }
                ?: ReaderGestureCodec.clampedTapEdge(gesture)
            Text(
                text = "${t("Previous page band")} · ${"%.0f".format(backRatio * 100)}%",
                style = MaterialTheme.typography.bodyMedium,
            )
            Slider(
                value = backRatio,
                onValueChange = {
                    commitGesture(gesture.copy(tapBackFraction = it))
                },
                valueRange = ReaderGestureCodec.TAP_EDGE_MIN..ReaderGestureCodec.TAP_EDGE_MAX,
                steps = 5,
            )
            // 可视化引导（借鉴 Bunori 的 tap zone guide）：把当前布局和两档
            // 比例画成缩略图，调参时不用在脑子里换算。
            TapZonePreview(
                layout = gesture.tapZoneLayout,
                forwardFraction = ReaderGestureCodec.clampedTapEdge(gesture),
                backFraction = backRatio,
            )
            FeatureSwitch(
                title = t("Swipe to turn pages"),
                checked = gesture.swipePageTurn,
                onChecked = { commitGesture(gesture.copy(swipePageTurn = it)) },
            )
            FeatureSwitch(
                title = t("Volume keys turn pages"),
                checked = gesture.volumePageTurn,
                onChecked = { commitGesture(gesture.copy(volumePageTurn = it)) },
            )
            FeatureSwitch(
                title = t("Invert volume turn direction"),
                checked = gesture.volumeInverted,
                onChecked = { commitGesture(gesture.copy(volumeInverted = it)) },
            )
            FeatureSwitch(
                title = t("E-Ink mode"),
                checked = state.eink,
                onChecked = { commit(state.copy(eink = it)) },
            )
            Text(
                text = t("Turns off page animations and renders the page on a software layer, for e-ink screens."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(8.dp))
            Text(
                text = "${t("Font size")} · ${ReaderFeatureCodec.fontSizePx(state).toInt()} px",
                style = MaterialTheme.typography.titleMedium,
            )
            Slider(
                value = state.fontScale,
                onValueChange = {
                    commit(state.copy(fontScale = ReaderFeatureCodec.snappedFontScale(it)))
                },
                valueRange = ReaderFeatureCodec.FONT_SCALE_MIN..ReaderFeatureCodec.FONT_SCALE_MAX,
                steps = 7,
            )

            Text(t("Font"), style = MaterialTheme.typography.titleMedium)
            // The same grouped list as the in-reader picker: default, system,
            // bundled and imported fonts.
            val fontChoices = rememberFontChoices(context)
            var lastFontGroup: String? = null
            fontChoices.forEach { font ->
                if (font.group != lastFontGroup) {
                    lastFontGroup = font.group
                    Text(
                        font.group,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { commit(state.copy(fontKey = font.key)) }) {
                    Text(font.label + if (state.fontKey == font.key) " ✓" else "")
                }
            }
            TextButton(onClick = { fontPicker.launch(arrayOf("font/ttf", "font/otf", "*/*")) }) {
                Text(t("Import local font"))
            }

            FeatureSwitch(
                title = t("Two-column layout"),
                checked = ReaderFeatureCodec.clampedColumns(state) >= 2,
                onChecked = { on -> commit(state.copy(columnsPerPage = if (on) 2 else 1)) },
            )
            FeatureSwitch(
                title = t("Double-page view"),
                checked = state.doublePage,
                onChecked = { commit(state.copy(doublePage = it)) },
            )

            // ---- the typography the reader's settings object holds ----
            // The values the old feature state cannot express: the four
            // independent margins, the alignment, the column gap and the
            // author-CSS switch. They live in their own store, because the
            // old state's shape is the desktop's wire format.
            Text(t("Typography"), style = MaterialTheme.typography.titleMedium)
            ReaderSettingsPanel(
                settings = mergedSettings,
                onChange = { next ->
                    // A change may touch either half: the values the old state
                    // carries are written back to it, the rest to the store.
                    commit(
                        state.copy(
                            fontScale = ReaderFeatureCodec.snappedFontScale(
                                next.fontSize / ReaderFeatureCodec.FONT_SIZE_DEFAULT
                            ),
                            lineHeightRatio = next.lineHeight,
                            letterSpacingSp = next.letterSpacing,
                            paragraphSpacingPx = next.paragraphSpacing,
                            columnsPerPage = if (next.twoColumn) 2 else 1,
                            marginHorizontalPx = next.marginHorizontal,
                        ),
                    )
                    scope.launch { readerSettingsStore.save(next) }
                },
                modifier = Modifier.padding(bottom = SpaceTokens.md.dp),
            )

            Text(t("PDF display"), style = MaterialTheme.typography.titleMedium)
            Text(
                t("Also adjustable while reading"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FeatureSwitch(
                title = t("PDF reflow view"),
                checked = state.pdfReflow,
                onChecked = { commit(state.copy(pdfReflow = it)) },
            )
            Text(
                text = "${t("PDF margin crop")} · ${ReaderFeatureCodec.clampedPdfCrop(state).toInt()} px",
                style = MaterialTheme.typography.bodyMedium,
            )
            Slider(
                value = state.pdfCropMarginPx,
                onValueChange = { commit(state.copy(pdfCropMarginPx = it)) },
                valueRange = ReaderFeatureCodec.PDF_CROP_MIN..ReaderFeatureCodec.PDF_CROP_MAX,
                steps = 15,
            )

            Text(
                text = "${t("Line height")} · ${"%.2f".format(ReaderFeatureCodec.clampedLineHeight(state))}",
                style = MaterialTheme.typography.titleMedium,
            )
            Slider(
                value = ReaderFeatureCodec.clampedLineHeight(state),
                onValueChange = {
                    commit(state.copy(lineHeightRatio = ReaderFeatureCodec.snappedLineHeight(it)))
                },
                valueRange = ReaderFeatureCodec.LINE_HEIGHT_MIN..ReaderFeatureCodec.LINE_HEIGHT_MAX,
                steps = 19,
            )

            Text(
                text = "${t("Letter spacing")} · ${"%.2f".format(ReaderFeatureCodec.clampedLetterSpacing(state))}",
                style = MaterialTheme.typography.titleMedium,
            )
            Slider(
                value = ReaderFeatureCodec.clampedLetterSpacing(state),
                onValueChange = {
                    commit(state.copy(letterSpacingSp = ReaderFeatureCodec.snappedLetterSpacing(it)))
                },
                valueRange = ReaderFeatureCodec.LETTER_SPACING_MIN..ReaderFeatureCodec.LETTER_SPACING_MAX,
                steps = 19,
            )

            Text(
                text = "${t("Margin")} · ${ReaderFeatureCodec.clampedMargin(state).toInt()} px",
                style = MaterialTheme.typography.titleMedium,
            )
            Slider(
                value = state.marginHorizontalPx,
                onValueChange = { commit(state.copy(marginHorizontalPx = it)) },
                valueRange = ReaderFeatureCodec.MARGIN_MIN..ReaderFeatureCodec.MARGIN_MAX,
                steps = 23,
            )

            Spacer(Modifier.height(8.dp))
            FeatureSwitch(
                title = t("Fast reading mode (make the first half of the word bold)"),
                checked = state.bionic,
                onChecked = { commit(state.copy(bionic = it)) },
            )
            FeatureSwitch(
                title = t("Enable reading ruler"),
                checked = state.ruler,
                onChecked = { commit(state.copy(ruler = it)) },
            )
            if (state.ruler) {
                Text(
                    text = "${t("Reading ruler height (lines)")} · ${state.rulerLineHeight.toInt()}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Slider(
                    value = state.rulerLineHeight,
                    onValueChange = { commit(state.copy(rulerLineHeight = it)) },
                    valueRange = 1f..20f,
                    steps = 18,
                )
            }
            FeatureSwitch(
                title = t("Enable paragraph mode"),
                checked = state.paragraphMode,
                onChecked = { commit(state.copy(paragraphMode = it)) },
            )
            FeatureSwitch(
                title = t("Enable speed reading"),
                checked = state.speedReading,
                onChecked = { commit(state.copy(speedReading = it)) },
            )
            if (state.speedReading) {
                Text(
                    text = "${t("Enable speed reading")} · ${ReaderFeatureCodec.clampedWpm(state)} WPM",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Slider(
                    value = state.speedWpm.toFloat(),
                    onValueChange = { commit(state.copy(speedWpm = it.toInt())) },
                    valueRange = ReaderFeatureCodec.SPEED_WPM_MIN.toFloat()..ReaderFeatureCodec.SPEED_WPM_MAX.toFloat(),
                    steps = 15,
                )
            }

            Spacer(Modifier.height(16.dp))
            FeatureSwitch(
                title = t("Custom book style (CSS)"),
                checked = state.customBookCssEnabled,
                onChecked = { commit(state.copy(customBookCssEnabled = it)) },
            )
            if (state.customBookCssEnabled) {
                OutlinedTextField(
                    value = state.customBookCss,
                    onValueChange = { commit(state.copy(customBookCss = it)) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(t("Enter custom CSS here")) },
                    minLines = 4,
                )
            }
            Spacer(Modifier.height(16.dp))
            FeatureSwitch(
                title = t("Dim pages in dark mode"),
                checked = state.dimPagesInDark,
                onChecked = { commit(state.copy(dimPagesInDark = it)) },
            )

            // ── D-EDIT-01: TXT 自定义分章正则 ─────────────────────────────
            // 需重新打开 TXT 书籍生效（章节索引在打开时建立）；留空 = 内置
            // 规则，非法表达式由引擎忽略并回退。
            Text(t("TXT chapter regex"), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                text = t(
                    "Custom chapter-title rule for TXT books. Applies on reopen; " +
                        "blank uses the built-in rules.",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            OutlinedTextField(
                value = txtRegex,
                onValueChange = { txtRegex = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(t("Chapter title regex")) },
            )
            Row {
                TextButton(onClick = {
                    TxtChapterRules(context).parserRegex = txtRegex
                    txtRegexSaved = true
                }) {
                    Text(if (txtRegexSaved) "✓ ${t("Save")}" else t("Save"))
                }
                TextButton(onClick = {
                    TxtChapterRules(context).parserRegex = ""
                    txtRegex = ""
                    txtRegexSaved = true
                }) {
                    Text(t("Reset"))
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(t("Selection menu actions"), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                t("Choose which actions the selection menu offers"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            SelectionMenuAction.entries.chunked(3).forEach { row ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(SpaceTokens.sm.dp),
                ) {
                    row.forEach { action ->
                        FilterChip(
                            selected = action in selectionActions,
                            onClick = {
                                // Never leave the menu with nothing on it: the
                                // last remaining action cannot be turned off.
                                val next = if (action in selectionActions) {
                                    (selectionActions - action).ifEmpty { selectionActions }
                                } else {
                                    selectionActions + action
                                }
                                commitSelectionActions(next)
                            },
                            label = { Text(t(action.titleKey)) },
                        )
                    }
                }
            }

            // P0-7: the shape of the annotation popup (纸片/气泡/便签/经典).
            Spacer(Modifier.height(16.dp))
            Text(t("Annotation popup"), style = MaterialTheme.typography.titleMedium)
            val popupStyle = com.koodoreader.engine.annotate.AnnotationPopupStyle.fromKey(
                state.annotationPopupStyle,
            )
            val popupStyleLabels = listOf(
                com.koodoreader.engine.annotate.AnnotationPopupStyle.PAPER_SLIP to t("Paper slip"),
                com.koodoreader.engine.annotate.AnnotationPopupStyle.BUBBLE to t("Bubble"),
                com.koodoreader.engine.annotate.AnnotationPopupStyle.STICKY to t("Sticky note"),
                com.koodoreader.engine.annotate.AnnotationPopupStyle.CLASSIC to t("Classic"),
            )
            popupStyleLabels.forEach { (candidate, label) ->
                TextButton(
                    onClick = { commit(state.copy(annotationPopupStyle = candidate.key)) },
                    contentPadding = PaddingValues(0.dp),
                ) {
                    Text(label + if (popupStyle == candidate) " ✓" else "")
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(t("Text rules"), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            // D-EDIT-02: regex mode keeps $1 group references and supports
            // inline case folding ((?i)); plain mode escapes $ literally.
            var regexMode by remember { mutableStateOf(false) }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                androidx.compose.material3.Checkbox(
                    checked = regexMode,
                    onCheckedChange = { regexMode = it },
                )
                Text(t("Regex mode (keeps group references, supports inline case folding)"))
            }
            OutlinedTextField(
                value = pattern,
                onValueChange = { pattern = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(t("Match pattern")) },
                singleLine = true,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = replacement,
                onValueChange = { replacement = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(t("Replacement")) },
                singleLine = true,
            )
            TextButton(
                onClick = {
                    val p = pattern.trim()
                    if (p.isEmpty()) return@TextButton
                    val nextRules = rules + TextRule(
                        id = System.currentTimeMillis().toString(),
                        pattern = p,
                        replacement = replacement,
                        isRegex = regexMode,
                    )
                    pattern = ""
                    replacement = ""
                    commit(state.copy(textRulesJson = TextRuleJson.exportRules(nextRules)))
                },
            ) { Text(t("Add replacement rule")) }
            rules.forEach { rule ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        (if (rule.isRegex) "(regex) " else "") +
                            "${rule.pattern} → ${rule.replacement}",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton(
                        onClick = {
                            val nextRules = rules.filterNot { it.id == rule.id }
                            commit(state.copy(textRulesJson = TextRuleJson.exportRules(nextRules)))
                        },
                    ) { Text(t("Delete")) }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun FeatureSwitch(
    title: String,
    checked: Boolean,
    onChecked: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked = checked, onCheckedChange = onChecked)
    }
}

/**
 * 点按区域缩略图（借鉴 Bunori 的 tap zone guide）：按当前布局与两侧比例
 * 画出 上一页 / 菜单 / 下一页 三个区域，比例过大时整体压缩。
 */
@Composable
private fun TapZonePreview(
    layout: TapZoneLayout,
    forwardFraction: Float,
    backFraction: Float,
) {
    val sum = forwardFraction + backFraction
    val scale = if (sum > 0.9f) 0.9f / sum else 1f
    val back = backFraction * scale
    val forward = forwardFraction * scale
    val middle = (1f - back - forward).coerceAtLeast(0.1f)
    val backColor = MaterialTheme.colorScheme.secondaryContainer
    val menuColor = MaterialTheme.colorScheme.surfaceVariant
    val nextColor = MaterialTheme.colorScheme.primaryContainer
    val next = Triple(t("Next page"), forward, nextColor)
    val menu = Triple(t("Menu"), middle, menuColor)
    val prev = Triple(t("Previous page"), back, backColor)
    val zones = when (layout) {
        TapZoneLayout.EDGES, TapZoneLayout.DESKTOP -> listOf(prev, menu, next)
        TapZoneLayout.TOP_BOTTOM -> listOf(prev, menu, next)
        TapZoneLayout.BOTTOM_TOP -> listOf(next, menu, prev)
    }
    val horizontal = layout == TapZoneLayout.EDGES || layout == TapZoneLayout.DESKTOP
    val container = Modifier
        .fillMaxWidth()
        .height(96.dp)
        .clip(KoodoShapes.medium)
    if (horizontal) {
        Row(container) {
            zones.forEach { (label, fraction, color) ->
                ZoneBox(
                    label = label,
                    fraction = fraction,
                    color = color,
                    modifier = Modifier
                        .weight(fraction.coerceAtLeast(0.05f))
                        .fillMaxHeight(),
                )
            }
        }
    } else {
        Column(container) {
            zones.forEach { (label, fraction, color) ->
                ZoneBox(
                    label = label,
                    fraction = fraction,
                    color = color,
                    modifier = Modifier
                        .weight(fraction.coerceAtLeast(0.05f))
                        .fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun ZoneBox(
    label: String,
    fraction: Float,
    color: Color,
    modifier: Modifier,
) {
    Box(modifier.background(color), contentAlignment = Alignment.Center) {
        Text(
            text = "$label ${(fraction * 100).roundToInt()}%",
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.Center,
        )
    }
}
