package com.koodoreader.core.importer

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ImportPipelinePrivateOverwriteTest {

    @TempDir
    lateinit var workRoot: File

    private val booksOut get() = File(workRoot, "books")
    private val srcDir get() = File(workRoot, "src")
    private var seq = 0

    @BeforeEach
    fun setUp() {
        booksOut.mkdirs()
        srcDir.mkdirs()
    }

    private val magic = "KDPV1".toByteArray(Charsets.US_ASCII)

    /** Fake BookCipher stand-in: KDPV1 header + reversed body (pure JVM, no Keystore). */
    private fun fakeEncrypt(plain: File, dest: File): Boolean {
        dest.writeBytes(magic + plain.readBytes().reversedArray())
        return true
    }

    private fun fakeDecryptBody(enc: File): ByteArray {
        val raw = enc.readBytes()
        assertTrue(raw.size > magic.size, "ciphertext too short")
        assertTrue(raw.copyOfRange(0, magic.size).contentEquals(magic), "missing KDPV1 magic")
        return raw.copyOfRange(magic.size, raw.size).reversedArray()
    }

    private fun existingRow(file: File, key: String = "old-private"): BookRecord = BookRecord(
        key = key,
        name = "三体",
        author = "刘慈欣",
        description = null,
        md5 = FileMd5.ofFile(file),
        format = "TXT",
        publisher = null,
        size = file.length(),
        page = null,
        path = file.path,
    )

    private fun pipeline(encryptor: (suspend (File, File) -> Boolean)? = null) = ImportPipeline(
        clock = { 1_700_000_000_000L + (++seq) },
        random = { seq % 1000 },
        privateFileEncryptor = encryptor,
    )

    private suspend fun runOverwrite(
        p: ImportPipeline,
        existing: BookRecord,
        fileName: String = "new-version.txt",
        content: ByteArray,
    ): BatchImportResult {
        val srcFile = File(srcDir, fileName).apply { writeBytes(content) }
        return p.process(
            pending = listOf(BookSource(fileName, { srcFile.inputStream() })),
            booksOut = booksOut,
            strategy = ImportStrategy.TITLE_OVERWRITE,
            existingByTitle = { _, format -> if (format == "TXT") existing else null },
        )
    }

    @Test
    fun `title overwrite of enc target encrypts replacement and keeps enc path`() = runBlocking {
        val oldEnc = File(booksOut, "old-private.txt.enc")
        oldEnc.writeBytes(magic + "old ciphertext placeholder".toByteArray().reversedArray())
        val before = oldEnc.readBytes()
        val newText = "全新私密内容的新正文，长度足够用于覆盖导入测试。".repeat(4)
        val newBytes = newText.toByteArray(Charsets.UTF_8)

        val result = runOverwrite(
            p = pipeline(encryptor = { plain, dest -> fakeEncrypt(plain, dest) }),
            existing = existingRow(oldEnc),
            content = newBytes,
        )

        assertTrue(result.failures.isEmpty(), "unexpected failures: ${result.failures}")
        assertEquals(1, result.overwritten.size)
        val updated = result.overwritten.single().record
        assertEquals("old-private", updated.key, "existing key must be kept")
        assertEquals(oldEnc.path, updated.path, "DB path must keep pointing at the .enc file")
        assertFalse(before.contentEquals(oldEnc.readBytes()), "ciphertext must change")
        assertEquals(newBytes.toList(), fakeDecryptBody(oldEnc).toList(), "decrypted body must match new text")
        assertEquals("old-private", oldEnc.name.removeSuffix(".txt.enc"))

        // No plaintext copy of the incoming private book may be left in booksOut.
        val strayPlain = booksOut.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".txt") }
        assertTrue(strayPlain.isEmpty(), "plaintext copy leaked in booksOut: ${strayPlain.map { it.name }}")
        // No temp ciphertext left behind either.
        val strayTmp = booksOut.listFiles().orEmpty().filter { it.name.endsWith(".tmp") || it.name.contains(".tmp.") }
        assertTrue(strayTmp.isEmpty(), "temporary files not cleaned: ${strayTmp.map { it.name }}")
    }

    @Test
    fun `title overwrite with failing encryptor keeps old ciphertext and reports failure`() = runBlocking {
        val oldEnc = File(booksOut, "old-private.txt.enc")
        oldEnc.writeBytes(magic + "old secret body".toByteArray().reversedArray())
        val before = oldEnc.readBytes().copyOf()

        val result = runOverwrite(
            p = pipeline(encryptor = { _, _ -> false }),
            existing = existingRow(oldEnc),
            content = "brand new unencrypted content that must never overwrite cipher".toByteArray(),
        )

        assertTrue(result.overwritten.isEmpty(), "failed encryption must not report overwrite success")
        assertEquals(1, result.failures.size)
        assertTrue(before.contentEquals(oldEnc.readBytes()), "old .enc ciphertext was modified on failure")
        val stray = booksOut.listFiles().orEmpty().filter {
            it.isFile && (it.name.endsWith(".txt") || it.name.endsWith(".tmp"))
        }
        assertTrue(stray.isEmpty(), "plaintext or temp leftovers after failed overwrite: ${stray.map { it.name }}")
    }

    @Test
    fun `title overwrite with throwing encryptor keeps old ciphertext and reports failure`() = runBlocking {
        val oldEnc = File(booksOut, "old-private.txt.enc")
        oldEnc.writeBytes(magic + "old secret body".toByteArray().reversedArray())
        val before = oldEnc.readBytes().copyOf()

        val result = runOverwrite(
            p = pipeline(encryptor = { _, _ -> throw IllegalStateException("keystore locked") }),
            existing = existingRow(oldEnc),
            content = "new secret text that must not overwrite .enc as plaintext".repeat(3).toByteArray(),
        )

        assertTrue(result.overwritten.isEmpty())
        assertEquals(1, result.failures.size)
        assertTrue(before.contentEquals(oldEnc.readBytes()), "old .enc changed when encryptor threw")
        assertTrue(booksOut.listFiles().orEmpty().none { it.name.endsWith(".txt") })
    }

    @Test
    fun `title overwrite of enc target without encryptor keeps old cipher and new file intact`() = runBlocking {
        val oldEnc = File(booksOut, "old-private.txt.enc")
        oldEnc.writeBytes(magic + "old secret body".toByteArray().reversedArray())
        val before = oldEnc.readBytes().copyOf()
        val newText = "incoming plaintext kept intact for upper layer re-encryption"

        val result = runOverwrite(
            p = ImportPipeline(), // default privateFileEncryptor = null
            existing = existingRow(oldEnc),
            content = newText.toByteArray(Charsets.UTF_8),
        )

        assertEquals(1, result.overwritten.size)
        val updated = result.overwritten.single().record
        assertNotEquals(oldEnc.path, updated.path, "must not point DB at overwritten plaintext .enc")
        assertEquals("old-private", updated.key)
        assertTrue(before.contentEquals(oldEnc.readBytes()), "old .enc must never receive plaintext")
        val savedNew = File(updated.path.orEmpty())
        assertTrue(savedNew.isFile, "new file must remain on disk for caller")
        assertEquals(newText, savedNew.readText(Charsets.UTF_8), "new file content must stay unbroken")
    }

    @Test
    fun `plaintext title overwrite still replaces old file without encryptor`() = runBlocking {
        val oldPlain = File(booksOut, "old-key.txt").apply { writeText("old body") }
        val newBody = "plain replacement body long enough to pass probes"

        val result = runOverwrite(
            p = ImportPipeline(),
            existing = existingRow(oldPlain, key = "old-key"),
            content = newBody.toByteArray(Charsets.UTF_8),
        )

        assertTrue(result.failures.isEmpty(), "unexpected failures: ${result.failures}")
        assertEquals(1, result.overwritten.size)
        assertEquals(oldPlain.path, result.overwritten.single().record.path)
        assertEquals(newBody, oldPlain.readText(Charsets.UTF_8))
    }
}
