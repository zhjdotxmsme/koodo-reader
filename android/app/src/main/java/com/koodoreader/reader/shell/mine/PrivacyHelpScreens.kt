package com.koodoreader.reader.shell.mine

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.LibraryPrefs
import com.koodoreader.reader.shell.PrivateBooksGate
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedBackBar
import com.koodoreader.reader.shell.ui.ReedCard
import com.koodoreader.reader.shell.ui.ReedIcon
import com.koodoreader.reader.shell.ui.ReedRow
import com.koodoreader.reader.shell.ui.ReedSection
import com.koodoreader.reader.shell.ui.ReedSwitch

@Composable
fun PrivacySettingsScreen(
    onBack: () -> Unit,
    onOpenTrash: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val libraryPrefs = remember(context) { LibraryPrefs(context) }
    val hub = rememberMineHub()
    val books by hub.books.collectAsStateWithLifecycle()

    val gate = remember(libraryPrefs) { PrivateBooksGate.shared(libraryPrefs) }
    var showPrivate by remember { mutableStateOf(libraryPrefs.showPrivate && gate.mayShowPrivate()) }
    var autoPrivate by remember { mutableStateOf(libraryPrefs.autoPrivateImport) }
    val unlockFailedMsg = t("Unlock cancelled or failed; private books stay hidden")
    val unlockUnavailableMsg = t("Unlock unavailable here. Please unlock private books from the bookshelf")
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner, libraryPrefs, gate) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                showPrivate = libraryPrefs.showPrivate && gate.mayShowPrivate()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun requestPrivateUnlock() {
        val activity = context as? FragmentActivity
        when {
            gate.mayShowPrivate() -> {
                libraryPrefs.showPrivate = true
                showPrivate = true
            }
            activity == null -> {
                libraryPrefs.showPrivate = false
                showPrivate = false
                showMineToast(context, unlockUnavailableMsg)
            }
            gate.canAuthenticate(activity) -> {
                gate.showUnlockPrompt(activity) { ok ->
                    if (ok) {
                        libraryPrefs.showPrivate = true
                        showPrivate = true
                    } else {
                        libraryPrefs.showPrivate = false
                        gate.lock()
                        showPrivate = false
                        showMineToast(context, unlockFailedMsg)
                    }
                }
            }
            else -> {
                // Device has neither biometric nor lock-screen credential enrolled.
                gate.grantSessionUnlock()
                libraryPrefs.showPrivate = true
                showPrivate = true
            }
        }
    }

    val trashedCount = libraryPrefs.trashed().size
    val privateCount = books.count { it.isPrivate }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Reed.pageBg),
    ) {
        ReedBackBar(title = t("Privacy & Security"), onBack = onBack)

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
        ) {
            ReedSection(
                title = t("Private Books"),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                ReedRow(
                    title = t("Show private books"),
                    subtitle = t("Protected by device unlock; you can also toggle from the bookshelf menu"),
                    onClick = null,
                    showChevron = false,
                    trailing = {
                        ReedSwitch(
                            checked = showPrivate,
                            onCheckedChange = { checked ->
                                if (!checked) {
                                    libraryPrefs.showPrivate = false
                                    gate.lock()
                                    showPrivate = false
                                } else {
                                    requestPrivateUnlock()
                                }
                            },
                        )
                    },
                )
                ReedRow(
                    title = t("Auto-mark imports as private"),
                    subtitle = t("Newly imported books are marked private automatically"),
                    onClick = null,
                    showChevron = false,
                    trailing = {
                        ReedSwitch(
                            checked = autoPrivate,
                            onCheckedChange = { checked ->
                                libraryPrefs.autoPrivateImport = checked
                                autoPrivate = checked
                            },
                        )
                    },
                )
                ReedRow(
                    title = t("Private books count"),
                    value = privateCount.toString(),
                    icon = R.drawable.ic_r_lock,
                    onClick = null,
                    showChevron = false,
                )
            }

            ReedSection(
                title = t("Data Safety"),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                ReedRow(
                    title = t("Trash"),
                    subtitle = t("Books in trash can be restored; only permanent deletion removes files"),
                    icon = R.drawable.ic_r_trash,
                    value = t("{count} books").replace("{count}", trashedCount.toString()),
                    onClick = onOpenTrash,
                )
                ReedRow(
                    title = t("Statistics privacy"),
                    subtitle = t("Private books are excluded from reading statistics and hidden from the shelf by default"),
                    icon = R.drawable.ic_r_shield,
                    onClick = null,
                    showChevron = false,
                )
            }
        }
    }
}

