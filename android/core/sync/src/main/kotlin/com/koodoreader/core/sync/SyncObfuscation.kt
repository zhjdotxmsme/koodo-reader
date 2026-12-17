package com.koodoreader.core.sync

import java.io.ByteArrayOutputStream

/**
 * Obfuscating codec applied **before** a sync snapshot leaves the device
 * (P1-5 "上传前混淆加密").
 *
 * It is deliberately *not* cryptography: the goal is that a snapshot dropped on
 * a WebDAV/S3 folder or a shared directory does not read as plain JSON with
 * book titles and reading positions. The wire format is a fixed magic header
 * + a XOR keystream derived from the per-install secret, + Base64 of the
 * payload, so:
 *
 *  - a peer that knows the secret decodes with two calls ([decode]);
 *  - a casual file-system/browser peek sees an opaque blob, not metadata;
 *  - no JCE provider variance across Android versions (pure JVM code).
 *
 * Format (v1):
 *
 * ```text
 * "KRSYNC1" | secret.length ':' | base64(xor(payload, secret))
 * ```
 *
 * The secret length is written in the clear so [decode] can reject blobs made
 * with a different secret *before* base64/xor work happens, and so a rotated
 * secret yields a clean "wrong passphrase" failure instead of garbage rows.
 */
object SyncObfuscation {

    /** Version tag; bump when the wire format changes. */
    const val MAGIC = "KRSYNC1"

    /**
     * Default in-repo secret. Real deployments pass the per-install secret
     * from the app layer ([SyncPrefs.secret]); this keeps the module usable in
     * JVM tests and from hosts that have no preferences yet.
     */
    const val DEFAULT_SECRET: String = "koodo-reader-sync"

    /** True when [text] carries our magic header (cheap prefix check). */
    fun isObfuscated(text: String): Boolean = text.startsWith(MAGIC)

    fun encode(payload: ByteArray, secret: String = DEFAULT_SECRET): ByteArray {
        val key = secret.toByteArray(Charsets.UTF_8)
        require(key.isNotEmpty()) { "obfuscation secret must not be empty" }
        val xored = xor(payload, key)
        val b64 = java.util.Base64.getEncoder().encode(xored)
        val header = MAGIC + key.size.toString() + ":"
        val out = ByteArrayOutputStream(header.length + b64.size)
        out.write(header.toByteArray(Charsets.UTF_8))
        out.write(b64)
        return out.toByteArray()
    }

    /**
     * Reverses [encode].
     *
     * @throws SyncObfuscationException blob is not ours, truncated, or made
     *   with a different secret length.
     */
    fun decode(blob: ByteArray, secret: String = DEFAULT_SECRET): ByteArray {
        val text = blob.toString(Charsets.UTF_8)
        if (!text.startsWith(MAGIC)) throw SyncObfuscationException("not an obfuscated sync blob")
        val headerEnd = text.indexOf(':', MAGIC.length)
        if (headerEnd < 0) throw SyncObfuscationException("truncated obfuscation header")
        val declaredLen = text.substring(MAGIC.length, headerEnd).toIntOrNull()
            ?: throw SyncObfuscationException("bad obfuscation header")
        val key = secret.toByteArray(Charsets.UTF_8)
        if (key.size != declaredLen) {
            throw SyncObfuscationException("obfuscation secret mismatch")
        }
        val b64 = text.substring(headerEnd + 1)
        val xored = runCatching { java.util.Base64.getDecoder().decode(b64) }
            .getOrElse { throw SyncObfuscationException("corrupt obfuscated payload") }
        return xor(xored, key)
    }

    private fun xor(data: ByteArray, key: ByteArray): ByteArray {
        val out = ByteArray(data.size)
        for (i in data.indices) {
            out[i] = (data[i].toInt() xor key[i % key.size].toInt()).toByte()
        }
        return out
    }
}

/** Decode failure with a stable message for the UI error path. */
class SyncObfuscationException(message: String) : Exception(message)
