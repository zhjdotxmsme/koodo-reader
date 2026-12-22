package com.koodoreader.engine.layout

/**
 * Line-break opportunity rules — the CSS `word-break` / `line-break` subset the
 * pagination needs.
 *
 * CSS defines break opportunities per *character pair* (a break is allowed
 * between characters `a` and `b` when the `line-break` property permits it).
 * The full table is huge (UAX #14); this module implements the three cases that
 * actually occur in EPUB text:
 *
 *  1. a break **after** a collapsible whitespace character (all modes);
 *  2. a break **between two adjacent CJK ideographs** (NORMAL only — the
 *     browser default `line-break: auto` allows it, which is how CJK text
 *     wraps without spaces);
 *  3. a break between any two characters (BREAK_ALL — the mode the desktop
 *     engine applies to CJK paragraphs via its default stylesheet).
 *
 * KEEP_ALL keeps only rule 1, which is the CJK "禁则"/`word-break: keep-all`
 * behaviour the desktop reader offers for Western-language CJK paragraphs.
 *
 * CJK Ext-B ideographs (U+20000+) are surrogate pairs in UTF-16, so a
 * per-character scan cannot see them; those characters therefore only break
 * under BREAK_ALL (or through [OverflowWrap.BREAK_WORD] in the shaper). This is
 * a deliberate, documented approximation — real CJK Ext-B text is rare in
 * EPUBs and the desktop engine (browser) handles it natively.
 */

/** True for a collapsible whitespace character (CSS `white-space: normal`). */
fun isCollapsibleWhitespace(ch: Char): Boolean = when (ch) {
    ' ', '\t', '\n', '\r', '\u000C', '\u000B' -> true
    else -> false
}

/**
 * True for a character the browser treats as breakable between neighbours:
 * CJK ideographs, kana, Hangul, and fullwidth forms.
 */
fun isIdeograph(ch: Char): Boolean = when {
    ch in '\u3400'..'\u4DBF' -> true // CJK Extension A
    ch in '\u4E00'..'\u9FFF' -> true // CJK Unified Ideographs
    ch in '\uF900'..'\uFAFF' -> true // CJK Compatibility Ideographs
    ch in '\u3040'..'\u30FF' -> true // Hiragana + Katakana
    ch in '\u3005'..'\u3007' -> true // vertical ideographic description
    ch in '\uAC00'..'\uD7A3' -> true // Hangul Jamo + Syllables
    ch in '\uFF00'..'\uFF60' -> true // fullwidth forms
    else -> false
}

/**
 * Characters that may not start a line (行首禁则 / kinsoku shori): closing
 * brackets and quotes, sentence punctuation, small kana, iteration marks.
 *
 * The list is the CJK core of UAX #14's `CL`/`CP`/`EX`/`IS` classes plus the
 * Japanese small-kana rule; it intentionally does not try to be the full table.
 */
fun isLineStartProhibited(ch: Char): Boolean = ch in LINE_START_PROHIBITED

private val LINE_START_PROHIBITED: Set<Char> = setOf(
    // ASCII / Latin punctuation.
    ',', '.', '!', '?', ':', ';', ')', ']', '}',
    // CJK & fullwidth punctuation.
    '、', '。', '，', '．', '！', '？', '：', '；', '…', '‥', '・', 'ー', '～',
    '）', '］', '｝', '〉', '》', '」', '』', '】', '〕', '〗', '〙', '〛',
    '％', '‰', '℃', '°',
    // Iteration marks.
    '々', '〻', 'ゝ', 'ゞ', 'ヽ', 'ヾ',
    // Small kana (Japanese line-start prohibition).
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

/**
 * Whether breaking before `end` would violate kinsoku, looking past trailing
 * whitespace on the line (the shaper trims it, so `"（ "` still ends with `（`).
 */
private fun isProhibitedBreak(text: String, end: Int): Boolean {
    if (end <= 0 || end >= text.length) return false
    // Never split a surrogate pair.
    if (text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) return true
    if (isLineStartProhibited(text[end])) return true
    var prev = end - 1
    while (prev > 0 && isCollapsibleWhitespace(text[prev])) prev--
    return isLineEndProhibited(text[prev])
}

/**
 * All indices `e` at which a line **may end** (i.e. break *after* char `e - 1`),
 * in ascending order. `0` is never included: a line must be non-empty.
 *
 * Kinsoku (避头尾) is applied in every [WordBreak] mode, including
 * [WordBreak.BREAK_ALL]: `break-all` relaxes *where* a break may occur but a
 * browser still refuses to start a line with `。` or end one with `「`.
 */
fun breakEnds(text: String, wordBreak: WordBreak): IntArray {
    when {
        text.isEmpty() -> return IntArray(0)

        wordBreak == WordBreak.BREAK_ALL ->
            return IntArray(text.length) { i -> i + 1 }
                .filter { !isProhibitedBreak(text, it) }
                .toIntArray()

        else -> {
            val out = ArrayList<Int>()
            for (i in 1..text.length) {
                val before = text[i - 1]
                val breakable = when {
                    isCollapsibleWhitespace(before) -> true
                    wordBreak == WordBreak.NORMAL && i < text.length &&
                        isIdeograph(before) && isIdeograph(text[i]) -> true
                    else -> false
                }
                if (breakable && !isProhibitedBreak(text, i)) out.add(i)
            }
            return IntArray(out.size) { i -> out[i] }
        }
    }
}

/**
 * Counts the gaps **between two ideographs** inside `text[start..end)`.
 *
 * These are the gaps that inter-ideograph justification stretches. Chinese
 * text has no word gaps, so this is the only kind of gap available to
 * distribute the leftover width of a justified Chinese line.
 *
 * The count is of *gaps*, so a run of N ideographs yields N-1 gaps.
 *
 * @return the number of adjacent ideograph pairs in the range.
 */
fun countIdeographGaps(text: String, start: Int, end: Int): Int {
    val from = start.coerceIn(0, text.length)
    val to = end.coerceIn(from, text.length)
    if (to - from < 2) return 0
    var count = 0
    for (i in from until to - 1) {
        if (isIdeograph(text[i]) && isIdeograph(text[i + 1])) count++
    }
    return count
}

/**
 * Trim the trailing whitespace of a line, since the browser moves a line-ending
 * space to the next line and drops it there.
 *
 * @return `end` moved back past any trailing collapsible whitespace, never below
 *   [start] (a whitespace-only remainder is kept as-is so the shaper always
 *   advances).
 */
fun trimTrailingWhitespace(text: String, start: Int, end: Int): Int {
    var e = end
    while (e > start && isCollapsibleWhitespace(text[e - 1])) e--
    return if (e == start) end else e
}
