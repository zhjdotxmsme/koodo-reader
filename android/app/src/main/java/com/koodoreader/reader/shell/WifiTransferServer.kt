package com.koodoreader.reader.shell

import com.koodoreader.core.importer.BookFormat
import com.koodoreader.core.importer.BookRules
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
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
 * 2. Serves a one-line page at `/` showing the upload form, and accepts the
 *    file at `POST /upload`.
 * 3. Writes the uploaded bytes into a staging file and hands them to the
 *    ordinary import pipeline — the same one the file picker uses. A book that
 *    arrived over Wi-Fi is imported exactly like a picked one, including the
 *    format detection, the metadata, the cover and the measurements.
 *
 * ## Security
 *
 * The server is **plaintext HTTP on the local network**. Anyone on the same
 * Wi-Fi can upload a file. That is inherent to the feature (there is no way to
 * scan a QR code over an encrypted channel without pairing), so the UI says so
 * plainly and the server:
 *
 *  - binds to the LAN address only, and is off by default — the user starts it
 *    explicitly and stops it when done;
 *  - accepts one file per request and writes it to the app's own storage, so a
 *    bad upload cannot escape it;
 *  - refuses files whose extension is not a known book format, before writing
 *    anything.
 *
 * The uploaded file is validated by the import pipeline (which copies it into
 * `filesDir/books/` before parsing), so nothing is trusted from the network.
 *
 * ## Not implemented here
 *
 * The QR code image. The URL is returned in [url] and the UI shows it; see
 * [WifiTransferSheet] for where the QR belongs.
 */
class WifiTransferServer(
    private val uploadsDir: File,
    private val onUpload: (File, String) -> Unit,
    private val threadCount: Int = 2,
) {

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var pool: ExecutorService? = null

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
        val address = lanAddress() ?: return -1
        val socket = try {
            ServerSocket(0, BACKLOG, address)
        } catch (e: IOException) {
            return -1
        }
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
    }

    /**
     * The URL a computer should open.
     *
     * @return the URL, or null when the server is not running.
     */
    fun url(): String? {
        val bound = port
        if (bound == 0) return null
        val address = lanAddress()?.hostAddress ?: return null
        return "http://$address:$bound/"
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
            val path = runCatching {
                URLDecoder.decode(target.substringBefore('?'), "UTF-8")
            }.getOrElse { target.substringBefore('?') }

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

    /** The upload page. */
    private fun serveIndex(out: BufferedOutputStream, isHead: Boolean) {
        val html = """
            <!doctype html>
            <html><head><meta charset="utf-8"><title>Send a book</title></head>
            <body style="font-family:sans-serif;max-width:34em;margin:3em auto">
            <h1>Send a book</h1>
            <p>Choose a file and send it. Supported: EPUB · PDF · MOBI · AZW3 · TXT · CBZ.</p>
            <form method="post" action="/upload" enctype="application/octet-stream">
            <input type="file" name="file"><button type="submit">Send</button>
            </form>
            <p style="color:#666;font-size:0.9em">
            The transfer runs over plain HTTP on this network — only do it on a
            network you trust.
            </p>
            </body></html>
        """.trimIndent()
        writeBytes(out, html.toByteArray(), "text/html; charset=utf-8", isHead)
    }

    /**
     * Accept an uploaded file.
     *
     * The body is the file itself (`application/octet-stream`), and the file
     * name comes from the `x-filename` header — a plain body upload has no
     * multipart parser, and the phone app can send the name that way.
     */
    private fun handleUpload(
        out: BufferedOutputStream,
        input: InputStream,
        headers: Map<String, String>,
    ) {
        val name = headers["x-filename"]?.trim().orEmpty().ifEmpty { "book" }
        val safeName = name.replace(Regex("""[\\/:*?"<>|\s]"""), "_")
        val extension = safeName.substringAfterLast('.', "").lowercase()
        if (extension !in BookRules.BOOK_EXTENSIONS) {
            writeStatus(out, 415, "Unsupported File Type")
            return
        }
        val length = headers["content-length"]?.trim()?.toLongOrNull() ?: -1L
        if (length > MAX_UPLOAD_BYTES) {
            writeStatus(out, 413, "Payload Too Large")
            return
        }
        if (!uploadsDir.isDirectory && !uploadsDir.mkdirs()) {
            writeStatus(out, 500, "Internal Server Error")
            return
        }
        val target = File(uploadsDir, "upload-$safeName")
        val written = try {
            target.outputStream().buffered().use { output ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > MAX_UPLOAD_BYTES) throw IOException("upload too large")
                    output.write(buffer, 0, count)
                }
                total
            }
        } catch (e: IOException) {
            target.delete()
            writeStatus(out, 500, "Internal Server Error")
            return
        }
        if (written <= 0L) {
            target.delete()
            writeStatus(out, 400, "Bad Request")
            return
        }
        onUpload(target, safeName)
        writeBytes(
            out,
            "Received ${BookFormat.ofExtension(safeName)?.extension?.uppercase() ?: "file"}".toByteArray(),
            "text/plain; charset=utf-8",
            isHead = false,
        )
    }

    // ── helpers ─────────────────────────────────────────────────────────────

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

        /** Upload cap; a book larger than this is refused before it is written. */
        const val MAX_UPLOAD_BYTES = 512L * 1024 * 1024
    }
}
