package com.koodoreader.reader.reader

import com.koodoreader.engine.layout.LayoutLine
import com.koodoreader.engine.layout.SelectionGeometry
import com.koodoreader.engine.layout.SelectionVisuals

/**
 * Mutable selection range over layout character offsets, shared by the native
 * paged Canvas track and the ChapterLoader tracks ([TextPageView] / [TextScrollView]).
 *
 * Pure state transitions (no Compose imports) — callers keep a recomposition
 * counter (`mutableIntStateOf`) to redraw when the range changes.
 */
class LineSelectionController {

    var start: Int = 0
        private set
    var end: Int = 0
        private set
    private var anchorStart: Int = 0
    private var anchorEnd: Int = 0

    val hasSelection: Boolean get() = end > start

    fun clear() {
        start = 0
        end = 0
        anchorStart = 0
        anchorEnd = 0
    }

    fun setRange(start: Int, end: Int) {
        this.start = minOf(start, end).coerceAtLeast(0)
        this.end = maxOf(start, end).coerceAtLeast(this.start)
        anchorStart = this.start
        anchorEnd = this.end
    }

    /** Extend around the current anchor interval to an absolute character [offset]. */
    fun setRangeFromDrag(offset: Int) {
        if (!hasSelection) return
        val (a, b) = SelectionGeometry.adjustedRangeForDrag(anchorStart, anchorEnd, offset)
        if (b > a) {
            start = a
            end = b
        }
    }

    /** Adjust one handle by an absolute character offset (start &lt; end enforced). */
    fun setHandleDragFromOffset(isStartHandle: Boolean, newOffset: Int) {
        if (!hasSelection) return
        val (a, b) = SelectionGeometry.clampHandleDrag(isStartHandle, newOffset, start, end)
        start = a
        end = b
    }

    /** Start a long-press selection at [point] (local to [lines]' coordinate space). */
    fun startLongPressAt(
        lines: List<LayoutLine>,
        x: Float,
        y: Float,
        measure: (LayoutLine, String) -> Float,
    ): Boolean {
        val line = SelectionGeometry.lineAtPoint(lines, x, y) ?: return false
        val local = SelectionGeometry.localOffsetAtX(line, x, measure)
        val word = SelectionGeometry.initialWordRange(line.text, local) ?: return false
        val a = line.start + word.first
        val b = line.start + word.second
        if (b <= a) return false
        setRange(a, b)
        return true
    }

    /** Finger move while long-press selecting (extends around the initial anchor word). */
    fun extendLongPressTo(
        lines: List<LayoutLine>,
        x: Float,
        y: Float,
        measure: (LayoutLine, String) -> Float,
    ) {
        if (!hasSelection) return
        val line = nearestLineOnY(lines, y) ?: return
        val offset = line.start + SelectionGeometry.localOffsetAtX(line, x, measure)
        val (a, b) = SelectionGeometry.adjustedRangeForDrag(anchorStart, anchorEnd, offset)
        if (b > a) {
            start = a
            end = b
        }
    }

    /** Dragging one of the round handles by a probe point (root or local space matching [lines]). */
    fun dragHandleTo(
        isStartHandle: Boolean,
        lines: List<LayoutLine>,
        x: Float,
        y: Float,
        measure: (LayoutLine, String) -> Float,
    ) {
        if (!hasSelection) return
        val line = nearestLineOnY(lines, y) ?: return
        val offset = line.start + SelectionGeometry.localOffsetAtX(line, x, measure)
        val (a, b) = SelectionGeometry.clampHandleDrag(isStartHandle, offset, start, end)
        start = a
        end = b
    }

    fun visuals(
        lines: List<LayoutLine>,
        measure: (LayoutLine, String) -> Float,
        rtl: Boolean = false,
    ): SelectionVisuals? =
        if (!hasSelection) null else SelectionGeometry.visualsForRange(lines, start, end, measure, rtl)

    fun excerpt(lines: List<LayoutLine>): String {
        if (!hasSelection) return ""
        return lines.asSequence()
            .filter { it.imageSrc == null && it.end > start && it.start < end }
            .sortedWith(compareBy({ it.page }, { it.column }, { it.y }))
            .joinToString("") { line ->
                val from = (start - line.start).coerceAtLeast(0)
                val to = (end - line.start).coerceAtMost(line.text.length)
                if (from >= to) "" else line.text.substring(from, to)
            }
    }

    private fun nearestLineOnY(lines: List<LayoutLine>, y: Float): LayoutLine? {
        val textLines = lines.filter { it.imageSrc == null && it.text.isNotEmpty() }
        if (textLines.isEmpty()) return null
        return textLines.firstOrNull { y >= it.y && y <= it.y + it.height }
            ?: textLines.minByOrNull {
                val d = if (y < it.y) it.y - y else y - (it.y + it.height)
                d.coerceAtLeast(0f)
            }
    }
}
