package com.koodoreader.reader.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.koodoreader.core.designsystem.MotionTokens
import com.koodoreader.core.designsystem.SizeTokens
import com.koodoreader.core.designsystem.SpaceTokens
import com.koodoreader.core.ui.component.koodoPressScale
import com.koodoreader.core.ui.theme.KoodoMotion
import com.koodoreader.reader.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

object ReaderColorTokens {
    /**
     * The opacity of the chrome gradient at its opaque end.
     *
     * 80% — the toolbar must read as a distinct surface, but a fully opaque
     * band would be a hard edge cutting the page in half. At 80% the page
     * shows faintly through the chrome, so the toolbar feels like a sheet of
     * glass laid over the text rather than a wall pasted on top.
     */
    const val CHROME_ALPHA = 0.80f

    /** The opacity at the far (fully transparent) end of the gradient. */
    const val CHROME_ALPHA_FADE = 0f

    const val PROGRESS_TRACK_ALPHA = 0.12f

    /**
     * The opacity of a highlight band painted behind body text.
     *
     * 30% — see `HighlightPalette` in `:engine:annotate` for the full
     * rationale. Kept here as well because the reader chrome paints its own
     * highlights (selection previews) with the same rule.
     */
    const val HIGHLIGHT_ALPHA = 0.30f
}

/**
 * The reader's top toolbar.
 *
 * ## The gradient
 *
 * The toolbar is not a solid bar: it is a vertical gradient that starts at
 * 80% opacity of the reader's own surface colour and fades to fully
 * transparent. The text underneath therefore dissolves into the chrome
 * instead of being cut off by it — which is the whole point of the
 * immersive reader: the page is the content, the toolbar is a temporary
 * overlay on top of it.
 *
 * The gradient is drawn on a container that spans the status-bar height as
 * well, so the status bar's clock sits on the same wash as the toolbar and
 * the two read as one surface.
 *
 * ## The motion
 *
 * 200ms of fade + a slide from the top edge, on both entry and exit, using
 * the decelerate curve on entry and the accelerate curve on exit: the bar
 * arrives gently and leaves briskly.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderTopBar(
    visible: Boolean,
    title: @Composable () -> Unit,
    onBack: () -> Unit,
    onClose: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    barColor: Color = MaterialTheme.colorScheme.surface,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    showCloseButton: Boolean = true,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(MotionTokens.NORMAL, easing = KoodoMotion.Decelerate)) +
            slideInVertically(tween(MotionTokens.NORMAL, easing = KoodoMotion.Decelerate)) { -it },
        exit = fadeOut(tween(MotionTokens.NORMAL, easing = KoodoMotion.Accelerate)) +
            slideOutVertically(tween(MotionTokens.NORMAL, easing = KoodoMotion.Accelerate)) { -it },
    ) {
        // Solid reader-paper surface (no 80%->0% gradient): chrome must never
        // let body text show through icons. Background covers status bar inset.
        Box(
            Modifier
                .fillMaxWidth()
                .background(barColor)
                .statusBarsPadding(),
        ) {
            Column {
                TopAppBar(
                    title = title,
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(painterResource(R.drawable.ic_back), contentDescription = t("Back"), tint = contentColor)
                        }
                    },
                    actions = {
                        androidx.compose.runtime.CompositionLocalProvider(
                            androidx.compose.material3.LocalContentColor provides contentColor,
                        ) {
                            actions()
                        }
                        if (showCloseButton) {
                            IconButton(onClick = onClose) {
                                Icon(painterResource(R.drawable.ic_close), contentDescription = t("Close"), tint = contentColor)
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = barColor,
                        titleContentColor = contentColor,
                        navigationIconContentColor = contentColor,
                        actionIconContentColor = contentColor,
                    ),
                    // Outer Box already applied statusBarsPadding — passing the
                    // default here too caused double inset and squashed buttons.
                    windowInsets = WindowInsets(0, 0, 0, 0),
                )
                androidx.compose.material3.HorizontalDivider(
                    color = contentColor.copy(alpha = 0.08f),
                    thickness = 0.5.dp,
                )
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(14.dp)
                        .background(Brush.verticalGradient(listOf(barColor, Color.Transparent))),
                )
            }
        }
    }
}

/**
 * The reader's bottom progress strip.
 *
 * Mirrors [ReaderTopBar]: the gradient runs the other way (transparent at the
 * top, opaque at the bottom) so the strip dissolves into the page above it
 * and sits solidly on the navigation bar below.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ReaderBottomProgress(
    visible: Boolean,
    fraction: Float,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(MotionTokens.NORMAL, easing = KoodoMotion.Decelerate)) +
            slideInVertically(tween(MotionTokens.NORMAL, easing = KoodoMotion.Decelerate)) { it },
        exit = fadeOut(tween(MotionTokens.NORMAL, easing = KoodoMotion.Accelerate)) +
            slideOutVertically(tween(MotionTokens.NORMAL, easing = KoodoMotion.Accelerate)) { it },
    ) {
        Column(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility)
        ) {
            LinearProgressIndicator(
                progress = { fraction.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(SizeTokens.PROGRESS_STROKE.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = ReaderColorTokens.PROGRESS_TRACK_ALPHA),
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = SpaceTokens.md.dp, vertical = SpaceTokens.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                actions()
            }
        }
    }
}

/**
 * Clock + battery status for the reader footer.
 *
 * The reader chrome is a Compose overlay (not the page Canvas), so this is a
 * composable rather than a `View`/`onDraw` implementation: it keeps the
 * status text crisp at any density and follows the theme automatically.
 * The battery is read from the sticky `ACTION_BATTERY_CHANGED` broadcast on
 * the same 30 s tick as the clock, so no receiver has to be registered or
 * unregistered with the lifecycle.
 */
