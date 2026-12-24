package com.koodoreader.reader.shell.shelf

import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.reader.shell.org.ShelfSettings
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure layout model for the Reeden-style spine wall and spine shelf rows.
 * No Compose/Android imports so row packing, lean clearances and category label
 * band sizing are directly JVM-unit-testable.
 */
object SpineShelfLogic {

    /** One slot on a shelf board: either one standing book or a horizontal stack. */
    data class SpineSlotPlan(
        val books: List<BookEntity>,
        /** Total horizontal space allocated for this slot inside the Row (includes lean clearances). */
        val widthDp: Float,
        /** Drawn spine width (for stacks: slab length). */
        val spineWidthDp: Float,
        /** Drawn height of the standing book or total stack height. */
        val heightDp: Float,
        val tiltDeg: Float = 0f,
        val leftInsetDp: Float = 0f,
        val rightInsetDp: Float = 0f,
        val bottomLiftDp: Float = 0f,
        val isStack: Boolean = false,
    ) {
        /** Per-book slab thickness for horizontal stacks. */
        val stackThicknesses: List<Float>
            get() = if (isStack) books.map { stackBookThicknessDp(it) } else emptyList()
    }

    /** A cluster of category spines with a cream label band across the middle. */
    data class CategorySpineCluster(
        val name: String,
        val count: Int,
        val isSyntheticUncategorized: Boolean,
        val previewBooks: List<BookEntity>,
        /** Individual preview spine widths; their sum equals [clusterWidthDp]. */
        val previewSpineWidthsDp: List<Float>,
        val clusterWidthDp: Float,
        val previewHeightDp: Float,
    )

    private fun mix(bookKey: String): Int =
        ((bookKey.hashCode() * 1103515245L) + 12345L).ushr(16).toInt() and 0x7FFFFFFF

    /** Standing spine thickness (width in dp): 中档 typically ~34–44dp, 小/大 shifted accordingly. */
    fun spineWidthDp(book: BookEntity, sizeLabel: String): Float {
        val base = when (sizeLabel) {
            "小" -> 27f
            "大" -> 41f
            else -> 33f
        }
        val chars = book.totalChars
        val thickness = when {
            chars == null -> mix(book.key) % 9 // 0..8
            chars >= 500_000 -> 16
            chars >= 300_000 -> 12
            chars >= 200_000 -> 9
            chars >= 120_000 -> 6
            chars >= 60_000 -> 3
            else -> 0
        }
        val raw = base + thickness
        return when (sizeLabel) {
            "小" -> raw.coerceIn(26f, 42f)
            "大" -> raw.coerceIn(40f, 58f)
            else -> raw.coerceIn(32f, 50f)
        }
    }

    /** Standing spine height (in dp); bottoms are aligned on the board by the row container. */
    fun spineHeightDp(book: BookEntity, sizeLabel: String, jitterMode: String): Float {
        val base = when (sizeLabel) {
            "小" -> 122f
            "大" -> 166f
            else -> 144f
        }
        val m = mix(book.key)
        val offset = when (jitterMode) {
            "无" -> 0
            "错落" -> (m % 45L).toInt() - 22
            else -> (m % 21L).toInt() - 10
        }
        val raw = (base + offset).toFloat()
        return when (sizeLabel) {
            "小" -> raw.coerceIn(104f, 134f)
            "大" -> raw.coerceIn(142f, 186f)
            else -> raw.coerceIn(120f, 168f)
        }
    }

    /** Thickness of a horizontally lying book on a stack (16..23dp). */
    fun stackBookThicknessDp(book: BookEntity): Float = 16f + (mix(book.key) % 8)

    /** Length of a horizontal stack slab (~106..132dp, similar to standing book height). */
    fun stackSlabLengthDp(books: List<BookEntity>): Float {
        if (books.isEmpty()) return 108f
        val longest = books.maxOf { b ->
            val chars = b.totalChars ?: 0
            when {
                chars >= 300_000 -> 130f
                chars >= 180_000 -> 124f
                chars >= 100_000 -> 118f
                else -> 110f + (mix(b.key) % 8)
            }
        }
        return longest.coerceIn(106f, 134f)
    }

    /**
     * Exact horizontal overhangs of a rectangle rotated around its bottom-center pivot
     * (TransformOrigin(0.5f, 1f)) beyond its unrotated left/right edges.
     * Returns (leftOverhang, rightOverhang) in dp, both >= 0.
     */
    fun leanOverhangDp(widthDp: Float, heightDp: Float, tiltDeg: Float): Pair<Float, Float> {
        if (tiltDeg == 0f || widthDp <= 0f || heightDp <= 0f) return 0f to 0f
        val rad = Math.toRadians(abs(tiltDeg.toDouble()))
        val s = sin(rad).toFloat()
        val c = cos(rad).toFloat()
        val leftOverhang = (heightDp * s - (widthDp / 2f) * (1f - c)).coerceAtLeast(0f)
        val rightOverhang = leftOverhang
        return if (tiltDeg < 0f) leftOverhang to 0f else 0f to rightOverhang
    }

