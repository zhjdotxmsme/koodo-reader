package com.koodoreader.core.designsystem

/**
 * P2-8 theme package: bundles the four linked resource families plus the
 * card/tab/shelf styling, dynamic effects, splash atlas and share template.
 *
 * Everything here is pure Kotlin (no `android.*`) so the format, codec,
 * reference counting and effects contracts are unit-tested on a plain JVM.
 * The host only has to persist/materialise the referenced files.
 */

/** Four resource families a theme package links together. */
data class ThemeResources(
    /** Application chrome colours. */
    val appTheme: ThemeSpec = ThemeSpec.DEFAULT_PRESET,
    /** Reader-page theme (colours + optional background image reference). */
    val readingTheme: ThemeSpec = ThemeSpec.DEFAULT_PRESET,
    /** Cover atlas id (a named set of cover placeholders). */
    val coverAtlas: String = "",
    /** Bottom-bar icon set id. */
    val bottomBarIcons: String = "",
)

/** Card shadow / border / blur, tab background, and the simulated bookshelf colour. */
data class ThemeDecor(
    val cardElevationDp: Float = 4f,
    val cardCornerRadiusDp: Float = 12f,
    val cardBorderWidthDp: Float = 0f,
    val cardBorderColor: String = "",
    val cardBlurDp: Float = 0f,
    val tabBackground: String = "",
    val bookshelfColor: String = "",
)

/** Dynamic visual effects the host can render over the page. */
enum class ThemeDynamicEffect(val wireValue: String) {
    NONE("none"),
    SNOW("snow"),
    RAIN("rain"),
    METEOR("meteor"),
    ;

    companion object {
        fun fromWire(value: String?): ThemeDynamicEffect =
            entries.firstOrNull { it.wireValue.equals(value?.trim(), ignoreCase = true) } ?: NONE
    }
}

/** Splash atlas: an image, a GIF, or a Lottie JSON animation. */
data class ThemeSplash(
    val kind: Kind = Kind.IMAGE,
    val assetId: String = "",
) {
    enum class Kind(val wireValue: String) {
        IMAGE("image"),
        GIF("gif"),
        LOTTIE("lottie"),
        ;

        companion object {
            fun fromWire(value: String?): Kind =
                entries.firstOrNull { it.wireValue.equals(value?.trim(), ignoreCase = true) } ?: IMAGE
        }
    }
}

/** Custom share template: an imported HTML template used to render a share image. */
data class ShareTemplate(
    val name: String = "",
    val html: String = "",
) {
    fun isUsable(): Boolean = html.isNotBlank()
}

/** The complete portable theme package. */
data class ThemePackage(
    val id: String,
    val name: String,
    val version: Int = 1,
    val resources: ThemeResources = ThemeResources(),
    val decor: ThemeDecor = ThemeDecor(),
    val effect: ThemeDynamicEffect = ThemeDynamicEffect.NONE,
    val splash: ThemeSplash = ThemeSplash(),
    val shareTemplate: ShareTemplate = ShareTemplate(),
    /** Background image asset ids referenced by this package (for ref counting). */
    val referencedBackgrounds: Set<String> = emptySet(),
) {
    init {
        require(id.isNotBlank()) { "theme package id must not be blank" }
        require(version > 0) { "theme package version must be > 0" }
    }

    /** All asset ids this package keeps alive (backgrounds + splash + cover atlas). */
    fun allAssetIds(): Set<String> = buildSet {
        addAll(referencedBackgrounds)
        if (splash.assetId.isNotBlank()) add(splash.assetId)
        if (resources.coverAtlas.isNotBlank()) add(resources.coverAtlas)
        resources.readingTheme.backgroundImage?.takeIf { it.isNotBlank() }?.let { add(it) }
    }
}

/**
 * Hand-written JSON codec — mirrors `AppearanceCodec`: no org.json (its stubs
 * throw in plain JVM tests) and no serialization plugin.
 */
object ThemePackageCodec {

    fun encode(pkg: ThemePackage): String = buildString {
        append('{')
        field("id", str(pkg.id)); comma()
        field("name", str(pkg.name)); comma()
        field("version", pkg.version.toString()); comma()
        field("resources", encodeResources(pkg.resources)); comma()
        field("decor", encodeDecor(pkg.decor)); comma()
        field("effect", str(pkg.effect.wireValue)); comma()
        field("splash", encodeSplash(pkg.splash)); comma()
        field("shareTemplate", encodeShare(pkg.shareTemplate)); comma()
        field("referencedBackgrounds", arr(pkg.referencedBackgrounds.sorted()))
        append('}')
    }

    private fun StringBuilder.field(k: String, v: String) { append('"').append(k).append("\":").append(v) }
    private fun StringBuilder.comma() { append(',') }

