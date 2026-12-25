package com.koodoreader.reader.shell

import com.koodoreader.core.data.entity.BookEntity
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Pure file/URL helpers for the native reader hosts (P3).
 *
 * Kept free of Android types so `:app`'s JVM unit tests pin them (see
 * `ReaderFilesTest`); the reader screens that use them are Android-only.
 */
object ReaderFiles {

    /** Virtual-path prefix the loopback server publishes books under. */
    const val BOOKS_PREFIX = "__books__"

    /** Dedicated cache subdirectory for temporary decrypted reading copies. */
    const val OPEN_DECRYPTED_DIR_NAME = "open-decrypted"

    /**
     * Resolve the on-device file for [bookKey].
     *
     * Resolution order:
     *  1. [recordedPath] — what `ImportPipeline` wrote into Room
     *     (`<booksDir>/<key>.<ext>`, see `BookRecord.path`);
     *  2. the conventional `<booksDir>/<key>.<ext>`;
     *  3. any `<booksDir>/<key>.*` — a book imported from a desktop database
     *     can carry a different extension than its recorded `format`.
     *
     * The scan in (3) is sorted so the result does not depend on directory
     * iteration order. Returns null when nothing matches: callers must show an
     * error instead of opening a path that does not exist.
     */
    fun resolveBookFile(
        booksDir: File,
        bookKey: String,
        format: String?,
        recordedPath: String?,
    ): File? {
        val raw = recordedPath?.takeIf { it.isNotBlank() }
        if (raw != null) {
            val f = File(raw)
            if (f.isFile) return f
            // 兼容相对路径（相对 booksDir、相对 filesDir 或纯文件名）
            File(booksDir, raw).let { if (it.isFile) return it }
            booksDir.parentFile?.let { parent -> File(parent, raw).let { if (it.isFile) return it } }
            File(booksDir, f.name).let { if (it.isFile) return it }
        }

        val ext = (format ?: "").lowercase()
        if (ext.isNotEmpty()) {
            val conventional = File(booksDir, "$bookKey.$ext")
            if (conventional.isFile) return conventional
            val conventionalEnc = File(booksDir, "$bookKey.$ext${BookCipher.SUFFIX}")
            if (conventionalEnc.isFile) return conventionalEnc
        }
        val top = booksDir.listFiles()
            ?.filter { it.isFile && it.name.startsWith("$bookKey.") }
            ?.sortedBy { it.name }
            ?.firstOrNull()
        if (top != null) return top
        // 子文件夹（「移动到文件夹」/ 外部导入的嵌套目录）兜底递归查找
        return runCatching {
            booksDir.walkTopDown().maxDepth(5)
                .firstOrNull { it.isFile && it.name.startsWith("$bookKey.") }
        }.getOrNull()
    }

    /** Files that remain reachable through [resolveBookFile] for database rows. */
    fun resolvableBookPaths(booksDir: File, books: List<BookEntity>): Set<String> =
        books.mapNotNullTo(LinkedHashSet()) { book ->
            resolveBookFile(booksDir, book.key, book.format, book.path)?.path
        }

    /** Virtual path to publish [file] at on the loopback server.
     *
     * The name is sanitised because the path is used in a URL: a book called
     * `My Book #1.pdf` must not produce a request the server cannot route. The
     * native importer writes `<key>.<ext>` names, so the mapping stays unique.
     */
    fun virtualPath(file: File): String {
        val safe = file.name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifEmpty { "book" }
        return "$BOOKS_PREFIX/$safe"
    }

    /** Dedicated directory under `cacheDir` for decrypted reading temp files. */
    fun decryptedCacheDir(cacheDir: File): File =
        File(cacheDir, OPEN_DECRYPTED_DIR_NAME).apply { mkdirs() }

    /** Canonical containment check (`file` strictly below `dir`, never `dir` itself). */
    fun isInsideDir(dir: File, file: File): Boolean = runCatching {
        val base = dir.canonicalPath
        val path = file.canonicalPath
        path.startsWith(base + File.separator)
    }.getOrDefault(false)

