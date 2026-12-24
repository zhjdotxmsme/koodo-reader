package com.koodoreader.reader.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koodoreader.core.designsystem.SpaceTokens
import com.koodoreader.core.designsystem.ThemeKind
import com.koodoreader.feature.translate.FullTextTranslationMode
import com.koodoreader.core.ui.component.koodoPressScale
import com.koodoreader.core.ui.theme.ThemeSpecBridge
import com.koodoreader.reader.epubhost.FoliateAppearance
import com.koodoreader.reader.shell.FontManager
import com.koodoreader.reader.shell.READER_THEME_OPTIONS
import com.koodoreader.reader.shell.ReaderChromeUiState
import com.koodoreader.reader.shell.ReaderFeatureCodec
import com.koodoreader.reader.shell.ReaderFeatureState
import com.koodoreader.reader.shell.builtInPreset
import com.koodoreader.reader.shell.rememberFontChoices
import com.koodoreader.reader.font.RareFontSettingsEntryButton
import com.koodoreader.reader.shell.t
import kotlin.math.roundToInt

/**
 * `Slider.steps` = stops *between* the ends, so a 0.05 grid from 1.00 to 2.00
 * (21 values) has 19 intermediate stops. Rounded, not truncated: float division
 * of 1.00 by 0.05 is 19.9999997, and truncating would drop a whole stop.
 */
private val LINE_HEIGHT_STEPS =
    ((ReaderFeatureCodec.LINE_HEIGHT_MAX - ReaderFeatureCodec.LINE_HEIGHT_MIN) /
        ReaderFeatureCodec.LINE_HEIGHT_STEP).roundToInt() - 1

/** 14…22px in whole pixels — nine values, so seven stops between the ends. */
private val FONT_SIZE_STEPS = ((ReaderFeatureCodec.FONT_SCALE_MAX - ReaderFeatureCodec.FONT_SCALE_MIN) *
    ReaderFeatureCodec.FONT_SIZE_DEFAULT).roundToInt() - 1

/** ±0.1 in 0.01 steps — nineteen stops between the ends. */
private val LETTER_SPACING_STEPS =
    ((ReaderFeatureCodec.LETTER_SPACING_MAX - ReaderFeatureCodec.LETTER_SPACING_MIN) /
        ReaderFeatureCodec.LETTER_SPACING_STEP).roundToInt() - 1

