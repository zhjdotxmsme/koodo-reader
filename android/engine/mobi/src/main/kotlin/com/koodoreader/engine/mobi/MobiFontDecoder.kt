package com.koodoreader.engine.mobi

import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

/**
 * Decodes a KF8 `FONT` resource record (embedded font), matching foliate's
 * `getFont` / libmobi's font record handling.
 *
 * Record layout (big-endian u32 fields, magic `FONT` at offset 0):
 * ```
 *  0  "FONT"
 *  8  flags       bit 0 = zlib-compressed payload, bit 1 = obfuscated
 * 12  dataStart   offset of the payload inside the record
 * 16  keyLength   obfuscation key length in bytes (16 or 32 typically)
 * 20  keyStart    offset of the key inside the record
 * ```
 * Obfuscation XORs the first `1024` bytes of the payload with the key
 * (keyLength 16) or `1040` bytes (any other key length). Compression, when
 * flagged, is a zlib stream (`Inflater`, no zlib header assumption beyond
 * the standard one).
 *
 * The decoder is conservative: a record that is not `FONT`, has out-of-range
 * offsets, or fails to inflate yields `null` rather than throwing, and the
 * caller skips it (a missing font must never break a book).
 */
object MobiFontDecoder {

    private const val FONT_MAGIC = "FONT"
    private const val HEADER_SIZE = 24
    private const val MAX_FONT_BYTES = 32 * 1024 * 1024

    /**
     * Decode [record] into font bytes.
     *
     * @param record the raw PalmDB record view.
     * @return the decoded font bytes, or `null` when the record is not a
     *   decodable FONT record. Sniff the font format with [mediaType].
     */
    fun decode(record: Record): ByteArray? {
        if (record.size < HEADER_SIZE) return null
        if (record.asciiAt(0, 4) != FONT_MAGIC) return null
        val dataStart = record.u32At(12)
        val keyLength = record.u32At(16)
        val keyStart = record.u32At(20)
        if (dataStart < HEADER_SIZE || dataStart >= record.size) return null
        val flags = record.u32At(8)

        var payload = ByteArray(record.size - dataStart)
        for (i in payload.indices) payload[i] = record.byteAt(dataStart + i)

        if (flags and 0b10 != 0) {
            if (keyLength <= 0 || keyLength > 64 || keyStart < 0 || keyStart + keyLength > record.size) {
                return null
            }
            val key = ByteArray(keyLength) { i -> record.byteAt(keyStart + i) }
            val xorBytes = if (keyLength == 16) 1024 else 1040
            val limit = minOf(xorBytes, payload.size)
            for (i in 0 until limit) {
                payload[i] = (payload[i].toInt() xor key[i % keyLength].toInt()).toByte()
            }
        }

        if (flags and 1 != 0) {
            val inflated = inflate(payload) ?: run {
                // foliate logs and keeps the raw bytes; we do the same so a
                // font with a broken zlib stream still has a chance to parse.
                payload
            }
            payload = inflated
        }
        return payload
    }

    /** Sniff the embedded font's MIME type from its first bytes. */
    fun mediaType(bytes: ByteArray): String = when {
        bytes.size >= 4 && bytes[0] == 'O'.code.toByte() && bytes[1] == 'T'.code.toByte() &&
            bytes[2] == 'T'.code.toByte() && bytes[3] == 'O'.code.toByte() -> "font/otf"

        bytes.size >= 4 && bytes[0] == 'w'.code.toByte() && bytes[1] == 'O'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() -> "font/woff"

        bytes.size >= 4 && bytes[0] == 'w'.code.toByte() && bytes[1] == 'O'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == '2'.code.toByte() -> "font/woff2"

        bytes.size >= 4 && bytes[0] == 0.toByte() && bytes[1] == 1.toByte() &&
            bytes[2] == 0.toByte() && bytes[3] == 0.toByte() -> "font/ttf"

        bytes.size >= 4 && bytes[0] == 't'.code.toByte() && bytes[1] == 'r'.code.toByte() &&
            bytes[2] == 'u'.code.toByte() && bytes[3] == 'e'.code.toByte() -> "font/ttf"

        bytes.size >= 4 && bytes[0] == 't'.code.toByte() && bytes[1] == 't'.code.toByte() &&
            bytes[2] == 'c'.code.toByte() && bytes[3] == 'f'.code.toByte() -> "font/collection"

        else -> "font/ttf"
    }

    private fun inflate(input: ByteArray): ByteArray? {
        val inflater = Inflater()
        try {
            inflater.setInput(input)
            val out = ByteArrayOutputStream(input.size * 2)
            val buffer = ByteArray(16 * 1024)
            while (!inflater.finished()) {
                val count = inflater.inflate(buffer)
                if (count == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) return null
                    break
                }
                out.write(buffer, 0, count)
                if (out.size() > MAX_FONT_BYTES) return null
            }
            return out.toByteArray()
        } catch (_: Exception) {
            return null
        } finally {
            inflater.end()
        }
    }
}

/** Big-endian u32 at [offset] inside a Record view, or 0 out of bounds. */
private fun Record.u32At(offset: Int): Int {
    if (offset < 0 || offset + 4 > size) return 0
    return ((byteAt(offset).toInt() and 0xFF) shl 24) or
        ((byteAt(offset + 1).toInt() and 0xFF) shl 16) or
        ((byteAt(offset + 2).toInt() and 0xFF) shl 8) or
        (byteAt(offset + 3).toInt() and 0xFF)
}
