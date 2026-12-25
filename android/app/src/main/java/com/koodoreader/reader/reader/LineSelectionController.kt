package com.koodoreader.reader.reader

import com.koodoreader.core.common.Utf16Clusters
import com.koodoreader.engine.layout.LayoutLine
import com.koodoreader.engine.layout.SelectionGeometry
import com.koodoreader.engine.layout.SelectionVisuals

/**
 * Mutable selection range over layout character offsets, shared by the native
 * paged Canvas track and the ChapterLoader tracks ([TextPageView] / [TextScrollView]).
 *
 * [start]/[end] are expressed in the coordinate space produced by [lineStartOf]
 * (default `{ it.start }` = block-local legacy space; ChapterLoader tracks pass
 * document-global line starts via `block.globalStart + line.start`).
 */
class LineSelectionController(
    private val lineStartOf: (LayoutLine) -> Int = { it.start },
) {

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

    fun globalStartOf(line: LayoutLine): Int = lineStartOf(line)
    fun globalEndOf(line: LayoutLine): Int = lineStartOf(line) + line.text.length

    fun intersects(line: LayoutLine): Boolean =
        line.imageSrc == null && line.text.isNotEmpty() && globalEndOf(line) > start && globalStartOf(line) < end

    fun localStartIn(line: LayoutLine): Int =
        Utf16Clusters.snapToClusterStart(line.text, (start - globalStartOf(line)).coerceIn(0, line.text.length))

    fun localEndIn(line: LayoutLine): Int =
        Utf16Clusters.snapToClusterStart(line.text, (end - globalStartOf(line)).coerceIn(0, line.text.length))

    private fun orderedLines(lines: List<LayoutLine>): List<LayoutLine> =
        lines.filter { it.imageSrc == null && it.text.isNotEmpty() }
            .sortedWith(compareBy({ it.page }, { it.column }, { it.y }))

    /** Snap a global selection offset down to a cluster boundary in whichever line contains/precedes it. */
    private fun snapGlobal(lines: List<LayoutLine>, offset: Int): Int {
        val ordered = orderedLines(lines)
        if (ordered.isEmpty()) return offset
        val line = ordered.lastOrNull { globalStartOf(it) <= offset } ?: ordered.first()
        val local = (offset - globalStartOf(line)).coerceIn(0, line.text.length)
        return globalStartOf(line) + Utf16Clusters.snapToClusterStart(line.text, local)
    }

    private fun clusterStartBeforeGlobal(lines: List<LayoutLine>, offsetExclusive: Int): Int {
        val ordered = orderedLines(lines)
        if (ordered.isEmpty()) return offsetExclusive
        val line = ordered.lastOrNull { globalStartOf(it) < offsetExclusive } ?: ordered.first()
        val local = (offsetExclusive - globalStartOf(line)).coerceIn(0, line.text.length)
        val prev = if (local <= 0) {
            // find previous line's last cluster start
            val idx = ordered.indexOf(line)
            if (idx > 0) {
                val prevLine = ordered[idx - 1]
                val pl = Utf16Clusters.prevClusterStart(prevLine.text, prevLine.text.length)
                return globalStartOf(prevLine) + pl
            }
            0
        } else {
            Utf16Clusters.prevClusterStart(line.text, local)
        }
        return globalStartOf(line) + prev
    }

    private fun nextClusterEndGlobal(lines: List<LayoutLine>, offset: Int): Int {
        val ordered = orderedLines(lines)
        if (ordered.isEmpty()) return offset + 1
        val line = ordered.lastOrNull { globalStartOf(it) <= offset } ?: ordered.last()
        val local = (offset - globalStartOf(line)).coerceIn(0, line.text.length)
        return globalStartOf(line) + Utf16Clusters.nextClusterEnd(line.text, local).coerceAtLeast(local + 1).coerceAtMost(line.text.length)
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

    fun startLongPressAt(
        lines: List<LayoutLine>,
        x: Float,
        y: Float,
        measure: (LayoutLine, String) -> Float,
    ): Boolean {
        val line = SelectionGeometry.lineAtPoint(lines, x, y) ?: return false
        val local = SelectionGeometry.localOffsetAtX(line, x, measure)
        val word = SelectionGeometry.initialWordRange(line.text, local) ?: return false
        val gs = globalStartOf(line)
        val a = gs + word.first
        val b = gs + word.second
        if (b <= a) return false
        setRange(a, b)
        return true
    }

    /**
     * Selects the word on the exact [line] for a pointer already known to be on
     * that line. [xInLineLocal] is in the same local coordinate space as
     * `charXAt`/`line.x` (i.e. item/Canvas-local x, NOT adding `line.x` again).
     * Avoids re-locating the line by page-relative `y` across multi-page lists.
     */
    fun startWordSelectionInLine(
        line: LayoutLine,
        xInLineLocal: Float,
        measure: (LayoutLine, String) -> Float,
    ): Boolean {
        if (line.imageSrc != null || line.text.isEmpty()) return false
        val local = SelectionGeometry.localOffsetAtX(line, xInLineLocal, measure)
        val word = SelectionGeometry.initialWordRange(line.text, local) ?: return false
        val gs = globalStartOf(line)
        val a = gs + word.first
        val b = gs + word.second
        if (b <= a) return false
        setRange(a, b)
        return true
    }

    fun extendLongPressTo(
        lines: List<LayoutLine>,
        x: Float,
        y: Float,
        measure: (LayoutLine, String) -> Float,
    ) {
        if (!hasSelection) return
        val line = nearestLineOnY(lines, y) ?: return
        val local = SelectionGeometry.localOffsetAtX(line, x, measure)
        val offset = globalStartOf(line) + local
        val (a, b) = SelectionGeometry.adjustedRangeForDrag(anchorStart, anchorEnd, offset)
        if (b > a) {
            start = a
            end = b
        }
    }

    fun dragHandleTo(
        isStartHandle: Boolean,
        lines: List<LayoutLine>,
        x: Float,
        y: Float,
        measure: (LayoutLine, String) -> Float,
    ) {
        if (!hasSelection) return
        // Nudge probe 1px into the target line interior so a probe sitting exactly
        // on lineTop/lineBottom never resolves to the adjacent line.
        val probeY = y + (if (isStartHandle) 1f else -1f)
        val line = nearestLineOnY(lines, probeY) ?: return
        val local = SelectionGeometry.localOffsetAtX(line, x, measure)
        val offset = globalStartOf(line) + local
        if (isStartHandle) {
            val maxStart = clusterStartBeforeGlobal(lines, end).coerceAtLeast(globalStartOf(lines.minByOrNull { globalStartOf(it) } ?: line))
            val sa = snapGlobal(lines, minOf(offset, maxStart)).coerceAtLeast(0)
            if (sa < end) {
                start = sa
                anchorStart = sa
            }
        } else {
            val minEnd = nextClusterEndGlobal(lines, start)
            val sb = snapGlobal(lines, maxOf(offset, minEnd))
            if (sb > start) {
                end = sb
                anchorEnd = sb
            }
        }
    }

    fun visuals(
        lines: List<LayoutLine>,
        measure: (LayoutLine, String) -> Float,
        rtl: Boolean = false,
    ): SelectionVisuals? =
        if (!hasSelection) null else SelectionGeometry.visualsForRange(lines, start, end, measure, rtl, lineStartOf)

    fun excerpt(lines: List<LayoutLine>): String {
        if (!hasSelection) return ""
        return orderedLines(lines)
            .filter { globalEndOf(it) > start && globalStartOf(it) < end }
            .joinToString("") { line ->
                Utf16Clusters.substringSafe(line.text, localStartIn(line), localEndIn(line))
            }
    }

    private fun nearestLineOnY(lines: List<LayoutLine>, y: Float): LayoutLine? {
        val textLines = lines.filter { it.imageSrc == null && it.text.isNotEmpty() }
        if (textLines.isEmpty()) return null
        // Half-open [top, bottom) so adjacent stacked lines never both claim a boundary y.
        return textLines.firstOrNull { y >= it.y && y < it.y + it.height }
            ?: textLines.minByOrNull {
                val d = if (y < it.y) it.y - y else y - (it.y + it.height)
                d.coerceAtLeast(0f)
            }
    }
}