@Composable
fun AppearanceSection(
    format: ReaderFormatKind,
    useFoliate: Boolean,
    readerThemeKind: ThemeKind,
    onTheme: (ThemeKind) -> Unit,
    fontScale: Float,
    onFontScale: (Float) -> Unit,
    lineHeight: Float,
    onLineHeight: (Float) -> Unit,
    letterSpacingSp: Float,
    onLetterSpacing: (Float) -> Unit,
    marginTop: Float,
    marginRight: Float,
    marginBottom: Float,
    marginLeft: Float,
    onMargins: (top: Float, right: Float, bottom: Float, left: Float) -> Unit,
    paragraphSpacing: Float,
    onParagraphSpacing: (Float) -> Unit,
    /** The reader's custom page colour, when one is set. */
    customBackgroundArgb: Int? = null,
    /** Clears the custom page colour (back to the theme's). */
    onResetCustomBackground: () -> Unit = {},
    pdfReflow: Boolean,
    brightness: Float = -1f,
    onBrightness: (Float) -> Unit = {},
) {
    val haptics = LocalHapticFeedback.current
    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        Text(
            text = if (brightness < 0f) {
                t("Brightness") + " · " + t("Follow system")
            } else {
                t("Brightness") + " · " + (brightness * 100).toInt().toString() + "%"
            },
            style = MaterialTheme.typography.labelLarge,
        )
        DebouncedSlider(
            value = if (brightness < 0f) 1f else brightness.coerceIn(0.05f, 1f),
            onPreview = { it },
            onCommit = onBrightness,
            valueRange = 0.05f..1f,
            steps = 0,
        )
        Spacer(Modifier.height(SpaceTokens.xs.dp))
        if (format != ReaderFormatKind.PDF && FoliateAppearance.showInReaderSheet(useFoliate)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(t("Theme"), style = MaterialTheme.typography.labelLarge)
                TextButton(
                    onClick = { onTheme(if (readerThemeKind == ThemeKind.NIGHT) ThemeKind.PAPER else ThemeKind.NIGHT) },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                ) {
                    Text(t("Night"), style = MaterialTheme.typography.labelMedium)
                }
            }
            Spacer(Modifier.height(SpaceTokens.xs.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                READER_THEME_OPTIONS.forEach { kind ->
                    val preset = kind.builtInPreset()
                    val bg = ThemeSpecBridge.background(preset)
                    val fg = ThemeSpecBridge.foreground(preset)
                    val active = readerThemeKind == kind
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .weight(1f)
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                            .clickable { onTheme(kind) },
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .background(bg)
                                .border(
                                    width = if (active) 1.5.dp else 0.5.dp,
                                    color = if (active) MaterialTheme.colorScheme.primary else fg.copy(alpha = 0.2f),
                                    shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = t(FoliateAppearance.themeLabelKey(kind)),
                                fontSize = 12.sp,
                                fontWeight = if (active) androidx.compose.ui.text.font.FontWeight.Medium else androidx.compose.ui.text.font.FontWeight.Normal,
                                color = fg,
                                maxLines = 1,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(16.dp)
                                .background(if (active) fg else bg),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (active) {
                                Text("✓", fontSize = 11.sp, color = bg, maxLines = 1)
                            }
                        }
                    }
                }
            }
            if (customBackgroundArgb != null) {
                // Without this hint, picking a theme looks broken: the custom
                // page colour keeps overriding it on every track.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        t("A custom page colour is overriding the theme"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onResetCustomBackground) { Text(t("Default")) }
                }
            }
            Spacer(Modifier.height(SpaceTokens.md.dp))
        }
        val showTypography = format != ReaderFormatKind.PDF || pdfReflow
        if (showTypography) {
            Text(
                "${t("Font size")} · ${ReaderFeatureCodec.fontSizePx(ReaderFeatureState(fontScale = fontScale)).toInt()} px",
                style = MaterialTheme.typography.titleMedium,
            )
            DebouncedSlider(
                value = fontScale.coerceIn(
                    ReaderFeatureCodec.FONT_SCALE_MIN, ReaderFeatureCodec.FONT_SCALE_MAX,
                ),
                onPreview = { raw ->
                    // One stop per whole pixel of the 17px default: a fractional
                    // body size makes the CJK cell grid and the glyph advances
                    // disagree, and the reader cannot dial the value back.
                    val snapped = ReaderFeatureCodec.snappedFontScale(raw)
                    if (snapped != fontScale) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    snapped
                },
                onCommit = onFontScale,
                valueRange = ReaderFeatureCodec.FONT_SCALE_MIN..ReaderFeatureCodec.FONT_SCALE_MAX,
                steps = FONT_SIZE_STEPS,
            )
            if (format != ReaderFormatKind.PDF) {
                Text(
                    "${t("Line height")} · ${"%.2f".format(lineHeight)}",
                    style = MaterialTheme.typography.titleMedium,
                )
                DebouncedSlider(
                    value = lineHeight.coerceIn(
                        ReaderFeatureCodec.LINE_HEIGHT_MIN, ReaderFeatureCodec.LINE_HEIGHT_MAX,
                    ),
                    onPreview = { raw ->
                        val snapped = ReaderFeatureCodec.snappedLineHeight(raw)
                        if (snapped != lineHeight) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        snapped
                    },
                    onCommit = onLineHeight,
                    valueRange = ReaderFeatureCodec.LINE_HEIGHT_MIN..ReaderFeatureCodec.LINE_HEIGHT_MAX,
                    steps = LINE_HEIGHT_STEPS,
                )
                Text(
                    "${t("Letter spacing")} · ${"%.2f".format(letterSpacingSp)}",
                    style = MaterialTheme.typography.titleMedium,
                )
                DebouncedSlider(
                    value = letterSpacingSp.coerceIn(
                        ReaderFeatureCodec.LETTER_SPACING_MIN,
                        ReaderFeatureCodec.LETTER_SPACING_MAX,
                    ),
                    onPreview = { raw ->
                        val snapped = ReaderFeatureCodec.snappedLetterSpacing(raw)
                        if (snapped != letterSpacingSp) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        snapped
                    },
                    onCommit = onLetterSpacing,
                    valueRange = ReaderFeatureCodec.LETTER_SPACING_MIN..ReaderFeatureCodec.LETTER_SPACING_MAX,
                    steps = LETTER_SPACING_STEPS,
                )
                // Four independent margins (a single one cannot express an
                // edge-to-edge page). Values in dp, committed once per drag.
                Text(t("Margin"), style = MaterialTheme.typography.titleMedium)
                MarginSlider(t("Margin top"), marginTop) { onMargins(it, marginRight, marginBottom, marginLeft) }
                MarginSlider(t("Margin right"), marginRight) { onMargins(marginTop, it, marginBottom, marginLeft) }
                MarginSlider(t("Margin bottom"), marginBottom) { onMargins(marginTop, marginRight, it, marginLeft) }
                MarginSlider(t("Margin left"), marginLeft) { onMargins(marginTop, marginRight, marginBottom, it) }
                // Paragraph gap sits next to the line height: both are vertical
                // rhythm, and it used to be buried in the Advanced tab.
                Text(t("Paragraph spacing"), style = MaterialTheme.typography.labelLarge)
                DebouncedSlider(
                    value = paragraphSpacing.coerceIn(
                        ReaderFeatureCodec.PARAGRAPH_SPACING_MIN,
                        ReaderFeatureCodec.PARAGRAPH_SPACING_MAX,
                    ),
                    onPreview = { it },
                    onCommit = onParagraphSpacing,
                    valueRange = ReaderFeatureCodec.PARAGRAPH_SPACING_MIN..
                        ReaderFeatureCodec.PARAGRAPH_SPACING_MAX,
                    // 4dp increments: a continuous slider cannot be dragged back
                    // to the value the reader just liked, and the gap only
                    // matters in steps.
                    steps = 11,
                )
            }
        } else if (format == ReaderFormatKind.PDF) {
            Text(
                text = t("Switch to PDF reflow view to adjust text size"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun LayoutSection(
    format: ReaderFormatKind,
    useFoliate: Boolean,
    state: ReaderFeatureState,
    onChange: (ReaderFeatureState) -> Unit,
) {
    val headingHaptics = LocalHapticFeedback.current
    Column {
        Text(
            t("Heading size") + " · ${"%.2f".format(ReaderFeatureCodec.clampedHeadingScale(state))}×",
            style = MaterialTheme.typography.titleMedium,
        )
        DebouncedSlider(
            value = ReaderFeatureCodec.clampedHeadingScale(state),
            onPreview = { raw ->
                val snapped = ReaderFeatureCodec.snappedHeadingScale(raw)
                if (snapped != state.headingScale) {
                    headingHaptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
                snapped
            },
            onCommit = { onChange(state.copy(headingScale = it)) },
            valueRange = ReaderFeatureCodec.HEADING_SCALE_MIN..ReaderFeatureCodec.HEADING_SCALE_MAX,
            steps = 13,
        )
        Spacer(Modifier.height(SpaceTokens.sm.dp))
        if (format != ReaderFormatKind.PDF && useFoliate) {
            Text(t("Layout"), style = MaterialTheme.typography.labelLarge)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                TextButton(onClick = { onChange(state.copy(scrolled = true)) }) {
                    Text(t("Scrolled") + if (state.scrolled) " ✓" else "")
                }
                TextButton(onClick = { onChange(state.copy(scrolled = false)) }) {
                    Text(t("Paginated") + if (!state.scrolled) " ✓" else "")
                }
            }
            Spacer(Modifier.height(SpaceTokens.sm.dp))
        }
        ReaderSettingSwitch(
            label = t("Double-page view"),
            checked = state.doublePage,
            onChange = { onChange(state.copy(doublePage = it)) },
        )
        if (format != ReaderFormatKind.PDF && useFoliate) {
            ReaderSettingSwitch(
                label = t("Two-column layout"),
                checked = ReaderFeatureCodec.clampedColumns(state) >= 2,
                onChange = { on ->
                    onChange(state.copy(columnsPerPage = if (on) 2 else 1))
                },
            )
        }
        if (format == ReaderFormatKind.REFLOW && !useFoliate) {
            ReaderSettingSwitch(
                label = t("Fast reading mode (make the first half of the word bold)"),
                checked = state.bionic,
                onChange = { onChange(state.copy(bionic = it)) },
            )
            ReaderSettingSwitch(
                label = t("Enable reading ruler"),
                checked = state.ruler,
                onChange = { onChange(state.copy(ruler = it)) },
            )
            ReaderSettingSwitch(
                label = t("Enable paragraph mode"),
                checked = state.paragraphMode,
                onChange = { onChange(state.copy(paragraphMode = it)) },
            )
        }
        // P1-2: full-text translation for text-based books (EPUB / TXT / MD).
        if (format == ReaderFormatKind.REFLOW || format == ReaderFormatKind.TEXT) {
            val ftMode = ReaderFeatureCodec.fullTextModeOf(state.fullTextTranslationMode)
            ReaderSettingSwitch(
                label = t("Full text translation"),
                checked = ftMode.isNotEmpty(),
                onChange = { on ->
                    onChange(
                        state.copy(
                            fullTextTranslationMode =
                                if (on) FullTextTranslationMode.INLINE_NAME else "",
                        ),
                    )
                },
            )
            if (ftMode.isNotEmpty()) {
                Spacer(Modifier.height(SpaceTokens.xs.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    FilterChip(
                        selected = ftMode == FullTextTranslationMode.INLINE_NAME,
                        onClick = { onChange(state.copy(fullTextTranslationMode = FullTextTranslationMode.INLINE_NAME)) },
                        modifier = Modifier.koodoPressScale(),
                        label = { Text(t("Bilingual translation")) },
                    )
                    Spacer(Modifier.width(SpaceTokens.xs.dp))
                    FilterChip(
                        selected = ftMode == FullTextTranslationMode.SPLIT_NAME,
                        onClick = { onChange(state.copy(fullTextTranslationMode = FullTextTranslationMode.SPLIT_NAME)) },
                        modifier = Modifier.koodoPressScale(),
                        label = { Text(t("Two columns")) },
                    )
                    Spacer(Modifier.width(SpaceTokens.xs.dp))
                    FilterChip(
                        selected = ftMode == FullTextTranslationMode.REPLACE_NAME,
                        onClick = { onChange(state.copy(fullTextTranslationMode = FullTextTranslationMode.REPLACE_NAME)) },
                        modifier = Modifier.koodoPressScale(),
                        label = { Text(t("Only translation")) },
                    )
                }
            }
        }
    }
}

@Composable
fun PdfDisplaySection(
    state: ReaderFeatureState,
    onChange: (ReaderFeatureState) -> Unit,
) {
    Column {
        ReaderSettingSwitch(
            label = t("PDF reflow view"),
            checked = state.pdfReflow,
            onChange = { onChange(state.copy(pdfReflow = it)) },
        )
        Text(
            "${t("PDF margin crop")} · ${ReaderFeatureCodec.clampedPdfCrop(state).toInt()} px",
            style = MaterialTheme.typography.bodyMedium,
        )
        Slider(
            value = state.pdfCropMarginPx,
            onValueChange = { onChange(state.copy(pdfCropMarginPx = it)) },
            valueRange = ReaderFeatureCodec.PDF_CROP_MIN..ReaderFeatureCodec.PDF_CROP_MAX,
            steps = 15,
        )
    }
}

@Composable
fun AdvancedSection(
    state: ReaderFeatureState,
    onChange: (ReaderFeatureState) -> Unit,
    chromeState: ReaderChromeUiState,
    onChromeState: (ReaderChromeUiState) -> Unit,
) {
    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        ReaderSettingSwitch(
            label = t("Full-screen reading"),
            checked = chromeState.fullScreen,
            onChange = { onChromeState(chromeState.copy(fullScreen = it)) },
        )
        ReaderSettingSwitch(
            label = t("First-line indent"),
            checked = chromeState.firstLineIndent,
            onChange = { onChromeState(chromeState.copy(firstLineIndent = it)) },
        )
        val context = LocalContext.current
        val fonts = rememberFontChoices(context)
        var fontMenuOpen by remember { mutableStateOf(false) }
        Text(
            t("Font size") + "  ${ReaderFeatureCodec.fontSizePx(state).toInt()} px",
            style = MaterialTheme.typography.labelLarge,
        )
        Slider(
            value = state.fontScale.coerceIn(
                ReaderFeatureCodec.FONT_SCALE_MIN,
                ReaderFeatureCodec.FONT_SCALE_MAX,
            ),
            onValueChange = { onChange(state.copy(fontScale = ReaderFeatureCodec.snappedFontScale(it))) },
            valueRange = ReaderFeatureCodec.FONT_SCALE_MIN..ReaderFeatureCodec.FONT_SCALE_MAX,
            steps = FONT_SIZE_STEPS,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(t("Font"), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            Box {
                TextButton(
                    onClick = { fontMenuOpen = true },
                    modifier = Modifier.koodoPressScale(),
                ) {
                    Text(fonts.firstOrNull { it.key == state.fontKey }?.label ?: t("Default"))
                }
                DropdownMenu(expanded = fontMenuOpen, onDismissRequest = { fontMenuOpen = false }) {
                    // One grouped list shared with Settings: default, system,
                    // bundled and imported fonts.
                    var lastGroup: String? = null
                    fonts.forEach { font ->
                        if (font.group != lastGroup) {
                            lastGroup = font.group
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        font.group,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                },
                                onClick = {},
                                enabled = false,
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(font.label) },
                            onClick = {
                                onChange(state.copy(fontKey = font.key))
                                fontMenuOpen = false
                            },
                            modifier = Modifier.koodoPressScale(),
                        )
                    }
                }
            }
        }
        RareFontSettingsEntryButton()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(t("Brightness"), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            TextButton(
                onClick = { onChange(state.copy(brightness = -1f)) },
                modifier = Modifier.koodoPressScale(),
            ) {
                Text(t("Follow system"))
            }
        }
        Slider(
            value = state.brightness.coerceIn(0f, 1f),
            onValueChange = { onChange(state.copy(brightness = it)) },
            enabled = state.brightness >= 0f,
        )
        ReaderSettingSwitch(
            label = t("Keep screen on"),
            checked = state.keepScreenOn,
            onChange = { onChange(state.copy(keepScreenOn = it)) },
        )
        Text(t("Orientation"), style = MaterialTheme.typography.labelLarge)
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(vertical = 8.dp),
        ) {
            listOf(
                ReaderFeatureCodec.ORIENTATION_SYSTEM to t("Auto"),
                ReaderFeatureCodec.ORIENTATION_PORTRAIT to t("Portrait"),
                ReaderFeatureCodec.ORIENTATION_LANDSCAPE to t("Landscape"),
            ).forEach { (value, label) ->
                FilterChip(
                    selected = state.orientation == value,
                    onClick = { onChange(state.copy(orientation = value)) },
                    modifier = Modifier.koodoPressScale(),
                    label = { Text(label) },
                )
            }
        }
        Text(t("Custom background"), style = MaterialTheme.typography.labelLarge)
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(vertical = 12.dp),
        ) {
            listOf(
                0xFFFFFFFF.toInt() to t("White background"),
                0xFFF5F0E1.toInt() to t("Paper background"),
                0xFF1B1B1F.toInt() to t("Dark gray background"),
                0xFF121212.toInt() to t("Black background"),
            ).forEach { (argb, description) ->
                IconButton(
                    onClick = { onChange(state.copy(customBackgroundArgb = argb)) },
                    modifier = Modifier.koodoPressScale(),
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .background(Color(argb), CircleShape)
                            .semantics { contentDescription = description },
                    )
                }
            }
            TextButton(
                onClick = { onChange(state.copy(customBackgroundArgb = null)) },
                modifier = Modifier.koodoPressScale(),
            ) {
                Text(t("Default"))
            }
        }
    }
}

