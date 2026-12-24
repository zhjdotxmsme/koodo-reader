package com.koodoreader.reader.shell.mine

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.koodoreader.core.common.ShelfLogic
import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.LibraryPrefs
import com.koodoreader.reader.shell.PrivateBooksGate
import com.koodoreader.reader.shell.ShellDataHub
import com.koodoreader.reader.shell.org.BookOrgLogic
import com.koodoreader.reader.shell.org.BookOrgSnapshot
import com.koodoreader.reader.shell.org.BookOrgStore
import com.koodoreader.reader.shell.org.ShelfBookStatus
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedCard
import com.koodoreader.reader.shell.ui.ReedCover
import com.koodoreader.reader.shell.ui.ReedIcon
import com.koodoreader.reader.shell.ui.ReedMenuItem
import com.koodoreader.reader.shell.ui.ReedMoreButton
import com.koodoreader.reader.shell.ui.ReedPopupMenu
import com.koodoreader.reader.shell.ui.ReedSearchBar
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

internal const val SPECIAL_TAG_UNTAGGED = "__untagged__"
internal const val SPECIAL_TAG_STATUS_PREFIX = "__status__:"

@Composable
internal fun rememberMineHub(): ShellDataHub {
    val context = LocalContext.current
    return remember(context) { ShellDataHub.get(context.applicationContext as Application) }
}

/**
 * Merge [nextKeys] into [currentOrder] without disturbing manual ordering:
 * categories already present in [currentOrder] keep their relative positions,
 * removed categories are dropped, and brand-new categories are appended in the
 * iteration order of [nextKeys].
 */
internal fun mergeCategoryOrderPreserving(
    currentOrder: List<String>,
    nextKeys: Set<String>,
): List<String> {
    val out = ArrayList<String>(nextKeys.size)
    for (name in currentOrder) {
        if (name in nextKeys && name !in out) out.add(name)
    }
    for (name in nextKeys) {
        if (name !in out) out.add(name)
    }
    return out
}

/**
 * Replace [oldName] with [newName] inside [currentOrder] in place (same index),
 * so renaming a category never moves it to the end of the shelf order.
 */
internal fun renameCategoryInOrder(
    currentOrder: List<String>,
    oldName: String,
    newName: String,
): List<String> {
    val out = ArrayList<String>(currentOrder.size)
    for (name in currentOrder) {
        val mapped = if (name == oldName) newName else name
        if (mapped !in out) out.add(mapped)
    }
    return out
}

/**
 * Local reactive mirror of [LibraryPrefs.shelves]. Every write reads the latest
 * persisted map first, applies the caller's transform to it, persists, syncs the
 * category order in [BookOrgStore] via an order-preserving merge (never resetting
 * manual category ordering to `prefs.shelves` key order), and refreshes local state.
 *
 * A SharedPreferences listener keeps all instances on screen in sync.
 */
