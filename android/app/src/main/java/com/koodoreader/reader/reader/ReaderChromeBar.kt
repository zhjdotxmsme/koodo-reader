package com.koodoreader.reader.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
/**
 * The P0-5 configurable header/footer bar.
 *
 * Pure presentation: the screen supplies [config] (the user's settings) and
 * [contextProvider] (what this book/state knows — page, titles, remaining
 * chars). The bar attaches the live [rememberBatteryPercent] itself, so a
 * book that does not know its chapter length simply omits those variables —
 * the render rules live in [HeaderChrome] and are unit-tested.
 *
 * [ChromePosition.TOP] bars sit at the top edge, BOTTOM at the bottom edge;
 * the caller decides the actual placement (this composable only draws the
 * strip).
 */
@Composable
fun ReaderChromeBar(
    config: HeaderChromeConfig,
    contextProvider: () -> HeaderContext,
    modifier: Modifier = Modifier,
) {
    if (!config.enabled || (config.left.isEmpty() && config.right.isEmpty())) return
    val battery = rememberBatteryPercent()
    // Re-computed on every recomposition: cheap string work, and it is what
    // makes spec item 5 hold — step a page and the "time left" re-renders.
    val line = HeaderChrome.render(
        config,
        contextProvider().copy(batteryPercent = battery),
    )
    val barHeight = (config.fontSizeSp + 10).dp
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(barHeight)
            .background(Color.Transparent)
            .padding(horizontal = 12.dp),
        contentAlignment = when (config.verticalAlign) {
            HeaderVerticalAlign.TOP -> Alignment.TopCenter
            HeaderVerticalAlign.CENTER -> Alignment.Center
            HeaderVerticalAlign.BOTTOM -> Alignment.BottomCenter
        },
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            if (line.left.isNotBlank()) {
                Text(
                    text = line.left,
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = config.fontSizeSp.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Start,
                    modifier = Modifier.weight(1f),
                )
            }
            if (line.right.isNotBlank()) {
                // Always reserve the left slot so the right side stays put.
                Text(
                    text = line.right,
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = config.fontSizeSp.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                )
            } else if (line.left.isNotBlank()) {
                Text(" ")
            }
        }
    }
}

