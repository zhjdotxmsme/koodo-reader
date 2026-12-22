package com.koodoreader.core.importer

/**
 * EPUB 真目录（EPUB3 NAV 优先，EPUB2 NCX 回退），支持多级目录树。
 *
 * 与 [EpubSpine]/[EpubBook] 同族：零依赖、正则 + 扫描、容错优先于严格
 * （坏 TOC 返回空列表，永不抛出，调用方降级回文件名标签）。
 *
 *  - EPUB3：manifest 项 `properties="nav"` 指向 XHTML；目录取其
 *    `<nav epub:type="toc">`（没有就第一个 `<nav>`）里的 `<ol>/<li>/<a href>`
 *    嵌套结构。
 *  - EPUB2：manifest 项 `media-type="application/x-dtbncx+xml"` 指向 NCX；
 *    目录是嵌套的 `<navPoint><navLabel><text>标题</text></navLabel><content src=…/>`。
 *  - href 归一化复用 [EpubSpine.resolveRelative]（decode %XX → 相对目录文档解析
 *    → 正斜杠），与 [EpubSpine.SpineItem.href] 同一键空间；`#fragment` 单独保留
 *    （[Entry.fragment]），用于章内锚点跳转。
 */
object EpubToc {

    /**
     * One directory entry.
     *
     * @property href zip-absolute normalized chapter path (fragment stripped) —
     *   the same key space as [EpubSpine.SpineItem.href]. Empty when the TOC
     *   entry does not point at a package document (rare).
     * @property fragment decoded `#anchor` inside [href], or null.
     * @property level nesting depth, 1 = top level.
     * @property children ordered sub-entries (empty for a leaf).
     */
    data class Entry(
        val label: String,
        val href: String,
        val fragment: String? = null,
        val level: Int = 1,
        val children: List<Entry> = emptyList(),
    )

    /**
     * Parse the book's TOC as a flat pre-order list (each child follows its
     * parent; [Entry.level] carries the depth). Returns an **empty list** when
     * the package has none or it is unreadable — never throws on malformed
     * content.
     */
    fun parse(spine: EpubSpine): List<Entry> = flatten(parseTree(spine))

    /**
     * Parse the book's TOC as a multi-level tree (roots have [Entry.level] 1,
     * their children 2, …). Same failure semantics as [parse].
     */
    fun parseTree(spine: EpubSpine): List<Entry> {
        // EPUB3 `properties="nav"` first; EPUB2 NCX media type as fallback.
        spine.navItem?.let { nav ->
            val text = spine.readTextResource(nav.href)
            if (text != null) {
                val isNcx = text.contains("<navpoint", ignoreCase = true) ||
                    text.contains("<navmap", ignoreCase = true)
                return if (isNcx) ncxTree(spine, text, nav.href) else navTree(spine, text, nav.href)
            }
        }
        spine.ncxItem?.let { ncx ->
            val text = spine.readTextResource(ncx.href) ?: return emptyList()
            return ncxTree(spine, text, ncx.href)
        }
        return emptyList()
    }

