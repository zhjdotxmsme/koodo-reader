package com.koodoreader.reader.shell.mine

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed

/**
 * Pure star-rating + book-review editor dialog (no DB writes of its own).
 * The caller persists `(stars, reviewText.trim())` in [onSave] (e.g. via
 * `com.koodoreader.reader.shell.notes.saveBookReview`) and dismisses the dialog.
 */
@Composable
fun BookReviewEditorDialog(
    bookKey: String,
    bookName: String,
    initialStars: Int,
    initialText: String,
    onDismiss: () -> Unit,
    onSave: (stars: Int, reviewText: String) -> Unit,
) {
    var stars by remember(bookKey) { mutableIntStateOf(initialStars.coerceIn(0, 5)) }
    var reviewText by remember(bookKey) { mutableStateOf(initialText) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (initialText.isNotBlank()) t("Edit book review") else t("Write book review"))
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (bookName.isNotBlank()) {
                    Text(
                        text = bookName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Reed.primaryText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    modifier = Modifier.padding(top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    (1..5).forEach { index ->
                        val selected = index <= stars
                        Text(
                            text = if (selected) "★" else "☆",
                            fontSize = 30.sp,
                            color = if (selected) Color(0xFFF5A623) else Reed.secondaryText,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable {
                                    // Tapping the current star count clears back to unrated.
                                    stars = if (stars == index) 0 else index
                                }
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                        )
                    }
                }
                Text(
                    text = if (stars > 0) {
                        t("{n} stars").replace("{n}", stars.toString())
                    } else {
                        t("Unrated")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = Reed.secondaryText,
                    modifier = Modifier.padding(top = 4.dp, bottom = 10.dp),
                )
                OutlinedTextField(
                    value = reviewText,
                    onValueChange = { reviewText = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 5,
                    placeholder = { Text(t("Write your review...")) },
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = reviewText.trim().isNotEmpty() || stars > 0,
                onClick = { onSave(stars, reviewText.trim()) },
            ) {
                Text(t("Save"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(t("Cancel"))
            }
        },
    )
}
