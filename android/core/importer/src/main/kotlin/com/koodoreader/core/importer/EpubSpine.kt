package com.koodoreader.core.importer

import com.koodoreader.core.archive.ZipArchive
import com.koodoreader.core.archive.ZipArchives
import java.io.File

/**
 * EPUB spine / chapter extraction (EPUB native reader, step ①).
 *
 * `EpubBook` only surfaces metadata + cover (the P1 import needs); the native
 * READER needs the actual reading order: OPF manifest + spine, so each chapter
 * can be flattened (D0 `HtmlFlattener`) and paginated (`engine/layout`).
 *
 * The parsed package is exposed as a whole:
 *  - [manifest] — every resource the OPF declares (id, zip-absolute href,
 *    media type, `properties` tokens), which is what the style/font layers
 *    (module ⑤) and the TOC resolver look up;
 *  - [metadata] — `dc:title` / `dc:creator` / …;
 *  - [chapters] — the linear reading order.
 *
 * Lifecycle: [open] holds ONE ZipArchive for the whole reading session
 * (R1 facade) — [readChapter] / [readResource] reuse it; [close] when the
 * book screen goes away.
 *
 * CFI note (ADR-002): chapter identity for CFI is the spine order + the
 * (idref-based) element index inside the chapter — both come from the OPF,
 * which is why this class resolves spine order from the OPF and never from
 * the zip's physical entry order.
 */
