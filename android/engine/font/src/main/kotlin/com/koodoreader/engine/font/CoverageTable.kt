package com.koodoreader.engine.font

/**
 * Immutable set of Unicode code points stored as sorted, non-overlapping,
 * inclusive intervals `[lo, hi]` (pairs in [intervals]) plus optional cmap
 * format-14 variation-selector mappings.
 *
 * Binary searches run in O(log N) with zero allocation on lookup; all state is
 * deeply immutable and safe to share across threads.
 */
class CoverageTable private constructor(
    /** `[lo0, hi0, lo1, hi1, ...]` sorted, non-overlapping, non-adjacent. */
    private val intervals: IntArray,
    /** Sorted unique `(baseCp << 32) | vsCp` keys from non-default UVS records. */
    private val nonDefaultUvs: LongArray,
    /** Sorted unique `(baseCp << 32) | vsCp` keys from default UVS records. */
    private val defaultUvs: LongArray,
) {
    val intervalCount: Int get() = intervals.size / 2
    val hasUvsTable: Boolean get() = nonDefaultUvs.isNotEmpty() || defaultUvs.isNotEmpty()

    fun hasCodePoint(cp: Int): Boolean {
        if (cp !in 0..0x10FFFF) return false
        var lo = 0
        var hi = intervalCount - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val s = intervals[mid * 2]
            val e = intervals[mid * 2 + 1]
            if (cp < s) hi = mid - 1
            else if (cp > e) lo = mid + 1
            else return true
        }
        return false
    }

    /**
     * Whether [baseCp] plus optional variation selector(s) in [variationSelectors]
     * can be drawn by this font. With no VS, checks base coverage. When the font
     * has no UVS table, falls back to base coverage so a base character is not
     * treated as missing merely for carrying a variation selector.
     */
    fun hasCluster(baseCp: Int, variationSelectors: IntArray = EMPTY_INTS): Boolean {
        if (!hasCodePoint(baseCp)) return false
        if (variationSelectors.isEmpty()) return true
        val vs = variationSelectors[0]
        val key = (baseCp.toLong() shl 32) or (vs.toLong() and 0xffffffffL)
        if (binarySearchLong(nonDefaultUvs, key) >= 0) return true
        if (binarySearchLong(defaultUvs, key) >= 0) return true
        return !hasUvsTable
    }

    /** Appends inclusive `IntRange`s of intersection with `[lo, hi]` to [out]. */
    fun collectRangesIntersecting(lo: Int, hi: Int, out: MutableList<IntRange>) {
        if (lo > hi || intervalCount == 0) return
        // First interval whose end >= lo (binary search on ends).
        var a = 0
        var b = intervalCount - 1
        var first = intervalCount
        while (a <= b) {
            val m = (a + b) ushr 1
            if (intervals[m * 2 + 1] >= lo) { first = m; b = m - 1 } else a = m + 1
        }
        for (i in first until intervalCount) {
            val s = intervals[i * 2]
            val e = intervals[i * 2 + 1]
            if (s > hi) break
            val cs = if (s > lo) s else lo
            val ce = if (e < hi) e else hi
            if (cs <= ce) out.add(IntRange(cs, ce))
        }
    }

    fun codePointsSorted(): IntArray {
        val out = IntArray(countCodePoints())
        var p = 0
        for (i in 0 until intervalCount) {
            val s = intervals[i * 2]
            val e = intervals[i * 2 + 1]
            for (cp in s..e) out[p++] = cp
        }
        return out
    }

    fun countCodePoints(): Int {
        var n = 0L
        for (i in 0 until intervalCount) n += (intervals[i * 2 + 1] - intervals[i * 2] + 1).toLong()
        return n.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    fun toCssUnicodeRange(): String = toCssUnicodeRange(intervals)

    fun toRangesList(): List<IntRange> {
        val out = ArrayList<IntRange>(intervalCount)
        for (i in 0 until intervalCount) out.add(IntRange(intervals[i * 2], intervals[i * 2 + 1]))
        return out
    }

    companion object {
        private val EMPTY_INTS = IntArray(0)

        fun build(codePoints: Collection<Int>): CoverageTable =
            fromRanges(codePoints.filter { it in 0..0x10FFFF }.map { IntRange(it, it) })

        fun fromRanges(ranges: List<IntRange>, nonDefaultUvs: LongArray = LongArray(0), defaultUvs: LongArray = LongArray(0)): CoverageTable {
            val sorted = ranges.asSequence()
                .filter { it.first in 0..0x10FFFF && it.last >= it.first && it.last <= 0x10FFFF }
                .sortedBy { it.first }
                .toList()
            if (sorted.isEmpty()) {
                return CoverageTable(IntArray(0), nonDefaultUvs.distinct().sorted().toLongArray(), defaultUvs.distinct().sorted().toLongArray())
            }
            val merged = ArrayList<IntArray>()
            for (r in sorted) {
                if (merged.isEmpty()) {
                    merged.add(intArrayOf(r.first, r.last))
                } else {
                    val last = merged[merged.size - 1]
                    // Merge overlapping or directly adjacent intervals.
                    if (r.first.toLong() <= last[1].toLong() + 1L) {
                        if (r.last > last[1]) last[1] = r.last
                    } else {
                        merged.add(intArrayOf(r.first, r.last))
                    }
                }
            }
            val arr = IntArray(merged.size * 2)
            for (i in merged.indices) {
                arr[i * 2] = merged[i][0]
                arr[i * 2 + 1] = merged[i][1]
            }
            return CoverageTable(
                arr,
                nonDefaultUvs.distinct().sorted().toLongArray(),
                defaultUvs.distinct().sorted().toLongArray(),
            )
        }

        fun toCssUnicodeRange(intervals: IntArray): String {
            val sb = StringBuilder()
            var i = 0
            while (i < intervals.size) {
                val s = intervals[i]
                val e = intervals[i + 1]
                if (sb.isNotEmpty()) sb.append(", ")
                sb.append("U+").append(s.toString(16).uppercase())
                if (e != s) sb.append("-").append(e.toString(16).uppercase())
                i += 2
            }
            return sb.toString()
        }

        private fun binarySearchLong(a: LongArray, key: Long): Int {
            var lo = 0
            var hi = a.size - 1
            while (lo <= hi) {
                val m = (lo + hi) ushr 1
                val v = a[m]
                if (v < key) lo = m + 1 else if (v > key) hi = m - 1 else return m
            }
            return -(lo + 1)
        }
    }
}
