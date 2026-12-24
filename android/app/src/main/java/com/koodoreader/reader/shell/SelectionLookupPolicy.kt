package com.koodoreader.reader.shell

import com.koodoreader.core.common.Utf16Clusters

/**
 * Whether a selection is a short word/term worth looking up directly in the
 * dictionary (double-tap lookup, or auto preview), versus a longer passage that
 * should open the full selection toolbar first.
 */
object SelectionLookupPolicy {

    const val MAX_LOOKUP_CHARS = 32
    const val MAX_CJK_LOOKUP_CHARS = 14
    const val MAX_LATIN_WORDS = 5

    fun isLookupTerm(raw: String): Boolean {
        val text = raw.trim()
        if (text.isEmpty()) return false
        if (text.any { it == '\n' || it == '\r' }) return false
        val clusters = Utf16Clusters.splitClusters(text)
        if (clusters.size > MAX_LOOKUP_CHARS) return false
        var letters = 0
        var cjkCount = 0
        for (part in clusters) {
            val cp = part.codePointAt(0)
            if (Character.isLetterOrDigit(cp)) letters++
            if (isCjkCodePoint(cp)) cjkCount++
        }
        if (letters == 0) return false
        val hasCjk = cjkCount > 0
        if (hasCjk) {
            if (cjkCount > MAX_CJK_LOOKUP_CHARS) return false
            return !endsWithSentencePunctuation(text)
        }
        val words = text.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.size > MAX_LATIN_WORDS) return false
        return !endsWithSentencePunctuation(text)
    }

    private fun endsWithSentencePunctuation(text: String): Boolean =
        text.last() in charArrayOf('.', '!', '?', '。', '！', '？') && text.length > 4

    private fun isCjkCodePoint(cp: Int): Boolean =
        Utf16Clusters.isIdeographic(cp) || (cp in 0x3040..0x30FF)
}
