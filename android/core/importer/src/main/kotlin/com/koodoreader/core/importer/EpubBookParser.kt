package com.koodoreader.core.importer

import com.koodoreader.core.archive.ZipArchives
import java.io.File

/**
 * The EPUB parser.
 *
 * ## What it reads
 *
 *  1. `META-INF/container.xml` → the OPF package document.
 *  2. The OPF → `dc:title` / `dc:creator` / … (metadata), the `manifest`
 *     (resources) and the `spine` (reading order).
 *  3. The table of contents: the EPUB3 `nav` document first, the EPUB2 NCX
 *     as the fallback — the same order [EpubToc] uses.
 *
 * ## The two lists
 *
 * The spine and the TOC are kept apart (see [ParsedBook]): the spine is the
 * reading order, the TOC is the book's own directory. A book whose TOC is
 * broken still has a spine, and the reader falls back to file-name chapter
 * labels rather than showing an empty directory.
 */
object EpubBookParser : BookParser {

    override fun supports(format: BookFormat): Boolean = format == BookFormat.EPUB

    override fun parse(file: File): ParseResult {
        if (!file.isFile) return ParseResult.Failure(ParseError.CORRUPTED)
        return try {
            EpubSpine.open(file).use { spine ->
                val tocTree = EpubToc.parseTree(spine)
                val spineItems = spine.chapters
                val locator = CfiLocator(spine)
                var nextId = 0

                fun toTocItems(entries: List<EpubToc.Entry>): List<TocItem> =
                    entries.map { entry ->
                        val children = toTocItems(entry.children)
                        TocItem(
                            id = "toc-${nextId++}",
                            title = entry.label,
                            level = entry.level,
                            href = entry.href.takeIf { it.isNotBlank() },
                            // TOC lookups never need to know the fragment
                            // for chapter starts; anchors get an element CFI
                            // when the flattener finds the id, else chapter.
                            cfi = locator.locate(entry.href, entry.fragment),
                            children = children,
                        )
                    }

                val tocTreeItems = toTocItems(tocTree)
                // Pre-order flat list: panels render indentation from `level`.
                val toc = buildList { flattenToc(tocTreeItems, this) }

                // One read, one decode: the OPF feeds both the metadata and the
                // resource map. Comments are stripped before the regex scan —
                // a commented-out `<item>` must not become a resource.
                val opfXml = stripXmlComments(spine.readTextResource(spine.opfHref).orEmpty())

                ParseResult.Success(
                    ParsedBook(
                        metadata = metadataOf(opfXml),
                        spine = spineItems.map { it.href },
                        toc = toc,
                        resources = resourcesOf(opfXml),
                        format = BookFormat.EPUB,
                        chapterCount = if (toc.isNotEmpty()) toc.size else spineItems.size,
                    ).also { book ->
                        // The chapter labels are what the reader shows when it
                        // falls back to the spine.
                        require(book.isReadable || spineItems.isEmpty())
                    },
                )
            }
        } catch (e: IllegalArgumentException) {
            ParseResult.Failure(ParseError.CORRUPTED)
        } catch (e: Exception) {
            ParseResult.Failure(ParseError.CORRUPTED)
        }
    }

    /** Pre-order flatten: each node is followed by its subtree. */
    private fun flattenToc(nodes: List<TocItem>, out: MutableList<TocItem>) {
        for (node in nodes) {
            out.add(node.copy(children = emptyList()))
            flattenToc(node.children, out)
        }
    }

    /** The OPF's metadata, as the book's own fields. */
    private fun metadataOf(opfXml: String): BookMetadata {
        return BookMetadata(
            name = opfValue(opfXml, "title"),
            author = opfValue(opfXml, "creator"),
            description = opfValue(opfXml, "description"),
            publisher = opfValue(opfXml, "publisher"),
        )
    }

    /**
     * The manifest's resources, with what each one **is**.
     *
     * The media type decides: an image is laid out as an image, a stylesheet
     * is applied, a font is registered.
     */
    private fun resourcesOf(opfXml: String): Map<String, ResourceKind> {
        val opf = opfXml
        val out = LinkedHashMap<String, ResourceKind>()
        for (item in Regex("""<item\b[^>]*>""").findAll(opf)) {
            val attrs = Regex("""(\w[\w-]*)\s*=\s*["']([^"']*)["']""")
                .findAll(item.value)
                .associate { match -> match.groupValues[1] to match.groupValues[2] }
            val href = attrs["href"] ?: continue
            val mediaType = attrs["media-type"]?.lowercase().orEmpty()
            val kind = when {
                mediaType.startsWith("image/") -> ResourceKind.IMAGE
                mediaType.contains("css") -> ResourceKind.STYLESHEET
                mediaType.contains("font") || mediaType.contains("ttf") ||
                    mediaType.contains("otf") || mediaType.contains("woff") -> ResourceKind.FONT
                mediaType.contains("javascript") || mediaType.contains("ecmascript") ->
                    ResourceKind.SCRIPT
                mediaType.contains("xhtml") || mediaType.contains("html") ||
                    mediaType.contains("xml") -> ResourceKind.DOCUMENT
                else -> ResourceKind.OTHER
            }
            out[href] = kind
        }
        return out
    }

    /** XML comments are stripped before regex scanning: a commented-out
     *  `<item>`/`<dc:title>` must not be parsed as live markup. */
    private fun stripXmlComments(opfXml: String): String =
        opfXml.replace(Regex("(?s)<!--.*?-->"), "")

    /** `dc:<tag>` element text, or the EPUB2 `<meta name="dc:tag">` form. */
    private fun opfValue(opfXml: String, tag: String): String? {
        val element = Regex("""(?is)<(?:[\w.-]+:)?$tag\b[^>]*>(.*?)</(?:[\w.-]+:)?$tag\s*>""")
            .find(opfXml)?.groupValues?.get(1)
        val meta = Regex("""(?is)<meta\b[^>]*name\s*=\s*["']dc:$tag["'][^>]*>""")
            .find(opfXml)
            ?.value
            ?.let { Regex("""content\s*=\s*["']([^"']*)["']""").find(it)?.groupValues?.get(1) }
        return (element ?: meta)
            ?.replace(Regex("(?s)<[^>]*>"), "")
            ?.replace(Regex("[\\s\\u00A0]+"), " ")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }
}
