package com.koodoreader.engine.annotate

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * P0-6: the four fields added to [Annotation] on top of the desktop-aligned
 * model — [Annotation.chapterHref], [Annotation.startOffset] /
 * [Annotation.endOffset], [Annotation.style] and [Annotation.updatedAt].
 *
 * Two things are pinned here:
 *
 * 1. They survive the desktop/backup round-trip. The `notes` / `bookmarks`
 *    tables are frozen by schema.lock, so there is no column for them — they
 *    ride in the `cfi` column's recordLocation JSON, next to the pre-existing
 *    `cfiEnd` extension.
 * 2. A cross-chapter annotation without a `chapterHref` is REFUSED at creation.
 *    That is the whole point of the field: a CFI's numeric offsets only mean
 *    something inside the spine item they were made in, so without an href the
 *    anchor drifts onto different text after a re-import.
 */
class AnnotationP06FieldsTest {

    // ── defaults: a pre-P0-6 row keeps rendering identically ──────────────

    @Test
    fun `new fields default to neutral values`() {
        val a = Annotation.highlight(
            bookKey = "b",
            cfiStart = "epubcfi(/6/4!/4/2/1:0)",
            cfiEnd = "epubcfi(/6/4!/4/2/2:5)",
            selectedText = "x",
        )
        assertEquals("", a.chapterHref)
        assertNull(a.startOffset)
        assertNull(a.endOffset)
        assertEquals(LineStyle.SOLID, a.style)
        assertEquals(0L, a.updatedAt)
    }

    @Test
    fun `unknown style key falls back to solid`() {
        assertEquals(LineStyle.SOLID, LineStyle.fromKey(null))
        assertEquals(LineStyle.SOLID, LineStyle.fromKey("wavy"))
        assertEquals(LineStyle.DASHED, LineStyle.fromKey("dashed"))
    }

    // ── round-trip through the desktop record ──────────────────────────────

    @Test
    fun `all four fields survive a desktop round-trip`() {
        val original = Annotation.highlight(
            key = "1700000000000",
            bookKey = "book-abc",
            cfiStart = "epubcfi(/6/4[chap01ref]!/4/2/1:0)",
            cfiEnd = "epubcfi(/6/4[chap01ref]!/4/2/2:10)",
            selectedText = "selected passage",
            createdAt = 1700000000000L,
            chapterHref = "OEBPS/chapter/01.xhtml",
            startOffset = 120,
            endOffset = 180,
            style = LineStyle.DASHED,
            updatedAt = 1700000009999L,
        )

        val decoded = AnnotationCodec.decode(AnnotationCodec.encode(original))

        assertEquals("OEBPS/chapter/01.xhtml", decoded.chapterHref)
        assertEquals(120, decoded.startOffset)
        assertEquals(180, decoded.endOffset)
        assertEquals(LineStyle.DASHED, decoded.style)
        assertEquals(1700000009999L, decoded.updatedAt)
    }

    @Test
    fun `note round-trip keeps the fields`() {
        val original = Annotation.note(
            key = "1700000000001",
            bookKey = "book-abc",
            cfiStart = "epubcfi(/6/4!/4/2/1:0)",
            cfiEnd = "epubcfi(/6/4!/4/2/2:10)",
            selectedText = "passage",
            noteText = "my thought",
            createdAt = 1700000000001L,
            chapterHref = "OEBPS/chapter/02.xhtml",
            style = LineStyle.DASHED,
            updatedAt = 42L,
        )
        val decoded = AnnotationCodec.decode(AnnotationCodec.encode(original))
        assertEquals("OEBPS/chapter/02.xhtml", decoded.chapterHref)
        assertEquals(LineStyle.DASHED, decoded.style)
        assertEquals(42L, decoded.updatedAt)
    }

    @Test
    fun `bookmark round-trip keeps chapterHref and startOffset`() {
        val original = Annotation.bookmark(
            key = "1700000000002",
            bookKey = "book-abc",
            cfi = "epubcfi(/6/4!/4/2/1:0)",
            label = "my mark",
            createdAt = 1700000000002L,
            chapterHref = "OEBPS/chapter/03.xhtml",
            startOffset = 7,
        )
        val decoded = AnnotationCodec.decode(AnnotationCodec.encode(original))
        assertEquals("OEBPS/chapter/03.xhtml", decoded.chapterHref)
        assertEquals(7, decoded.startOffset)
        assertNull(decoded.endOffset)
    }

