package com.koodoreader.reader.reader

import com.koodoreader.engine.layout.PaginatorOptions
import com.koodoreader.engine.layout.TextMeasurer
import com.koodoreader.engine.layout.reader.ChapterLoader
import com.koodoreader.engine.layout.reader.NativeTextSession
import com.koodoreader.engine.layout.reader.PageRenderMode
import com.koodoreader.engine.layout.reader.PageRenderer
import com.koodoreader.engine.layout.reader.ReaderFrame
import com.koodoreader.engine.layout.reader.ReaderView
import com.koodoreader.engine.layout.reader.TextLocation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Native text reading coordinator: one chapter per layout pass via [NativeTextSession].
 *
 * ## Threading (P0 perf)
 *
 * Chapter load + pagination used to run inline on the composition thread —
 * opening a 50k-character chapter froze the frame for the whole layout. Now:
 *
 *  - [openAsync] runs `loader.load` + `NativeTextSession.openAt` on
 *    [Dispatchers.Default], serialized by a single layout job (a new request
 *    cancels the stale one — dragging the font slider cancels superseded
 *    layouts instead of queueing them);
 *  - the finished [ReaderView] is published on [readerViews] (a StateFlow the
 *    screen collects) from the main dispatcher;
 *  - [open] remains synchronous for tests and as a fallback path;
 *  - [goNext]/[goPrevious] stay synchronous for in-chapter turns (render is
 *    cheap) and only delegate to [openAsync] when the turn crosses a chapter.
 *
 * ## Layout cache (P1)
 *
 * Laid-out chapters are kept in a small LRU keyed by the full layout input
 * (chapter id + viewport + effective options incl. font scale), so a chapter
 * revisit and a prefetched neighbour open instantly. All inputs are in the
 * key, so no stale layout can be served.
 */
