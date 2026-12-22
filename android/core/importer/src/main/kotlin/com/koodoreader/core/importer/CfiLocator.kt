package com.koodoreader.core.importer

import com.koodoreader.engine.layout.CfiAddressing
import com.koodoreader.engine.layout.HtmlFlattener
import com.koodoreader.engine.layout.LayoutPosition
import com.koodoreader.engine.layout.TextBlock
import java.util.Locale

/**
 * Resolves EPUB addresses into CFI strings (module ①).
 *
 * ## Address scheme
 *
 * The locator emits CFIs in the **same convention as [CfiAddressing]**, the
 * single address format the native reader resolves (`PagedDocumentSession` /
 * `ReaderProgressPrefs`), so a TOC CFI produced here can be jumped to with the
 * normal `pageForCfi` path:
 *
 * ```
 * chapter: epubcfi(/6/<spineIndex>!/2/0)
 * anchor : epubcfi(/6/<spineIndex>!/2/0/<elementIndex>/1:0)
 * ```
 *
 * `spineIndex` is 1-based (spine item 0 → `/6/1`), `elementIndex` is the
 * flattened block's sibling index — exactly the values
 * [HtmlFlattener] records on [TextBlock] and the layout engine puts on
 * [LayoutPosition].
 *
 * ## Fragments
 *
 * `href#anchor` is resolved in two steps:
 *  1. the anchor matches a flattened block's `id` (`<p id="sec2">`,
 *     `<h2 id="…">`, `<img id="…">`) → an element-level CFI;
 *  2. otherwise the chapter-level CFI is returned rather than dropping the
 *     entry or inventing an address (an inline `<a id>` is not a block the
 *     layout engine can land on).
 *
 * Flattening a chapter happens at most once per locator instance; TOC entries
 * that target chapter starts never flatten anything.
 *
 * ## Thread-safety
 *
 * The cache is guarded by the locator instance's monitor — parsing a TOC can
 * happen on a background dispatcher while the reader previews the same book.
 */
class CfiLocator(private val spine: EpubSpine) {

    /** A decoded CFI: which chapter it lands in, and the block/char inside it. */
    data class Location(
        val chapterOrder: Int,
        val chapterHref: String,
        val elementIndex: Int,
        val charOffset: Int,
    )

    /** Lower-cased zip-absolute href → 1-based CFI spine step. */
    private val spineStepByHref: Map<String, Int> = buildMap {
        spine.chapters.forEachIndexed { order, chapter ->
            put(chapter.href.lowercase(Locale.ROOT), order + 1)
        }
    }

    /** href → flattened blocks, only for chapters that are asked about. */
    private val blocksByHref = HashMap<String, List<TextBlock>>()

    /** The 1-based CFI spine step of [href], or null when it is not in the spine. */
    fun spineIndex(href: String): Int? = spineStepByHref[keyOf(href)]

    /**
     * CFI for a chapter start, or for the element with [fragment] inside it
     * when that anchor can be addressed. Returns null when [href] is not a
     * spine chapter.
     */
    fun locate(href: String, fragment: String? = null): String? {
        val key = keyOf(href) ?: return null
        val step = spineStepByHref[key] ?: return null
        if (fragment.isNullOrBlank()) {
            return CfiAddressing.toCfi(LayoutPosition(step, -1, 0))
        }
        val block = blocksFor(key)?.firstOrNull { it.elementId == fragment }
            ?: return CfiAddressing.toCfi(LayoutPosition(step, -1, 0))
        return CfiAddressing.toCfi(LayoutPosition(step, block.elementIndex, 0))
    }

    /**
     * Decode a CFI into the chapter + element it addresses. Returns null for
     * malformed CFIs and for spine steps outside this book.
     */
    fun decode(cfi: String): Location? {
        val position = CfiAddressing.fromCfi(cfi) ?: return null
        val chapterOrder = position.spineIndex - 1
        val chapter = spine.chapters.getOrNull(chapterOrder) ?: return null
        return Location(
            chapterOrder = chapterOrder,
            chapterHref = chapter.href,
            elementIndex = position.elementIndex,
            charOffset = position.charOffset,
        )
    }

    /** Normalise a TOC href (which may be OPF-relative or zip-absolute). */
    private fun keyOf(href: String): String? {
        val raw = href.trim().substringBefore('#').substringBefore('?').trim()
        if (raw.isEmpty()) return null
        val direct = raw.replace('\\', '/').removePrefix("./").lowercase(Locale.ROOT)
        if (spineStepByHref.containsKey(direct)) return direct
        // TOC entries are already zip-absolute; a caller may still hand us an
        // OPF-relative href (as written in the manifest).
        val resolved = spine.resolveRelative(spine.opfHref, raw)?.lowercase(Locale.ROOT)
        return resolved?.takeIf { spineStepByHref.containsKey(it) }
    }

    private fun blocksFor(hrefKey: String): List<TextBlock>? = synchronized(blocksByHref) {
        blocksByHref[hrefKey] ?: run {
            val chapterOrder = spine.chapters.indexOfFirst {
                it.href.lowercase(Locale.ROOT) == hrefKey
            }
            if (chapterOrder < 0) return@run null
            val chapter = spine.chapters[chapterOrder]
            val html = spine.readChapter(chapterOrder) ?: ""
            val blocks = HtmlFlattener.DEFAULT.flatten(
                html = html,
                spineIndex = chapterOrder + 1,
                href = chapter.href,
            ).blocks
            blocksByHref[hrefKey] = blocks
            blocks
        }
    }
}
