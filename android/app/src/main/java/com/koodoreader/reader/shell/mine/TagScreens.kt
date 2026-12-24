package com.koodoreader.reader.shell.mine

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.LibraryPrefs
import com.koodoreader.reader.shell.org.BookOrgLogic
import com.koodoreader.reader.shell.org.BookOrgSnapshot
import com.koodoreader.reader.shell.org.BookOrgStore
import com.koodoreader.reader.shell.org.ShelfBookStatus
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedBackBar
import com.koodoreader.reader.shell.ui.ReedCard
import com.koodoreader.reader.shell.ui.ReedChip
import com.koodoreader.reader.shell.ui.ReedIconButton
import com.koodoreader.reader.shell.ui.ReedMenuItem
import com.koodoreader.reader.shell.ui.ReedMoreButton
import com.koodoreader.reader.shell.ui.ReedPopupMenu
import com.koodoreader.reader.shell.ui.ReedRow
import com.koodoreader.reader.shell.ui.ReedSearchBar
import com.koodoreader.reader.shell.ui.ReedSheet
import com.koodoreader.reader.shell.ui.ReedSheetHeader
import com.koodoreader.reader.shell.ui.ReedSheetScrollContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private data class SystemTagCapsule(
    val label: String,
    val paramTag: String,
    val icon: Int,
    val count: Int,
)

internal data class ImportedTagData(
    val bookTags: Map<String, List<String>>,
    val tagNames: List<String>,
    val tagGroups: Map<String, List<String>>,
)

private fun jsonStringList(value: Any?): List<String> = when (value) {
    is JSONArray -> List(value.length()) { i -> value.optString(i, "") }.filter { it.isNotBlank() }
    is String -> value.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }
    else -> emptyList()
}

internal fun parseImportedTags(raw: String): ImportedTagData {
    val trimmed = raw.trim()
    val bookTags = LinkedHashMap<String, List<String>>()
    val tagNames = LinkedHashSet<String>()
    val tagGroups = LinkedHashMap<String, List<String>>()
    if (trimmed.isEmpty()) return ImportedTagData(bookTags, emptyList(), tagGroups)

    if (trimmed.startsWith("{")) {
        val obj = JSONObject(trimmed)
        obj.optJSONArray("tagOrder")?.let { arr ->
            jsonStringList(arr).forEach { tagNames.add(it.trim().removePrefix("#")) }
        }
        obj.optJSONArray("tags")?.let { arr ->
            jsonStringList(arr).forEach { tagNames.add(it.trim().removePrefix("#")) }
        }
        val btObj = obj.optJSONObject("bookTags")
        if (btObj != null) {
            btObj.keys().forEach { key ->
                val tags = jsonStringList(btObj.opt(key)).map { it.trim().removePrefix("#") }.filter { it.isNotEmpty() }.distinct()
                if (key.isNotBlank() && tags.isNotEmpty()) {
                    bookTags[key] = tags
                    tagNames.addAll(tags)
                }
            }
        } else if (!obj.has("tags") && !obj.has("tagOrder")) {
            obj.keys().forEach { key ->
                val tags = jsonStringList(obj.opt(key)).map { it.trim().removePrefix("#") }.filter { it.isNotEmpty() }.distinct()
                if (key.isNotBlank() && tags.isNotEmpty()) {
                    bookTags[key] = tags
                    tagNames.addAll(tags)
                }
            }
        }
        val tgObj = obj.optJSONObject("tagGroups")
        tgObj?.keys()?.forEach { group ->
            val tags = jsonStringList(tgObj.opt(group)).map { it.trim().removePrefix("#") }.filter { it.isNotEmpty() }.distinct()
            if (group.isNotBlank()) tagGroups[group] = tags
        }
        return ImportedTagData(bookTags, tagNames.filter { it.isNotBlank() }, tagGroups)
    }

    if (trimmed.startsWith("[")) {
        val arr = JSONArray(trimmed)
        for (i in 0 until arr.length()) {
            val tag = arr.optString(i, "").trim().removePrefix("#")
            if (tag.isNotEmpty()) tagNames.add(tag)
        }
        return ImportedTagData(bookTags, tagNames.toList(), tagGroups)
    }

    val lines = trimmed.split(Regex("[\\r\\n,，、]+"))
        .map { it.trim().removePrefix("#") }
        .filter { it.isNotEmpty() }
        .distinct()
    return ImportedTagData(bookTags, lines, tagGroups)
}

private fun buildTagsExportJson(snapshot: BookOrgSnapshot): String {
    val root = JSONObject()
    val bt = JSONObject()
    snapshot.bookTags.forEach { (k, v) -> bt.put(k, JSONArray(v)) }
    root.put("bookTags", bt)
    val tg = JSONObject()
    snapshot.tagGroups.forEach { (k, v) -> tg.put(k, JSONArray(v)) }
    root.put("tagGroups", tg)
    root.put("tagOrder", JSONArray(snapshot.tagOrder))
    return root.toString(2)
}

internal fun normalizeTagNameInput(raw: String): String =
    raw.filter { !it.isISOControl() }.trim().removePrefix("#").trim()

internal fun isReservedTagName(name: String): Boolean = BookOrgStore.isReservedTagName(name)

internal enum class TagNameIssue { NONE, EMPTY, RESERVED, DUPLICATE }

/** Pure validation for creating or renaming a user tag. */
internal fun tagNameIssue(
    rawName: String,
    existingNames: Collection<String>,
    currentName: String? = null,
): TagNameIssue {
    val clean = normalizeTagNameInput(rawName)
    if (clean.isEmpty()) return TagNameIssue.EMPTY
    if (isReservedTagName(clean)) return TagNameIssue.RESERVED
    if (clean != currentName && clean in existingNames) return TagNameIssue.DUPLICATE
    return TagNameIssue.NONE
}

internal data class TagImportPlan(
    val bookTags: Map<String, List<String>>,
    val tagNames: List<String>,
    val tagGroups: Map<String, List<String>>,
    val skippedCount: Int,
) {
    val hasAnything: Boolean
        get() = bookTags.isNotEmpty() || tagNames.isNotEmpty() || tagGroups.isNotEmpty()
}