    /**
     * P1-7：打开私密书时的解密。密文（`.enc`，KDPV1 魔数）解到
     * `cacheDir/open-decrypted/<源路径hash>/open-<原名>` 下的独立目录（不同书即使
     * 同名也不互相覆盖），明文文件原样返回。失败返回 null（调用方显示错误，绝不回退到别的路径）。
     *
     * 写入先落同目录 `.tmp` 再原子移动/重命名到目标文件，并发的同书打开不会读到半截文件。
     * 临时文件位于 [decryptedCacheDir] 下，调用方可在关闭阅读器后删除，或由 [cleanDecryptedCache] 回收。
     */
    @Suppress("UNUSED_PARAMETER")
    fun decryptForReading(booksDir: File, resolved: File, cacheDir: File): File? {
        if (!BookCipher.isEncrypted(resolved)) {
            // 带 .enc 后缀却没有我们的魔数 = 已损坏/外来文件：不让它以
            // 任何形式被打开（失败不回退），明文文件照常。
            return if (resolved.name.endsWith(BookCipher.SUFFIX, ignoreCase = true)) null else resolved
        }
        val bytes = BookCipher.decryptFile(resolved).getOrNull() ?: return null
        val root = decryptedCacheDir(cacheDir)
        val sourceKey = runCatching { resolved.canonicalPath }.getOrDefault(resolved.absolutePath)
        val hash = sourceHash(sourceKey)
        val targetDir = File(root, hash).apply { if (!isDirectory) mkdirs() }
        // 保留原始名（去掉 .enc 后缀），格式探测/封面按后缀走；hash 子目录防不同书同名互串。
        val tmpName = resolved.name.removeSuffix(BookCipher.SUFFIX)
        val target = File(targetDir, "open-$tmpName")
        // Serialize writers for this exact target so concurrent opens never race
        // on rename/replace (Windows file-share locks, partial copy fallbacks).
        val lockKey = runCatching { target.canonicalPath }.getOrDefault(target.absolutePath)
        val lock = targetWriteLocks.computeIfAbsent(lockKey) { Any() }
        synchronized(lock) {
            if (target.isFile && target.length() == bytes.size.toLong() && fileContentEquals(target, bytes)) {
                return target
            }
            if (!atomicWriteBytes(target, bytes)) return null
        }
        return target
    }

    private val targetWriteLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()

    private fun fileContentEquals(file: File, bytes: ByteArray): Boolean = runCatching {
        file.inputStream().use { input ->
            val buf = ByteArray(32 * 1024)
            var offset = 0
            while (offset < bytes.size) {
                val read = input.read(buf)
                if (read <= 0) return false
                for (i in 0 until read) {
                    if (buf[i] != bytes[offset + i]) return false
                }
                offset += read
            }
            input.read() == -1
        }
    }.getOrDefault(false)

    /**
     * Remove stale decrypted temp files (plus legacy top-level `open-` files in
     * `cacheDir` directly) older than [maxAgeMs], and prune empty subdirectories
     * under `open-decrypted`. Files newer than the cutoff (active readers) are
     * never touched. Returns the number of files deleted.
     */
    fun cleanDecryptedCache(
        cacheDir: File,
        maxAgeMs: Long = 24L * 60 * 60 * 1000L,
        nowMs: Long = System.currentTimeMillis(),
    ): Int {
        val cutoff = nowMs - maxAgeMs
        var removed = 0
        val root = File(cacheDir, OPEN_DECRYPTED_DIR_NAME)
        if (root.isDirectory) {
            root.walkTopDown().forEach { f ->
                if (f.isFile && f.lastModified() < cutoff) {
                    if (runCatching { f.delete() }.getOrDefault(false)) removed++
                }
            }
            removeEmptySubdirs(root)
        }
        // Legacy builds wrote `cacheDir/open-<name>` directly at top level.
        cacheDir.listFiles { f -> f.isFile && f.name.startsWith("open-") && f.lastModified() < cutoff }
            .orEmpty()
            .forEach { f -> if (runCatching { f.delete() }.getOrDefault(false)) removed++ }
        return removed
    }

    /**
     * Candidate book files for a row: prefers `recordedPath` and [resolveBookFile],
     * then a recursive `booksDir` scan for `<key>.*` or the recorded file name (so
     * renamed `<书名>.epub` and moved subfolder files are found). Only files whose
     * canonical path is strictly inside [booksDir] are returned.
     */
    fun findBookFileCandidates(
        booksDir: File,
        appFilesDir: File?,
        bookKey: String,
        format: String?,
        recordedPath: String?,
    ): List<File> {
        val out = LinkedHashSet<File>()
        fun canonicalExisting(f: File?): File? = f?.let {
            if (!it.isFile || !isInsideDir(booksDir, it)) return@let null
            runCatching { it.canonicalFile }.getOrDefault(it)
        }
        fun addWithSiblings(f: File?) {
            val c = canonicalExisting(f) ?: return
            out.add(c)
            val encSibling = File(c.parentFile, c.name + BookCipher.SUFFIX)
            canonicalExisting(encSibling)?.let(out::add)
            if (c.name.endsWith(BookCipher.SUFFIX, ignoreCase = true)) {
                val plainSibling = File(c.parentFile, c.name.removeSuffix(BookCipher.SUFFIX))
                canonicalExisting(plainSibling)?.let(out::add)
            }
        }

        val raw = recordedPath?.trim()?.takeIf { it.isNotBlank() && !it.startsWith("content://") }
        if (raw != null) {
            val name = File(raw).name
            addWithSiblings(File(raw))
            addWithSiblings(File(booksDir, raw))
            if (appFilesDir != null) addWithSiblings(File(appFilesDir, raw))
            addWithSiblings(File(booksDir, name))
        }
        addWithSiblings(resolveBookFile(booksDir, bookKey, format, recordedPath))

        val recordedName = raw?.let { File(it).name }?.takeIf { it.isNotBlank() }
        if (booksDir.isDirectory) {
            runCatching {
                booksDir.walkTopDown().maxDepth(6)
                    .filter { it.isFile }
                    .filter { it.name.startsWith("$bookKey.") || (recordedName != null && it.name == recordedName) }
                    .forEach { addWithSiblings(it) }
            }
        }
        return out.toList()
    }

