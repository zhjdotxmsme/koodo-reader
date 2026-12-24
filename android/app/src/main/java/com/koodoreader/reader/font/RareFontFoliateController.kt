package com.koodoreader.reader.font

import android.content.Context
import android.graphics.Typeface
import com.koodoreader.engine.font.RareFontCssBuilder
import com.koodoreader.engine.font.RareFontSlice
import com.koodoreader.reader.epubhost.FoliateHostBridge
import com.koodoreader.reader.shell.FontManager
import com.koodoreader.reader.shell.ReaderAssetHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Coordinates rare-font slice downloads triggered by Foliate WebView chapter scans
 * and mounts downloaded slices into the WebView over loopback HTTP (`LocalAssetServer`).
 *
 * Data flow:
 *   WebView `rareGlyphs` event (`codePoints: Int[]`) -> [onFoliateEvent] (debounced)
 *     -> RareFontPackStore.ensureSlicesForCodePoints (Paint.hasGlyph diff + download)
 *     -> ReaderAssetHost.publishFont for active installed slices
 *     -> RareFontCssBuilder CSS (`@font-face` + exact `unicode-range`)
 *     -> FoliateHostBridge.applyRareFontCss (merges into userStylesheet & fontFallbackFamilies)
 */
class RareFontFoliateController(
    context: Context,
    private val assetHostProvider: () -> ReaderAssetHost,
) {
    private val appContext = context.applicationContext
    val store: RareFontPackStore = RareFontPackStore.get(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var pendingJob: Job? = null

    private val urlCache = LinkedHashMap<String, ReaderAssetHost.PublishedFont>()
    private var lastPushedFamilySignature: String = "<none>"

    fun onFoliateEvent(payload: JSONObject, bridgeProvider: () -> FoliateHostBridge?, fontKey: String?, immediate: Boolean = false) {
        val arr = payload.optJSONArray("codePoints")
        val cps = LinkedHashSet<Int>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val cp = arr.optInt(i, -1)
                if (cp in 0..0x10ffff) cps.add(cp)
            }
        }
        lastCodePoints = cps
        lastFontKey = fontKey.orEmpty()
        lastBridgeProvider = bridgeProvider
        scheduleRebuild(immediate = immediate)
    }

    private var lastCodePoints: Set<Int> = emptySet()
    private var lastFontKey: String = ""
    private var lastBridgeProvider: (() -> FoliateHostBridge?)? = null

    fun refreshNow() {
        scheduleRebuild(immediate = true, forceDownload = true)
    }

    private fun scheduleRebuild(immediate: Boolean, forceDownload: Boolean = false) {
        pendingJob?.cancel()
        pendingJob = scope.launch {
            if (!immediate) delay(250L)
            val bridge = lastBridgeProvider?.invoke()
            val st = store.state.value
            if (!st.enabled) {
                clearPublished()
                pushToWebView(bridge, "", emptyList())
                return@launch
            }
            if (lastCodePoints.isEmpty() && !forceDownload) return@launch

            val baseTypeface: Typeface? = withContext(Dispatchers.IO) {
                FontManager.typefaceFor(appContext, lastFontKey.ifBlank { null })
            }
            val active: List<RareFontSlice> = withContext(Dispatchers.IO) {
                store.ensureSlicesForCodePoints(
                    codePoints = lastCodePoints,
                    primaryTypeface = baseTypeface,
                    limit = 128, // CSS stack has no 64-family limit; browser lazy-loads by unicode-range.
                    forceAutoDownload = forceDownload,
                )
            }

            // Also include any already-installed slices for current text even when auto-download is off.
            val cssResult = withContext(Dispatchers.IO) {
                val host = assetHostProvider()
                if (!host.available) {
                    clearPublished()
                    return@withContext RareFontCssBuilder.build(emptyList(), emptyMap())
                }
                val wanted = active
                val wantedIds = wanted.map { it.id }.toSet()
                // Release URLs for slices no longer active so LocalAssetServer map stays bounded.
                val it = urlCache.entries.iterator()
                while (it.hasNext()) {
                    val e = it.next()
                    if (e.key !in wantedIds) {
                        host.releaseFontPath(e.value.virtualPath)
                        it.remove()
                    }
                }
                val urls = HashMap<String, String>()
                for (slice in wanted) {
                    val cached = urlCache[slice.id]
                    val pub = if (cached != null) cached else {
                        host.publishFont(store.sliceFile(slice), "kf_${slice.id}_${slice.sha256.take(8)}")?.also {
                            urlCache[slice.id] = it
                        }
                    }
                    if (pub != null) urls[slice.id] = pub.url
                }
                RareFontCssBuilder.build(wanted, urls)
            }

            val sig = cssResult.familyNames.joinToString(",")
            if (sig != lastPushedFamilySignature || forceDownload) {
                android.util.Log.i("RareFontPack", "Foliate push rare font families: ${cssResult.familyNames.size} active slices, installed=${store.state.value.installedCount}")
                lastPushedFamilySignature = sig
                pushToWebView(bridge, cssResult.css, cssResult.familyNames)
            }
        }
    }

    private fun pushToWebView(bridge: FoliateHostBridge?, css: String, families: List<String>) {
        bridge?.applyRareFontCss(css, families)
    }

    private fun clearPublished() {
        val host = assetHostProvider()
        for ((_, p) in urlCache) host.releaseFontPath(p.virtualPath)
        urlCache.clear()
    }

    fun close() {
        pendingJob?.cancel()
        clearPublished()
        scope.cancel()
    }
}
