package com.koodoreader.reader.shell.mine

import android.os.StatFs
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koodoreader.core.common.NativeFontKeys
import com.koodoreader.core.data.KoodoDatabase
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.LibraryPrefs
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedBackBar
import com.koodoreader.reader.shell.ui.ReedCard
import com.koodoreader.reader.shell.ui.ReedRow
import com.koodoreader.reader.shell.ui.ReedSection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private data class StorageStats(
    val deviceTotal: Long,
    val deviceAvailable: Long,
    val appTotal: Long,
    val parts: Map<String, Long>,
)

private fun directorySize(file: File?): Long {
    if (file == null || !file.exists()) return 0L
    return runCatching {
        file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }.getOrDefault(0L)
}

private fun computeStorageStats(context: android.content.Context): StorageStats {
    val statFs = runCatching { StatFs(context.filesDir.absolutePath) }.getOrNull()
    val deviceTotal = statFs?.let { it.blockCountLong * it.blockSizeLong } ?: 0L
    val deviceAvailable = statFs?.let { it.availableBlocksLong * it.blockSizeLong } ?: 0L

    val dbFile = context.getDatabasePath(KoodoDatabase.NAME)
    val dbDir = dbFile.parentFile
    val dbBytes = dbDir?.listFiles()
        ?.filter { it.isFile && it.name.startsWith(dbFile.name) }
        ?.sumOf { it.length() } ?: 0L

    val parts = mapOf(
        "books" to directorySize(File(context.filesDir, "books")),
        "covers" to directorySize(File(context.filesDir, "cover")),
        "fonts" to directorySize(File(context.filesDir, NativeFontKeys.FONT_DIR)),
        "dict" to directorySize(File(context.filesDir, "dict")),
        "database" to dbBytes,
        // Show the exact bytes clearTemporaryCaches() will free so UI numbers and cleanup agree.
        "cache" to cleanableCacheSize(context.cacheDir),
    )

    val dataDir = File(context.applicationInfo.dataDir)
    val appTotal = directorySize(context.filesDir) +
        directorySize(context.cacheDir) +
        directorySize(context.codeCacheDir) +
        directorySize(File(dataDir, "databases")) +
        directorySize(File(dataDir, "shared_prefs"))

    return StorageStats(
        deviceTotal = deviceTotal,
        deviceAvailable = deviceAvailable,
        appTotal = appTotal,
        parts = parts,
    )
}

/** Pure cache-only directory names under `cacheDir` (never user libraries, databases, or filesDir). */
private val SAFE_CACHE_DIR_NAMES = listOf(
    "tts",
    "data-export",
    "backup",
    "import-backup",
    "import-data",
    "dict-staging",
    "dict-import",
    "book-metadata",
    "intent-books",
    "open-decrypted",
)

internal fun safeCacheDirectoryNames(): List<String> = SAFE_CACHE_DIR_NAMES.distinct()

/** True for whitelisted cache directories or `cacheDir`-top-level `open-*` temporary decrypted entries. */
internal fun isCleanableCacheEntryName(name: String): Boolean =
    name.isNotEmpty() && (name in SAFE_CACHE_DIR_NAMES || name.startsWith("open-"))

private fun cleanableCacheTargets(cacheDir: File): List<File> {
    val named = safeCacheDirectoryNames().map { File(cacheDir, it) }
    val openEntries = cacheDir.listFiles().orEmpty().filter { isCleanableCacheEntryName(it.name) }
    return (named + openEntries).distinctBy { it.name }
}

private fun cleanableCacheSize(cacheDir: File): Long =
    cleanableCacheTargets(cacheDir).sumOf { directorySize(it) }

private fun clearTemporaryCaches(context: android.content.Context): Long {
    val cacheDir = context.cacheDir
    val targets = cleanableCacheTargets(cacheDir)

    val before = targets.sumOf { directorySize(it) }
    for (target in targets) {
        runCatching {
            if (!target.exists()) return@runCatching
            when {
                // open-* temp files (decrypted copies) and open-* dirs are removed entirely.
                target.name.startsWith("open-") -> target.deleteRecursively()
                target.isDirectory -> target.listFiles()?.forEach { child ->
                    runCatching { child.deleteRecursively() }
                }
                else -> target.delete()
            }
        }
    }
    val after = targets.sumOf { directorySize(it) }
    return (before - after).coerceAtLeast(0L)
}

