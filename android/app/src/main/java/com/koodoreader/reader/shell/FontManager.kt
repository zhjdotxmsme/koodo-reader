package com.koodoreader.reader.shell

import android.content.Context
import android.graphics.Typeface
import android.graphics.fonts.SystemFonts
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.core.content.res.ResourcesCompat
import com.koodoreader.core.common.FontItem
import com.koodoreader.core.common.NativeFontKeys
import java.io.File
import java.text.Collator

/**
 * Native font foundation (P2 prep — no reader UI yet, see card t-muew0ia6):
 *  - system font enumeration (API 29+ SystemFonts; lower: /system/fonts listing
 *    + known generic families)
 *  - custom font import via SAF (ttf/otf → filesDir/fonts/<key>.<ext>)
 *  - Typeface LRU cache with graceful degradation (a bad font never crashes,
 *    never blocks opening a book)
 *  - desktop-parity metadata via [FontPrefs] (fontList / customFonts keys)
 */
object FontManager {

    data class SystemFontInfo(val key: String, val label: String)

    private val GENERIC_FAMILIES = linkedMapOf(
        "sans-serif" to "Sans",
        "serif" to "Serif",
        "monospace" to "Mono",
        "sans-serif-condensed" to "Sans condensed",
    )

    // ------------------------------------------------------ system fonts

    fun systemFonts(context: Context): List<SystemFontInfo> {
        if (Build.VERSION.SDK_INT >= 29) {
            val seen = HashSet<String>()
            val out = mutableListOf<SystemFontInfo>()
            SystemFonts.getAvailableFonts()
                .mapNotNull { it.file?.name }
                .forEach { name ->
                    val key = NativeFontKeys.normalizeFontName(name)
                    if (seen.add(key)) out.add(SystemFontInfo(key, name))
                }
            return out.sortedWith(compareBy(Collator.getInstance()) { it.label })
        }
        // Low-version fallback: generic families + /system/fonts filenames.
        val out = GENERIC_FAMILIES.map { (key, label) -> SystemFontInfo(key, label) }.toMutableList()
        File("/system/fonts").listFiles()
            ?.sortedBy { it.name }
            ?.forEach { f ->
                val key = NativeFontKeys.normalizeFontName(f.name)
                out.add(SystemFontInfo(key, f.name))
            }
        return out
    }

    // ------------------------------------------------------- custom fonts

