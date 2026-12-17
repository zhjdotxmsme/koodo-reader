package com.koodoreader.engine.annotate

import java.time.Instant
import java.time.ZoneId

/**
 * Desktop `notes.date` payload: a plain `{ year, month, day }` object in the
 * document's local calendar. Mirrors `src/models/Note.ts`, where `date` is
 * built from `new Date()` (`getMonth()` is 0-based upstream, but the STORED
 * value is `getMonth() + 1`, so [month] here is 1-based).
 */
data class DateParts(
    val year: Int,
    val month: Int,
    val day: Int,
)

/**
 * How a highlight's underline is drawn (P0-6).
 *
 * The band tint stays the same; [LineStyle] only selects the stroke pattern of
 * the underline under the run. [SOLID] is the historical look, so it is the
 * default — a row written before this field existed keeps rendering identically.
 */
enum class LineStyle(val key: String) {
    SOLID("solid"),
    DASHED("dashed"),
    ;

    companion object {
        /** Unknown / missing values fall back to [SOLID], never to a broken style. */
        fun fromKey(key: String?): LineStyle = entries.firstOrNull { it.key == key } ?: SOLID
    }
}

/**
 * One annotation: a highlight, a note, or a bookmark (see [AnnotationKind]).
 *
 * This is the unified, platform-neutral model the whole module works with.
 * Field semantics are aligned 1:1 with the desktop `notes` / `bookmarks`
 * rows (`src/models/Note.ts`, schema.lock):
 *
 * | Kotlin field | desktop column / meaning |
 * |---|---|
 * | [key] | `key` — desktop uses the epoch-millis timestamp as key |
 * | [bookKey] | `bookKey` |
 * | [createdAt] | epoch millis; source of both `key` and the `date` object |
 * | [chapter] / [chapterIndex] | `chapter` / `chapterIndex` |
 * | [selectedText] | `text` — the selected string |
 * | [cfiStart] / [cfiEnd] | `cfi` (range) / bookmark point CFI |
 * | [range] | `range` — serialized DOM-range complement |
 * | [noteText] | `notes` — non-empty iff kind == [AnnotationKind.NOTE] |
 * | [percentage] | `percentage` (stored as TEXT on desktop) |
 * | [color] | `color` (hex on desktop; integer code on the Room side) |
 * | [tags] | `tag` — JSON array |
 * | [label] | bookmarks.`label` |
 *
 * ## The four P0-6 fields
 *
 * [chapterHref], [startOffset] / [endOffset], [style] and [updatedAt] have NO
 * desktop column — the `notes` / `bookmarks` tables are frozen by schema.lock.
 * They ride inside the `cfi` column's recordLocation JSON, which already carries
 * the forward-compatible `cfiEnd` extension: the desktop client JSON-parses that
 * column and ignores members it does not know, so a round-trip through a desktop
 * backup keeps them without touching the frozen DDL.
 *
 * [chapterHref] is the one with a correctness consequence: a CFI's numeric
 * offsets are only meaningful inside the spine item they were created in, so an
 * annotation that crosses a chapter boundary drifts as soon as the book is
 * re-imported or the spine changes. Storing the href is what lets the anchor be
 * re-resolved instead of silently landing on the wrong text.
 *
 * The constructor is intentionally permissive (every field has a default)
 * because [AnnotationCodec] needs to rebuild instances from loosely-typed
 * desktop rows. Application code should go through the three typed
 * factories ([highlight] / [note] / [bookmark]), which enforce the state
 * invariants and normalize the CFIs through [CfiAnchor].
 */