    /** Vertical dip of the lower corner below the pivot when tilted. */
    private fun cornerDipDp(widthDp: Float, tiltDeg: Float): Float {
        if (tiltDeg == 0f) return 0f
        return (widthDp / 2f) * sin(Math.toRadians(abs(tiltDeg.toDouble()))).toFloat()
    }

    fun makeStandingSlot(book: BookEntity, settings: ShelfSettings, allowTilt: Boolean): SpineSlotPlan {
        val w = spineWidthDp(book, settings.spineSize)
        val h = spineHeightDp(book, settings.spineSize, settings.spineHeightJitter)
        val m = mix(book.key)
        // Occasional gentle lean to the right (top tilts into reserved space on its right).
        val tilt = if (allowTilt && settings.spineCasual && m % 15L == 0L) {
            (7.0 + (m % 20L) * 0.1).toFloat() // +7.0° .. +8.9°, bounded well below 12°
        } else {
            0f
        }
        val (leftOver, rightOver) = leanOverhangDp(w, h, tilt)
        val leftInset = if (tilt != 0f) ceil(leftOver) + 2f else 0f
        val rightInset = if (tilt != 0f) ceil(rightOver) + 2f else 0f
        val lift = if (tilt != 0f) cornerDipDp(w, tilt) + 1.5f else 0f
        return SpineSlotPlan(
            books = listOf(book),
            widthDp = leftInset + w + rightInset,
            spineWidthDp = w,
            heightDp = h,
            tiltDeg = tilt,
            leftInsetDp = leftInset,
            rightInsetDp = rightInset,
            bottomLiftDp = lift,
            isStack = false,
        )
    }

    fun makeStackSlot(books: List<BookEntity>): SpineSlotPlan {
        val length = stackSlabLengthDp(books)
        val stackH = books.sumOf { stackBookThicknessDp(it).toDouble() }.toFloat()
        return SpineSlotPlan(
            books = books,
            widthDp = length,
            spineWidthDp = length,
            heightDp = stackH,
            tiltDeg = 0f,
            isStack = true,
        )
    }

    /**
     * Pack books onto shelf rows without exceeding [availWidthDp].
     * Invariants (unit-tested):
     *  - every input book appears in exactly one slot;
     *  - each row's sum(widthDp) + (n-1)*gap <= availWidthDp (when availWidthDp >= smallest book width);
     *  - the first slot of every row never tilts and has leftInset == 0 (left edge never leaves board);
     *  - rotated corners of every tilted book stay within [leftInset, spineWidth + rightInset].
     */
    fun planShelfRows(books: List<BookEntity>, availWidthDp: Float, settings: ShelfSettings): List<List<SpineSlotPlan>> {
        if (books.isEmpty() || availWidthDp <= 40f) return emptyList()
        val gap = settings.spineGapDp.toFloat().coerceIn(0f, 12f)
        val budget = availWidthDp - 1f // 1dp rounding safety

        val rows = ArrayList<List<SpineSlotPlan>>()
        var current = ArrayList<SpineSlotPlan>()
        var used = 0f
        var index = 0

        fun flushRow() {
            if (current.isNotEmpty()) rows.add(current.toList())
            current = ArrayList()
            used = 0f
        }

        while (index < books.size) {
            val m = mix(books[index].key)
            if (settings.spineCasual && m % 100L < 15L && index + 1 < books.size) {
                val stackCount = (2 + (m % 2)).toInt().coerceAtMost(books.size - index)
                val stackBooks = books.subList(index, index + stackCount).toList()
                val slot = makeStackSlot(stackBooks)
                val addedWidth = slot.widthDp + (if (current.isNotEmpty()) gap else 0f)
                if (used + addedWidth <= budget && stackCount >= 2) {
                    current.add(slot)
                    used += addedWidth
                    index += stackCount
                    continue
                }
            }

            // If the candidate does not fit in the remaining space of this row, flush first
            // and re-plan for an empty row (so a row's first book never leans or overhangs left).
            val probe = makeStandingSlot(books[index], settings, allowTilt = current.isNotEmpty())
            val probeExtra = probe.widthDp + (if (current.isNotEmpty()) gap else 0f)
            if (current.isNotEmpty() && used + probeExtra > budget) {
                flushRow()
            }
            val fitted = makeStandingSlot(books[index], settings, allowTilt = current.isNotEmpty())
            val addW = fitted.widthDp + (if (current.isNotEmpty()) gap else 0f)
            current.add(fitted)
            used += addW
            index++
        }
        flushRow()
        return rows
    }