    /**
     * Import a SAF-picked font (ttf/otf only — woff/woff2 stay on the
     * WebView track, ADR-005). Returns the FontItem, or null (invalid ext /
     * unreadable / not loadable — the file is deleted in the failure cases).
     */
    fun importFont(context: Context, uri: Uri): FontItem? {
        val name = displayName(context, uri) ?: return null
        val ext = NativeFontKeys.fontExtension(name)
        if (!NativeFontKeys.isValidImportExt(ext)) return null
        val key = NativeFontKeys.normalizeFontName(name)

        val dir = File(context.filesDir, NativeFontKeys.FONT_DIR)
        dir.mkdirs()
        val dest = File(dir, "$key.$ext")
        val copied = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { input.copyTo(it) }
            } ?: return null
        }
        if (copied.isFailure) {
            dest.delete()
            return null
        }

        // Evict stale cache entry when re-importing over an existing font file.
        synchronized(lru) { lru.remove(dest.absolutePath) }

        // Fail fast on unloadable fonts: keep the catalog clean.
        if (typefaceForFile(dest) == null) {
            dest.delete()
            return null
        }

        val item = FontItem(id = key, label = name, value = key, type = ext)
        // Clean up same-key font files saved under an older extension (e.g. Foo.ttf
        // when Foo.otf is imported) so lookups never pick a stale binary.
        for (stale in staleFontFilesForKey(dir.listFiles(), key, dest.name)) {
            runCatching {
                if (stale.delete()) {
                    synchronized(lru) {
                        lru.remove(stale.absolutePath)
                        lruMeta.remove(stale.absolutePath)
                    }
                }
            }
        }
        FontPrefs.get(context).addFont(item)
        return item
    }

    fun installedCustom(context: Context): List<FontItem> =
        FontPrefs.get(context).installed()

    fun deleteCustom(context: Context, key: String) {
        val dir = File(context.filesDir, NativeFontKeys.FONT_DIR)
        val deletedPaths = ArrayList<String>()
        dir.listFiles()?.forEach { f ->
            if (f.nameWithoutExtension == key) {
                deletedPaths.add(f.absolutePath)
                synchronized(lru) { lru.remove(f.absolutePath) }
                f.delete()
            }
        }
        val keyPrefix = File(dir, "$key.").absolutePath
        synchronized(lru) {
            val staleKeys = lru.keys.filter { path -> path in deletedPaths || path.startsWith(keyPrefix) }
            staleKeys.forEach { lru.remove(it) }
        }
        FontPrefs.get(context).removeFont(key)
    }

    // ----------------------------------------------------- typeface cache

    private val lru = object : LinkedHashMap<String, Typeface>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Typeface>?) =
            size > 32
    }

    /** Load a bundled/custom/system font by reader-settings key; null → caller uses default. */
    fun typefaceFor(context: Context, fontKey: String?): Typeface? {
        val key = fontKey?.trim().orEmpty()
        if (key.isEmpty()) return null
        if (key in GENERIC_CSS) return Typeface.create(key, Typeface.NORMAL)
        val file = fontFileFor(context, key) ?: return null
        return typefaceForFile(file, genericFallback = genericFallbackForKey(key))
    }

    private fun genericFallbackForKey(key: String): String = when {
        key == "bundled:lxgw_wenkai_lite" -> "serif"
        key == "bundled:inter" -> "sans-serif"
        else -> "serif"
    }

    /**
     * A real font file for [fontKey], whatever its origin:
     *
     *  - a bundled `res/font` resource is copied once into the font directory;
     *  - an imported font is already a file there;
     *  - a named system font (`/system/fonts/...`) is referenced in place (no 30MB TTC copy).
     *
     * Both consumers need a path rather than a resource id: `Typeface` can
     * load either, but the WebView's `@font-face` only accepts a URL, which is
     * why system and bundled fonts were silently ignored on the WebView track.
     */
    fun fontFileFor(context: Context, fontKey: String?): File? {
        val key = fontKey?.trim().orEmpty()
        if (key.isEmpty() || key in GENERIC_CSS) return null
        FontCatalog.byKey(key)?.let { bundled ->
            return copyResourceOnce(
                context,
                bundled.resId,
                "bundled-${key.removePrefix("bundled:")}.ttf",
            )
        }
        val dir = File(context.filesDir, NativeFontKeys.FONT_DIR).apply { mkdirs() }
        val candidates = dir.listFiles().orEmpty().filter { it.isFile && it.nameWithoutExtension == key }
        if (candidates.isNotEmpty()) {
            val preferredExt = runCatching { FontPrefs.get(context).extensionFor(key) }.getOrNull()
            pickCustomFontFile(candidates, preferredExt)?.let { return it }
        }
        val system = File("/system/fonts").listFiles()
            ?.firstOrNull { NativeFontKeys.normalizeFontName(it.name) == key }
            ?: return null
        return system
    }

    /** Pick custom font file matching recorded [preferredExt], else most recently modified candidate. */
    internal fun pickCustomFontFile(candidates: List<File>, preferredExt: String?): File? {
        val files = candidates.filter { it.isFile }
        if (files.isEmpty()) return null
        val ext = preferredExt?.trim()?.lowercase().orEmpty()
        if (ext.isNotEmpty()) {
            files.firstOrNull { it.extension.lowercase() == ext }?.let { return it }
        }
        return files.sortedByDescending { it.lastModified() }.firstOrNull()
    }

    /** Existing font files for [key] that do not match the newly written [keepFileName]. */
    internal fun staleFontFilesForKey(files: Array<File>?, key: String, keepFileName: String): List<File> =
        files.orEmpty().filter { it.isFile && it.nameWithoutExtension == key && it.name != keepFileName }

    /** Copy a res/font resource to [name] once; null when it cannot be read. */
    private fun copyResourceOnce(context: Context, resId: Int, name: String): File? {
        val dir = File(context.filesDir, NativeFontKeys.FONT_DIR).apply { mkdirs() }
        val target = File(dir, name)
        if (target.isFile && target.length() > 0L) return target
        return runCatching {
            context.resources.openRawResource(resId).use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            target
        }.getOrElse {
            target.delete()
            null
        }
    }

    // Keyed by absolutePath so existing cache-eviction call sites (`lru.remove(path)`)
    // keep working; sidecar metadata verifies size/mtime/role so stale files rebuild.
    private val lruMeta = HashMap<String, Triple<Long, Long, String>>()

    private fun typefaceForFile(file: File, ttcIndex: Int = 0, genericFallback: String = "serif"): Typeface? = synchronized(lru) {
        val key = file.absolutePath
        val sig = Triple(file.length(), file.lastModified(), "$ttcIndex|$genericFallback")
        val cached = lru[key]
        if (cached != null && lruMeta[key] == sig) return cached
        val built = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                Typeface.Builder(file)
                    .setTtcIndex(ttcIndex)
                    .setFallback(genericFallback)
                    .build()
            } else {
                Typeface.createFromFile(file)
            }
        }.getOrNull() ?: runCatching { Typeface.createFromFile(file) }.getOrNull()
        if (built != null) {
            lru[key] = built
            lruMeta[key] = sig
        }
        built
    }

    private val GENERIC_CSS = setOf("sans-serif", "serif", "monospace", "sans-serif-condensed")

    /**
     * Foliate `@font-face` + family name for bundled/custom fonts; null when
     * [fontKey] is blank or a CSS generic (handled by [ReadestViewSettings]).
     */
    fun foliateFontDeclaration(
        context: Context,
        fontKey: String?,
        assetHost: ReaderAssetHost? = null,
        isFixedLayout: Boolean = false,
    ): FoliateFont? {
        val key = fontKey?.trim().orEmpty()
        if (key.isEmpty() || key.lowercase() in GENERIC_CSS) return null
        if (assetHost == null || !assetHost.available) return null
        val file = fontFileFor(context, key) ?: return null
        // CSS @font-face cannot consume TrueType Collection (.ttc) containers directly.
        if (file.extension.equals("ttc", ignoreCase = true)) return null
        val uniqueId = key.hashCode().toUInt().toString(16)
        val published = assetHost.publishFont(file, uniqueId) ?: return null
        val family = "koodo_font_$uniqueId"
        val fontFace = buildFontFaceCss(family, published.url, file.extension)
        val vars = ":root{--koodo-user-font:'$family';}"
        val overrideRule = if (isFixedLayout) "" else {
            "body,body p,body h1,body h2,body h3,body h4,body h5,body h6,body blockquote," +
                "body li,body td,body th,body div:not([class*=\"icon\"]):not(.iconfont)," +
                "body span:not([class*=\"icon\"]):not(.iconfont):not([class*=\"Icon\"])" +
                "{font-family:'$family',\"Noto Serif CJK SC\",\"Noto Sans CJK SC\",serif !important;}"
        }
        return FoliateFont(family, fontFace + vars + overrideRule, published.virtualPath)
    }

    internal fun buildFontFaceCss(family: String, url: String, ext: String): String {
        val format = if (ext.equals("otf", ignoreCase = true)) "opentype" else "truetype"
        return "@font-face{font-family:'$family';src:url('$url') format('$format');" +
            "font-weight:400;font-style:normal;font-display:block;}"
    }

    data class FoliateFont(val family: String, val css: String, val virtualPath: String? = null)

    private fun displayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0) c.getString(idx) else null
        }
    }.getOrNull()
}
