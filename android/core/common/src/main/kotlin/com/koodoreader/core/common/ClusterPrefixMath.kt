package com.koodoreader.core.common

/**
 * Pure math for converting per-UTF-16-position shaped advances into cluster-aware
 * prefix widths (shared by native measurement and native drawing so both sides
 * use the exact same numbers). Zero Android dependencies → JVM unit-testable.
 */
object ClusterPrefixMath {

    /**
     * Builds a prefix table `out[0..text.length]` from per-position advances
     * [posAdv] (`posAdv.size >= text.length`), using the cluster tracking rule:
     * at a cluster boundary `e` after `k` clusters (`k >= 1`),
     * `out[e] = sum(cluster advances before e) + (k - 1) * letterSpacingPx`.
     * Between boundaries values are linearly interpolated (monotonically non-decreasing).
     */
    fun buildPrefix(posAdv: FloatArray, text: CharSequence, letterSpacingPx: Float): FloatArray {
        val n = text.length
        val out = FloatArray(n + 1)
        if (n == 0) return out
        var i = 0
        var w = 0f
        while (i < n) {
            val next = Utf16Clusters.nextClusterEnd(text, i)
            var cw = 0f
            for (k in i until minOf(next, posAdv.size)) cw += posAdv[k]
            val ls = if (i > 0) letterSpacingPx else 0f
            val target = w + cw + ls
            val span = next - i
            for (k in 1..span) {
                out[i + k] = w + (target - w) * (k.toFloat() / span)
            }
            w = target
            i = next
        }
        return out
    }
}