    @Test
    fun `a record written before P0-6 decodes to the neutral defaults`() {
        // An authentic desktop row: its recordLocation has no P0-6 members.
        val json = """
            {"key":"1700000000003","bookKey":"b","chapter":"C","chapterIndex":0,
             "text":"t","cfi":"{\"cfi\":\"epubcfi(/6/4!/4/2/1:0)\",\"cfiEnd\":\"epubcfi(/6/4!/4/2/2:5)\",\"percentage\":\"0\",\"chapterTitle\":\"C\",\"chapterDocIndex\":0,\"text\":\"t\"}",
             "range":"","notes":"","percentage":"0","color":0,"tag":[]}
        """.trimIndent()
        val decoded = AnnotationCodec.decode(json)
        assertEquals("", decoded.chapterHref)
        assertNull(decoded.startOffset)
        assertNull(decoded.endOffset)
        assertEquals(LineStyle.SOLID, decoded.style)
        assertEquals(0L, decoded.updatedAt)
        // The pre-existing fields still decode. The expectation is derived
        // through CfiAnchor rather than written literally: the CFI core
        // canonicalizes on the way in (`...!/4/2/2:5` collapses to
        // `...!/4/2/2`), and that canonical form is golden-vector tested in
        // :engine:cfi — asserting a hand-written string here would pin this
        // test to a guess about that core instead of to the decode behaviour.
        assertEquals(CfiAnchor.requireValid("epubcfi(/6/4!/4/2/1:0)"), decoded.cfiStart)
        assertEquals(CfiAnchor.requireValid("epubcfi(/6/4!/4/2/2:5)"), decoded.cfiEnd)
    }

    // ── cross-chapter drift (the reason chapterHref exists) ────────────────

    @Test
    fun `same-chapter range is not treated as spanning chapters`() {
        val a = Annotation.highlight(
            bookKey = "b",
            cfiStart = "epubcfi(/6/4[chap01]!/4/2/1:0)",
            cfiEnd = "epubcfi(/6/4[chap01]!/4/2/2:10)",
            selectedText = "x",
        )
        assertFalse(a.spansChapters)
        assertTrue(a.isDriftSafe)
    }

    @Test
    fun `cross-chapter range without chapterHref is refused`() {
        // Spine item 4 -> spine item 6: the numeric offsets after `!` are
        // relative to DIFFERENT documents, so the range cannot be re-resolved.
        val error = assertThrows(IllegalArgumentException::class.java) {
            Annotation.highlight(
                bookKey = "b",
                cfiStart = "epubcfi(/6/4[chap01]!/4/2/1:0)",
                cfiEnd = "epubcfi(/6/6[chap03]!/4/2/1:5)",
                selectedText = "x",
                chapterHref = "",
            )
        }
        assertTrue(
            error.message!!.contains("chapterHref"),
            "the refusal must name the missing field, got: ${error.message}",
        )
    }

    @Test
    fun `cross-chapter range WITH chapterHref is accepted`() {
        val a = Annotation.highlight(
            bookKey = "b",
            cfiStart = "epubcfi(/6/4[chap01]!/4/2/1:0)",
            cfiEnd = "epubcfi(/6/6[chap03]!/4/2/1:5)",
            selectedText = "x",
            chapterHref = "OEBPS/chapter/01.xhtml",
        )
        assertTrue(a.spansChapters)
        assertTrue(a.isDriftSafe)
        assertEquals("OEBPS/chapter/01.xhtml", a.chapterHref)
    }

    @Test
    fun `cross-chapter note without chapterHref is refused too`() {
        assertThrows(IllegalArgumentException::class.java) {
            Annotation.note(
                bookKey = "b",
                cfiStart = "epubcfi(/6/4[chap01]!/4/2/1:0)",
                cfiEnd = "epubcfi(/6/6[chap03]!/4/2/1:5)",
                selectedText = "x",
                noteText = "thought",
                chapterHref = "",
            )
        }
    }

