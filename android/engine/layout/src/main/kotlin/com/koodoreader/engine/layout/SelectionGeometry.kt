package com.koodoreader.engine.layout

import com.koodoreader.core.common.Utf16Clusters

/**
 * Pure selection geometry for native Canvas tracks.
 *
 * Offsets are UTF-16 code-unit offsets, but every interval returned for touching,
 * dragging or highlighting is aligned to grapheme-cluster boundaries so surrogate
 * pairs and base + variation-selector sequences are never split.
 */

data class SelectionRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f

    fun union(other: SelectionRect): SelectionRect = SelectionRect(
        left = minOf(left, other.left),
        top = minOf(top, other.top),
        right = maxOf(right, other.right),
        bottom = maxOf(bottom, other.bottom),
    )
}

/** Handle anchor in layout coordinates: [x] plus the line's top and bottom. */
data class HandleAnchor(
    val x: Float,
    val lineTop: Float,
    val lineBottom: Float,
)

data class SelectionVisuals(
    val rects: List<SelectionRect>,
    val start: HandleAnchor,
    val end: HandleAnchor,
    val bounds: SelectionRect,
) {
    /** Translate into another coordinate space (e.g. local line coords → root coords). */
    fun offsetBy(dx: Float, dy: Float): SelectionVisuals = SelectionVisuals(
        rects = rects.map { SelectionRect(it.left + dx, it.top + dy, it.right + dx, it.bottom + dy) },
        start = HandleAnchor(start.x + dx, start.lineTop + dy, start.lineBottom + dy),
        end = HandleAnchor(end.x + dx, end.lineTop + dy, end.lineBottom + dy),
        bounds = SelectionRect(
            bounds.left + dx, bounds.top + dy, bounds.right + dx, bounds.bottom + dy,
        ),
    )
}

object SelectionGeometry {

    /**
     * Initial word range around [localOffset] in a line's text:
     * CJK (including Ext B–J surrogate-pair ideographs) selects one full cluster
     * (including trailing VS/IVS); Latin/digit runs expand to the whole word by
     * cluster steps; touching right after a run expands that preceding run.
     */
    fun initialWordRange(text: String, localOffset: Int): Pair<Int, Int>? {
        if (text.isEmpty()) return null
        val pos = localOffset.coerceIn(0, text.length)
        val snappedPos = Utf16Clusters.snapToClusterStart(text, pos)
        var a = snappedPos
        var b = snappedPos

        val curCjk = pos < text.length && isCjkClusterAt(text, snappedPos)
        val prevEnd = snappedPos
        val prevStart = Utf16Clusters.prevClusterStart(text, prevEnd)
        val prevCjk = pos > 0 && prevStart < prevEnd && isCjkClusterRange(text, prevStart, prevEnd)

        when {
            curCjk -> return snappedPos to Utf16Clusters.nextClusterEnd(text, snappedPos)
            prevCjk -> return prevStart to prevEnd
            else -> {
                // Expand Latin / word-character run by whole clusters on both sides.
                while (a > 0) {
                    val ps = Utf16Clusters.prevClusterStart(text, a)
                    if (isWordRange(text, ps, a)) a = ps else break
                }
                while (b < text.length) {
                    val ne = Utf16Clusters.nextClusterEnd(text, b)
                    if (isWordRange(text, b, ne)) b = ne else break
                }
            }
        }
        if (a == b || a >= b) {
            // Isolated punctuation / symbol: select its whole cluster so long press
            // is visible and never yields half a surrogate.
            if (pos >= text.length) return null
            val cs = Utf16Clusters.snapToClusterStart(text, pos)
            return cs to Utf16Clusters.nextClusterEnd(text, cs)
        }
        return a to b
    }

    fun lineAtPoint(
        lines: List<LayoutLine>,
        x: Float,
        y: Float,
        horizontalPaddingPx: Float = 12f,
    ): LayoutLine? {
        val onLineY = lines.filter { it.imageSrc == null && it.text.isNotEmpty() && y >= it.y && y <= it.y + it.height }
        if (onLineY.isEmpty()) return null
        return onLineY.firstOrNull { x >= it.x && x <= it.x + it.width }
            ?: onLineY.firstOrNull {
                x >= it.x - horizontalPaddingPx && x <= it.x + it.width + horizontalPaddingPx
            }
    }

    /** Local character (UTF-16, cluster-aligned) index inside [line] for an absolute [x]. */
    fun localOffsetAtX(
        line: LayoutLine,
        x: Float,
        measure: (LayoutLine, String) -> Float,
    ): Int {
        if (line.text.isEmpty()) return 0
        val bounds = Utf16Clusters.clusterBoundaries(line.text)
        var lo = 0
        var hi = bounds.lastIndex
        while (lo < hi) {
            val midIdx = (lo + hi + 1) ushr 1
            if (charXAt(line, bounds[midIdx], measure) <= x) lo = midIdx else hi = midIdx - 1
        }
        return bounds[lo]
    }

