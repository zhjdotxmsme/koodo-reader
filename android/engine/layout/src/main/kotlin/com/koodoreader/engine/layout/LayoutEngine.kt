package com.koodoreader.engine.layout

import com.koodoreader.core.common.Utf16Clusters

/**
 * Pagination options.
 *
 * @property columnsPerPage CSS `column-count` for a page: 1 = single column
 *   (the phone default), 2 = a double-page spread (the desktop reader's wide
 *   mode, which sets `column-count: 2`).
 * @property widowsOrphans CSS `orphans`/`widows`: the minimum number of lines
 *   of a block that must stay on the same page. 0 disables the rule.
 * @property chapterStartsNewPage whether a spine item starts on a fresh page
 *   (the desktop EPUB reader's default).
 * @property textAlign the fallback alignment for blocks whose own CSS does not
 *   set one. [TextAlign.JUSTIFY] is what makes a Chinese column flush on the
 *   right — see [com.koodoreader.core.designsystem.CjkTypography] for why the
 *   native reader defaults to it.
 * @property firstLineIndentPx the fallback first-line indent, in px, applied to
 *   every block that does not declare its own `text-indent`. The Chinese
 *   convention is two character widths (2em), which scales with the font size.
 * @property letterSpacingPx the fallback letter spacing, in px — signed
 *   (negative = tighter). What must hold is the cell advance,
 *   `fontSizePx + letterSpacingPx > 0`, not the sign of the tracking itself.
 * @property languageAwareWidowsOrphans resolve the `orphans`/`widows` minimum
 *   per block from its script (CJK blocks relax to 1) instead of applying
 *   [widowsOrphans] to every block. See [ReaderScript.widowsOrphans].
 */
