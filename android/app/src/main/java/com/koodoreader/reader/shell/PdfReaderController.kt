package com.koodoreader.reader.shell

import com.koodoreader.reader.AppLog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.koodoreader.engine.pdf.OutlineResolver
import com.koodoreader.engine.pdf.PdfHostBridge
import com.koodoreader.engine.pdf.PdfSearchEngine
import com.koodoreader.engine.pdf.PdfSnapshotExporter
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Everything the native PDF reader screen (P3) shows.
 *
 * @property opening the document is being loaded (bootstrap + `getDocument`)
 * @property rendering a page raster is in flight
 * @property page 1-based current page
 * @property pageImage the rasterised page, drawn by Compose
 * @property outline flattened outline rows (see [OutlineResolver.flatten])
 * @property hits search results, in `(page, y, x)` order
 * @property hitIndex index into [hits]; -1 when there is no result
 * @property passwordRequired the document is encrypted and needs a password
 * @property passwordError the last password attempt was rejected
 * @property error fatal, user-visible failure (engine message)
 */
data class PdfReaderUiState(
    val opening: Boolean = true,
    val rendering: Boolean = false,
    val page: Int = 1,
    val pageCount: Int = 0,
    val zoom: Float = 1f,
    val pageImage: ImageBitmap? = null,
    val companionImage: ImageBitmap? = null,
    val outline: List<OutlineResolver.Row> = emptyList(),
    val outlineLoading: Boolean = false,
    val outlineLoaded: Boolean = false,
    val searching: Boolean = false,
    val searchQuery: String = "",
    val hits: List<PdfSearchEngine.Hit> = emptyList(),
    val hitIndex: Int = -1,
    val passwordRequired: Boolean = false,
    val passwordError: Boolean = false,
    val exporting: Boolean = false,
    val reflowHtml: String? = null,
    val pageWidthPt: Float = 612f,
    val pageHeightPt: Float = 792f,
    val error: String? = null,
) {
    val zoomPercent: Int get() = Math.round(zoom * 100)
}

/**
 * Drives [PdfHostBridge] for [NativePdfScreen].
 *
 * Why a hand-rolled state holder instead of a `ViewModel`: the bridge owns a
 * `WebView` (and therefore a `Context`), and the screen already gets its book
 * from [LibraryViewModel]. This class only translates bridge calls into Compose
 * state.
 *
 * Threading: every bridge call blocks on a JS round trip, so all of them run on
 * [Dispatchers.IO]; state is written back on the caller's (main) dispatcher.
 */
