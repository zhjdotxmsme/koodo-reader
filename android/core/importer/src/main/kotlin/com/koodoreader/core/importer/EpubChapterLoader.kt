package com.koodoreader.core.importer

import com.koodoreader.engine.layout.HtmlFlattener
import com.koodoreader.engine.layout.SpineItem
import com.koodoreader.engine.layout.reader.ChapterDescriptor
import com.koodoreader.engine.layout.reader.ChapterLoader
import java.io.File

enum class EpubLayoutKind {
    REFLOWABLE,
    FIXED_LAYOUT,
}

/**
 * EPUB spine as a [ChapterLoader]: open parses OPF only; [load] reads one XHTML body.
 */
class EpubChapterLoader private constructor(
    private val spine: EpubSpine,
    /** First TOC entry (label + depth) targeting each chapter href. */
    private val tocByHref: Map<String, EpubToc.Entry>,
    val layoutKind: EpubLayoutKind,
) : ChapterLoader {

    private var chapterReads = 0

    fun chapterReadCount(): Int = chapterReads

    // Chapter memo (P1 perf): a laid-out chapter used to be re-read from the
    // zip and re-flattened on every load — the session crosses a chapter
    // boundary forward AND back, and the TTS highlight pass loads the current
    // chapter too. A small LRU keeps the last few SpineItems; `chapterReads`
    // still counts only real parses.
    private val loadedChapters = object : LinkedHashMap<String, SpineItem>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SpineItem>): Boolean =
            size > MEMO_SIZE
    }
    private val memoLock = Any()

    /**
     * Author stylesheets declared in the OPF manifest, concatenated in
     * manifest order. Read lazily once per session: every chapter shares them,
     * and re-reading CSS from the zip per chapter would defeat the memo.
     */
    private val bookCss: String by lazy {
        spine.manifest.mapNotNull { item ->
            val isCss = item.mediaType.equals("text/css", ignoreCase = true) ||
                item.href.endsWith(".css", ignoreCase = true)
            if (!isCss) return@mapNotNull null
            spine.readTextResource(item.href)
        }.joinToString("\n")
    }

    override fun descriptors(): List<ChapterDescriptor> =
        spine.chapters.mapIndexed { order, chapter ->
            val tocEntry = tocByHref[chapter.href.lowercase()]
            ChapterDescriptor(
                id = chapterId(order, chapter.idref),
                title = tocEntry?.label ?: chapter.href.substringAfterLast('/'),
                // TOC depth drives the panel's indentation; a chapter without
                // a TOC entry stays at the top level.
                level = tocEntry?.level ?: 1,
                charCount = 0,
            )
        }

    override fun load(id: String, disableAuthorCss: Boolean): SpineItem = synchronized(memoLock) {
        loadedChapters.getOrPut(id + "\u0000" + disableAuthorCss) {
            val order = orderOf(id)
            val chapter = spine.chapters[order]
            chapterReads++
            val html = spine.readChapter(order).orEmpty()
            val blocks = HtmlFlattener.DEFAULT.flatten(
                html = html,
                spineIndex = order + 1,
                href = chapter.href,
                css = bookCss,
                disableAuthorCss = disableAuthorCss,
            ).blocks
            SpineItem(
                index = order,
                href = chapter.href,
                title = tocByHref[chapter.href.lowercase()]?.label,
                blocks = blocks,
            )
        }
    }

    override fun close() = spine.close()

    /** Archive handle for href resolution and tests (closed with [close]). */
    val epubSpine: EpubSpine get() = spine

    companion object {
        fun open(file: File): EpubChapterLoader {
            val spine = EpubSpine.open(file)
            return try {
                // First entry per href wins (a chapter repeat keeps its first
                // TOC label/depth), matching EpubToc.chapterLabels semantics.
                val tocByHref = LinkedHashMap<String, EpubToc.Entry>()
                for (entry in EpubToc.parse(spine)) {
                    if (entry.href.isBlank()) continue
                    tocByHref.putIfAbsent(entry.href.lowercase(), entry)
                }
                val kind = layoutKindOf(spine)
                // Fixed-layout books (picture books, comics) are allowed: the
                // native path renders each spine item's images in order, while
                // the WebView path honours the author's absolute layout. Only
                // the latter is true fixed layout, so callers should prefer it
                // when available (see [layoutKindOf]).
                EpubChapterLoader(spine, tocByHref, kind)
            } catch (t: Throwable) {
                spine.close()
                throw t
            }
        }

        /**
         * Cheap preflight for engine routing: reads the OPF only and closes
         * the archive. Used to send fixed-layout EPUBs to the WebView track
         * (which implements `pre-paginated` rendering) instead of the reflow
         * engine.
         */
        fun layoutKindOf(file: File): EpubLayoutKind =
            EpubSpine.open(file).use { layoutKindOf(it) }

        private fun layoutKindOf(spine: EpubSpine): EpubLayoutKind =
            if (spine.isFixedLayout) EpubLayoutKind.FIXED_LAYOUT else EpubLayoutKind.REFLOWABLE

        /** Chapters kept flattened (current + neighbours). */
        private const val MEMO_SIZE = 4
    }

    private fun chapterId(order: Int, idref: String): String =
        if (idref.isNotBlank()) "idref:$idref" else "spine:$order"

    private fun orderOf(id: String): Int {
        if (id.startsWith("spine:")) {
            return id.removePrefix("spine:").toInt()
        }
        val idref = id.removePrefix("idref:")
        val i = spine.chapters.indexOfFirst { it.idref == idref }
        if (i < 0) throw IllegalArgumentException("unknown chapter id: $id")
        return i
    }
}