data class PaginatorOptions(
    val columnsPerPage: Int = 1,
    /**
     * The gap between the columns, in px.
     *
     * Zero (the default) means the columns touch, which is what a single
     * column page wants and what the desktop produced before the gap was
     * configurable. It only matters when [columnsPerPage] is above one.
     */
    val columnGapPx: Float = 0f,
    val widowsOrphans: Int = 2,
    val chapterStartsNewPage: Boolean = true,
    /** User-chosen font size in px (default 17 f = DesktopReaderConfig.FONT_SIZE_DEFAULT). */
    val fontSizePx: Float = DesktopReaderConfig.FONT_SIZE_DEFAULT,
    /** Desktop `lineHeight` multiple (1…2, default 1.5). */
    val lineHeightMultiple: Float = DesktopReaderConfig.LINE_HEIGHT_DEFAULT,
    /**
     * Legacy symmetric horizontal margin in px (signed, −40…80).
     *
     * Kept for callers that only have one horizontal value; the four
     * independent margins below default to this value.
     */
    val marginHorizontalPx: Float = DesktopReaderConfig.MARGIN_DEFAULT,
    /**
     * Legacy symmetric vertical margin in px (signed, −40…80).
     *
     * Kept for callers that only have one vertical value; the four
     * independent margins below default to this value.
     */
    val marginVerticalPx: Float = DesktopReaderConfig.MARGIN_DEFAULT,
    /** Top margin in px (signed, −40…80). */
    val marginTopPx: Float = marginVerticalPx,
    /** Right margin in px (signed, −40…80). */
    val marginRightPx: Float = marginHorizontalPx,
    /** Bottom margin in px (signed, −40…80). */
    val marginBottomPx: Float = marginVerticalPx,
    /** Left margin in px (signed, −40…80). */
    val marginLeftPx: Float = marginHorizontalPx,
    /** Extra gap between paragraphs, in px. 0 keeps the book's own spacing. */
    val paraSpacingPx: Float = 0f,
    /**
     * Fallback alignment for blocks that do not declare `text-align`.
     *
     * [TextAlign.DEFAULT] means "let the book's CSS decide, else left" — the
     * browser-compatible default. The native reader passes
     * [TextAlign.JUSTIFY] instead, because a justified column is what makes
     * Chinese body text look typeset.
     */
    val textAlign: TextAlign = TextAlign.DEFAULT,
    /**
     * Fallback first-line indent in px (0 = none).
     *
     * Added to the block's own `text-indent`, so a book that already sets an
     * indent keeps it and the reader's default only fills the gap.
     */
    val firstLineIndentPx: Float = 0f,
    /** Fallback letter spacing in px (signed; negative = tighter). */
    val letterSpacingPx: Float = 0f,
    /**
     * How a justified line distributes its leftover width.
     *
     * [TextJustify.INTER_IDEOGRAPH] is what the native reader uses: Chinese
     * text has no word gaps, so the plain CSS rule would leave a justified
     * Chinese column permanently ragged.
     */
    val textJustify: TextJustify = TextJustify.SPACES,
    /**
     * Quantise the text column to a whole number of character cells.
     *
     * See [LayoutTokens.quantizeColumnToCells]: it is what keeps a justified
     * Chinese column from having to stretch the gaps between glyphs, which is
     * what makes the letter spacing change from line to line.
     */
    val quantizeColumnToCells: Boolean = false,
    /**
     * Resolve the `orphans`/`widows` minimum per block from its script.
     *
     * The configured [widowsOrphans] is tuned for Latin prose (2: a single
     * stranded line looks broken). A printed Chinese book ends columns with a
     * single line all the time, so when this is on, blocks that carry CJK
     * text ([ReaderScript.widowsOrphans]) use a minimum of 1 and keep their
     * natural line count; Latin and other blocks keep [widowsOrphans].
     * Off by default: generic paginator callers keep the configured minimum
     * for every block. The native reader turns it on.
     */
    val languageAwareWidowsOrphans: Boolean = false,
) {
    init {
        require(columnsPerPage in 1..8) { "columnsPerPage must be 1..8 (was $columnsPerPage)" }
        require(widowsOrphans in 0..4) { "widowsOrphans must be 0..4 (was $widowsOrphans)" }
        require(fontSizePx > 0f) { "fontSizePx must be > 0 (was $fontSizePx)" }
        require(firstLineIndentPx >= 0f) { "firstLineIndentPx must be >= 0 (was $firstLineIndentPx)" }
        require(letterSpacingPx.isFinite()) { "letterSpacingPx must be finite" }
        require(fontSizePx + letterSpacingPx > 0f) {
            "fontSizePx + letterSpacingPx must be > 0"
        }
    }
}

/** One shaped (not yet placed) line. */
private data class ShapedLine(
    val text: String,
    val start: Int,
    val end: Int,
    val fontSizePx: Float,
    val indentPx: Float,
    val width: Float,
    val heightPx: Float,
    val baselinePx: Float,
    val wordGaps: Int,
    val forced: Boolean,
    /** Carried from [TextBlock.imageSrc]; null for text-only lines. */
    val imageSrc: String? = null,
    val linkHref: String? = null,
    /**
     * The number of gaps between two *ideographs* in this line.
     *
     * These are the gaps that [TextJustify.INTER_IDEOGRAPH] stretches. A line
     * of Chinese text has no word gaps at all, so without this count the
     * justification of a Chinese column could never reach the right edge.
     */
    val ideographGaps: Int = 0,
)