    /**
     * All on-disk files belonging to a purged book (actual plaintext and `.enc`
     * including moved/renamed paths, plus `<key>.*` and `.enc` siblings), restricted
     * to files canonically inside [booksDir].
     */
    fun filesForPurge(
        booksDir: File,
        bookKey: String,
        recordedPath: String?,
        format: String?,
    ): Set<File> {
        val out = LinkedHashSet<File>()
        for (f in findBookFileCandidates(booksDir, null, bookKey, format, recordedPath)) {
            if (isInsideDir(booksDir, f) && f.isFile) out.add(f)
            val enc = File(f.parentFile, f.name + BookCipher.SUFFIX)
            if (enc.isFile && isInsideDir(booksDir, enc)) out.add(enc)
        }
        return out
    }

    /** Delete empty directories strictly below [rootDir]; never [rootDir] itself. */
    fun removeEmptySubdirs(rootDir: File) {
        if (!rootDir.isDirectory) return
        val rootCanonical = runCatching { rootDir.canonicalPath }.getOrDefault(rootDir.absolutePath)
        rootDir.walkBottomUp().maxDepth(12).forEach { dir ->
            if (!dir.isDirectory) return@forEach
            val canon = runCatching { dir.canonicalPath }.getOrNull() ?: return@forEach
            if (canon == rootCanonical || !canon.startsWith(rootCanonical + File.separator)) return@forEach
            val empty = runCatching { dir.list()?.isEmpty() == true }.getOrDefault(false)
            if (empty) runCatching { dir.delete() }
        }
    }

    /** Write [bytes] to a sibling `.tmp` and atomically replace [target]. */
    fun atomicWriteBytes(target: File, bytes: ByteArray): Boolean {
        val parent = target.parentFile ?: return false
        if (!parent.isDirectory && !parent.mkdirs()) return false
        val tmp = File(parent, ".${target.name}.${UUID.randomUUID()}.tmp")
        return try {
            tmp.writeBytes(bytes)
            if (!moveReplacing(tmp, target)) false
            else target.isFile && target.length() == bytes.size.toLong()
        } catch (_: Exception) {
            false
        } finally {
            if (tmp.exists()) runCatching { tmp.delete() }
        }
    }

    /**
     * Move [source] onto [target], replacing an existing target. Tries atomic
     * filesystem move first, then non-atomic replace move, renameTo, and finally
     * stream copy — never deleting the target before a replacement exists unless
     * no other way to complete the rename exists.
     */
    fun moveReplacing(source: File, target: File): Boolean {
        if (!source.exists()) return false
        val parent = target.parentFile
        if (parent != null && !parent.isDirectory && !parent.mkdirs()) return false
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
            return target.isFile
        } catch (_: Exception) {
            // Try non-atomic move with REPLACE_EXISTING below.
        }
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            return target.isFile
        } catch (_: Exception) {
            // Fallback to File.renameTo / copy below.
        }
        try {
            if (source.renameTo(target)) return target.isFile
        } catch (_: Exception) {
            // Fallback to stream copy below.
        }
        return try {
            val expected = source.length()
            source.copyTo(target, overwrite = true)
            val ok = target.isFile && target.length() == expected
            if (ok) source.delete()
            ok
        } catch (_: Exception) {
            false
        }
    }

    private fun sourceHash(text: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    /** Export file name for the "share current page" snapshot. */
    fun snapshotName(bookKey: String, page: Int, extension: String): String {
        val safe = bookKey.replace(Regex("[^A-Za-z0-9._-]"), "_").ifEmpty { "book" }
        return "$safe-p$page.$extension"
    }
}