@Composable
fun ReaderStatusFooter(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val formatter = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    var clock by remember { mutableStateOf(formatter.format(Date())) }
    var battery by remember { mutableStateOf(batteryPercent(context)) }

    LaunchedEffect(Unit) {
        while (true) {
            clock = formatter.format(Date())
            battery = batteryPercent(context)
            delay(30_000L)
        }
    }

    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(clock, style = MaterialTheme.typography.labelSmall)
        battery?.let { percent ->
            BatteryGlyph(percent)
            Text("$percent%", style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** Sticky battery broadcast; `null` when the platform does not report it. */
private fun batteryPercent(context: Context): Int? {
    val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        ?: return null
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    if (level < 0 || scale <= 0) return null
    return (level * 100 / scale).coerceIn(0, 100)
}

/** A 20×10 dp battery outline with a proportional fill. */
@Composable
private fun BatteryGlyph(percent: Int, modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.onSurface
    Canvas(modifier.size(width = 20.dp, height = 10.dp)) {
        val stroke = 1.dp.toPx()
        val tipWidth = 2.dp.toPx()
        val bodyWidth = size.width - tipWidth - stroke
        drawRoundRect(
            color = color,
            size = Size(bodyWidth, size.height),
            cornerRadius = CornerRadius(2.dp.toPx()),
            style = Stroke(stroke),
        )
        drawRect(
            color = color,
            topLeft = Offset(bodyWidth + stroke, size.height * 0.3f),
            size = Size(tipWidth, size.height * 0.4f),
        )
        val fillWidth = (bodyWidth - stroke * 3) * (percent / 100f)
        if (fillWidth > 0f) {
            drawRect(
                color = color,
                topLeft = Offset(stroke * 1.5f, stroke * 1.5f),
                size = Size(fillWidth, size.height - stroke * 3),
            )
        }
    }
}

/**
 * Reeden-style bottom reader chrome on an opaque reading-paper surface:
 *
 * 1. Four live stats columns (duration, progress + remaining time, reading
 *    speed, notes count — tapping notes opens the annotations sheet).
 * 2. Draggable progress slider flanked by 「上一章」/「下一章」.
 * 3. Four navigation buttons: 目录 / 笔记 / 夜间 / 设置.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ReaderBottomControlBar(
    visible: Boolean,
    fraction: Float,
    onSeekFraction: (Float) -> Unit,
    stats: List<Triple<String, String, (() -> Unit)?>>, // exactly 4 (value, label, onClick?)
    prevLabel: String,
    nextLabel: String,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
    tocLabel: String,
    notesLabel: String,
    nightLabel: String,
    settingsLabel: String,
    isNight: Boolean,
    onOpenToc: () -> Unit,
    onOpenNotes: () -> Unit,
    onToggleNight: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    barColor: Color = MaterialTheme.colorScheme.surface,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    accentColor: Color = MaterialTheme.colorScheme.primary,
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(MotionTokens.NORMAL, easing = KoodoMotion.Decelerate)) +
            slideInVertically(tween(MotionTokens.NORMAL, easing = KoodoMotion.Decelerate)) { it },
        exit = fadeOut(tween(MotionTokens.NORMAL, easing = KoodoMotion.Accelerate)) +
            slideOutVertically(tween(MotionTokens.NORMAL, easing = KoodoMotion.Accelerate)) { it },
    ) {
        Column(Modifier.fillMaxWidth()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(18.dp)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, barColor))),
            )
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(barColor)
                    .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility),
            ) {
            androidx.compose.material3.HorizontalDivider(
                color = contentColor.copy(alpha = 0.10f),
                thickness = 0.5.dp,
            )
            // 1. Four stats columns
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                stats.take(4).forEach { (value, label, onClick) ->
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                            .padding(horizontal = 2.dp, vertical = 2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = value,
                            fontSize = 13.sp,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                            color = contentColor,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = label,
                            fontSize = 10.sp,
                            color = contentColor.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            // 2. Chapter prev/next + draggable slider
            var dragFraction by remember { mutableStateOf<Float?>(null) }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.material3.TextButton(
                    onClick = onPrevChapter,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(prevLabel, fontSize = 13.sp, color = contentColor, maxLines = 1)
                }
                androidx.compose.material3.Slider(
                    value = (dragFraction ?: fraction).coerceIn(0f, 1f),
                    onValueChange = { dragFraction = it },
                    onValueChangeFinished = {
                        dragFraction?.let(onSeekFraction)
                        dragFraction = null
                    },
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 6.dp)
                        .height(32.dp),
                    colors = androidx.compose.material3.SliderDefaults.colors(
                        thumbColor = accentColor,
                        activeTrackColor = accentColor,
                        inactiveTrackColor = accentColor.copy(alpha = 0.20f),
                    ),
                )
                androidx.compose.material3.TextButton(
                    onClick = onNextChapter,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(nextLabel, fontSize = 13.sp, color = contentColor, maxLines = 1)
                }
            }
            // 3. Bottom four nav icons
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            ) {
                val items = listOf(
                    Triple(tocLabel, R.drawable.ic_r_list, onOpenToc),
                    Triple(notesLabel, R.drawable.ic_r_edit, onOpenNotes),
                    Triple(nightLabel, if (isNight) R.drawable.ic_r_sun else R.drawable.ic_r_moon, onToggleNight),
                    Triple(settingsLabel, R.drawable.ic_r_settings, onOpenSettings),
                )
                items.forEach { (label, icon, action) ->
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = action)
                            .padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            painter = painterResource(icon),
                            contentDescription = label,
                            tint = contentColor,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = label,
                            fontSize = 11.sp,
                            color = contentColor,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            }
        }
    }
}
