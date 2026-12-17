package com.koodoreader.core.designsystem

import kotlin.math.cos
import kotlin.math.sin

/**
 * The geometry of the simulated page curl ([PageTransition.CURVE]).
 *
 * ## Why pure functions
 *
 * The curl is drawn with Compose's `graphicsLayer` (a `rotationY` about the
 * spine plus a lift shadow). The numbers that drive it — how far the sheet has
 * turned and how much light it casts — are the part that is easy to get wrong
 * in a way that is hard to see on a screen: a curl that stops short of 90°
 * leaves a sliver of the old page on screen (an after-image), and a shadow that
 * does not fade leaves a dark band. So they are computed here, with no Compose
 * dependency, and unit-tested.
 *
 * A flat `graphicsLayer` plane cannot bend into a true cylinder, but rotating
 * it about the spine and casting a soft shadow reads as a lifted sheet and —
 * crucially — uses the same one-animation-at-a-time host as slide and cover,
 * so rapid taps still produce two turns with no after-image.
 */
object PageCurl {

    /** The angle, in degrees, the sheet is rotated at the end of the turn. */
    const val END_ANGLE_DEGREES = 90f

    /** The maximum alpha of the lift shadow, at the steepest part of the curl. */
    const val MAX_SHADOW_ALPHA = 0.35f

    /**
     * The rotation of the outgoing page, in degrees.
     *
     * `progress` 0 = the old page fills the view, 1 = the new page does. The
     * ramp uses a cosine ease so the sheet starts and ends gently, and reaches
     * a full 90° at the end — the page is edge-on, so nothing of it remains.
     *
     * @param progress how far the turn has gone, clamped to [0, 1].
     * @param direction +1 for the next page, -1 for the previous one: the
     *   rotation is mirrored so the spine is always the page's inner edge.
     */
    fun rotationDegrees(progress: Float, direction: Int): Float {
        val clamped = progress.coerceIn(0f, 1f)
        // 0.5 - 0.5*cos(pi*p): a symmetric ease from 0 to 1.
        val eased = 0.5f - 0.5f * cos(Math.PI.toFloat() * clamped)
        return END_ANGLE_DEGREES * eased * if (direction >= 0) 1f else -1f
    }

    /**
     * The strength of the shadow under the lifted page, in [0, 1].
     *
     * The shadow is strongest when the sheet is half-lifted (`sin` peaks at
     * progress 0.5) and fades to nothing at both ends: no band on the settled
     * page, and no dark edge before the curl starts.
     */
    fun shadowStrength(progress: Float): Float {
        val clamped = progress.coerceIn(0f, 1f)
        return sin(Math.PI.toFloat() * clamped).coerceIn(0f, 1f) * MAX_SHADOW_ALPHA
    }
}
