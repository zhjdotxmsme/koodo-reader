package com.koodoreader.reader.font

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koodoreader.engine.font.RarePackIndex
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Self-contained "生僻字补全" entry button for reader font settings. Owns its dialog
 * state so host settings panels only need to drop one composable line.
 */
@Composable
fun RareFontSettingsEntryButton(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember { RareFontPackStore.get(context) }
    val st by store.state.collectAsState()
    var open by remember { mutableStateOf(false) }

    val subtitle = when {
        !st.enabled -> "已关闭"
        st.installedCount > 0 -> "已装 ${st.installedCount} 片"
        st.manifestLoaded -> "按需下载（未预下载）"
        else -> "未获取分片清单"
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth().padding(vertical = 2.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("生僻字补全", style = MaterialTheme.typography.labelLarge)
            Text(
                "离线注音 + 生僻字分片补字形 · $subtitle",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = { open = true }) {
            Text("设置")
        }
    }

    if (open) {
        RareFontSettingsDialog(onDismiss = { open = false })
    }
}

@Composable
private fun RareFontSettingsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val store = remember { RareFontPackStore.get(context) }
    val st by store.state.collectAsState()
    val scope = rememberCoroutineScope()

    var urlText by remember(st.baseUrl) { mutableStateOf(st.baseUrl) }
    var confirmClear by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("生僻字补全设置") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                SettingSwitchRow(
                    title = "启用生僻字补全",
                    checked = st.enabled,
                    onChange = { store.setEnabled(it) },
                )
                SettingSwitchRow(
                    title = "阅读时自动按需下载缺字分片",
                    checked = st.autoDownload,
                    onChange = { store.setAutoDownload(it) },
                )
                SettingSwitchRow(
                    title = "仅在 Wi-Fi 下自动下载（127.0.0.1 本机源不受限）",
                    checked = st.wifiOnly,
                    onChange = { store.setWifiOnly(it) },
                )

                Spacer(Modifier.height(8.dp))
                Text("字库分片源地址（manifest.json 所在目录）", style = MaterialTheme.typography.labelMedium)
                OutlinedTextField(
                    value = urlText,
                    onValueChange = { urlText = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    placeholder = { Text(RareFontPackStore.DEFAULT_RARE_BASE_URL) },
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        enabled = !st.busy,
                        onClick = {
                            scope.launch {
                                try {
                                    store.setBaseUrl(urlText)
                                    val m = store.refreshManifest(urlText)
                                    notice = "清单加载成功：${m.packId}，共 ${m.slices.size} 个分片"
                                } catch (e: Exception) {
                                    notice = "刷新失败：" + (e.message ?: e.javaClass.simpleName)
                                }
                            }
                        },
                    ) { Text("保存并刷新清单") }
                    OutlinedButton(
                        enabled = st.manifestLoaded && !st.busy,
                        onClick = { store.setBaseUrl(urlText) },
                    ) { Text("仅保存地址") }
                }

                Spacer(Modifier.height(10.dp))
                HorizontalDivider()
                Spacer(Modifier.height(8.dp))

                val mb = st.installedBytes / (1024.0 * 1024.0)
                Text(
                    "已下载 ${st.installedCount} / ${st.totalSliceCount} 分片（${String.format(Locale.US, "%.2f", mb)} MB）",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                if (st.packId.isNotEmpty()) {
                    Text(
                        "字库包：${st.packId}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (st.busy) {
                    val fraction = if (st.progressTotal > 0) (st.progressDone.toFloat() / st.progressTotal).coerceIn(0f, 1f) else 0f
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = fraction,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("正在处理 ${st.progressDone} / ${st.progressTotal}", style = MaterialTheme.typography.labelSmall)
                }

                val lastError = st.lastError
                if (!lastError.isNullOrBlank()) {
                    Text(
                        lastError,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                notice?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp))
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        enabled = !st.busy,
                        onClick = {
                            scope.launch {
                                notice = "开始下载全部生僻字分片（约 26 MB），下载后可完全离线使用…"
                                try {
                                    val n = store.preloadAll()
                                    notice = "预下载完成（本次新增 $n 片），全部生僻字字形可离线渲染"
                                } catch (e: Exception) {
                                    notice = "预下载中断：" + (e.message ?: e.javaClass.simpleName)
                                }
                            }
                        },
                    ) { Text("预下载全部") }
                    OutlinedButton(
                        enabled = !st.busy && st.installedCount > 0,
                        onClick = {
                            if (!confirmClear) {
                                confirmClear = true
                            } else {
                                confirmClear = false
                                scope.launch {
                                    store.clearDownloaded()
                                    RareFontTypefaceChain.clearCache()
                                    notice = "已清空本地下载的分片（清单保留，可随时重新下载）"
                                }
                            }
                        },
                    ) { Text(if (confirmClear) "再点一次确认清空" else "清空分片") }
                }

                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(Modifier.height(8.dp))
                Text("字形预览（对比第 2 行补全前后是否从方框/问号变为真字形）", style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.height(6.dp))

                val previewLine1 = "基准对照：汉字骨关䶮𠮷"
                val previewLine2 = "补全测试：" + String(Character.toChars(0x20BB7)) + String(Character.toChars(0x2A6A5)) +
                    String(Character.toChars(0x30000)) + String(Character.toChars(0x31350)) + String(Character.toChars(0x2EBF0))
                val installedSlices = remember(st.version, previewLine1, previewLine2) {
                    store.activeInstalledSlicesForCodePoints(
                        RarePackIndex.extractRareHanCodePoints(previewLine1 + previewLine2),
                        limit = 60,
                    )
                }
                val chainTypeface = remember(st.version, installedSlices) {
                    RareFontTypefaceChain.build(
                        context = context,
                        primaryTypeface = null,
                        fontKey = null,
                        genericRole = "serif",
                        activeSlices = installedSlices,
                        sliceFileProvider = { store.sliceFile(it) },
                    )
                }
                Text(
                    text = previewLine1,
                    fontSize = 22.sp,
                    lineHeight = 30.sp,
                    fontFamily = chainTypeface?.let { FontFamily(it) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = previewLine2,
                    fontSize = 24.sp,
                    lineHeight = 34.sp,
                    fontFamily = chainTypeface?.let { FontFamily(it) },
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                )
                Text(
                    "提示：点「预下载全部」后分片永久保存在本机，之后离线或断开电脑也能渲染。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("完成") }
        },
    )
}

@Composable
private fun SettingSwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) {
        Text(title, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f).padding(end = 8.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
