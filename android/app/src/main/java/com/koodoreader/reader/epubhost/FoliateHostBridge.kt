package com.koodoreader.reader.epubhost

import android.content.Context
import android.util.Log
import android.view.ActionMode
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import com.koodoreader.core.designsystem.ThemeKind
import com.koodoreader.reader.pdfhost.PdfEngineReadyLatch
import com.koodoreader.reader.shell.HighlightAnchorRequest
import com.koodoreader.reader.shell.HighlightReAnchor
import com.koodoreader.reader.AppLog
import com.koodoreader.reader.shell.ReaderFeatureState
import com.koodoreader.reader.shell.ReAnchorReport
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Visible-WebView host for vendored foliate-js (`assets/foliate/`).
 *
 * Thread model matches [com.koodoreader.reader.pdfhost.PdfJsHostBridge]: the
 * host activity may call from `Dispatchers.IO`, but every WebView mutation
 * hops through `webView.post`. Readiness is `host.onEvent('ready')`, not
 * `onPageFinished`.
 */
class FoliateHostBridge(
    context: Context,
    private val baseUrl: String,
    private var eventSink: EventSink = EventSink.NONE,
) {

    private class FoliateWebView(context: Context) : WebView(context) {
        // Pull-to-bookmark only claims a clearly intentional vertical pull from
        // the top of the paginator. 22dp is safely above text-selection slop
        // (14 CSS px) and Android touch slop so selection drags never trigger it.
        private val pullGate = com.koodoreader.reader.shell.PullBookmarkGate(
            startSlopDp = 22f,
            triggerRawDp = 68f,
            directionRatio = 1.5f,
        )
        private var pullIntercepting = false
        private var pullSequenceBlocked = false
        private var pullDownX = 0f
        private var pullDownY = 0f
        private var disallowRequested = false
        /** True while the current touch sequence's DOWN is still live inside WebView. */
        private var webViewStreamActive = false

        /** Real paginator `#container` scroll state, reported from engine.mjs. */
        @Volatile
        var paginatorAtScrollTop: Boolean = true

        var pullEnabled: (() -> Boolean)? = null
        var pullMove: ((dampedDp: Float, progress: Float, armed: Boolean) -> Unit)? = null
        var pullEnd: ((commit: Boolean) -> Unit)? = null
        var onPullClaimed: (() -> Unit)? = null

        override fun startActionMode(callback: ActionMode.Callback?): ActionMode? = null
        override fun startActionMode(callback: ActionMode.Callback?, type: Int): ActionMode? = null

        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            if (pullEnabled != null || pullIntercepting) {
                if (handlePullTouch(ev)) return true
            }
            return super.dispatchTouchEvent(ev)
        }

        private fun handlePullTouch(ev: MotionEvent): Boolean {
            val dens = resources.displayMetrics.density
            // Multi-finger cancellation blocks the rest of this touch sequence
            // so lifting one finger never triggers a tap / page turn on WebView.
            if (pullSequenceBlocked) {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        pullSequenceBlocked = false
                        pullIntercepting = false
                        webViewStreamActive = false
                        pullGate.onCancel()
                        requestDisallowTouchIntercept(false)
                    }
                    MotionEvent.ACTION_POINTER_UP -> {
                        if (ev.pointerCount - 1 <= 0) {
                            pullSequenceBlocked = false
                            pullIntercepting = false
                            webViewStreamActive = false
                            pullGate.onCancel()
                            requestDisallowTouchIntercept(false)
                        }
                    }
                }
                return true
            }
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pullSequenceBlocked = false
                    pullIntercepting = false
                    pullDownX = ev.x
                    pullDownY = ev.y
                    pullGate.onDown(canPull = pullEnabled?.invoke() == true)
                    webViewStreamActive = true
                    // Keep the stream on this view until pull intent is decided,
                    // so ancestor Compose gesture detectors cannot steal it.
                    if (pullGateActiveTracking()) requestDisallowTouchIntercept(true)
                    return false
                }
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_POINTER_DOWN -> {
                    val multi = ev.pointerCount > 1 || ev.actionMasked == MotionEvent.ACTION_POINTER_DOWN
                    if (multi) {
                        if (pullIntercepting) {
                            finishPullIntercept()
                            pullEnd?.invoke(false)
                        }
                        // Any events already passed to WebView for this gesture
                        // MUST be closed with ACTION_CANCEL before we swallow
                        // the rest, otherwise WebView keeps a stuck finger down.
                        if (webViewStreamActive) cancelWebViewTouch(ev)
                        webViewStreamActive = false
                        pullIntercepting = false
                        pullSequenceBlocked = true
                        pullGate.onCancel()
                        requestDisallowTouchIntercept(true)
                        // Do NOT call onPullClaimed here: multi-touch blocking
                        // must not cancel the user's pending single tap.
                        return true
                    }
                    if (pullIntercepting) {
                        pullGate.onMove(ev.x - pullDownX, ev.y - pullDownY, dens, true)
                        requestDisallowTouchIntercept(true)
                    } else {
                        if (pullEnabled?.invoke() != true) {
                            pullGate.onCancel()
                            requestDisallowTouchIntercept(false)
                            return false
                        }
                        val atScrollTop = paginatorAtScrollTop
                        val owned = pullGate.onMove(ev.x - pullDownX, ev.y - pullDownY, dens, atScrollTop)
                        if (!owned) {
                            if (!pullGateActiveTracking()) requestDisallowTouchIntercept(false)
                            return false
                        }
                        pullIntercepting = true
                        requestDisallowTouchIntercept(true)
                        cancelWebViewTouch(ev)
                        onPullClaimed?.invoke()
                    }
                    pullMove?.invoke(pullGate.dampedDpNow(), pullGate.progress, pullGate.armed)
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    requestDisallowTouchIntercept(false)
                    webViewStreamActive = false
                    if (pullIntercepting) {
                        pullIntercepting = false
                        val commit = pullGate.onUp()
                        pullEnd?.invoke(commit)
                        return true
                    }
                    pullGate.onCancel()
                    return false
                }
                MotionEvent.ACTION_CANCEL -> {
                    requestDisallowTouchIntercept(false)
                    webViewStreamActive = false
                    if (pullIntercepting) {
                        pullIntercepting = false
                        pullGate.onCancel()
                        pullEnd?.invoke(false)
                        return true
                    }
                    pullGate.onCancel()
                    return false
                }
            }
            return false
        }

        private fun pullGateActiveTracking(): Boolean = pullGate.isTracking

        private fun requestDisallowTouchIntercept(disallow: Boolean) {
            if (disallow == disallowRequested) return
            parent?.requestDisallowInterceptTouchEvent(disallow)
            disallowRequested = disallow
        }

        private fun finishPullIntercept() {
            pullIntercepting = false
            requestDisallowTouchIntercept(false)
        }

        private fun cancelWebViewTouch(ref: MotionEvent) {
            val cancel = MotionEvent.obtain(ref)
            cancel.action = MotionEvent.ACTION_CANCEL
            webViewStreamActive = false
            try {
                super.dispatchTouchEvent(cancel)
            } finally {
                cancel.recycle()
            }
        }

        fun resetPullGestureState() {
            pullIntercepting = false
            pullSequenceBlocked = false
            webViewStreamActive = false
            pullGate.onCancel()
            requestDisallowTouchIntercept(false)
        }
    }

    private val webView: FoliateWebView = FoliateWebView(context).apply { configure() }

    /** The engine WebView — attach it to fill the reader pane. */
    val view: android.view.View get() = webView

    private val pending = ConcurrentHashMap<String, PendingCall>()
    private val readyLatch = PdfEngineReadyLatch()

    init {
        webView.addJavascriptInterface(JsShim(), "__koodoFoliateHost")
        webView.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
    }

    /** Replace the event sink after construction. */
    fun setEventSink(sink: EventSink) {
        eventSink = sink
    }

    /** Enable/disable page pull-down bookmark gesture on the foliate WebView. */
    fun setBookmarkPullGesture(
        enabled: () -> Boolean,
        onMove: (dampedDp: Float, progress: Float, armed: Boolean) -> Unit,
        onEnd: (commit: Boolean) -> Unit,
        onClaimed: (() -> Unit)? = null,
    ) {
        webView.pullEnabled = enabled
        webView.pullMove = onMove
        webView.pullEnd = onEnd
        webView.onPullClaimed = onClaimed
    }

    fun clearBookmarkPullGesture() {
        webView.pullEnabled = null
        webView.pullMove = null
        webView.pullEnd = null
        webView.onPullClaimed = null
        webView.translationY = 0f
        webView.resetPullGestureState()
    }

    /** Real paginator `#container` scrollTop <= 2, not WebView.canScrollVertically. */
    fun isAtScrollTop(): Boolean = webView.paginatorAtScrollTop

    /**
     * Translate the native WebView directly during pull-to-bookmark. A Compose
     * `graphicsLayer` translation on an ancestor does NOT move an Android
     * hardware-layer WebView — setting `View.translationY` does.
     */
    fun setPullPageOffsetPx(offsetPx: Float) {
        webView.translationY = offsetPx
    }

    data class TocItem(
        val label: String,
        val href: String,
        val cfi: String,
        val depth: Int,
    )

    data class SearchHit(
        val excerpt: String,
        val href: String,
        val cfi: String,
    )

    data class OpenResult(
        val title: String,
        val sectionCount: Int,
    )

    data class SelectedRange(
        val cfi: String,
        val excerpt: String,
    )

    fun bootstrap() {
        val client = object : android.webkit.WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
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
        val posted = webView.post {
            webView.webViewClient = client
            webView.loadUrl("$baseUrl/$BOOTSTRAP_PATH")
        }
        if (!posted) {
            throw RuntimeException("Foliate engine bootstrap failed: WebView already destroyed")
        }
        if (!readyLatch.await(BOOTSTRAP_TIMEOUT_MS)) {
            val reason = readyLatch.failure ?: "timed out waiting for ready event"
            throw RuntimeException("Foliate engine bootstrap failed ($baseUrl/$BOOTSTRAP_PATH): $reason")
        }
    }

    fun open(bookUrl: String, format: String, txtChapterRegex: String? = null): OpenResult {
        val raw = runJs(
            method = "open",
            args = listOf(
                JSONObject.quote(bookUrl),
                JSONObject.quote(format),
                JSONObject.quote(txtChapterRegex.orEmpty()),
            ),
            timeoutMs = OPEN_TIMEOUT_MS,
        )
        val o = JSONObject(raw)
        return OpenResult(
            title = o.optString("title", ""),
            sectionCount = o.optInt("sectionCount", 0),
        )
    }

    fun toc(): List<TocItem> {
        val raw = runJs(method = "toc", args = emptyList())
        val arr = JSONArray(if (raw.isBlank()) "[]" else raw)
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            TocItem(
                label = o.optString("label", ""),
                href = o.optString("href", ""),
                cfi = o.optString("cfi", ""),
                depth = o.optInt("depth", 0),
            )
        }
    }

    fun goTo(target: String) {
        if (target.isBlank()) return
        runJs(method = "goTo", args = listOf(JSONObject.quote(target)))
    }

    /**
     * Navigate to a spine index (0 = the first section).
     *
     * The engine's `goTo` resolves a STRING target as a CFI or an href, so a
     * numeric index has to go through its own entry point — a string "0"
     * would be looked up as a link and resolve to nothing.
     */
    /** Blocking on caller thread (use Dispatchers.IO): plain text of chapter containing [cfi]. */
    fun currentChapterText(cfi: String): String =
        runJs(method = "currentChapterText", args = listOf(JSONObject.quote(cfi)))

    /** Blocking (use Dispatchers.IO): non-whitespace char count across linear sections. */
    fun computeTotalChars(): Long = runCatching {
        runJs(method = "computeTotalChars", args = emptyList(), timeoutMs = 30_000L).trim().toLongOrNull() ?: 0L
    }.getOrDefault(0L)

    /** Blocking (use Dispatchers.IO): Pair<spineIndex, text> for next/previous text section, index -1 at ends. */
    fun adjacentChapterText(cfiOrIndex: String, forward: Boolean): Triple<Int, String, String> {
        val raw = runJs(method = "adjacentChapterText", args = listOf(JSONObject.quote(cfiOrIndex), forward.toString()))
        val obj = JSONObject(raw)
        return Triple(obj.optInt("index", -1), obj.optString("text", ""), obj.optString("title", ""))
    }

    data class BookImageEntry(
        val id: Int,
        val sectionIndex: Int,
        val label: String,
        val sectionTitle: String,
        val width: Int,
        val height: Int,
    )

    /** Blocking (use Dispatchers.IO): all illustrations in the book. */
    fun listBookImages(): List<BookImageEntry> {
        val arr = JSONArray(runJs(method = "listBookImages", args = emptyList()))
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            BookImageEntry(
                id = o.optInt("id", i),
                sectionIndex = o.optInt("sectionIndex", 0),
                label = o.optString("label", ""),
                sectionTitle = o.optString("sectionTitle", ""),
                width = o.optInt("width", 0),
                height = o.optInt("height", 0),
            )
        }
    }

    /** Blocking (use Dispatchers.IO): JPEG data URL thumbnail for gallery image [id]. */
    fun getImageThumb(id: Int, maxSide: Int = 260): String =
        runJs(method = "getImageThumb", args = listOf(id.toString(), maxSide.toString()))

    /** Blocking (use Dispatchers.IO): insert/remove chapter translations in Foliate DOM. */
    fun applyChapterTranslations(pairsJson: String, mode: String, spineIndex: Int) {
        runJs(
            method = "applyChapterTranslations",
            args = listOf(JSONObject.quote(pairsJson), JSONObject.quote(mode), spineIndex.toString()),
        )
    }

    /** Blocking (use Dispatchers.IO): navigate to the page containing gallery image [id]. */
    fun goToBookImage(id: Int) {
        runJs(method = "goToBookImage", args = listOf(id.toString()))
    }

    fun goToIndex(index: Int) {
        if (index < 0) return
        runJs(method = "goToIndex", args = listOf(index.toString()))
    }

    /**
     * Jump to a whole-book fraction (0..1) via the live `foliate-view` element.
     * Used for native-kernel CFIs that foliate's DOM `resolveCFI` cannot parse.
     * Non-blocking: posts to the WebView thread without awaiting JS completion.
     */
    fun goToFraction(fraction: Double) {
        if (!fraction.isFinite()) return
        val clamped = fraction.coerceIn(0.0, 1.0)
        webView.post {
            webView.evaluateJavascript(
                "document.querySelector('foliate-view')?.goToFraction?.($clamped)",
                null,
            )
        }
    }

    /**
     * Whether the reader currently shows content.
     *
     * Used to detect a resume CFI that did not resolve: the engine swallows
     * an out-of-range navigation, so the page stays empty and only this check
     * can tell "still loading" from "navigated nowhere".
     */
    fun hasContent(): Boolean {
        val raw = runJs(method = "hasContent", args = emptyList())
        return raw.trim().equals("true", ignoreCase = true)
    }

    fun nextPage() {
        runJsFireAndForget(method = "next", args = emptyList())
    }

    fun prevPage() {
        runJsFireAndForget(method = "prev", args = emptyList())
    }

    fun search(query: String): List<SearchHit> {
        val raw = runJs(
            method = "search",
            args = listOf(JSONObject.quote(query)),
            timeoutMs = SEARCH_TIMEOUT_MS,
        )
        val arr = JSONArray(if (raw.isBlank()) "[]" else raw)
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            SearchHit(
                excerpt = o.optString("excerpt", ""),
                href = o.optString("href", ""),
                cfi = o.optString("cfi", ""),
            )
        }
    }

    fun setAppearance(bg: String, fg: String, fontSizePx: Int, fontFamily: String = "") {
        setAppearance(
            FoliateAppearance.opts(
                bg = bg,
                fg = fg,
                fontSizePx = fontSizePx,
                dark = false,
                fontFamily = fontFamily,
            ),
        )
    }

    fun setAppearance(opts: FoliateAppearance.Opts, bgArgb: Int? = null) {
        val kind = if (opts.colorScheme == "dark") ThemeKind.NIGHT else ThemeKind.DEFAULT
        val features = ReaderFeatureState(
            fontScale = 1.0f,
            lineHeightRatio = opts.lineHeight.toFloat(),
            marginHorizontalPx = opts.marginPx.toFloat(),
            fontKey = opts.fontFamily,
            scrolled = true,
        )
        // Keep this overload for leftover callers; NativeEpubScreen uses setViewSettings.
        setViewSettings(
            ReadestViewSettings.from(kind, features, customBackgroundArgb = features.customBackgroundArgb).copy(
                bg = opts.bg,
                fg = opts.fg,
                defaultFontSize = opts.fontSizePx / 1.25,
                isDarkMode = opts.colorScheme == "dark",
                colorScheme = opts.colorScheme,
            ),
            bgArgb,
        )
    }

    fun setViewSettings(snapshot: ReadestViewSettings.Snapshot, bgArgb: Int? = null, selectionColor: String? = null, bookKey: String? = null) {
        if (bgArgb != null) {
            webView.post { webView.setBackgroundColor(bgArgb) }
        }
        val payload = JSONObject()
            .put("bg", snapshot.bg)
            .put("fg", snapshot.fg)
            .put("defaultFontSize", snapshot.defaultFontSize)
            .put("lineHeight", snapshot.lineHeight)
            .put("marginPx", snapshot.marginPx)
            .put("maxColumnCount", snapshot.maxColumnCount)
            .put("scrolled", snapshot.scrolled)
            .put("overrideColor", snapshot.overrideColor)
            .put("isDarkMode", snapshot.isDarkMode)
            .put("colorScheme", snapshot.colorScheme)
            .put("defaultFont", snapshot.defaultFont)
            .put("userStylesheet", snapshot.userStylesheet)
            .put("textRulesJson", snapshot.textRulesJson)
            .put("maxInlineSizePx", snapshot.maxInlineSizePx)
            .put("letterSpacingPx", snapshot.letterSpacingPx)
            // The four margins, the column gap, the alignment and the
            // author-CSS switch: the settings the old single margin could not
            // express.
            .put("marginTopPx", snapshot.marginTopPx)
            .put("marginRightPx", snapshot.marginRightPx)
            .put("marginBottomPx", snapshot.marginBottomPx)
            .put("marginLeftPx", snapshot.marginLeftPx)
            .put("columnGapPx", snapshot.columnGapPx)
            .put("textAlign", snapshot.textAlign)
            .put("disableAuthorCss", snapshot.disableAuthorCss)
            // The WebView track must honour the same page-turn mode as the
            // native track; engine.mjs maps this to foliate's `turn-style`.
            .put("pageTransition", snapshot.pageTransition)
        if (!selectionColor.isNullOrBlank()) payload.put("selectionColor", selectionColor)
        if (!bookKey.isNullOrBlank()) payload.put("bookKey", bookKey)
        // The page-turn mode and the scroll/paged flow are the two settings
        // that silently do nothing when they fail to reach the engine, so they
        // are recorded: the reader's own log dump then shows what the engine
        // was actually told.
        runJs(method = "setViewSettings", args = listOf(payload.toString()))
        // Ask the engine what it ended up with. The scroll/paged flow is the
        // one reading setting whose failure is invisible — the book still
        // opens, it just does not do what was asked — so the applied state is
        // reported rather than assumed.
        rendererFlow()
    }

    /**
     * The flow the engine's renderer is actually in.
     *
     * "Scrolled" and "Paginated" are the two settings that silently do
     * nothing when they fail to reach the engine, so the engine's own answer
     * is asked for: `scrolled` is the engine's own switch between the
     * continuous and the column (paged) layout.
     */
    fun rendererFlow(): String? {
        val raw = runJs(method = "rendererFlow", args = emptyList())
        if (raw.isBlank() || raw == "null") return null
        val answer = runCatching {
            val obj = JSONObject(raw)
            "flow=${obj.optString("flow")} scrolled=${obj.optBoolean("scrolled")}"
        }.getOrNull() ?: return null
        // Also on the system log: the flow is the one reading setting whose
        // failure is invisible, so it has to be observable from a bug report.
        android.util.Log.i("Foliate", "renderer $answer")
        return answer
    }

    fun selectedRange(): SelectedRange? {
        val raw = runJs(method = "selectedRange", args = emptyList())
        if (raw.isBlank() || raw == "null") return null
        return try {
            val o = JSONObject(raw)
            SelectedRange(
                cfi = o.optString("cfi", ""),
                excerpt = o.optString("excerpt", ""),
            )
        } catch (e: Exception) {
            null
        }
    }

    /** Rich geometry from `selectionGeometry()` in WebView CSS px. */
    data class SelectionGeometryRootDetails(
        val root: FoliateSelectionMenu.RootSelectionGeometry,
        val startLineTop: Float,
        val startLineBottom: Float,
        val endLineTop: Float,
        val endLineBottom: Float,
    )

    /** One JS round-trip returning root-space selection bounds and true first/last line bounds. */
    fun selectionGeometryRoot(boundsLeft: Float, boundsTop: Float, density: Float): SelectionGeometryRootDetails? {
        val raw = runCatching {
            runJs(method = "selectionGeometry", args = emptyList(), timeoutMs = EDGES_TIMEOUT_MS)
        }.getOrNull() ?: return null
        val g = FoliateSelectionMenu.parseSelectionGeometry(raw) ?: return null
        val root = FoliateSelectionMenu.toRootGeometry(g, boundsLeft, boundsTop, density)
        val d = if (density > 0f) density else 1f
        return runCatching {
            val obj = JSONObject(raw)
            val arr = obj.optJSONArray("rects")
            val first = arr?.optJSONObject(0)
            val last = if (arr != null && arr.length() > 0) arr.optJSONObject(arr.length() - 1) else null
            val sTop = first?.optDouble("top", g.startTop.toDouble()) ?: g.startTop.toDouble()
            val sBottom = first?.optDouble("bottom", (g.startTop + 24f).toDouble()) ?: (g.startTop + 24f).toDouble()
            val eTop = last?.optDouble("top", (g.endBottom - 24f).toDouble()) ?: (g.endBottom - 24f).toDouble()
            val eBottom = last?.optDouble("bottom", g.endBottom.toDouble()) ?: g.endBottom.toDouble()
            SelectionGeometryRootDetails(
                root = root,
                startLineTop = (boundsTop + sTop.toFloat() * d),
                startLineBottom = (boundsTop + sBottom.toFloat() * d),
                endLineTop = (boundsTop + eTop.toFloat() * d),
                endLineBottom = (boundsTop + eBottom.toFloat() * d),
            )
        }.getOrNull() ?: SelectionGeometryRootDetails(
            root = root,
            startLineTop = root.startLineTop,
            startLineBottom = root.startLineTop + 24f * d,
            endLineTop = root.endLineBottom - 24f * d,
            endLineBottom = root.endLineBottom,
        )
    }

    fun clearSearch() {
        runJsFireAndForget(method = "clearSearch", args = emptyList())
    }
    fun selectionEdges(): FoliateSelectionMenu.SelectionEdges? {
        val raw = runCatching {
            runJs(method = "selectionEdges", args = emptyList(), timeoutMs = EDGES_TIMEOUT_MS)
        }.getOrNull() ?: return null
        return FoliateSelectionMenu.parseSelectionEdges(raw)
    }

    /** Rich selection bounds and handle anchors in WebView CSS px (call off the main thread). */
    fun selectionGeometry(): FoliateSelectionMenu.SelectionGeometry? {
        val raw = runCatching {
            runJs(method = "selectionGeometry", args = emptyList(), timeoutMs = EDGES_TIMEOUT_MS)
        }.getOrNull() ?: return null
        return FoliateSelectionMenu.parseSelectionGeometry(raw)
    }

    /**
     * Drag a selection edge to (x, y) in WebView CSS px, blocking until JS has
     * applied the range. Must be called from a background thread (IO).
     */
    fun extendSelectionSync(xCss: Float, yCss: Float, startEdge: Boolean): Boolean {
        if (!xCss.isFinite() || !yCss.isFinite()) return false
        val raw = runCatching {
            runJs(
                method = "extendSelection",
                args = listOf(
                    xCss.toString(),
                    yCss.toString(),
                    JSONObject.quote(if (startEdge) "start" else "end"),
                ),
                timeoutMs = EDGES_TIMEOUT_MS,
            )
        }.getOrNull() ?: return false
        return runCatching { JSONObject(raw).optBoolean("ok", false) }.getOrDefault(false)
    }

    /**
     * Drag a selection edge to (x, y) in WebView CSS px. Fire-and-forget:
     * the JS-side selectionchange re-reports the excerpt/cfi, and the caller
     * re-queries [selectionEdges] off that update.
     */
    fun extendSelection(xCss: Float, yCss: Float, startEdge: Boolean) {
        if (!xCss.isFinite() || !yCss.isFinite()) return
        runJsFireAndForget(
            method = "extendSelection",
            args = listOf(
                xCss.toString(),
                yCss.toString(),
                JSONObject.quote(if (startEdge) "start" else "end"),
            ),
        )
    }

    fun clearSelection() {
        runJsFireAndForget(method = "clearSelection", args = emptyList())
    }

    fun addHighlight(cfi: String, colorCss: String) {
        if (cfi.isBlank()) return
        runJs(
            method = "addHighlight",
            args = listOf(JSONObject.quote(cfi), JSONObject.quote(colorCss)),
        )
    }

    fun removeHighlight(cfi: String) {
        if (cfi.isBlank()) return
        runJs(method = "removeHighlight", args = listOf(JSONObject.quote(cfi)))
    }

    /**
     * Anchors every highlight and repairs the dead ones.
     *
     * Unlike [addHighlight] this call is awaited and its report is parsed: the
     * whole point is to learn which CFIs died and what they became, so the
     * caller can persist the repaired anchor. Returns null when the engine call
     * itself failed (no report; the caller keeps the old anchors untouched).
     */
    fun reAnchorHighlights(requests: List<HighlightAnchorRequest>): ReAnchorReport? {
        if (requests.isEmpty()) return null
        val arr = JSONArray()
        for (request in requests) {
            arr.put(
                JSONObject()
                    .put("cfi", request.cfi)
                    .put("text", request.text)
                    .put("color", request.colorCss)
            )
        }
        val raw = runCatching {
            runJs(
                method = "reAnchorHighlights",
                args = listOf(arr.toString()),
                timeoutMs = (requests.size * REANCHOR_MS_PER_ITEM)
                    .coerceIn(REANCHOR_MIN_TIMEOUT_MS, REANCHOR_MAX_TIMEOUT_MS),
            )
        }.getOrNull() ?: return null
        return HighlightReAnchor.parseReport(raw)
    }

    fun close() {
        runJsFireAndForget(method = "close", args = emptyList())
        webView.post { webView.destroy() }
    }

    private fun WebView.configure() {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mediaPlaybackRequiresUserGesture = false
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.textZoom = 100
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        isFocusable = true
        isFocusableInTouchMode = true
        // Consume the OS long-press callback ourselves: WebView's native long
        // press starts its own selection controller and, on move, native text
        // drag-and-drop — which is exactly what triggers OEM 中转站 / 传送门.
        // Our JS tracker (engine.mjs) draws selection instead.
        isLongClickable = true
        setOnLongClickListener { true }
    }

    private fun runJs(method: String, args: List<String>, timeoutMs: Long = JS_CALL_TIMEOUT_MS): String {
        val callId = java.util.UUID.randomUUID().toString()
        val argList = args.joinToString(",")
        val slot = PendingCall().also { pending[callId] = it }
        val quotedId = JSONObject.quote(callId)
        val script = "(function(){try{" +
            "var b=window.__koodoFoliate;" +
            "if(b&&typeof b.call==='function'){b.call($quotedId,${JSONObject.quote(method)},[$argList]);}" +
            "else if(window.__koodoFoliateHost&&window.__koodoFoliateHost.onResult){" +
            "window.__koodoFoliateHost.onResult($quotedId,'','engine bridge not ready');}}" +
            "catch(e){try{window.__koodoFoliateHost.onResult($quotedId,'',String(e&&e.message||e));}catch(_){}}})()"
        val posted = try {
            webView.post {
                try {
                    webView.evaluateJavascript(script, null)
                } catch (t: Throwable) {
                    completeError(callId, t.message ?: "evaluateJavascript failed")
                }
            }
        } catch (t: Throwable) {
            pending.remove(callId, slot)
            throw RuntimeException("Foliate WebView post failed", t)
        }
        if (!posted) {
            pending.remove(callId, slot)
            throw RuntimeException("Foliate WebView unavailable (already destroyed)")
        }
        if (!slot.latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
            pending.remove(callId, slot)
            if (slot.latch.count > 0L) {
                throw RuntimeException("Foliate engine JS call '$method' timed out")
            }
        }
        pending.remove(callId, slot)
        slot.error?.let { throw RuntimeException("Foliate engine: $it") }
        return slot.payload
    }

    private fun completeError(callId: String, message: String) {
        val slot = pending[callId] ?: return
        slot.error = message
        slot.latch.countDown()
    }

    /** Push rare-character slice @font-face CSS and family list into Foliate's renderer style pipeline. */
    fun applyRareFontCss(css: String, families: List<String>) {
        runJsFireAndForget("applyRareFontCss", listOf(JSONObject.quote(css), JSONArray(families).toString()))
    }

    private fun runJsFireAndForget(method: String, args: List<String>) {
        val callId = java.util.UUID.randomUUID().toString()
        val argList = args.joinToString(",")
        val script = "(function(){try{var b=window.__koodoFoliate;" +
            "if(b&&typeof b.call==='function'){b.call(${JSONObject.quote(callId)},${JSONObject.quote(method)},[$argList]);}}}catch(e){}})()"
        webView.post {
            runCatching { webView.evaluateJavascript(script, null) }
        }
    }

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
            if (name == "pullScrollState") {
                webView.paginatorAtScrollTop = runCatching {
                    JSONObject(if (payload.isBlank()) "{}" else payload).optBoolean("atTop", true)
                }.getOrDefault(true)
            }
            try {
                eventSink.onEvent(name, JSONObject(if (payload.isBlank()) "{}" else payload))
            } catch (e: Exception) {
                Log.w(TAG, "event $name parse failed: $payload", e)
            }
        }

        @JavascriptInterface
        fun onLog(level: String, message: String) {
            if ("error" == level) Log.w(TAG, message) else Log.i(TAG, message)
        }
    }

    interface EventSink {
        fun onEvent(name: String, payload: JSONObject)
        object NONE : EventSink {
            override fun onEvent(name: String, payload: JSONObject) = Unit
        }
    }

    private class PendingCall {
        val latch = CountDownLatch(1)
        var payload: String = ""
        var error: String? = null
    }

    companion object {
        private const val BOOTSTRAP_TIMEOUT_MS = 20_000L
        private const val JS_CALL_TIMEOUT_MS = 15_000L
        private const val OPEN_TIMEOUT_MS = 60_000L
        private const val SEARCH_TIMEOUT_MS = 30_000L
        // Handle-position polls during drag must feel instant; a slow frame
        // is better answered with the previous position than a 15s block.
        private const val EDGES_TIMEOUT_MS = 1_500L
        private const val REANCHOR_MS_PER_ITEM = 2_000L
        private const val REANCHOR_MIN_TIMEOUT_MS = 5_000L
        private const val REANCHOR_MAX_TIMEOUT_MS = 60_000L
        private const val BOOTSTRAP_PATH = "foliate/index.html"
        private const val TAG = "FoliateHostBridge"
    }
}
