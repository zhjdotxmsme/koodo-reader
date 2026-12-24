package com.koodoreader.reader.font

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import com.koodoreader.engine.font.RareFontManifest
import com.koodoreader.engine.font.RareFontSlice
import com.koodoreader.engine.font.RarePackIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class RareFontState(
    val enabled: Boolean = true,
    val autoDownload: Boolean = true,
    val wifiOnly: Boolean = false,
    val baseUrl: String = RareFontPackStore.DEFAULT_RARE_BASE_URL,
    val packId: String = "",
    val manifestLoaded: Boolean = false,
    val installedCount: Int = 0,
    val totalSliceCount: Int = 0,
    val installedBytes: Long = 0L,
    val busy: Boolean = false,
    val progressDone: Int = 0,
    val progressTotal: Int = 0,
    val lastError: String? = null,
    val version: Long = 0L,
)

/**
 * On-demand rare-CJK slice downloader and local store.
 *
 * Disk layout: `<filesDir>/fonts/rare_packs/<packId>/manifest.json` and
 * `<filesDir>/fonts/rare_packs/<packId>/slices/<sliceId>.ttf`.
 * Every download is verified for byte length, SHA-256 and an SFNT magic header
 * before atomically renaming `*.part` into place. Corrupt downloads never touch
 * an existing good slice. Only loopback URLs (`127.0.0.1` / `localhost`) bypass
 * the Wi-Fi-only network gate (they are local USB/LAN tunnels with zero mobile data).
 */