    /**
     * Chapter labels keyed by lower-cased normalized href; first TOC entry
     * wins when a chapter is listed twice. Entries without a package target
     * are skipped.
     */
    fun chapterLabels(spine: EpubSpine): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (e in parse(spine)) {
            if (e.href.isNotBlank()) out.putIfAbsent(e.href.lowercase(), e.label)
        }
        return out
    }

    // ---- mutable tree builders ---------------------------------------------

    private class Node(
        var label: String,
        var href: String,
        var fragment: String?,
    ) {
        val children = ArrayList<Node>()
    }

    private fun toEntries(nodes: List<Node>, level: Int): List<Entry> = nodes.map { node ->
        Entry(
            label = node.label,
            href = node.href,
            fragment = node.fragment,
            level = level,
            children = toEntries(node.children, level + 1),
        )
    }

    private fun flatten(roots: List<Entry>): List<Entry> {
        val out = ArrayList<Entry>()
        fun walk(list: List<Entry>) {
            for (entry in list) {
                out.add(entry.copy(children = emptyList()))
                walk(entry.children)
            }
        }
        walk(roots)
        return out
    }

    /** Drop label-less nodes, promoting their visible children to their slot. */
    private fun visible(nodes: List<Node>): List<Node> {
        val out = ArrayList<Node>()
        for (node in nodes) {
            val children = visible(node.children)
            if (node.label.isNotBlank()) {
                node.children.clear()
                node.children.addAll(children)
                out.add(node)
            } else {
                out.addAll(children)
            }
        }
        return out
    }

    // ---- EPUB3 NAV ---------------------------------------------------------

    private val NAV_TAG = Regex("""<nav\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val NAV_TOKEN = Regex(
        """<ol\b[^>]*>|</ol\s*>|<li\b[^>]*>|</li\s*>|<a\b([^>]*)>(.*?)</a\s*>|<span\b[^>]*>(.*?)</span\s*>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    private fun navTree(spine: EpubSpine, xhtml: String, navPath: String): List<Entry> {
        val clean = xhtml.replace(Regex("(?s)<!--.*?-->"), "")
        // Prefer the toc-typed nav block; else the first <nav> at all.
        val open = NAV_TAG.findAll(clean).firstOrNull { it.value.contains("toc", ignoreCase = true) }
            ?: NAV_TAG.find(clean)
            ?: return emptyList()
        val start = open.range.first
        val closeAt = clean.indexOf("</nav", start, ignoreCase = true)
        val block = if (closeAt < 0) clean.substring(start) else clean.substring(start, closeAt)

        val roots = ArrayList<Node>()
        val lists = ArrayDeque<Pair<MutableList<Node>, Node?>>()
        val liStack = ArrayList<Node?>()

        for (m in NAV_TOKEN.findAll(block)) {
            val raw = m.value
            val lower = raw.lowercase()
            when {
                lower.startsWith("<ol") -> {
                    val owner = liStack.lastOrNull()
                    lists.addLast(mutableListOf<Node>() to owner)
                }
                lower.startsWith("</ol") -> {
                    val (nodes, owner) = lists.removeLastOrNull() ?: continue
                    if (owner != null) owner.children.addAll(nodes) else roots.addAll(nodes)
                }
                lower.startsWith("<li") -> liStack.add(null)
                lower.startsWith("</li") -> if (liStack.isNotEmpty()) liStack.removeAt(liStack.lastIndex)
                lower.startsWith("<a") -> {
                    val attrs = tagAttrs(m.groupValues[1])
                    val hrefRaw = attrs["href"]?.let(::entities)?.trim().orEmpty()
                    val label = labelOf(entities(m.groupValues[2]))
                    if (hrefRaw.isNotEmpty() && label.isNotEmpty()) {
                        val target = resolveTarget(spine, navPath, hrefRaw) ?: continue
                        val node = Node(label, target.first, target.second)
                        lists.lastOrNull()?.first?.add(node)
                        if (liStack.isNotEmpty() && liStack.last() == null) {
                            liStack[liStack.lastIndex] = node
                        }
                    }
                }
                else -> {
                    // `<li><span>Part One</span><ol>…</ol></li>`: a grouping
                    // heading without a target. Keep it as a label-only node so
                    // its children land at the right depth; sibling spans in a
                    // single li are joined with a space.
                    val text = labelOf(entities(m.groupValues[3]))
                    if (text.isNotEmpty()) {
                        val existing = liStack.lastOrNull()
                        if (existing != null) {
                            existing.label = listOf(existing.label, text)
                                .filter { it.isNotBlank() }
                                .joinToString(" ")
                        } else {
                            val node = Node(text, "", null)
                            lists.lastOrNull()?.first?.add(node)
                            if (liStack.isNotEmpty()) liStack[liStack.lastIndex] = node
                        }
                    }
                }
            }
        }
        // Malformed nav with an unclosed <ol>: drain the remaining open lists
        // into their owners / the roots so entries are not silently lost.
        while (lists.isNotEmpty()) {
            val (nodes, owner) = lists.removeLast()
            if (owner != null) owner.children.addAll(nodes) else roots.addAll(nodes)
        }
        return toEntries(visible(roots), 1)
    }

    // ---- EPUB2 NCX ---------------------------------------------------------

    private val NCX_TOKEN = Regex(
        """<navPoint\b[^>]*>|</navPoint\s*>|<text\b[^>]*>(.*?)</text\s*>|<content\b[^>]*>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    private fun ncxTree(spine: EpubSpine, ncx: String, ncxPath: String): List<Entry> {
        val clean = ncx.replace(Regex("(?s)<!--.*?-->"), "")
        val roots = ArrayList<Node>()
        val lists = ArrayList<MutableList<Node>>()
        val openNodes = ArrayList<Node>()

        for (m in NCX_TOKEN.findAll(clean)) {
            val raw = m.value
            val lower = raw.lowercase()
            when {
                lower.startsWith("</navpoint") -> {
                    if (openNodes.isNotEmpty()) {
                        openNodes.removeAt(openNodes.lastIndex)
                        lists.removeAt(lists.lastIndex)
                    }
                }
                lower.startsWith("<navpoint") -> {
                    if (raw.endsWith("/>")) continue
                    val node = Node("", "", null)
                    val parentList = lists.lastOrNull() ?: roots
                    parentList.add(node)
                    openNodes.add(node)
                    lists.add(node.children)
                }
                lower.startsWith("<text") -> {
                    val text = labelOf(entities(m.groupValues[1]))
                    val node = openNodes.lastOrNull()
                    if (node != null && node.label.isEmpty() && text.isNotEmpty()) {
                        node.label = text
                    }
                }
                lower.startsWith("<content") -> {
                    val node = openNodes.lastOrNull() ?: continue
                    val src = tagAttrs(raw)["src"]?.let(::entities)?.trim().orEmpty()
                    if (node.href.isEmpty() && src.isNotEmpty()) {
                        val target = resolveTarget(spine, ncxPath, src) ?: continue
                        node.href = target.first
                        node.fragment = target.second
                    }
                }
            }
        }
        return toEntries(visible(roots), 1)
    }

    // ---- shared helpers -----------------------------------------------------

    /**
     * Resolve a TOC `href` / `src` against the document that contains it.
     * Returns (zip-absolute path, decoded fragment) or null for external URLs
     * and references that escape the package root.
     */
    private fun resolveTarget(spine: EpubSpine, documentPath: String, href: String): Pair<String, String?>? {
        val raw = href.trim()
        if (raw.isEmpty()) return null
        // External schemes (http:, https:, mailto:, data:, …) are not package
        // targets. A leading `//` is scheme-relative as well.
        if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(raw)) return null
        if (raw.startsWith("//")) return null
        val hash = raw.indexOf('#')
        val rawFragment = if (hash >= 0) raw.substring(hash + 1).substringBefore('?') else ""
        val fragment = rawFragment.takeIf { it.isNotBlank() }?.let(EpubSpine::decodeHref)
        val path = spine.resolveRelative(documentPath, raw) ?: return null
        return path to fragment
    }

    /** Anchor label: strip inner tags, decode entities, collapse whitespace. */
    private fun labelOf(raw: String): String =
        raw.replace(Regex("(?s)<[^>]*>"), " ")
            .replace(Regex("[\\s\\u00A0]+"), " ")
            .trim()

    /** Attributes of one tag string — both quote styles, order-free. */
    private fun tagAttrs(tag: String): Map<String, String> {
        val attrs = HashMap<String, String>()
        for (m in Regex("""([a-zA-Z_:][\w:.-]*)\s*=\s*("([^"]*)"|'([^']*)')""").findAll(tag)) {
            val value = m.groupValues[3].ifEmpty { m.groupValues[4] }
            attrs.putIfAbsent(m.groupValues[1].lowercase(), value)
        }
        return attrs
    }

    /** The named entities EPUB authors actually use, plus numeric refs. */
    private fun entities(s: String): String = s
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&#160;", " ")
        .replace(Regex("&#(\\d+);")) { m -> m.groupValues[1].toIntOrNull()?.let { it.toChar().toString() } ?: m.value }
        .replace(Regex("&#x([0-9a-fA-F]+);")) { m -> m.groupValues[1].toIntOrNull(16)?.let { it.toChar().toString() } ?: m.value }
        .replace("&amp;", "&")
}
