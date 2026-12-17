package com.koodoreader.reader.shell

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.crypto.KeyGenerator

/**
 * P1-7 加密链路的 JVM 验证：BookCipher 的帧格式/IV/GCM round-trip
 * （密钥注入，绕过 Keystore）+ ReaderFiles 的密文解析与打开时解密。
 */
class BookCipherTest {

    private val key = KeyGenerator.getInstance("AES")
        .apply { init(256) }.generateKey()

    private fun dir(): File =
        File(System.getProperty("java.io.tmpdir"), "p17-${System.nanoTime()}")
            .apply { mkdirs() }

    init {
        BookCipher.keyProvider = { key }
    }

    @Test
    fun `encrypt file in place and decrypt round trip`() {
        val d = dir()
        val plain = File(d, "book.epub").apply { writeBytes("P1-7 私密书内容".toByteArray()) }
        val enc = BookCipher.encryptFile(plain).getOrThrow()

        assertEquals("book.epub.enc", enc.name)
        assertFalse("明文必须被删除", plain.exists())
        assertTrue(BookCipher.isEncrypted(enc))
        assertArrayEquals("P1-7 私密书内容".toByteArray(), BookCipher.decryptFile(enc).getOrThrow())
    }

    @Test
    fun `ciphertext differs from plaintext and uses fresh iv`() {
        val d = dir()
        val data = "same content".toByteArray()
        val a = File(d, "a.txt").apply { writeBytes(data) }
        val b = File(d, "b.txt").apply { writeBytes(data) }
        val ea = BookCipher.encryptFile(a).getOrThrow()
        val eb = BookCipher.encryptFile(b).getOrThrow()
        assertFalse(ea.readBytes().contentEquals(eb.readBytes())) // 随机 IV
    }

    @Test
    fun `isEncrypted rejects a plain file`() {
        val d = dir()
        val plain = File(d, "x.txt").apply { writeText("hello") }
        assertFalse(BookCipher.isEncrypted(plain))
    }

    @Test
    fun `decrypt rejects a tampered body`() {
        val d = dir()
        val plain = File(d, "t.txt").apply { writeBytes("content".toByteArray()) }
        val enc = BookCipher.encryptFile(plain).getOrThrow()
        val bytes = enc.readBytes()
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
        enc.writeBytes(bytes)
        assertTrue(BookCipher.decryptFile(enc).isFailure)
    }

    @Test
    fun `resolve prefers encrypted then plain`() {
        val d = dir()
        File(d, "k1.epub").writeText("plain")
        File(d, "k2.epub.enc").writeText("cipher")
        assertEquals("k1.epub", BookCipher.resolveFor(d, "k1.epub")!!.name)
        assertEquals("k2.epub.enc", BookCipher.resolveFor(d, "k2.epub")!!.name)
        assertNull(BookCipher.resolveFor(d, "missing.epub"))
    }

    @Test
    fun `decryptForReading yields temp file with original name`() {
        val d = dir()
        val cache = dir()
        val content = "encrypted body".toByteArray()
        File(d, "book.epub").writeBytes(content)
        val enc = BookCipher.encryptFile(File(d, "book.epub")).getOrThrow()
        val open = ReaderFiles.decryptForReading(d, enc, cache)
        assertNotNull(open)
        assertEquals("open-book.epub", open!!.name)
        assertArrayEquals(content, open.readBytes())
        // 明文文件原样返回（不解密）。
        val plainFile = File(d, "plain.epub").apply { writeText("hi") }
        assertEquals(plainFile, ReaderFiles.decryptForReading(d, plainFile, cache))
    }

    @Test
    fun `decryptForReading returns null on corrupt cipher`() {
        val d = dir()
        val cache = dir()
        val junk = File(d, "bad.epub.enc").apply { writeText("not ours") }
        assertNull(ReaderFiles.decryptForReading(d, junk, cache))
    }
}