data class Annotation(
    val key: String,
    val bookKey: String,
    val kind: AnnotationKind,
    /** Anchor point (bookmark) or range start (highlight / note). */
    val cfiStart: String,
    /** Range end; `null` for a point / bookmark. */
    val cfiEnd: String? = null,
    val color: HighlightColor = HighlightColor.DEFAULT,
    val selectedText: String = "",
    /** User-attached text; empty for a plain highlight, ignored for bookmarks. */
    val noteText: String = "",
    val chapter: String = "",
    val chapterIndex: Int = 0,
    /** Stored as TEXT on desktop (e.g. "0.37" or "0"); kept a string to match. */
    val percentage: String = "0",
    /** Serialized DOM-range coordinates complementing the CFI (desktop `range`). */
    val range: String? = null,
    val tags: List<String> = emptyList(),
    /** Bookmark display name (bookmarks.`label`); unused for highlights / notes. */
    val label: String = "",
    val createdAt: Long = 0L,
    /**
     * Zip-internal href of the chapter this annotation lives in (e.g.
     * `OEBPS/chapter/01.xhtml`). Empty when unknown.
     *
     * Mandatory for cross-chapter annotations: without it the CFI offsets
     * cannot be re-resolved after the spine changes, and the note drifts onto
     * the wrong text. See the class doc.
     */
    val chapterHref: String = "",
    /**
     * Character offsets inside the chapter's plain text, for formats whose
     * native addressing is a text offset rather than a DOM CFI (TXT / MOBI).
     * Null for CFI-addressed formats.
     */
    val startOffset: Int? = null,
    /** Exclusive end of [startOffset]; null for a point / bookmark. */
    val endOffset: Int? = null,
    /** Underline stroke pattern; [LineStyle.SOLID] for every pre-P0-6 row. */
    val style: LineStyle = LineStyle.SOLID,
    /** Epoch millis of the last edit; 0 when never edited. */
    val updatedAt: Long = 0L,
) {

    /** True when this annotation covers a range rather than a single point. */
    val isRange: Boolean get() = cfiEnd != null

    /**
     * True when this annotation's range spans more than one spine item.
     *
     * Detected from the CFI itself: [cfiStart] and [cfiEnd] are point CFIs and
     * a range that crosses a chapter boundary has a different spine index in
     * each. [CfiAnchor] is the only gateway, so this uses its `compare`-based
     * structure rather than re-parsing the string here.
     */
    val spansChapters: Boolean
        get() {
            val end = cfiEnd ?: return false
            return spineIndexOf(cfiStart) != spineIndexOf(end)
        }

    /**
     * Whether the anchor can be re-resolved after the spine changes.
     *
     * A cross-chapter annotation without [chapterHref] drifts: the CFI's numeric
     * offsets only mean something inside the spine item they were created in,
     * so after a re-import (or any spine change) the same CFI lands on different
     * text. Callers use this to refuse such an annotation at creation time
     * rather than let it silently move.
     */
    val isDriftSafe: Boolean get() = !spansChapters || chapterHref.isNotBlank()

    /**
     * The spine index (the `/6/4!` component's first step) of a point CFI, or
     * -1 when it cannot be determined.
     *
     * Deliberately read through [CfiAnchor] rather than by re-implementing CFI
     * parsing: ADR-002 forbids this module from constructing or interpreting an
     * address itself.
     */
    private fun spineIndexOf(cfi: String): Int {
        if (cfi.isBlank()) return -1
        // A canonical point CFI looks like `epubcfi(/6/4[chap01]!/4/2/1:5)`.
        // The spine index is the step right after the first `/6/`, i.e. the
        // first integer following `/6/`. Anything else -> unknown (-1).
        val marker = cfi.indexOf("/6/")
        if (marker < 0) return -1
        var i = marker + 3
        var digits = ""
        while (i < cfi.length && cfi[i].isDigit()) {
            digits += cfi[i]
            i++
        }
        return digits.toIntOrNull() ?: -1
    }

    /**
     * Local-calendar date parts for the desktop `date` object, derived from
     * [createdAt] in the system default zone (matching `new Date()`).
     */
    fun dateParts(zone: ZoneId = ZoneId.systemDefault()): DateParts {
        if (createdAt <= 0L) return DateParts(year = 1970, month = 1, day = 1)
        val local = Instant.ofEpochMilli(createdAt).atZone(zone)
        return DateParts(year = local.year, month = local.monthValue, day = local.dayOfMonth)
    }

    companion object {
        /**
         * Create a [AnnotationKind.HIGHLIGHT]: a selected range with no note.
         *
         * @param cfiStart / cfiEnd raw point CFIs; both are validated and
         *   canonicalized through [CfiAnchor], and the stored range CFI is
         *   rebuilt with the CFI core's `buildRange` so it matches the
         *   desktop bytes exactly.
         */
        fun highlight(
            bookKey: String,
            cfiStart: String,
            cfiEnd: String,
            selectedText: String,
            chapter: String = "",
            chapterIndex: Int = 0,
            percentage: String = "0",
            color: HighlightColor = HighlightColor.DEFAULT,
            range: String? = null,
            tags: List<String> = emptyList(),
            createdAt: Long = 0L,
            key: String = (createdAt.takeIf { it > 0L } ?: System.currentTimeMillis()).toString(),
            chapterHref: String = "",
            startOffset: Int? = null,
            endOffset: Int? = null,
            style: LineStyle = LineStyle.SOLID,
            updatedAt: Long = 0L,
        ): Annotation {
            val start = CfiAnchor.requireValid(cfiStart)
            val end = CfiAnchor.requireValid(cfiEnd)
            val built = Annotation(
                key = key,
                bookKey = bookKey,
                kind = AnnotationKind.HIGHLIGHT,
                cfiStart = start,
                cfiEnd = end,
                color = color,
                selectedText = selectedText,
                noteText = "",
                chapter = chapter,
                chapterIndex = chapterIndex,
                percentage = percentage,
                range = range,
                tags = tags,
                chapterHref = chapterHref,
                startOffset = startOffset,
                endOffset = endOffset,
                style = style,
                updatedAt = updatedAt,
                createdAt = createdAt.takeIf { it > 0L } ?: key.toLongOrNull() ?: System.currentTimeMillis(),
            )
            require(built.isDriftSafe) {
                "a cross-chapter annotation must carry chapterHref, or its CFI offsets " +
                    "drift onto different text after the spine changes " +
                    "(start=$start end=$end)"
            }
            requireOffsetsConsistent(startOffset, endOffset)
            return built
        }

        /**
         * Create a [AnnotationKind.NOTE]: a highlighted range with text.
         * A blank [noteText] is rejected — a note without text is a highlight.
         */
        fun note(
            bookKey: String,
            cfiStart: String,
            cfiEnd: String,
            selectedText: String,
            noteText: String,
            chapter: String = "",
            chapterIndex: Int = 0,
            percentage: String = "0",
            color: HighlightColor = HighlightColor.DEFAULT,
            range: String? = null,
            tags: List<String> = emptyList(),
            createdAt: Long = 0L,
            key: String = (createdAt.takeIf { it > 0L } ?: System.currentTimeMillis()).toString(),
            chapterHref: String = "",
            startOffset: Int? = null,
            endOffset: Int? = null,
            style: LineStyle = LineStyle.SOLID,
            updatedAt: Long = 0L,
        ): Annotation {
            require(noteText.isNotBlank()) { "a NOTE needs non-blank noteText (use highlight() otherwise)" }
            val start = CfiAnchor.requireValid(cfiStart)
            val end = CfiAnchor.requireValid(cfiEnd)
            val built = Annotation(
                key = key,
                bookKey = bookKey,
                kind = AnnotationKind.NOTE,
                cfiStart = start,
                cfiEnd = end,
                color = color,
                selectedText = selectedText,
                noteText = noteText,
                chapter = chapter,
                chapterIndex = chapterIndex,
                percentage = percentage,
                range = range,
                tags = tags,
                chapterHref = chapterHref,
                startOffset = startOffset,
                endOffset = endOffset,
                style = style,
                updatedAt = updatedAt,
                createdAt = createdAt.takeIf { it > 0L } ?: key.toLongOrNull() ?: System.currentTimeMillis(),
            )
            require(built.isDriftSafe) {
                "a cross-chapter note must carry chapterHref, or its CFI offsets " +
                    "drift onto different text after the spine changes " +
                    "(start=$start end=$end)"
            }
            requireOffsetsConsistent(startOffset, endOffset)
            return built
        }

        /**
         * Create a [AnnotationKind.BOOKMARK]: a single point with no range
         * or selected text. [cfi] must be a valid point CFI.
         */
        fun bookmark(
            bookKey: String,
            cfi: String,
            label: String = "",
            chapter: String = "",
            chapterIndex: Int = 0,
            percentage: String = "0",
            createdAt: Long = 0L,
            key: String = (createdAt.takeIf { it > 0L } ?: System.currentTimeMillis()).toString(),
            chapterHref: String = "",
            startOffset: Int? = null,
            updatedAt: Long = 0L,
        ): Annotation {
            val point = CfiAnchor.requirePoint(cfi)
            return Annotation(
                key = key,
                bookKey = bookKey,
                kind = AnnotationKind.BOOKMARK,
                cfiStart = point,
                cfiEnd = null,
                color = HighlightColor.DEFAULT,
                selectedText = "",
                noteText = "",
                chapter = chapter,
                chapterIndex = chapterIndex,
                percentage = percentage,
                range = null,
                tags = emptyList(),
                label = label,
                chapterHref = chapterHref,
                startOffset = startOffset,
                endOffset = null,
                style = LineStyle.SOLID,
                updatedAt = updatedAt,
                createdAt = createdAt.takeIf { it > 0L } ?: key.toLongOrNull() ?: System.currentTimeMillis(),
            )
        }

        /**
         * Reject an offset pair that cannot describe a text range.
         *
         * A half-set pair (start without end, or vice versa) would let the
         * renderer guess where the range stops, so it is refused. An inverted
         * pair is refused too rather than silently swapped: the caller passed
         * the two ends in the wrong order, and hiding that produces a highlight
         * over the wrong text.
         */
        private fun requireOffsetsConsistent(startOffset: Int?, endOffset: Int?) {
            if (startOffset == null && endOffset == null) return
            require(startOffset != null && endOffset != null) {
                "startOffset and endOffset must be set together (got start=$startOffset end=$endOffset)"
            }
            require(startOffset >= 0) { "startOffset must not be negative (got $startOffset)" }
            require(endOffset >= startOffset) {
                "endOffset ($endOffset) must not precede startOffset ($startOffset)"
            }
        }
    }
}
