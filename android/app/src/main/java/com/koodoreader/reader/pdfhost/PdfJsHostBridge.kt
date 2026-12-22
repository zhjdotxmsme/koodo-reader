package com.koodoreader.reader.pdfhost

import android.content.Context
import android.os.Looper
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import com.koodoreader.engine.pdf.CfiPdfMapper
import com.koodoreader.engine.pdf.PdfHostBridge
import com.koodoreader.engine.pdf.PdfLayerAnnotation
import com.koodoreader.reader.epubhost.FoliateJsResult
import com.koodoreader.reader.shell.ReaderFeatureCodec
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * WebView-backed [PdfHostBridge] (P3).
 *
 * Loads the staged `assets/pdfengine/index.html` (a small bootstrap that
 * imports `pdf.mjs` + `pdf.worker.mjs` from the staged `assets/pdfengine/`
 * directory) into a dedicated WebView and exchanges JSON messages via
 * `window.__koodoPdf`. The Kotlin side uses `evaluateJavascript` and a
 * `JavascriptInterface` shim to:
 *   - call into the engine (`open`, `search`, `outline`, `selectedRect`);
 *   - receive events back (`window.__koodoPdf.onEvent(json)`).
 *
 * Why its own WebView, not the MainActivity one? The PDF reader needs the
 * pdf.js worker thread and a persistent document handle across rotations;
 * the MainActivity WebView is rebuilt with the React host and resetting
 * it would tear down the PDF state. The host must start
 * [com.koodoreader.reader.LocalAssetServer] before instantiating this
 * class so the staged assets are reachable over the loopback origin (the
 * document proxy's `fetch` uses absolute URLs).
 *
 * Thread model: calls hop to the WebView thread via `post` /
 * `evaluateJavascript` and block on a `CountDownLatch` for the JS result.
 * The host activity calls this from a coroutine on
 * `Dispatchers.IO`. We never block the UI thread.
 */
class PdfJsHostBridge(
    private val context: Context,
    private val baseUrl: String,
    private val eventSink: PdfEventSink = PdfEventSink.NONE,
) : PdfHostBridge {

    private val webView: WebView = WebView(context).apply { configure() }

    /**
     * The engine WebView, for hosts that need to attach it to the view tree.
     *
     * The reader draws rasterised pages in Compose, so the WebView is never
     * shown: attach it in a 1×1 invisible container. A WebView that is not
     * attached to a window still evaluates JavaScript, but pdf.js's canvas
     * rendering and worker startup are far better behaved when it is.
     */
    val view: android.view.View get() = webView

    /** Pending JS promise handlers keyed by call id. */
    private val pending: MutableMap<String, PendingCall> = HashMap()

    /** Completes on `host.onEvent('ready')`, not on `onPageFinished`. */
    private val readyLatch = PdfEngineReadyLatch()

    init {
        webView.addJavascriptInterface(JsShim(), "__koodoPdfHost")
    }

    // ── PdfHostBridge ───────────────────────────────────────────────────────

    override fun open(pdfPath: String, password: String?): PdfHostBridge.OpenResult {
        val raw = runJs(
            method = "open",
            args = listOf(JSONObject.quote(pdfPath), JSONObject.quote(password ?: "")),
        )
        val o = JSONObject(raw)
        return PdfHostBridge.OpenResult(
            fingerprint = o.optString("fingerprint", ""),
            pageCount = o.optInt("pageCount", 0),
            pdfVersion = o.optString("pdfVersion", "1.7"),
            pageWidthPt = o.optDouble("pageWidthPt", 612.0).toFloat(),
            pageHeightPt = o.optDouble("pageHeightPt", 792.0).toFloat(),
        )
    }

    override fun renderPage(pageNumber: Int, targetWidthPx: Int, cropMarginPx: Int): ByteArray {
        val raw = runJs(
            method = "renderPage",
            args = listOf(
                pageNumber.toString(),
                targetWidthPx.toString(),
                cropMarginPx.coerceAtLeast(0).toString(),
            ),
        )
        // renderPage returns a bare base64 PNG string; the WebView side strips
        // the data-URL prefix and the engine passes strings through unquoted.
        return android.util.Base64.decode(raw, android.util.Base64.DEFAULT)
    }

    override fun reflowHtml(pageNumber: Int, targetWidthPx: Int, fontScale: Float): String {
        // Text extraction on a text-heavy page is far slower than a raster:
        // the default 10s call timeout fired on pages the engine could handle.
        return runJs(
            method = "reflowHtml",
            args = listOf(
                pageNumber.toString(),
                targetWidthPx.toString(),
                fontScale.coerceIn(
                    ReaderFeatureCodec.FONT_SCALE_MIN,
                    ReaderFeatureCodec.FONT_SCALE_MAX,
                ).toString(),
            ),
            timeoutMs = REFLOW_TIMEOUT_MS,
        )

    }

    override fun pageText(pageNumber: Int): String =
        runJs(method = "pageText", args = listOf(pageNumber.toString()))

    override fun thumbnail(pageNumber: Int, widthPx: Int): ByteArray {
        val raw = runJs(
            method = "thumbnail",
            args = listOf(pageNumber.toString(), widthPx.coerceIn(40, 320).toString()),
        )
        return android.util.Base64.decode(raw, android.util.Base64.DEFAULT)
    }

    override fun search(query: String): String =
        runJs(
            method = "search",
            args = listOf(JSONObject.quote(query)),
            // A full-document text walk is orders of magnitude slower than the
            // other calls; the default 10 s budget times out on a long book.
            timeoutMs = SEARCH_TIMEOUT_MS,
        )

    override fun outline(): String = runJs(method = "outline", args = emptyList())

    override fun selectedRect(): CfiPdfMapper.PdfRange? {
        val raw = runJs(method = "selectedRect", args = emptyList())
        if (raw.isBlank() || raw == "null") return null
        return try {
            val o = JSONObject(raw)
            CfiPdfMapper.PdfRange(
                fingerprint = o.optString("fingerprint", ""),
                page = o.optInt("pageNumber", 1),
                x = o.optDouble("x", 0.0).toFloat(),
                y = o.optDouble("y", 0.0).toFloat(),
                width = o.optDouble("width", 0.0).toFloat(),
                height = o.optDouble("height", 0.0).toFloat(),
            )
        } catch (e: Exception) {
            null
        }
    }

    override fun paintHighlights(ranges: List<CfiPdfMapper.PdfRange>) {
        val payload = PdfLayerAnnotation.serialiseRects(ranges)
        // Routed through the `call` surface: the engine exposes no global
        // `paintHighlights` function, so the old raw snippet threw a
        // ReferenceError inside the WebView that nobody could see.
        runJsFireAndForget(method = "paintHighlights", args = listOf(payload))
    }

    override fun close() {
        runJsFireAndForget(method = "close", args = emptyList())
        webView.post { webView.destroy() }
    }

    // ── bootstrap ───────────────────────────────────────────────────────────

    /**
     * Load the engine bootstrap HTML; resume on completion. Call once
     * after the host server is reachable.
     *
     * The path is served by [com.koodoreader.reader.LocalAssetServer]'s
     * `pdfengine` root (see [com.koodoreader.reader.AssetPaths]); the previous
     * value (`/assets/pdfengine/index.html`) matched no asset in the APK.
     */
    fun bootstrap() {
        val client = object : android.webkit.WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                // HTML parse only — ES modules have not installed __koodoPdf yet.
                readyLatch.onPageFinished()
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?,
            ) {
                if (request?.isForMainFrame == true) {
                    readyLatch.fail("engine page error: ${error?.description}")
                }
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?,
            ) {
                if (request?.isForMainFrame == true) {
                    readyLatch.fail("engine page HTTP ${errorResponse?.statusCode}")
                }
            }
        }
        // PdfReaderController.open() runs on Dispatchers.IO. WebView rejects
        // setWebViewClient / loadUrl off its creating thread (Android 16
        // logs WebViewMethodCalledOnWrongThreadViolation and the engine
        // never signals ready — the reader toasts a bootstrap failure).
        val posted = webView.post {
            webView.webViewClient = client
            webView.loadUrl("$baseUrl/$BOOTSTRAP_PATH")
        }
        if (!posted) {
            throw RuntimeException("PDF engine bootstrap failed: WebView already destroyed")
        }
        if (!readyLatch.await(BOOTSTRAP_TIMEOUT_MS)) {
            val reason = readyLatch.failure ?: "timed out waiting for ready event"
            throw RuntimeException("PDF engine bootstrap failed ($baseUrl/$BOOTSTRAP_PATH): $reason")
        }
    }

    // ── internals ───────────────────────────────────────────────────────────

    private fun WebView.configure() {
        // JS console -> AppLog: without a WebChromeClient a pdf.js exception
        // only shows up in chromium logcat, which the in-app log screen
        // cannot show. The reflow error path depends on this visibility.
        webChromeClient = object : android.webkit.WebChromeClient() {
            override fun onConsoleMessage(message: android.webkit.ConsoleMessage?): Boolean {
                if (message != null) {
                    com.koodoreader.reader.AppLog.w(
                        "PdfReflow.Console",
                        "[${message.messageLevel()}] ${message.message()} " +
                            "(${message.sourceId()}:${message.lineNumber()})",
                    )
                }
                return true
            }
        }
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mediaPlaybackRequiresUserGesture = false
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.textZoom = 100
    }

    private fun runJs(method: String, args: List<String>, timeoutMs: Long = JS_CALL_TIMEOUT_MS): String {
        val callId = java.util.UUID.randomUUID().toString()
        val argList = args.joinToString(",")
        val pending = PendingCall().also { pending[callId] = it }
        webView.post {
            // The bootstrap installs a `call(method, args)` helper that
            // returns a Promise; the shim resolves it back to onResult.
            webView.evaluateJavascript(
                "window.__koodoPdf.call('$callId', '$method', [$argList])",
                null,
            )
        }
        if (!pending.latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
            this.pending.remove(callId)
            throw RuntimeException("PDF engine JS call '$method' timed out")
        }
        this.pending.remove(callId)
        pending.error?.let { throw RuntimeException("PDF engine: $it") }
        return pending.payload
    }

    private fun runJsFireAndForget(method: String, args: List<String>) {
        val callId = java.util.UUID.randomUUID().toString()
        val argList = args.joinToString(",")
        webView.post {
            webView.evaluateJavascript(
                "window.__koodoPdf && window.__koodoPdf.call('$callId', '$method', [$argList])",
                null,
            )
        }
    }

    /** Shim installed as `window.__koodoPdfHost`; the bootstrap HTML calls it. */
    private inner class JsShim {
        @JavascriptInterface
        fun onResult(callId: String, payload: String, error: String?) {
            val slot = pending[callId] ?: return
            slot.error = FoliateJsResult.errorOrNull(error)
            slot.payload = payload
            slot.latch.countDown()
        }

        @JavascriptInterface
        fun onEvent(name: String, payload: String) {
            readyLatch.onHostEvent(name)
            try {
                eventSink.onEvent(name, JSONObject(payload))
            } catch (e: Exception) {
                Log.w(TAG, "event $name parse failed: $payload", e)
            }
        }

        @JavascriptInterface
        fun onLog(level: String, message: String) {
            if ("error" == level) {
                // AppLog as well as logcat: the in-app log screen is where a
                // user-reported reflow failure can actually be inspected.
                Log.w(TAG, message)
                com.koodoreader.reader.AppLog.w(TAG, message)
            } else {
                Log.i(TAG, message)
            }
        }
    }

    /** Receives `window.__koodoPdf.onEvent` notifications from the engine. */
    interface PdfEventSink {
        fun onEvent(name: String, payload: JSONObject)
        object NONE : PdfEventSink {
            override fun onEvent(name: String, payload: JSONObject) = Unit
        }
    }

    private class PendingCall {
        val latch = CountDownLatch(1)
        var payload: String = ""
        var error: String? = null
    }

    companion object {
        private const val BOOTSTRAP_TIMEOUT_MS = 10_000L
        private const val JS_CALL_TIMEOUT_MS = 10_000L
        /** getTextContent on a text-heavy page can take tens of seconds. */
        private const val REFLOW_TIMEOUT_MS = 30_000L

        /** Full-document text search; see [PdfJsHostBridge.search]. */
        private const val SEARCH_TIMEOUT_MS = 60_000L

        /** Path (relative to the asset server root) of the engine bootstrap. */
        private const val BOOTSTRAP_PATH = "pdfengine/index.html"
        private const val TAG = "PdfJsHostBridge"

        @Suppress("unused")
        private val uiThreadCheck = Looper.getMainLooper()
    }
}