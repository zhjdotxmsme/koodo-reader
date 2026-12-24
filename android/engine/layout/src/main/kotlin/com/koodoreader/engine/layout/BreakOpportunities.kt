package com.koodoreader.engine.layout

import com.koodoreader.core.common.Utf16Clusters

/**
 * Line-break opportunity rules — the CSS `word-break` / `line-break` subset the
 * pagination needs. Scanned by Unicode code point / grapheme cluster boundaries
 * so CJK Extension B–J ideographs (surrogate pairs) are real CJK break units and
 * base + variation-selector sequences are never split apart.
 */

/** True for a collapsible whitespace character (CSS `white-space: normal`). */
fun isCollapsibleWhitespace(ch: Char): Boolean = when (ch) {
    ' ', '\t', '\n', '\r', '\u000C', '\u000B' -> true
    else -> false
}

/** Code-point version of [isIdeograph]: supports supplementary-plane Han and kana/hangul/fullwidth. */
fun isIdeographCodePoint(cp: Int): Boolean = when {
    cp in 0x3400..0x4DBF -> true
    cp in 0x4E00..0x9FFF -> true
    cp in 0xF900..0xFAFF -> true
    Utf16Clusters.isIdeographic(cp) -> true // Ext C..J & compatibility extensions
    cp in 0x3040..0x30FF -> true // Hiragana + Katakana
    cp in 0x3005..0x3007 -> true
    cp in 0xAC00..0xD7A3 -> true // Hangul syllables
    cp in 0xFF00..0xFF60 -> true // fullwidth forms
    else -> false
}

/** True for a character the browser treats as breakable between neighbours (BMP delegate). */
fun isIdeograph(ch: Char): Boolean = isIdeographCodePoint(ch.code)

/**
 * Characters that may not start a line (行首禁则 / kinsoku shori).
 */
fun isLineStartProhibited(ch: Char): Boolean = ch in LINE_START_PROHIBITED

private val LINE_START_PROHIBITED: Set<Char> = setOf(
    ',', '.', '!', '?', ':', ';', ')', ']', '}',
    '、', '。', '，', '．', '！', '？', '：', '；', '…', '‥', '・', 'ー', '～',
    '）', '］', '｝', '〉', '》', '」', '』', '】', '〕', '〗', '〙', '〛',
    '％', '‰', '℃', '°',
    '々', '〻', 'ゝ', 'ゞ', 'ヽ', 'ヾ',
    'ぁ', 'ぃ', 'ぅ', 'ぇ', 'ぉ', 'っ', 'ゃ', 'ゅ', 'ょ', 'ゎ', 'ゕ', 'ゖ',
    'ァ', 'ィ', 'ゥ', 'ェ', 'ォ', 'ッ', 'ャ', 'ュ', 'ョ', 'ヮ', 'ヵ', 'ヶ',
)

/**
 * Characters that may not end a line (行尾禁则): opening brackets and quotes.
 */
fun isLineEndProhibited(ch: Char): Boolean = ch in LINE_END_PROHIBITED

private val LINE_END_PROHIBITED: Set<Char> = setOf(
    '(', '[', '{', '（', '［', '｛', '〈', '《', '「', '『', '【', '〔', '〖', '〘', '〚',
)

private fun isProhibitedBreak(text: String, end: Int): Boolean {
    if (end <= 0 || end >= text.length) return false
    // Never split a surrogate pair or a base + variation-selector / combining sequence.
    if (text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) return true
    val nextCp = text.codePointAt(end)
    if (Utf16Clusters.isVariationSelector(nextCp) || Utf16Clusters.isCombiningMark(nextCp)) return true
    if (isLineStartProhibited(text[end])) return true
    var prev = end - 1
    while (prev > 0 && isCollapsibleWhitespace(text[prev])) prev--
    return isLineEndProhibited(text[prev])
}

/**
 * All indices `e` (UTF-16 offsets, always cluster-aligned) at which a line may end.
 */
fun breakEnds(text: String, wordBreak: WordBreak): IntArray {
    if (text.isEmpty()) return IntArray(0)
    val out = ArrayList<Int>()
    if (wordBreak == WordBreak.BREAK_ALL) {
        var e = Utf16Clusters.nextClusterEnd(text, 0)
        while (true) {
            if (!isProhibitedBreak(text, e)) out.add(e)
            if (e >= text.length) break
            e = Utf16Clusters.nextClusterEnd(text, e)
        }
        return IntArray(out.size) { i -> out[i] }
    }

    var s = 0
    while (s < text.length) {
        val e = Utf16Clusters.nextClusterEnd(text, s)
        val beforeCp = text.codePointAt(s)
        val breakable = when {
            isCollapsibleWhitespace(text[s]) -> true
            wordBreak == WordBreak.NORMAL && e < text.length -> {
                val afterCp = text.codePointAt(e)
                // Clause punctuation U+3001/U+3002 sit in CJK Symbols & Punctuation
                // (outside fullwidth forms 0xFF00..0xFF60), so without this branch
                // they never offered a break AFTER them — e.g. `"A、B"` had no
                // break point between `、` and `B` and got glued to neighbouring
                // Latin words, forcing early wraps with a single huge space gap.
                // Kinsoku on `afterCp` (another closing mark) is enforced by
                // `isProhibitedBreak` below, so `。。` never splits.
                (isIdeographCodePoint(beforeCp) && isIdeographCodePoint(afterCp)) ||
                    beforeCp == 0x3001 || beforeCp == 0x3002
            }
            else -> false
        }
        if (breakable && !isProhibitedBreak(text, e)) out.add(e)
        s = e
    }
    return IntArray(out.size) { i -> out[i] }
}

/**
 * Counts the gaps **between two CJK ideographs** inside `text[start..end)` at
 * cluster boundaries (Ext B+ included).
 */
fun countIdeographGaps(text: String, start: Int, end: Int): Int {
    val from = Utf16Clusters.snapToClusterStart(text, start.coerceIn(0, text.length))
    val to = Utf16Clusters.snapToClusterStart(text, end.coerceIn(from, text.length))
    if (to - from < 2) return 0
    var count = 0
    var s = from
    var e = Utf16Clusters.nextClusterEnd(text, s)
    while (e < to && e > s) {
        val nextS = e
        val nextE = Utf16Clusters.nextClusterEnd(text, nextS)
        if (nextE <= to) {
            if (isIdeographCodePoint(text.codePointAt(s)) && isIdeographCodePoint(text.codePointAt(nextS))) {
                count++
            }
        }
        s = nextS
        e = nextE
    }
    return count
}

/**
 * Trim the trailing whitespace of a line, never cutting into a cluster.
 */
fun trimTrailingWhitespace(text: String, start: Int, end: Int): Int {
    var e = end.coerceIn(0, text.length)
    while (e > start && isCollapsibleWhitespace(text[e - 1])) e--
    return if (e == start) end else e
}
