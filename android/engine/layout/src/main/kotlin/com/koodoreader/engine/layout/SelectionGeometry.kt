package com.koodoreader.engine.layout

/**
 * Pure selection geometry for native Canvas tracks.
 *
 * Given the layout's lines (root-relative y) and a character offset range, it
 * computes the highlight rectangles plus the two Reeden-style handle anchors:
 * the start handle sits above the first line (dot on top, stem down to the line
 * top), and the end handle sits below the last line (stem from the line bottom
 * down to the dot).
 *
 * Kept free of Android `Rect`/`Paint` so JVM tests can pin every formula with a
 * simple width function.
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
     * Initial word range around [localOffset] in a line's text, matching
     * `engine.mjs` `wordRangeAtPoint`: CJK selects one ideograph, Latin/digit
     * runs expand to the whole word, and a touch on punctuation after a word
     * expands that preceding run. Returns null when nothing selectable exists
     * (empty line / isolated space), so callers never start a collapsed selection.
     */
    fun initialWordRange(text: String, localOffset: Int): Pair<Int, Int>? {
        if (text.isEmpty()) return null
        val pos = localOffset.coerceIn(0, text.length)
        var a = pos
        var b = pos
        if (pos < text.length && isCjk(text[pos])) {
            b = pos + 1
        } else if (pos > 0 && isCjk(text[pos - 1])) {
            a = pos - 1
        } else {
            while (a > 0 && isWordChar(text[a - 1])) a--
            while (b < text.length && isWordChar(text[b])) b++
        }
        if (a == b || a >= b) {
            // Isolated punctuation: select that one character so a long press
            // never produces an invisible, zero-width selection.
            if (pos >= text.length) return null
            return pos to (pos + 1)
        }
        return a to b
    }

    /**
     * Maps the touch at ([x],[y]) to a global line-offset on [lines], preferring
     * a line that actually contains the point horizontally (so tapping the page
     * margin does not select text from the nearest line).
     */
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

    /** Local character index inside [line] for an absolute [x], inverse of [charXAt]. */
    fun localOffsetAtX(
        line: LayoutLine,
        x: Float,
        measure: (LayoutLine, String) -> Float,
    ): Int {
        if (line.text.isEmpty()) return 0
        var lo = 0
        var hi = line.text.length
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (charXAt(line, mid, measure) <= x) lo = mid else hi = mid - 1
        }
        return lo
    }

    /**
     * X coordinate of [charOffset] within [line]. Scales measured prefix width
     * onto the line's laid-out [LayoutLine.width] so justification stretch and
     * letter spacing are reflected and `0`/`length` land exactly on the line's
     * visual edges. [localOffsetAtX] is its exact inverse.
     */
    fun charXAt(line: LayoutLine, charOffset: Int, measure: (LayoutLine, String) -> Float): Float {
        val text = line.text
        val n = charOffset.coerceIn(0, text.length)
        if (text.isEmpty()) return line.x
        val total = measure(line, text)
        if (total <= 0f) return line.x + line.width * (n.toFloat() / text.length)
        val prefix = measure(line, text.substring(0, n))
        return line.x + (prefix / total) * line.width
    }

    /**
     * Computes highlight rects and start/end handle anchors for `[start, end)`
     * (order-insensitive) across [lines].
     */
    fun visualsForRange(
        lines: List<LayoutLine>,
        start: Int,
        end: Int,
        measure: (LayoutLine, String) -> Float,
        rtl: Boolean = false,
    ): SelectionVisuals? {
        val a = minOf(start, end)
        val b = maxOf(start, end)
        if (a >= b) return null
        data class Segment(val rect: SelectionRect, val startX: Float, val endX: Float, val line: LayoutLine)
        val hit = lines.asSequence()
            .filter { it.imageSrc == null && it.text.isNotEmpty() && it.end > a && it.start < b }
            .sortedWith(compareBy({ it.page }, { it.column }, { it.y }))
            .mapNotNull { line ->
                val from = (a - line.start).coerceIn(0, line.text.length)
                val to = (b - line.start).coerceIn(0, line.text.length)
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

    /**
     * Finger drag after a long-press selection of `[anchorStart, anchorEnd)`:
     * dragging before the anchor extends the start, after it extends the end,
     * and dragging inside it keeps the initial word intact (never collapses).
     */
    fun adjustedRangeForDrag(
        anchorStart: Int,
        anchorEnd: Int,
        dragOffset: Int,
    ): Pair<Int, Int> = when {
        dragOffset < anchorStart -> dragOffset.coerceAtLeast(0) to anchorEnd
        dragOffset > anchorEnd -> anchorStart to dragOffset
        else -> anchorStart to anchorEnd
    }

    /**
     * Dragging one of the two handles keeps `start < end` and never lets a handle
     * cross the other one.
     */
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

    private fun isWordChar(ch: Char): Boolean = ch.isLetterOrDigit() || ch == '_'

    private fun isCjk(ch: Char): Boolean {
        val c = ch.code
        return (c in 0x3040..0x30FF) ||
            (c in 0x3400..0x9FFF) ||
            (c in 0xF900..0xFAFF) ||
            (c in 0xAC00..0xD7AF)
    }
}