    @Test
    fun `cross-chapter detection survives a round-trip`() {
        val original = Annotation.highlight(
            key = "1700000000004",
            bookKey = "b",
            cfiStart = "epubcfi(/6/4[chap01]!/4/2/1:0)",
            cfiEnd = "epubcfi(/6/6[chap03]!/4/2/1:5)",
            selectedText = "x",
            createdAt = 1700000000004L,
            chapterHref = "OEBPS/chapter/01.xhtml",
        )
        val decoded = AnnotationCodec.decode(AnnotationCodec.encode(original))
        assertTrue(decoded.spansChapters)
        assertTrue(decoded.isDriftSafe)
    }

    @Test
    fun `a bookmark never spans chapters`() {
        val b = Annotation.bookmark(bookKey = "b", cfi = "epubcfi(/6/4!/4/2/1:0)")
        assertFalse(b.spansChapters)
        assertTrue(b.isDriftSafe)
    }

    // ── offset pair invariants ─────────────────────────────────────────────

    @Test
    fun `half-set offset pair is refused`() {
        assertThrows(IllegalArgumentException::class.java) {
            Annotation.highlight(
                bookKey = "b",
                cfiStart = "epubcfi(/6/4!/4/2/1:0)",
                cfiEnd = "epubcfi(/6/4!/4/2/2:5)",
                selectedText = "x",
                startOffset = 10,
                endOffset = null,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            Annotation.highlight(
                bookKey = "b",
                cfiStart = "epubcfi(/6/4!/4/2/1:0)",
                cfiEnd = "epubcfi(/6/4!/4/2/2:5)",
                selectedText = "x",
                startOffset = null,
                endOffset = 20,
            )
        }
    }

    @Test
    fun `inverted offset pair is refused rather than silently swapped`() {
        assertThrows(IllegalArgumentException::class.java) {
            Annotation.highlight(
                bookKey = "b",
                cfiStart = "epubcfi(/6/4!/4/2/1:0)",
                cfiEnd = "epubcfi(/6/4!/4/2/2:5)",
                selectedText = "x",
                startOffset = 50,
                endOffset = 10,
            )
        }
    }

    @Test
    fun `negative startOffset is refused`() {
        assertThrows(IllegalArgumentException::class.java) {
            Annotation.highlight(
                bookKey = "b",
                cfiStart = "epubcfi(/6/4!/4/2/1:0)",
                cfiEnd = "epubcfi(/6/4!/4/2/2:5)",
                selectedText = "x",
                startOffset = -1,
                endOffset = 5,
            )
        }
    }

    @Test
    fun `a zero-length offset range is accepted`() {
        // start == end is a legitimate caret position, not an inversion.
        val a = Annotation.highlight(
            bookKey = "b",
            cfiStart = "epubcfi(/6/4!/4/2/1:0)",
            cfiEnd = "epubcfi(/6/4!/4/2/2:5)",
            selectedText = "x",
            startOffset = 10,
            endOffset = 10,
        )
        assertEquals(10, a.startOffset)
        assertEquals(10, a.endOffset)
    }

    // ── Room path: documented, not silent ──────────────────────────────────

    @Test
    fun `room row path keeps cfi bare so the native renderer still matches`() {
        // The Android renderer consumes the Room `cfi` column directly. If
        // this ever started emitting recordLocation JSON, every existing
        // highlight would stop matching.
        val a = Annotation.highlight(
            key = "1700000000005",
            bookKey = "b",
            cfiStart = "epubcfi(/6/4!/4/2/1:0)",
            cfiEnd = "epubcfi(/6/4!/4/2/2:5)",
            selectedText = "x",
            createdAt = 1700000000005L,
            chapterHref = "OEBPS/chapter/01.xhtml",
        )
        val row = AnnotationCodec.toNoteRow(a)
        assertTrue(CfiAnchor.isRange(row.cfi!!), "Room cfi must stay a bare canonical range CFI")
        assertFalse(row.cfi!!.contains("cfiEnd"), "Room cfi must not be wrapped in recordLocation JSON")
        assertNotNull(AnnotationCodec.noteRowToAnnotation(row))
    }
}