/**
 * Drops orphan bookKeys (not in the library), strips reserved pseudo-tag names,
 * and counts skipped orphan entries.
 */
internal fun buildTagImportPlan(
    bookTags: Map<String, List<String>>,
    tagNames: List<String>,
    tagGroups: Map<String, List<String>>,
    existingBookKeys: Set<String>,
): TagImportPlan {
    val existing = HashSet(existingBookKeys)
    val validBookTags = LinkedHashMap<String, List<String>>()
    var skipped = 0
    for ((rawKey, rawTags) in bookTags) {
        val key = rawKey.trim()
        val cleanTags = BookOrgLogic.normalizedTags(rawTags.map { normalizeTagNameInput(it) })
            .filterNot { isReservedTagName(it) }
        if (key.isEmpty() || key !in existing) {
            skipped++
            continue
        }
        if (cleanTags.isNotEmpty()) validBookTags[key] = cleanTags
    }
    val cleanTagNames = BookOrgLogic.normalizedTags(tagNames.map { normalizeTagNameInput(it) })
        .filterNot { isReservedTagName(it) }
    val cleanGroups = LinkedHashMap<String, List<String>>()
    for ((rawGroup, rawTags) in tagGroups) {
        val group = rawGroup.trim()
        if (group.isEmpty()) continue
        cleanGroups[group] = BookOrgLogic.normalizedTags(rawTags.map { normalizeTagNameInput(it) })
            .filterNot { isReservedTagName(it) }
    }
    return TagImportPlan(validBookTags, cleanTagNames, cleanGroups, skipped)
}

internal fun renameTagEverywhere(orgStore: BookOrgStore, old: String, rawNew: String): TagNameIssue {
    val snap = orgStore.snapshot.value
    val existing = (snap.bookTags.values.flatten() + snap.tagOrder).toSet()
    val issue = tagNameIssue(rawNew, existing, currentName = old)
    if (issue != TagNameIssue.NONE) return issue
    val new = normalizeTagNameInput(rawNew)
    if (new == old) return TagNameIssue.NONE
    val groups = snap.tagGroups
    orgStore.renameTag(old, new)
    for ((groupName, members) in groups) {
        if (old in members) orgStore.createTagGroup(groupName, members.map { if (it == old) new else it })
    }
    return TagNameIssue.NONE
}

