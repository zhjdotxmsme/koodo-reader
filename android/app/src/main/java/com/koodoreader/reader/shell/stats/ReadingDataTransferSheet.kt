package com.koodoreader.reader.shell.stats

import android.app.Application
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.room.withTransaction
import com.koodoreader.feature.stats.ManualStatEntry
import com.koodoreader.feature.stats.ReadingSessionEntity
import com.koodoreader.feature.stats.platform.StatsDatabase
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.LibraryPrefs
import com.koodoreader.reader.shell.ShellDataHub
import com.koodoreader.reader.shell.StatsWiring
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedDivider
import com.koodoreader.reader.shell.ui.ReedIcon
import com.koodoreader.reader.shell.ui.ReedSheet
import com.koodoreader.reader.shell.ui.ReedSheetHeader
import com.koodoreader.reader.shell.ui.ReedSheetScrollContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

private const val MAX_IMPORT_FILE_BYTES: Int = 32 * 1024 * 1024

/**
 * Dedicated import/export sheet for reading-time statistics (`reading_sessions`
 * and `manual_stats` in `koodo-stats.db`).
 *
 * - Export: JSON (`type=koodo_reading_stats`) or Excel-friendly UTF-8 CSV via SAF
 *   `CreateDocument`.
 * - Import: JSON or CSV via SAF `OpenDocument`. Session rows are written back to
 *   `reading_sessions` (insert-only, deduplicated against existing sessions by key /
 *   natural identity); manual rows are batch-inserted into `manual_stats` with a
 *   single capacity trim and dedup, inside one Room transaction.
 * - Bottom link jumps to the full backup page ([onOpenBackup]) for notes,
 *   highlights and Kindle clippings.
 */
