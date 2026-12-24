package com.koodoreader.reader.reader

import android.graphics.Paint

/**
 * Extracts per-UTF-16-position shaped advances from [Paint.getTextRunAdvances] so
 * ligatures, surrogate pairs and Minikin font-fallback runs inside [Paint.typeface]'s
 * FontCollection are shaped together. Per AOSP javadoc, conjunct/combining/cluster
 * total advance is assigned to the first logical character and following characters
 * receive 0 — so summing over any cluster gives the exact cluster advance.
 */
object ClusterAdvances {

    fun positionAdvances(paint: Paint, text: String, isRtl: Boolean = false): FloatArray {
        val n = text.length
        if (n == 0) return FloatArray(0)
        val chars = text.toCharArray()
        val out = FloatArray(n)
        paint.getTextRunAdvances(chars, 0, n, 0, n, isRtl, out, 0)
        return out
    }
}