private fun mergeTagsInto(orgStore: BookOrgStore, sources: Collection<String>, rawTarget: String): Boolean {
    val target = normalizeTagNameInput(rawTarget)
    if (target.isEmpty() || isReservedTagName(target)) return false
    orgStore.createTag(target)
    for (old in sources.distinct()) {
        if (old == target) continue
        val snap = orgStore.snapshot.value
        val bookKeys = BookOrgLogic.bookKeysWithTag(snap, old)
        orgStore.addTagToBooks(bookKeys, target)
        for ((groupName, members) in snap.tagGroups) {
            if (old in members) {
                orgStore.createTagGroup(groupName, (members - old) + target)
            }
        }
        orgStore.deleteTag(old)
    }
    return true
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagManageScreen(
    onBack: () -> Unit,
    onOpenTagBooks: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val orgStore = remember(context) { BookOrgStore.get(context) }
    val s by orgStore.snapshot.collectAsStateWithLifecycle()
    val hub = rememberMineHub()
    val books by hub.books.collectAsStateWithLifecycle()
    val fractions by hub.progressFractions.collectAsStateWithLifecycle()
    val libraryPrefs = remember(context) { LibraryPrefs(context) }
    val scope = rememberCoroutineScope()

    val visibleBooks = mineVisibleBooks(books, libraryPrefs.trashed(), libraryPrefs.showPrivate)
    val allUserTags = BookOrgLogic.sortedUserTags(s)
    // Counts on capsules use the exact same visible book set and predicate as TagBooksScreen.
    val visibleTagCounts: Map<String, Int> = allUserTags.associate { (name, _) ->
        name to visibleBooks.count(tagFilterPredicate(name, s, fractions, visibleBooks))
    }

    var query by remember { mutableStateOf("") }
    var sortMode by remember { mutableStateOf(0) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var moreOpen by remember { mutableStateOf(false) }
    var multiSelect by remember { mutableStateOf(false) }
    var selectedTags by remember { mutableStateOf<Set<String>>(emptySet()) }
    var groupFilter by remember { mutableStateOf<String?>(null) }

    var createTagOpen by remember { mutableStateOf(false) }
    var createGroupOpen by remember { mutableStateOf(false) }
    var manageGroupsOpen by remember { mutableStateOf(false) }
    var importOpen by remember { mutableStateOf(false) }
    var tagActionTarget by remember { mutableStateOf<String?>(null) }
    var renameTagTarget by remember { mutableStateOf<String?>(null) }
    var mergeSources by remember { mutableStateOf<List<String>?>(null) }
    var deleteTagsConfirm by remember { mutableStateOf<List<String>?>(null) }
    var bookPickerTag by remember { mutableStateOf<String?>(null) }
    var pendingExportJson by remember { mutableStateOf("") }

    val exportSuccessMsg = t("Tags exported successfully")
    val exportFailedMsg = t("Export failed")
    val noTagsToShareMsg = t("No tags to share yet")
    val shareTagsHeader = t("Tags")
    val tagShareLineTemplate = t("{tag}: {count} books")
    val duplicateGroupMsg = t("A group with this name already exists")
    val tagExistsMsg = t("A tag with this name already exists")
    val tagReservedMsg = t("Tag name is reserved")

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        val stream = context.contentResolver.openOutputStream(uri) ?: return@runCatching false
                        stream.use { it.write(pendingExportJson.toByteArray(Charsets.UTF_8)) }
                        true
                    }.getOrDefault(false)
                }
                showMineToast(context, if (ok) exportSuccessMsg else exportFailedMsg)
            }
        }
    }

    BackHandler(enabled = multiSelect) {
        multiSelect = false
        selectedTags = emptySet()
    }

    LaunchedEffect(s.tagGroups, groupFilter) {
        if (groupFilter != null && groupFilter !in s.tagGroups) groupFilter = null
    }

    val statusTagParams = listOf(
        Triple(SPECIAL_TAG_STATUS_PREFIX + ShelfBookStatus.UNREAD.key, t(ShelfBookStatus.UNREAD.labelKey), R.drawable.ic_r_circle),
        Triple(SPECIAL_TAG_UNTAGGED, t("Untagged"), R.drawable.ic_r_hash),
        Triple(SPECIAL_TAG_STATUS_PREFIX + ShelfBookStatus.READING.key, t(ShelfBookStatus.READING.labelKey), R.drawable.ic_r_clock),
        Triple(SPECIAL_TAG_STATUS_PREFIX + ShelfBookStatus.FINISHED.key, t(ShelfBookStatus.FINISHED.labelKey), R.drawable.ic_r_check_circle),
        Triple(SPECIAL_TAG_STATUS_PREFIX + ShelfBookStatus.PAUSED.key, t(ShelfBookStatus.PAUSED.labelKey), R.drawable.ic_r_pause),
        Triple(SPECIAL_TAG_STATUS_PREFIX + ShelfBookStatus.WANT_TO_READ.key, t("Want to read list"), R.drawable.ic_r_bookmark),
    )
    val systemCapsules = statusTagParams.map { (param, label, icon) ->
        val pred = tagFilterPredicate(param, s, fractions, visibleBooks)
        SystemTagCapsule(
            label = label,
            paramTag = param,
            icon = icon,
            count = visibleBooks.count(pred),
        )
    }

    val q = query.trim()
    val effectiveGroup = groupFilter?.takeIf { s.tagGroups.containsKey(it) }
    val filteredSystem = systemCapsules.filter { q.isEmpty() || it.label.contains(q, ignoreCase = true) }
    val filteredUserTags = allUserTags
        .map { (name, _) -> name to (visibleTagCounts[name] ?: 0) }
        .filter { (name, _) ->
            (effectiveGroup == null || name in s.tagGroups[effectiveGroup].orEmpty()) &&
                (q.isEmpty() || name.contains(q, ignoreCase = true))
        }
        .let { list ->
            when (sortMode) {
                1 -> list.sortedByDescending { it.second }
                2 -> list.sortedBy { it.first.lowercase() }
                else -> list
            }
        }

    val totalCapsuleCount = systemCapsules.size + allUserTags.size

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Reed.pageBg),
    ) {
        ReedBackBar(title = t("Tags"), onBack = onBack) {
            ReedIconButton(resId = R.drawable.ic_r_plus, onClick = { createTagOpen = true })
            Box {
                ReedMoreButton(circle = true, onClick = { moreOpen = true })
                ReedPopupMenu(
                    expanded = moreOpen,
                    onDismiss = { moreOpen = false },
                    alignEnd = true,
                    anchorTopOffsetDp = 44,
                    items = listOf(
                        ReedMenuItem(
                            label = t("Select"),
                            onClick = {
                                multiSelect = true
                                selectedTags = emptySet()
                            },
                            icon = R.drawable.ic_r_check_list,
                        ),
                        ReedMenuItem(
                            label = t("New tag"),
                            onClick = { createTagOpen = true },
                            icon = R.drawable.ic_r_copy_plus,
                            dividerBefore = true,
                        ),
                        ReedMenuItem(
                            label = t("New group"),
                            onClick = { createGroupOpen = true },
                            icon = R.drawable.ic_r_folder_plus,
                        ),
                        ReedMenuItem(
                            label = t("Manage groups"),
                            onClick = { manageGroupsOpen = true },
                            icon = R.drawable.ic_r_folder,
                        ),
                        ReedMenuItem(
                            label = t("Share tags"),
                            onClick = {
                                if (allUserTags.isEmpty()) {
                                    showMineToast(context, noTagsToShareMsg)
                                } else {
                                    val text = buildString {
                                        appendLine(shareTagsHeader)
                                        allUserTags.forEach { (name, count) ->
                                            appendLine(
                                                tagShareLineTemplate
                                                    .replace("{tag}", name)
                                                    .replace("{count}", count.toString()),
                                            )
                                        }
                                    }
                                    shareMineText(context, text, shareTagsHeader, exportFailedMsg)
                                }
                            },
                            icon = R.drawable.ic_r_share,
                            dividerBefore = true,
                        ),
                        ReedMenuItem(
                            label = t("Export tags"),
                            onClick = {
                                pendingExportJson = buildTagsExportJson(s)
                                exportLauncher.launch("koodo-tags.json")
                            },
                            icon = R.drawable.ic_r_upload,
                        ),
                        ReedMenuItem(
                            label = t("Import tags"),
                            onClick = { importOpen = true },
                            icon = R.drawable.ic_r_download,
                        ),
                        ReedMenuItem(
                            label = t("New tags on top"),
                            onClick = { orgStore.setNewTagOnTop(!s.newTagOnTop) },
                            checked = s.newTagOnTop,
                            dividerBefore = true,
                        ),
                    ),
                )
            }
        }

        if (multiSelect) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = t("Selected {count}").replace("{count}", selectedTags.size.toString()),
                    fontSize = 14.sp,
                    color = Reed.secondaryText,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        val visibleNames = filteredUserTags.map { it.first }
                        selectedTags = if (visibleNames.isNotEmpty() && visibleNames.all { it in selectedTags }) {
                            emptySet()
                        } else {
                            visibleNames.toSet()
                        }
                    },
                ) { Text(t("Select all"), fontSize = 13.sp) }
                TextButton(
                    onClick = {
                        multiSelect = false
                        selectedTags = emptySet()
                    },
                ) { Text(t("Cancel"), fontSize = 13.sp) }
            }
        }

        if (s.tagGroups.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ReedChip(
                    label = t("All"),
                    selected = effectiveGroup == null,
                    onClick = { groupFilter = null },
                )
                s.tagGroups.keys.forEach { groupName ->
                    ReedChip(
                        label = groupName,
                        selected = effectiveGroup == groupName,
                        onClick = { groupFilter = if (effectiveGroup == groupName) null else groupName },
                        capsuleBorder = true,
                    )
                }
            }
        }

        ReedSearchBar(
            value = query,
            onValueChange = { query = it },
            placeholder = t("Search among {count} tags").replace("{count}", totalCapsuleCount.toString()),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            trailing = {
                Box {
                    ReedIconButton(
                        resId = R.drawable.ic_r_sliders,
                        onClick = { sortMenuOpen = true },
                        iconSize = 20.dp,
                    )
                    ReedPopupMenu(
                        expanded = sortMenuOpen,
                        onDismiss = { sortMenuOpen = false },
                        alignEnd = true,
                        anchorTopOffsetDp = 38,
                        items = listOf(
                            ReedMenuItem(
                                label = t("Default tag order"),
                                onClick = { sortMode = 0 },
                                checked = sortMode == 0,
                            ),
                            ReedMenuItem(
                                label = t("Sort by count"),
                                onClick = { sortMode = 1 },
                                checked = sortMode == 1,
                            ),
                            ReedMenuItem(
                                label = t("Sort by name"),
                                onClick = { sortMode = 2 },
                                checked = sortMode == 2,
                            ),
                        ),
                    )
                }
            },
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            if (filteredSystem.isEmpty() && filteredUserTags.isEmpty()) {
                MineEmptyState(
                    title = t("No matching tags"),
                    subtitle = t("Try a different keyword"),
                )
            } else {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    filteredSystem.forEach { capsule ->
                        ReedChip(
                            label = capsule.label,
                            selected = false,
                            onClick = {
                                if (!multiSelect) {
                                    onOpenTagBooks(capsule.paramTag)
                                }
                            },
                            icon = capsule.icon,
                            trailingText = capsule.count.toString(),
                            capsuleBorder = true,
                        )
                    }
                    filteredUserTags.forEach { (name, count) ->
                        ReedChip(
                            label = name,
                            selected = multiSelect && name in selectedTags,
                            onClick = {
                                if (multiSelect) {
                                    selectedTags = if (name in selectedTags) selectedTags - name else selectedTags + name
                                } else {
                                    onOpenTagBooks(name)
                                }
                            },
                            icon = R.drawable.ic_r_tag,
                            trailingText = count.toString(),
                            capsuleBorder = true,
                            onLongClick = {
                                if (multiSelect) {
                                    selectedTags = if (name in selectedTags) selectedTags - name else selectedTags + name
                                } else {
                                    tagActionTarget = name
                                }
                            },
                        )
                    }
                }
            }

            if (allUserTags.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = t("No custom tags yet"),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = Reed.primaryText,
                    )
                    Text(
                        text = t("Tap + in the top right to create your first tag, or long-press a tag to manage it"),
                        fontSize = 13.sp,
                        color = Reed.secondaryText,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    Button(
                        onClick = { createTagOpen = true },
                        modifier = Modifier.padding(top = 14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Reed.primary,
                            contentColor = androidx.compose.material3.MaterialTheme.colorScheme.onPrimary,
                        ),
                    ) {
                        Text(t("Create tag"))
                    }
                }
            } else {
                Text(
                    text = t("Tap a tag to view books; long-press to rename, link books, or merge"),
                    fontSize = 12.sp,
                    color = Reed.secondaryText,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
                )
            }
        }

        if (multiSelect) {
            Surface(
                color = Reed.cardBg,
                border = BorderStroke(1.dp, Reed.cardBorder),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = { mergeSources = selectedTags.toList() },
                        enabled = selectedTags.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = t("Merge into..."),
                            fontSize = 14.sp,
                            color = if (selectedTags.isNotEmpty()) Reed.primary else Reed.secondaryText,
                        )
                    }
                    TextButton(
                        onClick = { deleteTagsConfirm = selectedTags.toList() },
                        enabled = selectedTags.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = t("Delete tags"),
                            fontSize = 14.sp,
                            color = if (selectedTags.isNotEmpty()) Reed.danger else Reed.secondaryText,
                        )
                    }
                    TextButton(
                        onClick = {
                            multiSelect = false
                            selectedTags = emptySet()
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text(t("Cancel"), fontSize = 14.sp, color = Reed.primaryText) }
                }
            }
        }
    }

    // ── Dialogs & sheets ────────────────────────────────────────────────────

    if (createTagOpen) {
        MineTextInputDialog(
            title = t("New tag"),
            placeholder = t("Tag name"),
            confirmLabel = t("Create"),
            onDismiss = { createTagOpen = false },
            onConfirm = { rawName ->
                when (tagNameIssue(rawName, emptyList())) {
                    TagNameIssue.RESERVED -> showMineToast(context, tagReservedMsg)
                    TagNameIssue.NONE -> orgStore.createTag(normalizeTagNameInput(rawName))
                    else -> Unit
                }
            },
        )
    }

    if (createGroupOpen) {
        TagGroupEditDialog(
            initialName = "",
            initialMembers = emptyList(),
            allTags = allUserTags.map { it.first },
            onDismiss = { createGroupOpen = false },
            onSave = { oldName, newName, members ->
                if (newName in s.tagGroups && newName != oldName) {
                    showMineToast(context, duplicateGroupMsg)
                    false
                } else {
                    if (oldName != null && oldName != newName) orgStore.renameTagGroup(oldName, newName)
                    orgStore.createTagGroup(newName, members)
                    true
                }
            },
        )
    }

    if (manageGroupsOpen) {
        TagGroupManageSheet(
            orgStore = orgStore,
            activeGroup = effectiveGroup,
            onSelectGroup = { groupFilter = it },
            onDismiss = { manageGroupsOpen = false },
        )
    }

    if (importOpen) {
        TagImportDialog(
            orgStore = orgStore,
            existingBookKeys = remember(books) { books.map { it.key }.toSet() },
            onDismiss = { importOpen = false },
        )
    }

    tagActionTarget?.let { target ->
        ReedSheet(onDismiss = { tagActionTarget = null }) {
            val count = visibleTagCounts[target] ?: 0
            ReedSheetHeader(
                title = target,
                subtitle = t("{count} books").replace("{count}", count.toString()),
            )
            ReedSheetScrollContent {
                ReedCard {
                    ReedRow(
                        title = t("View books"),
                        icon = R.drawable.ic_r_book_open,
                        onClick = {
                            tagActionTarget = null
                            onOpenTagBooks(target)
                        },
                    )
                    ReedRow(
                        title = t("Rename"),
                        icon = R.drawable.ic_r_edit,
                        onClick = {
                            tagActionTarget = null
                            renameTagTarget = target
                        },
                    )
                    ReedRow(
                        title = t("Link books"),
                        icon = R.drawable.ic_r_book,
                        onClick = {
                            tagActionTarget = null
                            bookPickerTag = target
                        },
                    )
                    ReedRow(
                        title = t("Merge into another tag"),
                        icon = R.drawable.ic_r_copy,
                        onClick = {
                            tagActionTarget = null
                            mergeSources = listOf(target)
                        },
                    )
                    ReedRow(
                        title = t("Delete tag"),
                        icon = R.drawable.ic_r_trash,
                        onClick = {
                            tagActionTarget = null
                            deleteTagsConfirm = listOf(target)
                        },
                    )
                }
            }
        }
    }

    renameTagTarget?.let { target ->
        MineTextInputDialog(
            title = t("Rename tag"),
            initialValue = target,
            placeholder = t("Tag name"),
            confirmLabel = t("Rename"),
            onDismiss = { renameTagTarget = null },
            onConfirm = { newName ->
                when (renameTagEverywhere(orgStore, target, newName)) {
                    TagNameIssue.DUPLICATE -> showMineToast(context, tagExistsMsg)
                    TagNameIssue.RESERVED -> showMineToast(context, tagReservedMsg)
                    else -> Unit
                }
            },
        )
    }

    mergeSources?.let { sources ->
        TagMergeDialog(
            sources = sources,
            candidateTargets = allUserTags.map { it.first }.filter { it !in sources },
            onDismiss = { mergeSources = null },
            onMerge = { target ->
                val clean = normalizeTagNameInput(target)
                if (isReservedTagName(clean)) {
                    showMineToast(context, tagReservedMsg)
                } else if (mergeTagsInto(orgStore, sources, clean)) {
                    selectedTags = emptySet()
                    multiSelect = false
                }
            },
        )
    }

    deleteTagsConfirm?.let { targets ->
        MineConfirmDialog(
            title = t("Delete tags"),
            message = t("This removes the selected tags from all books. Books themselves are not deleted."),
            confirmLabel = t("Delete"),
            danger = true,
            onDismiss = { deleteTagsConfirm = null },
            onConfirm = {
                targets.forEach { orgStore.deleteTag(it) }
                selectedTags = emptySet()
                multiSelect = false
            },
        )
    }

    bookPickerTag?.let { target ->
        val existing = BookOrgLogic.bookKeysWithTag(s, target)
        val candidateKeys = visibleBooks.map { it.key }.toSet()
        MineBookPickerDialog(
            title = t("Link books to {tag}").replace("{tag}", target),
            books = visibleBooks,
            initiallySelected = existing,
            confirmLabel = t("Save"),
            onDismiss = { bookPickerTag = null },
            onConfirm = { chosen ->
                val chosenSet = chosen.toSet()
                val toAdd = chosenSet - existing
                val toRemove = (existing intersect candidateKeys) - chosenSet
                orgStore.addTagToBooks(toAdd, target)
                orgStore.removeTagFromBooks(toRemove, target)
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagGroupEditDialog(
    initialName: String,
    initialMembers: List<String>,
    allTags: List<String>,
    onDismiss: () -> Unit,
    onSave: (oldName: String?, newName: String, members: List<String>) -> Boolean,
) {
    var name by remember { mutableStateOf(initialName) }
    var members by remember { mutableStateOf(initialMembers.toSet()) }
    val title = if (initialName.isEmpty()) t("New group") else t("Edit group")
    val saveLabel = if (initialName.isEmpty()) t("Create") else t("Save")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Medium) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    placeholder = { Text(t("Group name")) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = t("Tags in this group"),
                    fontSize = 13.sp,
                    color = Reed.secondaryText,
                    modifier = Modifier.padding(top = 12.dp, bottom = 8.dp),
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 200.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        allTags.forEach { tag ->
                            ReedChip(
                                label = tag,
                                selected = tag in members,
                                onClick = {
                                    members = if (tag in members) members - tag else members + tag
                                },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.trim().isNotEmpty(),
                onClick = {
                    if (onSave(initialName.ifEmpty { null }, name.trim(), members.toList())) {
                        onDismiss()
                    }
                },
            ) { Text(saveLabel, color = Reed.primary) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(t("Cancel")) }
        },
    )
}

@Composable
private fun TagGroupManageSheet(
    orgStore: BookOrgStore,
    activeGroup: String?,
    onSelectGroup: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val s by orgStore.snapshot.collectAsStateWithLifecycle()
    var editTarget by remember { mutableStateOf<String?>(null) }
    var editNewOpen by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<String?>(null) }
    val allTags = BookOrgLogic.sortedUserTags(s).map { it.first }
    val duplicateGroupMsg = t("A group with this name already exists")

    ReedSheet(onDismiss = onDismiss) {
        ReedSheetHeader(
            title = t("Tag groups"),
            subtitle = t("Groups help filter tags in Tag Management"),
        )
        ReedSheetScrollContent {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ReedChip(
                    label = t("All"),
                    selected = activeGroup == null,
                    onClick = {
                        onSelectGroup(null)
                        onDismiss()
                    },
                    capsuleBorder = true,
                )
            }
            if (s.tagGroups.isEmpty()) {
                Text(
                    text = t("No tag groups yet"),
                    fontSize = 14.sp,
                    color = Reed.secondaryText,
                    modifier = Modifier.padding(vertical = 16.dp),
                )
            }
            s.tagGroups.forEach { (groupName, members) ->
                ReedCard {
                    Column(Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = groupName,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium,
                                color = Reed.primaryText,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    onSelectGroup(if (activeGroup == groupName) null else groupName)
                                    onDismiss()
                                },
                            ) { Text(if (activeGroup == groupName) t("Show all") else t("Filter by group"), fontSize = 13.sp) }
                        }
                        Text(
                            text = if (members.isEmpty()) t("Empty group") else members.joinToString(" · "),
                            fontSize = 13.sp,
                            color = Reed.secondaryText,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                        Row(modifier = Modifier.padding(top = 6.dp)) {
                            TextButton(onClick = { editTarget = groupName }) { Text(t("Edit"), fontSize = 13.sp) }
                            TextButton(onClick = { deleteTarget = groupName }) {
                                Text(t("Delete"), fontSize = 13.sp, color = Reed.danger)
                            }
                        }
                    }
                }
            }
            OutlinedButton(
                onClick = { editNewOpen = true },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(t("New group")) }
        }
    }

    if (editNewOpen) {
        TagGroupEditDialog(
            initialName = "",
            initialMembers = emptyList(),
            allTags = allTags,
            onDismiss = { editNewOpen = false },
            onSave = { _, newName, members ->
                if (newName in s.tagGroups) {
                    showMineToast(context, duplicateGroupMsg)
                    false
                } else {
                    orgStore.createTagGroup(newName, members)
                    true
                }
            },
        )
    }

    editTarget?.let { oldName ->
        val initial = s.tagGroups[oldName].orEmpty()
        TagGroupEditDialog(
            initialName = oldName,
            initialMembers = initial,
            allTags = (allTags + initial).distinct(),
            onDismiss = { editTarget = null },
            onSave = { _, newName, members ->
                if (newName != oldName && newName in s.tagGroups) {
                    showMineToast(context, duplicateGroupMsg)
                    false
                } else {
                    orgStore.createTagGroup(newName, members)
                    if (newName != oldName) orgStore.deleteTagGroup(oldName)
                    true
                }
            },
        )
    }

    deleteTarget?.let { target ->
        MineConfirmDialog(
            title = t("Delete group"),
            message = t("Only the group is removed. Tags and books are kept."),
            confirmLabel = t("Delete"),
            danger = true,
            onDismiss = { deleteTarget = null },
            onConfirm = {
                orgStore.deleteTagGroup(target)
                if (activeGroup == target) onSelectGroup(null)
            },
        )
    }
}