class TextReaderViewModel(
    val loader: ChapterLoader,
    @Suppress("unused")
    private val annotations: AnnotationStore,
    private val measurer: TextMeasurer,
    private var viewportWidthPx: Float = 400f,
    private var viewportHeightPx: Float = 700f,
    /** Publish dispatcher; tests inject [kotlinx.coroutines.Dispatchers.Unconfined]. */
    private val publishDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Main.immediate,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var layoutJob: Job? = null
    private var prefetchJob: Job? = null
    private val layoutMutex = Mutex()

    private var session: NativeTextSession? = null
    private var fontScaleInternal: Float = 1f
    private var layoutOptions: PaginatorOptions = PaginatorOptions()
    var renderMode: PageRenderMode = PageRenderMode.PAGED
        private set

    val fontScale: Float get() = fontScaleInternal

    val currentFrame: ReaderFrame?
        get() = session?.current

    var currentLocation: TextLocation = TextLocation("", 0)
        private set

    private val _readerViews = MutableStateFlow<ReaderView?>(null)

    /** The current viewport rendering; published from the main dispatcher. */
    val readerViews: StateFlow<ReaderView?> = _readerViews

    // ── layout cache ─────────────────────────────────────────────────────────

    private data class CacheKey(
        val chapterId: String,
        val widthPx: Int,
        val heightPx: Int,
        val options: PaginatorOptions, // already carries the scaled font size
        val disableAuthorCss: Boolean = false,
    )

    private val layoutCache = object : LinkedHashMap<CacheKey, NativeTextSession>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, NativeTextSession>): Boolean {
            return size > CACHE_SIZE
        }
    }

    fun setLayoutOptions(options: PaginatorOptions) {
        layoutOptions = options
    }

    private var disableAuthorCssInternal: Boolean = false

    /** Stores the author-CSS toggle; clears styled cache and relayouts current location if already open. */
    fun setDisableAuthorCss(enabled: Boolean) {
        if (disableAuthorCssInternal == enabled) return
        disableAuthorCssInternal = enabled
        layoutCache.clear()
        val cur = session?.current?.location ?: currentLocation
        if (cur.chapterId.isNotEmpty() && session != null) {
            openAsync(cur)
        }
    }

    /** Stores the viewport; relayout happens on the next [openAsync]/[open]. */
    fun setViewport(width: Float, height: Float) {
        if (width <= 0f || height <= 0f) return
        viewportWidthPx = width
        viewportHeightPx = height
    }

    fun setRenderMode(mode: PageRenderMode) {
        renderMode = mode
        publish()
    }

    /** Stores the font scale; relayout happens on the next [openAsync]/[open]. */
    fun setFontScale(scale: Float) {
        fontScaleInternal = scale
    }

    fun readerView(): ReaderView? {
        val frame = currentFrame ?: return null
        return PageRenderer.render(frame, renderMode)
    }

    // ── open ─────────────────────────────────────────────────────────────────

    /**
     * Opens [location] off the calling (main) thread. Supersedes any running
     * layout; the result is published on [readerViews] on the main dispatcher.
     */
    fun openAsync(location: TextLocation) {
        // An empty anchor (loader just resolved) lands on the first chapter,
        // mirroring what a fresh open does; never leaves the reader blank.
        val target = if (location.chapterId.isEmpty()) {
            loader.descriptors().firstOrNull()?.let { TextLocation(it.id, 0) } ?: return
        } else {
            location
        }
        layoutJob?.cancel()
        // Snapshot taken on the main thread; recycled into the cache inside
        // the layout lock so the cache stays single-(worker)-threaded.
        val previous = session
        layoutJob = scope.launch {
            val built = layoutMutex.withLock {
                previous?.let { recycleToCache(it) }
                cachedSession(target) ?: buildSession(target)
            }
            withContext(publishDispatcher) {
                adoptSession(built)
            }
        }
    }

    /** Synchronous open — tests and fallback paths. */
    fun open(location: TextLocation) {
        closeSession()
        adoptSession(buildSession(location))
    }

    // `layoutOptions` (from ReaderTypography.paginatorOptions) already carries the user's
    // fontScale inside settings.fontSize and is in physical px; multiplying fontScaleInternal
    // again double-scaled text on the ChapterLoader Canvas track.
    private fun effectiveOptions(): PaginatorOptions = layoutOptions

    private fun cacheKey(location: TextLocation) = CacheKey(
        location.chapterId,
        viewportWidthPx.toInt(),
        viewportHeightPx.toInt(),
        effectiveOptions(),
        disableAuthorCssInternal,
    )

    /** Cached session for [location], promoted to LRU-fresh, moved out of the cache. */
    private fun cachedSession(location: TextLocation): NativeTextSession? {
        val hit = layoutCache.remove(cacheKey(location))
        if (hit != null) {
            // Cache hit: the chapter is already laid out for these exact inputs.
            // Seek (derive the landing page) instead of re-paginating.
            hit.seek(location)
        }
        return hit
    }

    private fun buildSession(location: TextLocation): NativeTextSession {
        val session = NativeTextSession(loader, measurer, effectiveOptions(), disableAuthorCss = disableAuthorCssInternal)
        session.openAt(location, viewportWidthPx, viewportHeightPx)
        return session
    }

    /** Puts a superseded (still valid) session back into the LRU. */
    private fun recycleToCache(session: NativeTextSession) {
        val chapterId = session.current.chapterId
        if (chapterId.isEmpty()) return
        layoutCache[cacheKey(TextLocation(chapterId, 0))] = session
        trimCache()
    }

    private fun adoptSession(built: NativeTextSession) {
        closeSession()
        session = built
        publish()
    }

    private fun publish() {
        currentLocation = session?.current?.location ?: currentLocation
        _readerViews.value = readerView()
    }

    // ── navigation ───────────────────────────────────────────────────────────

    /**
     * Turns forward. In-chapter turns are synchronous; a chapter-boundary
     * turn hands over to [openAsync] (which hits the layout cache when the
     * chapter was prefetched). Returns true when a new chapter was opened.
     */
    fun goNext(): Boolean {
        val s = session ?: return false
        if (s.atChapterEnd && hasNextChapter()) {
            openAsync(TextLocation(nextChapterId(s.current.chapterId, +1), 0))
            return true
        }
        s.next()?.let { publish() }
        return false
    }

    /** Mirrors [goNext] backwards. Returns true when a new chapter was opened. */
    fun goPrevious(): Boolean {
        val s = session ?: return false
        if (s.atChapterStart && hasPreviousChapter()) {
            openAsync(TextLocation(nextChapterId(s.current.chapterId, -1), 0))
            return true
        }
        s.previous()?.let { publish() }
        return false
    }

    private fun nextChapterId(currentId: String, delta: Int): String {
        val descriptors = loader.descriptors()
        val index = descriptors.indexOfFirst { it.id == currentId }
        return descriptors.getOrNull(index + delta)?.id ?: currentId
    }

    fun hasNextChapter(): Boolean {
        val chapterId = currentFrame?.chapterId ?: return false
        val descriptors = loader.descriptors()
        val index = descriptors.indexOfFirst { it.id == chapterId }
        return index >= 0 && index + 1 < descriptors.size
    }

    fun hasPreviousChapter(): Boolean {
        val chapterId = currentFrame?.chapterId ?: return false
        return loader.descriptors().indexOfFirst { it.id == chapterId } > 0
    }

    /**
     * Lays out the neighbouring chapters into the cache in the background, so
     * a chapter-boundary turn opens instantly. Called by the screen when the
     * reader is idle-safe (after a layout was published).
     */
    fun prefetchNeighbors() {
        val chapterId = currentFrame?.chapterId ?: return
        prefetchJob?.cancel()
        prefetchJob = scope.launch {
            layoutMutex.withLock {
                for (delta in intArrayOf(1, -1)) {
                    val id = nextChapterId(chapterId, delta)
                    if (id == chapterId) continue
                    val key = cacheKey(TextLocation(id, 0))
                    if (layoutCache.containsKey(key)) continue
                    runCatching {
                        val session = NativeTextSession(loader, measurer, effectiveOptions(), disableAuthorCss = disableAuthorCssInternal)
                        session.openAt(TextLocation(id, 0), viewportWidthPx, viewportHeightPx)
                        layoutCache[key] = session
                        trimCache()
                    }
                }
            }
        }
    }

    private fun trimCache() {
        while (layoutCache.size > CACHE_SIZE) {
            val eldest = layoutCache.entries.first()
            layoutCache.remove(eldest.key)
        }
    }

    fun close() {
        layoutJob?.cancel()
        prefetchJob?.cancel()
        scope.cancel()
        closeSession()
        layoutCache.clear()
    }

    /** Suspends until the pending layout and prefetch jobs completed — test seam. */
    suspend fun awaitSettled() {
        layoutJob?.join()
        prefetchJob?.join()
    }

    private fun closeSession() {
        session?.close()
        session = null
    }

    private companion object {
        /** Chapters kept laid out (current + up to two neighbours). */
        const val CACHE_SIZE = 3
    }
}
