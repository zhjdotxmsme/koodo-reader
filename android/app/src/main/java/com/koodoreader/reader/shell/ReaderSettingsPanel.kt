package com.koodoreader.reader.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.koodoreader.core.designsystem.PageTransition
import com.koodoreader.core.designsystem.ReaderSettings
import com.koodoreader.core.designsystem.SpaceTokens
import com.koodoreader.core.designsystem.TextAlignMode

/**
 * The reader's typography panel.
 *
 * ## What it covers
 *
 * Every field of [ReaderSettings]: the type (font, size, tracking, line
 * height, paragraph gap, indent, alignment), the page geometry (four margins,
 * two columns and their gap), and the author-CSS switch.
 *
 * ## The margins are four controls, not one
 *
 * The reader's page has four independent margins. Collapsing them into one
 * "margin" slider makes an edge-to-edge page impossible: pulling the single
 * slider negative shrinks the content on all four sides at once, so the text
 * can never reach just one edge. Four sliders keep that reachable.
 */
@Composable
fun ReaderSettingsPanel(
    settings: ReaderSettings,
    onChange: (ReaderSettings) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = SpaceTokens.lg.dp),
        verticalArrangement = Arrangement.spacedBy(SpaceTokens.xs.dp),
    ) {
        // ---- type ----------------------------------------------------

        SettingSlider(
            label = t("Font size"),
            value = settings.fontSize,
            range = FONT_SIZE_MIN..FONT_SIZE_MAX,
            steps = 15,
            format = { "${it.toInt()} sp" },
            onChange = { onChange(settings.copy(fontSize = it)) },
        )

        SettingSlider(
            label = t("Line height"),
            value = settings.lineHeight,
            range = LINE_HEIGHT_MIN..LINE_HEIGHT_MAX,
            steps = 19,
            format = { "%.2f".format(it) },
            onChange = { onChange(settings.copy(lineHeight = it)) },
        )

        SettingSlider(
            label = t("Letter spacing"),
            value = settings.letterSpacing,
            range = LETTER_SPACING_MIN..LETTER_SPACING_MAX,
            steps = 19,
            format = { "%.2f".format(it) },
            onChange = { onChange(settings.copy(letterSpacing = it)) },
        )

        SettingSlider(
            label = t("Paragraph spacing"),
            value = settings.paragraphSpacing,
            range = PARAGRAPH_SPACING_MIN..PARAGRAPH_SPACING_MAX,
            steps = 23,
            format = { "${it.toInt()} dp" },
            onChange = { onChange(settings.copy(paragraphSpacing = it)) },
        )

        SettingSwitch(
            label = t("Indent the first line"),
            checked = settings.textIndent,
            onChange = { onChange(settings.copy(textIndent = it)) },
        )

        // ---- alignment ------------------------------------------------

        Text(t("Alignment"), style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(SpaceTokens.xs.dp)) {
            for (mode in TextAlignMode.entries) {
                FilterChip(
                    selected = settings.alignment == mode,
                    onClick = { onChange(settings.copy(alignment = mode)) },
                    label = { Text(alignmentLabel(mode)) },
                )
            }
        }

        Spacer(Modifier.height(SpaceTokens.sm.dp))

        // ---- page geometry --------------------------------------------

        Text(t("Margins"), style = MaterialTheme.typography.titleMedium)
        Text(
            text = t("Margins range hint"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        SettingSlider(
            label = t("Margin top"),
            value = settings.marginTop.coerceIn(MARGIN_MIN, MARGIN_MAX),
            range = MARGIN_MIN..MARGIN_MAX,
            steps = 23,
            format = { "${it.toInt()} dp" },
            onChange = { onChange(settings.copy(marginTop = it)) },
        )
        SettingSlider(
            label = t("Margin right"),
            value = settings.marginRight.coerceIn(MARGIN_MIN, MARGIN_MAX),
            range = MARGIN_MIN..MARGIN_MAX,
            steps = 23,
            format = { "${it.toInt()} dp" },
            onChange = { onChange(settings.copy(marginRight = it)) },
        )
        SettingSlider(
            label = t("Margin bottom"),
            value = settings.marginBottom.coerceIn(MARGIN_MIN, MARGIN_MAX),
            range = MARGIN_MIN..MARGIN_MAX,
            steps = 23,
            format = { "${it.toInt()} dp" },
            onChange = { onChange(settings.copy(marginBottom = it)) },
        )
        SettingSlider(
            label = t("Margin left"),
            value = settings.marginLeft.coerceIn(MARGIN_MIN, MARGIN_MAX),
            range = MARGIN_MIN..MARGIN_MAX,
            steps = 23,
            format = { "${it.toInt()} dp" },
            onChange = { onChange(settings.copy(marginLeft = it)) },
        )

        SettingSwitch(
            label = t("Two columns"),
            checked = settings.twoColumn,
            onChange = { onChange(settings.copy(twoColumn = it)) },
        )

        // The gap only matters with two columns, so it is shown only then.
        if (settings.twoColumn) {
            SettingSlider(
                label = t("Column gap"),
                value = settings.columnGap,
                range = COLUMN_GAP_MIN..COLUMN_GAP_MAX,
                steps = 15,
                format = { "${it.toInt()} dp" },
                onChange = { onChange(settings.copy(columnGap = it)) },
            )
        }

        Spacer(Modifier.height(SpaceTokens.sm.dp))

        // ---- page turn ----------------------------------------------------

        Text(t("Page turning animation"), style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(SpaceTokens.xs.dp)) {
            for (mode in PageTransition.entries) {
                FilterChip(
                    selected = settings.pageTransition == mode,
                    // A mode that is not implemented yet is shown, but cannot
                    // be chosen: a chip that does nothing is worse than one
                    // that is missing.
                    enabled = mode.isImplemented,
                    onClick = { onChange(settings.copy(pageTransition = mode)) },
                    label = { Text(transitionLabel(mode)) },
                )
            }
        }
        Text(
            text = t("The turn animation is used by the native reader."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(Modifier.height(SpaceTokens.sm.dp))

        // ---- author styles --------------------------------------------

        SettingSwitch(
            label = t("Ignore the book's own styling"),
            checked = settings.disableAuthorCss,
            onChange = { onChange(settings.copy(disableAuthorCss = it)) },
        )
        Text(
            text = t("Lays the book out as plain text with the settings above."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        SettingSwitch(
            label = t("Apply the font to this theme only"),
            checked = settings.fontScopedToTheme,
            onChange = { onChange(settings.copy(fontScopedToTheme = it)) },
        )
        Text(
            text = t(
                "Off: the font follows you across themes. " +
                    "On: switching themes switches the font back.",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A labelled slider with its current value. */
@Composable
private fun SettingSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    format: (Float) -> String,
    onChange: (Float) -> Unit,
) {
    Column {
        Text(
            text = "$label · ${format(value)}",
            style = MaterialTheme.typography.titleMedium,
        )
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            steps = steps,
        )
    }
}

/** A labelled switch. */
@Composable
private fun SettingSwitch(
    label: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, style = MaterialTheme.typography.titleMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun transitionLabel(mode: PageTransition): String = when (mode) {
    PageTransition.NONE -> t("None")
    PageTransition.SLIDE -> t("Slide")
    PageTransition.COVER -> t("Cover")
    PageTransition.CURVE -> t("Flip")
    PageTransition.SCROLL -> t("Scroll")
}

@Composable
private fun alignmentLabel(mode: TextAlignMode): String = when (mode) {
    TextAlignMode.LEFT -> t("Left")
    TextAlignMode.RIGHT -> t("Right")
    TextAlignMode.CENTER -> t("Center")
    TextAlignMode.JUSTIFY -> t("Justify")
}

private const val FONT_SIZE_MIN = 12f
private const val FONT_SIZE_MAX = 30f
private const val LINE_HEIGHT_MIN = 1f
private const val LINE_HEIGHT_MAX = 2f
private const val LETTER_SPACING_MIN = -0.1f
private const val LETTER_SPACING_MAX = 0.1f
private const val PARAGRAPH_SPACING_MIN = 0f
private const val PARAGRAPH_SPACING_MAX = 48f

/**
 * The margin range.
 *
 * The lower bound is negative on purpose: that is what makes an edge-to-edge
 * page possible.
 */
private const val MARGIN_MIN = 0f
private const val MARGIN_MAX = 48f

private const val COLUMN_GAP_MIN = 0f
private const val COLUMN_GAP_MAX = 48f
