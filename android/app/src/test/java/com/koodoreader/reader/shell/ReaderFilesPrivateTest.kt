package com.koodoreader.reader.shell

import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ReaderFilesPrivateTest {

    @TempDir
    lateinit var root: File

    private var savedProvider: (() -> SecretKey)? = null

    @BeforeEach
    fun installKey() {
        savedProvider = BookCipher.keyProvider
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        BookCipher.keyProvider = { key }
    }

    @AfterEach
    fun restoreKey() {
        savedProvider?.let { BookCipher.keyProvider = it }
    }

    private val booksDir get() = File(root, "books").apply { mkdirs() }
    private val cacheDir get() = File(root, "cache").apply { mkdirs() }

    @Test
    fun `decryptForReading isolates same-name books under open-decrypted`() {
        val dirA = File(booksDir, "a").apply { mkdirs() }
        val dirB = File(booksDir, "b").apply { mkdirs() }
        val contentA = "book A secret body".toByteArray()
        val contentB = "book B completely different secret".toByteArray()
        val plainA = File(dirA, "novel.pdf").apply { writeBytes(contentA) }
        val plainB = File(dirB, "novel.pdf").apply { writeBytes(contentB) }
        val encA = BookCipher.encryptFile(plainA).getOrThrow()
        val encB = BookCipher.encryptFile(plainB).getOrThrow()

        val outA = ReaderFiles.decryptForReading(booksDir, encA, cacheDir)
        val outB = ReaderFiles.decryptForReading(booksDir, encB, cacheDir)
        assertNotNull(outA)
        assertNotNull(outB)
        assertNotEquals(outA!!.absolutePath, outB!!.absolutePath, "same-name books must not collide")
        assertEquals("open-novel.pdf", outA.name, "temp name keeps original stem/extension")

        val decryptedRoot = File(cacheDir, ReaderFiles.OPEN_DECRYPTED_DIR_NAME)
        assertTrue(ReaderFiles.isInsideDir(decryptedRoot, outA), "outA must live under open-decrypted")
        assertTrue(ReaderFiles.isInsideDir(decryptedRoot, outB), "outB must live under open-decrypted")
        assertArrayEquals(contentA, outA.readBytes())
        assertArrayEquals(contentB, outB.readBytes())
        assertFalse(File(cacheDir, "open-novel.pdf").exists(), "top-level cacheDir must not be polluted")

        // Plaintext file is returned as-is.
        val plain = File(booksDir, "plain.epub").apply { writeText("hi") }
        assertEquals(plain, ReaderFiles.decryptForReading(booksDir, plain, cacheDir))

        // `.enc` suffix without KDPV1 magic is rejected.
        val junk = File(booksDir, "bad.pdf.enc").apply { writeText("junk") }
        assertNull(ReaderFiles.decryptForReading(booksDir, junk, cacheDir))
    }

    @Test
    fun `decryptForReading concurrent writers commit atomically without partial files`() {
        val plain = File(booksDir, "shared.epub").apply { writeBytes(ByteArray(64 * 1024) { (it % 251).toByte() }) }
        val expected = plain.readBytes().copyOf()
        val enc = BookCipher.encryptFile(plain).getOrThrow()

        val pool = Executors.newFixedThreadPool(8)
        try {
            val futures = (1..16).map {
                pool.submit(Callable { ReaderFiles.decryptForReading(booksDir, enc, cacheDir) })
            }
            val results = futures.map { it.get() }
            for (r in results) {
                assertNotNull(r)
                assertArrayEquals(expected, r!!.readBytes(), "concurrent reader saw partial bytes")
            }
            assertEquals(1, results.map { it!!.absolutePath }.toSet().size, "same source resolves one target path")
        } finally {
            pool.shutdownNow()
        }
        val leftovers = File(cacheDir, ReaderFiles.OPEN_DECRYPTED_DIR_NAME)
            .walkTopDown().filter { it.isFile && it.name.endsWith(".tmp") }.toList()
        assertTrue(leftovers.isEmpty(), "no .tmp files may remain after atomic rename: $leftovers")
    }

    @Test
    fun `cleanDecryptedCache deletes only stale files and prunes empty subdirs`() {
        val now = System.currentTimeMillis()
        val rootDir = File(cacheDir, ReaderFiles.OPEN_DECRYPTED_DIR_NAME).apply { mkdirs() }
        val staleDir = File(rootDir, "stalehash").apply { mkdirs() }
        val freshDir = File(rootDir, "freshhash").apply { mkdirs() }

        val stale = File(staleDir, "open-old.epub").apply { writeText("old") }
        val fresh = File(freshDir, "open-fresh.epub").apply { writeText("fresh") }
        val legacyOld = File(cacheDir, "open-legacy.epub").apply { writeText("legacy") }
        val unrelated = File(cacheDir, "other-cache.bin").apply { writeText("keep") }

        val tenDaysAgo = now - 10L * 24 * 60 * 60 * 1000
        assertTrue(stale.setLastModified(tenDaysAgo))
        assertTrue(legacyOld.setLastModified(tenDaysAgo))
        fresh.setLastModified(now)

        val removed = ReaderFiles.cleanDecryptedCache(cacheDir, maxAgeMs = 24L * 60 * 60 * 1000, nowMs = now)
        assertEquals(2, removed, "expected stale decrypted file + legacy top-level file removed")
        assertFalse(stale.exists())
        assertFalse(legacyOld.exists())
        assertFalse(staleDir.exists(), "now-empty hash subdir should be removed")
        assertTrue(fresh.exists(), "fresh decrypted file must not be deleted")
        assertTrue(unrelated.exists(), "unrelated cache file must never be touched")
        assertTrue(rootDir.isDirectory)
    }

    @Test
    fun `candidate and purge helpers find renamed and moved files inside booksDir only`() {
        val outside = File(root, "outside.epub").apply { writeText("do not touch") }
        val movedDir = File(booksDir, "nested/folder").apply { mkdirs() }
        val moved = File(movedDir, "key123.epub").apply { writeText("moved") }

        val renamed = File(booksDir, "My Custom Title.epub").apply { writeText("renamed secret") }
        val candidates = ReaderFiles.findBookFileCandidates(
            booksDir = booksDir,
            appFilesDir = root,
            bookKey = "key123",
            format = "epub",
            recordedPath = "../outside.epub", // traversal must be ignored
        )
        assertTrue(candidates.all { ReaderFiles.isInsideDir(booksDir, it) }, "no file outside booksDir")
        assertTrue(moved in candidates, "moved <key>.epub must be found")

        val byRecorded = ReaderFiles.findBookFileCandidates(
            booksDir, root, "key123", "epub", renamed.absolutePath,
        )
        assertTrue(renamed.canonicalFile in byRecorded, "renamed recorded file must be found")

        val enc = BookCipher.encryptFile(renamed).getOrThrow()
        val otherBook = File(booksDir, "other999.epub").apply { writeText("other book") }
        val purgeSet = ReaderFiles.filesForPurge(booksDir, "key123", enc.absolutePath, "epub")
        assertTrue(enc.canonicalFile in purgeSet, "purge must include actual .enc path")
        assertTrue(purgeSet.all { ReaderFiles.isInsideDir(booksDir, it) })
        assertFalse(otherBook in purgeSet, "purge must never include another book's file")

        // Delete target files then clean empty subdirs: booksDir itself stays.
        purgeSet.forEach { it.delete() }
        File(movedDir, "key123.epub").delete()
        ReaderFiles.removeEmptySubdirs(booksDir)
        assertTrue(booksDir.isDirectory, "booksDir root itself must never be deleted")
        assertFalse(File(booksDir, "nested").exists(), "empty nested parent directories pruned bottom-up")
        assertTrue(outside.exists(), "outside file untouched")
        assertTrue(otherBook.exists(), "other book untouched")
    }
}
