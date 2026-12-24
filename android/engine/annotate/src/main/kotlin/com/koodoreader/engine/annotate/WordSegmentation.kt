package com.koodoreader.engine.annotate

import com.koodoreader.core.common.Utf16Clusters

/**
 * Word segmentation for the long-press initial selection (P0-6 item 4).
 *
 * ## Why this exists
 *
 * A long press starts a selection at a **word**, not a character. For Latin
 * text that is easy — spaces delimit words. For CJK there are no spaces, so
 * "which characters form a word" needs a rule.
 *
 * Android ships ICU (`android.icu.text.BreakIterator`), which is the real
 * answer, but it is an Android API and this module is pure JVM. So the
 * decision is split in two:
 *
 * - [segment] is a pure-JVM heuristic that needs no platform. It is what the
 *   unit tests pin, and it is the fallback the host uses when ICU is
 *   unavailable.
 * - The host may call ICU's `BreakIterator.getWordInstance` first and only
 *   fall back to this when it throws. Either way the selection must start on
 *   a boundary the user recognises as a word.
 *
 * ## The heuristic
 *
 * Runs are split at every transition between script classes: CJK ideographs,
 * kana, hangul, Latin letters/digits, and whitespace. That gives the right
 * answer for the common cases — a CJK clause with an embedded English term or
 * number comes back as three runs, which is what a reader expects to select —
 * without pretending to be a dictionary-based segmenter. Real CJK word
 * segmentation needs a word list; guessing at one here would produce
 * confident-looking wrong splits.
 *
 * Punctuation is always its own run, so a selection can never swallow a comma
 * or a closing bracket into the word before it.
 *
 * ## Every literal in this file is ASCII
 *
 * The script ranges are written as `'\uXXXX'` escapes. Literal ideographs are
 * unreadable in a diff, and one was already silently mangled: the
 * compatibility-ideograph range came out as U+8C48..U+FAFF, which swallowed
 * the entire Hangul block, so Korean text segmented as CJK. Escapes make the
 * ranges reviewable and survive any editor encoding.
 */
object WordSegmentation {

    /** What kind of characters a run is made of. */
    enum class Script {
        CJK,
        KANA,
        HANGUL,
        LATIN,
        DIGIT,
        SPACE,
        PUNCTUATION,
        OTHER,
    }

    /** One selectable run: [start] inclusive, [end] exclusive. */
    data class Word(val start: Int, val end: Int, val script: Script) {
        val length: Int get() = end - start
    }

    // Script block boundaries, as explicit code points.
    private const val CJK_EXT_A_START = '\u3400'
    private const val CJK_EXT_A_END = '\u4DBF'
    private const val CJK_UNIFIED_START = '\u4E00'
    private const val CJK_UNIFIED_END = '\u9FFF'
    private const val CJK_COMPAT_START = '\uF900'
    private const val CJK_COMPAT_END = '\uFAFF'

    /**
     * Lead surrogates of the supplementary CJK planes (Ext B and beyond).
     *
     * A Char is 16-bit and Kotlin has no `\u{...}` escape, so a supplementary
     * code point can only be matched by its surrogate halves. Every Ext B+ code
     * point encodes to a lead in U+D840..U+D87F, which is disjoint from the
     * Hangul syllable block (ends U+D7A3) — so this range cannot steal Korean.
     */
    private const val CJK_SURROGATE_LEAD_START = '\uD840'
    private const val CJK_SURROGATE_LEAD_END = '\uD87F'

    private const val KANA_START = '\u3040'
    private const val KANA_END = '\u30FF'
    private const val HANGUL_START = '\uAC00'
    private const val HANGUL_END = '\uD7A3'

    /** CJK symbols/punctuation, and the half/full-width forms block. */
    private const val CJK_PUNCT_START = '\u3000'
    private const val CJK_PUNCT_END = '\u303F'
    private const val FULLWIDTH_START = '\uFF00'
    private const val FULLWIDTH_END = '\uFFEF'

    /** ASCII punctuation that must always break a run. */
    private const val ASCII_PUNCTUATION = ".,;:!?\"'()[]{}<>/\\|@#$%^&*_-+=`~"

    /** Sentence terminators, ASCII and CJK, plus a newline. */
    private const val SENTENCE_TERMINATORS = ".!?\u3002\uFF01\uFF1F\n"

    /**
     * Classify one character.
     *
     * Anything unrecognised is [Script.OTHER] and becomes its own run rather
     * than being merged into a neighbour of unknown type.
     */
    fun scriptOf(c: Char): Script = scriptOfCodePoint(c.code)