/**
 * The native pagination engine — P2's "自绘分页".
 *
 * ## What it replaces
 *
 * The desktop engine paginates by letting the browser lay an XHTML document
 * into CSS multi-column boxes (`column-width` / `column-count` in kookit
 * `layoutUtil.ts` + `GeneralRender`) and then reading the resulting geometry
 * off the DOM. None of that exists in Kotlin, so this class re-implements the
 * same algorithm against the [BlockModel]:
 *
 *  1. **shape** — break each block into lines that fit the column width, with
 *     CSS break opportunities ([breakEnds]) and the same `line-height` /
 *     `letter-spacing` / `text-indent` maths the browser applies;
 *  2. **paginate** — fill each page's columns top-down, applying the CSS
 *     `orphans`/`widows` rule and between-block margin collapsing.
 *
 * The output [LayoutResult] lines are directly drawable on a Canvas.
 *
 * ## Deliberate deviations from a browser
 *
 *  - A paged renderer cannot let a line overflow its column (the browser would
 *    draw it outside the box). Under [OverflowWrap.BREAK_WORD] an unbreakable
 *    run is force-broken; [LayoutLine.forced] records it so the renderer can
 *    hint it if it wants.
 *  - `orphans` / `widows` are enforced between two consecutive lines of the
 *    same block, which is the observable CSS behaviour for paginated text.
 *  - A line taller than the whole content box is placed anyway in an empty
 *    column, so the engine always advances and never loops forever.
 *  - `text-align: right` ignores `text-indent` (browsers apply it, the visual
 *    difference is not worth the complexity in a mobile reader).
 *
 * ## CFI
 *
 * This engine never invents addresses: every line carries a [LayoutPosition]
 * that [CfiAddressing] turns into a CFI via `:engine:cfi` (ADR-002).
 */
