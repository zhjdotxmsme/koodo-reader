package com.koodoreader.core.importer

import java.io.File

/**
 * Body-text statistics for a book: how many characters it has and how many
 * chapters it is divided into.
 *
 * These two numbers feed the reading-progress percentage, the "time left"
 * estimate in the header/footer, and the per-book ranking in the statistics
 * screen — none of which can be computed from a page count, because pagination
 * depends on the font, the screen and the user's settings.
 *
 * ## Counting rules
 *
 * **Characters** are counted after markup is stripped, and whitespace is
 * collapsed but not counted: `"a  b"` is 2 characters, not 4. This matches what
 * a reader perceives as "how much text is left", and keeps the estimate stable
 * across formats whose markup differs (EPUB XHTML vs plain TXT).
 *
 * **Chapters** follow the same order of preference the reader uses:
 *
 *  1. the book's own table of contents (EPUB nav/NCX, MOBI TOC records),
 *  2. the spine / section list when there is no TOC,
 *  3. `0` when neither can be resolved — an unknown chapter count is reported
 *     as unknown, never invented.
 */
object BookStats {

    /** A book's measured size. [totalChars]/`totalChapters` are 0 when unknown. */
    data class Stats(val totalChars: Int, val totalChapters: Int) {
        val isKnown: Boolean get() = totalChars > 0 || totalChapters > 0

        companion object {
            val UNKNOWN = Stats(0, 0)
        }
    }

    /** Hard cap on bytes read while counting, so a huge file cannot stall an import. */
    private const val MAX_TEXT_BYTES = 32 * 1024 * 1024

    /**
     * Measure a copied book file.
     *
     * Never throws: a book whose text cannot be read gets [Stats.UNKNOWN] and is
     * still imported. The point of these numbers is estimation, and a missing
     * estimate must not cost the user their book.
     */
    fun measure(file: File, format: BookFormat): Stats = when (format) {
        BookFormat.EPUB -> measureEpub(file)
        BookFormat.MOBI, BookFormat.AZW, BookFormat.AZW3 -> measureMobi(file)
        BookFormat.TXT, BookFormat.MD -> measurePlainText(file)
        BookFormat.CBZ, BookFormat.CBT, BookFormat.CB7, BookFormat.CBR ->
            measureComic(file, format)
        // PDF and the remaining markup formats are measured by their own
        // engines (PdfRenderer page count; the reader's chapter loader). The
        // importer reports "unknown" rather than guessing.
        else -> Stats.UNKNOWN
    }

    private fun measureEpub(file: File): Stats = runCatching {
        EpubSpine.open(file).use { spine ->
            val tocEntries = EpubToc.parse(spine)
            val chapters = if (tocEntries.isNotEmpty()) tocEntries.size else spine.chapters.size
            var chars = 0
            for (item in spine.chapters) {
                val xhtml = spine.readResource(item.href)?.toString(Charsets.UTF_8) ?: continue
                chars += countVisibleChars(stripMarkup(xhtml))
            }
            Stats(chars, chapters)
        }
    }.getOrElse { Stats.UNKNOWN }

    private fun measureMobi(file: File): Stats = runCatching {
        // MobiParser.parse returns null for anything unreadable (DRM, unsupported
        // compression, malformed container) instead of throwing.
        val book = com.koodoreader.engine.mobi.MobiParser.parse(file)
        if (book == null) {
            Stats.UNKNOWN
        } else {
            // MobiBook carries the concatenated text but no section list, so the
            // chapter count comes from the same heading scan plain text uses. A
            // low estimate is the safe direction: it never overstates progress.
            // KF8: `contentHtml` is the HTML-only reading content (CSS flows
            // are excluded); for MOBI6 it equals `text`.
            val visible = stripMarkup(book.contentHtml)
            Stats(countVisibleChars(visible), countTextChapters(visible))
        }
    }.getOrElse { Stats.UNKNOWN }

    private fun measurePlainText(file: File): Stats = runCatching {
        val sample = file.inputStream().use { it.readNBytes(MAX_TEXT_BYTES) }
        val guess = com.koodoreader.engine.text.CharsetDetector.detect(sample)
        val charset = runCatching { java.nio.charset.Charset.forName(guess.charset) }
            .getOrElse { Charsets.UTF_8 }
        val text = String(sample, charset)
        Stats(countVisibleChars(text), countTextChapters(text))
    }.getOrElse { Stats.UNKNOWN }

