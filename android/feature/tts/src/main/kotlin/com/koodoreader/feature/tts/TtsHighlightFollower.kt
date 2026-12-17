package com.koodoreader.feature.tts

/**
 * Sentence-level highlight follow (P1-3 gap 6).
 *
 * The renderer already highlights whole blocks by index (see
 * `NativeNoteHighlights.blockColorsForPage`). TTS utterances carry character
 * offsets into the chapter's plain text ([TtsUtterance.charStart]/[charEnd]).
 * This class is the pure bridge: given the current utterance and a list of
 * line spans (char offsets → block index), it yields the block to highlight.
 *
 * Keeping it pure means the mapping is JVM-testable; the host only has to
 * translate the resulting block index into the renderer's `Map<Int, Long>`.
 */
class TtsHighlightFollower(
    private val lines: List<LineSpan>,
) {
    /** The char range of a rendered line and the block it belongs to. */
    data class LineSpan(val charStart: Int, val charEnd: Int, val blockIndex: Int)

    /** Currently highlighted block index, or null when nothing is speaking. */
    var highlightedBlock: Int? = null
        private set

    /** Index of the utterance last followed, or -1. */
    var utteranceIndex: Int = -1
        private set

    /**
     * Follow [utterance]: find the line whose range overlaps the utterance's
     * start (or centre, when the start falls in a gap) and highlight its block.
     * @return the highlighted block index, or null when no line matches.
     */
    fun follow(utterance: TtsUtterance?): Int? {
        if (utterance == null) {
            highlightedBlock = null
            utteranceIndex = -1
            return null
        }
        utteranceIndex = utterance.index
        val centre = (utterance.charStart + utterance.charEnd) / 2
        val match = lines.firstOrNull { line ->
            line.charEnd > utterance.charStart && line.charStart <= centre
        } ?: lines.firstOrNull { line -> line.charStart <= utterance.charStart && utterance.charStart < line.charEnd }
        highlightedBlock = match?.blockIndex
        return highlightedBlock
    }

    /** Clear the highlight (session stopped/idle). */
    fun clear() {
        highlightedBlock = null
        utteranceIndex = -1
    }

    companion object {
        /**
         * Build line spans from a list of (blockIndex, text) pairs using the
         * same plain-text concatenation the reader uses, so offsets line up.
         */
        fun fromBlocks(blocks: List<Pair<Int, String>>): TtsHighlightFollower {
            val spans = ArrayList<LineSpan>()
            var cursor = 0
            for ((blockIndex, text) in blocks) {
                spans += LineSpan(cursor, cursor + text.length, blockIndex)
                cursor += text.length + 1 // +1 for the joining newline
            }
            return TtsHighlightFollower(spans)
        }
    }
}
