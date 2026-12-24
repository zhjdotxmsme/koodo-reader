package com.koodoreader.reader.shell

import com.koodoreader.reader.LocalAssetServer
import java.io.File

/**
 * Loopback access for the reader screens (P3).
 *
 * The reader engine is a `WebView` with file access disabled, so a book can only
 * reach it over HTTP: the activity hands this class its running
 * [LocalAssetServer] and the reader publishes the file for the duration of the
 * session.
 *
 * A null/no-op instance ([NONE]) keeps the screens usable (and renderable in
 * previews) when the loopback server could not start; callers must check
 * [available] and show an error instead of opening a bogus URL.
 */
class ReaderAssetHost(
    val baseUrl: String,
    private val server: LocalAssetServer?,
) {

    val available: Boolean get() = server != null && baseUrl.isNotEmpty()

    /**
     * Publish [file] on the loopback origin and return the absolute URL to hand
     * to `PdfHostBridge.open`, or null when the server is unavailable.
     */
    fun publish(file: File): String? {
        val srv = server ?: return null
        if (!available) return null
        val path = srv.exposeFile(ReaderFiles.virtualPath(file), file)
        return "$baseUrl/$path"
    }

    /** Drop a previously published file (see [LocalAssetServer.releaseExposed]). */
    fun release(file: File) {
        server?.releaseExposed(ReaderFiles.virtualPath(file))
    }

    data class PublishedFont(val url: String, val virtualPath: String)

    /**
     * Publish a font file on the loopback HTTP origin so WebView `@font-face` rules
     * use a same-origin HTTP URL (page origin is `http://127.0.0.1`, file access is off).
     * Uses an ASCII virtual path namespaced under `fonts/` (distinct from book paths).
     */
    fun publishFont(file: File, uniqueId: String): PublishedFont? {
        val srv = server ?: return null
        if (!available || !file.isFile) return null
        val ext = file.extension.lowercase().ifBlank { "ttf" }
        val safeId = uniqueId.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val desired = "fonts/$safeId.$ext"
        val key = srv.exposeFile(desired, file)
        return PublishedFont("$baseUrl/$key", key)
    }

    /** Release a virtual path returned by [PublishedFont.virtualPath]. */
    fun releaseFontPath(virtualPath: String) {
        server?.releaseExposed(virtualPath)
    }

    companion object {
        val NONE = ReaderAssetHost("", null)
    }
}
