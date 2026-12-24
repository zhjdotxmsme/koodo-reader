package com.koodoreader.reader.shell

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koodoreader.engine.annotate.CfiAnchor
import com.koodoreader.engine.layout.CfiAddressing
import com.koodoreader.engine.layout.reader.TextLocation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

object BookmarkLogic {

    /** A bookmark belongs to the current page when both anchors are non-blank and equal. */
    fun bookmarkMatchesPosition(bookmarkCfi: String?, currentCfi: String): Boolean {
        if (bookmarkCfi.isNullOrBlank() || currentCfi.isBlank()) return false
        return bookmarkCfi.trim() == currentCfi.trim()
    }

    /**
     * True when [cfi] uses the native kernel's CFI shape (`[2, 0]` inner chain),
     * which foliate's DOM CFI resolver cannot resolve.
     */
    fun isNativeKernelCfi(cfi: String): Boolean {
        if (cfi.isBlank()) return false
        val point = runCatching { CfiAnchor.startPoint(cfi) }.getOrNull() ?: return false
        return CfiAddressing.fromCfi(point) != null
    }

    /**
     * Foliate's `epubcfi(/6/<spineStep>!...)` spine step (before `!`) → 0-based
     * section index, matching `CFI.fake.toIndex` in `epubcfi.js`.
     */
    fun foliateSpineIndex(cfi: String): Int? {
        val bang = cfi.indexOf('!')
        if (bang < 0) return null
        val beforeBang = cfi.substring(0, bang)
        val m = Regex("""/([0-9]+)(?:\[[^\]]*\])?$""").find(beforeBang) ?: return null
        val step = m.groupValues[1].toIntOrNull() ?: return null
        if (step <= 0) return null
        val index = step / 2 - 1
        return if (index >= 0) index else null
    }

    /**
     * A pull past the trigger threshold is a toggle: on a page without a
     * bookmark it adds one; on an already-bookmarked page it removes it
     * (Reedens physical pull-down bookmark contract).
     */
    fun pullBookmarkAction(commit: Boolean, alreadyBookmarked: Boolean): BookmarkPullAction = when {
        !commit -> BookmarkPullAction.NONE
        alreadyBookmarked -> BookmarkPullAction.REMOVE
        else -> BookmarkPullAction.ADD
    }

    /**
     * Percentage (0..1) stored on the note/bookmark row whose [Pair.first] is
     * [targetCfi]. Null when the row is absent or its percentage is invalid.
     */
    fun storedFractionForCfi(
        targetCfi: String,
        stored: List<Pair<String?, String?>>,
    ): Double? {
        if (targetCfi.isBlank()) return null
        for ((cfi, pct) in stored) {
            if (cfi != targetCfi) continue
            val value = pct?.toDoubleOrNull()
            if (value != null && value.isFinite() && value in 0.0..1.0) return value
        }
        return null
    }

    /**
     * Fallback whole-book fraction when a CFI cannot be resolved in the active
     * engine: stored note/bookmark percentage first, then native page position,
     * then 0.
     */
    fun fallbackFractionForCfi(
        targetCfi: String,
        stored: List<Pair<String?, String?>>,
        nativePage: Int? = null,
        nativePageCount: Int = 0,
    ): Double {
        storedFractionForCfi(targetCfi, stored)?.let { return it }
        if (nativePage != null && nativePageCount > 0) {
            return (nativePage.toDouble() / nativePageCount).coerceIn(0.0, 1.0)
        }
        return 0.0
    }

    /**
     * Maps a whole-book [fraction] (0..1) to a chapter id + character offset.
     * [chapters] is `(chapterId, charCount)` in reading order. Uses char counts
     * when available, otherwise distributes uniformly over chapter count.
     */
    fun textLocationForFraction(
        chapters: List<Pair<String, Int>>,
        fraction: Double,
    ): TextLocation {
        if (chapters.isEmpty()) return TextLocation("", 0)
        val frac = if (fraction.isFinite()) fraction.coerceIn(0.0, 1.0) else 0.0
        val lengths = chapters.map { it.second.coerceAtLeast(0) }
        val total = lengths.sumOf { it.toLong() }
        if (total > 0L) {
            val target = frac * total.toDouble()
            var accumulated = 0.0
            for (i in chapters.indices) {
                val len = lengths[i].toDouble()
                if (i == chapters.lastIndex || target <= accumulated + len) {
                    val within = (target - accumulated).toInt().coerceIn(0, lengths[i])
                    return TextLocation(chapters[i].first, within)
                }
                accumulated += len
            }
        }
        val index = (frac * chapters.size).toInt().coerceIn(0, chapters.lastIndex)
        val offset = if (frac >= 1.0) lengths[index].coerceAtLeast(0) else 0
        return TextLocation(chapters[index].first, offset)
    }
}

enum class BookmarkPullAction { ADD, REMOVE, NONE }

/**
 * Pure pull-down-to-bookmark gesture state machine (JVM unit-testable).
 *
 * Contract:
 * - Never starts from horizontal swipes (page turns), upward scrolls or when
 *   [canPull] is false on pointer down.
 * - Scrollable tracks only start pull when [atScrollTop] is true, so vertical
 *   page scrolling is never hijacked mid-page.
 * - [onUp] returns true ONLY when the pull was active and crossed the arming
 *   threshold (never a tap).
 */