    private fun measureComic(file: File, format: BookFormat): Stats = runCatching {
        if (!format.isNativelyReadable) {
            Stats.UNKNOWN
        } else {
            // Page count is the comic's "chapter count"; there is no body text.
            //
            // [ComicCover.extract] is the single source of truth here: it
            // already counts the pages under NATURAL order (so "02.jpg" comes
            // before "10.jpg") and uses the full image-extension set. A second
            // counting implementation here would drift from it — and the page
            // order is what "封面 = 第 0 页" rests on.
            val pages = when (format) {
                BookFormat.CBZ -> ComicCover.extract(file)?.pageCount ?: 0
                else -> 0
            }
            Stats(totalChars = 0, totalChapters = pages)
        }
    }.getOrElse { Stats.UNKNOWN }

    /**
     * Entities that render as whitespace, so they are not counted as visible
     * characters. Everything else counts as exactly one.
     */
    private val WHITESPACE_ENTITIES = setOf("nbsp", "ensp", "emsp", "thinsp", "hairsp")

    /**
     * Visible characters: markup removed, whitespace collapsed and not counted.
     *
     * An HTML entity is **one** visible character, not the length of its
     * spelling: counting `&nbsp;` as five would inflate every estimate by the
     * entity's literal length. A whitespace entity (`&nbsp;`) renders as a
     * space and is not counted at all — same rule as real whitespace.
     */
    fun countVisibleChars(text: String): Int {
        var count = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c.isWhitespace() -> Unit
                c == '&' -> {
                    val end = text.indexOf(';', i)
                    if (end in (i + 1)..(i + 10)) {
                        // A well-formed entity: one character, unless it is a
                        // whitespace entity.
                        val name = text.substring(i + 1, end)
                        if (name.lowercase() !in WHITESPACE_ENTITIES) count++
                        i = end
                    } else {
                        // A bare '&' that starts no entity: a literal character.
                        count++
                    }
                }
                Character.isSurrogate(c) -> {
                    // One code point, not two chars.
                    if (Character.isHighSurrogate(c) && i + 1 < text.length &&
                        Character.isLowSurrogate(text[i + 1])
                    ) {
                        i++ // skip the low surrogate; count the pair once
                    }
                    count++
                }
                else -> count++
            }
            i++
        }
        return count
    }

    /** Remove tags, comments, scripts and styles from XHTML. */
    fun stripMarkup(xhtml: String): String = xhtml
        .replace(Regex("(?is)<!--.*?-->"), " ")
        .replace(Regex("(?is)<(script|style)\\b.*?</\\1\\s*>"), " ")
        .replace(Regex("(?s)<[^>]*>"), " ")

    /**
     * Chapter boundaries in plain text: a line that looks like a heading.
     *
     * Deliberately conservative — the full rule engine (P2-5 "智能分章") lets the
     * user configure this; here we only need a number good enough for a progress
     * estimate, and a wrong *low* count is safer than a wrong high one.
     */
    private val CHAPTER_HEADING = Regex(
        """^\s*(?:第[一二三四五六七八九十百千零〇\d]+\s*[章节回卷部篇集]""" +
            """|Chapter\s+\d+|CHAPTER\s+[IVXLC]+|楔子|序章|尾声|后记|番外)""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Chapter boundaries in plain text: a line that *starts* like a heading.
     *
     * Deliberately conservative — the full rule engine (P2-5 "智能分章") lets the
     * user configure this; here we only need a number good enough for a progress
     * estimate, and a wrong *low* count is safer than a wrong high one.
     *
     * The pattern is anchored at the start of the line only, so a real heading
     * that carries a title ("第三章 夜访") still counts. Anchoring the end as
     * well would miss exactly those, and Chinese books title their chapters
     * almost always.
     */
    fun countTextChapters(text: String): Int {
        var count = 0
        for (line in text.lineSequence()) {
            if (CHAPTER_HEADING.containsMatchIn(line.trim())) count++
        }
        return count
    }
}
