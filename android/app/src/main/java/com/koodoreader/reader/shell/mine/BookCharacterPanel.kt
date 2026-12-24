package com.koodoreader.reader.shell.mine

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koodoreader.reader.shell.org.BookCharacter
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedCard
import java.util.UUID

/**
 * Pure character-management panel (list + add/edit dialog).
 * State is owned by the caller (e.g. `BookCharacterStore`); this composable
 * never reads or writes SharedPreferences itself.
 */
@Composable
fun BookCharacterPanel(
    bookKey: String,
    characters: List<BookCharacter>,
    onUpsert: (BookCharacter) -> Unit,
    onDelete: (String) -> Unit,
    onFindInBook: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var editingTarget by remember { mutableStateOf<BookCharacter?>(null) }
    var dialogOpen by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = t("Characters"),
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = Reed.primaryText,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = {
                editingTarget = null
                dialogOpen = true
            }) {
                Text("+ " + t("Add character"))
            }
        }

        if (characters.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 28.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = t("No characters recorded yet"),
                        fontSize = 14.sp,
                        color = Reed.secondaryText,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.padding(top = 6.dp))
                    Button(onClick = {
                        editingTarget = null
                        dialogOpen = true
                    }) {
                        Text("+ " + t("Add character"))
                    }
                }
            }
        } else {
            characters.forEach { character ->
                ReedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            text = character.name,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = Reed.primaryText,
                        )
                        if (character.role.isNotBlank()) {
                            Text(
                                text = character.role,
                                fontSize = 13.sp,
                                color = Reed.primary,
                                modifier = Modifier.padding(top = 3.dp),
                            )
                        }
                        if (character.note.isNotBlank()) {
                            Text(
                                text = character.note,
                                fontSize = 14.sp,
                                color = Reed.primaryText,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                        if (character.relations.isNotBlank()) {
                            Text(
                                text = t("Relationships") + "：" + character.relations,
                                fontSize = 13.sp,
                                color = Reed.secondaryText,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                        Row(
                            modifier = Modifier.padding(top = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            TextButton(onClick = {
                                editingTarget = character
                                dialogOpen = true
                            }) { Text(t("Edit")) }
                            TextButton(onClick = { onDelete(character.id) }) {
                                Text(t("Delete"), color = Reed.danger)
                            }
                            TextButton(
                                onClick = { onFindInBook(character.name) },
                                enabled = character.name.isNotBlank(),
                            ) { Text(t("Find in book")) }
                        }
                    }
                }
            }
        }
    }

    if (dialogOpen) {
        CharacterEditDialog(
            bookKey = bookKey,
            initial = editingTarget,
            onDismiss = { dialogOpen = false },
            onSave = { saved ->
                onUpsert(saved)
                dialogOpen = false
            },
        )
    }
}

@Composable
private fun CharacterEditDialog(
    bookKey: String,
    initial: BookCharacter?,
    onDismiss: () -> Unit,
    onSave: (BookCharacter) -> Unit,
) {
    var name by remember(bookKey) { mutableStateOf(initial?.name.orEmpty()) }
    var role by remember(bookKey) { mutableStateOf(initial?.role.orEmpty()) }
    var note by remember(bookKey) { mutableStateOf(initial?.note.orEmpty()) }
    var relations by remember(bookKey) { mutableStateOf(initial?.relations.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (initial == null) t("Add character") else t("Edit character"))
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(t("Name")) },
                )
                Spacer(Modifier.padding(top = 6.dp))
                OutlinedTextField(
                    value = role,
                    onValueChange = { role = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(t("Role / identity")) },
                )
                Spacer(Modifier.padding(top = 6.dp))
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    label = { Text(t("Introduction / note")) },
                )
                Spacer(Modifier.padding(top = 6.dp))
                OutlinedTextField(
                    value = relations,
                    onValueChange = { relations = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    label = { Text(t("Relationships")) },
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.trim().isNotEmpty(),
                onClick = {
                    onSave(
                        BookCharacter(
                            id = initial?.id?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
                            name = name.trim(),
                            role = role.trim(),
                            note = note,
                            relations = relations,
                        ),
                    )
                },
            ) { Text(t("Save")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(t("Cancel")) }
        },
    )
}