@Composable
fun StorageManageScreen(
    onBack: () -> Unit,
    onOpenTrash: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var stats by remember { mutableStateOf<StorageStats?>(null) }
    var reloadTick by remember { mutableIntStateOf(0) }
    var cleaning by remember { mutableStateOf(false) }

    LaunchedEffect(reloadTick) {
        stats = withContext(Dispatchers.IO) { computeStorageStats(context) }
    }

    val clearedTemplate = t("Cleared {size} of cache")
    val trashCount = remember(reloadTick) { LibraryPrefs(context).trashed().size }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Reed.pageBg),
    ) {
        ReedBackBar(title = t("Storage Management"), onBack = onBack)

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
        ) {
            ReedCard(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = t("Device storage"),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = Reed.primaryText,
                            modifier = Modifier.weight(1f),
                        )
                        val s = stats
                        Text(
                            text = if (s != null && s.deviceTotal > 0L) {
                                "${formatBytes(s.deviceTotal - s.deviceAvailable)} / ${formatBytes(s.deviceTotal)}"
                            } else {
                                t("Calculating...")
                            },
                            fontSize = 13.sp,
                            color = Reed.secondaryText,
                        )
                    }
                    val progress = stats?.let { s ->
                        if (s.deviceTotal > 0L) {
                            ((s.deviceTotal - s.deviceAvailable).toFloat() / s.deviceTotal.toFloat()).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                    } ?: 0f
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = Reed.primary,
                        trackColor = Reed.trackFill,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = t("App storage usage"),
                            fontSize = 14.sp,
                            color = Reed.primaryText,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = stats?.let { formatBytes(it.appTotal) } ?: t("Calculating..."),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = Reed.primary,
                        )
                    }
                }
            }

            ReedSection(
                title = t("Space breakdown"),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                val s = stats
                fun sizeOf(key: String): String = s?.let { formatBytes(it.parts[key] ?: 0L) } ?: "..."

                ReedRow(
                    title = t("Book files"),
                    subtitle = t("Imported book files"),
                    value = sizeOf("books"),
                    onClick = null,
                    showChevron = false,
                )
                ReedRow(
                    title = t("Cover images"),
                    subtitle = t("Book cover images"),
                    value = sizeOf("covers"),
                    onClick = null,
                    showChevron = false,
                )
                ReedRow(
                    title = t("Font files"),
                    subtitle = t("Imported and cached font files"),
                    value = sizeOf("fonts"),
                    onClick = null,
                    showChevron = false,
                )
                ReedRow(
                    title = t("Offline dictionaries"),
                    subtitle = t("Installed offline dictionary files"),
                    value = sizeOf("dict"),
                    onClick = null,
                    showChevron = false,
                )
                ReedRow(
                    title = t("Database files"),
                    subtitle = t("Books, notes, highlights and reading records"),
                    value = sizeOf("database"),
                    onClick = null,
                    showChevron = false,
                )
                ReedRow(
                    title = t("App cache"),
                    subtitle = t("Temporary files that can be cleaned safely"),
                    value = sizeOf("cache"),
                    onClick = null,
                    showChevron = false,
                )
            }

            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Button(
                    onClick = {
                        cleaning = true
                        scope.launch {
                            val freed = withContext(Dispatchers.IO) { clearTemporaryCaches(context) }
                            reloadTick++
                            cleaning = false
                            showMineToast(context, clearedTemplate.replace("{size}", formatBytes(freed)))
                        }
                    },
                    enabled = !cleaning,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Reed.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                ) {
                    Text(if (cleaning) t("Cleaning...") else t("Clear cache"), fontSize = 16.sp)
                }
                Text(
                    text = t("Only temporary cache files are removed. Books, notes, fonts, dictionaries, and settings are never deleted."),
                    fontSize = 12.sp,
                    color = Reed.secondaryText,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp),
                )
            }

            ReedSection(
                title = null,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                ReedRow(
                    title = t("Trash"),
                    subtitle = t("{count} deleted books").replace("{count}", trashCount.toString()),
                    icon = R.drawable.ic_r_trash,
                    onClick = onOpenTrash,
                )
            }
        }
    }
}
