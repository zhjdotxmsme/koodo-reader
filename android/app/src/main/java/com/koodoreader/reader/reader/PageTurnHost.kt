package com.koodoreader.reader.reader

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import com.koodoreader.core.designsystem.PageCurl
import com.koodoreader.core.designsystem.PageTransition
import com.koodoreader.core.designsystem.PageTurnOffsets

/**
 * The page-turn animation host.
 *
 * ## What it does
 *
 * It draws the **old page and the new page at the same time** and moves them
 * according to the chosen [PageTransition]:
 *
 *  - [PageTransition.NONE] — the new page is simply there; no animation runs.
 *  - [PageTransition.SLIDE] — both pages move: the new one comes in from the
 *    edge, the old one goes out to the other side.
 *  - [PageTransition.COVER] — the old page **stays** and the new one slides
 *    over it, like turning a sheet of paper.
 *
 * ## Why the pages are drawn by hand
 *
 * The obvious implementation — Compose's `AnimatedContent` — cannot do the
 * cover: it animates *both* contents, so the old page always moves. It also
 * cannot do "none": it always runs a transition, however short.
 *
 * And it is the reason the quick-tap case failed: `AnimatedContent` keeps the
 * outgoing content alive until its transition ends, so a second tap during an
 * animation leaves the middle page on screen next to the new one — the
 * after-image the acceptance case forbids.
 *
 * ## The interruption rule
 *
 * [PageTurnController] decides what a tap means while an animation is running:
 * a turn requested during an animation is **queued** (one at a time) and
 * starts when the running animation finishes. So three quick taps produce two
 * turns, the reader's intent survives, and never more than one animation is in
 * flight.
 *
 * @param transition the animation mode.
 * @param direction +1 for the next page, -1 for the previous one.
 * @param hasPrevious whether there is a page to turn back to.
 * @param previous the page being left, drawn under the new one.
 * @param next the page being entered, drawn over the old one.
 */
@Composable
fun PageTurnHost(
    transition: PageTransition,
    direction: Int,
    hasPrevious: Boolean,
    /**
     * The page being left, drawn under the new one.
     *
     * Both page lambdas are **positional** on purpose: Kotlin does not allow a
     * named argument and a trailing lambda side by side, and a trailing lambda
     * here would swallow the composable code that follows the call — the
     * overlays that sit on top of the page — into the page's scope.
     */
    previous: @Composable () -> Unit,
    /**
     * The page being entered.
     *
     * The caller closes over the page it draws: during a turn the new page is
     * already the current one, so the content is right.
     */
    next: @Composable () -> Unit,
    /**
     * The controller that decides what a tap means while an animation runs.
     *
     * The host tells it when the animation ended, so a turn that was queued
     * during the animation can start.
     */
    controller: PageTurnController? = null,
    /**
     * Identity of this turn.
     *
     * The animation restarts when this value changes. It must NOT be derived
     * from [direction] alone: two consecutive turns in the same direction keep
     * the direction equal, the effect would not restart, and every later turn
     * would stay queued behind an animation that already finished. Callers
     * pass the page/location they turned to.
     */
    turnKey: Any = direction,
) {
    // The progress of the turn: 0 = the old page fills the view, 1 = the new
    // page does.
    val progress = remember(transition) { Animatable(1f) }

    LaunchedEffect(turnKey, transition) {
        if (transition == PageTransition.NONE) return@LaunchedEffect
        progress.snapTo(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = transition.durationMs,
                easing = FastOutSlowInEasing,
            ),
        )
        // The animation is over: the controller may now run a queued turn.
        controller?.animationFinished()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (PageTurnOffsets.drawsPreviousPage(transition) && hasPrevious) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        if (transition == PageTransition.CURVE) {
                            // Simulated page curl: rotate the outgoing page
                            // around the spine. For a forward turn the spine is
                            // the left edge; for a backward turn it is the
                            // right edge. At the end the page is edge-on (90°)
                            // and casts no shadow, so nothing of it remains —
                            // no after-image.
                            transformOrigin = if (direction >= 0) {
                                TransformOrigin(0f, 0.5f)
                            } else {
                                TransformOrigin(1f, 0.5f)
                            }
                            rotationY = PageCurl.rotationDegrees(progress.value, direction)
                            shadowElevation = PageCurl.shadowStrength(progress.value) * 24f
                            ambientShadowColor = androidx.compose.ui.graphics.Color.Black.copy(
                                alpha = PageCurl.shadowStrength(progress.value),
                            )
                        } else {
                            translationX = PageTurnOffsets.offsetFraction(
                                progress = progress.value,
                                direction = direction,
                                transition = transition,
                                forNewPage = false,
                            ) * size.width
                        }
                    },
            ) {
                previous()
            }
        }
        if (PageTurnOffsets.drawsNextPage(transition)) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationX = PageTurnOffsets.offsetFraction(
                            progress = progress.value,
                            direction = direction,
                            transition = transition,
                            forNewPage = true,
                        ) * size.width
                    },
            ) {
                next()
            }
        }
    }
}
