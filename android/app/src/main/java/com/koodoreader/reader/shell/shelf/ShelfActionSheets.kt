package com.koodoreader.reader.shell.shelf

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.LibraryPrefs
import com.koodoreader.reader.shell.org.BookOrgLogic
import com.koodoreader.reader.shell.org.BookOrgStore
import com.koodoreader.reader.shell.org.ShelfBookStatus
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedChevron
import com.koodoreader.reader.shell.ui.ReedChip
import com.koodoreader.reader.shell.ui.ReedDivider
import com.koodoreader.reader.shell.ui.ReedIcon
import java.util.Locale

private data class ActionEntry(
    val label: String,
    val icon: Int,
    val onClick: () -> Unit,
    val chevron: Boolean = false,
    val checked: Boolean? = null,
    val danger: Boolean = false,
    val dividerBefore: Boolean = false,
)

@Composable
private fun ActionRows(entries: List<ActionEntry>) {
    entries.forEach { e ->
        if (e.dividerBefore) {
            ReedDivider(Modifier.padding(horizontal = 12.dp, vertical = 3.dp))
        }
        val color = when {
            e.danger -> Reed.danger
            else -> Reed.primaryText
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = e.onClick)
                .padding(horizontal = 16.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReedIcon(e.icon, Modifier.size(20.dp), if (e.danger) Reed.danger else Reed.primaryText)
            Spacer(Modifier.width(12.dp))
            Text(
                text = e.label,
                fontSize = 16.sp,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (e.checked == true) {
                Spacer(Modifier.width(6.dp))
                ReedIcon(R.drawable.ic_r_check, Modifier.size(18.dp), Reed.primary)
            }
            if (e.chevron) {
                Spacer(Modifier.width(4.dp))
                ReedChevron()
            }
        }
    }
}

/**
 * Compact floating single-book action card (long-press or card ⋯).
 * Rendered as a centered popup card (not a half-height bottom sheet) so ~14 actions
 * fit on one screen. Main page merges duplicate 「信息 ›」/「书籍详情」 into one entry
 * that opens the full book detail page; all other actions and sub-pages are preserved.
 * Public signature is unchanged for callers.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShelfBookActionSheet(
    book: BookEntity,
    progressFraction: Double,
    categories: Map<String, List<String>>,
    activeCategory: String?,
    onDismiss: () -> Unit,
    onRead: (String) -> Unit,
    onOpenDetail: (String) -> Unit,
    onSelectBook: (String) -> Unit,
    onEditMetadata: (String) -> Unit,
    onEditChapters: (String) -> Unit,
    onTogglePin: (String) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onSetPrivate: (String, Boolean) -> Unit,
    onTrash: (String) -> Unit,
    onExportBook: (BookEntity, Boolean) -> Unit,
    onSetCategories: (bookKey: String, targetCategoryNames: Set<String>) -> Unit,
    onRemoveFromCategory: (categoryName: String, bookKey: String) -> Unit,
) {
    val context = LocalContext.current
    val orgStore = remember { BookOrgStore.get(context) }
    val org by orgStore.snapshot.collectAsStateWithLifecycle()
    var page by remember(book.key) { mutableStateOf("main") }

    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val topOffsetDp = 52.dp
    val maxPopupHeight = (configuration.screenHeightDp.dp - 170.dp).coerceAtLeast(220.dp)
    val topOffsetPx = with(density) { topOffsetDp.roundToPx() }
    val marginPx = with(density) { 8.dp.roundToPx() }
    val positionProvider = remember(topOffsetPx, marginPx) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
                val minX = marginPx
                val maxX = (windowSize.width - popupContentSize.width - marginPx).coerceAtLeast(minX)
                val x = ((windowSize.width - popupContentSize.width) / 2).coerceIn(minX, maxX)
                val maxY = (windowSize.height - popupContentSize.height - marginPx).coerceAtLeast(marginPx)
                val y = topOffsetPx.coerceIn(marginPx, maxY)
                return IntOffset(x, y)
            }
        }
    }

    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        Surface(
            modifier = Modifier
                .width(256.dp)
                .heightIn(max = maxPopupHeight),
            shape = RoundedCornerShape(14.dp),
            color = Reed.cardBg,
            contentColor = Reed.primaryText,
            shadowElevation = 12.dp,
            tonalElevation = 0.dp,
            border = BorderStroke(1.dp, Reed.cardBorder),
        ) {
            val scrollState = rememberScrollState()
            LaunchedEffect(page) { scrollState.scrollTo(0) }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(vertical = if (page == "main") 6.dp else 0.dp),
            ) {
                if (page != "main") {
                    // Compact sub-page header with back arrow; Back inside Popup dismisses card via focusable.
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .clickable { page = "main" },
                            contentAlignment = Alignment.Center,
                        ) {
                            ReedIcon(R.drawable.ic_r_arrow_left, Modifier.size(20.dp), Reed.primaryText)
                        }
                        Spacer(Modifier.width(6.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = when (page) {
                                    "tags" -> t("Tags")
                                    "booklists" -> t("Add to Booklist")
                                    "categories" -> t("Categories")
                                    "status" -> t("Mark as...")
                                    else -> t("Information")
                                },
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = Reed.primaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = book.name.orEmpty(),
                                fontSize = 11.sp,
                                color = Reed.secondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    ReedDivider(Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
                }

                when (page) {
                    "main" -> {
                        val isPinned = book.key in LibraryPrefs(context).pinned()
                        val isFav = book.key in LibraryPrefs(context).favorites()
                        val isWish = BookOrgLogic.effectiveStatus(book.key, org, progressFraction) == ShelfBookStatus.WANT_TO_READ
                        val inActiveCategory = activeCategory != null && book.key in categories[activeCategory].orEmpty()
                        ActionRows(
                            buildList {
                                // Group 1: reading / selection
                                add(ActionEntry(t("Read"), R.drawable.ic_r_book_open, onClick = { onDismiss(); onRead(book.key) }))
                                add(ActionEntry(t("Select"), R.drawable.ic_r_check_list, onClick = { onDismiss(); onSelectBook(book.key) }))

                                // Group 2: info & book management (信息 + 书籍详情 merged into full detail page)
                                add(
                                    ActionEntry(
                                        t("Information"),
                                        R.drawable.ic_r_info,
                                        onClick = { onDismiss(); onOpenDetail(book.key) },
                                        dividerBefore = true,
                                    ),
                                )
                                add(ActionEntry(t("Edit information"), R.drawable.ic_r_edit, onClick = { onDismiss(); onEditMetadata(book.key) }))
                                if (book.format.equals("epub", ignoreCase = true)) {
                                    add(ActionEntry(t("Edit chapters"), R.drawable.ic_r_pen_box, onClick = { onDismiss(); onEditChapters(book.key) }))
                                }
                                add(ActionEntry(if (isPinned) t("Unpin") else t("Pin"), R.drawable.ic_r_pin, { onDismiss(); onTogglePin(book.key) }, checked = isPinned))
                                add(ActionEntry(if (isFav) t("Remove from favorites") else t("Favorite"), R.drawable.ic_r_star, { onDismiss(); onToggleFavorite(book.key) }, checked = isFav))
                                add(ActionEntry(t("Export"), R.drawable.ic_r_upload, { onDismiss(); onExportBook(book, false) }))
                                add(ActionEntry(t("Share"), R.drawable.ic_r_share, onClick = { onDismiss(); onExportBook(book, true) }))

                                // Group 3: organization & status
                                add(ActionEntry(t("Tags"), R.drawable.ic_r_hash, { page = "tags" }, chevron = true, dividerBefore = true))
                                add(ActionEntry(t("Add to Booklist"), R.drawable.ic_r_list_plus, { page = "booklists" }, chevron = true))
                                add(ActionEntry(t("Category"), R.drawable.ic_r_folder, { page = "categories" }, chevron = true))
                                add(
                                    ActionEntry(
                                        if (isWish) t("Remove from Want-to-read") else t("Add to Want-to-read"),
                                        R.drawable.ic_r_arrow_right,
                                        onClick = {
                                            orgStore.setReadingStatus(book.key, if (isWish) null else ShelfBookStatus.WANT_TO_READ)
                                            onDismiss()
                                        },
                                    ),
                                )
                                add(ActionEntry(t("Mark as..."), R.drawable.ic_r_check_circle, { page = "status" }, chevron = true))

                                // Group 4: remove / privacy / trash
                                if (inActiveCategory && activeCategory != null) {
                                    add(
                                        ActionEntry(
                                            t("Remove from current category"),
                                            R.drawable.ic_r_close,
                                            {
                                                onRemoveFromCategory(activeCategory, book.key)
                                                onDismiss()
                                            },
                                            dividerBefore = true,
                                        ),
                                    )
                                }
                                add(
                                    ActionEntry(
                                        if (book.isPrivate) t("Unmark as private") else t("Mark as private"),
                                        R.drawable.ic_r_lock,
                                        { onDismiss(); onSetPrivate(book.key, !book.isPrivate) },
                                        dividerBefore = !inActiveCategory,
                                    ),
                                )
                                add(ActionEntry(t("Move to trash"), R.drawable.ic_r_trash, { onDismiss(); onTrash(book.key) }, danger = true))
                            },
                        )
                    }

                    "status" -> {
                        val current = BookOrgLogic.effectiveStatus(book.key, org, progressFraction)
                        val hasOverride = org.statusOverrides.containsKey(book.key)
                        Column(Modifier.padding(top = 2.dp, bottom = 6.dp)) {
                            ActionRows(
                                listOf(
                                    ActionEntry(
                                        t("Auto (from progress)"),
                                        R.drawable.ic_r_refresh,
                                        { orgStore.setReadingStatus(book.key, null); onDismiss() },
                                        checked = !hasOverride,
                                    ),
                                ) + ShelfBookStatus.entries.map { st ->
                                    ActionEntry(t(st.labelKey), statusIcon(st), {
                                        orgStore.setReadingStatus(book.key, st)
                                        onDismiss()
                                    }, checked = hasOverride && current == st)
                                },
                            )
                        }
                    }

                    "tags" -> {
                        var input by remember { mutableStateOf("") }
                        val reservedTagMsg = t("Tag name is reserved")
                        val selected = org.bookTags[book.key].orEmpty().toSet()
                        val allTags = (org.bookTags.values.flatten() + selected).toSet().sorted()
                            .filterNot { BookOrgStore.isReservedTagName(it) }
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = input,
                                    onValueChange = { input = it },
                                    singleLine = true,
                                    placeholder = { Text(t("New tag name"), fontSize = 13.sp, maxLines = 1) },
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(8.dp))
                                Button(
                                    onClick = {
                                        val clean = input.trim().removePrefix("#").trim()
                                        if (clean.isNotEmpty()) {
                                            if (BookOrgStore.isReservedTagName(clean)) {
                                                Toast.makeText(context, reservedTagMsg, Toast.LENGTH_SHORT).show()
                                            } else {
                                                orgStore.setBookTags(book.key, (selected + clean).toList())
                                                input = ""
                                            }
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = Reed.primary),
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                ) { Text(t("Add"), fontSize = 14.sp) }
                            }
                            Spacer(Modifier.heightIn(min = 8.dp))
                            if (allTags.isEmpty()) {
                                Text(t("No tags yet. Create one above."), color = Reed.secondaryText, fontSize = 13.sp)
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(top = 8.dp),
                            ) {
                                allTags.forEach { tag ->
                                    val on = tag in selected
                                    ReedChip(
                                        label = tag,
                                        selected = on,
                                        icon = if (on) R.drawable.ic_r_check else R.drawable.ic_r_plus,
                                        onClick = { orgStore.toggleTagForBook(book.key, tag) },
                                    )
                                }
                            }
                            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.End) {
                                Button(
                                    onClick = onDismiss,
                                    colors = ButtonDefaults.buttonColors(containerColor = Reed.primary),
                                ) { Text(t("Done")) }
                            }
                        }
                    }

                    "booklists" -> {
                        var newList by remember { mutableStateOf("") }
                        val orderedLists = BookOrgLogic.orderedBooklists(org)
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                            orderedLists.forEach { (name, keys) ->
                                ReedListCheckRow(
                                    label = name,
                                    subtitle = t("{count} books").replace("{count}", keys.size.toString()),
                                    checked = book.key in keys,
                                    onClick = {
                                        if (book.key in keys) orgStore.removeFromBooklist(name, listOf(book.key))
                                        else orgStore.addToBooklist(name, listOf(book.key))
                                    },
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                                OutlinedTextField(
                                    value = newList,
                                    onValueChange = { newList = it },
                                    singleLine = true,
                                    placeholder = { Text(t("New booklist name"), fontSize = 13.sp, maxLines = 1) },
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(8.dp))
                                Button(
                                    onClick = {
                                        val n = newList.trim()
                                        if (n.isNotEmpty()) {
                                            orgStore.addToBooklist(n, listOf(book.key))
                                            newList = ""
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = Reed.primary),
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                ) { Text(t("Add"), fontSize = 14.sp) }
                            }
                            Spacer(Modifier.heightIn(min = 8.dp))
                        }
                    }

                    "categories" -> {
                        var newCat by remember { mutableStateOf("") }
                        val currentCats = categories.filterValues { book.key in it }.keys.toSet()
                        var draft by remember(currentCats) { mutableStateOf(currentCats) }
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                            categories.keys.forEach { cat ->
                                ReedListCheckRow(
                                    label = cat,
                                    subtitle = t("{count} books").replace("{count}", categories[cat].orEmpty().size.toString()),
                                    checked = cat in draft,
                                    onClick = { draft = if (cat in draft) draft - cat else draft + cat },
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                                OutlinedTextField(
                                    value = newCat,
                                    onValueChange = { newCat = it },
                                    singleLine = true,
                                    placeholder = { Text(t("New category name"), fontSize = 13.sp, maxLines = 1) },
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(8.dp))
                                Button(
                                    onClick = {
                                        val n = newCat.trim()
                                        if (n.isNotEmpty() && n !in draft) draft = draft + n
                                        newCat = ""
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = Reed.primary),
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                ) { Text(t("Add"), fontSize = 14.sp) }
                            }
                            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp), horizontalArrangement = Arrangement.End) {
                                Button(
                                    onClick = {
                                        val n = newCat.trim()
                                        val updated = if (n.isNotEmpty()) draft + n else draft
                                        draft = updated
                                        newCat = ""
                                        onSetCategories(book.key, updated)
                                        onDismiss()
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = Reed.primary),
                                ) { Text(t("Save")) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReedListCheckRow(label: String, subtitle: String, checked: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 15.sp, color = Reed.primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, fontSize = 12.sp, color = Reed.secondaryText, maxLines = 1)
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier.size(22.dp),
            contentAlignment = Alignment.Center,
        ) {
            ReedIcon(
                if (checked) R.drawable.ic_r_check_circle else R.drawable.ic_r_circle,
                Modifier.size(20.dp),
                if (checked) Reed.primary else Reed.secondaryText,
            )
        }
    }
}

private fun statusIcon(status: ShelfBookStatus): Int = when (status) {
    ShelfBookStatus.UNREAD -> R.drawable.ic_r_circle
    ShelfBookStatus.READING -> R.drawable.ic_r_clock
    ShelfBookStatus.PAUSED -> R.drawable.ic_r_minus
    ShelfBookStatus.FINISHED -> R.drawable.ic_r_check_circle
    ShelfBookStatus.ABANDONED -> R.drawable.ic_r_close
    ShelfBookStatus.WANT_TO_READ -> R.drawable.ic_r_arrow_right
}

internal fun formatBytesLabel(bytes: Long?): String {
    if (bytes == null || bytes <= 0) return "—"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format(Locale.US, "%.2f GB", gb)
        mb >= 1.0 -> String.format(Locale.US, "%.2f MB", mb)
        else -> String.format(Locale.US, "%.0f KB", kb)
    }
}

/** Small prompt dialog for a single text input (new category / rename / move folder). */
@Composable
fun ShelfTextInputDialog(
    title: String,
    label: String,
    initial: String = "",
    confirmLabel: String = t("Confirm"),
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var value by remember { mutableStateOf(initial) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                singleLine = true,
                label = { Text(label) },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = { onConfirm(value.trim()) }) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text(t("Cancel")) }
        },
    )
}
