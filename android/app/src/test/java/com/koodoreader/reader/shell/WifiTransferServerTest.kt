package com.koodoreader.reader.shell

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

/**
 * JVM tests for the Wi-Fi transfer server: the pairing code gate and both
 * upload shapes (raw body + browser multipart). Plain sockets, no Android.
 */
class WifiTransferServerTest {

    private lateinit var dir: File
    private lateinit var server: WifiTransferServer
    private val received = mutableListOf<Pair<File, String>>()

    private val bookBytes = ByteArray(512) { (it * 31 % 251).toByte() }

    @Before
    fun setUp() {
        dir = File(System.getProperty("java.io.tmpdir"), "wifi-transfer-${System.nanoTime()}")
            .apply { mkdirs() }
        received.clear()
        server = WifiTransferServer(
            uploadsDir = dir,
            onUpload = { file, name -> received += file to name },
            bindAddress = { InetAddress.getByName("127.0.0.1") },
        )
        assertTrue(server.start() > 0)
    }

    @After
    fun tearDown() {
        server.stop()
        dir.deleteRecursively()
    }

    private fun http(path: String): HttpURLConnection =
        (URL("http://127.0.0.1:${server.port}$path").openConnection() as HttpURLConnection)
            .apply {
                connectTimeout = 5_000
                readTimeout = 5_000
            }

    @Test
    fun `requests without the pairing code are rejected`() {
        assertEquals(403, http("/").responseCode)
    }

    @Test
    fun `requests with a wrong pairing code are rejected`() {
        val wrong = if (server.pairingCode == "zzzzzzzz") "yyyyyyyy" else "zzzzzzzz"
        assertEquals(403, http("/?code=$wrong").responseCode)
    }

    @Test
    fun `the url carries the pairing code and the page opens with it`() {
        val url = server.url()
        assertNotNull(url)
        assertTrue(url!!.contains("code=${server.pairingCode}"))
        val connection = http("/?code=${server.pairingCode}")
        assertEquals(200, connection.responseCode)
        val body = connection.inputStream.bufferedReader().readText()
        assertTrue(body.contains("multipart/form-data"))
        assertTrue(body.contains("/upload?code=${server.pairingCode}"))
    }

    @Test
    fun `raw upload with the pairing code is stored`() {
        val connection = http("/upload?code=${server.pairingCode}").apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("X-Filename", "raw-book.epub")
            setRequestProperty("Content-Type", "application/octet-stream")
        }
        connection.outputStream.use { it.write(bookBytes) }
        assertEquals(200, connection.responseCode)

        assertEquals(1, received.size)
        assertEquals("raw-book.epub", received[0].second)
        assertArrayEquals(bookBytes, received[0].first.readBytes())
    }

    @Test
    fun `browser multipart upload keeps the part filename`() {
        val boundary = "----koodoTestBoundary42"
        val head = (
            "--$boundary\r\n" +
                "Content-Disposition: form-data; name=\"file\"; filename=\"browser-book.epub\"\r\n" +
                "Content-Type: application/epub+zip\r\n" +
                "\r\n"
            ).toByteArray()
        val tail = "\r\n--$boundary--\r\n".toByteArray()

        val connection = http("/upload?code=${server.pairingCode}").apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }
        connection.outputStream.use { out ->
            out.write(head)
            out.write(bookBytes)
            out.write(tail)
        }
        assertEquals(200, connection.responseCode)

        assertEquals(1, received.size)
        assertEquals("browser-book.epub", received[0].second)
        assertArrayEquals(bookBytes, received[0].first.readBytes())
    }

    @Test
    fun `an unsupported extension is refused before writing`() {
        val connection = http("/upload?code=${server.pairingCode}").apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("X-Filename", "notes.exe")
            setRequestProperty("Content-Type", "application/octet-stream")
        }
        connection.outputStream.use { it.write(bookBytes) }
        assertEquals(415, connection.responseCode)
        assertTrue(received.isEmpty())
        assertEquals(0, dir.listFiles().orEmpty().size)
    }
}
