package com.koodoreader.reader.shell.org

/** Immutable, JVM-testable snapshot of the Reeden 「书架设置」 sheet. */
data class ShelfSettings(
    /** grid | flow | list | spine */
    val layoutMode: String = "grid",
    val gridColumns: Int = 3,
    val adaptiveColumns: Boolean = false,
    val columnSpacingDp: Int = 10,
    val rowSpacingDp: Int = 12,
    val horizontalMarginDp: Int = 16,
    val coverCornerDp: Int = 6,
    /** e.g. "5:7", "3:4", "2:3", "1:1" */
    val coverRatio: String = "5:7",
    val coverFit: Boolean = false,
    val coverSpineSheen: Boolean = true,
    // Spine tab
    val spineStyle: String = "封面", // 封面 | 文字 | 色块
    val spineShowTitle: Boolean = false,
    val spineSize: String = "中", // 小 | 中 | 大
    val spineGapDp: Int = 2,
    val spineHeightJitter: String = "轻微", // 无 | 轻微 | 错落
    val spineDepth: String = "弱", // 弱 | 中 | 强
    val spineCasual: Boolean = true,
    /** "pullOut" (抽出预览，再次点击打开) | "open" (直接打开) */
    val spineTapAction: String = "pullOut",
    // Group tab
    /** category | none | status | tag | author */
    val groupMode: String = "category",
    val showEmptyGroups: Boolean = false,
    // Display tab
    val showTagsInList: Boolean = true,
    val showAuthorInGrid: Boolean = true,
    val showProgressBar: Boolean = true,
    val showCoversOnly: Boolean = false,
    // Search tab
    val alwaysShowSearch: Boolean = true,
    val showQuickFilter: Boolean = true,
    /** category | status | tag */
    val quickFilterType: String = "category",
    val searchInAuthor: Boolean = true,
    val searchInFormat: Boolean = true,
    val searchInPublisher: Boolean = true,
    // Other tab
    /** menu | select */
    val longPressAction: String = "menu",
    /** detail | open */
    val coverTapAction: String = "detail",
    val showRecentShortcut: Boolean = false,
    val frostedTopBar: Boolean = true,
) {
    val aspectRatioFloat: Float
        get() {
            val parts = coverRatio.split(":")
            val w = parts.getOrNull(0)?.toFloatOrNull() ?: 5f
            val h = parts.getOrNull(1)?.toFloatOrNull() ?: 7f
            return if (h > 0f && w > 0f) w / h else 5f / 7f
        }

    fun sanitized(): ShelfSettings = copy(
        layoutMode = if (layoutMode in LAYOUT_MODES) layoutMode else "grid",
        gridColumns = gridColumns.coerceIn(2, 6),
        columnSpacingDp = columnSpacingDp.coerceIn(0, 32),
        rowSpacingDp = rowSpacingDp.coerceIn(0, 40),
        horizontalMarginDp = horizontalMarginDp.coerceIn(0, 48),
        coverCornerDp = coverCornerDp.coerceIn(0, 24),
        coverRatio = if (coverRatio in COVER_RATIOS) coverRatio else "5:7",
        spineGapDp = spineGapDp.coerceIn(0, 20),
        groupMode = if (groupMode in GROUP_MODES) groupMode else "category",
        quickFilterType = if (quickFilterType in QUICK_FILTERS) quickFilterType else "category",
        longPressAction = if (longPressAction in LONG_PRESS_ACTIONS) longPressAction else "menu",
        coverTapAction = if (coverTapAction in COVER_TAP_ACTIONS) coverTapAction else "detail",
    )

    companion object {
        val LAYOUT_MODES = listOf("grid", "flow", "list", "spine")
        val COVER_RATIOS = listOf("5:7", "3:4", "2:3", "1:1")
        val GROUP_MODES = listOf("category", "none", "status", "tag", "author")
        val QUICK_FILTERS = listOf("category", "status", "tag")
        val LONG_PRESS_ACTIONS = listOf("menu", "select")
        val COVER_TAP_ACTIONS = listOf("detail", "open")
        val DEFAULT = ShelfSettings()
    }
}