class LayoutEngine(
    private val measurer: TextMeasurer,
    private val options: PaginatorOptions = PaginatorOptions(),
) {

    /** Paginate [document] into a [LayoutResult]. */
    fun layout(document: EpubDocument, tokens: LayoutTokens): LayoutResult {
        val flat = document.flatBlocks()
        val chapters = buildChapters(document)
        val blocks = flat.map { f ->
            LayoutBlock(f.spine.index, f.block.elementIndex, f.blockIndex, f.block.text.length, f.globalStart)
        }

        val columnWidth = tokens.columnWidthPx(options.columnsPerPage)
        val columnHeight = tokens.contentHeightPx
        val topMargin = tokens.marginTopPx
        val bottom = topMargin + columnHeight
        val EPS = 0.0001f

        val pages = ArrayList<LayoutPage>()
        val flatLines = ArrayList<LayoutLine>()
        var pageIdx = 0
        var colIdx = 0
        var colLines = ArrayList<LayoutLine>()
        var pageColumns = ArrayList<LayoutColumn>()
        var y = topMargin
        var gapBeforeNext = 0f
        var gapApplied = true
        var prevStyle: ParagraphStyle? = null
        var currentSpine = Int.MIN_VALUE
        var placedInColumn = 0

        fun closeColumn() {
            if (colLines.isNotEmpty()) {
                pageColumns.add(
                    LayoutColumn(colIdx, tokens.columnLeftPx(colIdx, options.columnsPerPage), columnWidth, columnHeight, colLines.toList()),
                )
                colLines = ArrayList()
            }
            colIdx++
            if (colIdx >= options.columnsPerPage) {
                pages.add(LayoutPage(pageIdx, pageColumns.toList()))
                pageColumns = ArrayList()
                pageIdx++
                colIdx = 0
            }
            y = topMargin
            gapApplied = true   // a margin at a column boundary is dropped
            placedInColumn = 0
        }

        fun place(flatBlock: FlatBlock, spineIndex: Int, shaped: List<ShapedLine>, from: Int, to: Int, align: TextAlign) {
            val columnLeft = tokens.columnLeftPx(colIdx, options.columnsPerPage)
            val placed = ArrayList<LayoutLine>(to - from)
            var yy = y
            for (k in from until to) {
                val sl = shaped[k]
                // CSS does not stretch the last line of a block.
                val lastOfBlock = (k == shaped.lastIndex) && (to == shaped.size)
                val lineAlign = if (align == TextAlign.JUSTIFY && lastOfBlock) TextAlign.LEFT else align
                // CSS stretches the gaps between words; a single word has no gap
                // to stretch, so it stays at its natural width.
                //
                // Chinese text has no word gaps, so with the plain CSS rule a
                // justified Chinese column would stay ragged forever. With
                // [TextJustify.INTER_IDEOGRAPH] the slack is spread over the
                // gaps between ideographs instead — which is what a printed
                // Chinese book does, and what `text-justify: inter-ideograph`
                // specifies.
                val canStretch = align == TextAlign.JUSTIFY && !lastOfBlock
                val stretch = if (canStretch && sl.wordGaps > 0) {
                    (columnWidth - sl.indentPx - sl.width).coerceAtLeast(0f)
                } else if (canStretch && tokens.textJustify == TextJustify.INTER_IDEOGRAPH &&
                    sl.ideographGaps > 0
                ) {
                    (columnWidth - sl.indentPx - sl.width).coerceAtLeast(0f)
                } else {
                    0f
                }
                placed.add(
                    LayoutLine(
                        page = pageIdx,
                        column = colIdx,
                        position = LayoutPosition(spineIndex, flatBlock.block.elementIndex, sl.start),
                        blockIndex = flatBlock.blockIndex,
                        text = sl.text,
                        start = sl.start,
                        end = sl.end,
                        fontSizePx = sl.fontSizePx,
                        indentPx = sl.indentPx,
                        x = inkX(lineAlign, columnLeft, columnWidth, sl.indentPx, sl.width),
                        y = yy,
                        width = sl.width,
                        height = sl.heightPx,
                        baselineY = yy + sl.baselinePx,
                        align = lineAlign,
                        justifyStretchPx = stretch,
                        wordGaps = sl.wordGaps,
                        forced = sl.forced,
                        imageSrc = sl.imageSrc,
                        linkHref = sl.linkHref,
                        letterSpacingPx = tokens.letterSpacingPx,
                        ideographGaps = sl.ideographGaps,
                    ),
                )
                yy += sl.heightPx
            }
            flatLines.addAll(placed)
            colLines.addAll(placed)
            y = yy
        }

        for (flatBlock in flat) {
            if (flatBlock.spine.index != currentSpine) {
                if (currentSpine != Int.MIN_VALUE && options.chapterStartsNewPage) closeColumn()
                currentSpine = flatBlock.spine.index
            }

            val block = flatBlock.block
            // The orphan/widow minimum for THIS block: CJK-dominant blocks
            // relax the configured minimum to 1 (a printed Chinese book ends
            // a paragraph with a single line without blinking), everyone else
            // keeps it. Resolved once per block, before the placement loop.
            val blockWidowsOrphans = if (options.languageAwareWidowsOrphans) {
                ReaderScript.widowsOrphans(block.text, options.widowsOrphans)
            } else {
                options.widowsOrphans
            }
            if (block.isEmpty) {
                prevStyle = block.style
                continue
            }

            val shaped = shape(block, tokens, columnWidth)
            if (shaped.isEmpty()) {
                prevStyle = block.style
                continue
            }

            val align = block.style.textAlign ?: tokens.textAlign
            var i = 0
            while (i < shaped.size) {
                val line = shaped[i]
                if (!gapApplied) {
                    y += gapBeforeNext
                    gapApplied = true
                }

                if (y + line.heightPx > bottom + EPS) {
                    if (colLines.isEmpty()) {
                        // Taller than the content box: place it anyway so the
                        // engine always advances.
                        place(flatBlock, flatBlock.spine.index, shaped, i, i + 1, align)
                        placedInColumn++
                        i++
                        continue
                    }
                    if (placedInColumn < blockWidowsOrphans && shaped.size > 1) {
                        // Orphans: fewer than `blockWidowsOrphans` lines of the
                        // block would be left behind in this column, so the
                        // whole block moves on.
                        closeColumn()
                        i = 0
                        continue
                    }
                    closeColumn()
                    continue
                }

                var take = 0
                var probe = y
                while (i + take < shaped.size && probe + shaped[i + take].heightPx <= bottom + EPS) {
                    probe += shaped[i + take].heightPx
                    take++
                }

                val remaining = shaped.size - i
                if (take < remaining) {
                    // The block splits at the bottom of this column.
                    if (take < blockWidowsOrphans) {
                        closeColumn()
                        i = 0
                        continue
                    }
                    // Widows: pull one line back so the next column does not
                    // start with a single stranded line.
                    if (take > 1 && remaining - take < blockWidowsOrphans) take--
                }

                place(flatBlock, flatBlock.spine.index, shaped, i, i + take, align)
                placedInColumn += take
                i += take

                if (i == shaped.size) {
                    val spaceBefore = block.style.spaceBeforePx
                    val spaceAfter = prevStyle?.spaceAfterPx ?: 0f
                    gapBeforeNext = tokens.paraSpacingPx + maxOf(block.style.spaceAfterPx, spaceBefore, spaceAfter)
                    gapApplied = false
                    prevStyle = block.style
                } else {
                    closeColumn()
                }
            }
        }

        closeColumn()
        // Flush any remaining columns that did not fill the last page.
        if (pageColumns.isNotEmpty()) {
            pages.add(LayoutPage(pageIdx, pageColumns.toList()))
            pageColumns = ArrayList()
            pageIdx++
            colIdx = 0
        }
        if (pages.isEmpty()) pages.add(LayoutPage(0, emptyList()))

        return LayoutResult(tokens, pages, flatLines, chapters, blocks, measurer)
    }

    /**
     * Ink x for a line: where the line starts inside its column.
     *
     * - **Right**-aligned lines hug the right column edge.
     * - **Centred** lines sit in the middle. The first-line indent counts
     *   towards the line's width, because the indent is part of the line —
     *   centring a line without it would push the text left of the centre.
     * - Everything else starts at the column's left edge, offset by the indent.
     */
    private fun inkX(align: TextAlign, columnLeft: Float, columnWidth: Float, indent: Float, width: Float): Float =
        when (align) {
            TextAlign.RIGHT -> columnLeft + (columnWidth - width).coerceAtLeast(0f)
            TextAlign.CENTER -> {
                val occupied = width + indent
                columnLeft + ((columnWidth - occupied) / 2f).coerceAtLeast(0f)
            }
            else -> columnLeft + indent
        }

    /** Where to end a line, and whether the break had to be forced. */
    private data class BreakDecision(val end: Int, val forced: Boolean, val nextScanFrom: Int)

    /**
     * Decide where a line ends, mirroring the browser's break order:
     *
     *  0. if the whole remainder fits, it is one line — no break needed;
     *  1. otherwise take the latest **legal** break end ([breakEnds]) that fits;
     *  2. if no legal break fits, [OverflowWrap.BREAK_WORD] force-breaks the run
     *     (binary search over the monotonic prefix width) and
     *     [OverflowWrap.NORMAL] keeps the run on the line and lets it overflow.
     *
     * [scanFrom] resumes the breakpoint scan at the previous line's stop index:
     * the break set is sorted, and every entry before the last line's end is
     * re-skipped cheaply, so shaping one block touches each breakpoint at most
     * a line's worth of times instead of restarting the array every line.
     */
    private fun decideBreak(
        text: String,
        start: Int,
        available: Float,
        sliceWidth: (Int) -> Float,
        breakSet: IntArray,
        overflowWrap: OverflowWrap,
        scanFrom: Int,
    ): BreakDecision {
        // 0) nothing left to break.
        if (sliceWidth(text.length) <= available) {
            return BreakDecision(text.length, forced = false, nextScanFrom = breakSet.size)
        }

        // 1) the latest legal break end that fits.
        //
        // A break right after a whitespace is judged by the *trimmed* width:
        // the browser renders the break instead of the space, so the space
        // must not count against the available width.  Without this, a line
        // like "aa bb cc dd" in an 80 px column would stop at "aa bb" (raw
        // width of "aa bb cc " = 90 px > 80) even though the rendered text
        // "aa bb cc" is exactly 80 px and fits perfectly.
        var legal = 0
        var scan = scanFrom.coerceIn(0, breakSet.size)
        for (k in scan until breakSet.size) {
            val e = breakSet[k]
            if (e <= start) {
                scan = k + 1
                continue
            }
            val renderedEnd = trimTrailingWhitespace(text, start, e)
            val w = if (renderedEnd == e) sliceWidth(e) else sliceWidth(renderedEnd)
            if (w > available) break
            legal = e
            scan = k + 1
        }
        if (legal > 0) return BreakDecision(legal, forced = false, nextScanFrom = scan)

        // 2) no legal break fits — binary search directly over cluster boundaries so
        // neither sliceWidth nor line slicing can ever touch half a surrogate pair or VS.
        return if (overflowWrap == OverflowWrap.BREAK_WORD) {
            val bounds = Utf16Clusters.clusterBoundaries(text)
            var loIdx = bounds.indexOfFirst { it > start }
            if (loIdx < 0) return BreakDecision(text.length, forced = true, nextScanFrom = scan)
            val hiIdx = bounds.lastIndex
            var fitIdx = loIdx
            var l = loIdx
            var h = hiIdx
            while (l <= h) {
                val m = (l + h) ushr 1
                val e = bounds[m]
                if (sliceWidth(e) <= available) {
                    fitIdx = m
                    l = m + 1
                } else {
                    h = m - 1
                }
            }
            BreakDecision(bounds[fitIdx], forced = true, nextScanFrom = scan)
        } else {
            // 3) overflow-wrap: normal — keep the run on this line and let it
            //    overflow the column.
            BreakDecision(text.length, forced = true, nextScanFrom = breakSet.size)
        }
    }

    /**
     * Shape one block into lines that fit [columnWidthPx] (browser greedy fill).
     *
     * A break *after* a whitespace character consumes that whitespace: the
     * browser renders the break instead of the space, so the next line starts
     * after it and never with a leading space.
     */
    private fun shape(block: TextBlock, tokens: LayoutTokens, columnWidthPx: Float): List<ShapedLine> {
        val style = block.style
        val fontSize = tokens.fontSizePx * style.fontSizeScale
        // Image block with no alt text: one placeholder line sized at 3× line
        // height so renderers reserve visible space. The render layer draws
        // the actual bitmap (NativeEpubScreen reads bytes from the archive).
        if (block.imageSrc != null && block.text.isEmpty()) {
            val lineHeightMul = style.lineHeightMultiple ?: tokens.lineHeightMultiple
            val lineH = lineHeightMul * measurer.lineHeightPx(fontSize)
            return listOf(
                ShapedLine(
                    text = "",
                    start = 0,
                    end = 0,
                    fontSizePx = fontSize,
                    indentPx = 0f,
                    width = 0f,
                    heightPx = 3f * lineH,
                    baselinePx = 3f * lineH,
                    wordGaps = 0,
                    forced = false,
                    imageSrc = block.imageSrc,
                    linkHref = block.linkHref,
                ),
            )
        }
        val text = block.text
        val lineHeightMul = style.lineHeightMultiple ?: tokens.lineHeightMultiple
        val lineH = lineHeightMul * measurer.lineHeightPx(fontSize)
        val baseline = lineHeightMul * measurer.ascentPx(fontSize)
        val emPx = measurer.emAdvancePx(fontSize)
        val rawFirstLineIndent = tokens.firstLineIndentPx + style.textIndentEm * emPx
        val ls = tokens.letterSpacingPx
        // In a quantised column the first-line indent must itself be a whole
        // number of character cells, or the first line would end with a few
        // pixels of slack that the justification engine would have to spread
        // into the glyph gaps — the "假字距" the quantisation exists to avoid.
        //
        // KOReader's `cjk-tailored` hint adjusts the width AND the indent for
        // exactly this reason. The indent is rounded UP so that the indent is
        // never *narrower* than the reader asked for.
        val firstLineIndent = if (tokens.quantizeColumnToCells) {
            // The indent is subtracted from the available width, so it has to
            // be a whole number of cells for the first line to end on the
            // same grid as the rest. Rounded UP, so the indent is never
            // narrower than the reader asked for.
            val cell = emPx + ls
            if (cell.isFinite() && cell > 0f && rawFirstLineIndent > 0f) {
                // M character slots of blank space, measured the same way a
                // run of M characters is measured: M × fontSize + (M-1) ×
                // tracking. With the indent expressed this way, a first line
                // holding (N - M) characters is exactly as wide as the other
                // lines, so every line of the block ends on the same grid.
                // Rounded UP, so the indent is never narrower than the reader
                // asked for.
                val cells = kotlin.math.ceil(rawFirstLineIndent / cell).toInt().coerceAtLeast(1)
                cells * fontSize + (cells - 1).coerceAtLeast(0) * ls
            } else {
                rawFirstLineIndent
            }
        } else {
            rawFirstLineIndent
        }
        val breakSet = breakEnds(text, tokens.wordBreak)

        val out = ArrayList<ShapedLine>()
        var start = 0
        var lineNo = 0
        // Sorted-breakpoint scan cursor: resumes at the previous line's stop
        // index instead of walking the whole array again for every line.
        var breakScan = 0
        while (start < text.length) {
            val indent = if (lineNo == 0) firstLineIndent else 0f
            val available = (columnWidthPx - indent).coerceAtLeast(1f)
            val base = measurer.prefixWidth(text, start, fontSize, ls)
            // The width of the slice `text[start until e]`, measured the way
            // the renderer will draw it: every character occupies one CELL
            // (font size + tracking), so a slice of N characters is N cells
            // wide. The renderer advances by the same amount, which is what
            // keeps the measured line and the drawn line identical.
            // The width of the slice `text[start until e]`.
            //
            // Tracking is added BETWEEN characters, so a run of N characters
            // is N × fontSize + (N-1) × tracking wide — which is what the
            // canvas renderer actually draws.
            //
            // The measurer's prefix difference does not give that on its own:
            // `prefixWidth(n)` is the right edge of the first n characters and
            // includes the tracking that follows character n, so the
            // difference of two prefix widths counts one tracking value too
            // many (the tracking before `start` is subtracted even though it
            // is not part of this slice, and the tracking after `e` is counted
            // even though it is not part of it either).
            //
            // A slice that starts at 0 is measured correctly already — the
            // prefix of an empty range is 0, so nothing is over-counted there.
            val sliceWidth: (Int) -> Float = { e ->
                val raw = measurer.prefixWidth(text, e, fontSize, ls) - base
                if (start == 0) raw else raw - ls
            }

            val decision = decideBreak(text, start, available, sliceWidth, breakSet, tokens.overflowWrap, breakScan)
            breakScan = decision.nextScanFrom
            val end = decision.end
            val forced = decision.forced

            // A line never ends with whitespace: the trailing space becomes the
            // line break itself. `end` is a cluster boundary from decideBreak;
            // `safeEnd` is also snapped and guaranteed to advance by >= 1 cluster.
            var safeEnd = Utf16Clusters.snapToClusterStart(text, trimTrailingWhitespace(text, start, end))
            if (safeEnd <= start) safeEnd = Utf16Clusters.nextClusterEnd(text, start).coerceAtMost(text.length)
            val trimmedEnd = safeEnd
            if (trimmedEnd == start) {
                // The whole range was whitespace (a run of spaces at a break).
                start = end.coerceAtLeast(start)
            } else {
                val width = sliceWidth(trimmedEnd)
                out.add(
                    ShapedLine(
                        text = text.substring(start, trimmedEnd),
                        start = start,
                        end = trimmedEnd,
                        fontSizePx = fontSize,
                        indentPx = indent,
                        width = width,
                        heightPx = lineH,
                        baselinePx = baseline,
                        wordGaps = text.substring(start, trimmedEnd).count { isCollapsibleWhitespace(it) },
                        ideographGaps = countIdeographGaps(text, start, trimmedEnd),
                        forced = forced,
                        linkHref = block.linkHref,
                    ),
                )
                start = trimmedEnd
                lineNo++
            }

            // Whitespace at a line start is dropped, too.
            while (start < text.length && isCollapsibleWhitespace(text[start])) start++
        }
        return out
    }

    /** The chapters of the result, in reading order. */
    private fun buildChapters(document: EpubDocument): List<LayoutChapter> {
        val out = ArrayList<LayoutChapter>(document.spine.size)
        var blockStart = 0
        for (spine in document.spine) {
            out.add(LayoutChapter(spine.index, spine.charCount, blockStart, blockStart + spine.blocks.size))
            blockStart += spine.blocks.size
        }
        return out
    }
}
