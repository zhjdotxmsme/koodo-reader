package com.koodoreader.feature.tts

/**
 * Long-text chunking policy (P1-3 gap 4): beyond sentence splitting, a chapter
 * can be split into batches bounded by BOTH a paragraph count and a character
 * budget, so a single synthesis request cannot time out on long chapters.
 *
 * Pure Kotlin — unit-tested without the Android SDK.
 */
object TtsChunking {

    /** Default: at most 8 paragraphs and 2000 chars per synthesis batch. */
    const val DEFAULT_MAX_PARAGRAPHS = 8
    const val DEFAULT_MAX_CHARS = 2000

    /** One batch: its text and the offset of that text inside the chapter. */
    data class Batch(val text: String, val charStart: Int, val charEnd: Int)

    /**
     * Split [chapterText] into batches. Paragraphs are separated by blank lines.
     * A single paragraph longer than [maxChars] is hard-split at [maxChars]
     * boundaries (on a whitespace if possible) so no batch exceeds the budget.
     *
     * `maxParagraphs <= 0` or `maxChars <= 0` disables that bound (kept for
     * callers that only want one constraint).
     */
    fun split(
        chapterText: String,
        maxParagraphs: Int = DEFAULT_MAX_PARAGRAPHS,
        maxChars: Int = DEFAULT_MAX_CHARS,
    ): List<Batch> {
        if (chapterText.isEmpty()) return emptyList()
        // Match the *whole* paragraph including its trailing blank-line separator,
        // so the batch text is an exact substring of the chapter.
        val separators = Regex("\\n\\s*\\n")
        val out = ArrayList<Batch>()
        var cursor = 0
        var current = StringBuilder()
        var currentStart = -1
        var paraCount = 0

        fun flush() {
            if (current.isEmpty()) return
            var text = current.toString().replace(Regex("\\n\\s*\\n$"), "")
            if (text.isEmpty()) return
            out += Batch(text, currentStart, currentStart + text.length)
            current = StringBuilder()
            currentStart = -1
            paraCount = 0
        }

        while (cursor < chapterText.length) {
            val match = separators.find(chapterText, cursor)
            // Include the blank-line separator in the paragraph so batches are
            // exact substrings of the chapter (needed for offset fidelity).
            val paraEnd = if (match != null) match.range.last + 1 else chapterText.length
            val para = chapterText.substring(cursor, paraEnd)
            if (para.isNotBlank()) {
                val pieces = hardSplit(para, maxChars)
                var pieceOffset = 0
                for ((i, piece) in pieces.withIndex()) {
                    val pieceStart = cursor + pieceOffset
                    pieceOffset += piece.length
                    val wouldExceedChars = maxChars > 0 && current.length + piece.length > maxChars
                    val wouldExceedParas = maxParagraphs > 0 && i == 0 && paraCount >= maxParagraphs
                    if (current.isNotEmpty() && (wouldExceedChars || wouldExceedParas)) flush()
                    if (currentStart < 0) currentStart = pieceStart
                    current.append(piece)
                }
                paraCount++
            }
            cursor = paraEnd
        }
        flush()
        return out
    }

    /** Hard-split a paragraph that exceeds [maxChars], preferring a whitespace break. */
    private fun hardSplit(paragraph: String, maxChars: Int): List<String> {
        if (maxChars <= 0 || paragraph.length <= maxChars) return listOf(paragraph)
        val out = ArrayList<String>()
        var remaining = paragraph
        while (remaining.length > maxChars) {
            val safeMaxEnd = com.koodoreader.core.common.Utf16Clusters.snapToClusterStart(remaining, maxChars)
                .let { if (it <= 0) com.koodoreader.core.common.Utf16Clusters.nextClusterEnd(remaining, 0) else it }
            val window = remaining.substring(0, safeMaxEnd)
            val cut = window.lastIndexOfAny(charArrayOf(' ', '\n', '\t'))
            var take = if (cut >= safeMaxEnd / 2) cut + 1 else safeMaxEnd
            take = com.koodoreader.core.common.Utf16Clusters.snapToClusterStart(remaining, take)
            if (take <= 0) take = com.koodoreader.core.common.Utf16Clusters.nextClusterEnd(remaining, 0)
            out += remaining.substring(0, take)
            remaining = remaining.substring(take)
        }
        if (remaining.isNotEmpty()) out += remaining
        return out
    }
}