    fun decode(json: String): ThemePackage? {
        val obj = parseObject(json) ?: return null
        val id = obj["id"] as? String ?: return null
        val name = obj["name"] as? String ?: return null
        val version = (obj["version"] as? Number)?.toInt() ?: 1
        val resources = (obj["resources"] as? Map<*, *>)?.let { decodeResources(it) } ?: ThemeResources()
        val decor = (obj["decor"] as? Map<*, *>)?.let { decodeDecor(it) } ?: ThemeDecor()
        val effect = ThemeDynamicEffect.fromWire(obj["effect"] as? String)
        val splash = (obj["splash"] as? Map<*, *>)?.let { decodeSplash(it) } ?: ThemeSplash()
        val share = (obj["shareTemplate"] as? Map<*, *>)?.let { decodeShare(it) } ?: ShareTemplate()
        @Suppress("UNCHECKED_CAST")
        val backgrounds = (obj["referencedBackgrounds"] as? List<String>)?.toSet() ?: emptySet()
        return ThemePackage(id, name, version, resources, decor, effect, splash, share, backgrounds)
    }

    private fun encodeResources(r: ThemeResources): String = obj(
        "appTheme" to encodeTheme(r.appTheme),
        "readingTheme" to encodeTheme(r.readingTheme),
        "coverAtlas" to str(r.coverAtlas),
        "bottomBarIcons" to str(r.bottomBarIcons),
    )

    private fun decodeResources(m: Map<*, *>): ThemeResources = ThemeResources(
        appTheme = (m["appTheme"] as? Map<*, *>)?.let { decodeTheme(it) } ?: ThemeSpec.DEFAULT_PRESET,
        readingTheme = (m["readingTheme"] as? Map<*, *>)?.let { decodeTheme(it) } ?: ThemeSpec.DEFAULT_PRESET,
        coverAtlas = m["coverAtlas"] as? String ?: "",
        bottomBarIcons = m["bottomBarIcons"] as? String ?: "",
    )

    private fun encodeTheme(t: ThemeSpec): String = obj(
        "kind" to str(t.kind.name),
        "backgroundColor" to str(t.backgroundColor),
        "backgroundImage" to str(t.backgroundImage ?: ""),
        "foregroundColor" to str(t.foregroundColor),
        "name" to str(t.name),
    )

    private fun decodeTheme(m: Map<*, *>): ThemeSpec {
        val kind = runCatching { ThemeKind.valueOf(m["kind"] as? String ?: "DEFAULT") }
            .getOrDefault(ThemeKind.DEFAULT)
        return ThemeSpec(
            kind = kind,
            backgroundColor = m["backgroundColor"] as? String ?: ThemeSpec.DEFAULT_PRESET.backgroundColor,
            backgroundImage = (m["backgroundImage"] as? String)?.takeIf { it.isNotEmpty() },
            foregroundColor = m["foregroundColor"] as? String ?: ThemeSpec.DEFAULT_PRESET.foregroundColor,
            name = m["name"] as? String ?: "Custom",
        )
    }

    private fun encodeDecor(d: ThemeDecor): String = obj(
        "cardElevationDp" to d.cardElevationDp.toString(),
        "cardCornerRadiusDp" to d.cardCornerRadiusDp.toString(),
        "cardBorderWidthDp" to d.cardBorderWidthDp.toString(),
        "cardBorderColor" to str(d.cardBorderColor),
        "cardBlurDp" to d.cardBlurDp.toString(),
        "tabBackground" to str(d.tabBackground),
        "bookshelfColor" to str(d.bookshelfColor),
    )

    private fun floatOf(m: Map<*, *>, key: String, default: Float): Float = when (val v = m[key]) {
        is Number -> v.toFloat()
        is String -> v.toFloatOrNull() ?: default
        else -> default
    }

    private fun decodeDecor(m: Map<*, *>): ThemeDecor = ThemeDecor(
        cardElevationDp = floatOf(m, "cardElevationDp", 4f),
        cardCornerRadiusDp = floatOf(m, "cardCornerRadiusDp", 12f),
        cardBorderWidthDp = floatOf(m, "cardBorderWidthDp", 0f),
        cardBorderColor = m["cardBorderColor"] as? String ?: "",
        cardBlurDp = floatOf(m, "cardBlurDp", 0f),
        tabBackground = m["tabBackground"] as? String ?: "",
        bookshelfColor = m["bookshelfColor"] as? String ?: "",
    )

    private fun encodeSplash(s: ThemeSplash): String = obj(
        "kind" to str(s.kind.wireValue),
        "assetId" to str(s.assetId),
    )

    private fun decodeSplash(m: Map<*, *>): ThemeSplash = ThemeSplash(
        kind = ThemeSplash.Kind.fromWire(m["kind"] as? String),
        assetId = m["assetId"] as? String ?: "",
    )

    private fun encodeShare(s: ShareTemplate): String = obj(
        "name" to str(s.name),
        "html" to str(s.html),
    )

    private fun decodeShare(m: Map<*, *>): ShareTemplate = ShareTemplate(
        name = m["name"] as? String ?: "",
        html = m["html"] as? String ?: "",
    )

    // --- tiny JSON helpers ---------------------------------------------------

