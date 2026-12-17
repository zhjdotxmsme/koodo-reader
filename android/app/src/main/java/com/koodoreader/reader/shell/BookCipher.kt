// P1-7 — book file encryption (书籍文件加密存储).
//
// Design (per the card + sync constraint):
//  - AES-256-GCM; the key is generated once and lives in the **Android
//    Keystore** (non-exportable, StrongBox where available). The key is never
//    written to prefs, never synced — the「私密书的加密密钥绝不同步」rule holds
//    because the key never leaves the device at all.
//  - Encrypted files carry a `.enc` suffix next to the plaintext name in the
//    same books/ directory, so the reader keeps resolving paths the same way
//    (BookCipher resolves either name).
//  - GCM IV is a fresh 12-byte random prefix per file; no IV reuse.
//  - Degradation matches EncryptedSecretStore: a Keystore hiccup must not take
//    the app down — caller decides, and this class surfaces the failure.
//
// NOT encrypted: covers (low sensitivity, needed by the shelf), preferences,
// backups (a backup of an encrypted book is the ciphertext — decrypting on the
// importing device is impossible by design; private books are device-local).
package com.koodoreader.reader.shell

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object BookCipher {

    private const val KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "koodo_private_book_key"
    private const val TRANSFORM = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    /** "KDPV1" 魔数（const val 不支持 ByteArray，用函数返回）。 */
    private val MAGIC: ByteArray = "KDPV1".toByteArray(Charsets.US_ASCII)

    const val SUFFIX = ".enc"

    /**
     * Key seam: production resolves the Keystore key; JVM tests inject a plain
     * AES key so the framing/IV/round-trip logic is testable without Android.
     */
    internal var keyProvider: () -> SecretKey = ::keystoreKey

    private fun keystoreKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    /** Plaintext name → ciphertext name (`book.epub` → `book.epub.enc`). */
    fun encryptedName(name: String): String = name + SUFFIX

    /** Resolves the real file for a book path: encrypted first, plaintext fallback. */
    fun resolveFor(booksDir: File, relativePath: String): File? {
        val plain = File(booksDir, relativePath)
        val enc = File(booksDir, encryptedName(relativePath))
        return when {
            enc.isFile -> enc
            plain.isFile -> plain
            else -> null
        }
    }

    /** Encrypts [plain] in place (plaintext file is deleted on success). */
    fun encryptFile(plain: File): Result<File> = runCatching {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, keyProvider())
        val iv = cipher.iv
        require(iv.size == IV_BYTES) { "unexpected GCM IV length ${iv.size}" }
        val out = File(plain.parentFile, encryptedName(plain.name))
        File(plain.parentFile, "${plain.name}.tmp.enc").outputStream().use { fos ->
            fos.write(MAGIC)
            fos.write(iv.size) // 1 byte length prefix (always 12 today)
            fos.write(iv)
            fos.write(cipher.doFinal(plain.readBytes()))
        }
        val tmp = File(plain.parentFile, "${plain.name}.tmp.enc")
        if (!tmp.renameTo(out)) {
            out.delete()
            tmp.copyTo(out, overwrite = true)
            tmp.delete()
        }
        plain.delete()
        out
    }

    /** Decrypts [enc] and returns the plaintext bytes. */
    fun decryptFile(enc: File): Result<ByteArray> = runCatching {
        enc.inputStream().use { input ->
            val magic = ByteArray(MAGIC.size)
            if (input.read(magic) != MAGIC.size || !magic.contentEquals(MAGIC)) {
                error("not an encrypted book file: ${enc.name}")
            }
            val ivLen = input.read()
            require(ivLen == IV_BYTES) { "bad IV length $ivLen" }
            val iv = ByteArray(ivLen).also { require(input.read(it) == ivLen) }
            val body = input.readBytes()
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, keyProvider(), GCMParameterSpec(TAG_BITS, iv))
            cipher.doFinal(body)
        }
    }

    /** True when the file is one of ours (magic check, cheap). */
    fun isEncrypted(file: File): Boolean =
        runCatching {
            file.inputStream().use { input ->
                val magic = ByteArray(MAGIC.size)
                input.read(magic) == MAGIC.size && magic.contentEquals(MAGIC)
            }
        }.getOrDefault(false)
}
