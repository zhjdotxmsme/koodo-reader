package com.koodoreader.reader.shell.mine

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.koodoreader.core.common.FontItem
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.FontManager
import com.koodoreader.reader.shell.ReaderFeaturePrefs
import com.koodoreader.reader.shell.rememberFontChoices
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedBackBar
import com.koodoreader.reader.shell.ui.ReedIcon
import com.koodoreader.reader.shell.ui.ReedRow
import com.koodoreader.reader.shell.ui.ReedSection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun FontManageScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val featurePrefs = remember(context) { ReaderFeaturePrefs(context) }

    var customFonts by remember { mutableStateOf(FontManager.installedCustom(context)) }
    var selectedFontKey by remember { mutableStateOf(featurePrefs.load().fontKey) }
    var deleteTarget by remember { mutableStateOf<FontItem?>(null) }

    val allChoices = key(customFonts) { rememberFontChoices(context) }
    val importedGroupName = t("Imported")
    val groupedChoices = allChoices
        .filter { it.group != importedGroupName }
        .groupBy { it.group }

    val importSuccessMsg = t("Font imported and applied")
    val importFailedMsg = t("Only ttf and otf font files are supported")
    val deletedMsg = t("Font deleted")

    fun selectFont(fontKey: String) {
        featurePrefs.save(featurePrefs.load().copy(fontKey = fontKey))
        selectedFontKey = fontKey
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val item = withContext(Dispatchers.IO) {
                    runCatching { FontManager.importFont(context, uri) }.getOrNull()
                }
                if (item != null) {
                    customFonts = FontManager.installedCustom(context)
                    featurePrefs.save(featurePrefs.load().copy(fontKey = item.id))
                    selectedFontKey = item.id
                    showMineToast(context, importSuccessMsg)
                } else {
                    showMineToast(context, importFailedMsg)
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Reed.pageBg),
    ) {
        ReedBackBar(title = t("Font Management"), onBack = onBack)

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "import-action") {
                ReedRow(
                    title = t("Import local font"),
                    subtitle = t("Import ttf or otf font files and apply as the default reader font"),
                    icon = R.drawable.ic_r_upload,
                    onClick = { importLauncher.launch(arrayOf("*/*")) },
                )
            }

            groupedChoices.forEach { (groupName, choices) ->
                item(key = "choice-group-$groupName") {
                    ReedSection(title = groupName) {
                        choices.forEach { choice ->
                            val selected = selectedFontKey == choice.key
                            ReedRow(
                                title = choice.label,
                                onClick = { selectFont(choice.key) },
                                showChevron = false,
                                trailing = {
                                    if (selected) {
                                        ReedIcon(R.drawable.ic_r_check, Modifier.size(22.dp), Reed.primary)
                                    }
                                },
                            )
                        }
                    }
                }
            }

            item(key = "imported-fonts-section") {
                ReedSection(title = t("Imported Fonts")) {
                    if (customFonts.isEmpty()) {
                        Text(
                            text = t("No fonts added yet"),
                            color = Reed.secondaryText,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                        )
                    } else {
                        customFonts.forEach { item ->
                            val selected = selectedFontKey == item.id
                            ReedRow(
                                title = item.label,
                                subtitle = item.type.uppercase(),
                                value = if (selected) t("In use") else null,
                                onClick = { selectFont(item.id) },
                                showChevron = false,
                                trailing = {
                                    TextButton(onClick = { deleteTarget = item }) {
                                        Text(t("Delete"), color = Reed.danger)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    deleteTarget?.let { target ->
        MineConfirmDialog(
            title = t("Delete font"),
            message = t("Delete font \"{name}\"? If it is in use, the reader font reverts to default.")
                .replace("{name}", target.label),
            confirmLabel = t("Delete"),
            danger = true,
            onDismiss = { deleteTarget = null },
            onConfirm = {
                scope.launch {
                    withContext(Dispatchers.IO) {
                        FontManager.deleteCustom(context, target.id)
                    }
                    customFonts = FontManager.installedCustom(context)
                    if (selectedFontKey == target.id || selectedFontKey == target.value) {
                        featurePrefs.save(featurePrefs.load().copy(fontKey = ""))
                        selectedFontKey = ""
                    }
                    showMineToast(context, deletedMsg)
                }
            },
        )
    }
}
