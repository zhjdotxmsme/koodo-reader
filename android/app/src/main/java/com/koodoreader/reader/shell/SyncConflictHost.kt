package com.koodoreader.reader.shell

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.koodoreader.core.sync.ProgressChoice
import com.koodoreader.core.sync.ProgressConflict
import kotlin.math.roundToInt

/**
 * Global host for [SyncAutoController] conflict prompts.
 *
 * Mount once in `ShellScaffold` (app shell level, always composed):
 * ```kotlin
 * SyncConflictHost()
 * ```
 *
 * It resolves the process-wide controller via `SyncAutoHolder.get(context)` — the
 * exact same singleton `BackupViewModel` and reader triggers use — and collects
 * `events` so conflicts surface on ANY screen (shelf, reader, settings, backup),
 * not only while `BackupScreen` is visible. `BackupScreen` intentionally no longer
 * renders its own copy of the `Event.Conflict` dialog, so there is never a double
 * dialog stacked on the backup page.
 *
 * Resolution calls `syncAuto.resolveConflicts(choices)` (or `cancelConflictResolution()`),
 * which clears `pendingConflict` and flips `events` away from `Event.Conflict`,
 * closing the dialog automatically.
 */
@Composable
fun SyncConflictHost() {
    val context = LocalContext.current
    val syncAuto = remember(context) { SyncAutoHolder.get(context) }
    val event by syncAuto.events.collectAsStateWithLifecycle()

    val conflictEvent = event as? SyncAutoController.Event.Conflict ?: return
    val pending = conflictEvent.pending
    val conflicts = pending.plan.conflicts
    if (conflicts.isEmpty()) return

    val choices = remember(conflictEvent.at, conflicts) {
        mutableStateMapOf<String, ProgressChoice>().apply {
            conflicts.forEach { put(it.bookKey, it.suggested) }
        }
    }

    AlertDialog(
        onDismissRequest = { syncAuto.cancelConflictResolution() },
        title = { Text(t("Reading positions differ")) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    t("Choose which position to keep for each book."),
                    style = MaterialTheme.typography.bodyMedium,
                )
                // One-tap "keep this device" / "keep remote" shortcuts for every book.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(
                        onClick = {
                            syncAuto.resolveConflicts(
                                conflicts.associate { it.bookKey to ProgressChoice.KEEP_LOCAL },
                            )
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(t("This device"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    TextButton(
                        onClick = {
                            syncAuto.resolveConflicts(
                                conflicts.associate { it.bookKey to ProgressChoice.TAKE_REMOTE },
                            )
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(t("Remote"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                conflicts.forEach { conflict ->
                    SyncConflictHostRow(
                        conflict = conflict,
                        title = pending.titles[conflict.bookKey] ?: conflict.bookKey,
                        choice = choices[conflict.bookKey] ?: conflict.suggested,
                        onChoice = { choices[conflict.bookKey] = it },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { syncAuto.resolveConflicts(choices.toMap()) },
            ) { Text(t("Apply")) }
        },
        dismissButton = {
            TextButton(
                onClick = { syncAuto.cancelConflictResolution() },
            ) { Text(t("Cancel")) }
        },
    )
}

@Composable
private fun SyncConflictHostRow(
    conflict: ProgressConflict,
    title: String,
    choice: ProgressChoice,
    onChoice: (ProgressChoice) -> Unit,
) {
    Column(modifier = Modifier.padding(top = 4.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            SyncConflictHostOption(
                label = t("This device") + " · " + syncConflictPercent(conflict.localFraction),
                selected = choice == ProgressChoice.KEEP_LOCAL,
                modifier = Modifier.weight(1f),
                onClick = { onChoice(ProgressChoice.KEEP_LOCAL) },
            )
            SyncConflictHostOption(
                label = t("Remote") + " · " + syncConflictPercent(conflict.remoteFraction),
                selected = choice == ProgressChoice.TAKE_REMOTE,
                modifier = Modifier.weight(1f),
                onClick = { onChoice(ProgressChoice.TAKE_REMOTE) },
            )
        }
    }
}

@Composable
private fun SyncConflictHostOption(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier.clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun syncConflictPercent(fraction: Double): String =
    "${(fraction.coerceIn(0.0, 1.0) * 100).roundToInt()}%"
