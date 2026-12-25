package com.koodoreader.reader.shell.shelf

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.org.BookOrgLogic
import com.koodoreader.reader.shell.org.BookOrgSnapshot
import com.koodoreader.reader.shell.org.ShelfBookStatus
import com.koodoreader.reader.shell.org.ShelfSettings
import com.koodoreader.reader.shell.org.ShelfSettingsStore
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedChip
import com.koodoreader.reader.shell.ui.ReedIcon
import com.koodoreader.reader.shell.ui.ReedSearchBar
import com.koodoreader.reader.shell.ui.ReedSheet

private val FILTER_TABS = listOf("tag", "category", "author", "format", "rating")

/**
 * Reeden 「筛选」 bottom sheet: 筛选 title + reset icon + 「快捷筛选：… ›」,
 * horizontal pill tabs (标签 / 分类 / 作者 / 格式 / 评分), search capsule with
 * sliders button, and bordered tag capsules with icons and counts.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShelfFilterSheet(
    books: List<BookEntity>,
    categories: Map<String, List<String>>,
    settings: ShelfSettings,
    shelfStore: ShelfSettingsStore,
    org: BookOrgSnapshot,
    fractions: Map<String, Double>,
    state: ShelfFilterState,
    onStateChange: (ShelfFilterState) -> Unit,
    isDownloaded: (BookEntity) -> Boolean,
    onDismiss: () -> Unit,
) {
    var tabIndex by remember { mutableStateOf(0) }
    var search by remember { mutableStateOf("") }
    var sortByCount by remember { mutableStateOf(false) }
    var showQuickFilterDialog by remember { mutableStateOf(false) }

    val tab = FILTER_TABS[tabIndex]
    val tagCounts = remember(org.bookTags) { BookOrgLogic.tagCounts(org.bookTags) }
    val statusCounts = remember(books, org, fractions) {
        val map = mutableMapOf<ShelfBookStatus, Int>()
        for (st in ShelfBookStatus.entries) {
            map[st] = books.count { BookOrgLogic.effectiveStatus(it.key, org, fractions[it.key]) == st }
        }
        map
    }

    ReedSheet(onDismiss = onDismiss) {
        // Header: 筛选 + reset circle arrow ... 快捷筛选：分类 ›
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 16.dp, top = 4.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(t("Filter"), fontSize = 25.sp, fontWeight = FontWeight.Bold, color = Reed.primaryText)
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .clickable { onStateChange(ShelfFilterState()); search = "" },
                contentAlignment = Alignment.Center,
            ) {
                ReedIcon(R.drawable.ic_r_refresh, Modifier.size(28.dp), Reed.primaryText)
            }
            Spacer(Modifier.weight(1f))
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { showQuickFilterDialog = true }
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val currentLabel = when (settings.quickFilterType) {
                    "status" -> t("Status")
                    "tag" -> t("Tags")
                    else -> t("Category")
                }
                Text(
                    text = t("Quick filter:") + " " + currentLabel,
                    fontSize = 16.sp,
                    color = Reed.secondaryText,
                )
                Spacer(Modifier.width(6.dp))
                ReedIcon(R.drawable.ic_r_chevron_right, Modifier.size(20.dp), Reed.primaryText)
            }
        }

        // Quick filter toggle capsules (always accessible regardless of active tab).
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReedChip(
                label = t("Favorites"),
                selected = state.favoritesOnly,
                onClick = { onStateChange(state.copy(favoritesOnly = !state.favoritesOnly)) },
                icon = R.drawable.ic_r_star,
                capsuleBorder = true,
            )
        }

        // Pill tabs (标签 / 分类 / 作者 / 格式 / 评分)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val tabLabels = listOf(t("Tags"), t("Category"), t("Author"), t("Format"), t("Rating"))
            tabLabels.forEachIndexed { index, label ->
                ReedChip(
                    label = label,
                    selected = index == tabIndex,
                    onClick = { tabIndex = index; search = "" },
                )
            }
        }

        // Search capsule with sliders icon on the right (except rating which is short)
        if (tab != "rating") {
            val hint = when (tab) {
                "tag" -> t("Search tags")
                "category" -> t("Search from {count} categories").replace("{count}", categories.size.toString())
                "author" -> t("Search from {count} authors").replace("{count}", books.map { it.author.orEmpty() }.distinct().size.toString())
                else -> t("Search formats")
            }
            ReedSearchBar(
                value = search,
                onValueChange = { search = it },
                placeholder = hint,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                trailing = {
                    Spacer(Modifier.width(4.dp))
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable { sortByCount = !sortByCount },
                        contentAlignment = Alignment.Center,
                    ) {
                        ReedIcon(R.drawable.ic_r_sliders, Modifier.size(22.dp), Reed.secondaryText)
                    }
                },
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (tab) {
                    "tag" -> {
                        // 快捷 tab 选中态由外层从 filterState 派生（categories/statuses/tags），
                        // 因此重置为完整空状态即可同时清空外层快捷 tab 选中与所有筛选维度。
                        FilterPill(t("All"), books.size, R.drawable.ic_r_library, state.isEmpty) {
                            onStateChange(ShelfFilterState())
                            search = ""
                        }
                        // System / quick capsules interleaved like Reeden
                        FilterPill(t("Untagged"), books.count { org.bookTags[it.key].isNullOrEmpty() }, R.drawable.ic_r_hash, state.untaggedOnly) {
                            onStateChange(state.copy(untaggedOnly = !state.untaggedOnly))
                        }
                        val pauseCount = statusCounts[ShelfBookStatus.PAUSED] ?: 0
                        FilterPill(t(ShelfBookStatus.PAUSED.labelKey), pauseCount, R.drawable.ic_r_timer, ShelfBookStatus.PAUSED in state.statuses) {
                            onStateChange(state.toggleStatus(ShelfBookStatus.PAUSED))
                        }
                        FilterPill(t(ShelfBookStatus.ABANDONED.labelKey), statusCounts[ShelfBookStatus.ABANDONED] ?: 0, R.drawable.ic_r_close, ShelfBookStatus.ABANDONED in state.statuses) {
                            onStateChange(state.toggleStatus(ShelfBookStatus.ABANDONED))
                        }
                        val downloadedCount = books.count { isDownloaded(it) }
                        FilterPill(t("Downloaded"), downloadedCount, R.drawable.ic_r_download, state.downloadState == "downloaded") {
                            onStateChange(state.copy(downloadState = if (state.downloadState == "downloaded") "all" else "downloaded"))
                        }
                        FilterPill(t("Not downloaded"), (books.size - downloadedCount).coerceAtLeast(0), R.drawable.ic_r_cloud, state.downloadState == "not_downloaded") {
                            onStateChange(state.copy(downloadState = if (state.downloadState == "not_downloaded") "all" else "not_downloaded"))
                        }
                        FilterPill(t(ShelfBookStatus.UNREAD.labelKey), statusCounts[ShelfBookStatus.UNREAD] ?: 0, R.drawable.ic_r_circle, ShelfBookStatus.UNREAD in state.statuses) {
                            onStateChange(state.toggleStatus(ShelfBookStatus.UNREAD))
                        }
                        FilterPill(t(ShelfBookStatus.READING.labelKey), statusCounts[ShelfBookStatus.READING] ?: 0, R.drawable.ic_r_clock, ShelfBookStatus.READING in state.statuses) {
                            onStateChange(state.toggleStatus(ShelfBookStatus.READING))
                        }
                        FilterPill(t(ShelfBookStatus.WANT_TO_READ.labelKey), statusCounts[ShelfBookStatus.WANT_TO_READ] ?: 0, R.drawable.ic_r_arrow_right, ShelfBookStatus.WANT_TO_READ in state.statuses) {
                            onStateChange(state.toggleStatus(ShelfBookStatus.WANT_TO_READ))
                        }
                        FilterPill(t(ShelfBookStatus.FINISHED.labelKey), statusCounts[ShelfBookStatus.FINISHED] ?: 0, R.drawable.ic_r_check_circle, ShelfBookStatus.FINISHED in state.statuses) {
                            onStateChange(state.toggleStatus(ShelfBookStatus.FINISHED))
                        }
                        // User tags
                        val tagsSorted = tagCounts.entries.toList().let { list ->
                            val base = if (sortByCount) list.sortedByDescending { it.value } else list.sortedBy { it.key }
                            base.filter { search.isBlank() || it.key.contains(search, ignoreCase = true) }
                        }
                        for ((tag, count) in tagsSorted) {
                            FilterPill(tag, count, R.drawable.ic_r_tag, tag in state.tags) {
                                onStateChange(state.toggleTag(tag))
                            }
                        }
                    }

                    "category" -> {
                        FilterPill(t("All"), books.size, R.drawable.ic_r_library, state.categories.isEmpty()) {
                            onStateChange(state.copy(categories = emptySet()))
                        }
                        val catList = categories.entries
                            .map { (k, v) -> Triple(k, v.toSet().count { key -> books.any { it.key == key } }, v) }
                            .filter { search.isBlank() || it.first.contains(search, ignoreCase = true) }
                            .let { list -> if (sortByCount) list.sortedByDescending { it.second } else list }
                        for ((name, count, _) in catList) {
                            FilterPill(name, count, R.drawable.ic_r_folder, name in state.categories) {
                                onStateChange(state.toggleCategory(name))
                            }
                        }
                    }

                    "author" -> {
                        FilterPill(t("All"), books.size, R.drawable.ic_r_library, state.authors.isEmpty()) {
                            onStateChange(state.copy(authors = emptySet()))
                        }
                        val authors = books.groupBy { it.author.orEmpty() }
                            .map { (k, v) -> k to v.size }
                            .filter { (k, _) -> search.isBlank() || k.contains(search, ignoreCase = true) }
                            .let { list -> if (sortByCount) list.sortedByDescending { it.second } else list.sortedBy { it.first } }
                        for ((author, count) in authors) {
                            val label = author.ifBlank { t("Unknown author") }
                            FilterPill(label, count, R.drawable.ic_r_user, author in state.authors) {
                                onStateChange(state.toggleAuthor(author))
                            }
                        }
                    }

                    "format" -> {
                        FilterPill(t("All"), books.size, R.drawable.ic_r_library, state.formats.isEmpty()) {
                            onStateChange(state.copy(formats = emptySet()))
                        }
                        val formats = books.groupingBy { it.format.orEmpty().uppercase() }.eachCount()
                            .filter { (k, _) -> search.isBlank() || k.contains(search, ignoreCase = true) }
                            .toList()
                            .let { list -> if (sortByCount) list.sortedByDescending { it.second } else list.sortedBy { it.first } }
                        for ((fmt, count) in formats) {
                            FilterPill(fmt, count, R.drawable.ic_r_book, fmt in state.formats) {
                                onStateChange(state.toggleFormat(fmt))
                            }
                        }
                    }

                    "rating" -> {
                        FilterPill(t("All"), books.size, R.drawable.ic_r_star, state.ratings.isEmpty()) {
                            onStateChange(state.copy(ratings = emptySet()))
                        }
                        for (stars in 5 downTo 1) {
                            val count = books.count { (org.bookRatings[it.key] ?: 0) == stars }
                            val label = t("{n} stars").replace("{n}", stars.toString())
                            FilterPill(label, count, R.drawable.ic_r_star, stars in state.ratings) {
                                onStateChange(state.toggleRating(stars))
                            }
                        }
                        FilterPill(t("Unrated"), books.count { (org.bookRatings[it.key] ?: 0) == 0 }, R.drawable.ic_r_circle, 0 in state.ratings) {
                            onStateChange(state.toggleRating(0))
                        }
                    }
                }
            }
            Spacer(Modifier.heightIn(min = 12.dp))
        }
    }

    if (showQuickFilterDialog) {
        AlertDialog(
            onDismissRequest = { showQuickFilterDialog = false },
            title = { Text(t("Quick filter bar")) },
            text = {
                Column {
                    listOf("category" to t("Category"), "tag" to t("Tags"), "status" to t("Status")).forEach { (key, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(CircleShape)
                                .clickable {
                                    shelfStore.update { it.copy(quickFilterType = key) }
                                    showQuickFilterDialog = false
                                }
                                .padding(horizontal = 8.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(label, fontSize = 16.sp, modifier = Modifier.weight(1f), color = Reed.primaryText)
                            if (settings.quickFilterType == key) {
                                ReedIcon(R.drawable.ic_r_check, Modifier.size(20.dp), Reed.primary)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showQuickFilterDialog = false }) { Text(t("Cancel")) } },
        )
    }
}

@Composable
private fun FilterPill(label: String, count: Int, icon: Int, selected: Boolean, onClick: () -> Unit) {
    ReedChip(
        label = label,
        selected = selected,
        onClick = onClick,
        icon = icon,
        trailingText = count.toString(),
        capsuleBorder = true,
    )
}

private fun ShelfFilterState.toggleTag(tag: String): ShelfFilterState =
    copy(tags = if (tag in tags) tags - tag else tags + tag)

private fun ShelfFilterState.toggleStatus(status: ShelfBookStatus): ShelfFilterState =
    copy(statuses = if (status in statuses) statuses - status else statuses + status)

private fun ShelfFilterState.toggleCategory(cat: String): ShelfFilterState =
    copy(categories = if (cat in categories) categories - cat else categories + cat)

private fun ShelfFilterState.toggleAuthor(author: String): ShelfFilterState =
    copy(authors = if (author in authors) authors - author else authors + author)

private fun ShelfFilterState.toggleFormat(format: String): ShelfFilterState =
    copy(formats = if (format in formats) formats - format else formats + format)

private fun ShelfFilterState.toggleRating(stars: Int): ShelfFilterState =
    copy(ratings = if (stars in ratings) ratings - stars else ratings + stars)