    fun scriptOfCodePoint(cp: Int): Script = when {
        Character.isWhitespace(cp) -> Script.SPACE
        cp in 0xD800..0xDFFF -> Script.OTHER
        cp in CJK_EXT_A_START.code..CJK_EXT_A_END.code -> Script.CJK
        cp in CJK_UNIFIED_START.code..CJK_UNIFIED_END.code -> Script.CJK
        cp in CJK_COMPAT_START.code..CJK_COMPAT_END.code -> Script.CJK
        Utf16Clusters.isIdeographic(cp) -> Script.CJK
        cp in KANA_START.code..KANA_END.code -> Script.KANA
        cp in HANGUL_START.code..HANGUL_END.code -> Script.HANGUL
        Character.isDigit(cp) -> Script.DIGIT
        Character.isLetter(cp) -> Script.LATIN
        cp <= 0xFFFF && isPunctuation(cp.toChar()) -> Script.PUNCTUATION
        else -> Script.OTHER
    }

    /**
     * CJK punctuation, ASCII punctuation, and the full-width forms.
     *
     * Kept explicit rather than using `Character.getType` because the exact
     * set matters: a comma must always break a run, while an apostrophe
     * inside "don't" must not (it is ASCII punctuation here, so it does break
     * — the run is the word minus the apostrophe, which is the behaviour the
     * reader's long press wants for a selection anchor).
     */
    private fun isPunctuation(c: Char): Boolean = when {
        c in CJK_PUNCT_START..CJK_PUNCT_END -> true
        c in FULLWIDTH_START..FULLWIDTH_END -> true
        ASCII_PUNCTUATION.indexOf(c) >= 0 -> true
        else -> false
    }

    /**
     * Split [text] into runs.
     *
     * Whitespace runs are returned too — the caller decides whether to skip
     * them (a long press never selects whitespace) — so this stays a faithful
     * description of the text rather than a filtered view of it.
     */
    fun segment(text: String): List<Word> {
        if (text.isEmpty()) return emptyList()
        val words = mutableListOf<Word>()
        var start = 0
        var script = scriptOfCodePoint(text.codePointAt(0))
        var i = Character.charCount(text.codePointAt(0))
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val next = scriptOfCodePoint(cp)
            if (next != script) {
                words += Word(start, i, script)
                start = i
                script = next
            }
            i += Character.charCount(cp)
        }
        words += Word(start, text.length, script)
        return words
    }

    /**
     * The run a long press at [offset] should select.
     *
     * Whitespace is never selected: a press on a space falls through to the
     * neighbouring word, preferring the one before it (reading order), which
     * is what a reader means by "I pressed there". A press on punctuation
     * selects just that mark.
     *
     * @return the run, or null when [offset] is outside [text].
     */
    fun wordAt(text: String, offset: Int): Word? {
        if (text.isEmpty() || offset < 0 || offset >= text.length) return null
        val words = segment(text)
        val hit = words.firstOrNull { offset in it.start until it.end } ?: return null
        if (hit.script != Script.SPACE) return hit
        val before = words.lastOrNull { it.end <= hit.start && it.script != Script.SPACE }
        val after = words.firstOrNull { it.start >= hit.end && it.script != Script.SPACE }
        return before ?: after ?: hit
    }

    /**
     * Grow a selection from [start]..[end] to the enclosing sentence.
     *
     * Used by the "extend to sentence" gesture: it walks outward to the
     * nearest sentence terminator on each side, so the result is a whole
     * sentence regardless of which word the selection started on.
     *
     * The terminator itself is included, so the selection reads as a sentence
     * and not as a sentence missing its full stop.
     */
    fun sentenceRange(text: String, start: Int, end: Int): Pair<Int, Int> {
        if (text.isEmpty()) return 0 to 0
        val from = start.coerceIn(0, text.length)
        val to = end.coerceIn(from, text.length)

        var left = from
        // Walk until text[left - 1] is the terminator, so `left` already sits
        // at the sentence start; skip any whitespace after the terminator.
        while (left > 0 && SENTENCE_TERMINATORS.indexOf(text[left - 1]) < 0) left--
        while (left < to && text[left].isWhitespace()) left++

        var right = to
        while (right < text.length && SENTENCE_TERMINATORS.indexOf(text[right]) < 0) right++
        // Include the terminator itself.
        if (right < text.length) right++

        return left.coerceAtMost(right) to right
    }

    /**
     * Grow a selection from [start]..[end] to the enclosing paragraph.
     *
     * A paragraph boundary is a blank line (or the start/end of the text).
     * Used by the "extend to paragraph" gesture.
     */
    fun paragraphRange(text: String, start: Int, end: Int): Pair<Int, Int> {
        if (text.isEmpty()) return 0 to 0
        val from = start.coerceIn(0, text.length)
        val to = end.coerceIn(from, text.length)

        var left = from
        while (left > 0) {
            if (text[left - 1] == '\n' && (left - 2 < 0 || text[left - 2] == '\n')) break
            left--
        }
        var right = to
        while (right < text.length) {
            if (text[right] == '\n' && (right + 1 >= text.length || text[right + 1] == '\n')) break
            right++
        }
        return left to right
    }
}
