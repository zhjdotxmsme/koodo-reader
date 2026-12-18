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

        // Fail fast on unloadable fonts: keep the catalog clean.
        if (typefaceForFile(dest) == null) {
            dest.delete()
            return null
        }

        val item = FontItem(id = key, label = name, value = key, type = ext)
        FontPrefs.get(context).addFont(item)
        return item
    }

    fun installedCustom(context: Context): List<FontItem> =
        FontPrefs.get(context).installed()

    fun deleteCustom(context: Context, key: String) {
        val dir = File(context.filesDir, NativeFontKeys.FONT_DIR)
        dir.listFiles()?.forEach { f -> if (f.nameWithoutExtension == key) f.delete() }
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
        return typefaceForFile(file)
    }

    /**
     * A real font file for [fontKey], whatever its origin:
     *
     *  - a bundled `res/font` resource is copied once into the font directory;
     *  - an imported font is already a file there;
     *  - a named system font (`/system/fonts/...`) is copied once too.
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
        dir.listFiles()?.firstOrNull { it.nameWithoutExtension == key }?.let { return it }
        val system = File("/system/fonts").listFiles()
            ?.firstOrNull { NativeFontKeys.normalizeFontName(it.name) == key }
            ?: return null
        val target = File(dir, "system-$key.${system.extension.ifEmpty { "ttf" }}")
        return runCatching {
            if (!target.isFile || target.length() == 0L) system.copyTo(target, overwrite = true)
            target
        }.getOrNull()
    }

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

    private fun typefaceForFile(file: File): Typeface? = synchronized(lru) {
        lru[file.absolutePath]
            ?: runCatching { Typeface.createFromFile(file) }.getOrNull()
                ?.also { lru[file.absolutePath] = it }
    }

    private val GENERIC_CSS = setOf("sans-serif", "serif", "monospace", "sans-serif-condensed")

    /**
     * Foliate `@font-face` + family name for bundled/custom fonts; null when
     * [fontKey] is blank or a CSS generic (handled by [ReadestViewSettings]).
     */
    fun foliateFontDeclaration(context: Context, fontKey: String?): FoliateFont? {
        val key = fontKey?.trim().orEmpty()
        if (key.isEmpty() || key.lowercase() in GENERIC_CSS) return null
        // Bundled and system fonts now resolve to files too, so the WebView
        // track honours every entry of the picker (it used to fall back to
        // serif for anything that was not an imported file).
        val file = fontFileFor(context, key) ?: return null
        val family = "koodo-${key.hashCode().and(0x7FFFFFFF)}"
        val quoted = "file://${file.absolutePath.replace("'", "\\'")}"
        val css = "@font-face{font-family:'$family';src:url('$quoted');}" +
            "body, p { font-family: '$family', serif !important; }"
        return FoliateFont(family, css)
    }

    data class FoliateFont(val family: String, val css: String)

    private fun displayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0) c.getString(idx) else null
        }
    }.getOrNull()
}