    /** Rough advance width of text in dp at [fontSizeSp] (CJK ~ 1em, latin/digit ~ 0.56em). */
    fun estimateTextWidthDp(text: String, fontSizeSp: Float): Float {
        var w = 0f
        for (ch in text) {
            w += when {
                ch.code >= 0x2E80 -> fontSizeSp
                ch == ' ' -> fontSizeSp * 0.32f
                else -> fontSizeSp * 0.56f
            }
        }
        return w
    }

    /**
     * Group category overview cards into shelf boards holding several category spine clusters
     * side-by-side (Reeden 「全部」 spine wall with cream obi label bands).
     */
    fun planCategorySpineBoards(
        groups: List<ShelfCategoryGroup>,
        availWidthDp: Float,
        clusterGapDp: Float = 8f,
        maxPreviewBooks: Int = 5,
    ): List<List<CategorySpineCluster>> {
        if (groups.isEmpty() || availWidthDp <= 40f) return emptyList()
        val clusters = groups.map { g -> buildCategoryCluster(g, maxPreviewBooks) }
        val boards = ArrayList<List<CategorySpineCluster>>()
        var current = ArrayList<CategorySpineCluster>()
        var used = 0f
        for (c in clusters) {
            val extra = c.clusterWidthDp + (if (current.isNotEmpty()) clusterGapDp else 0f)
            if (current.isNotEmpty() && used + extra > availWidthDp) {
                boards.add(current.toList())
                current = ArrayList()
                used = 0f
            }
            val gapBefore = if (current.isNotEmpty()) clusterGapDp else 0f
            current.add(c)
            used += c.clusterWidthDp + gapBefore
        }
        if (current.isNotEmpty()) boards.add(current.toList())
        return boards
    }

    private fun buildCategoryCluster(group: ShelfCategoryGroup, maxPreviewBooks: Int): CategorySpineCluster {
        val previews = group.books.take(maxPreviewBooks.coerceAtLeast(1))
        val minBandWidth = estimateTextWidthDp(group.name, 13f) + 12f
        val naturalWidths = previews.map { 15f + (mix(it.key) % 5) } // 15..19dp each
        val naturalSum = naturalWidths.sum()
        val clusterW = maxOf(minBandWidth, naturalSum, 50f)
        val scaledWidths = if (naturalSum > 0f) {
            // Distribute any remaining band width evenly across preview spines so the spine row
            // fills the exact cluster width under the cream band.
            val extra = (clusterW - naturalSum) / previews.size
            naturalWidths.map { (it + extra).coerceAtLeast(10f) }
        } else {
            emptyList()
        }
        val scaledSum = scaledWidths.sum()
        val finalWidths = if (scaledSum > 0f) {
            scaledWidths.map { it * (clusterW / scaledSum) }
        } else {
            emptyList()
        }
        val m = previews.firstOrNull()?.let { mix(it.key) } ?: 0
        val height = 152f + (m % 13)
        return CategorySpineCluster(
            name = group.name,
            count = group.count,
            isSyntheticUncategorized = group.isSyntheticUncategorized,
            previewBooks = previews,
            previewSpineWidthsDp = finalWidths,
            clusterWidthDp = clusterW,
            previewHeightDp = height,
        )
    }

    /**
     * Clean, short spine title: drops bracketed promo tags like 【三联出品！】 and parenthesized
     * edition suffixes like （修订本） when a meaningful main title remains, and collapses whitespace.
     */
    fun cleanSpineTitle(rawTitle: String, maxChars: Int): String {
        if (maxChars <= 0) return ""
        var s = rawTitle
            .replace(Regex("\\s+"), " ")
            .trim()
        // Drop leading 【...】 or [...] tags when there is title text after them.
        while (true) {
            val m = Regex("^[【\\[][^】\\]]{1,30}[】\\]]\\s*").find(s) ?: break
            if (m.range.last + 1 >= s.length) break
            s = s.removeRange(m.range).trimStart()
        }
        // Cut at bracket/subtitle separator only when the prefix keeps >= 2 non-space chars.
        val cutIdx = s.indexOfFirst { it == '【' || it == '（' || it == '(' || it == '：' || it == ':' }
        if (cutIdx >= 2 && s.substring(0, cutIdx).count { !it.isWhitespace() } >= 2) {
            s = s.substring(0, cutIdx).trim()
        }
        val clean = s.trim().trimEnd('·', '—', '-', ',', '，')
        if (clean.isBlank()) return com.koodoreader.core.common.Utf16Clusters.takeClusters(rawTitle.filter { !it.isWhitespace() }, maxChars)
        return com.koodoreader.core.common.Utf16Clusters.takeClusters(clean, maxChars)
    }
}
