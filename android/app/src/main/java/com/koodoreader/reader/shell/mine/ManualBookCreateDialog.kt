package com.koodoreader.reader.shell.mine

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed

/**
 * Pure dialog for manually creating a metadata-only book record (e.g. a paper
 * book with no local file). Calls [onCreate] with trimmed strings and a
 * non-negative [totalPages]; the caller persists the book and closes the dialog.
 */
@Composable
fun ManualBookCreateDialog(
    onDismiss: () -> Unit,
    onCreate: (title: String, author: String, publisher: String, totalPages: Int) -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var author by remember { mutableStateOf("") }
    var publisher by remember { mutableStateOf("") }
    var pagesInput by remember { mutableStateOf("") }

    val parsedPages = pagesInput.trim().toIntOrNull()
    val pagesValid = pagesInput.trim().isEmpty() || (parsedPages != null && parsedPages >= 0)
    val totalPages = (parsedPages ?: 0).coerceAtLeast(0)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Create book manually")) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(t("Book title")) },
                )
                Spacer(Modifier.padding(top = 8.dp))
                OutlinedTextField(
                    value = author,
                    onValueChange = { author = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(t("Author")) },
                )
                Spacer(Modifier.padding(top = 8.dp))
                OutlinedTextField(
                    value = publisher,
                    onValueChange = { publisher = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(t("Publisher")) },
                )
                Spacer(Modifier.padding(top = 8.dp))
                OutlinedTextField(
                    value = pagesInput,
                    onValueChange = { value -> if (value.all { it.isDigit() } || value.isEmpty()) pagesInput = value },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(t("Total pages (optional)")) },
                    placeholder = { Text("0") },
                    isError = !pagesValid,
                )
                Spacer(Modifier.padding(top = 12.dp))
                Text(
                    text = t("A manually created book has no local file. It can be used to record paper-book reading progress, reading time, notes and reviews."),
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = Reed.secondaryText,
                    textAlign = TextAlign.Start,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = title.trim().isNotEmpty() && pagesValid,
                onClick = {
                    onCreate(title.trim(), author.trim(), publisher.trim(), totalPages)
                },
            ) { Text(t("Create")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(t("Cancel")) }
        },
    )
}