@Composable
internal fun rememberShelfCategories(): Pair<Map<String, List<String>>, ((Map<String, List<String>>) -> Map<String, List<String>>) -> Unit> {
    val context = LocalContext.current
    val prefs = remember(context) { LibraryPrefs(context.applicationContext) }
    val orgStore = remember(context) { BookOrgStore.get(context) }
    val shelvesState = remember { mutableStateOf(prefs.shelves()) }
    // Strong reference held in remember: SharedPreferences only holds weak refs to listeners.
    val listener = remember(prefs) {
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "shelfList") shelvesState.value = prefs.shelves()
        }
    }
    DisposableEffect(prefs) {
        val sp = context.applicationContext.getSharedPreferences("library_prefs", Context.MODE_PRIVATE)
        sp.registerOnSharedPreferenceChangeListener(listener)
        onDispose { sp.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val update: ((Map<String, List<String>>) -> Map<String, List<String>>) -> Unit = { transform ->
        val latest = prefs.shelves()
        val next = transform(latest)
        prefs.setShelves(next)
        val mergedOrder = mergeCategoryOrderPreserving(orgStore.snapshot.value.categoryOrder, next.keys)
        orgStore.setCategoryOrder(mergedOrder)
        shelvesState.value = next
    }
    return shelvesState.value to update
}

/**
 * Books visible in Mine screens: excludes trash, and only shows private books
 * when BOTH the caller's intent switch is on AND the session gate is unlocked.
 */
@Composable
internal fun mineVisibleBooks(
    books: List<BookEntity>,
    trashed: Set<String>,
    showPrivate: Boolean,
): List<BookEntity> {
    val context = LocalContext.current
    val libraryPrefs = remember(context) { LibraryPrefs(context.applicationContext) }
    val gate = remember(libraryPrefs) { PrivateBooksGate.shared(libraryPrefs) }
    var unlockedNow by remember { mutableStateOf(gate.mayShowPrivate()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, gate) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME || event == Lifecycle.Event.ON_START) {
                unlockedNow = gate.mayShowPrivate()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val allowPrivate = showPrivate && unlockedNow && gate.mayShowPrivate()
    return books.filter { it.key !in trashed && (!it.isPrivate || allowPrivate) }
}

internal fun parseSpecialStatus(tag: String): ShelfBookStatus? {
    if (!tag.startsWith(SPECIAL_TAG_STATUS_PREFIX)) return null
    return ShelfBookStatus.fromKey(tag.substring(SPECIAL_TAG_STATUS_PREFIX.length))
}

@Composable
internal fun tagFilterDisplayName(tag: String): String = when {
    tag == SPECIAL_TAG_UNTAGGED -> t("Untagged")
    parseSpecialStatus(tag) != null -> t(parseSpecialStatus(tag)!!.labelKey)
    else -> tag
}

/**
 * Single source of truth for tag / status / untagged matching so capsule counts
 * on [TagManageScreen] and the rows on [TagBooksScreen] never disagree.
 */
internal fun tagFilterPredicate(
    tag: String,
    snapshot: BookOrgSnapshot,
    fractions: Map<String, Double>,
    books: List<BookEntity>,
): (BookEntity) -> Boolean {
    if (tag == SPECIAL_TAG_UNTAGGED) {
        return { book -> snapshot.bookTags[book.key].orEmpty().isEmpty() }
    }
    parseSpecialStatus(tag)?.let { status ->
        val keys = books.filter { book ->
            BookOrgLogic.effectiveStatus(book.key, snapshot, fractions[book.key]) == status
        }.mapTo(HashSet()) { it.key }
        return { book -> book.key in keys }
    }
    val keys = BookOrgLogic.bookKeysWithTag(snapshot, tag)
    return { book -> book.key in keys }
}

/** Manual reading-status override only (`null` means automatic by progress). */
internal fun manualStatusOverride(
    statusOverrides: Map<String, String>,
    bookKey: String,
): ShelfBookStatus? = ShelfBookStatus.fromKey(statusOverrides[bookKey])

/** Stable partition putting pinned books first while preserving relative order. */
internal fun <T> pinnedFirstBy(items: List<T>, pinned: Set<String>, keyOf: (T) -> String): List<T> {
    if (pinned.isEmpty()) return items
    val top = ArrayList<T>()
    val rest = ArrayList<T>(items.size)
    for (item in items) {
        if (keyOf(item) in pinned) top.add(item) else rest.add(item)
    }
    return top + rest
}

internal enum class MineBookSort(val labelKey: String) {
    DEFAULT("Default order"),
    TITLE("Sort by title"),
    AUTHOR("Sort by author"),
    PROGRESS("Sort by progress"),
    ;

    companion object {
        fun sorted(
            list: List<BookEntity>,
            sort: MineBookSort,
            fractions: Map<String, Double>,
            pinned: Set<String> = emptySet(),
        ): List<BookEntity> {
            val base = when (sort) {
                DEFAULT -> list
                TITLE -> list.sortedBy { it.name.orEmpty().lowercase(Locale.getDefault()) }
                AUTHOR -> list.sortedWith(
                    compareBy({ it.author.orEmpty().lowercase(Locale.getDefault()) }, { it.name.orEmpty().lowercase(Locale.getDefault()) }),
                )
                PROGRESS -> list.sortedByDescending { fractions[it.key] ?: 0.0 }
            }
            return pinnedFirstBy(base, pinned) { it.key }
        }
    }
}

internal fun formatBytes(bytes: Long): String {
    val b = bytes.coerceAtLeast(0L)
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        b >= gb -> String.format(Locale.US, "%.2f GB", b / gb)
        b >= mb -> String.format(Locale.US, "%.1f MB", b / mb)
        b >= kb -> String.format(Locale.US, "%.1f KB", b / kb)
        else -> "$b B"
    }
}

@Composable
internal fun mineDurationLabel(seconds: Long): String {
    val s = seconds.coerceAtLeast(0L)
    val h = s / 3600L
    val m = (s % 3600L) / 60L
    val sec = s % 60L
    return when {
        h > 0L -> t("{hours} h {minutes} min")
            .replace("{hours}", h.toString())
            .replace("{minutes}", m.toString())
        m > 0L -> t("{minutes} min").replace("{minutes}", m.toString())
        else -> t("{seconds} s").replace("{seconds}", sec.toString())
    }
}

internal fun showMineToast(context: Context, message: String) {
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

internal fun shareMineText(context: Context, text: String, title: String, errorMessage: String) {
    runCatching {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        val chooser = Intent.createChooser(send, title)
        if (context !is Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }.onFailure {
        showMineToast(context, errorMessage)
    }
}

internal fun shareMineJsonFile(context: Context, fileName: String, json: String, title: String, errorMessage: String) {
    runCatching {
        val dir = File(context.cacheDir, "data-export").apply { mkdirs() }
        val file = File(dir, fileName)
        file.writeText(json, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, title)
        if (context !is Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }.onFailure {
        showMineToast(context, errorMessage)
    }
}

@Composable
internal fun MineTextInputDialog(
    title: String,
    initialValue: String = "",
    placeholder: String = "",
    confirmLabel: String? = null,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initialValue) }
    val confirmText = confirmLabel ?: t("Save")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Medium) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                placeholder = if (placeholder.isNotEmpty()) {
                    { Text(placeholder, color = Reed.secondaryText) }
                } else {
                    null
                },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                enabled = text.trim().isNotEmpty(),
                onClick = {
                    val value = text.trim()
                    onConfirm(value)
                    onDismiss()
                },
            ) { Text(confirmText, color = Reed.primary) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(t("Cancel")) }
        },
    )
}