object ShelfSettingsCodec {
    fun encode(s: ShelfSettings): Map<String, String> {
        val v = s.sanitized()
        return mapOf(
            "layoutMode" to v.layoutMode,
            "gridColumns" to v.gridColumns.toString(),
            "adaptiveColumns" to v.adaptiveColumns.toString(),
            "columnSpacingDp" to v.columnSpacingDp.toString(),
            "rowSpacingDp" to v.rowSpacingDp.toString(),
            "horizontalMarginDp" to v.horizontalMarginDp.toString(),
            "coverCornerDp" to v.coverCornerDp.toString(),
            "coverRatio" to v.coverRatio,
            "coverFit" to v.coverFit.toString(),
            "coverSpineSheen" to v.coverSpineSheen.toString(),
            "spineStyle" to v.spineStyle,
            "spineShowTitle" to v.spineShowTitle.toString(),
            "spineSize" to v.spineSize,
            "spineGapDp" to v.spineGapDp.toString(),
            "spineHeightJitter" to v.spineHeightJitter,
            "spineDepth" to v.spineDepth,
            "spineCasual" to v.spineCasual.toString(),
            "spineTapAction" to v.spineTapAction,
            "groupMode" to v.groupMode,
            "showEmptyGroups" to v.showEmptyGroups.toString(),
            "showTagsInList" to v.showTagsInList.toString(),
            "showAuthorInGrid" to v.showAuthorInGrid.toString(),
            "showProgressBar" to v.showProgressBar.toString(),
            "showCoversOnly" to v.showCoversOnly.toString(),
            "alwaysShowSearch" to v.alwaysShowSearch.toString(),
            "showQuickFilter" to v.showQuickFilter.toString(),
            "quickFilterType" to v.quickFilterType,
            "searchInAuthor" to v.searchInAuthor.toString(),
            "searchInFormat" to v.searchInFormat.toString(),
            "searchInPublisher" to v.searchInPublisher.toString(),
            "longPressAction" to v.longPressAction,
            "coverTapAction" to v.coverTapAction,
            "showRecentShortcut" to v.showRecentShortcut.toString(),
            "frostedTopBar" to v.frostedTopBar.toString(),
        )
    }

    fun decode(raw: Map<String, String?>): ShelfSettings {
        val d = ShelfSettings.DEFAULT
        fun int(k: String, fallback: Int) = raw[k]?.toIntOrNull() ?: fallback
        fun bool(k: String, fallback: Boolean) = raw[k]?.toBooleanStrictOrNull() ?: fallback
        fun str(k: String, fallback: String) = raw[k] ?: fallback
        return ShelfSettings(
            layoutMode = str("layoutMode", d.layoutMode),
            gridColumns = int("gridColumns", d.gridColumns),
            adaptiveColumns = bool("adaptiveColumns", d.adaptiveColumns),
            columnSpacingDp = int("columnSpacingDp", d.columnSpacingDp),
            rowSpacingDp = int("rowSpacingDp", d.rowSpacingDp),
            horizontalMarginDp = int("horizontalMarginDp", d.horizontalMarginDp),
            coverCornerDp = int("coverCornerDp", d.coverCornerDp),
            coverRatio = str("coverRatio", d.coverRatio),
            coverFit = bool("coverFit", d.coverFit),
            coverSpineSheen = bool("coverSpineSheen", d.coverSpineSheen),
            spineStyle = str("spineStyle", d.spineStyle),
            spineShowTitle = bool("spineShowTitle", d.spineShowTitle),
            spineSize = str("spineSize", d.spineSize),
            spineGapDp = int("spineGapDp", d.spineGapDp),
            spineHeightJitter = str("spineHeightJitter", d.spineHeightJitter),
            spineDepth = str("spineDepth", d.spineDepth),
        spineCasual = bool("spineCasual", d.spineCasual),
            spineTapAction = str("spineTapAction", d.spineTapAction).let { if (it in listOf("pullOut", "open")) it else "pullOut" },
            groupMode = str("groupMode", d.groupMode),
            showEmptyGroups = bool("showEmptyGroups", d.showEmptyGroups),
            showTagsInList = bool("showTagsInList", d.showTagsInList),
            showAuthorInGrid = bool("showAuthorInGrid", d.showAuthorInGrid),
            showProgressBar = bool("showProgressBar", d.showProgressBar),
            showCoversOnly = bool("showCoversOnly", d.showCoversOnly),
            alwaysShowSearch = bool("alwaysShowSearch", d.alwaysShowSearch),
            showQuickFilter = bool("showQuickFilter", d.showQuickFilter),
            quickFilterType = str("quickFilterType", d.quickFilterType),
            searchInAuthor = bool("searchInAuthor", d.searchInAuthor),
            searchInFormat = bool("searchInFormat", d.searchInFormat),
            searchInPublisher = bool("searchInPublisher", d.searchInPublisher),
            longPressAction = str("longPressAction", d.longPressAction),
            coverTapAction = str("coverTapAction", d.coverTapAction),
            showRecentShortcut = bool("showRecentShortcut", d.showRecentShortcut),
            frostedTopBar = bool("frostedTopBar", d.frostedTopBar),
        ).sanitized()
    }
}
