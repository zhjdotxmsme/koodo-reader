package com.koodoreader.reader.epubhost

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.koodoreader.core.designsystem.SpaceTokens
import com.koodoreader.feature.translate.FullTextTranslationMode
import com.koodoreader.feature.translate.FullTextTranslationState
import com.koodoreader.feature.translate.SegmentStatus
import com.koodoreader.feature.translate.TranslationJobStatus
import com.koodoreader.feature.translate.TranslationSegment
import com.koodoreader.reader.shell.ReaderPageGesture
import com.koodoreader.reader.shell.ReaderPageGestures
import com.koodoreader.reader.shell.t

/**
 * P1-2 全文翻译渲染层（与 [ParagraphModeLayer] 同级的阅读模式图层）：
 *  * [FullTextTranslationMode.INLINE]  — 对照·段后插译（原文段后跟译文）
 *  * [FullTextTranslationMode.SPLIT]   — 对照·双栏（原文 | 译文）
 *  * [FullTextTranslationMode.REPLACE] — 替换·整章换文（仅译文，失败段回退原文）
 *
 * 分段直接来自引擎的 [FullTextTranslationState.segments]（= [ParagraphMode.split] 的产物），
 * 与段落模式一致；未完成的段落显示进度提示，「单段失败降级为原文」。
 */
@Composable
fun FullTextTranslationLayer(
    session: ReaderSession,
    chapter: Int,
    state: FullTextTranslationState,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onToggleChrome: () -> Unit,
    onOpenTranslateSettings: () -> Unit,
) {
    val chapterLabel = session.chapterLabel(chapter).takeIf { it.isNotBlank() }
        ?: "${t("Chapter")} ${chapter + 1}"
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .pointerInput(chapter) {
                detectTapGestures { offset ->
                    when (ReaderPageGestures.onTap(offset.x, size.width.toFloat())) {
                        ReaderPageGesture.PREV_PAGE -> if (chapter > 0) onPrevChapter() else Unit
                        ReaderPageGesture.NEXT_PAGE -> if (chapter < session.chapterCount - 1) onNextChapter() else Unit
                        ReaderPageGesture.TOGGLE_CHROME -> onToggleChrome()
                        ReaderPageGesture.SELECT -> Unit
                    }
                }
            }
            .padding(horizontal = 20.dp),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Header: chapter + progress
            Spacer(Modifier.height(SpaceTokens.md.dp))
            Text(chapterLabel, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(SpaceTokens.xs.dp))
            val needsKey = state.status == TranslationJobStatus.NEEDS_CREDENTIALS
            if (needsKey) {
                Text(
                    text = state.detail ?: "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(SpaceTokens.xs.dp))
                TextButton(onClick = onOpenTranslateSettings) { Text(t("Settings")) }
            } else if (state.isInFlight || state.total > 0) {
                Text(
                    text = buildString {
                        append(state.done).append(" / ").append(state.total)
                        if (state.failed > 0) {
                            append("  · ").append(state.failed).append(' ').append(t("Translation failed"))
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(SpaceTokens.xs.dp))
                LinearProgressIndicator(
                    progress = { state.progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp),
                )
            }
            Spacer(Modifier.height(SpaceTokens.md.dp))

            val segments = state.segments
            when {
                segments.isEmpty() -> Text(t("Empty"), style = MaterialTheme.typography.bodyLarge)
                state.mode == FullTextTranslationMode.SPLIT -> SplitColumns(segments)
                state.mode == FullTextTranslationMode.REPLACE -> ReplaceColumn(segments)
                else -> InlineColumn(segments)
            }
        }
    }
}

/** 对照·段后插译：每个原文段后跟它的译文（或进度/失败提示）。 */
@Composable
private fun InlineColumn(segments: List<TranslationSegment>) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(segments) { segment ->
            Column(modifier = Modifier.padding(bottom = SpaceTokens.md.dp)) {
                Text(segment.text, style = MaterialTheme.typography.bodyLarge)
                when (segment.status) {
                    SegmentStatus.DONE -> TranslationText(
                        segment.translatedText.orEmpty(),
                        color = MaterialTheme.colorScheme.primary,
                    )

                    SegmentStatus.FAILED -> {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            t("Translation failed"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    else -> {
                        Spacer(Modifier.height(4.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(SpaceTokens.xs.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.width(14.dp).height(14.dp),
                                strokeWidth = 2.dp,
                            )
                            Text(
                                t("Translating"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 对照·双栏：左原文、右译文（各自独立滚动，行对齐按段序）。 */
@Composable
private fun SplitColumns(segments: List<TranslationSegment>) {
    Row(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .weight(0.5f)
                .fillMaxSize()
                .padding(end = SpaceTokens.sm.dp),
        ) {
            items(segments) { segment ->
                Text(
                    segment.text,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(bottom = SpaceTokens.md.dp),
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .width(1.dp)
                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        )
        LazyColumn(
            modifier = Modifier
                .weight(0.5f)
                .fillMaxSize()
                .padding(start = SpaceTokens.sm.dp),
        ) {
            items(segments) { segment ->
                Column(modifier = Modifier.padding(bottom = SpaceTokens.md.dp)) {
                    when (segment.status) {
                        SegmentStatus.DONE -> TranslationText(
                            segment.translatedText.orEmpty(),
                            color = MaterialTheme.colorScheme.primary,
                        )

                        SegmentStatus.FAILED -> Text(
                            segment.text, // 单段失败降级为原文
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )

                        else -> Text(
                            segment.text, // 未完成先显示原文占位
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** 替换·整章换文：仅译文滚动展示；失败/未完成段回退为原文。 */
@Composable
private fun ReplaceColumn(segments: List<TranslationSegment>) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(segments) { segment ->
            Column(modifier = Modifier.padding(bottom = SpaceTokens.md.dp)) {
                Text(segment.displayText, style = MaterialTheme.typography.bodyLarge)
                if (segment.status == SegmentStatus.FAILED) {
                    Text(
                        t("Translation failed"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

@Composable
private fun TranslationText(text: String, color: Color) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = color)
}
