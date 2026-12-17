package com.koodoreader.reader.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.koodoreader.core.designsystem.SpaceTokens
import com.koodoreader.engine.annotate.AnnotationPopupGeometry
import com.koodoreader.engine.annotate.AnnotationPopupPlacement
import com.koodoreader.engine.annotate.AnnotationPopupStyle
import com.koodoreader.engine.annotate.HighlightPalette
import com.koodoreader.reader.shell.t

/**
 * What one open annotation popup shows (P0-7).
 *
 * The card displays the note's own content — the selected excerpt, the
 * attached note text, its colour chip and its tags — regardless of which of
 * the four shapes it wears. The shape only changes radius / tail / fold; it
 * never hides information, so switching styles mid-read is lossless.
 */
data class AnnotationPopupContent(
    val excerpt: String,
    val noteText: String,
    /** The stored Room colour value (code 1..8 or packed ARGB). */
    val storedColor: Long?,
    val tags: List<String>,
    val chapter: String,
)

/**
 * The annotation popup card, drawn in one of the four P0-7 shapes.
 *
 * Placement (flip, clamp, tail) is decided by [AnnotationPopupGeometry]; this
 * composable only *draws* the card at the returned rect. The card is placed
 * inside a [Box] that already spans the reader surface, with `offset`
 * applied by the caller.
 *
 * @param placement where [AnnotationPopupGeometry.place] put the card.
 * @param style which of the four shapes to draw.
 * @param onDismiss tap-outside / close request.
 * @param onStyleChange the reader offers the other three shapes in a row, so
 *   the user can switch without opening Settings.
 */
@Composable
fun AnnotationPopupCard(
    content: AnnotationPopupContent,
    placement: AnnotationPopupPlacement,
    style: AnnotationPopupStyle,
    onDismiss: () -> Unit,
    onStyleChange: (AnnotationPopupStyle) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current.density
    val spec = AnnotationPopupGeometry.spec(style, density)
    val elevation = spec.elevationDp.dp

    // The card colour follows the annotation colour so the popup reads as
    // belonging to the highlight it floats over.
    val accentRgb = (HighlightPalette.paintArgb(content.storedColor, dark = false) and 0xFFFFFF)
    val accent = Color(0xFF000000 or accentRgb)

    Surface(
        modifier = modifier
            .widthIn(max = Dp.Unspecified),
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = elevation,
        shadowElevation = elevation,
        shape = popupShape(style, spec.cornerRadiusPx.dp),
    ) {
        Column(
            modifier = Modifier
                .padding(
                    horizontal = pxToDp(spec.paddingHorizontalPx),
                    vertical = pxToDp(spec.paddingVerticalPx),
                )
                .widthIn(max = pxToDp(placement.width)),
        ) {
            if (style == AnnotationPopupStyle.STICKY) {
                // The fold is cosmetic: a darker triangle in the top corner,
                // drawn as a small box that overlaps the card's corner.
                Box(
                    modifier = Modifier
                        .size(pxToDp(spec.stickyFoldPx))
                        .align(Alignment.End)
                        .clip(androidx.compose.foundation.shape.GenericShape { size, _ ->
                            val fold = size.minDimension
                            addPath(
                                Path().apply {
                                    moveTo(0f, 0f)
                                    lineTo(fold, 0f)
                                    lineTo(fold, fold)
                                    close()
                                },
                            )
                        })
                        .background(accent.copy(alpha = 0.35f)),
                )
            }
            // Header row: colour chip + chapter + style switcher.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.widthIn(max = pxToDp(placement.width)),
            ) {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(accent),
                )
                Spacer(Modifier.width(SpaceTokens.sm.dp))
                Text(
                    text = content.chapter,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                // Style dots: tap to switch between the four shapes.
                Row {
                    AnnotationPopupStyle.entries.forEach { candidate ->
                        val selected = candidate == style
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                                )
                                .clickable { onStyleChange(candidate) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = styleInitial(candidate),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                    }
                }
            }

            Spacer(Modifier.height(SpaceTokens.sm.dp))
            Text(
                text = content.excerpt,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
            if (content.noteText.isNotBlank()) {
                Spacer(Modifier.height(SpaceTokens.xs.dp))
                Text(
                    text = content.noteText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (content.tags.isNotEmpty()) {
                Spacer(Modifier.height(SpaceTokens.xs.dp))
                Text(
                    text = content.tags.joinToString("  ") { "#$it" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(SpaceTokens.xs.dp))
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                Text(t("Close"))
            }
        }
    }
}

/**
 * A tiny one-letter label for the style dot (paper / bubble / sticky / classic).
 *
 * It is `@Composable` because it looks the label up through `t()`, which is
 * itself composable.
 */
@Composable
private fun styleInitial(style: AnnotationPopupStyle): String = when (style) {
    AnnotationPopupStyle.PAPER_SLIP -> t("Paper slip").take(1)
    AnnotationPopupStyle.BUBBLE -> t("Bubble").take(1)
    AnnotationPopupStyle.STICKY -> t("Sticky note").take(1)
    AnnotationPopupStyle.CLASSIC -> t("Classic").take(1)
}

/** The Compose [Shape] for a popup style; the sticky note uses the fold only. */
private fun popupShape(@Suppress("UNUSED_PARAMETER") style: AnnotationPopupStyle, radius: Dp): Shape =
    androidx.compose.foundation.shape.RoundedCornerShape(radius)

@Composable
private fun pxToDp(px: Float): Dp = with(LocalDensity.current) { px.toDp() }
