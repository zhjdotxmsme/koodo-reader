package com.koodoreader.reader.shell

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.koodoreader.core.designsystem.SpaceTokens

/**
 * One tappable row inside a settings group.
 *
 * Local to W4 — the shared `KoodoSettingRow` primitive belongs to `:core:ui` and
 * lands with the component batch. Keeping it here for now avoids growing
 * `:core:ui` with a single-use widget.
 */
@Composable
private fun SettingRow(
    title: String,
    summary: String? = null,
    onClick: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(
                horizontal = SpaceTokens.lg.dp,
                vertical = SpaceTokens.md.dp,
            ),
    ) {
        Text(text = title, style = MaterialTheme.typography.bodyLarge)
        if (summary != null) {
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(
            start = SpaceTokens.SCREEN_HORIZONTAL.dp,
            end = SpaceTokens.SCREEN_HORIZONTAL.dp,
            top = SpaceTokens.lg.dp,
            bottom = SpaceTokens.xs.dp,
        ),
    )
}

@Composable
private fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    ShellSettingsGroup(
        modifier = Modifier.padding(
            horizontal = SpaceTokens.SCREEN_HORIZONTAL.dp,
            vertical = SpaceTokens.xs.dp,
        ),
        content = content,
    )
}

/**
 * Settings tab — the grouped shell (settings page 2026-09-29 spec §2), the
 * readest-style section list: every section is a row that leads to a REAL
 * feature row that does nothing ("a settings row that does nothing is a lie" —
 * that is why each section below has an owning screen or a working control).
 *
 * Sections: 通用 / 外观 / 阅读 / 内容源 / 翻译与 AI / 语音朗读 / 数据 / 关于.
 */
@Composable
fun SettingsScreen(
    onOpenBackup: () -> Unit = {},
    onOpenTrash: () -> Unit = {},
    onOpenDictionary: () -> Unit = {},
    onOpenWordbook: () -> Unit = {},
    onOpenAppearance: () -> Unit = {},
    onOpenReading: () -> Unit = {},
    onOpenTranslate: () -> Unit = {},
    onOpenTts: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    onOpenLogs: () -> Unit = {},
    onOpenDebugTools: () -> Unit = {},
    onOpenChapterEditor: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val i18n = LocalI18n.current
    val context = LocalContext.current
    fun t(key: String) = i18n.localization.t(key)

    // 设置项很多，分组列表改为数据驱动：同一份数据既用于渲染也用于搜索。
    data class Entry(val title: String, val summary: String?, val action: () -> Unit)
    data class Section(val title: String, val entries: List<Entry>)

    var query by remember { mutableStateOf("") }
    val language by i18n.language.collectAsState()
    val sections = buildList {
        add(
            Section(
                t("General"),
                listOf(
                    Entry(t("Language"), languageLabel(language)) {
                        val idx = I18nState.CHOICES.indexOf(language)
                        val next = I18nState.CHOICES[(idx + 1) % I18nState.CHOICES.size]
                        i18n.setLanguage(next)
                        LibraryPrefs(context).language = next
                        com.koodoreader.reader.zhconvert.ZhConvertBridge.setReaderLanguage(next)
                    },
                ),
            ),
        )
        add(
            Section(
                t("Appearance"),
                listOf(
                    Entry(t("App theme and reader page theme"), t("App theme + reader page colours"), onOpenAppearance),
                ),
            ),
        )
        add(
            Section(
                t("Reading"),
                listOf(Entry(t("Font size"), t("Reader default font size"), onOpenReading)),
            ),
        )
        add(
            Section(
                t("Content Sources"),
                listOf(
                    Entry(t("Dictionary"), t("Import and manage offline dictionaries"), onOpenDictionary),
                    Entry(t("Word list"), t("Words saved while reading"), onOpenWordbook),
                ),
            ),
        )
        add(
            Section(
                t("Translation"),
                listOf(
                    Entry(t("API key"), t("Selection translation (Google / Microsoft / DeepL)"), onOpenTranslate),
                ),
            ),
        )
        add(
            Section(
                t("Text to speech"),
                listOf(Entry(t("Speed"), t("Rate, pitch, volume"), onOpenTts)),
            ),
        )
        add(
            Section(
                t("Data"),
                buildList {
                    add(Entry(t("Backup / restore"), t("Export or import a full library backup"), onOpenBackup))
                    add(Entry(t("Trash"), t("Books removed from the library"), onOpenTrash))
                    add(Entry(t("Logs"), t("App log (includes WebView console)"), onOpenLogs))
                    if (com.koodoreader.reader.BuildConfig.DEBUG) {
                        add(Entry(t("Developer tools"), t("DoKit debug panel (layout, views, CPU, memory)"), onOpenDebugTools))
                    }
                    add(Entry(t("Chapter editor"), t("Edit chapter text and save as a new EPUB book")) { ReaderChapterEditorHolder.put("", ""); onOpenChapterEditor() })
                },
            ),
        )
        add(
            Section(
                t("About"),
                listOf(Entry(t("About"), t("Version") + " " + t("License"), onOpenAbout)),
            ),
        )
    }

    val visible = sections.mapNotNull { section ->
        val rows = section.entries.filter { entry ->
            settingsMatches(section.title, entry.title, entry.summary, query)
        }
        if (rows.isEmpty()) null else section to rows
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        Text(
            text = t("Settings"),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(
                start = SpaceTokens.SCREEN_HORIZONTAL.dp,
                end = SpaceTokens.SCREEN_HORIZONTAL.dp,
                top = SpaceTokens.lg.dp,
            ),
        )
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = SpaceTokens.SCREEN_HORIZONTAL.dp,
                    vertical = SpaceTokens.sm.dp,
                ),
            singleLine = true,
            placeholder = { Text(t("Search settings")) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    TextButton(onClick = { query = "" }) { Text(t("Clear")) }
                }
            },
        )
        if (visible.isEmpty()) {
            Text(
                text = t("No results found"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(
                    horizontal = SpaceTokens.SCREEN_HORIZONTAL.dp,
                    vertical = SpaceTokens.lg.dp,
                ),
            )
        }
        visible.forEach { (section, rows) ->
            SectionHeader(section.title)
            SettingsGroup {
                rows.forEach { entry ->
                    SettingRow(title = entry.title, summary = entry.summary, onClick = entry.action)
                }
            }
        }
    }
}

/**
 * 设置搜索匹配：AND 语义的多词搜索，同时匹配分组名、条目标题与说明；
 * 空查询全部匹配。纯函数，便于单测。
 */
internal fun settingsMatches(
    sectionTitle: String,
    entryTitle: String,
    summary: String?,
    query: String,
): Boolean {
    val terms = query.trim().lowercase()
        .split(Regex("\\s+"))
        .filter { it.isNotEmpty() }
    if (terms.isEmpty()) return true
    val hay = (sectionTitle + " " + entryTitle + " " + (summary ?: "")).lowercase()
    return terms.all { hay.contains(it) }
}