@Composable
internal fun MineConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String? = null,
    danger: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val label = confirmLabel ?: t("Confirm")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Medium) },
        text = { Text(message, color = Reed.secondaryText, lineHeight = 21.sp) },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm()
                    onDismiss()
                },
            ) { Text(label, color = if (danger) Reed.danger else Reed.primary) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(t("Cancel")) }
        },
    )
}

@Composable
private fun MineStatusOptionRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 16.sp, color = Reed.primaryText, modifier = Modifier.weight(1f))
        if (selected) {
            Spacer(Modifier.width(12.dp))
            ReedIcon(R.drawable.ic_r_check, Modifier.size(20.dp), Reed.primary)
        }
    }
}

@Composable
internal fun MineStatusDialog(
    current: ShelfBookStatus?,
    allowAuto: Boolean = true,
    onDismiss: () -> Unit,
    onSelect: (ShelfBookStatus?) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Reading status"), fontWeight = FontWeight.Medium) },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (allowAuto) {
                    MineStatusOptionRow(
                        label = t("Automatic by progress"),
                        selected = current == null,
                        onClick = {
                            onSelect(null)
                            onDismiss()
                        },
                    )
                }
                ShelfBookStatus.entries.forEach { status ->
                    MineStatusOptionRow(
                        label = t(status.labelKey),
                        selected = current == status,
                        onClick = {
                            onSelect(status)
                            onDismiss()
                        },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(t("Cancel")) }
        },
    )
}