@Composable
fun ReadingDataTransferSheet(
    onOpenBackup: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as Application
    val hub = remember(context) { ShellDataHub.get(app) }
    val manualRepo = remember(context) { StatsWiring.manualStats(context) }
    val scope = rememberCoroutineScope()

    val books by hub.books.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf(false) }
    var resultText by remember { mutableStateOf<String?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var showResultDialog by remember { mutableStateOf(false) }

    val exportOkMsg = t("Reading time data exported")
    val exportFailMsg = t("Failed to export reading time data")
    val importFailMsg = t("Failed to parse or import reading data file")
    val importResultTemplate = t("Imported {imported} items, skipped {skipped} duplicate/invalid items")

    fun performExport(uri: Uri, asJson: Boolean) {
        if (busy) return
        busy = true
        errorText = null
        scope.launch {
            val ok = try {
                withContext(Dispatchers.IO) {
                    val dao = StatsDatabase.get(app).readingSessionDao()
                    val sessionEntities = dao.loadAll()
                    val manualEntities = manualRepo.all()
                    val bookNames = hub.books.value.associate { it.key to it.name.orEmpty() }

                    val sessionRecords = sessionEntities.map { r ->
                        ExportSessionRecord(
                            bookKey = r.bookKey,
                            day = r.day,
                            startMillis = r.startMillis,
                            endMillis = r.endMillis,
                            seconds = r.seconds,
                            words = r.words,
                            bookName = bookNames[r.bookKey],
                            key = r.key,
                            cfi = r.cfi,
                        )
                    }
                    val manualRecords = manualEntities.map { m ->
                        ExportManualRecord(
                            day = m.day,
                            seconds = m.seconds,
                            words = m.words,
                            bookKey = m.bookKey,
                            note = m.note,
                            bookName = m.bookKey?.let { bookNames[it] },
                        )
                    }
                    val text = if (asJson) {
                        buildExportJson(sessionRecords, manualRecords)
                    } else {
                        buildExportCsv(sessionRecords, manualRecords)
                    }
                    val bytes = if (asJson) {
                        text.toByteArray(Charsets.UTF_8)
                    } else {
                        byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
                            text.toByteArray(Charsets.UTF_8)
                    }
                    val out = context.contentResolver.openOutputStream(uri, "wt")
                        ?: context.contentResolver.openOutputStream(uri)
                        ?: throw IOException("Cannot open output stream")
                    out.use {
                        it.write(bytes)
                        it.flush()
                    }
                    true
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                false
            } finally {
                busy = false
            }
            if (ok) {
                Toast.makeText(context, exportOkMsg, Toast.LENGTH_SHORT).show()
            } else {
                errorText = exportFailMsg
            }
        }
    }

    fun performImport(uri: Uri) {
        if (busy) return
        busy = true
        errorText = null
        scope.launch {
            val counts: Pair<Int, Int>? = try {
                withContext(Dispatchers.IO) {
                    val db = StatsDatabase.get(app)
                    val sessionDao = db.readingSessionDao()
                    val input = context.contentResolver.openInputStream(uri)
                        ?: throw IOException("Cannot open input stream")
                    val bytes = input.use { stream -> stream.readBytes() }
                    if (bytes.size > MAX_IMPORT_FILE_BYTES) {
                        throw IllegalArgumentException("IMPORT_FILE_TOO_LARGE")
                    }
                    val parsed = parseImportText(String(bytes, Charsets.UTF_8))

                    // Single Room transaction: consistent dedup snapshot, insert-only
                    // session writes and one-shot manual batch insert/trim commit or roll back together.
                    db.withTransaction {
                        val sessionRows = sessionDao.loadAll()
                        val existingSessions = sessionRows.map { r ->
                            ExistingSessionItem(
                                key = r.key,
                                day = r.day,
                                seconds = r.seconds,
                                words = r.words,
                                bookKey = r.bookKey,
                                startMillis = r.startMillis,
                            )
                        }
                        val existing = manualRepo.all().map { e ->
                            ExistingManualItem(e.day, e.seconds, e.words, e.bookKey)
                        }
                        val prefs = LibraryPrefs(context)
                        val trashed = prefs.trashed()
                        val currentBooks = hub.books.value
                        // Prefer non-trashed books when matching by title; prefer active books in list.
                        val lookup = currentBooks
                            .sortedWith(compareBy({ it.key in trashed }, { it.name.orEmpty() }))
                            .map { ImportBookItem(it.key, it.name.orEmpty()) }

                        val plan = planManualImport(
                            rows = parsed.rows,
                            books = lookup,
                            existingManual = existing,
                            maxRows = DEFAULT_MAX_IMPORT_ROWS,
                            existingSessionKeys = sessionRows.map { it.key },
                            existingSessions = existingSessions,
                        )

                        var sessionsWritten = 0
                        if (plan.sessionsToImport.isNotEmpty()) {
                            val entities = plan.sessionsToImport.map { s ->
                                ReadingSessionEntity(
                                    key = s.key,
                                    bookKey = s.bookKey,
                                    day = s.day,
                                    startMillis = s.startMillis,
                                    endMillis = s.endMillis,
                                    seconds = s.seconds,
                                    words = s.words,
                                    cfi = s.cfi,
                                )
                            }
                            // IGNORE guarantees an existing row is never overwritten even on a race.
                            val rowIds = sessionDao.insertAllIgnore(entities)
                            sessionsWritten = rowIds.count { it != -1L }
                        }
                        val sessionIgnoredExtra = plan.sessionsToImport.size - sessionsWritten

                        val batchTag = UUID.randomUUID().toString().take(8)
                        val baseNow = System.currentTimeMillis()
                        val manualEntries = plan.toImport.mapIndexed { index, c ->
                            ManualStatEntry(
                                key = "m-${baseNow + index}-$batchTag",
                                day = c.day,
                                seconds = c.seconds,
                                words = c.words,
                                bookKey = c.bookKey,
                                note = c.note,
                            )
                        }
                        val manualResult = manualRepo.addBatch(manualEntries)

                        val imported = sessionsWritten + manualResult.retainedFromBatch
                        val skipped = plan.skippedTotal + sessionIgnoredExtra + manualResult.droppedFromBatch
                        imported to skipped
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                null
            } finally {
                busy = false
            }
            if (counts != null) {
                hub.refresh()
                val summary = importResultTemplate
                    .replace("{imported}", counts.first.toString())
                    .replace("{skipped}", counts.second.toString())
                resultText = summary
                showResultDialog = true
            } else {
                errorText = importFailMsg
            }
        }
    }

    val exportJsonLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri -> if (uri != null) performExport(uri, asJson = true) }

    val exportCsvLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri -> if (uri != null) performExport(uri, asJson = false) }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) performImport(uri) }

    val todayStr = remember { statsLocalTodayIso().toString() }

    ReedSheet(onDismiss = onDismiss) {
        ReedSheetHeader(
            title = t("Import / export reading data"),
            subtitle = t("Export or restore reading sessions and manual entries"),
        )
        ReedSheetScrollContent {
            // Export section
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Reed.cardBg,
                modifier = Modifier.fillMaxWidth(),
            ) {
                androidx.compose.foundation.layout.Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = t("Export reading time data"),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = Reed.primaryText,
                    )
                    Text(
                        text = t("Export or restore reading sessions and manual entries"),
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = Reed.secondaryText,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { exportJsonLauncher.launch("koodo-reading-stats-$todayStr.json") },
                            enabled = !busy,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Reed.primary.copy(alpha = 0.10f),
                                contentColor = Reed.primary,
                            ),
                            modifier = Modifier.weight(1f),
                        ) {
                            ReedIcon(R.drawable.ic_r_download, Modifier.size(16.dp), Reed.primary)
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = t("Export duration stats (JSON)"),
                                fontSize = 12.sp,
                                maxLines = 2,
                            )
                        }
                        Button(
                            onClick = { exportCsvLauncher.launch("koodo-reading-stats-$todayStr.csv") },
                            enabled = !busy,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Reed.primary.copy(alpha = 0.10f),
                                contentColor = Reed.primary,
                            ),
                            modifier = Modifier.weight(1f),
                        ) {
                            ReedIcon(R.drawable.ic_r_download, Modifier.size(16.dp), Reed.primary)
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = t("Export duration stats (CSV)"),
                                fontSize = 12.sp,
                                maxLines = 2,
                            )
                        }
                    }
                }
            }

            // Import section
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Reed.cardBg,
                modifier = Modifier.fillMaxWidth(),
            ) {
                androidx.compose.foundation.layout.Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = t("Import reading time data"),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = Reed.primaryText,
                    )
                    Text(
                        text = t("Supports the JSON or CSV files exported above. Duplicates and invalid rows are skipped automatically."),
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = Reed.secondaryText,
                    )
                    Button(
                        onClick = {
                            importLauncher.launch(
                                arrayOf("application/json", "text/csv", "text/comma-separated-values", "*/*"),
                            )
                        },
                        enabled = !busy,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Reed.primary,
                            contentColor = Color.White,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        ReedIcon(R.drawable.ic_r_upload, Modifier.size(18.dp), Color.White)
                        Spacer(Modifier.width(6.dp))
                        Text(t("Choose file and import"), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }

                    if (busy) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text(
                                text = t("Working, please wait"),
                                fontSize = 13.sp,
                                color = Reed.secondaryText,
                            )
                        }
                    }

                    val err = errorText
                    if (err != null) {
                        Text(text = err, fontSize = 13.sp, color = Reed.danger)
                    }

                    val res = resultText
                    if (res != null) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Reed.chipFill,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = res,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = Reed.primary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            )
                        }
                    }
                }
            }

            ReedDivider(Modifier.padding(vertical = 4.dp))

            TextButton(
                onClick = {
                    onDismiss()
                    onOpenBackup()
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = t("Import notes / highlights / Kindle clippings"),
                    fontSize = 14.sp,
                    color = Reed.primary,
                )
            }
        }
    }

    if (showResultDialog) {
        AlertDialog(
            onDismissRequest = { showResultDialog = false },
            title = { Text(t("Import complete")) },
            text = { Text(resultText.orEmpty()) },
            confirmButton = {
                TextButton(onClick = { showResultDialog = false }) {
                    Text(t("Done"), color = Reed.primary)
                }
            },
        )
    }
}
