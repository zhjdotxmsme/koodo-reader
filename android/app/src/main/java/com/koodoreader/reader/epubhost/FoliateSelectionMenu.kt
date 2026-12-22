package com.koodoreader.reader.epubhost

import androidx.compose.ui.geometry.Offset
import org.json.JSONObject

/**
 * When the foliate WebView reports a non-blank excerpt, NativeEpubScreen
 * shows the same highlight / dictionary / translate / note chrome as Canvas.
 */
object FoliateSelectionMenu {

    fun visible(excerpt: String?): Boolean = !excerpt.isNullOrBlank()

    fun highlighted(cfi: String, noteCfis: List<String>): Boolean =
        cfi.isNotBlank() && noteCfis.any { it == cfi }

    /**
     * The WebView-local press point (CSS px, origin at the WebView's top-left)
     * carried by the `selection` payload, or null when the event was not
     * gesture-originated (e.g. a `selectionchange` replay without a point) —
     * the host then reuses its previous anchor.
     */
    fun payloadPoint(payload: JSONObject): Offset? {
        if (!payload.has("px") || !payload.has("py")) return null
        val px = payload.optDouble("px", Double.NaN)
        val py = payload.optDouble("py", Double.NaN)
        if (px.isNaN() || py.isNaN()) return null
        return Offset(px.toFloat(), py.toFloat())
    }

    /** WebView CSS px → root-box px via the WebView's current bounds. */
    fun anchorPx(point: Offset, boundsLeft: Float, boundsTop: Float, density: Float): Offset =
        Offset(boundsLeft + point.x * density, boundsTop + point.y * density)

    /**
     * The selection's start/end in WebView CSS px (see `selectionEdges` in
     * engine.mjs). Mapped to root coordinates with [anchorPx].
     */
    data class SelectionEdges(val start: Offset, val end: Offset)

    /**
     * Rich geometry from `selectionGeometry()` in WebView CSS px, plus a
     * screen-root mapping helper for custom handles and the anchored card.
     */
    data class SelectionGeometry(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val startX: Float,
        val startTop: Float,
        val endX: Float,
        val endBottom: Float,
    )

    data class RootSelectionGeometry(
        val boundsLeft: Float,
        val boundsTop: Float,
        val boundsRight: Float,
        val boundsBottom: Float,
        val startDotX: Float,
        val startLineTop: Float,
        val endDotX: Float,
        val endLineBottom: Float,
    )

    fun parseSelectionGeometry(raw: String): SelectionGeometry? = runCatching {
        if (raw.isBlank() || raw == "null") return@runCatching null
        val obj = JSONObject(raw)
        if (!obj.has("left") || !obj.has("startX") || !obj.has("endX")) return@runCatching null
        SelectionGeometry(
            left = obj.optDouble("left").toFloat(),
            top = obj.optDouble("top").toFloat(),
            right = obj.optDouble("right").toFloat(),
            bottom = obj.optDouble("bottom").toFloat(),
            startX = obj.optDouble("startX").toFloat(),
            startTop = obj.optDouble("startTop").toFloat(),
            endX = obj.optDouble("endX").toFloat(),
            endBottom = obj.optDouble("endBottom").toFloat(),
        )
    }.getOrNull()

    fun toRootGeometry(
        g: SelectionGeometry,
        boundsLeft: Float,
        boundsTop: Float,
        density: Float,
    ): RootSelectionGeometry {
        val d = if (density > 0f) density else 1f
        return RootSelectionGeometry(
            boundsLeft = boundsLeft + g.left * d,
            boundsTop = boundsTop + g.top * d,
            boundsRight = boundsLeft + g.right * d,
            boundsBottom = boundsTop + g.bottom * d,
            startDotX = boundsLeft + g.startX * d,
            startLineTop = boundsTop + g.startTop * d,
            endDotX = boundsLeft + g.endX * d,
            endLineBottom = boundsTop + g.endBottom * d,
        )
    }

    fun parseSelectionEdges(raw: String): SelectionEdges? = runCatching {
        if (raw.isBlank() || raw == "null") return@runCatching null
        val obj = JSONObject(raw)
        if (!obj.has("sx") || !obj.has("sy") || !obj.has("ex") || !obj.has("ey")) {
            return@runCatching null
        }
        SelectionEdges(
            start = Offset(obj.optDouble("sx").toFloat(), obj.optDouble("sy").toFloat()),
            end = Offset(obj.optDouble("ex").toFloat(), obj.optDouble("ey").toFloat()),
        )
    }.getOrNull()
}
