package com.koodoreader.reader.shell

import com.koodoreader.core.importer.BookFormat
import com.koodoreader.core.importer.BookRules
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * A tiny HTTP server that receives books over the local Wi-Fi network.
 *
 * ## What it does
 *
 * 1. Binds an ephemeral port on the **LAN** address (not loopback — the phone
 *    is the server, the computer is the client).
 * 2. Serves the upload page at `/` and accepts the file at `POST /upload`.
 * 3. Writes the uploaded bytes into a staging file and hands them to the
 *    ordinary import pipeline — the same one the file picker uses. A book that
 *    arrived over Wi-Fi is imported exactly like a picked one, including the
 *    format detection, the metadata, the cover and the measurements.
 *
 * ## Security
 *
 * The transport is plaintext HTTP, but the server is **not open to the whole
 * network**: [start] generates a one-time pairing code that is part of the URL
 * ([url], and therefore of the QR code the UI shows). Every request must carry
 * it — in the query string, or in the `X-Pairing-Code` header for programmatic
 * clients — and a wrong code gets a 403 before anything is read or written.
 * The code is compared in constant time and changes on every start. On top of
 * that:
 *
 *  - it binds to the LAN address only, and is off by default — the user starts
 *    it explicitly and stops it when done;
 *  - uploads are written into the app's own staging directory only, with the
 *    file name sanitised, so a bad upload cannot escape it;
 *  - it refuses files whose extension is not a known book format, before
 *    writing anything, and caps the upload size.
 *
 * The uploaded file is validated by the import pipeline (which copies it into
 * `filesDir/books/` before parsing), so nothing is trusted from the network.
 *
 * ## Upload formats
 *
 * Two request shapes are accepted at `POST /upload`:
 *
 *  - `multipart/form-data` — what a browser form sends; the file name comes
 *    from the part's `Content-Disposition`.
 *  - a raw body with `X-Filename` — what a programmatic client sends.
 */