class PullBookmarkGate(
    private val startSlopDp: Float = 26f,
    private val triggerRawDp: Float = 86f,
    private val directionRatio: Float = 1.3f,
    private val maxDampedDp: Float = 108f,
) {
    var active: Boolean = false
        private set
    var armed: Boolean = false
        private set
    var progress: Float = 0f
        private set
    private var rawDyDp: Float = 0f
    private var tracking: Boolean = false

    val isTracking: Boolean get() = tracking

    fun onDown(canPull: Boolean) {
        tracking = canPull
        active = false
        armed = false
        progress = 0f
        rawDyDp = 0f
    }

    /** Returns true once this gesture belongs to pull-to-bookmark. */
    fun onMove(dxPx: Float, dyPx: Float, density: Float, atScrollTop: Boolean): Boolean {
        if (!tracking) return false
        if (!active) {
            if (dyPx < -startSlopDp * density) {
                // Upward finger movement means scrolling/swiping; abandon pull
                // for the rest of this touch sequence.
                tracking = false
                return false
            }
            if (dyPx < startSlopDp * density) return false
            if (dyPx <= abs(dxPx) * directionRatio) return false
            if (!atScrollTop) return false
            active = true
        }
        rawDyDp = (dyPx / density.coerceAtLeast(0.5f)).coerceAtLeast(0f)
        val damped = dampedPullDp(rawDyDp, maxDampedDp)
        val triggerDamped = dampedPullDp(triggerRawDp, maxDampedDp).coerceAtLeast(1f)
        progress = (damped / triggerDamped).coerceIn(0f, 1.5f)
        armed = progress >= 1f
        return true
    }

    fun dampedDpNow(): Float = dampedPullDp(rawDyDp, maxDampedDp)

    /** Returns true iff bookmark should be committed, then resets. */
    fun onUp(): Boolean {
        val commit = active && armed
        reset()
        return commit
    }

    fun onCancel() {
        reset()
    }

    private fun reset() {
        tracking = false
        active = false
        armed = false
        progress = 0f
        rawDyDp = 0f
    }

    companion object {
        /** Two-stage rubber-band curve: 0..60dp at 0.72x, then gentler to cap. */
        fun dampedPullDp(rawDyDp: Float, maxDampedDp: Float = 108f): Float {
            if (rawDyDp <= 0f) return 0f
            val linearEnd = 60f
            val linear = linearEnd * 0.72f
            return if (rawDyDp <= linearEnd) {
                rawDyDp * 0.72f
            } else {
                (linear + (rawDyDp - linearEnd) * 0.3f).coerceAtMost(maxDampedDp)
            }
        }
    }
}

/**
 * Holds animated values for the pull-to-bookmark indicator and page translation.
 */
class BookmarkPullUiState {
    val offsetDp = Animatable(0f)
    var visible by mutableStateOf(false)
        private set
    var armed by mutableStateOf(false)
        private set
    var celebrating by mutableStateOf(false)
        private set
    var alreadyBookmarked by mutableStateOf(false)
        private set

    fun onPullMove(dampedDp: Float, armedState: Boolean, already: Boolean, scope: CoroutineScope, onArmHaptic: () -> Unit) {
        // Lock the baseline bookmark state for this pull gesture: on an
        // unbookmarked page `already` must not flip to true halfway through a
        // later sync, and vice versa.
        if (!visible) {
            alreadyBookmarked = already
        }
        scope.launch { offsetDp.snapTo(dampedDp) }
        visible = true
        if (armedState != armed) {
            armed = armedState
            if (armedState) onArmHaptic()
        }
    }

    fun onPullEnd(commit: Boolean, scope: CoroutineScope, onCommitHaptic: () -> Unit) {
        scope.launch {
            armed = false
            if (commit) onCommitHaptic()
            // Reeden springs the page back immediately on release — the ribbon
            // either stays in the corner (added) or retracts (removed). No
            // text banner and no 900ms hold.
            offsetDp.animateTo(
                0f,
                spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
            )
            celebrating = false
            visible = false
        }
    }

    fun cancelPull(scope: CoroutineScope) {
        scope.launch {
            armed = false
            celebrating = false
            offsetDp.animateTo(0f, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium))
            visible = false
        }
    }
}

@Composable
fun rememberBookmarkPullUiState(): BookmarkPullUiState = remember { BookmarkPullUiState() }

/**
 * Page-level pull-down gesture for pure Compose tracks (PDF page bitmaps,
 * native Canvas pages). Uses Initial pass so it sees touches before child tap
 * and horizontal-swipe detectors; it only consumes events once the vertical
 * pull claim threshold is crossed, which automatically cancels child taps.
 */