private sealed interface TagImportDialogResult {
    data class Ok(val count: Int, val skipped: Int) : TagImportDialogResult
    data class OnlySkipped(val skipped: Int) : TagImportDialogResult
    data object Nothing : TagImportDialogResult
    data object ParseError : TagImportDialogResult
    data object StoreError : TagImportDialogResult
}

@Composable
private fun TagImportDialog(
    orgStore: BookOrgStore,
    existingBookKeys: Set<String>,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var raw by remember { mutableStateOf("") }
    var importing by remember { mutableStateOf(false) }

    val importOkTemplate = t("Imported {count} tag entries")
    val skippedTemplate = t("Skipped {count} invalid book entries")
    val nothingMsg = t("No tags found to import")
    val fileLoadedMsg = t("File content loaded")
    val fileReadFailedMsg = t("Could not read file")
    val parseFailedMsg = t("Could not parse import content")
    val saveFailedMsg = t("Save failed")

    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val text = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    }.getOrNull()
                }
                if (text != null) {
                    raw = text
                    showMineToast(context, fileLoadedMsg)
                } else {
                    showMineToast(context, fileReadFailedMsg)
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!importing) onDismiss() },
        title = { Text(t("Import tags"), fontWeight = FontWeight.Medium) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    text = t("Paste exported JSON, a JSON array of tag names, or one tag per line"),
                    fontSize = 13.sp,
                    color = Reed.secondaryText,
                    lineHeight = 19.sp,
                )
                OutlinedTextField(
                    value = raw,
                    onValueChange = { raw = it },
                    minLines = 4,
                    maxLines = 8,
                    placeholder = { Text("{\"bookTags\":{\"bookKey\":[\"tag\"]}}", fontSize = 12.sp) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                )
                TextButton(
                    onClick = { fileLauncher.launch(arrayOf("*/*")) },
                    enabled = !importing,
                    modifier = Modifier.padding(top = 4.dp),
                ) { Text(t("Load from file"), fontSize = 13.sp) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = raw.isNotBlank() && !importing,
                onClick = {
                    if (importing) return@TextButton
                    importing = true
                    val input = raw
                    scope.launch {
                        val result: TagImportDialogResult = withContext(Dispatchers.IO) {
                            val parsed = runCatching { parseImportedTags(input) }
                                .getOrElse { return@withContext TagImportDialogResult.ParseError }
                            val plan = buildTagImportPlan(
                                bookTags = parsed.bookTags,
                                tagNames = parsed.tagNames,
                                tagGroups = parsed.tagGroups,
                                existingBookKeys = existingBookKeys,
                            )
                            if (!plan.hasAnything) {
                                if (plan.skippedCount > 0) {
                                    TagImportDialogResult.OnlySkipped(plan.skippedCount)
                                } else {
                                    TagImportDialogResult.Nothing
                                }
                            } else {
                                runCatching {
                                    val added = orgStore.importTagsBatch(plan.bookTags, plan.tagNames, plan.tagGroups)
                                    val displayCount = if (plan.bookTags.isEmpty()) plan.tagNames.size else added
                                    TagImportDialogResult.Ok(count = displayCount, skipped = plan.skippedCount)
                                }.getOrElse { TagImportDialogResult.StoreError }
                            }
                        }
                        importing = false
                        when (result) {
                            is TagImportDialogResult.Ok -> {
                                val base = importOkTemplate.replace("{count}", result.count.toString())
                                val msg = if (result.skipped > 0) {
                                    base + "; " + skippedTemplate.replace("{count}", result.skipped.toString())
                                } else {
                                    base
                                }
                                showMineToast(context, msg)
                                onDismiss()
                            }
                            is TagImportDialogResult.OnlySkipped -> {
                                showMineToast(context, skippedTemplate.replace("{count}", result.skipped.toString()))
                                onDismiss()
                            }
                            TagImportDialogResult.Nothing -> showMineToast(context, nothingMsg)
                            TagImportDialogResult.ParseError -> showMineToast(context, parseFailedMsg)
                            TagImportDialogResult.StoreError -> showMineToast(context, saveFailedMsg)
                        }
                    }
                },
            ) { Text(t("Import tags"), color = Reed.primary) }
        },
        dismissButton = {
            TextButton(onClick = { if (!importing) onDismiss() }, enabled = !importing) { Text(t("Cancel")) }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagMergeDialog(
    sources: List<String>,
    candidateTargets: List<String>,
    onDismiss: () -> Unit,
    onMerge: (String) -> Unit,
) {
    var target by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Merge tags"), fontWeight = FontWeight.Medium) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    text = t("Merging {tags} into the target tag. Books keep the target tag and source tags are removed.")
                        .replace("{tags}", sources.joinToString(", ")),
                    fontSize = 13.sp,
                    color = Reed.secondaryText,
                    lineHeight = 19.sp,
                )
                OutlinedTextField(
                    value = target,
                    onValueChange = { target = it },
                    singleLine = true,
                    placeholder = { Text(t("Target tag name")) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                )
                if (candidateTargets.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 150.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(top = 10.dp),
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            candidateTargets.take(40).forEach { name ->
                                ReedChip(
                                    label = name,
                                    selected = target == name,
                                    onClick = { target = name },
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = target.trim().isNotEmpty(),
                onClick = {
                    onMerge(target)
                    onDismiss()
                },
            ) { Text(t("Merge"), color = Reed.primary) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(t("Cancel")) }
        },
    )
}

// ── Books filtered by one tag / status / untagged ───────────────────────────

@Composable
fun TagBooksScreen(
    tag: String,
    onBack: () -> Unit,
    onOpenBook: (String) -> Unit,
    onOpenBookDetail: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val orgStore = remember(context) { BookOrgStore.get(context) }
    val s by orgStore.snapshot.collectAsStateWithLifecycle()
    val hub = rememberMineHub()
    val books by hub.books.collectAsStateWithLifecycle()
    val fractions by hub.progressFractions.collectAsStateWithLifecycle()
    val libraryPrefs = remember(context) { LibraryPrefs(context) }

    val title = tagFilterDisplayName(tag)
    val visibleBooks = mineVisibleBooks(books, libraryPrefs.trashed(), libraryPrefs.showPrivate)
    val predicate = tagFilterPredicate(tag, s, fractions, visibleBooks)
    val matched = visibleBooks.filter(predicate)

    var query by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf(MineBookSort.DEFAULT) }
    var sortDialogOpen by remember { mutableStateOf(false) }
    var moreOpen by remember { mutableStateOf(false) }
    var addBooksOpen by remember { mutableStateOf(false) }
    var batchTagOpen by remember { mutableStateOf(false) }
    var batchStatusOpen by remember { mutableStateOf(false) }
    var clearStatusConfirmOpen by remember { mutableStateOf(false) }
    var removeAllConfirmOpen by remember { mutableStateOf(false) }
    var pinTick by remember { mutableIntStateOf(0) }

    val specialStatus = parseSpecialStatus(tag)
    val q = query.trim()
    val pinnedKeys = remember(libraryPrefs, pinTick) { libraryPrefs.pinned() }
    val displayed = MineBookSort.sorted(
        list = matched.filter { book ->
            q.isEmpty() || book.name.orEmpty().contains(q, ignoreCase = true) ||
                book.author.orEmpty().contains(q, ignoreCase = true)
        },
        sort = sort,
        fractions = fractions,
        pinned = pinnedKeys,
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Reed.pageBg),
    ) {
        ReedBackBar(title = title, onBack = onBack) {
            ReedIconButton(
                resId = R.drawable.ic_r_search,
                onClick = {
                    showSearch = !showSearch
                    if (!showSearch) query = ""
                },
            )
            ReedIconButton(
                resId = R.drawable.ic_r_plus,
                onClick = {
                    if (tag == SPECIAL_TAG_UNTAGGED) batchTagOpen = true else addBooksOpen = true
                },
            )
            Box {
                ReedMoreButton(circle = true, onClick = { moreOpen = true })
                val menuItems = mutableListOf<ReedMenuItem>()
                if (tag == SPECIAL_TAG_UNTAGGED) {
                    menuItems.add(
                        ReedMenuItem(
                            label = t("Tag untagged books"),
                            onClick = { batchTagOpen = true },
                            icon = R.drawable.ic_r_tag,
                        ),
                    )
                } else {
                    menuItems.add(
                        ReedMenuItem(
                            label = t("Add books"),
                            onClick = { addBooksOpen = true },
                            icon = R.drawable.ic_r_plus,
                        ),
                    )
                    menuItems.add(
                        ReedMenuItem(
                            label = t("Add tags to listed books"),
                            onClick = { batchTagOpen = true },
                            icon = R.drawable.ic_r_tag,
                        ),
                    )
                }
                menuItems.add(
                    ReedMenuItem(
                        label = t("Set status for listed books"),
                        onClick = { batchStatusOpen = true },
                        icon = R.drawable.ic_r_check_circle,
                    ),
                )
                if (specialStatus != null) {
                    menuItems.add(
                        ReedMenuItem(
                            label = t("Reset status to automatic"),
                            onClick = { clearStatusConfirmOpen = true },
                            icon = R.drawable.ic_r_refresh,
                        ),
                    )
                }
                menuItems.add(
                    ReedMenuItem(
                        label = t("Sort by"),
                        onClick = { sortDialogOpen = true },
                        icon = R.drawable.ic_r_sort,
                    ),
                )
                if (specialStatus == null && tag != SPECIAL_TAG_UNTAGGED) {
                    menuItems.add(
                        ReedMenuItem(
                            label = t("Remove tag from listed books"),
                            onClick = { removeAllConfirmOpen = true },
                            icon = R.drawable.ic_r_minus,
                            danger = true,
                            enabled = displayed.isNotEmpty(),
                            dividerBefore = true,
                        ),
                    )
                }
                ReedPopupMenu(
                    expanded = moreOpen,
                    onDismiss = { moreOpen = false },
                    alignEnd = true,
                    anchorTopOffsetDp = 44,
                    items = menuItems,
                )
            }
        }

        if (showSearch) {
            ReedSearchBar(
                value = query,
                onValueChange = { query = it },
                placeholder = t("Search books"),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }

        Text(
            text = t("{count} books").replace("{count}", displayed.size.toString()),
            fontSize = 13.sp,
            color = Reed.secondaryText,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
        )

        if (displayed.isEmpty()) {
            MineEmptyState(
                title = if (q.isNotEmpty()) t("No matching books") else t("No books here yet"),
                subtitle = if (tag == SPECIAL_TAG_UNTAGGED) t("All your books already have tags") else null,
                actionLabel = when {
                    q.isNotEmpty() -> t("Clear search")
                    tag == SPECIAL_TAG_UNTAGGED -> null
                    else -> t("Add books")
                },
                onAction = when {
                    q.isNotEmpty() -> ({ query = "" })
                    tag != SPECIAL_TAG_UNTAGGED -> ({ addBooksOpen = true })
                    else -> null
                },
                modifier = Modifier.weight(1f),
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(displayed, key = { it.key }) { book ->
                    val fraction = fractions[book.key] ?: 0.0
                    val statusLabel = t(BookOrgLogic.effectiveStatus(book.key, s, fraction).labelKey)
                    MineBookRow(
                        book = book,
                        fraction = fraction,
                        tags = s.bookTags[book.key].orEmpty(),
                        statusLabel = statusLabel,
                        onClick = { onOpenBookDetail(book.key) },
                        onOpenRead = { onOpenBook(book.key) },
                        onOpenDetail = { onOpenBookDetail(book.key) },
                        removeLabel = if (specialStatus == null && tag != SPECIAL_TAG_UNTAGGED) t("Remove from this tag") else null,
                        onRemoveFromCurrent = if (specialStatus == null && tag != SPECIAL_TAG_UNTAGGED) {
                            ({ orgStore.removeTagFromBooks(listOf(book.key), tag) })
                        } else {
                            null
                        },
                        onPinChanged = { pinTick++ },
                        pinTick = pinTick,
                    )
                }
            }
        }
    }

    if (addBooksOpen) {
        val candidates = when {
            tag == SPECIAL_TAG_UNTAGGED -> emptyList()
            specialStatus != null -> visibleBooks.filter { !predicate(it) }
            else -> visibleBooks.filter { book -> tag !in s.bookTags[book.key].orEmpty() }
        }
        MineBookPickerDialog(
            title = t("Add books"),
            books = candidates,
            confirmLabel = t("Add"),
            onDismiss = { addBooksOpen = false },
            onConfirm = { keys ->
                if (specialStatus != null) {
                    orgStore.setReadingStatusForBooks(keys, specialStatus)
                } else {
                    orgStore.addTagToBooks(keys, tag)
                }
            },
        )
    }

    if (batchTagOpen) {
        val tagReservedMsg = t("Tag name is reserved")
        BatchTagDialog(
            existingTags = BookOrgLogic.sortedUserTags(s).map { it.first },
            bookCount = displayed.size,
            onDismiss = { batchTagOpen = false },
            onConfirm = { tagName ->
                val clean = normalizeTagNameInput(tagName)
                if (isReservedTagName(clean)) {
                    showMineToast(context, tagReservedMsg)
                } else if (clean.isNotEmpty()) {
                    orgStore.addTagToBooks(displayed.map { it.key }, clean)
                }
            },
        )
    }

    if (batchStatusOpen) {
        MineStatusDialog(
            current = null,
            allowAuto = true,
            onDismiss = { batchStatusOpen = false },
            onSelect = { status ->
                orgStore.setReadingStatusForBooks(displayed.map { it.key }, status)
            },
        )
    }

    if (sortDialogOpen) {
        MineChoiceDialog(
            title = t("Sort by"),
            options = MineBookSort.entries.map { t(it.labelKey) },
            selectedIndex = sort.ordinal,
            onSelect = { index -> sort = MineBookSort.entries[index] },
            onDismiss = { sortDialogOpen = false },
        )
    }

    if (clearStatusConfirmOpen) {
        MineConfirmDialog(
            title = t("Reset status to automatic"),
            message = t("Status overrides for the listed books will be cleared and derived from reading progress."),
            confirmLabel = t("Confirm"),
            onDismiss = { clearStatusConfirmOpen = false },
            onConfirm = {
                orgStore.setReadingStatusForBooks(displayed.map { it.key }, null)
            },
        )
    }

    if (removeAllConfirmOpen) {
        MineConfirmDialog(
            title = t("Remove tag from listed books"),
            message = t("Remove {tag} from {count} books? Books themselves are not deleted.")
                .replace("{tag}", tag)
                .replace("{count}", displayed.size.toString()),
            confirmLabel = t("Remove"),
            danger = true,
            onDismiss = { removeAllConfirmOpen = false },
            onConfirm = {
                orgStore.removeTagFromBooks(displayed.map { it.key }, tag)
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BatchTagDialog(
    existingTags: List<String>,
    bookCount: Int,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var tagName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = t("Add tag to {count} books").replace("{count}", bookCount.toString()),
                fontWeight = FontWeight.Medium,
                fontSize = 19.sp,
            )
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = tagName,
                    onValueChange = { tagName = it },
                    singleLine = true,
                    placeholder = { Text(t("Tag name")) },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (existingTags.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 170.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(top = 12.dp),
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            existingTags.take(40).forEach { tag ->
                                ReedChip(
                                    label = tag,
                                    selected = tagName.trim().removePrefix("#") == tag,
                                    onClick = { tagName = tag },
                                    capsuleBorder = true,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = tagName.trim().isNotEmpty(),
                onClick = {
                    onConfirm(tagName.trim())
                    onDismiss()
                },
            ) { Text(t("Confirm"), color = Reed.primary) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(t("Cancel")) }
        },
    )
}