    private fun str(v: String): String = "\"" + v
        .replace("\\", "\\\\").replace("\"", "\\\"")
        .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t") + "\""

    private fun obj(vararg fields: Pair<String, String>): String =
        fields.joinToString(prefix = "{", postfix = "}") { (k, v) -> "\"$k\":$v" }
    private fun arr(values: List<String>): String = values.joinToString(prefix = "[", postfix = "]") { str(it) }

    /** Minimal recursive-descent parser for the object/array/string/number shapes we emit. */
    fun parseObject(json: String): Map<String, Any?>? = (Parser(json).parseValue() as? Map<*, *>)?.let {
        @Suppress("UNCHECKED_CAST") it as Map<String, Any?>
    }

    private class Parser(private val s: String) {
        private var i = 0
        fun parseValue(): Any? { skip(); return when (s.getOrNull(i)) {
            '{' -> parseObjectValue()
            '[' -> parseArray()
            '"' -> parseString()
            't' -> { i += 4; true }
            'f' -> { i += 5; false }
            'n' -> { i += 4; null }
            else -> parseNumber()
        } }
        private fun skip() { while (i < s.length && s[i].isWhitespace()) i++ }
        private fun parseObjectValue(): Map<String, Any?> {
            i++; val out = LinkedHashMap<String, Any?>()
            while (true) {
                skip(); if (s.getOrNull(i) == '}') { i++; break }
                val k = parseString() ?: break
                skip(); i++ // ':'
                out[k] = parseValue()
                skip(); if (s.getOrNull(i) == ',') { i++; continue }
                if (s.getOrNull(i) == '}') { i++; break }
                break
            }
            return out
        }
        private fun parseArray(): List<Any?> {
            i++; val out = ArrayList<Any?>()
            while (true) {
                skip(); if (s.getOrNull(i) == ']') { i++; break }
                out += parseValue()
                skip(); if (s.getOrNull(i) == ',') { i++; continue }
                if (s.getOrNull(i) == ']') { i++; break }
                break
            }
            return out
        }
        private fun parseString(): String? {
            if (s.getOrNull(i) != '"') return null
            i++; val out = StringBuilder()
            while (i < s.length) {
                val c = s[i++]
                if (c == '"') return out.toString()
                if (c == '\\' && i < s.length) {
                    when (val e = s[i++]) {
                        'n' -> out.append('\n'); 'r' -> out.append('\r'); 't' -> out.append('\t')
                        '"' -> out.append('"'); '\\' -> out.append('\\'); else -> out.append(e)
                    }
                } else out.append(c)
            }
            return out.toString()
        }
        private fun parseNumber(): Number? {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] == '-' || s[i] == '.' || s[i] == 'e' || s[i] == 'E')) i++
            return s.substring(start, i).toDoubleOrNull()
        }
    }
}

/**
 * Reference counting for background images, so deleting a theme can clean up
 * only assets no other package uses.
 */
class ThemeAssetReferenceCounter(packages: Collection<ThemePackage> = emptyList()) {
    private val counts = LinkedHashMap<String, Int>()

    init { packages.forEach { add(it) } }

    fun add(pkg: ThemePackage) {
        for (id in pkg.allAssetIds()) counts[id] = (counts[id] ?: 0) + 1
    }

    fun remove(pkg: ThemePackage): List<String> {
        val released = ArrayList<String>()
        for (id in pkg.allAssetIds()) {
            val next = (counts[id] ?: 0) - 1
            if (next <= 0) { counts.remove(id); released += id } else counts[id] = next
        }
        return released
    }

    fun count(id: String): Int = counts[id] ?: 0

    /**
     * Asset ids that [pkg] references but no other package does — safe to
     * delete when the package is removed with "clean unreferenced" enabled.
     */
    fun unreferencedByOthers(pkg: ThemePackage): List<String> =
        pkg.allAssetIds().filter { count(it) <= 1 }.sorted()
}

/** Import/export: applying a package switches all four resource families at once. */
object ThemePackageApplicator {
    data class Applied(val resources: ThemeResources, val decor: ThemeDecor, val effect: ThemeDynamicEffect, val splash: ThemeSplash)

    fun apply(pkg: ThemePackage): Applied = Applied(pkg.resources, pkg.decor, pkg.effect, pkg.splash)

    /** Export payload: the package JSON plus the list of assets to bundle. */
    data class ExportBundle(val json: String, val assetIds: List<String>)

    fun export(pkg: ThemePackage): ExportBundle =
        ExportBundle(ThemePackageCodec.encode(pkg), pkg.allAssetIds().sorted())
}

/** Share template → share image contract: host renders HTML to a bitmap. */
object ShareImageRenderer {
    /** Replaces `{{key}}` placeholders with supplied values (HTML-escaped). */
    fun render(template: ShareTemplate, values: Map<String, String>): String {
        var html = template.html
        for ((key, value) in values) {
            html = html.replace("{{$key}}", escapeHtml(value))
        }
        return html
    }

    private fun escapeHtml(v: String): String = v
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&#39;")
}
