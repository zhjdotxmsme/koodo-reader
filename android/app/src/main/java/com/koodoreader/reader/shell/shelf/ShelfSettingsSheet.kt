package com.koodoreader.reader.shell.shelf

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.koodoreader.reader.shell.LocalI18n
import com.koodoreader.reader.shell.org.ShelfSettings
import com.koodoreader.reader.shell.org.ShelfSettingsStore
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedChip
import com.koodoreader.reader.shell.ui.ReedRow
import com.koodoreader.reader.shell.ui.ReedSection
import com.koodoreader.reader.shell.ui.ReedSegmented
import com.koodoreader.reader.shell.ui.ReedSheetHeader
import com.koodoreader.reader.shell.ui.ReedStepper
import com.koodoreader.reader.shell.ui.ReedSwitch

private data class SectionTab(val id: String, val labelKey: String)

private val NORMAL_TABS = listOf(
    SectionTab("layout", "Layout"),
    SectionTab("display", "Display"),
    SectionTab("cover", "Cover"),
    SectionTab("spine", "Spine"),
    SectionTab("group", "Grouping"),
    SectionTab("search", "Search"),
    SectionTab("other", "Others"),
)

private val SPINE_TABS = listOf(
    SectionTab("spine", "Spine"),
    SectionTab("group", "Grouping"),
    SectionTab("search", "Search"),
    SectionTab("other", "Others"),
)

private val VALUE_TO_KEY: Map<String, String> = mapOf(
    "封面" to "Cover",
    "文字" to "Text",
    "色块" to "Color block",
    "小" to "Small",
    "中" to "Medium",
    "大" to "Large",
    "无" to "None",
    "轻微" to "Subtle",
    "错落" to "Staggered",
    "弱" to "Subtle",
    "强" to "Strong",
    "menu" to "Open menu",
    "select" to "Select multiple",
    "detail" to "Open details",
    "open" to "Open book",
    "pullOut" to "Pull out preview",
    "category" to "By category",
    "status" to "By reading status",
    "tag" to "By tag",
    "author" to "By author",
    "none" to "No grouping",
)

private class OptionDialogSpec(
    val title: String,
    val options: List<String>,
    val current: String,
    val labelOf: (String) -> String,
    val onChoose: (String) -> Unit,
)

