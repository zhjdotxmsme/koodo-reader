package com.koodoreader.reader.reader

import com.koodoreader.core.data.entity.NoteEntity
import com.koodoreader.engine.annotate.CfiAnchor
import com.koodoreader.engine.annotate.HighlightPalette
import com.koodoreader.engine.annotate.SidemarkGeometry
import com.koodoreader.engine.layout.CfiAddressing
import com.koodoreader.engine.layout.LayoutResult
import com.koodoreader.engine.layout.LayoutLine

object NativeNoteHighlights {

    data class LineSpanTint(
        val fromLocal: Int,
        val toLocal: Int,
        val colorArgb: Long,
    )

    /** Unique key for a line on a page within its block/char-offset space. */
    fun spanLineKey(line: LayoutLine): String = "${line.blockIndex}:${line.position.charOffset}"

    /**
     * Exact per-line character span tints (never block-wide or toMap-collapsed).
     * Multiple overlapping notes on the same line/paragraph all produce entries.
     */
    fun lineSpanTintsFor(
        notes: List<NoteEntity>,
        layout: LayoutResult,
        pageIndex: Int,
        dark: Boolean = false,
    ): Map<String, List<LineSpanTint>> {
        val out = LinkedHashMap<String, MutableList<LineSpanTint>>()
        val pageLines = layout.lines
            .filter { it.page == pageIndex && it.imageSrc == null && it.text.isNotEmpty() }
            .sortedWith(compareBy({ it.column }, { it.y }, { it.position }))
        if (pageLines.isEmpty()) return emptyMap()

        for (note in notes) {
            val cfi = note.cfi ?: continue
            val startPoint = runCatching { CfiAnchor.startPoint(cfi) }.getOrNull()
                ?: NativeHighlightMatcher.startPointOrNull(cfi)
                ?: continue
            val endPoint = runCatching { CfiAnchor.endPoint(cfi) }.getOrNull() ?: startPoint
            val sPos = runCatching { CfiAddressing.fromCfi(startPoint, layout) }.getOrNull() ?: continue
            val ePos = runCatching { CfiAddressing.fromCfi(endPoint, layout) }.getOrNull() ?: sPos
            if (ePos <= sPos) continue
            val argb = HighlightPalette.paintArgb(note.color, dark)

            for (line in pageLines) {
                val lStart = line.position
                val lEnd = lStart.copy(charOffset = lStart.charOffset + line.text.length)
                if (sPos >= lEnd || ePos <= lStart) continue
                val fromLocal = if (sPos <= lStart) 0 else (sPos.charOffset - lStart.charOffset).coerceIn(0, line.text.length)
                val toLocal = if (ePos >= lEnd) line.text.length else (ePos.charOffset - lStart.charOffset).coerceIn(0, line.text.length)
                if (toLocal > fromLocal) {
                    out.getOrPut(spanLineKey(line)) { ArrayList() }.add(LineSpanTint(fromLocal, toLocal, argb))
                }
            }
        }
        return out
    }

    /**
     * blockIndex → ARGB highlight for lines on [pageIndex].
     *
     * @param dark whether the reader page is in dark mode — the 30%-alpha
     *   highlight tint is chosen per mode so the band stays visible on a night
     *   page (a 30%-alpha yellow over #121212 is effectively invisible).
     */
    fun blockColorsForPage(
        notes: List<NoteEntity>,
        layout: LayoutResult,
        pageIndex: Int,
        dark: Boolean = false,
    ): Map<Int, Long> = notes.mapNotNull { note ->
        val cfi = note.cfi ?: return@mapNotNull null
        val point = NativeHighlightMatcher.startPointOrNull(cfi) ?: return@mapNotNull null
        val pos = CfiAddressing.fromCfi(point, layout) ?: return@mapNotNull null
        val line = layout.lineAt(pos) ?: return@mapNotNull null
        if (line.page != pageIndex) return@mapNotNull null
        line.blockIndex to HighlightPalette.paintArgb(note.color, dark)
    }.toMap()

    /** blockIndex → color for scroll mode (all pages in one layout). */
    fun blockColorsForLayout(
        notes: List<NoteEntity>,
        layout: LayoutResult,
        dark: Boolean = false,
    ): Map<Int, Long> = notes.mapNotNull { note ->
        val cfi = note.cfi ?: return@mapNotNull null
        val point = NativeHighlightMatcher.startPointOrNull(cfi) ?: return@mapNotNull null
        val pos = CfiAddressing.fromCfi(point, layout) ?: return@mapNotNull null
        val line = layout.lineAt(pos) ?: return@mapNotNull null
        line.blockIndex to HighlightPalette.paintArgb(note.color, dark)
    }.toMap()

    /**
     * blockIndex → page-margin tick colour, derived from the band colours of
     * the same page (P1-10).
     *
     * Every highlight gets a tick. Deriving it from the band map rather than
     * re-resolving CFIs keeps the two in lockstep: the tick cannot point at a
     * line the band is not on, and a highlight that moves or is deleted takes
     * its tick with it.
     */
    fun noteMarkColorsForPage(
        notes: List<NoteEntity>,
        layout: LayoutResult,
        pageIndex: Int,
        dark: Boolean = false,
    ): Map<Int, Long> = SidemarkGeometry.tickColors(
        blockColorsForPage(notes, layout, pageIndex, dark),
        dark,
    )

    /** [noteMarkColorsForPage] for scroll mode (all pages in one layout). */
    fun noteMarkColorsForLayout(
        notes: List<NoteEntity>,
        layout: LayoutResult,
        dark: Boolean = false,
    ): Map<Int, Long> = SidemarkGeometry.tickColors(
        blockColorsForLayout(notes, layout, dark),
        dark,
    )
}