@Composable
internal fun MineBookPickerDialog(
    title: String,
    books: List<BookEntity>,
    initiallySelected: Set<String> = emptySet(),
    confirmLabel: String? = null,
    onDismiss: () -> Unit,
    onConfirm: (List<String>) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selected by remember(title) { mutableStateOf(initiallySelected) }
    val confirmText = confirmLabel ?: t("Add")
    val q = query.trim()
    val filtered = books.filter {
        q.isEmpty() || it.name.orEmpty().contains(q, ignoreCase = true) ||
            it.author.orEmpty().contains(q, ignoreCase = true)
    }
    val allFilteredSelected = filtered.isNotEmpty() && filtered.all { it.key in selected }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Medium, fontSize = 19.sp) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                ReedSearchBar(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = t("Search books"),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = t("Selected {count}").replace("{count}", selected.size.toString()),
                        fontSize = 13.sp,
                        color = Reed.secondaryText,
                        modifier = Modifier.weight(1f),
                    )
                    if (filtered.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                selected = if (allFilteredSelected) {
                                    selected - filtered.map { it.key }.toSet()
                                } else {
                                    selected + filtered.map { it.key }
                                }
                            },
                        ) {
                            Text(
                                text = if (allFilteredSelected) t("Clear selection") else t("Select all"),
                                fontSize = 13.sp,
                            )
                        }
                    }
                }
                if (filtered.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(t("No books to add"), color = Reed.secondaryText, fontSize = 14.sp)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 300.dp),
                    ) {
                        items(filtered, key = { it.key }) { book ->
                            val checked = book.key in selected
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        selected = if (checked) selected - book.key else selected + book.key
                                    }
                                    .padding(horizontal = 4.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ReedCover(book, Modifier.width(34.dp).aspectRatio(5f / 7f))
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = book.name.orEmpty().ifBlank { book.key },
                                        fontSize = 14.sp,
                                        color = Reed.primaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (!book.author.isNullOrBlank()) {
                                        Text(
                                            text = book.author.orEmpty(),
                                            fontSize = 12.sp,
                                            color = Reed.secondaryText,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                ReedIcon(
                                    resId = if (checked) R.drawable.ic_r_check_circle else R.drawable.ic_r_circle,
                                    modifier = Modifier.size(22.dp),
                                    tint = if (checked) Reed.primary else Reed.secondaryText,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = selected.isNotEmpty(),
                onClick = {
                    onConfirm(books.map { it.key }.filter { it in selected })
                    onDismiss()
                },
            ) { Text(confirmText, color = if (selected.isNotEmpty()) Reed.primary else Reed.secondaryText) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(t("Cancel")) }
        },
    )
}

/** Manage which categories a single book belongs to (writes LibraryPrefs.shelves). */
@Composable
internal fun MineBookCategoriesDialog(book: BookEntity, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val orgStore = remember(context) { BookOrgStore.get(context) }
    val snapshot by orgStore.snapshot.collectAsStateWithLifecycle()
    val (shelves, updateShelves) = rememberShelfCategories()
    var newCategoryName by remember { mutableStateOf("") }
    val orderedNames = BookOrgLogic.orderedCategoryNames(shelves, snapshot, includeEmpty = true).map { it.first }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Categories"), fontWeight = FontWeight.Medium) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 250.dp)) {
                    items(orderedNames, key = { it }) { name ->
                        val checked = book.key in shelves[name].orEmpty()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    updateShelves { current ->
                                        if (checked) {
                                            ShelfLogic.removeBooks(current, name, listOf(book.key)).shelves
                                        } else {
                                            ShelfLogic.addBooks(current, name, listOf(book.key)).shelves
                                        }
                                    }
                                }
                                .padding(vertical = 9.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ReedIcon(R.drawable.ic_r_folder, Modifier.size(20.dp), Reed.secondaryText)
                            Spacer(Modifier.width(10.dp))
                            Text(name, fontSize = 15.sp, color = Reed.primaryText, modifier = Modifier.weight(1f))
                            ReedIcon(
                                resId = if (checked) R.drawable.ic_r_check_circle else R.drawable.ic_r_circle,
                                modifier = Modifier.size(20.dp),
                                tint = if (checked) Reed.primary else Reed.secondaryText,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = newCategoryName,
                        onValueChange = { newCategoryName = it },
                        singleLine = true,
                        placeholder = { Text(t("New category"), fontSize = 13.sp) },
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        enabled = newCategoryName.trim().isNotEmpty(),
                        onClick = {
                            val name = newCategoryName.trim()
                            updateShelves { current -> ShelfLogic.addBooks(current, name, listOf(book.key)).shelves }
                            newCategoryName = ""
                        },
                    ) { Text(t("Add"), fontSize = 13.sp) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(t("Done")) }
        },
    )
}

