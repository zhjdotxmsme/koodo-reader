package com.koodoreader.reader.font

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koodoreader.engine.font.UnihanCardInfo
import com.koodoreader.reader.shell.FontManager

/**
 * Offline Unihan recognition block inside the dictionary bubble: shows pinyin,
 * strokes, Kangxi radical, NFC/PUA notes and explicit-tap copy buttons whenever
 * the looked-up headword is a single CJK character (works with zero MDX installed).
 */
@Composable
fun UnihanCardContent(
    headword: String,
    contentColor: Color,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var info by remember(headword) { mutableStateOf<UnihanCardInfo?>(null) }

    LaunchedEffect(headword) {
        info = if (UnihanLookup.isCardCandidate(headword)) {
            UnihanLookup.lookupCard(context, headword)
        } else null
    }

    val card = info ?: return
    val store = remember { RareFontPackStore.get(context) }
    val baseTypeface = remember { FontManager.typefaceFor(context, null) }
    val chainTypeface = remember(card.codePoint, baseTypeface) {
        val slices = store.activeInstalledSlicesForCodePoints(
            codePoints = listOf(card.codePoint),
            primaryTypeface = baseTypeface,
            limit = 60,
        )
        RareFontTypefaceChain.build(
            context = context,
            primaryTypeface = baseTypeface,
            fontKey = null,
            genericRole = "serif",
            activeSlices = slices,
            sliceFileProvider = { store.sliceFile(it) },
        )
    }

    Column(
        modifier = modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp),
    ) {
        HorizontalDivider(color = contentColor.copy(alpha = 0.16f), modifier = Modifier.padding(vertical = 4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = card.charText,
                fontSize = 44.sp,
                lineHeight = 50.sp,
                color = contentColor,
                fontFamily = chainTypeface?.let { FontFamily(it) },
                modifier = Modifier.size(56.dp).padding(4.dp),
            )
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = card.pinyinDisplay,
                    color = contentColor,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.size(2.dp))
                Text(
                    text = card.hexLabel + " · " + card.strokesText,
                    color = contentColor.copy(alpha = 0.8f),
                    fontSize = 12.sp,
                )
            }
        }
        Spacer(Modifier.size(4.dp))
        Text(text = card.radicalText, color = contentColor.copy(alpha = 0.9f), fontSize = 13.sp)
        if (card.readingNote.isNotBlank()) {
            Text(
                text = card.readingNote,
                color = contentColor.copy(alpha = 0.68f),
                fontSize = 11.sp,
                lineHeight = 15.sp,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Row(modifier = Modifier.fillMaxWidth().padding(top = 2.dp)) {
            TextButton(
                onClick = { clipboard.setText(AnnotatedString(card.charText)) },
                modifier = Modifier.padding(end = 4.dp),
            ) {
                Text("复制字", fontSize = 12.sp, color = contentColor)
            }
            if (card.pinyinDisplay.isNotBlank() && card.pinyinDisplay.all { it.code < 128 || it.isLetter() }) {
                TextButton(onClick = { clipboard.setText(AnnotatedString(card.pinyinDisplay)) }) {
                    Text("复制拼音", fontSize = 12.sp, color = contentColor)
                }
            }
            Text(
                text = "离线字音档案",
                fontSize = 11.sp,
                color = contentColor.copy(alpha = 0.55f),
                modifier = Modifier.align(Alignment.CenterVertically).padding(start = 4.dp),
            )
        }
    }
}
