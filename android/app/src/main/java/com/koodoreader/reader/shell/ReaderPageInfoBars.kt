package com.koodoreader.reader.shell

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** User preferences for the always-on reading page header / footer. */
data class ReaderPageInfoSettings(
    val showHeader: Boolean = true,
    val showFooter: Boolean = true,
    val doubleTapLookup: Boolean = true,
)

class ReaderPageInfoPrefs(context: Context) {
    private val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): ReaderPageInfoSettings = ReaderPageInfoSettings(
        showHeader = sp.getBoolean(KEY_HEADER, true),
        showFooter = sp.getBoolean(KEY_FOOTER, true),
        doubleTapLookup = sp.getBoolean(KEY_DOUBLE_TAP_LOOKUP, true),
    )

    fun save(settings: ReaderPageInfoSettings) {
        sp.edit()
            .putBoolean(KEY_HEADER, settings.showHeader)
            .putBoolean(KEY_FOOTER, settings.showFooter)
            .putBoolean(KEY_DOUBLE_TAP_LOOKUP, settings.doubleTapLookup)
            .apply()
    }

    companion object {
        const val PREFS_NAME = "reader_page_info"
        const val KEY_HEADER = "show_header"
        const val KEY_FOOTER = "show_footer"
        const val KEY_DOUBLE_TAP_LOOKUP = "double_tap_lookup"
    }
}

data class ClockBatteryState(
    val clock: String,
    val batteryPercent: Int?,
)

@Composable
fun rememberClockBatteryState(): ClockBatteryState {
    val context = LocalContext.current
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var battery by remember { mutableIntStateOf(readBatteryLevel(context) ?: -1) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            battery = readBatteryLevel(context) ?: -1
            delay(15_000L)
        }
    }
    return ClockBatteryState(
        clock = ReaderPageInfoPolicy.formatClock(nowMs, use24Hour = true),
        batteryPercent = battery.takeIf { it >= 0 },
    )
}

private fun readBatteryLevel(context: Context): Int? {
    val intent: Intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    if (level < 0 || scale <= 0) return null
    return (level * 100f / scale).toInt().coerceIn(0, 100)
}

/** Battery outline with proportional inner fill and a right tip (Reeden style). */
@Composable
fun ReaderBatteryGlyph(
    percent: Int,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier.size(width = 22.dp, height = 11.dp)) {
        val stroke = 1.2.dp.toPx()
        val tipW = 2.dp.toPx()
        val bodyW = size.width - tipW - stroke
        drawRoundRect(
            color = color,
            topLeft = Offset(stroke / 2f, stroke / 2f),
            size = androidx.compose.ui.geometry.Size(bodyW - stroke, size.height - stroke),
            cornerRadius = CornerRadius(2.5.dp.toPx()),
            style = Stroke(stroke),
        )
        drawRoundRect(
            color = color,
            topLeft = Offset(bodyW - 0.5f.dp.toPx(), size.height * 0.3f),
            size = androidx.compose.ui.geometry.Size(tipW, size.height * 0.4f),
            cornerRadius = CornerRadius(1.dp.toPx()),
        )
        val innerW = ((bodyW - stroke * 2.5f) * (percent.coerceIn(0, 100) / 100f))
        if (innerW > 0f) {
            drawRect(
                color = color,
                topLeft = Offset(stroke * 1.5f, stroke * 1.5f),
                size = androidx.compose.ui.geometry.Size(innerW, size.height - stroke * 3f),
            )
        }
    }
}

/**
 * Always-on page header and footer, laid out strictly inside the immersive
 * [ReaderContentInsets] bands (above/below the body text area) and NEVER
 * reflowing text when the reading menu (`chromeVisible`) toggles.
 *
 * - Header: chapter title on the left, battery icon + clock on the right.
 * - Footer: clock on the left, `current / total` (or percent) on the right.
 *
 * Neither bar intercepts touches (no pointerInput / clickable modifiers), so
 * page-turn taps pass straight through to the reader below.
 */
@Composable
fun BoxScope.ReaderPageInfoBars(
    settings: ReaderPageInfoSettings,
    chromeVisible: Boolean,
    chapterTitle: String,
    currentPage: Int?,
    totalPages: Int?,
    fraction: Float,
    pageLabel: String,
    contentInsets: ReaderContentInsets,
    textColor: Color,
    horizontalPadding: Dp,
    modifier: Modifier = Modifier,
    headerTopOffsetDp: Dp? = null,
    footerBottomOffsetDp: Dp? = null,
) {
    if (chromeVisible) return
    val density = LocalDensity.current
    val cb = rememberClockBatteryState()
    val secondary = textColor.copy(alpha = 0.78f)

    if (settings.showHeader) {
        val bandPx = contentInsets.topPx
        val preferredPx = with(density) { ReaderPageInfoPolicy.PREFERRED_BAR_HEIGHT_DP.dp.roundToPx() }
        val barPx = ReaderPageInfoPolicy.barHeightPx(bandPx, preferredPx)
        val topOffsetDp = headerTopOffsetDp ?: with(density) {
            ReaderPageInfoPolicy.centredTopPaddingInBandPx(bandPx, barPx).toDp()
        }
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .then(modifier)
                .fillMaxWidth()
                .padding(
                    top = topOffsetDp,
                    start = horizontalPadding,
                    end = horizontalPadding,
                )
                .height(22.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = chapterTitle,
                color = secondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End,
            ) {
                cb.batteryPercent?.let { percent ->
                    ReaderBatteryGlyph(percent = percent, color = secondary)
                    Spacer(Modifier.width(6.dp))
                }
                Text(text = cb.clock, color = secondary, fontSize = 12.sp)
            }
        }
    }

    if (settings.showFooter) {
        val bandPx = contentInsets.bottomPx
        val preferredPx = with(density) { ReaderPageInfoPolicy.PREFERRED_BAR_HEIGHT_DP.dp.roundToPx() }
        val barPx = ReaderPageInfoPolicy.barHeightPx(bandPx, preferredPx)
        val bottomOffsetDp = footerBottomOffsetDp ?: with(density) {
            ReaderPageInfoPolicy.centredTopPaddingInBandPx(bandPx, barPx).toDp()
        }
        val label = ReaderPageInfoPolicy.rightProgressLabel(currentPage, totalPages, fraction, pageLabel)
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .then(modifier)
                .fillMaxWidth()
                .padding(
                    bottom = bottomOffsetDp,
                    start = horizontalPadding,
                    end = horizontalPadding,
                )
                .height(20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = cb.clock,
                color = textColor.copy(alpha = 0.85f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                fontStyle = FontStyle.Italic,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = label,
                color = textColor.copy(alpha = 0.85f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                fontStyle = FontStyle.Italic,
            )
        }
    }
}