class WifiTransferServer(
    private val uploadsDir: File,
    private val onUpload: (File, String) -> Unit,
    private val threadCount: Int = 2,
    /** Test seam: where to bind. Production uses the LAN address. */
    private val bindAddress: (() -> InetAddress?)? = null,
) {

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var pool: ExecutorService? = null

    /** The one-time pairing code of the current run; empty until [start]. */
    @Volatile
    var pairingCode: String = ""
        private set

    /** The bound port (0 until [start] succeeds). */
    @Volatile
    var port: Int = 0
        private set

    val isRunning: Boolean
        get() = serverSocket?.isClosed == false

    /**
     * Start listening.
     *
     * @return the port, or -1 when the socket could not be bound (no LAN
     *   address, port blocked, …). A failure here is not fatal: the feature
     *   simply cannot run on this network.
     */
    fun start(): Int {
        if (isRunning) return port
        val address = bindAddress?.invoke() ?: lanAddress() ?: return -1
        val socket = try {
            ServerSocket(0, BACKLOG, address)
        } catch (e: IOException) {
            return -1
        }
        pairingCode = newPairingCode()
        serverSocket = socket
        port = socket.localPort
        val executor = Executors.newFixedThreadPool(threadCount)
        pool = executor
        val acceptor = Thread {
            while (!socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (e: IOException) {
                    break
                }
                try {
                    executor.execute { handle(client) }
                } catch (e: RejectedExecutionException) {
                    closeQuietly(client)
                }
            }
        }
        acceptor.name = "koodo-wifi-transfer"
        acceptor.isDaemon = true
        acceptor.start()
        return port
    }

    /** Stop the server and drain the pool. */
    fun stop() {
        val socket = serverSocket
        serverSocket = null
        runCatching { socket?.close() }
        val executor = pool
        pool = null
        executor?.shutdownNow()
        pairingCode = ""
        port = 0
    }

    /**
     * The URL a computer should open. It carries the pairing code, so the QR
     * code built from it authenticates the browser automatically.
     *
     * @return the URL, or null when the server is not running.
     */
    fun url(): String? {
        if (!isRunning) return null
        val address = (bindAddress?.invoke() ?: lanAddress())?.hostAddress ?: return null
        return "http://$address:$port/?code=$pairingCode"
    }

    // ── request handling ────────────────────────────────────────────────────

    private fun handle(socket: Socket) {
        try {
            socket.soTimeout = SOCKET_TIMEOUT_MS
            val input = BufferedInputStream(socket.getInputStream())
            val requestLine = readLine(input) ?: return
            val out = BufferedOutputStream(socket.getOutputStream())

            val headers = HashMap<String, String>()
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val sep = line.indexOf(':')
                if (sep > 0) {
                    headers[line.substring(0, sep).trim().lowercase()] =
                        line.substring(sep + 1).trim()
                }
            }

            val parts = requestLine.split(" ")
            if (parts.size < 2) {
                writeStatus(out, 400, "Bad Request")
                return
            }
            val method = parts[0].uppercase()
            val target = parts[1]
            val query = parseQuery(target.substringAfter('?', ""))
            val path = runCatching {
                URLDecoder.decode(target.substringBefore('?'), "UTF-8")
            }.getOrElse { target.substringBefore('?') }

            if (!pairingCodeMatches(query["code"] ?: headers["x-pairing-code"])) {
                writeStatus(out, 403, "Forbidden")
                out.flush()
                return
            }

            when {
                method == "GET" || method == "HEAD" -> serveIndex(out, method == "HEAD")
                method == "POST" && path == "/upload" -> handleUpload(out, input, headers)
                else -> writeStatus(out, 404, "Not Found")
            }
            out.flush()
        } catch (ignored: Exception) {
            // The client vanished or sent something malformed. Nothing to say.
        } finally {
            closeQuietly(socket)
        }
    }

    /** The upload page. The form action carries the pairing code. */
    private fun serveIndex(out: BufferedOutputStream, isHead: Boolean) {
        val html = """
            <!doctype html>
            <html><head><meta charset="utf-8"><title>Send a book</title></head>
            <body style="font-family:sans-serif;max-width:34em;margin:3em auto">
            <h1>Send a book</h1>
            <p>Choose a file and send it. Supported: EPUB · PDF · MOBI · AZW3 · TXT · CBZ · CHM.</p>
            <form method="post" action="/upload?code=$pairingCode" enctype="multipart/form-data">
            <input type="file" name="file"><button type="submit">Send</button>
            </form>
            <p style="color:#666;font-size:0.9em">
            The transfer runs over plain HTTP on this network, protected by the
            one-time code in this page's address. Only open it on a network you trust.
            </p>
            </body></html>
        """.trimIndent()
        writeBytes(out, html.toByteArray(), "text/html; charset=utf-8", isHead)
    }

    /**
     * Accept an uploaded file, in either supported request shape.
     *
     * The extension is checked against [BookRules.BOOK_EXTENSIONS] before any
     * bytes are written, and the body is capped at [MAX_UPLOAD_BYTES].
     */
    private fun handleUpload(
        out: BufferedOutputStream,
        input: InputStream,
        headers: Map<String, String>,
    ) {
        val length = headers["content-length"]?.trim()?.toLongOrNull() ?: -1L
        if (length > MAX_UPLOAD_BYTES) {
            writeStatus(out, 413, "Payload Too Large")
            return
        }
        if (!uploadsDir.isDirectory && !uploadsDir.mkdirs()) {
            writeStatus(out, 500, "Internal Server Error")
            return
        }
        val contentType = headers["content-type"].orEmpty()
        val result = if (contentType.startsWith("multipart/form-data", ignoreCase = true)) {
            receiveMultipart(input, contentType)
        } else {
            receiveRaw(
                input,
                headers["x-filename"]?.trim().orEmpty().ifEmpty { "book" },
                length,
            )
        }
        when (result) {
            is UploadResult.Received -> {
                onUpload(result.file, result.name)
                writeBytes(
                    out,
                    ("Received " +
                        (BookFormat.ofExtension(result.name)?.extension?.uppercase() ?: "file"))
                        .toByteArray(),
                    "text/plain; charset=utf-8",
                    isHead = false,
                )
            }
            is UploadResult.Rejected -> writeStatus(out, result.code, result.reason)
        }
    }

    /**
     * A raw `application/octet-stream` body named by the `X-Filename` header.
     *
     * [contentLength] is honoured when present: the client keeps the socket
     * open for the response, so waiting for EOF would block until the timeout.
     */
    private fun receiveRaw(input: InputStream, name: String, contentLength: Long): UploadResult {
        val safeName = validateName(name) ?: return UploadResult.Rejected(415, "Unsupported File Type")
        val target = File(uploadsDir, "upload-$safeName")
        val written = try {
            target.outputStream().buffered().use { output ->
                if (contentLength >= 0) {
                    copyExactly(input, output, contentLength, MAX_UPLOAD_BYTES)
                } else {
                    copyCapped(input, output, MAX_UPLOAD_BYTES)
                }
            }
        } catch (e: IOException) {
            target.delete()
            return UploadResult.Rejected(500, "Internal Server Error")
        }
        if (written <= 0L) {
            target.delete()
            return UploadResult.Rejected(400, "Bad Request")
        }
        return UploadResult.Received(target, safeName)
    }

    /**
     * A browser `multipart/form-data` body.
     *
     * Only the first part that carries a file name is stored; other parts are
     * skipped. The part body is streamed to disk while scanning for the
     * boundary, so a large book never sits in memory.
     */
    private fun receiveMultipart(input: InputStream, contentType: String): UploadResult {
        val boundary = boundaryOf(contentType)
            ?: return UploadResult.Rejected(400, "Bad Request")
        val openLine = readLine(input) ?: return UploadResult.Rejected(400, "Bad Request")
        if (!openLine.startsWith("--$boundary")) {
            return UploadResult.Rejected(400, "Bad Request")
        }
        var received: UploadResult.Received? = null
        while (true) {
            val partHeaders = readHeaders(input)
            val filename = filenameOf(partHeaders["content-disposition"].orEmpty())
            if (filename != null && received == null) {
                val safeName = validateName(filename)
                    ?: return UploadResult.Rejected(415, "Unsupported File Type")
                val target = File(uploadsDir, "upload-$safeName")
                val written = try {
                    target.outputStream().buffered().use { output ->
                        copyUntilBoundary(input, output, boundary, MAX_UPLOAD_BYTES)
                    }
                } catch (e: IOException) {
                    target.delete()
                    return UploadResult.Rejected(500, "Internal Server Error")
                }
                if (written <= 0L) {
                    target.delete()
                    return UploadResult.Rejected(400, "Bad Request")
                }
                received = UploadResult.Received(target, safeName)
            } else {
                // No file in this part (or a second one): discard it.
                runCatching { copyUntilBoundary(input, null, boundary, MAX_UPLOAD_BYTES) }
                    .getOrElse { return UploadResult.Rejected(400, "Bad Request") }
            }
            // Consume the rest of the body even after the file arrived: closing
            // the socket with unread bytes can reset the connection before the
            // client reads the response.
            val tail = readLine(input) ?: return UploadResult.Rejected(400, "Bad Request")
            if (tail == "--") break
        }
        return received ?: UploadResult.Rejected(400, "No file in upload")
    }

    // ── helpers ─────────────────────────────────────────────────────────────

    private sealed class UploadResult {
        data class Received(val file: File, val name: String) : UploadResult()
        data class Rejected(val code: Int, val reason: String) : UploadResult()
    }

    /** Sanitise [name] and return it only when its extension is a known book format. */
    private fun validateName(name: String): String? {
        val safeName = name.replace(Regex("""[\\/:*?"<>|\s]"""), "_")
        val extension = safeName.substringAfterLast('.', "").lowercase()
        return safeName.takeIf { extension in BookRules.BOOK_EXTENSIONS }
    }

    /** Copy [input] to [output] (or discard it) until the multipart boundary is reached. */
    private fun copyUntilBoundary(
        input: InputStream,
        output: OutputStream?,
        boundary: String,
        cap: Long,
    ): Long {
        val marker = "\r\n--$boundary".toByteArray(Charsets.US_ASCII)
        var matched = 0
        var total = 0L
        while (true) {
            val value = input.read()
            if (value < 0) throw IOException("truncated multipart body")
            val byte = value.toByte()
            if (byte == marker[matched]) {
                matched++
                if (matched == marker.size) return total
            } else {
                if (matched > 0) {
                    output?.write(marker, 0, matched)
                    total += matched
                    if (total > cap) throw IOException("upload too large")
                    matched = 0
                }
                if (byte == marker[0]) {
                    matched = 1
                } else {
                    output?.write(value)
                    total++
                    if (total > cap) throw IOException("upload too large")
                }
            }
        }
    }

    /** Copy [input] to [output] with a hard byte cap. */
    private fun copyCapped(input: InputStream, output: OutputStream, cap: Long): Long {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return total
            total += count
            if (total > cap) throw IOException("upload too large")
            output.write(buffer, 0, count)
        }
    }

    /** Copy exactly [length] bytes (the request's Content-Length) with a cap. */
    private fun copyExactly(
        input: InputStream,
        output: OutputStream,
        length: Long,
        cap: Long,
    ): Long {
        if (length > cap) throw IOException("upload too large")
        val buffer = ByteArray(64 * 1024)
        var remaining = length
        while (remaining > 0) {
            val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (count < 0) throw IOException("truncated request body")
            output.write(buffer, 0, count)
            remaining -= count
        }
        return length
    }

    private fun readHeaders(input: InputStream): Map<String, String> {
        val headers = HashMap<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val sep = line.indexOf(':')
            if (sep > 0) {
                headers[line.substring(0, sep).trim().lowercase()] =
                    line.substring(sep + 1).trim()
            }
        }
        return headers
    }

    /** `filename="book.epub"` from a `Content-Disposition` header. */
    private fun filenameOf(disposition: String): String? {
        val quoted = Regex("""filename\s*=\s*"([^"]*)"""").find(disposition)?.groupValues?.get(1)
        if (!quoted.isNullOrBlank()) return quoted
        return Regex("""filename\s*=\s*([^;]+)""").find(disposition)?.groupValues?.get(1)?.trim()
    }

    private fun boundaryOf(contentType: String): String? =
        Regex("""boundary\s*=\s*"?([^";]+)"?""", RegexOption.IGNORE_CASE)
            .find(contentType)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }

    private fun parseQuery(raw: String): Map<String, String> =
        raw.split('&')
            .filter { it.isNotEmpty() }
            .mapNotNull { pair ->
                val key = runCatching {
                    URLDecoder.decode(pair.substringBefore('='), "UTF-8")
                }.getOrNull() ?: return@mapNotNull null
                val value = runCatching {
                    URLDecoder.decode(pair.substringAfter('=', ""), "UTF-8")
                }.getOrNull() ?: return@mapNotNull null
                key to value
            }
            .toMap()

    private fun pairingCodeMatches(provided: String?): Boolean {
        val expected = pairingCode
        if (expected.isEmpty() || provided.isNullOrEmpty()) return false
        return MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            provided.toByteArray(Charsets.UTF_8),
        )
    }

    private fun newPairingCode(): String {
        val random = SecureRandom()
        return (0 until CODE_LENGTH)
            .map { CODE_ALPHABET[random.nextInt(CODE_ALPHABET.length)] }
            .joinToString("")
    }

    /**
     * The LAN address to bind and to advertise.
     *
     * A phone is usually on Wi-Fi, so the Wi-Fi interface is preferred; a
     * hotspot or an Ethernet link is the fallback. Loopback is never used —
     * the point is to be reachable from another device.
     */
    private fun lanAddress(): InetAddress? {
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull()
            ?: return null
        val candidates = interfaces.toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filter { it is Inet4Address }
        // Prefer Wi-Fi: it is the interface the other device is on.
        // `getName()` has been available since API 9, so this works on the
        // app's minimum (24) without a version branch.
        val wifi = candidates.firstOrNull { address ->
            runCatching {
                NetworkInterface.getByInetAddress(address)?.name?.startsWith("wlan")
            }.getOrNull() == true
        }
        return wifi ?: candidates.firstOrNull()
    }

    private fun readLine(input: InputStream): String? {
        val builder = StringBuilder()
        while (true) {
            val value = input.read()
            if (value < 0) return if (builder.isEmpty()) null else builder.toString()
            if (value == '\n'.code) {
                if (builder.isNotEmpty() && builder.last() == '\r') builder.setLength(builder.length - 1)
                return builder.toString()
            }
            builder.append(value.toChar())
            if (builder.length > MAX_LINE) return null
        }
    }

    private fun writeStatus(out: BufferedOutputStream, code: Int, reason: String) {
        val body = reason.toByteArray()
        out.write(
            ("HTTP/1.1 $code $reason\r\n" +
                "Content-Type: text/plain; charset=utf-8\r\n" +
                "Content-Length: ${body.size}\r\n" +
                "Connection: close\r\n\r\n").toByteArray(),
        )
        out.write(body)
    }

    private fun writeBytes(
        out: BufferedOutputStream,
        bytes: ByteArray,
        contentType: String,
        isHead: Boolean,
    ) {
        out.write(
            ("HTTP/1.1 200 OK\r\n" +
                "Content-Type: $contentType\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Connection: close\r\n\r\n").toByteArray(),
        )
        if (!isHead) out.write(bytes)
    }

    private fun closeQuietly(socket: Socket) {
        runCatching { socket.close() }
    }

    companion object {
        private const val BACKLOG = 8
        private const val SOCKET_TIMEOUT_MS = 60_000
        private const val MAX_LINE = 8192
        private const val CODE_LENGTH = 8
        /** Unambiguous lowercase alphabet: no 0/o, 1/l/i. */
        private const val CODE_ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"

        /** Upload cap; a book larger than this is refused before it is written. */
        const val MAX_UPLOAD_BYTES = 512L * 1024 * 1024
    }
}
