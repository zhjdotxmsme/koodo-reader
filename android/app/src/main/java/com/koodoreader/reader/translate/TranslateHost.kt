package com.koodoreader.reader.translate

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.koodoreader.feature.translate.CredentialsStore
import com.koodoreader.feature.translate.EncryptedSecretStore
import com.koodoreader.feature.translate.HttpRequest
import com.koodoreader.feature.translate.HttpResponse
import com.koodoreader.feature.translate.HttpTransport
import com.koodoreader.feature.translate.HttpTransportException
import com.koodoreader.feature.translate.Logger
import com.koodoreader.feature.translate.ProviderSelector
import com.koodoreader.feature.translate.TranslationHistoryDatabase
import com.koodoreader.feature.translate.TranslationHistoryRepository
import com.koodoreader.feature.translate.TranslationPopupController
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Production bindings for `:feature:translate` (docs/p6-translate-architecture.md
 * §6: ":app 提供两个 seam 实现：HttpTransport 与 Logger").
 *
 * The feature module ships the popup state machine, the providers and the
 * credential store; this file is the only place that touches the network
 * stack and `android.util.Log`.
 */

/** [Logger] over android.util.Log, one tag for the whole feature. */
class AppLogLogger(private val tag: String = "KoodoTranslate") : Logger {
    override fun info(message: String) {
        Log.i(tag, message)
    }

    override fun warn(message: String) {
        Log.w(tag, message)
    }

    override fun error(message: String, throwable: Throwable?) {
        Log.e(tag, message, throwable)
    }
}

/**
 * [HttpTransport] on HttpURLConnection — no new dependency (OkHttp is not on
 * the app's classpath). All IO runs on [Dispatchers.IO]; every failure is
 * rethrown as [HttpTransportException] with a token-free message (the request
 * URL can carry `?key=…`, so only method + host are reported).
 */
class AppHttpTransport(
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 20_000,
) : HttpTransport {

    /**
     * Runs blocking HttpURLConnection work on IO workers behind a cancellable
     * continuation. `invokeOnCancellation` fires IMMEDIATELY on cancellation
     * (unlike `Job.invokeOnCompletion`, which only fires after coroutine code
     * exits and therefore never fires while blocked in a socket read): it closes
     * the active socket via `disconnect()`, waking `responseCode`/`read` at once.
     * Late worker results are ignored by CancellableContinuation after cancel.
     */
    override suspend fun execute(request: HttpRequest): HttpResponse =
        suspendCancellableCoroutine { cont ->
            val host = runCatching { URL(request.url).host }.getOrDefault("<unknown>")
            val cancelled = AtomicBoolean(false)
            val connRef = AtomicReference<HttpURLConnection?>(null)
            val streamRef = AtomicReference<InputStream?>(null)
            cont.invokeOnCancellation {
                cancelled.set(true)
                // Never call blocking disconnect()/close() inline on the
                // cancelling thread: HttpURLConnection.disconnect() can block
                // on the connection lock held by the reader thread. Do it on
                // IO workers; the continuation itself is already cancelled.
                Dispatchers.IO.asExecutor().execute {
                    runCatching { streamRef.get()?.close() }
                    runCatching { connRef.get()?.disconnect() }
                }
            }
            Dispatchers.IO.asExecutor().execute {
                var connection: HttpURLConnection? = null
                var activeStream: InputStream? = null
                try {
                    if (cont.isCancelled) return@execute
                    val conn = URL(request.url).openConnection() as HttpURLConnection
                    connection = conn
                    connRef.set(conn)
                    conn.connectTimeout = connectTimeoutMs
                    conn.readTimeout = readTimeoutMs
                    conn.requestMethod = request.method
                    for ((name, value) in request.headers) {
                        conn.setRequestProperty(name, value)
                    }
                    val bodyText = request.body
                    if (bodyText != null) {
                        conn.doOutput = true
                        conn.outputStream.use { it.write(bodyText.toByteArray(Charsets.UTF_8)) }
                    }
                    if (cont.isCancelled || cancelled.get()) return@execute
                    val status = conn.responseCode
                    if (cont.isCancelled || cancelled.get()) return@execute
                    val stream = if (status in 200..299) conn.inputStream else conn.errorStream
                    activeStream = stream
                    streamRef.set(stream)
                    val body = stream?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                        val sb = StringBuilder()
                        val buf = CharArray(8192)
                        while (true) {
                            if (cont.isCancelled || cancelled.get()) {
                                throw CancellationException("cancelled")
                            }
                            val n = reader.read(buf)
                            if (n < 0) break
                            sb.append(buf, 0, n)
                        }
                        sb.toString()
                    }.orEmpty()
                    if (cont.isCancelled || cancelled.get()) return@execute
                    cont.resumeWith(Result.success(HttpResponse(status, body)))
                } catch (e: Throwable) {
                    if (cont.isCancelled || cancelled.get()) return@execute
                    val err = when {
                        e is HttpTransportException -> e
                        e is CancellationException -> HttpTransportException("${request.method} $host: cancelled", e)
                        else -> HttpTransportException("${request.method} $host: ${e.javaClass.simpleName}", e)
                    }
                    cont.resumeWith(Result.failure(err))
                } finally {
                    runCatching { activeStream?.close() }
                    runCatching { connection?.disconnect() }
                }
            }
        }
}

/**
 * Assembles the selection-translation popup controller with the production
 * seams. Remembered per composition (reader screen), so the encrypted store
 * and the history Room database survive recomposition but are rebuilt when
 * the reader is re-entered.
 *
 * History recording is wired (bookKey/cfi come from the reader's selection);
 * the credentials live in EncryptedSharedPreferences and are redacted from
 * every log line through [RedactedLogger].
 */
@Composable
fun rememberTranslationPopupController(context: Context): TranslationPopupController {
    val appContext = context.applicationContext
    return remember(appContext) {
        val credentials: CredentialsStore = EncryptedSecretStore.credentialsStore(appContext, AppLogLogger())
        // credentials.logger is a RedactedLogger whose secret set is the store
        // itself — every log path must go through it, never through a raw logger.
        val logger = credentials.logger
        TranslationPopupController(
            selector = ProviderSelector(TRANSLATION_PROVIDERS),
            credentialsStore = credentials,
            transport = AppHttpTransport(),
            logger = logger,
            history = TranslationHistoryRepository(
                TranslationHistoryDatabase.get(appContext).historyDao(),
                logger = logger,
            ),
        )
    }
}