/**
 * Reeden's 「书架设置」 bottom sheet: top layout segmented control, scrollable
 * grouped cards, and bottom purple pill tabs. Every setting is persisted and
 * applied live by the bookshelf.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShelfSettingsSheet(
    settings: ShelfSettings,
    store: ShelfSettingsStore,
    onDismiss: () -> Unit,
) {
    val i18n = LocalI18n.current
    fun labelFor(value: String): String =
        i18n.localization.t(VALUE_TO_KEY[value] ?: value)

    fun groupModeLabel(mode: String): String = i18n.localization.t(
        when (mode) {
            "category" -> "By category"
            "none" -> "No grouping"
            "status" -> "By reading status"
            "tag" -> "By tag"
            "author" -> "By author"
            else -> mode
        },
    )

    fun quickFilterLabel(q: String): String = i18n.localization.t(
        when (q) {
            "category" -> "Category"
            "status" -> "Status"
            "tag" -> "Tags"
            else -> q
        },
    )

    var section by remember(settings.layoutMode) {
        mutableStateOf(if (settings.layoutMode == "spine") "spine" else "layout")
    }
    val tabs = if (settings.layoutMode == "spine") SPINE_TABS else NORMAL_TABS
    val effectiveSection = if (tabs.any { it.id == section }) section else tabs.first().id
    val scrollState = rememberScrollState()
    LaunchedEffect(effectiveSection) { scrollState.scrollTo(0) }

    var optionDialog by remember { mutableStateOf<OptionDialogSpec?>(null) }

    // Skip the half-expanded anchor so a single Back press or outside tap closes the sheet.
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Reed.pageBg,
        contentColor = Reed.primaryText,
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
        dragHandle = {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .width(38.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(Reed.secondaryText.copy(alpha = 0.32f)),
                )
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 10.dp),
        ) {
            ReedSheetHeader(
                title = t("Shelf Settings"),
                subtitle = t("Customize your bookshelf layout and features"),
            )

            val layoutLabels = listOf(t("Grid"), t("Flow"), t("List mode"), t("Spine"))
            val layoutIds = listOf("grid", "flow", "list", "spine")
            ReedSegmented(
                options = layoutLabels,
                selectedIndex = layoutIds.indexOf(settings.layoutMode).coerceAtLeast(0),
                onSelect = { idx ->
                    val mode = layoutIds[idx]
                    store.update { it.copy(layoutMode = mode) }
                    section = if (mode == "spine") "spine" else "layout"
                },
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(scrollState)
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
            when (effectiveSection) {
                "layout" -> ReedSection(t("Layout")) {
                    ReedRow(
                        title = t("Grid columns"), showChevron = false,
                        trailing = {
                            ReedStepper(settings.gridColumns, { v -> store.update { it.copy(gridColumns = v) } }, 2, 6)
                        },
                    )
                    ReedRow(
                        title = t("Adaptive columns"), subtitle = t("Adjust column count automatically to shelf width"), showChevron = false,
                        trailing = { ReedSwitch(settings.adaptiveColumns) { v -> store.update { it.copy(adaptiveColumns = v) } } },
                    )
                    ReedRow(
                        title = t("Column spacing"), subtitle = t("Space between columns"), showChevron = false,
                        trailing = { ReedStepper(settings.columnSpacingDp, { v -> store.update { it.copy(columnSpacingDp = v) } }, 0, 32) },
                    )
                    ReedRow(
                        title = t("Row spacing"), subtitle = t("Space between rows"), showChevron = false,
                        trailing = { ReedStepper(settings.rowSpacingDp, { v -> store.update { it.copy(rowSpacingDp = v) } }, 0, 40) },
                    )
                    ReedRow(
                        title = t("Horizontal margin"), subtitle = t("Left and right inner margin"), showChevron = false,
                        trailing = { ReedStepper(settings.horizontalMarginDp, { v -> store.update { it.copy(horizontalMarginDp = v) } }, 0, 40) },
                    )
                    ReedRow(
                        title = t("Top showcase"), subtitle = t("Show recent reading shortcut at bottom"),
                        value = if (settings.showRecentShortcut) t("Recent reading") else t("Hide"),
                        onClick = { store.update { it.copy(showRecentShortcut = !it.showRecentShortcut) } },
                    )
                }

                "display" -> ReedSection(t("Display")) {
                    ReedRow(
                        title = t("Show tags"), subtitle = t("Show book tags in list mode"), showChevron = false,
                        trailing = { ReedSwitch(settings.showTagsInList) { v -> store.update { it.copy(showTagsInList = v) } } },
                    )
                    ReedRow(
                        title = t("Show author"), subtitle = t("Show author name under book titles in grid"), showChevron = false,
                        trailing = { ReedSwitch(settings.showAuthorInGrid) { v -> store.update { it.copy(showAuthorInGrid = v) } } },
                    )
                    ReedRow(
                        title = t("Show progress bar"), subtitle = t("Show reading progress bar under covers"), showChevron = false,
                        trailing = { ReedSwitch(settings.showProgressBar) { v -> store.update { it.copy(showProgressBar = v) } } },
                    )
                    ReedRow(
                        title = t("Covers only"), subtitle = t("Hide titles and authors under covers"), showChevron = false,
                        trailing = { ReedSwitch(settings.showCoversOnly) { v -> store.update { it.copy(showCoversOnly = v) } } },
                    )
                }

                "cover" -> ReedSection(t("Cover")) {
                    ReedRow(
                        title = t("Spine sheen effect"), subtitle = t("Show spine lighting on the left of covers"), showChevron = false,
                        trailing = { ReedSwitch(settings.coverSpineSheen) { v -> store.update { it.copy(coverSpineSheen = v) } } },
                    )
                    ReedRow(
                        title = t("Cover aspect ratio"), value = settings.coverRatio,
                        onClick = {
                            optionDialog = OptionDialogSpec(
                                title = i18n.localization.t("Cover aspect ratio"),
                                options = ShelfSettings.COVER_RATIOS,
                                current = settings.coverRatio,
                                labelOf = { it },
                            ) { chosen -> store.update { it.copy(coverRatio = chosen) } }
                        },
                    )
                    ReedRow(
                        title = t("Cover corner radius"), showChevron = false,
                        trailing = { ReedStepper(settings.coverCornerDp, { v -> store.update { it.copy(coverCornerDp = v) } }, 0, 20) },
                    )
                    ReedRow(
                        title = t("Cover scale mode"), value = if (settings.coverFit) t("Fit") else t("Crop"),
                        onClick = { store.update { it.copy(coverFit = !it.coverFit) } },
                    )
                }

                "spine" -> ReedSection(t("Spine settings")) {
                    ReedRow(
                        title = t("Spine style"), subtitle = t("Cover strip, vertical title, or solid colour"), value = labelFor(settings.spineStyle),
                        onClick = {
                            optionDialog = OptionDialogSpec(
                                title = i18n.localization.t("Spine style"),
                                options = listOf("封面", "文字", "色块"),
                                current = settings.spineStyle,
                                labelOf = ::labelFor,
                            ) { chosen -> store.update { it.copy(spineStyle = chosen) } }
                        },
                    )
                    ReedRow(
                        title = t("Show title on spine"), subtitle = t("Overlay vertical title on the spine"), showChevron = false,
                        trailing = { ReedSwitch(settings.spineShowTitle) { v -> store.update { it.copy(spineShowTitle = v) } } },
                    )
                    ReedRow(
                        title = t("Spine size"), value = labelFor(settings.spineSize),
                        onClick = {
                            optionDialog = OptionDialogSpec(
                                title = i18n.localization.t("Spine size"),
                                options = listOf("小", "中", "大"),
                                current = settings.spineSize,
                                labelOf = ::labelFor,
                            ) { chosen -> store.update { it.copy(spineSize = chosen) } }
                        },
                    )
                    ReedRow(
                        title = t("Spine tap action"), subtitle = t("Pull out to preview, tap again to open"), value = labelFor(settings.spineTapAction),
                        onClick = {
                            optionDialog = OptionDialogSpec(
                                title = i18n.localization.t("Spine tap action"),
                                options = listOf("pullOut", "open"),
                                current = settings.spineTapAction,
                                labelOf = { k -> labelFor(if (k == "open") "open" else "pullOut") },
                            ) { chosen -> store.update { it.copy(spineTapAction = chosen) } }
                        },
                    )
                    ReedRow(
                        title = t("Spine spacing"), subtitle = t("Gap between adjacent spines"), showChevron = false,
                        trailing = { ReedStepper(settings.spineGapDp, { v -> store.update { it.copy(spineGapDp = v) } }, 0, 20) },
                    )
                    ReedRow(
                        title = t("Height variation"), subtitle = t("Height difference between spines"), value = labelFor(settings.spineHeightJitter),
                        onClick = {
                            optionDialog = OptionDialogSpec(
                                title = i18n.localization.t("Height variation"),
                                options = listOf("无", "轻微", "错落"),
                                current = settings.spineHeightJitter,
                                labelOf = ::labelFor,
                            ) { chosen -> store.update { it.copy(spineHeightJitter = chosen) } }
                        },
                    )
                    ReedRow(
                        title = t("Depth effect"), subtitle = t("Corners, shading and shelf board"), value = labelFor(settings.spineDepth),
                        onClick = {
                            optionDialog = OptionDialogSpec(
                                title = i18n.localization.t("Depth effect"),
                                options = listOf("弱", "中", "强"),
                                current = settings.spineDepth,
                                labelOf = ::labelFor,
                            ) { chosen -> store.update { it.copy(spineDepth = chosen) } }
                        },
                    )
                    ReedRow(
                        title = t("Casual placement"), subtitle = t("Slightly tilt some books on the shelf"), showChevron = false,
                        trailing = { ReedSwitch(settings.spineCasual) { v -> store.update { it.copy(spineCasual = v) } } },
                    )
                }

                "group" -> ReedSection(t("Group settings")) {
                    ReedRow(
                        title = t("Grouping mode"), value = groupModeLabel(settings.groupMode),
                        onClick = {
                            optionDialog = OptionDialogSpec(
                                title = i18n.localization.t("Grouping mode"),
                                options = ShelfSettings.GROUP_MODES,
                                current = settings.groupMode,
                                labelOf = ::groupModeLabel,
                            ) { chosen -> store.update { it.copy(groupMode = chosen) } }
                        },
                    )
                    ReedRow(
                        title = t("Show empty groups"), subtitle = t("Show categories with no books"), showChevron = false,
                        trailing = { ReedSwitch(settings.showEmptyGroups) { v -> store.update { it.copy(showEmptyGroups = v) } } },
                    )
                }

                "search" -> ReedSection(t("Search settings")) {
                    ReedRow(
                        title = t("Always show search bar"), subtitle = t("Keep search bar visible on the shelf"), showChevron = false,
                        trailing = { ReedSwitch(settings.alwaysShowSearch) { v -> store.update { it.copy(alwaysShowSearch = v) } } },
                    )
                    ReedRow(
                        title = t("Quick filter bar"), subtitle = t("Show the quick filter tab bar under the title"), showChevron = false,
                        trailing = { ReedSwitch(settings.showQuickFilter) { v -> store.update { it.copy(showQuickFilter = v) } } },
                    )
                    ReedRow(
                        title = t("Search in author"), subtitle = t("Match author names for plain keywords"), showChevron = false,
                        trailing = { ReedSwitch(settings.searchInAuthor) { v -> store.update { it.copy(searchInAuthor = v) } } },
                    )
                    ReedRow(
                        title = t("Search in format"), subtitle = t("Match file format names"), showChevron = false,
                        trailing = { ReedSwitch(settings.searchInFormat) { v -> store.update { it.copy(searchInFormat = v) } } },
                    )
                    ReedRow(
                        title = t("Search in publisher"), subtitle = t("Match publisher names for plain keywords"), showChevron = false,
                        trailing = { ReedSwitch(settings.searchInPublisher) { v -> store.update { it.copy(searchInPublisher = v) } } },
                    )
                    ReedRow(
                        title = t("Quick filter content"), subtitle = t("Content shown in the filter bar under shelf"),
                        value = quickFilterLabel(settings.quickFilterType),
                        onClick = {
                            optionDialog = OptionDialogSpec(
                                title = i18n.localization.t("Quick filter content"),
                                options = ShelfSettings.QUICK_FILTERS,
                                current = settings.quickFilterType,
                                labelOf = ::quickFilterLabel,
                            ) { chosen -> store.update { it.copy(quickFilterType = chosen) } }
                        },
                    )
                }

                "other" -> ReedSection(t("Other settings")) {
                    ReedRow(
                        title = t("Long-press gesture"), subtitle = t("Action triggered when long-pressing a book"), value = labelFor(settings.longPressAction),
                        onClick = {
                            optionDialog = OptionDialogSpec(
                                title = i18n.localization.t("Long-press gesture"),
                                options = ShelfSettings.LONG_PRESS_ACTIONS,
                                current = settings.longPressAction,
                                labelOf = ::labelFor,
                            ) { chosen -> store.update { it.copy(longPressAction = chosen) } }
                        },
                    )
                    ReedRow(
                        title = t("Cover tap action"), subtitle = t("Action triggered when tapping a cover"), value = labelFor(settings.coverTapAction),
                        onClick = {
                            optionDialog = OptionDialogSpec(
                                title = i18n.localization.t("Cover tap action"),
                                options = ShelfSettings.COVER_TAP_ACTIONS,
                                current = settings.coverTapAction,
                                labelOf = ::labelFor,
                            ) { chosen -> store.update { it.copy(coverTapAction = chosen) } }
                        },
                    )
                    ReedRow(
                        title = t("Show recent reading shortcut"), subtitle = t("Floating shortcut at the bottom of the shelf"), showChevron = false,
                        trailing = { ReedSwitch(settings.showRecentShortcut) { v -> store.update { it.copy(showRecentShortcut = v) } } },
                    )
                    ReedRow(
                        title = t("Frosted top bar"), subtitle = t("Semi-transparent title bar over scrolling books"),
                        value = if (settings.frostedTopBar) t("On") else t("Off"),
                        onClick = { store.update { it.copy(frostedTopBar = !it.frostedTopBar) } },
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
        }

        // Section anchor pills stay pinned below the scrollable settings list.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEach { tab ->
                ReedChip(
                    label = t(tab.labelKey),
                    selected = effectiveSection == tab.id,
                    onClick = { section = tab.id },
                )
            }
        }
        }
    }

    optionDialog?.let { spec ->
        AlertDialog(
            onDismissRequest = { optionDialog = null },
            title = { Text(spec.title) },
            text = {
                Column {
                    spec.options.forEach { opt ->
                        ReedRow(
                            title = spec.labelOf(opt),
                            trailing = if (opt == spec.current) {
                                { Text("✓", color = Reed.primary) }
                            } else null,
                            showChevron = false,
                            onClick = {
                                spec.onChoose(opt)
                                optionDialog = null
                            },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { optionDialog = null }) { Text(t("Cancel")) }
            },
        )
    }
}