private data class HelpFaq(
    val question: String,
    val answer: String,
)

@Composable
fun HelpCenterScreen(
    onBack: () -> Unit,
    onOpenLogs: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var expandedIndex by remember { mutableStateOf<Int?>(null) }
    val openLinkFailedMsg = t("No browser app available to open this link")

    val faqs = listOf(
        HelpFaq(
            question = t("How do I import books?"),
            answer = t("On the Bookshelf, use the import menu to pick local files or a folder, or start Wi-Fi transfer to upload books from a computer browser. You can also open book files directly from other apps."),
        ),
        HelpFaq(
            question = t("How do I set up cloud sync (WebDAV / S3)?"),
            answer = t("Open More settings or Cloud sync and backup, choose a target such as local folder, WebDAV, or S3, enter the server address and credentials, then push or pull a backup snapshot."),
        ),
        HelpFaq(
            question = t("How do I export notes and highlights?"),
            answer = t("Open the Notes tab, tap the ... menu in the top right, and choose export to save or share your notes and highlights in common formats."),
        ),
        HelpFaq(
            question = t("How do I change reader fonts and theme colors?"),
            answer = t("Use Font Management to import ttf or otf fonts and pick the reader font, or open Theme Colors to switch the app accent palette. Reading paper themes are in Appearance."),
        ),
        HelpFaq(
            question = t("How do private books and Trash protect my data?"),
            answer = t("Mark a book as private from its details or the bookshelf menu. Private books stay hidden until unlocked with your device credentials. Books you delete go to Trash first and can be restored until permanently deleted."),
        ),
        HelpFaq(
            question = t("How is reading progress and reading time calculated?"),
            answer = t("Progress comes from the reading position saved by the reader. Reading time comes from recorded reading sessions plus any manual entries, and private books are excluded from statistics."),
        ),
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Reed.pageBg),
    ) {
        ReedBackBar(title = t("Help Center"), onBack = onBack)

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            itemsIndexed(faqs, key = { index, _ -> index }) { index, faq ->
                val isExpanded = expandedIndex == index
                ReedCard(
                    onClick = { expandedIndex = if (isExpanded) null else index },
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = faq.question,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium,
                                color = Reed.primaryText,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            ReedIcon(
                                resId = if (isExpanded) R.drawable.ic_r_chevron_up else R.drawable.ic_r_chevron_down,
                                modifier = Modifier.size(22.dp),
                                tint = Reed.secondaryText,
                            )
                        }
                        if (isExpanded) {
                            Text(
                                text = faq.answer,
                                fontSize = 14.sp,
                                lineHeight = 22.sp,
                                color = Reed.secondaryText,
                                modifier = Modifier.padding(top = 10.dp),
                            )
                        }
                    }
                }
            }

            item(key = "help-links") {
                Spacer(Modifier.height(6.dp))
                ReedSection(title = t("More help")) {
                    ReedRow(
                        title = t("View logs"),
                        subtitle = t("Inspect runtime and WebView logs for troubleshooting"),
                        icon = R.drawable.ic_r_list,
                        onClick = onOpenLogs,
                    )
                    ReedRow(
                        title = t("Open-source project page"),
                        subtitle = "https://github.com/koodo-reader/koodo-reader",
                        icon = R.drawable.ic_r_compass,
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Intent.ACTION_VIEW,
                                        Uri.parse("https://github.com/koodo-reader/koodo-reader"),
                                    ),
                                )
                            }.onFailure {
                                showMineToast(context, openLinkFailedMsg)
                            }
                        },
                    )
                }
            }
        }
    }
}