@Composable
fun Modifier.pagePullBookmarkGesture(
    gate: PullBookmarkGate,
    ui: BookmarkPullUiState,
    canStart: () -> Boolean,
    atScrollTop: () -> Boolean,
    alreadyBookmarked: () -> Boolean,
    onCommit: () -> Unit,
): Modifier {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val curCanStart by rememberUpdatedState(canStart)
    val curAtTop by rememberUpdatedState(atScrollTop)
    val curAlready by rememberUpdatedState(alreadyBookmarked)
    val curCommit by rememberUpdatedState(onCommit)
    val densityPx = LocalDensity.current.density

    return this.pointerInput(gate, ui, scope, densityPx) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            gate.onDown(curCanStart())
            var finished = false
            try {
                while (!finished) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.count { it.pressed } > 1) {
                        // Multi-finger pinch/zoom: never hijack.
                        if (gate.active) ui.cancelPull(scope)
                        gate.onCancel()
                        finished = true
                        break
                    }
                    val change = event.changes.firstOrNull { it.id == down.id }
                    if (change == null) {
                        finished = true
                    } else if (!change.pressed) {
                        val wasActive = gate.active
                        val commit = gate.onUp()
                        if (wasActive) {
                            change.consume()
                            ui.onPullEnd(commit, scope) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                            if (commit) curCommit()
                        }
                        finished = true
                    } else {
                        if (!curCanStart()) {
                            if (gate.active) ui.cancelPull(scope)
                            gate.onCancel()
                            finished = true
                            continue
                        }
                        val dx = change.position.x - down.position.x
                        val dy = change.position.y - down.position.y
                        val owned = gate.onMove(dx, dy, densityPx, curAtTop())
                        if (owned) {
                            change.consume()
                            ui.onPullMove(
                                gate.dampedDpNow(),
                                gate.armed,
                                curAlready(),
                                scope,
                            ) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        }
                    }
                }
            } catch (c: CancellationException) {
                gate.onCancel()
                throw c
            } catch (_: Exception) {
                gate.onCancel()
                ui.cancelPull(scope)
            }
        }
    }
}

/**
 * Persistent top-right bookmark ribbon (Reeden physical silk-ribbon style).
 *
 * - Drawn ONLY when [bookmarked] is true (`visible` acts as an extra master gate
 *   and is NEVER a reason to draw an empty outline bookmark on a clean page).
 * - Flush against the top screen edge (`y = 0`), narrow and solid in the reading
 *   theme's dark accent color — no border, no tile, no oversized hit box.
 * - Purely decorative when [onOpenList] is null (recommended so it never steals
 *   touches from the top chrome or page header).
 */
@Composable
fun BoxScope.BookmarkRibbonOverlay(
    visible: Boolean,
    bookmarked: Boolean,
    topPaddingDp: Int = 0,
    onOpenList: (() -> Unit)? = null,
    ribbonColor: Color = Color.Unspecified,
) {
    if (!visible || !bookmarked) return
    val effectiveColor = if (ribbonColor != Color.Unspecified) ribbonColor else MaterialTheme.colorScheme.primary
    val drop = remember { Animatable(0.01f) }
    LaunchedEffect(Unit) {
        drop.snapTo(0.01f)
        drop.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow))
    }

    val baseModifier = Modifier
        .align(Alignment.TopEnd)
        .padding(top = 0.dp, end = 6.dp)
        .size(width = 11.dp, height = 58.dp)
        .graphicsLayer {
            scaleY = drop.value
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0f)
        }
        .then(if (onOpenList != null) Modifier.clickable(onClick = { onOpenList() }) else Modifier)

    Canvas(modifier = baseModifier) {
        drawPhysicalBookmarkRibbon(effectiveColor)
    }
}

/**
 * Pull-down ribbon feedback at the top-right corner while pulling — no text
 * bubble, no toast. The ribbon elongates with pull distance; on a page that
 * already has a bookmark it draws translucent to preview pulling it out.
 */
@Composable
fun BoxScope.BookmarkPullIndicator(
    visible: Boolean,
    ui: BookmarkPullUiState,
    topPaddingDp: Int = 0,
    ribbonColor: Color = Color.Unspecified,
) {
    if (!visible) return
    val effectiveColor = if (ribbonColor != Color.Unspecified) ribbonColor else MaterialTheme.colorScheme.primary
    val pullDp = (ui.offsetDp.value * 1.05f).coerceIn(8f, 64f)
    val color = if (ui.alreadyBookmarked) {
        effectiveColor.copy(alpha = if (ui.armed) 0.25f else 0.5f)
    } else {
        effectiveColor
    }

    Canvas(
        modifier = Modifier
            .align(Alignment.TopEnd)
            .padding(top = 0.dp, end = 6.dp)
            .width(11.dp)
            .height(pullDp.dp),
    ) {
        drawPhysicalBookmarkRibbon(color)
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawPhysicalBookmarkRibbon(color: Color) {
    val w = size.width
    val h = size.height
    if (h <= 0f || w <= 0f) return
    val notch = (h * 0.14f).coerceAtMost(5.5.dp.toPx()).coerceAtLeast(1f)
    val path = Path().apply {
        moveTo(0f, 0f)
        lineTo(w, 0f)
        lineTo(w, h)
        lineTo(w / 2f, h - notch)
        lineTo(0f, h)
        close()
    }
    drawPath(path = path, color = color)
}