class EpubSpine private constructor(
    val file: File,
    private val archive: ZipArchive,
    /** The OPF package document's path inside the zip (forward slashes). */
    val opfHref: String,
    /** The reading order, linearized exactly as the OPF `spine` declares. */
    val items: List<SpineItem>,
    /** Every OPF manifest item, in manifest order, with zip-absolute hrefs. */
    val manifest: List<ManifestItem>,
    /** OPF `dc:*` metadata. */
    val metadata: EpubMetadata,
    /**
     * The `rendition:layout` property (`pre-paginated` / `reflowable`), or
     * null when the package does not declare one.
     */
    val renditionLayout: String?,
) : AutoCloseable {

    /** One readable chapter of the spine. [href] is absolute inside the zip. */
    data class SpineItem(
        val index: Int,
        val idref: String,
        val href: String,
        val mediaType: String,
        val isLinear: Boolean,
    )

    /**
     * One OPF manifest resource. [href] is zip-absolute (the same key space as
     * [SpineItem.href]), so a manifest item can be matched to a spine item
     * directly.
     */
    data class ManifestItem(
        val id: String,
        val href: String,
        val mediaType: String,
        val properties: Set<String> = emptySet(),
    )

    /** Chapters, in reading order (linear="no" items are skipped, per spec). */
    val chapters: List<SpineItem> = items.filter { it.isLinear }

    /** True for fixed-layout (`pre-paginated`) books: picture books / comics. */
    val isFixedLayout: Boolean
        get() = renditionLayout.equals("pre-paginated", ignoreCase = true)

    /** The manifest item with `properties="nav"` (EPUB3 navigation document). */
    val navItem: ManifestItem?
        get() = manifest.firstOrNull { "nav" in it.properties }

    /** The NCX manifest item (`application/x-dtbncx+xml`), if any. */
    val ncxItem: ManifestItem?
        get() = manifest.firstOrNull { it.mediaType.equals("application/x-dtbncx+xml", ignoreCase = true) }

    /** Decode an entry's bytes as container XML (BOM / prolog charset aware). */
    fun readChapter(index: Int): String? =
        chapters.getOrNull(index)?.let { readEntryText(it.href) }

    /**
     * Raw bytes of a resource. [href] may be OPF-relative (`images/cover.png`,
     * as written in the manifest) or zip-absolute (`OEBPS/images/cover.png`)
     * — both resolve when a matching entry exists.
     */
    fun readResource(href: String): ByteArray? {
        archive.entry(href)?.let { return archive.readBytes(it.name) }
        val resolved = resolve(href)
        if (resolved != href) {
            archive.entry(resolved)?.let { return archive.readBytes(it.name) }
        }
        return null
    }

    /** A resource decoded as XML (chapters, the OPF) — see [decodeXml]. */
    fun readTextResource(href: String): String? = readResource(href)?.let(EpubSpine::decodeXml)

    /** Resolve [href] (as written in the OPF/chapter) against the OPF directory. */
    fun resolve(href: String): String = normalizePath(
        EpubBook.resolvePath(opfHref, decodeHref(href)),
    )

    /**
     * Resolve a reference written inside [documentHref] (e.g. a TOC entry in
     * `OEBPS/toc.xhtml`: `text/ch1.xhtml#sec2`, or `../Text/part1.xhtml`).
     *
     * Returns the zip-absolute path (fragment and query stripped, percent
     * escapes decoded), or null for an external URL, a blank reference, or a
     * path that escapes the package root. A fragment-only reference resolves
     * to [documentHref] itself.
     */
    fun resolveRelative(documentHref: String, href: String): String? {
        val raw = href.trim()
        if (raw.isEmpty()) return null
        // External schemes (http:, https:, mailto:, data:, …) are not package
        // paths. A Windows drive-like `C:` is not a valid EPUB href either.
        if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(raw)) return null
        val withoutFragment = raw.substringBefore('#').substringBefore('?').trim()
        val decoded = decodeHref(withoutFragment)
        if (decoded.isEmpty()) return normalizePath(documentHref)
        if (decoded.startsWith("//")) return null
        val baseDir = documentHref.substringBeforeLast('/', "")
        val combined = if (decoded.startsWith("/")) {
            decoded.removePrefix("/")
        } else if (baseDir.isEmpty()) {
            decoded
        } else {
            "$baseDir/$decoded"
        }
        val segments = ArrayList<String>()
        for (seg in combined.split('/')) {
            when (seg) {
                "", "." -> Unit
                ".." -> if (segments.isEmpty()) return null else segments.removeAt(segments.lastIndex)
                else -> segments.add(seg)
            }
        }
        return normalizePath(segments.joinToString("/"))
    }

    override fun close() {
        archive.close()
    }

    private fun readEntryText(href: String): String? =
        archive.entry(href)?.let { archive.readBytes(it.name)?.let(EpubSpine::decodeXml) }

    companion object {

        /** Opens [file] and parses container.xml → OPF → manifest/spine. */
        fun open(file: File): EpubSpine {
            if (!file.isFile) {
                throw IllegalArgumentException("EPUB file not found: ${file.path}")
            }
            val archive = try {
                ZipArchives.open(file)
            } catch (e: com.koodoreader.core.archive.ArchiveException) {
                throw IllegalArgumentException("not a readable EPUB zip: ${file.path}", e)
            }
            return try {
                fromArchive(archive, file)
            } catch (t: Throwable) {
                archive.close()
                throw t
            }
        }

        private fun fromArchive(archive: ZipArchive, file: File): EpubSpine {
            val container = archive.entry("META-INF/container.xml")
                ?.let { archive.readBytes(it.name)?.let(EpubSpine::decodeXml) }
            val opfHref = container
                ?.let { firstAttribute(it, "rootfile", "full-path") }
                ?.takeIf { it.isNotEmpty() }
                // Desktop-tolerant fallback: first .opf entry in the archive.
                ?: archive.names().firstOrNull { it.endsWith(".opf", ignoreCase = true) }
                ?: throw IllegalArgumentException(
                    "EPUB without an OPF package document: ${file.path}",
                )

            val opfRaw = archive.entry(opfHref)
                ?.let { archive.readBytes(it.name)?.let(EpubSpine::decodeXml) }
                ?: throw IllegalArgumentException("OPF entry unreadable: $opfHref")
            // Commented-out markup must not become a manifest item / spine item.
            val opfXml = stripXmlComments(opfRaw)

            // manifest: id → (href, media-type, properties). `\b` keeps
            // `<itemref` from matching `<item`; the match spans the WHOLE
            // opening tag so tagAttrs sees the attributes.
            data class ManifestEntry(
                val id: String,
                val href: String,
                val mediaType: String,
                val properties: String?,
            )
            val manifestById = LinkedHashMap<String, ManifestEntry>()
            val manifest = ArrayList<ManifestItem>()
            for (m in Regex("""<item\b[^>]*>""").findAll(opfXml)) {
                val attrs = tagAttrs(m.value)
                val id = attrs["id"] ?: continue
                val href = attrs["href"] ?: continue
                val mediaType = attrs["media-type"] ?: ""
                val properties = attrs["properties"]
                val entry = ManifestEntry(id, href, mediaType, properties)
                manifestById[id] = entry
                manifest.add(
                    ManifestItem(
                        id = id,
                        href = normalizePath(EpubBook.resolvePath(opfHref, decodeHref(href))),
                        mediaType = mediaType,
                        properties = properties
                            ?.lowercase()
                            ?.split(Regex("\\s+"))
                            ?.filter { it.isNotEmpty() }
                            ?.toSet()
                            ?: emptySet(),
                    ),
                )
            }

            // spine: linear reading order (linear="no" entries skipped — they
            // are supplementary, the reading flow never lands on them).
            val spineStart = Regex("""<spine(?=[\s/>])""").find(opfXml)
                ?: throw IllegalArgumentException("OPF without a <spine>: $opfHref")
            val spineBlock = spineBlockOf(opfXml, spineStart.range.first)
            val items = ArrayList<SpineItem>()
            var order = 0
            for (m in Regex("""<itemref\b[^>]*>""").findAll(spineBlock)) {
                val attrs = tagAttrs(m.value)
                val idref = attrs["idref"] ?: continue
                val entry = manifestById[idref] ?: continue // dangling idref: skip
                val linear = attrs["linear"]?.lowercase() != "no"
                val href = normalizePath(
                    EpubBook.resolvePath(opfHref, decodeHref(entry.href)),
                )
                items.add(
                    SpineItem(
                        index = order++,
                        idref = idref,
                        href = href,
                        mediaType = entry.mediaType,
                        isLinear = linear,
                    ),
                )
            }
            if (items.isEmpty()) {
                throw IllegalArgumentException("EPUB spine has no readable items: ${file.path}")
            }
            return EpubSpine(
                file = file,
                archive = archive,
                opfHref = opfHref,
                items = items,
                manifest = manifest,
                metadata = EpubBook.metadataOf(opfXml),
                renditionLayout = renditionLayoutOf(opfXml),
            )
        }

        /**
         * The `rendition:layout` package property. EPUB3 puts it in a
         * `<meta property="rendition:layout">pre-paginated</meta>` element;
         * legacy tooling emits `<meta name="rendition:layout" content="…"/>`.
         */
        private fun renditionLayoutOf(opfXml: String): String? {
            Regex(
                """<meta\b[^>]*property\s*=\s*["']rendition:layout["'][^>]*>\s*([^<]+?)\s*</meta>""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
            ).find(opfXml)?.let { return it.groupValues[1].trim().lowercase() }
            Regex("""<meta\b[^>]*name\s*=\s*["']rendition:layout["'][^>]*>""", RegexOption.IGNORE_CASE)
                .find(opfXml)?.let { m ->
                    tagAttrs(m.value)["content"]?.trim()?.takeIf { it.isNotEmpty() }
                        ?.let { return it.lowercase() }
                }
            return null
        }

        private fun stripXmlComments(xml: String): String =
            xml.replace(Regex("(?s)<!--.*?-->"), "")

        /**
         * The `<spine>…</spine>` block: from the opening tag to the FIRST
         * closing `</spine>` (a self-closing `<spine/>` yields an empty block,
         * which the empty-items guard reports).
         */
        private fun spineBlockOf(opfXml: String, from: Int): String {
            val openEnd = opfXml.indexOf('>', from)
            if (openEnd < 0) return ""
            if (opfXml[openEnd - 1] == '/') return "" // <spine/> — nothing inside
            val end = opfXml.indexOf("</spine>", openEnd, ignoreCase = true)
            return if (end < 0) opfXml.substring(openEnd + 1) else opfXml.substring(openEnd + 1, end)
        }

        /** Attributes of one tag string (`<item …>`), both quote styles, order-free. */
        private fun tagAttrs(tag: String): Map<String, String> {
            val attrs = HashMap<String, String>()
            for (m in Regex("""([a-zA-Z_:][\w:.-]*)\s*=\s*("([^"]*)"|'([^']*)')""").findAll(tag)) {
                val value = m.groupValues[3].ifEmpty { m.groupValues[4] }
                attrs.putIfAbsent(m.groupValues[1].lowercase(), value)
            }
            return attrs
        }

        private fun firstAttribute(xml: String, tag: String, attrName: String): String? {
            val m = Regex("""<$tag(?=[\s/>])""").find(xml) ?: return null
            val end = xml.indexOf('>', m.range.first)
            if (end < 0) return null
            return tagAttrs(xml.substring(m.range.first, end + 1))[attrName]
        }

        /**
         * Decode a container XML document, honouring the encodings the XML
         * spec lets it declare:
         *
         *  - a BOM decides first (UTF-8 / UTF-16BE / UTF-16LE);
         *  - otherwise the `<?xml … encoding="…"?>` prolog — the case real
         *    legacy books hit (`gb2312`, `big5`, `iso-8859-1`), which a
         *    blanket UTF-8 decode turns into mojibake;
         *  - no BOM and no prolog, or an unknown charset name: UTF-8, the
         *    EPUB default (an undeclared XML document must be UTF-8).
         */
        internal fun decodeXml(bytes: ByteArray): String {
            if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
                return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
            }
            if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
                return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
            }
            if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
                return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
            }
            prologCharset(bytes)?.let { return String(bytes, it) }
            return String(bytes, Charsets.UTF_8)
        }

        /** The `encoding` pseudo-attribute of the XML prolog, as a [java.nio.charset.Charset]. */
        private fun prologCharset(bytes: ByteArray): java.nio.charset.Charset? {
            val head = String(bytes, 0, minOf(bytes.size, 128), Charsets.US_ASCII)
            val match = Regex("""encoding\s*=\s*["']([\w.-]+)["']""", RegexOption.IGNORE_CASE).find(head)
                ?: return null
            return runCatching { java.nio.charset.Charset.forName(match.groupValues[1]) }.getOrNull()
        }

        /**
         * EPUB hrefs are percent-encoded IRIs; decode %XX so the resolved
         * path matches the actual zip entry name. Decoding is byte-oriented
         * and re-assembles multi-byte UTF-8 sequences (中文文件名)；`+` is NOT
         * a space here (that's form encoding, not IRI percent-encoding).
         */
        internal fun decodeHref(href: String): String {
            if (!href.contains('%')) return href
            val bytes = ByteArray(href.length)
            var n = 0
            var i = 0
            while (i < href.length) {
                val c = href[i]
                if (c == '%' && i + 2 < href.length) {
                    val byte = href.substring(i + 1, i + 3).toIntOrNull(16)
                    if (byte != null && byte in 0..0xFF) {
                        bytes[n++] = byte.toByte()
                        i += 3
                        continue
                    }
                }
                // Raw char: re-encode as UTF-8 (multi-byte chars stay correct).
                for (b in c.toString().toByteArray(Charsets.UTF_8)) bytes[n++] = b
                i++
            }
            return String(bytes, 0, n, Charsets.UTF_8)
        }

        /** Zip entry names use forward slashes; drop leading "./". */
        private fun normalizePath(p: String): String =
            p.replace('\\', '/').removePrefix("./")
    }
}
