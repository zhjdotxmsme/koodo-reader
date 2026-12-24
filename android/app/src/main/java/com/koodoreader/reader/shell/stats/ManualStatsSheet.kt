package com.koodoreader.reader.shell.stats

import android.app.DatePickerDialog
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.LibraryPrefs
import com.koodoreader.reader.shell.ShellDataHub
import com.koodoreader.reader.shell.StatsWiring
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedIcon
import com.koodoreader.reader.shell.ui.ReedSheet
import com.koodoreader.reader.shell.ui.ReedSheetHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Locale

/**
 * Reusable manual reading backfill & management bottom sheet (`ModalBottomSheet`
 * via [ReedSheet]). Mountable from any screen:
 *
 * ```kotlin
 * if (showManual) {
 *     ManualStatsSheet(initialBookKey = book.key) { showManual = false }
 * }
 * ```
 *
 * Self-contained: resolves [StatsWiring.manualStats], collects `hub.manualEntries`,
 * loads non-trashed shelf books and refreshes live via Room Flow.
 */
@Composable
fun ManualStatsSheet(
    initialBookKey: String? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as android.app.Application
    val hub = remember(context) { ShellDataHub.get(app) }
    val repo = remember(context) { StatsWiring.manualStats(context) }
    val scope = rememberCoroutineScope()

    val books by hub.books.collectAsStateWithLifecycle()
    val manualEntries by hub.manualEntries.collectAsStateWithLifecycle()

    val visibleBooks = remember(books) {
        val prefs = LibraryPrefs(context)
        val trashed = prefs.trashed()
        val showPrivate = prefs.showPrivate
        books.filter { it.key !in trashed && (!it.isPrivate || showPrivate) }
            .sortedBy { it.name.orEmpty() }
    }
    val booksByKey = remember(books) { books.associateBy { it.key } }

    var dayText by rememberSaveable { mutableStateOf(statsLocalTodayIso().toString()) }
    var selectedBookKey by rememberSaveable {
        mutableStateOf(initialBookKey?.takeIf { it.isNotBlank() })
    }
    var bookSelectionInitialized by remember { mutableStateOf(initialBookKey != null) }
    LaunchedEffect(visibleBooks) {
        if (!bookSelectionInitialized && visibleBooks.isNotEmpty()) {
            selectedBookKey = visibleBooks.first().key
            bookSelectionInitialized = true
        }
    }

    var minutesText by rememberSaveable { mutableStateOf("") }
    var wordsText by rememberSaveable { mutableStateOf("") }
    var noteText by rememberSaveable { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var showBookPicker by remember { mutableStateOf(false) }

    val errDateMsg = t("Please enter a valid date in YYYY-MM-DD format")
    val errMinutesMsg = t("Please enter a valid duration in minutes (0 to 1440)")
    val errWordsMsg = t("Please enter a valid non-negative word count")
    val errBothZeroMsg = t("Duration and words cannot both be zero")
    val savedToast = t("Manual entry saved")
    val failedToast = t("Failed to save manual entry")
    val deletedToast = t("Manual entry deleted")

    val recentEntries = remember(manualEntries) {
        manualEntries
            .sortedWith(compareByDescending<com.koodoreader.feature.stats.ManualStatEntry> { it.day }.thenByDescending { it.key })
            .take(25)
    }

    ReedSheet(onDismiss = onDismiss) {
        ReedSheetHeader(
            title = t("Add reading manually"),
            subtitle = t("Backfill reading duration or word count for any date"),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 580.dp)
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Date field + calendar picker
            OutlinedTextField(
                value = dayText,
                onValueChange = {
                    dayText = it
                    errorText = null
                },
                label = { Text(t("Entry date")) },
                placeholder = { Text("YYYY-MM-DD") },
                singleLine = true,
                isError = errorText != null && parseStrictIsoDay(dayText) == null,
                trailingIcon = {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                val base = parseStrictIsoDay(dayText) ?: statsLocalTodayIso()
                                runCatching {
                                    DatePickerDialog(
                                        context,
                                        { _, year, month, dayOfMonth ->
                                            dayText = String.format(Locale.US, "%04d-%02d-%02d", year, month + 1, dayOfMonth)
                                            errorText = null
                                        },
                                        base.year,
                                        base.month - 1,
                                        base.day,
                                    ).show()
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        ReedIcon(R.drawable.ic_r_calendar, Modifier.size(20.dp), Reed.secondaryText)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            // Book selector
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(t("Select book"), fontSize = 13.sp, color = Reed.secondaryText)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Reed.cardBg)
                        .border(1.dp, Reed.cardBorder, RoundedCornerShape(10.dp))
                        .clickable {
                            bookSelectionInitialized = true
                            showBookPicker = true
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ReedIcon(R.drawable.ic_r_book, Modifier.size(20.dp), Reed.primary)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = selectedBookKey?.let { booksByKey[it]?.name } ?: t("No specific book"),
                        fontSize = 14.sp,
                        color = Reed.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    ReedIcon(R.drawable.ic_r_chevron_right, Modifier.size(18.dp), Reed.secondaryText)
                }
            }

            // Duration & words side-by-side
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = minutesText,
                    onValueChange = {
                        minutesText = it
                        errorText = null
                    },
                    label = { Text(t("Duration (minutes)")) },
                    placeholder = { Text("0") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = wordsText,
                    onValueChange = {
                        wordsText = it
                        errorText = null
                    },
                    label = { Text(t("Words")) },
                    placeholder = { Text("0") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
            }

            OutlinedTextField(
                value = noteText,
                onValueChange = {
                    noteText = it
                    errorText = null
                },
                label = { Text(t("Remark")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Text(
                text = t("You can enter duration only or words only, but not both zero"),
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = Reed.secondaryText,
            )

            val err = errorText
            if (err != null) {
                Text(text = err, fontSize = 13.sp, color = Reed.danger)
            }

            Button(
                onClick = {
                    if (saving) return@Button
                    val dayIso = parseStrictIsoDay(dayText)
                    val secs = parseMinutesToSeconds(minutesText)
                    val wds = parseWordsInput(wordsText)
                    when {
                        dayIso == null -> errorText = errDateMsg
                        secs == null -> errorText = errMinutesMsg
                        wds == null -> errorText = errWordsMsg
                        secs == 0L && wds == 0L -> errorText = errBothZeroMsg
                        else -> {
                            errorText = null
                            saving = true
                            val dayStr = dayIso.toString()
                            val bookKeyToSave = selectedBookKey
                            val noteClean = noteText.trim().takeIf { it.isNotEmpty() }
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching { repo.add(dayStr, secs, wds, bookKeyToSave, noteClean) }
                                }
                                saving = false
                                if (result.isSuccess) {
                                    minutesText = ""
                                    wordsText = ""
                                    noteText = ""
                                    hub.refresh()
                                    Toast.makeText(context, savedToast, Toast.LENGTH_SHORT).show()
                                } else {
                                    errorText = failedToast
                                    Toast.makeText(context, failedToast, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                },
                enabled = !saving,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Reed.primary, contentColor = Color.White),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(t("Save"), fontSize = 15.sp, fontWeight = FontWeight.Medium)
            }

            // Recent manual entries list
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = t("Recent manual entries"),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = Reed.primaryText,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = manualEntries.size.toString(),
                    fontSize = 13.sp,
                    color = Reed.secondaryText,
                )
            }

            if (recentEntries.isEmpty()) {
                StatsEmptyHint(t("No manual entries yet"))
            } else {
                recentEntries.forEach { entry ->
                    val bookLabel = entry.bookKey?.let { bk -> booksByKey[bk]?.name.orEmpty().ifBlank { null } }
                        ?: t("No book linked")
                    val summaryLine = buildString {
                        append(statsFormatDuration(entry.seconds))
                        append(" · ")
                        append(t("{n} words").replace("{n}", StatsDeltaLogic.formatGroupedNumber(entry.words)))
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Reed.cardBg,
                        border = BorderStroke(1.dp, Reed.cardBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = entry.day,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Reed.primaryText,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = bookLabel,
                                        fontSize = 13.sp,
                                        color = if (entry.bookKey != null) Reed.primary else Reed.secondaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.size(4.dp))
                                Text(
                                    text = summaryLine,
                                    fontSize = 13.sp,
                                    color = Reed.primaryText,
                                )
                                if (!entry.note.isNullOrBlank()) {
                                    Spacer(Modifier.size(2.dp))
                                    Text(
                                        text = entry.note.orEmpty(),
                                        fontSize = 12.sp,
                                        color = Reed.secondaryText,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            TextButton(
                                onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            runCatching { repo.remove(entry.key) }
                                        }
                                        Toast.makeText(context, deletedToast, Toast.LENGTH_SHORT).show()
                                    }
                                },
                            ) {
                                Text(t("Delete"), fontSize = 13.sp, color = Reed.danger)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.size(8.dp))
        }
    }

    if (showBookPicker) {
        ManualBookPickerDialog(
            books = visibleBooks.map { it.key to (it.name.orEmpty().ifBlank { it.key }) },
            selectedBookKey = selectedBookKey,
            onSelect = { key ->
                selectedBookKey = key
                bookSelectionInitialized = true
                showBookPicker = false
            },
            onDismiss = { showBookPicker = false },
        )
    }
}

@Composable
private fun ManualBookPickerDialog(
    books: List<Pair<String, String>>,
    selectedBookKey: String?,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(books, query) {
        val q = query.trim()
        if (q.isEmpty()) books else books.filter { it.second.contains(q, ignoreCase = true) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Select book")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (books.size > 15) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text(t("Search books")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    // "No specific book" option
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onSelect(null) }
                            .padding(horizontal = 4.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = selectedBookKey == null, onClick = { onSelect(null) })
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = t("No specific book"),
                            fontSize = 15.sp,
                            color = Reed.secondaryText,
                        )
                    }
                    filtered.forEach { (key, name) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onSelect(key) }
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selectedBookKey == key, onClick = { onSelect(key) })
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = name,
                                fontSize = 15.sp,
                                color = Reed.primaryText,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(t("Cancel")) }
        },
    )
}