@Composable
internal fun ReaderSettingSwitch(
    label: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
/**
 * One editable side of the P0-5 header/footer.
 *
 * A dedicated holder (rather than a `Triple`) because [update] is a lambda
 * whose parameter type must be explicit for the Kotlin type inference to
 * accept both the left and the right instance in one `listOf`.
 */
private data class HeaderChromeSide(
    val label: String,
    val vars: List<HeaderVar>,
    val update: (List<HeaderVar>) -> HeaderChromeConfig,
)

/**
 * P0-5 configurable header/footer bar.
 *
 * The bar itself renders where the reading content lives
 * ([ReaderChromeBar]); this section only edits the configuration. When the
 * user first enables it we seed a sensible default (title on the left,
 * page + battery on the right) so the switch does not appear dead.
 */
@Composable
fun HeaderChromeSection(
    config: HeaderChromeConfig,
    onChange: (HeaderChromeConfig) -> Unit,
) {
    Column {
        ReaderSettingSwitch(
            label = t("Header & footer"),
            checked = config.enabled,
            onChange = { enabled ->
                val next = config.copy(enabled = enabled)
                onChange(
                    if (enabled && next.left.isEmpty() && next.right.isEmpty()) {
                        next.copy(
                            left = listOf(HeaderVar.BOOK_TITLE),
                            right = listOf(HeaderVar.PAGE, HeaderVar.BATTERY),
                        )
                    } else {
                        next
                    }
                )
            },
        )
        if (!config.enabled) return@Column
        Spacer(Modifier.height(8.dp))
        Text(t("Position"), style = MaterialTheme.typography.labelLarge)
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(vertical = 4.dp),
        ) {
            listOf(
                ChromePosition.TOP to t("Top (header)"),
                ChromePosition.BOTTOM to t("Bottom (footer)"),
            ).forEach { (position, label) ->
                FilterChip(
                    selected = config.position == position,
                    onClick = { onChange(config.copy(position = position)) },
                    modifier = Modifier.koodoPressScale(),
                    label = { Text(label) },
                )
            }
        }
        // A local data holder instead of Triple: the third slot is a lambda,
        // and Triple's type inference cannot unify the two lambdas that
        // capture `config` with different `copy` calls.
        val sides = listOf(
            HeaderChromeSide(
                label = t("Left side"),
                vars = config.left,
                update = { vars -> config.copy(left = vars) },
            ),
            HeaderChromeSide(
                label = t("Right side"),
                vars = config.right,
                update = { vars -> config.copy(right = vars) },
            ),
        )
        for (side in sides) {
            Text(side.label, style = MaterialTheme.typography.labelLarge)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .padding(vertical = 4.dp)
                    .horizontalScroll(rememberScrollState()),
            ) {
                HeaderVar.entries.forEach { variable ->
                    // Multi-select: a variable may appear on both sides; the
                    // render order is the order it is (re)added.
                    val selected = variable in side.vars
                    FilterChip(
                        selected = selected,
                        onClick = {
                            val next = if (selected) {
                                side.vars - variable
                            } else {
                                side.vars + variable
                            }
                            onChange(side.update(next))
                        },
                        modifier = Modifier.koodoPressScale(),
                        label = { Text(t(variable.labelKey())) },
                    )
                }
            }
        }
        Text(t("Header font size"), style = MaterialTheme.typography.labelLarge)
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(vertical = 4.dp),
        ) {
            listOf(10, 12, 13, 15, 18).forEach { sp ->
                FilterChip(
                    selected = config.fontSizeSp == sp,
                    onClick = { onChange(config.copy(fontSizeSp = sp)) },
                    modifier = Modifier.koodoPressScale(),
                    label = { Text("$sp sp") },
                )
            }
        }
        Text(t("Alignment"), style = MaterialTheme.typography.labelLarge)
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(vertical = 4.dp),
        ) {
            listOf(
                HeaderVerticalAlign.TOP to t("Top"),
                HeaderVerticalAlign.CENTER to t("Middle"),
                HeaderVerticalAlign.BOTTOM to t("Bottom"),
            ).forEach { (align, label) ->
                FilterChip(
                    selected = config.verticalAlign == align,
                    onClick = { onChange(config.copy(verticalAlign = align)) },
                    modifier = Modifier.koodoPressScale(),
                    label = { Text(label) },
                )
            }
        }
    }
}

