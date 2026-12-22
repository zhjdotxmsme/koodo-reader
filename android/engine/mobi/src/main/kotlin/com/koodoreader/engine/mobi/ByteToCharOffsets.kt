package com.koodoreader.engine.mobi

import java.nio.charset.Charset

/**
 * The book's decoded text, plus the map from byte offsets to character
 * offsets.
 *
 * ## Why the map is needed
 *
 * A MOBI's table of contents addresses positions with `filepos="…"`, which is
 * a **byte** offset into the book's uncompressed text. The reader positions in
 * **characters**. The two differ whenever the charset is not single-byte:
 * UTF-8 Chinese text has three bytes per character, and a Windows-1252 book
 * has one byte per character but a different count once the text is decoded.
 *
 * So the conversion has to be computed while the text is decoded — and only
 * the parser knows where the byte boundaries fall.
 */
class TextWithOffsets(
    val text: String,
    val offsets: ByteToCharOffsets,
    /** The decoded byte stream before charset decoding (KF8 FDST flows slice it). */
    val raw: ByteArray = ByteArray(0),
)

/**
 * Maps byte offsets in a book's raw text to character offsets in its decoded
 * text.
 *
 * ## How it works
 *
 * The raw bytes are decoded **once**, and the decoder is asked where each
 * character started. The resulting table is monotone, so a lookup is a binary
 * search over the character boundaries.
 *
 * @param trimmedStart how many characters were removed from the front (the
 *   leading NUL padding), so the offsets stay aligned with the trimmed text.
 */
class ByteToCharOffsets(
    raw: ByteArray,
    charset: Charset,
    trimmedStart: Int,
) {

    /**
     * For each character of the decoded text, the byte offset it started at.
     *
     * Index 0 is the first character's byte offset; the list has one entry per
     * character.
     */
    private val charStarts: IntArray

    /** The byte length of the raw text the table was built from. */
    private val byteLength: Int

    init {
        // The mapping is built by decoding one character at a time — see
        // [buildByIncrementalDecode] for why that is correct even though the
        // text itself is decoded in one pass.
        charStarts = buildByIncrementalDecode(raw, charset, trimmedStart)
        byteLength = raw.size
    }

    /**
     * The byte offset → character offset conversion.
     *
     * @param byteOffset a byte offset in the raw text.
     * @return the character offset, or -1 when the offset is outside the text.
     */
    fun charOffsetOf(byteOffset: Int): Int {
        if (byteOffset < 0) return -1
        if (byteOffset >= byteLength) return charStarts.size - 1
        // The table is monotone; find the last character that starts at or
        // before the requested byte.
        var low = 0
        var high = charStarts.size - 1
        var result = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (charStarts[mid] <= byteOffset) {
                result = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return if (result < 0) 0 else result
    }

    /** The number of characters the text holds. */
    val charCount: Int get() = charStarts.size

    private companion object {
        /**
         * Build the table by decoding one character at a time.
         *
         * The decoder is fed the raw bytes and asked for exactly one
         * character per round. The subtlety is that a multi-byte character
         * needs several bytes before the decoder can produce anything: on
         * UNDERFLOW the decoder has **not** consumed the bytes it looked at
         * -- they stay in its internal buffer for the next round. So the
         * buffer position must only be advanced when the decoder reports
         * that it actually consumed input.
         *
         * The byte offset recorded for a character is the buffer position
         * *before* that character was decoded -- which is where the character
         * starts.
         */
        fun buildByIncrementalDecode(
            raw: ByteArray,
            charset: Charset,
            trimmedStart: Int,
        ): IntArray {
            val decoder = charset.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPLACE)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPLACE)
            val starts = ArrayList<Int>(raw.size)
            val buffer = java.nio.ByteBuffer.wrap(raw)
            val out = java.nio.CharBuffer.allocate(1)

            while (true) {
                out.clear()
                val before = buffer.position()
                val result = decoder.decode(buffer, out, false)
                val produced = out.position()

                if (produced > 0) {
                    // The character that was produced started at `before`.
                    starts.add(before)
                    out.clear()
                    // One character per round: ask for the next one.
                    continue
                }

                when (result) {
                    // The decoder needs more bytes; it kept them, so the
                    // position did not move. More input is impossible -- the
                    // buffer is exhausted -- so the rest is an incomplete
                    // sequence.
                    java.nio.charset.CoderResult.UNDERFLOW -> break
                    java.nio.charset.CoderResult.OVERFLOW -> continue
                    else -> {
                        // Malformed input: the decoder replaced it and moved
                        // on. If it consumed nothing, stop -- otherwise this
                        // would spin.
                        if (before == buffer.position()) break
                    }
                }
            }

            // The trimmed NULs sat in front: shift so the table matches the
            // trimmed text the caller holds.
            val trimmed = if (trimmedStart > 0 && starts.size > trimmedStart) {
                IntArray(starts.size - trimmedStart) { starts[it + trimmedStart] }
            } else {
                starts.toIntArray()
            }
            return if (trimmed.isEmpty()) intArrayOf(0) else trimmed
        }
    }
}
