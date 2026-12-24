package com.koodoreader.reader.shell.mine

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.ReedIcon
import kotlin.math.roundToInt

private val PaperBg = Color(0xFFF8F4EC)
private val PaperCard = Color(0xFFFFFFFF)
private val PaperInk = Color(0xFF2D2833)
private val PaperSubtleInk = Color(0xFF6E6678)
private val PaperPurple = Color(0xFF6B2D90)

/**
 * Reading-record screen for books without a local file (paper books / manual
 * entries). Pure UI: slider changes and button taps are delegated to callbacks.
 */
@Composable
fun OfflineBookRecordScreen(
    bookTitle: String,
    author: String,
    fraction: Float,
    totalPages: Int,
    onProgressChange: (Float) -> Unit,
    onBack: () -> Unit,
    onOpenNotes: () -> Unit,
    onWriteReview: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val safeFraction = fraction.coerceIn(0f, 1f)
    val percent = (safeFraction * 100f).roundToInt()
    val estimatedPage = if (totalPages > 0) {
        (safeFraction * totalPages).roundToInt().coerceIn(1, totalPages)
    } else {
        0
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(PaperBg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = PaperCard,
            shadowElevation = 2.dp,
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ReedIcon(
                    resId = R.drawable.ic_r_book_open,
                    modifier = Modifier.size(52.dp),
                    tint = PaperPurple,
                )
                Spacer(Modifier.padding(top = 12.dp))
                Text(
                    text = bookTitle.ifBlank { t("Untitled") },
                    fontSize = 21.sp,
                    lineHeight = 28.sp,
                    fontWeight = FontWeight.Bold,
                    color = PaperInk,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                if (author.isNotBlank()) {
                    Text(
                        text = author,
                        fontSize = 14.sp,
                        color = PaperSubtleInk,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                Surface(
                    color = PaperPurple.copy(alpha = 0.10f),
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.padding(top = 14.dp),
                ) {
                    Text(
                        text = t("No local book file · Reading record mode"),
                        fontSize = 12.sp,
                        color = PaperPurple,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }

                Spacer(Modifier.padding(top = 24.dp))
                Text(
                    text = "$percent%",
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold,
                    color = PaperInk,
                )
                Text(
                    text = t("Progress"),
                    fontSize = 13.sp,
                    color = PaperSubtleInk,
                    modifier = Modifier.padding(top = 2.dp),
                )
                Slider(
                    value = safeFraction,
                    onValueChange = { value -> onProgressChange(value.coerceIn(0f, 1f)) },
                    valueRange = 0f..1f,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    colors = SliderDefaults.colors(
                        thumbColor = PaperPurple,
                        activeTrackColor = PaperPurple,
                        inactiveTrackColor = PaperPurple.copy(alpha = 0.16f),
                    ),
                )
                if (totalPages > 0) {
                    Text(
                        text = t("About page {page} / {total} pages")
                            .replace("{page}", estimatedPage.toString())
                            .replace("{total}", totalPages.toString()),
                        fontSize = 14.sp,
                        color = PaperSubtleInk,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }

                Spacer(Modifier.padding(top = 26.dp))
                Button(
                    onClick = onOpenNotes,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PaperPurple,
                        contentColor = Color.White,
                    ),
                ) {
                    Text(t("Notes / View notes"))
                }
                Spacer(Modifier.padding(top = 10.dp))
                OutlinedButton(
                    onClick = onWriteReview,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(t("Write book review"), color = PaperPurple)
                }
                Spacer(Modifier.padding(top = 6.dp))
                TextButton(onClick = onBack) {
                    Text(t("Back to bookshelf"), color = PaperSubtleInk)
                }
            }
        }
    }
}
