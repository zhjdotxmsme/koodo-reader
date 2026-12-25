package com.koodoreader.reader.shell.mine

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.AppThemeMode
import com.koodoreader.reader.shell.I18nState
import com.koodoreader.reader.shell.LibraryPrefs
import com.koodoreader.reader.shell.LocalI18n
import com.koodoreader.reader.shell.ShelfOrganizeSignal
import com.koodoreader.reader.shell.ShellAppearancePrefs
import com.koodoreader.reader.shell.ShellNav
import com.koodoreader.reader.shell.ShellTab
import com.koodoreader.reader.shell.SyncPrefs
import com.koodoreader.reader.shell.darkThemeOf
import com.koodoreader.reader.shell.languageLabel
import com.koodoreader.reader.shell.org.BookOrgStore
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedCard
import com.koodoreader.reader.shell.ui.ReedChevron
import com.koodoreader.reader.shell.ui.ReedHeader
import com.koodoreader.reader.shell.ui.ReedIcon
import com.koodoreader.reader.shell.ui.ReedIconButton
import com.koodoreader.reader.shell.ui.ReedMenuItem
import com.koodoreader.reader.shell.ui.ReedMoreButton
import com.koodoreader.reader.shell.ui.ReedPopupMenu
import com.koodoreader.reader.shell.ui.ReedRow
import com.koodoreader.reader.shell.ui.ReedSearchBar
import com.koodoreader.reader.shell.ui.ReedSection
import com.koodoreader.reader.shell.ui.ReedSheet
import com.koodoreader.reader.shell.ui.ReedSheetHeader

private data class MineEntryItem(
    val title: String,
    val icon: Int,
    val action: () -> Unit,
    val value: String? = null,
    val subtitle: String? = null,
)

private data class MineEntryGroup(
    val title: String,
    val items: List<MineEntryItem>,
)

