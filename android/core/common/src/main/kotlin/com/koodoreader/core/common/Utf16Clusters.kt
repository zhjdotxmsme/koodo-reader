package com.koodoreader.core.common

/**
 * UTF-16 safe code-point / grapheme-cluster (字素簇) boundary helpers for Han and
 * rare-character (CJK Ext A–J, compatibility, IVS/SVS) text.
 *
 * Why this exists: Java/Kotlin `String` indices, Android `Layout` offsets, DOM
 * `Range` offsets and EPUB CFI character offsets are all **UTF-16 code units**.
 * Keeping offsets in UTF-16 is correct — what breaks rare characters is walking
 * or slicing by single [Char], which cuts a surrogate pair (or a base + variation
 * selector sequence) in half.
 *
 * A *cluster* (the minimum unit this helper treats as indivisible) is:
 *   `baseCodePoint (VS | combiningMark)* (ZWJ baseCodePoint (VS | combiningMark)*)*`
 * where VS covers both FE00–FE0F (VS1–16 / SVS) and E0100–E01EF (VS17–256 / IVS).
 *
 * All returned indices are UTF-16 code-unit offsets into the input string.
 */
object Utf16Clusters {

    private const val ZWJ = 0x200D

    fun isVariationSelector(cp: Int): Boolean =
        cp in 0xFE00..0xFE0F || cp in 0xE0100..0xE01EF

    fun isCombiningMark(cp: Int): Boolean = when (Character.getType(cp)) {
        Character.NON_SPACING_MARK.toInt(),
        Character.COMBINING_SPACING_MARK.toInt(),
        Character.ENCLOSING_MARK.toInt(),
        -> true
        else -> false
    }

    fun isIdeographic(cp: Int): Boolean = Character.isIdeographic(cp)

    fun isPua(cp: Int): Boolean =
        cp in 0xE000..0xF8FF || cp in 0xF0000..0xFFFFD || cp in 0x100000..0x10FFFD

    /** Length in UTF-16 code units of the code point starting at [index] (at least 1). */
    private fun charCountAt(text: CharSequence, index: Int): Int {
        val c = text[index]
        return if (Character.isHighSurrogate(c) &&
            index + 1 < text.length &&
            Character.isLowSurrogate(text[index + 1])
        ) 2 else 1
    }

    private fun codePointAt(text: CharSequence, index: Int): Int =
        if (charCountAt(text, index) == 2) {
            Character.toCodePoint(text[index], text[index + 1])
        } else {
            text[index].code
        }

    /** Start index (in UTF-16 units) of the code point ending right before [index]. */
    private fun charStartBefore(text: CharSequence, index: Int): Int {
        var i = index - 1
        if (i > 0 && Character.isLowSurrogate(text[i]) && Character.isHighSurrogate(text[i - 1])) i--
        return i.coerceAtLeast(0)
    }

    /**
     * Returns the UTF-16 end of the cluster starting at (or containing, when [start]
     * was clamped to a boundary) [start]. Always strictly advances when [start] < length.
     */
    fun nextClusterEnd(text: CharSequence, start: Int): Int {
        val len = text.length
        if (start >= len) return len
        var i = start.coerceAtLeast(0)
        i += charCountAt(text, i)
        while (i < len) {
            val cp = codePointAt(text, i)
            when {
                isVariationSelector(cp) || isCombiningMark(cp) -> i += charCountAt(text, i)
                cp == ZWJ -> {
                    i += charCountAt(text, i)
                    if (i < len) i += charCountAt(text, i)
                }
                else -> return i
            }
        }
        return len
    }

    /**
     * Snap [index] DOWN to the start of the cluster containing it. For an index
     * already on a cluster boundary (including 0 and length) returns [index].
     */
    fun snapToClusterStart(text: CharSequence, index: Int): Int {
        val len = text.length
        var i = index.coerceIn(0, len)
        if (i <= 0 || i >= len) return i
        if (Character.isLowSurrogate(text[i]) && Character.isHighSurrogate(text[i - 1])) i--
        while (i > 0) {
            val cpAt = codePointAt(text, i)
            val prevPos = charStartBefore(text, i)
            val cpBefore = codePointAt(text, prevPos)
            if (isVariationSelector(cpAt) || isCombiningMark(cpAt) || cpAt == ZWJ || cpBefore == ZWJ) {
                i = prevPos
            } else {
                break
            }
        }
        return i
    }

    /** Start of the previous cluster strictly before [end]. */
    fun prevClusterStart(text: CharSequence, end: Int): Int {
        if (end <= 0 || text.isEmpty()) return 0
        val e = end.coerceAtMost(text.length)
        val prevUnitPos = charStartBefore(text, e)
        return snapToClusterStart(text, prevUnitPos)
    }

    /** Sorted cluster boundaries including 0 and `text.length`. */
    fun clusterBoundaries(text: CharSequence): IntArray {
        val out = ArrayList<Int>()
        out.add(0)
        var i = 0
        while (i < text.length) {
            i = nextClusterEnd(text, i)
            out.add(i)
        }
        return out.toIntArray()
    }

    /** Number of clusters in [text]. */
    fun countClusters(text: CharSequence): Int {
        var count = 0
        var i = 0
        while (i < text.length) {
            i = nextClusterEnd(text, i)
            count++
        }
        return count
    }

    /** Split [text] into whole clusters (never cuts a surrogate pair or base+VS sequence). */
    fun splitClusters(text: CharSequence): List<String> {
        if (text.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        var i = 0
        while (i < text.length) {
            val next = nextClusterEnd(text, i)
            out.add(text.substring(i, next))
            i = next
        }
        return out
    }

    /** Truncate to at most [maxCodeUnits] UTF-16 code units without cutting a cluster. */
    fun takeSafe(text: CharSequence, maxCodeUnits: Int): String {
        if (maxCodeUnits <= 0 || text.isEmpty()) return ""
        if (text.length <= maxCodeUnits) return text.toString()
        val end = snapToClusterStart(text, maxCodeUnits)
        return text.substring(0, end)
    }

    /** Keep at most [maxClusters] clusters from the start of [text]. */
    fun takeClusters(text: CharSequence, maxClusters: Int): String {
        if (maxClusters <= 0 || text.isEmpty()) return ""
        var end = 0
        var n = 0
        while (n < maxClusters && end < text.length) {
            end = nextClusterEnd(text, end)
            n++
        }
        return text.substring(0, end)
    }

    /** Safe substring: both ends snapped down to cluster starts. */
    fun substringSafe(text: CharSequence, start: Int, end: Int): String {
        val len = text.length
        var a = start.coerceIn(0, len)
        var b = end.coerceIn(0, len)
        a = snapToClusterStart(text, a)
        b = snapToClusterStart(text, b)
        if (b < a) b = a
        return text.substring(a, b)
    }

    /** True iff every surrogate in [text] is part of a valid high+low pair. */
    fun hasOnlyWellFormedSurrogates(text: CharSequence): Boolean {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= text.length || !Character.isLowSurrogate(text[i + 1])) return false
                i += 2
            } else if (Character.isLowSurrogate(c)) {
                return false
            } else {
                i++
            }
        }
        return true
    }
}