class RareFontPackStore private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val manifestMutex = Mutex()
    private val downloadMutex = Mutex()

    @Volatile private var manifest: RareFontManifest? = null
    @Volatile private var packIndex: RarePackIndex? = null

    private val supportCache = HashMap<Int, Boolean>()
    private var supportTypefaceIdentity: Typeface? = null

    private val _state = MutableStateFlow(readPersistedState())
    val state: StateFlow<RareFontState> = _state.asStateFlow()

    init {
        // Clean orphaned `.part` files from cancelled runs and load cached manifest if present.
        appContext.filesDir?.let { _ ->
            Thread {
                runCatching {
                    val dir = rootDirFor(readPersistedPackId())
                    if (dir.isDirectory) {
                        dir.listFiles()?.forEach { if (it.name.endsWith(".part")) it.delete() }
                        val sDir = File(dir, "slices")
                        sDir.listFiles()?.forEach { if (it.name.endsWith(".part")) it.delete() }
                    }
                    val m = readCachedManifestFile()
                    if (m != null) setInMemoryManifest(m)
                }
            }.apply { isDaemon = true; name = "rare-font-init" }.start()
        }
    }

    private fun readPersistedPackId(): String = prefs.getString("pack_id", "") ?: ""

    private fun readPersistedState(): RareFontState = RareFontState(
        enabled = prefs.getBoolean("enabled", true),
        autoDownload = prefs.getBoolean("auto_download", true),
        wifiOnly = prefs.getBoolean("wifi_only", false),
        baseUrl = prefs.getString("base_url", DEFAULT_RARE_BASE_URL) ?: DEFAULT_RARE_BASE_URL,
        packId = readPersistedPackId(),
    )

    private fun emit(update: (RareFontState) -> RareFontState) {
        _state.value = update(_state.value).copy(version = _state.value.version + 1L)
    }

    private fun rootDirFor(packId: String): File {
        val safe = packId.ifBlank { "_unloaded" }.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        return File(File(appContext.filesDir, "fonts/rare_packs"), safe)
    }

    private fun packDir(): File {
        val pid = manifest?.packId ?: _state.value.packId
        return rootDirFor(pid)
    }

    fun sliceFile(slice: RareFontSlice): File = sliceFileIn(packDir(), slice)
    private fun sliceFileIn(dir: File, slice: RareFontSlice): File = File(File(dir, "slices"), "${slice.id}.${slice.fileExtension}")

    private fun readCachedManifestFile(): RareFontManifest? {
        val dir = rootDirFor(readPersistedPackId())
        val f = File(dir, "manifest.json")
        if (!f.isFile) return null
        return runCatching { RareFontManifest.fromJsonString(f.readText(Charsets.UTF_8)) }.getOrNull()
    }

    private fun setInMemoryManifest(m: RareFontManifest) {
        manifest = m
        packIndex = RarePackIndex(m)
        if (_state.value.packId != m.packId) {
            prefs.edit().putString("pack_id", m.packId).apply()
        }
        val (count, bytes) = installedStats(m)
        emit {
            it.copy(
                packId = m.packId,
                manifestLoaded = true,
                totalSliceCount = m.slices.size,
                installedCount = count,
                installedBytes = bytes,
                lastError = null,
            )
        }
    }

    fun currentManifest(): RareFontManifest? {
        manifest?.let { return it }
        val m = readCachedManifestFile()
        if (m != null) {
            setInMemoryManifest(m)
            return m
        }
        return null
    }

    private fun isSliceInstalled(slice: RareFontSlice, dir: File = packDir()): Boolean {
        val f = sliceFileIn(dir, slice)
        return f.isFile && f.length() == slice.bytes
    }

    private fun installedStats(m: RareFontManifest): Pair<Int, Long> {
        val dir = rootDirFor(m.packId)
        var count = 0
        var bytes = 0L
        for (s in m.slices) {
            if (isSliceInstalled(s, dir)) {
                count++
                bytes += s.bytes
            }
        }
        return Pair(count, bytes)
    }

    fun installedSliceIds(m: RareFontManifest? = null): Set<String> {
        val target = m ?: currentManifest() ?: return emptySet()
        val out = LinkedHashSet<String>()
        val dir = rootDirFor(target.packId)
        for (s in target.slices) if (isSliceInstalled(s, dir)) out.add(s.id)
        return out
    }

    fun installedSlices(): List<RareFontSlice> {
        val m = currentManifest() ?: return emptyList()
        val dir = rootDirFor(m.packId)
        return m.slices.filter { isSliceInstalled(it, dir) }
    }

    // ── Preferences ──────────────────────────────────────────────────────────

    fun setEnabled(value: Boolean) {
        prefs.edit().putBoolean("enabled", value).commit()
        emit { it.copy(enabled = value) }
    }

    fun setAutoDownload(value: Boolean) {
        prefs.edit().putBoolean("auto_download", value).commit()
        emit { it.copy(autoDownload = value) }
    }

    fun setWifiOnly(value: Boolean) {
        prefs.edit().putBoolean("wifi_only", value).commit()
        emit { it.copy(wifiOnly = value) }
    }

    fun setBaseUrl(url: String) {
        val cleaned = url.trim()
        prefs.edit().putString("base_url", cleaned).commit()
        emit { it.copy(baseUrl = cleaned, lastError = null) }
    }

    // ── Manifest fetch ───────────────────────────────────────────────────────

    suspend fun refreshManifest(baseUrl: String = _state.value.baseUrl): RareFontManifest =
        manifestMutex.withLock {
            val clean = normalizeBaseUrl(baseUrl)
            require(clean.startsWith("http://") || clean.startsWith("https://")) { "字库源地址必须以 http:// 或 https:// 开头" }
            emit { it.copy(busy = true, lastError = null) }
            try {
                val jsonBytes = httpGetBytes("$clean/manifest.json", MAX_MANIFEST_BYTES, timeoutMs = 15000)
                val m = RareFontManifest.fromJsonString(String(jsonBytes, Charsets.UTF_8))
                val dir = rootDirFor(m.packId)
                dir.mkdirs()
                val tmp = File(dir, "manifest.json.part")
                tmp.writeBytes(jsonBytes)
                if (!tmp.renameTo(File(dir, "manifest.json"))) {
                    File(dir, "manifest.json").writeBytes(jsonBytes)
                    tmp.delete()
                }
                // Persist active pack id and clean old .part leftovers; keep downloaded slices of same packId.
                prefs.edit().putString("pack_id", m.packId).apply()
                emit { it.copy(baseUrl = clean) }
                setInMemoryManifest(m)
                m
            } catch (e: Exception) {
                emit { it.copy(busy = false, lastError = e.message ?: e.javaClass.simpleName) }
                throw e
            } finally {
                emit { it.copy(busy = false) }
            }
        }

    suspend fun ensureManifest(): RareFontManifest? {
        currentManifest()?.let { return it }
        return runCatching { refreshManifest() }.getOrNull()
    }

    // ── Slice downloads ──────────────────────────────────────────────────────

    /**
     * Downloads given slice IDs from manifest into local store (skips already installed).
     * Returns number of slices newly installed. Throws on network/hash failure of a
     * requested slice, recording the error in [state] (UI shows non-intrusive status).
     */
    suspend fun downloadSlices(
        sliceIds: Collection<String>,
        onProgress: ((done: Int, total: Int) -> Unit)? = null,
    ): Int = downloadMutex.withLock {
        val m = currentManifest() ?: throw IOException("尚未获取字库分片清单，请先刷新清单")
        val clean = normalizeBaseUrl(_state.value.baseUrl)
        val byId = m.slices.associateBy { it.id }
        val dir = rootDirFor(m.packId)
        File(dir, "slices").mkdirs()

        val toFetch = sliceIds.distinct().filter { id ->
            val s = byId[id]
            s != null && !isSliceInstalled(s, dir)
        }
        if (toFetch.isEmpty()) {
            onProgress?.invoke(0, 0)
            return 0
        }

        val total = toFetch.size
        android.util.Log.i("RareFontPack", "downloadSlices start: $total slices from $clean (${toFetch.take(8).joinToString(",")}${if (toFetch.size > 8) "..." else ""})")
        emit { it.copy(busy = true, progressDone = 0, progressTotal = total, lastError = null) }
        var installed = 0
        try {
            val batches = toFetch.chunked(4)
            for ((batchIdx, batch) in batches.withIndex()) {
                currentCoroutineContext().ensureActive()
                coroutineScope {
                    batch.map { id ->
                        async(Dispatchers.IO) {
                            val slice = byId[id] ?: return@async 0L
                            if (isSliceInstalled(slice, dir)) return@async 0L
                            val url = "$clean/${slice.path}"
                            val maxB = (slice.bytes * 2 + 65536L).coerceAtMost(16L * 1024L * 1024L).toInt()
                            val bytes = httpGetBytes(url, maxB, timeoutMs = 30000)
                            verifySliceBytes(slice, bytes)
                            val target = sliceFileIn(dir, slice)
                            val tmp = File(target.parentFile, "${target.name}.part")
                            try {
                                tmp.writeBytes(bytes)
                                if (target.exists()) target.delete()
                                if (!tmp.renameTo(target)) {
                                    throw IOException("原子写入分片失败: ${slice.id}")
                                }
                            } finally {
                                if (tmp.exists()) tmp.delete()
                            }
                            slice.bytes
                        }
                    }.awaitAll()
                }
                installed = minOf(toFetch.size, installed + batch.size)
                onProgress?.invoke(installed, total)
                val (cntSoFar, btsSoFar) = installedStats(m)
                emit { it.copy(progressDone = installed, progressTotal = total, installedCount = cntSoFar, installedBytes = btsSoFar) }
            }
            val (cnt, bts) = installedStats(m)
            android.util.Log.i("RareFontPack", "downloadSlices done: installed=$installed totalInstalled=$cnt bytes=$bts")
            emit { it.copy(installedCount = cnt, installedBytes = bts, lastError = null) }
            return installed
        } finally {
            emit { it.copy(busy = false) }
        }
    }

    /**
     * Pre-downloads the entire slice set ("一键预下载全部") so the reader works fully offline afterwards.
     * Fetches manifest first if not cached yet.
     */
    suspend fun preloadAll(onProgress: ((done: Int, total: Int) -> Unit)? = null): Int {
        val m = currentManifest() ?: refreshManifest()
        return downloadSlices(m.slices.map { it.id }, onProgress)
    }

    suspend fun clearDownloaded() {
        downloadMutex.withLock {
            val dir = packDir()
            File(dir, "slices").listFiles()?.forEach { f ->
                if (f.name.endsWith(".ttf") || f.name.endsWith(".otf") || f.name.endsWith(".part")) f.delete()
            }
            val m = manifest
            val total = m?.slices?.size ?: _state.value.totalSliceCount
            emit { it.copy(installedCount = 0, installedBytes = 0L, progressDone = 0, progressTotal = 0, totalSliceCount = total, lastError = null) }
        }
    }

    // ── On-demand planning + active slice selection ──────────────────────────

    /**
     * Computes which slices should be mounted for [codePoints] right now (offline, no network),
     * prioritizing slices that cover more needed characters, restricted to locally installed slices.
     */
    fun activeInstalledSlicesForCodePoints(
        codePoints: Collection<Int>,
        primaryTypeface: Typeface? = null,
        limit: Int = 64,
        onlyNeededByBase: Boolean = false,
    ): List<RareFontSlice> {
        val idx = packIndex ?: return emptyList()
        val m = manifest ?: return emptyList()
        val installed = installedSliceIds(m)
        if (installed.isEmpty()) return emptyList()
        val counts = HashMap<String, Int>()
        val filter: (Int) -> Boolean = if (onlyNeededByBase) {
            { cp -> needsBaseFallback(cp, primaryTypeface) }
        } else {
            { _ -> true }
        }
        for (cp in codePoints) {
            if (!filter(cp)) continue
            val s = idx.sliceForCodePoint(cp) ?: continue
            if (s.id !in installed) continue
            counts[s.id] = (counts[s.id] ?: 0) + 1
        }
        val byId = m.slices.associateBy { it.id }
        return counts.entries
            .sortedByDescending { it.value }
            .mapNotNull { byId[it.key] }
            .take(limit.coerceAtLeast(1))
    }

    /**
     * Ensures slices needed for [codePoints] are available locally: skips characters already
     * drawable by [primaryTypeface]'s base fallback chain (`Paint.hasGlyph` checks the whole
     * FontCollection), downloads missing slices when enabled and network policy allows,
     * and returns the prioritized list of locally installed slices to mount for this text.
     */
    suspend fun ensureSlicesForCodePoints(
        codePoints: Collection<Int>,
        primaryTypeface: Typeface? = null,
        limit: Int = 64,
        forceAutoDownload: Boolean = false,
    ): List<RareFontSlice> {
        val st = _state.value
        if (!st.enabled || codePoints.isEmpty()) return emptyList()

        val m = ensureManifest() ?: return activeInstalledSlicesForCodePoints(codePoints, primaryTypeface, limit)
        val idx = packIndex ?: return emptyList()
        val installedNow = installedSliceIds(m)
        val missingSlices = idx.sliceIdsForCodePoints(
            codePoints,
            installedNow,
        ) { cp -> needsBaseFallback(cp, primaryTypeface) }

        if (missingSlices.isNotEmpty() && (st.autoDownload || forceAutoDownload)) {
            val allowedNetwork = isLoopbackUrl(st.baseUrl) || !st.wifiOnly || isUnmeteredNetwork()
            if (allowedNetwork) {
                runCatching { downloadSlices(missingSlices) }
            } else {
                emit { it.copy(lastError = "仅在 Wi-Fi 下自动下载生僻字分片（当前网络按流量计费）") }
            }
        }

        return activeInstalledSlicesForCodePoints(codePoints, primaryTypeface, limit, onlyNeededByBase = false)
    }

    /**
     * Tests whether base reader font chain can draw [cp] (`Paint.hasGlyph` with whole fallback chain).
     * Cached per code point for the current primary typeface object.
     */
    fun needsBaseFallback(cp: Int, primaryTypeface: Typeface?): Boolean {
        if (supportTypefaceIdentity !== primaryTypeface) {
            synchronized(supportCache) {
                supportCache.clear()
                supportTypefaceIdentity = primaryTypeface
            }
        }
        synchronized(supportCache) {
            supportCache[cp]?.let { return !it }
        }
        val ch = String(Character.toChars(cp))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        if (primaryTypeface != null) p.typeface = primaryTypeface
        val has = runCatching { p.hasGlyph(ch) }.getOrDefault(false)
        synchronized(supportCache) {
            if (supportCache.size > 8192) supportCache.clear()
            supportCache[cp] = has
        }
        return !has
    }

    private fun isUnmeteredNetwork(): Boolean {
        return try {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        } catch (_: Exception) {
            true
        }
    }

    private fun verifySliceBytes(slice: RareFontSlice, bytes: ByteArray) {
        if (bytes.size.toLong() != slice.bytes) {
            throw IOException("分片 ${slice.id} 大小不符（期望 ${slice.bytes}，实收 ${bytes.size}）")
        }
        if (bytes.size < 12) throw IOException("分片 ${slice.id} 内容过短，非有效字体文件")
        val tag = ((bytes[0].toInt() and 0xff) shl 24) or ((bytes[1].toInt() and 0xff) shl 16) or
            ((bytes[2].toInt() and 0xff) shl 8) or (bytes[3].toInt() and 0xff)
        val isSfnt = tag == 0x00010000 || tag == 0x4f54544f || tag == 0x74727565 // 1.0 / OTTO / true
        if (!isSfnt) throw IOException("分片 ${slice.id} 不是合法的 SFNT 字体文件")
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val hex = digest.joinToString("") { "%02x".format(it) }
        if (!hex.equals(slice.sha256, ignoreCase = true)) {
            throw IOException("分片 ${slice.id} SHA-256 校验失败")
        }
    }

    private fun httpGetBytes(urlString: String, maxBytes: Int, timeoutMs: Int): ByteArray {
        val conn = URL(urlString).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = timeoutMs.coerceAtMost(10000)
            conn.readTimeout = timeoutMs
            conn.requestMethod = "GET"
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("Accept-Encoding", "identity")
            conn.setRequestProperty("Connection", "close")
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                throw IOException("HTTP $code: $urlString")
            }
            val input = conn.inputStream
            input.use { stream ->
                val out = ByteArrayOutputStream(minOf(maxBytes, 256 * 1024))
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val n = stream.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) throw IOException("下载响应超过预期大小上限: $urlString")
                    out.write(buf, 0, n)
                }
                return out.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        const val DEFAULT_RARE_BASE_URL = "http://127.0.0.1:8765/"
        private const val PREFS_NAME = "rare_font_packs_prefs"
        private const val MAX_MANIFEST_BYTES = 32 * 1024 * 1024

        @Volatile private var singleton: RareFontPackStore? = null

        fun get(context: Context): RareFontPackStore =
            singleton ?: synchronized(this) {
                singleton ?: RareFontPackStore(context.applicationContext).also { singleton = it }
            }

        fun normalizeBaseUrl(raw: String): String = raw.trim().trimEnd('/')

        fun isLoopbackUrl(url: String): Boolean {
            val host = runCatching { URL(url).host }.getOrNull() ?: return false
            return host == "127.0.0.1" || host.equals("localhost", ignoreCase = true) || host == "::1"
        }
    }
}