/**
 * One of the four page margins: 0..48 dp in 2 dp steps. The label prints the
 * snapped stop value so the number always matches the thumb position.
 */
@Composable
private fun MarginSlider(label: String, value: Float, onChange: (Float) -> Unit) {
    val snappedValue = ReaderFeatureCodec.snappedMargin(value)
    Text(
        "$label · ${snappedValue.toInt()} dp",
        style = MaterialTheme.typography.labelLarge,
    )
    DebouncedSlider(
        value = snappedValue,
        onPreview = { raw -> ReaderFeatureCodec.snappedMargin(raw) },
        onCommit = onChange,
        valueRange = ReaderFeatureCodec.MARGIN_MIN..ReaderFeatureCodec.MARGIN_MAX,
        // 24 intervals over 0..48 dp = 2 dp steps (23 interior stops).
        steps = 23,
    )
}

/**
 * A slider whose drag previews instantly but **commits** at most once per
 * [commitDelayMs] (and immediately on release).
 *
 * Why: the typography sliders re-trigger the reader's LaunchedEffect keys on
 * every snapped tick, and each commit used to cost a full synchronous
 * re-layout — a 14→22px drag meant up to 8 relayouts inside one gesture. The
 * preview updates the thumb position in real time; the (now off-main-thread)
 * relayout only runs after the value settles.
 */
@Composable
private fun DebouncedSlider(
    value: Float,
    onPreview: (Float) -> Float,
    onCommit: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    enabled: Boolean = true,
    commitDelayMs: Long = 250,
) {
    // Null = showing the external value; non-null = dragging, uncommitted.
    var pending by remember { mutableStateOf<Float?>(null) }
    val shown = pending ?: value
    // Debounced commit: a new preview during the window restarts the timer,
    // so a continuous drag commits once, at the end.
    LaunchedEffect(pending) {
        val v = pending ?: return@LaunchedEffect
        kotlinx.coroutines.delay(commitDelayMs)
        onCommit(v)
        if (pending == v) pending = null
    }
    Slider(
        value = shown.coerceIn(valueRange.start, valueRange.endInclusive),
        onValueChange = { pending = onPreview(it) },
        onValueChangeFinished = {
            pending?.let { v ->
                onCommit(v)
                pending = null
            }
        },
        valueRange = valueRange,
        steps = steps,
        enabled = enabled,
        modifier = modifier,
    )
}