@Composable
fun ReedenMineScreen(
    onNavigate: (String) -> Unit,
    onSwitchTab: (ShellTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val orgStore = remember(context) { BookOrgStore.get(context) }
    val snapshot by orgStore.snapshot.collectAsStateWithLifecycle()
    val hub = rememberMineHub()
    val annotations by hub.annotations.collectAsStateWithLifecycle()

    val appearancePrefs = remember(context) { ShellAppearancePrefs(context) }
    DisposableEffect(appearancePrefs) {
        onDispose { appearancePrefs.close() }
    }
    val appMode by appearancePrefs.appThemeModeFlow.collectAsStateWithLifecycle()
    val isDarkNow = appMode.darkThemeOf(isSystemInDarkTheme())
    val palette by appearancePrefs.accentPaletteFlow.collectAsStateWithLifecycle()

    val i18n = LocalI18n.current
    val language by i18n.language.collectAsState()

    var moreOpen by remember { mutableStateOf(false) }
    var nicknameOpen by remember { mutableStateOf(false) }
    var nicknameDraft by remember(snapshot.nickname) { mutableStateOf(snapshot.nickname) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    val appModeLabel = when (appMode) {
        AppThemeMode.SYSTEM -> t("Follow OS")
        AppThemeMode.LIGHT -> t("Light mode")
        AppThemeMode.DARK -> t("Night mode")
    }

    val groups = listOf(
        MineEntryGroup(
            title = t("Data Management"),
            items = listOf(
                MineEntryItem(t("Cloud Drive & Online Library"), R.drawable.ic_r_cloud, { onNavigate(ShellNav.BACKUP) }),
                MineEntryItem(t("Tag Management"), R.drawable.ic_r_tag, { onNavigate(ShellNav.TAG_MANAGE) }),
                MineEntryItem(t("Category Management"), R.drawable.ic_r_folder, { onNavigate(ShellNav.CATEGORY_MANAGE) }),
                MineEntryItem(t("Wordbook Management"), R.drawable.ic_r_bookmark, { onNavigate(ShellNav.WORDBOOK) }),
                MineEntryItem(t("Booklist Management"), R.drawable.ic_r_bookmark, { onNavigate(ShellNav.BOOKLIST_MANAGE) }),
                MineEntryItem(t("My Reading"), R.drawable.ic_r_book_open, { onNavigate(ShellNav.MY_READING) }),
                MineEntryItem(t("My Reviews"), R.drawable.ic_r_quote, { onNavigate(ShellNav.REVIEW_LIST) }),
                MineEntryItem(t("Author Management"), R.drawable.ic_r_user, { onNavigate(ShellNav.AUTHOR_MANAGE) }),
            ),
        ),
        MineEntryGroup(
            title = t("Tools"),
            items = listOf(
                MineEntryItem(t("TTS settings"), R.drawable.ic_r_headphones, { onNavigate(ShellNav.TTS) }),
                MineEntryItem(t("Translation engine"), R.drawable.ic_r_languages, { onNavigate(ShellNav.TRANSLATE) }),
                MineEntryItem(t("Dictionary Management"), R.drawable.ic_r_book, { onNavigate(ShellNav.DICTIONARY) }),
            ),
        ),
        MineEntryGroup(
            title = t("Appearance"),
            items = listOf(
                MineEntryItem(t("App appearance"), R.drawable.ic_r_moon, { onNavigate(ShellNav.APPEARANCE) }, value = appModeLabel),
                MineEntryItem(t("Theme Colors"), R.drawable.ic_r_palette, { onNavigate(ShellNav.THEME_PALETTE) }, value = t(palette.labelKey)),
                MineEntryItem(t("Reader theme"), R.drawable.ic_r_image, { onNavigate(ShellNav.APPEARANCE) }),
                MineEntryItem(t("Reading layout settings"), R.drawable.ic_r_font, { onNavigate(ShellNav.READING) }),
            ),
        ),
        MineEntryGroup(
            title = t("Resources"),
            items = listOf(
                MineEntryItem(
                    t("Library organizer"),
                    R.drawable.ic_r_layers,
                    {
                        ShelfOrganizeSignal.request()
                        onSwitchTab(ShellTab.LIBRARY)
                    },
                    subtitle = t("Batch organize tags and categories on the bookshelf"),
                ),
                MineEntryItem(t("Reading settings"), R.drawable.ic_r_sliders, { onNavigate(ShellNav.READING) }),
                MineEntryItem(t("Font Management"), R.drawable.ic_r_type, { onNavigate(ShellNav.FONT_MANAGE) }),
                MineEntryItem(t("Storage Management"), R.drawable.ic_r_storage, { onNavigate(ShellNav.STORAGE_MANAGE) }),
            ),
        ),
        MineEntryGroup(
            title = t("Others"),
            items = listOf(
                MineEntryItem(t("More settings"), R.drawable.ic_r_settings, { onNavigate(ShellNav.SETTINGS) }),
                MineEntryItem(t("Privacy & Security"), R.drawable.ic_r_lock, { onNavigate(ShellNav.PRIVACY) }),
                MineEntryItem(t("Help Center"), R.drawable.ic_r_help, { onNavigate(ShellNav.HELP) }),
                MineEntryItem(t("About"), R.drawable.ic_r_info, { onNavigate(ShellNav.ABOUT) }),
            ),
        ),
    )

    val searchEntries = mutableListOf<Triple<String, String, () -> Unit>>()
    groups.forEach { group ->
        group.items.forEach { item ->
            searchEntries.add(Triple(item.title, group.title, item.action))
        }
    }
    val trashEntryTitle = t("Trash")
    val dataGroupTitle = t("Data Management")
    val logsEntryTitle = t("Logs")
    val helpGroupTitle = t("Help Center")
    val languageEntryTitle = t("Language")
    val generalGroupTitle = t("General")
    searchEntries.add(Triple(trashEntryTitle, dataGroupTitle, { onNavigate(ShellNav.TRASH) }))
    searchEntries.add(Triple(logsEntryTitle, helpGroupTitle, { onNavigate(ShellNav.LOGS) }))
    val cycleLangAction: () -> Unit = {
        val current = language
        val idx = I18nState.CHOICES.indexOf(current)
        val next = I18nState.CHOICES[((if (idx < 0) 0 else idx) + 1) % I18nState.CHOICES.size]
        i18n.setLanguage(next)
        LibraryPrefs(context).language = next
        com.koodoreader.reader.zhconvert.ZhConvertBridge.setReaderLanguage(next)
    }
    searchEntries.add(Triple(languageEntryTitle, generalGroupTitle, cycleLangAction))

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Reed.pageBg)
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp),
    ) {
        ReedHeader(
            title = t("Mine"),
            actions = {
                ReedIconButton(
                    resId = R.drawable.ic_r_search,
                    onClick = {
                        searchQuery = ""
                        searchOpen = true
                    },
                )
                Box {
                    ReedMoreButton(circle = true, onClick = { moreOpen = true })
                    ReedPopupMenu(
                        expanded = moreOpen,
                        onDismiss = { moreOpen = false },
                        alignEnd = true,
                        anchorTopOffsetDp = 44,
                        items = listOf(
                            ReedMenuItem(
                                label = t("App appearance"),
                                onClick = { onNavigate(ShellNav.APPEARANCE) },
                                icon = R.drawable.ic_r_palette,
                            ),
                            ReedMenuItem(
                                label = t("Toggle dark mode"),
                                onClick = {
                                    appearancePrefs.appThemeMode =
                                        if (isDarkNow) AppThemeMode.LIGHT else AppThemeMode.DARK
                                },
                                icon = R.drawable.ic_r_moon,
                            ),
                            ReedMenuItem(
                                label = t("Language"),
                                onClick = {
                                    val idx = I18nState.CHOICES.indexOf(language)
                                    val next = I18nState.CHOICES[((if (idx < 0) 0 else idx) + 1) % I18nState.CHOICES.size]
                                    i18n.setLanguage(next)
                                    LibraryPrefs(context).language = next
                                    com.koodoreader.reader.zhconvert.ZhConvertBridge.setReaderLanguage(next)
                                },
                                icon = R.drawable.ic_r_languages,
                                trailing = languageLabel(language),
                            ),
                            ReedMenuItem(
                                label = t("About"),
                                onClick = { onNavigate(ShellNav.ABOUT) },
                                icon = R.drawable.ic_r_info,
                            ),
                        ),
                    )
                }
            },
        )

        // Avatar + nickname
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    nicknameDraft = snapshot.nickname
                    nicknameOpen = true
                }
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                ReedIcon(R.drawable.ic_r_user, Modifier.size(27.dp), Reed.primaryText)
            }
            Spacer(Modifier.width(14.dp))
            Text(
                text = snapshot.nickname,
                fontSize = 20.sp,
                fontWeight = FontWeight.Medium,
                color = Reed.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            ReedChevron()
        }

        // Two half-width cards: sync + notes (the sync card itself navigates to
        // backup/cloud settings and shows the current target — no duplicate
        // full-width sync banner above it).
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val syncKind = SyncPrefs(context).kind
            val syncTargetLabel = when (syncKind) {
                SyncPrefs.TargetKind.LOCAL -> t("Local snapshot")
                SyncPrefs.TargetKind.WEBDAV -> "WebDAV"
                SyncPrefs.TargetKind.S3 -> "S3"
            }
            Surface(
                onClick = { onNavigate(ShellNav.BACKUP) },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, Reed.cardBorder),
                color = Reed.cardBg,
                shadowElevation = 0.dp,
                tonalElevation = 0.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ReedIcon(R.drawable.ic_r_sync, Modifier.size(22.dp), Reed.primaryText)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(t("Sync"), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Reed.primaryText)
                        Text(
                            text = syncTargetLabel,
                            fontSize = 12.sp,
                            color = Reed.secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 3.dp),
                        )
                    }
                }
            }
            Surface(
                onClick = { onSwitchTab(ShellTab.NOTES) },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, Reed.cardBorder),
                color = Reed.cardBg,
                shadowElevation = 0.dp,
                tonalElevation = 0.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ReedIcon(R.drawable.ic_r_note, Modifier.size(22.dp), Reed.primaryText)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(t("Note"), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Reed.primaryText)
                        Text(
                            text = t("{count} items").replace("{count}", annotations.size.toString()),
                            fontSize = 12.sp,
                            color = Reed.secondaryText,
                            maxLines = 1,
                            modifier = Modifier.padding(top = 3.dp),
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            groups.forEach { group ->
                ReedSection(
                    title = group.title,
                    modifier = Modifier.padding(horizontal = 16.dp),
                ) {
                    group.items.forEach { item ->
                        ReedRow(
                            title = item.title,
                            subtitle = item.subtitle,
                            icon = item.icon,
                            value = item.value,
                            onClick = item.action,
                        )
                    }
                }
            }
        }
    }

    if (nicknameOpen) {
        AlertDialog(
            onDismissRequest = { nicknameOpen = false },
            title = { Text(t("Edit nickname"), fontWeight = FontWeight.Medium) },
            text = {
                OutlinedTextField(
                    value = nicknameDraft,
                    onValueChange = { nicknameDraft = it.take(24) },
                    singleLine = true,
                    label = { Text(t("Nickname")) },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        orgStore.setNickname(nicknameDraft)
                        nicknameOpen = false
                    },
                ) { Text(t("Save"), color = Reed.primary) }
            },
            dismissButton = {
                TextButton(onClick = { nicknameOpen = false }) { Text(t("Cancel")) }
            },
        )
    }

    if (searchOpen) {
        ReedSheet(onDismiss = { searchOpen = false }) {
            ReedSheetHeader(
                title = t("Search settings"),
                subtitle = t("Search all entries on this page"),
            )
            Box(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
                ReedSearchBar(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = t("Search settings"),
                )
            }
            val q = searchQuery.trim()
            val matches = searchEntries.filter { (title, group, _) ->
                q.isEmpty() || title.contains(q, ignoreCase = true) || group.contains(q, ignoreCase = true)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
            ) {
                if (matches.isEmpty()) {
                    Text(
                        text = t("No matching settings"),
                        color = Reed.secondaryText,
                        fontSize = 14.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp),
                    )
                } else {
                    ReedCard {
                        matches.forEach { (title, group, action) ->
                            ReedRow(
                                title = title,
                                subtitle = group,
                                onClick = {
                                    searchOpen = false
                                    action()
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