/** Manage which booklists a single book belongs to. */
@Composable
internal fun MineBookBooklistsDialog(book: BookEntity, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val orgStore = remember(context) { BookOrgStore.get(context) }
    val snapshot by orgStore.snapshot.collectAsStateWithLifecycle()
    var newListName by remember { mutableStateOf("") }
    val lists = BookOrgLogic.orderedBooklists(snapshot)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Booklists"), fontWeight = FontWeight.Medium) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                if (lists.isEmpty()) {
                    Text(
                        text = t("No booklists yet"),
                        fontSize = 14.sp,
                        color = Reed.secondaryText,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                } else {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 250.dp)) {
                        items(lists, key = { it.first }) { (name, keys) ->
                            val checked = book.key in keys
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        if (checked) orgStore.removeFromBooklist(name, listOf(book.key))
                                        else orgStore.addToBooklist(name, listOf(book.key))
                                    }
                                    .padding(vertical = 9.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ReedIcon(R.drawable.ic_r_bookmark, Modifier.size(20.dp), Reed.secondaryText)
                                Spacer(Modifier.width(10.dp))
                                Text(name, fontSize = 15.sp, color = Reed.primaryText, modifier = Modifier.weight(1f))
                                ReedIcon(
                                    resId = if (checked) R.drawable.ic_r_check_circle else R.drawable.ic_r_circle,
                                    modifier = Modifier.size(20.dp),
                                    tint = if (checked) Reed.primary else Reed.secondaryText,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = newListName,
                        onValueChange = { newListName = it },
                        singleLine = true,
                        placeholder = { Text(t("New booklist"), fontSize = 13.sp) },
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        enabled = newListName.trim().isNotEmpty(),
                        onClick = {
                            orgStore.addToBooklist(newListName.trim(), listOf(book.key))
                            newListName = ""
                        },
                    ) { Text(t("Add"), fontSize = 13.sp) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(t("Done")) }
        },
    )
}