class PdfReaderController(
    private val bridge: PdfHostBridge,
    private val exporter: PdfSnapshotExporter,
    private val pdfFile: File,
    private val pdfUrl: String,
    private val cacheDir: File,
    private val scope: CoroutineScope,
    /**
     * Engine bring-up, run once before the first [PdfHostBridge.open]. The
     * bridge interface has no such call because a pure-JVM host has nothing to
     * boot; the Android host passes `PdfJsHostBridge::bootstrap`.
     */
    private val bootstrap: () -> Unit = {},
    private val engine: PdfSearchEngine = PdfSearchEngine(),
    private val decode: (ByteArray) -> ImageBitmap? = { bytes ->
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    },
) {

    var state by mutableStateOf(PdfReaderUiState())
        private set

    // Thumbnail previews live in a snapshot map so the strip recomposes as
    // each preview arrives without copying the whole UI state.
    private val thumbnailMap = mutableStateMapOf<Int, ImageBitmap>()

    val thumbnails: Map<Int, ImageBitmap> get() = thumbnailMap

    /** The engine page loads once per screen; retried only on failure. */
    private var bootstrapped = false

    /** Width in px the page is rendered against, from the layout. */
    private var viewportPx = 0

    /** Two-page spread: also rasterise page+1 into [PdfReaderUiState.companionImage]. */
    var spread: Boolean = false

    /** [ReaderPerformancePolicy.pdfRenderScale] — lowers raster width on lite tier. */
    var pdfRenderScale: Float = 1f

    /** Uniform crop inset on raster output (px). */
    var cropMarginPx: Int = 0

    /** Text reflow mode instead of bitmap paging. */
    var reflow: Boolean = false

    var reflowFontScale: Float = 1f

    private var renderJob: Job? = null

    // ── lifecycle ────────────────────────────────────────────────────────────

    /** Bootstrap the engine, open [pdfUrl] and render page 1. */
    fun open(password: String? = null) {
        state = state.copy(opening = true, passwordRequired = false, passwordError = false)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (!bootstrapped) {
                        bootstrap()
                        bootstrapped = true
                    }
                    bridge.open(pdfUrl, password)
                }
            }
            result.onSuccess { info ->
                state = state.copy(
                    opening = false,
                    pageCount = info.pageCount,
                    page = 1,
                    pageWidthPt = info.pageWidthPt,
                    pageHeightPt = info.pageHeightPt,
                    error = null,
                )
                loadOutline()
                requestRender(force = true)
            }.onFailure { e ->
                val message = e.message ?: e.toString()
                // pdf.js raises a password error for both "no password given"
                // and "incorrect password", so the host asks and retries.
                if (message.contains("password", ignoreCase = true)) {
                    state = state.copy(
                        opening = false,
                        passwordRequired = true,
                        passwordError = password != null,
                    )
                } else {
                    state = state.copy(opening = false, error = message)
                }
            }
        }
    }

    fun close() {
        renderJob?.cancel()
        pageCache.clear()
        thumbnailMap.clear()
        thumbnailInFlight.clear()
        runCatching { bridge.close() }
    }

    // ── paging / zoom ────────────────────────────────────────────────────────

    /** Report the layout width (px) the page is drawn into. */
    fun onViewportWidth(px: Int) {
        if (px <= 0 || px == viewportPx) return
        viewportPx = px
        requestRender()
    }

    fun goTo(page: Int) {
        if (state.pageCount <= 0) return
        val target = page.coerceIn(1, state.pageCount)
        if (target == state.page) return
        state = state.copy(page = target)
        requestRender()
    }

    fun nextPage() = goTo(state.page + if (spread) 2 else 1)

    fun previousPage() = goTo(state.page - if (spread) 2 else 1)

    fun zoomIn() = setZoom(state.zoom * ZOOM_STEP)

    fun zoomOut() = setZoom(state.zoom / ZOOM_STEP)

    private fun setZoom(zoom: Float) {
        val clamped = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        if (clamped == state.zoom) return
        state = state.copy(zoom = clamped)
        requestRender()
    }

    /** Rasterise the current page at `viewport × zoom`, or load reflow HTML. */
    fun requestRender(force: Boolean = false) {
        if (state.pageCount <= 0 || viewportPx <= 0) return
        if (reflow) {
            requestReflow(force)
            return
        }
        val page = state.page
        val scale = pdfRenderScale.coerceIn(0.5f, 1f)
        val target = (viewportPx * state.zoom * scale).toInt().coerceIn(MIN_RENDER_PX, MAX_RENDER_PX)
        val crop = cropMarginPx.coerceAtLeast(0)

        // Cache hit: the page was rendered at these exact settings before.
        val key = cacheKey(page, target, crop)
        val cached = pageCache[key]
        if (cached != null && (!force || page != renderedPage)) {
            renderedPage = page
            renderedWidth = target
            renderedCrop = crop
            state = state.copy(rendering = false, pageImage = cached)
            return
        }

        if (!force && page == renderedPage && target == renderedWidth && crop == renderedCrop) return
        renderedPage = page
        renderedWidth = target
        renderedCrop = crop
        state = state.copy(rendering = true, reflowHtml = null)
        renderJob?.cancel()
        renderJob = scope.launch {
            val (bitmap, companion) = withContext(Dispatchers.IO) {
                val left = runCatching { decode(bridge.renderPage(page, target, crop)) }.getOrNull()
                val right = if (spread && page < state.pageCount) {
                    runCatching { decode(bridge.renderPage(page + 1, target, crop)) }.getOrNull()
                } else {
                    null
                }
                left to right
            }
            // A newer page/zoom superseded this render while it was in flight.
            if (page != state.page || target != renderedWidth || crop != renderedCrop) {
                // Still cache it: the reader is likely to come back to this page.
                cachePut(page, target, crop, bitmap)
                if (companion != null) cachePut(page + 1, target, crop, companion)
                return@launch
            }
            cachePut(page, target, crop, bitmap)
            if (companion != null) cachePut(page + 1, target, crop, companion)
            state = state.copy(
                rendering = false,
                pageImage = bitmap ?: state.pageImage,
                companionImage = companion,
                error = if (bitmap == null) "render failed (page $page)" else state.error,
            )
        }
    }

    private fun requestReflow(force: Boolean = false) {
        val page = state.page
        val target = viewportPx.coerceIn(MIN_RENDER_PX, MAX_RENDER_PX)
        val fontScale = reflowFontScale.coerceIn(
            ReaderFeatureCodec.FONT_SCALE_MIN,
            ReaderFeatureCodec.FONT_SCALE_MAX,
        )
        if (!force && page == renderedPage && target == renderedWidth) return
        renderedPage = page
        renderedWidth = target
        renderedCrop = 0
        state = state.copy(rendering = true, pageImage = null, companionImage = null)
        renderJob?.cancel()
        renderJob = scope.launch {
            // The real failure reason used to be discarded here, leaving a
            // generic "reflow failed" toast. Keep the message and log it.
            val outcome = withContext(Dispatchers.IO) {
                runCatching { bridge.reflowHtml(page, target, fontScale) }
            }
            outcome.exceptionOrNull()?.let { throwable ->
                AppLog.w("PdfReflow", "reflow page $page failed: ${throwable.message}")
            }
            val html = outcome.getOrNull()
            if (page != state.page || target != renderedWidth) return@launch
            state = state.copy(
                rendering = false,
                reflowHtml = html,
                error = if (html == null) {
                    val reason = outcome.exceptionOrNull()?.message.orEmpty()
                    "reflow failed (page $page)" + if (reason.isBlank()) "" else ": $reason"
                } else {
                    state.error
                },
            )
        }
    }

    private var renderedPage = -1
    private var renderedWidth = -1
    private var renderedCrop = -1

    // ── page bitmap cache ───────────────────────────────────────────────────
    //
    // Turning back to a page used to re-render it from scratch (a full pdf.js
    // raster + decode). A small LRU keyed by (page, render width, crop) keeps
    // the last few pages: width and crop are part of the key, so a zoom or
    // margin change naturally misses and re-renders. The current page is NOT
    // in the cache (it lives in [PdfReaderUiState.pageImage]); entries are
    // filled as the reader walks pages forward and back.
    private val pageCache = object : LinkedHashMap<String, ImageBitmap>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>): Boolean =
            size > PAGE_CACHE_SIZE
    }

    private fun cacheKey(page: Int, width: Int, crop: Int) = "p$page-w$width-c$crop"

    /** Stores a finished page bitmap (both pages of a spread). */
    private fun cachePut(page: Int, width: Int, crop: Int, bitmap: ImageBitmap?) {
        if (bitmap != null) {
            pageCache[cacheKey(page, width, crop)] = bitmap
            while (pageCache.size > PAGE_CACHE_SIZE) {
                pageCache.remove(pageCache.keys.first())
            }
        }
    }

    // ── outline ──────────────────────────────────────────────────────────────

    fun loadOutline() {
        if (state.outlineLoading || state.outlineLoaded || state.pageCount <= 0) return
        state = state.copy(outlineLoading = true)
        scope.launch {
            val rows = withContext(Dispatchers.IO) {
                runCatching { OutlineResolver.flatten(OutlineResolver.resolve(bridge.outline())) }
                    .getOrDefault(emptyList())
            }
            state = state.copy(outlineLoading = false, outlineLoaded = true, outline = rows)
        }
    }

    /** Jump to an outline row: no-op for entries the engine could not resolve. */
    fun openOutlineRow(row: OutlineResolver.Row) {
        if (row.entry.pageNumber <= 0) return
        goTo(row.entry.pageNumber)
    }

    // ── search ───────────────────────────────────────────────────────────────

    fun search(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            state = state.copy(searchQuery = "", hits = emptyList(), hitIndex = -1)
            return
        }
        state = state.copy(searching = true, searchQuery = query)
        scope.launch {
            val hits = withContext(Dispatchers.IO) {
                runCatching { engine.parseHits(bridge.search(trimmed), trimmed) }
                    .getOrDefault(emptyList())
            }
            state = state.copy(
                searching = false,
                hits = hits,
                hitIndex = if (hits.isEmpty()) -1 else 0,
            )
            if (hits.isNotEmpty()) goTo(hits[0].pageNumber)
        }
    }

    /** Advance to the next/previous hit, wrapping (see [PdfSearchEngine.cycleTo]). */
    fun cycleHit(direction: Int) {
        if (state.hits.isEmpty()) return
        val index = engine.cycleTo(state.hits, state.hitIndex, direction)
        if (index < 0) return
        state = state.copy(hitIndex = index)
        goTo(state.hits[index].pageNumber)
    }

    /** Jump to a specific result row (the dialog's list). */
    fun jumpToHit(index: Int) {
        val hit = state.hits.getOrNull(index) ?: return
        state = state.copy(hitIndex = index)
        goTo(hit.pageNumber)
    }

    // ── page text + thumbnails ───────────────────────────────────────────────

    /**
     * Fetch the plain text of [page] (1-based) for copying / sharing.
     * Runs the bridge call off the main thread; [onReady] gets the text (empty
     * for a scanned / image-only page).
     */
    fun loadPageText(page: Int = state.page, onReady: (String) -> Unit) {
        if (state.pageCount <= 0) return
        val target = page.coerceIn(1, state.pageCount)
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching { bridge.pageText(target) }.getOrNull().orEmpty()
            }
            onReady(text)
        }
    }

    private val thumbnailInFlight = HashSet<Int>()

    /**
     * Load a small preview of [page] (1-based) for the thumbnail strip. Cached
     * after the first decode; a failure leaves the thumb missing (the strip
     * draws a placeholder) rather than surfacing an error.
     */
    fun loadThumbnail(page: Int, widthPx: Int = THUMBNAIL_WIDTH_PX) {
        if (state.pageCount <= 0 || page !in 1..state.pageCount) return
        if (thumbnailMap.containsKey(page) || !thumbnailInFlight.add(page)) return
        scope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                runCatching {
                    decode(bridge.thumbnail(page, widthPx))
                }.getOrNull()
            }
            thumbnailInFlight.remove(page)
            if (bitmap != null) thumbnailMap[page] = bitmap
        }
    }

    // ── snapshot export ──────────────────────────────────────────────────────

    /**
     * Rasterise the current page with the framework `PdfRenderer` (zero `.so`
     * cost; see [PdfSnapshotExporter]) into `cacheDir/pdf-shots/` and hand the
     * file to [onReady] so the screen can share it.
     */
    fun exportCurrentPage(onReady: (File) -> Unit) {
        if (state.exporting || state.pageCount <= 0) return
        val page = state.page
        state = state.copy(exporting = true)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val spec = PdfSnapshotExporter.Spec(targetWidthPx = EXPORT_WIDTH_PX)
                    val exported = exporter.export(pdfFile.path, page, spec)
                    val dir = File(cacheDir, SNAPSHOT_DIR)
                    if (!dir.isDirectory && !dir.mkdirs()) {
                        throw IllegalStateException("cannot create ${dir.path}")
                    }
                    val out = File(
                        dir,
                        ReaderFiles.snapshotName(
                            bookKey = pdfFile.nameWithoutExtension,
                            page = page,
                            extension = PdfSnapshotExporter.extension(spec.format),
                        ),
                    )
                    out.writeBytes(exported.data)
                    out
                }
            }
            state = state.copy(exporting = false)
            result.onSuccess(onReady).onFailure { e ->
                state = state.copy(error = e.message ?: e.toString())
            }
        }
    }

    fun dismissError() {
        state = state.copy(error = null)
    }

    /**
     * Rasterise [page] for OCR at a fixed, larger width than the on-screen pass.
     *
     * Runs on IO because it blocks on a pdf.js round trip; the caller (the OCR
     * pass) then hands the bitmap to `feature:ocr`. Returns null when the engine
     * refuses the page — the indexer counts it as a failed page rather than
     * aborting the pass.
     */
    suspend fun rasterForOcr(page: Int, widthPx: Int = PdfOcrController.RASTER_WIDTH_PX): Bitmap? =
        withContext(Dispatchers.IO) {
            runCatching {
                val bytes = bridge.renderPage(page, widthPx)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }.getOrNull()
        }

    companion object {
        const val SNAPSHOT_DIR = "pdf-shots"
        const val MIN_ZOOM = 0.5f
        const val MAX_ZOOM = 4f
        const val ZOOM_STEP = 1.25f

        /** Render bounds: below ~240 px text is unreadable, above ~3000 px the bridge payload hurts. */
        const val MIN_RENDER_PX = 240
        const val MAX_RENDER_PX = 3000

        /** Pages kept as rendered bitmaps (current + neighbours). */
        const val PAGE_CACHE_SIZE = 5

        /** Share exports are 2× the longest page side (print-quality without bloating the share). */
        const val EXPORT_WIDTH_PX = 2048

        /** Thumbnail strip preview width (px). */
        const val THUMBNAIL_WIDTH_PX = 120
    }
}
