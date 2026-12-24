package com.koodoreader.reader.shell

import com.koodoreader.core.data.entity.BookEntity
import java.io.File

/**
 * Pure file/URL helpers for the native reader hosts (P3).
 *
 * Kept free of Android types so `:app`'s JVM unit tests pin them (see
 * `ReaderFilesTest`); the reader screens that use them are Android-only.
 */
object ReaderFiles {

    /** Virtual-path prefix the loopback server publishes books under. */
    const val BOOKS_PREFIX = "__books__"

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

    /**
     * P1-7：打开私密书时的解密。密文（`.enc`，KDPV1 魔数）解到 cache 的
     * 临时文件（打开后删除由调用方管理）；明文文件原样返回。失败返回 null
     * （调用方显示错误，绝不回退到别的路径）。
     */
    fun decryptForReading(booksDir: File, resolved: File, cacheDir: File): File? {
        if (!BookCipher.isEncrypted(resolved)) {
            // 带 .enc 后缀却没有我们的魔数 = 已损坏/外来文件：不让它以
            // 任何形式被打开（失败不回退），明文文件照常。
            return if (resolved.name.endsWith(BookCipher.SUFFIX)) null else resolved
        }
        return BookCipher.decryptFile(resolved).getOrNull()?.let { bytes ->
            // 临时文件名保留原始名（去掉 .enc 后缀），格式探测/封面按后缀走。
            val tmpName = resolved.name.removeSuffix(BookCipher.SUFFIX)
            File(cacheDir, "open-$tmpName").apply { writeBytes(bytes) }
        }
    }

    /** Export file name for the "share current page" snapshot. */
    fun snapshotName(bookKey: String, page: Int, extension: String): String {
        val safe = bookKey.replace(Regex("[^A-Za-z0-9._-]"), "_").ifEmpty { "book" }
        return "$safe-p$page.$extension"
    }
}