@Composable
internal fun MineBookRow(
    book: BookEntity,
    fraction: Double,
    tags: List<String>,
    statusLabel: String?,
    onClick: () -> Unit,
    onOpenRead: () -> Unit,
    onOpenDetail: () -> Unit,
    removeLabel: String? = null,
    onRemoveFromCurrent: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    onPinChanged: ((Boolean) -> Unit)? = null,
    pinTick: Int = 0,
) {
    val context = LocalContext.current
    val orgStore = remember(context) { BookOrgStore.get(context) }
    val libraryPrefs = remember(context) { LibraryPrefs(context) }
    var menuOpen by remember { mutableStateOf(false) }
    var statusDialogOpen by remember { mutableStateOf(false) }
    var categoryDialogOpen by remember { mutableStateOf(false) }
    var booklistDialogOpen by remember { mutableStateOf(false) }
    var isPinned by remember(book.key, pinTick) { mutableStateOf(book.key in libraryPrefs.pinned()) }

    ReedCard(modifier = modifier, onClick = onClick) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReedCover(book, Modifier.width(56.dp).aspectRatio(5f / 7f), cornerDp = 6)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = book.name.orEmpty().ifBlank { book.key },
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = Reed.primaryText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = book.author?.takeIf { it.isNotBlank() } ?: t("Unknown author"),
                    fontSize = 13.sp,
                    color = Reed.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val progressText = "${(fraction.coerceIn(0.0, 1.0) * 100).roundToInt()}%"
                val meta = listOfNotNull(statusLabel, progressText).joinToString(" · ")
                Text(
                    text = meta,
                    fontSize = 12.sp,
                    color = Reed.secondaryText,
                    maxLines = 1,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (tags.isNotEmpty()) {
                    Text(
                        text = tags.take(3).joinToString("  ") { "#$it" },
                        fontSize = 11.sp,
                        color = Reed.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
            Box {
                ReedMoreButton(onClick = { menuOpen = true })
                ReedPopupMenu(
                    expanded = menuOpen,
                    onDismiss = { menuOpen = false },
                    alignEnd = true,
                    anchorTopOffsetDp = 36,
                    items = listOf(
                        ReedMenuItem(
                            label = t("Start reading"),
                            onClick = onOpenRead,
                            icon = R.drawable.ic_r_book_open,
                        ),
                        ReedMenuItem(
                            label = t("Book details"),
                            onClick = onOpenDetail,
                            icon = R.drawable.ic_r_info,
                        ),
                        ReedMenuItem(
                            label = if (isPinned) t("Unpin") else t("Pin to top"),
                            onClick = {
                                val currentPinned = libraryPrefs.pinned()
                                val next = if (book.key in currentPinned) {
                                    currentPinned - book.key
                                } else {
                                    currentPinned + book.key
                                }
                                libraryPrefs.setPinned(next)
                                val nowPinned = book.key in next
                                isPinned = nowPinned
                                onPinChanged?.invoke(nowPinned)
                            },
                            icon = R.drawable.ic_r_pin,
                            checked = isPinned,
                        ),
                        ReedMenuItem(
                            label = t("Mark as..."),
                            onClick = { statusDialogOpen = true },
                            icon = R.drawable.ic_r_check_circle,
                        ),
                        ReedMenuItem(
                            label = t("Add to category"),
                            onClick = { categoryDialogOpen = true },
                            icon = R.drawable.ic_r_folder,
                        ),
                        ReedMenuItem(
                            label = t("Add to booklist"),
                            onClick = { booklistDialogOpen = true },
                            icon = R.drawable.ic_r_bookmark,
                        ),
                    ) + if (removeLabel != null && onRemoveFromCurrent != null) {
                        listOf(
                            ReedMenuItem(
                                label = removeLabel,
                                onClick = onRemoveFromCurrent,
                                icon = R.drawable.ic_r_minus,
                                danger = true,
                                dividerBefore = true,
                            ),
                        )
                    } else {
                        emptyList()
                    },
                )
            }
        }
    }

    if (statusDialogOpen) {
        val snap = orgStore.snapshot.collectAsStateWithLifecycle().value
        MineStatusDialog(
            current = manualStatusOverride(snap.statusOverrides, book.key),
            onDismiss = { statusDialogOpen = false },
            onSelect = { status -> orgStore.setReadingStatus(book.key, status) },
        )
    }
    if (categoryDialogOpen) {
        MineBookCategoriesDialog(book = book, onDismiss = { categoryDialogOpen = false })
    }
    if (booklistDialogOpen) {
        MineBookBooklistsDialog(book = book, onDismiss = { booklistDialogOpen = false })
    }
}

@Composable
internal fun MineChoiceDialog(
    title: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Medium) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                options.forEachIndexed { index, label ->
                    MineStatusOptionRow(
                        label = label,
                        selected = index == selectedIndex,
                        onClick = {
                            onSelect(index)
                            onDismiss()
                        },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(t("Cancel")) }
        },
    )
}

@Composable
internal fun MineEmptyState(
    title: String,
    subtitle: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 28.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        ReedIcon(R.drawable.ic_r_book_open, Modifier.size(44.dp), Reed.secondaryText.copy(alpha = 0.65f))
        Spacer(Modifier.height(12.dp))
        Text(
            text = title,
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            color = Reed.primaryText,
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                fontSize = 13.sp,
                color = Reed.secondaryText,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        if (actionLabel != null && onAction != null) {
            TextButton(onClick = onAction, modifier = Modifier.padding(top = 10.dp)) {
                Text(actionLabel, color = Reed.primary)
            }
        }
    }
}