    fun charXAt(line: LayoutLine, charOffset: Int, measure: (LayoutLine, String) -> Float): Float {
        val text = line.text
        if (text.isEmpty()) return line.x
        val n = Utf16Clusters.snapToClusterStart(text, charOffset.coerceIn(0, text.length))
        val total = measure(line, text)
        if (total <= 0f) return line.x + line.width * (n.toFloat() / text.length)
        val prefix = measure(line, text.substring(0, n))
        return line.x + (prefix / total) * line.width
    }

    /**
     * Computes highlight rects and handle anchors for `[start, end)` (order-insensitive).
     * [lineStartOf] maps a line to its start offset in the same coordinate space as
     * [start]/[end] — pass document-global line starts when selecting across blocks.
     */
    fun visualsForRange(
        lines: List<LayoutLine>,
        start: Int,
        end: Int,
        measure: (LayoutLine, String) -> Float,
        rtl: Boolean = false,
        lineStartOf: (LayoutLine) -> Int = { it.start },
    ): SelectionVisuals? {
        val a = minOf(start, end)
        val b = maxOf(start, end)
        if (a >= b) return null
        data class Segment(val rect: SelectionRect, val startX: Float, val endX: Float, val line: LayoutLine)
        val hit = lines.asSequence()
            .filter {
                val gs = lineStartOf(it)
                val ge = gs + it.text.length
                it.imageSrc == null && it.text.isNotEmpty() && ge > a && gs < b
            }
            .sortedWith(compareBy({ it.page }, { it.column }, { it.y }))
            .mapNotNull { line ->
                val gs = lineStartOf(line)
                val rawFrom = (a - gs).coerceIn(0, line.text.length)
                val rawTo = (b - gs).coerceIn(0, line.text.length)
                val from = Utf16Clusters.snapToClusterStart(line.text, rawFrom)
                val to = Utf16Clusters.snapToClusterStart(line.text, rawTo)
                if (from >= to) return@mapNotNull null
                val x1 = charXAt(line, from, measure)
                val x2 = charXAt(line, to, measure)
                Segment(
                    SelectionRect(minOf(x1, x2), line.y, maxOf(x1, x2), line.y + line.height),
                    startX = x1,
                    endX = x2,
                    line = line,
                )
            }
            .toList()
        if (hit.isEmpty()) return null
        val first = hit.first()
        val last = hit.last()
        val bounds = hit.fold(first.rect) { acc, item -> acc.union(item.rect) }
        return SelectionVisuals(
            rects = hit.map { it.rect },
            start = HandleAnchor(if (!rtl) first.startX else first.endX, first.line.y, first.line.y + first.line.height),
            end = HandleAnchor(if (!rtl) last.endX else last.startX, last.line.y, last.line.y + last.line.height),
            bounds = bounds,
        )
    }

    fun adjustedRangeForDrag(
        anchorStart: Int,
        anchorEnd: Int,
        dragOffset: Int,
    ): Pair<Int, Int> = when {
        dragOffset < anchorStart -> dragOffset.coerceAtLeast(0) to anchorEnd
        dragOffset > anchorEnd -> anchorStart to dragOffset
        else -> anchorStart to anchorEnd
    }

    fun clampHandleDrag(
        isStartHandle: Boolean,
        newOffset: Int,
        currentStart: Int,
        currentEnd: Int,
    ): Pair<Int, Int> = if (isStartHandle) {
        newOffset.coerceIn(0, (currentEnd - 1).coerceAtLeast(0)) to currentEnd
    } else {
        currentStart to newOffset.coerceAtLeast(currentStart + 1)
    }

    /** Cluster-aligned word range helper for callers holding a local offset in [text]. */
    fun clampLocalRange(text: String, a: Int, b: Int): Pair<Int, Int> {
        val sa = Utf16Clusters.snapToClusterStart(text, a.coerceIn(0, text.length))
        val sb = Utf16Clusters.snapToClusterStart(text, b.coerceIn(0, text.length))
        return minOf(sa, sb) to maxOf(sa, sb)
    }

    private fun isWordRange(text: String, start: Int, end: Int): Boolean {
        val cp = text.codePointAt(start)
        return Character.isLetterOrDigit(cp) || cp == '_'.code
    }

    private fun isCjkClusterAt(text: String, cs: Int): Boolean {
        val ce = Utf16Clusters.nextClusterEnd(text, cs)
        return isCjkClusterRange(text, cs, ce)
    }

    private fun isCjkClusterRange(text: String, cs: Int, ce: Int): Boolean {
        if (cs >= ce || cs >= text.length) return false
        val cp = text.codePointAt(cs)
        return Utf16Clusters.isIdeographic(cp) || cp in 0x3040..0x30FF || cp in 0xAC00..0xD7A3
    }
}
