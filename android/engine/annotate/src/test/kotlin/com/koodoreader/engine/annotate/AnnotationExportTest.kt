package com.koodoreader.engine.annotate

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * P0-6 item 5: export as text / Markdown / JSON / clipboard / share card, with
 * overlapping ranges written out SEPARATELY.
 */
class AnnotationExportTest {

    private val runA = "epubcfi(/6/4!/4/2/1:0)"
    private val runAEnd = "epubcfi(/6/4!/4/2/1:10)"
    private val runB = "epubcfi(/6/4!/4/2/1:20)"
    private val runBEnd = "epubcfi(/6/4!/4/2/1:30)"

    private fun hl(
        key: String,
        start: String,
        end: String,
        text: String,
        createdAt: Long,
        note: String = "",
        chapter: String = "Chapter 1",
        tags: List<String> = emptyList(),
    ): Annotation =
        if (note.isBlank()) {
            Annotation.highlight(
                key = key,
                bookKey = "b1",
                cfiStart = start,
                cfiEnd = end,
                selectedText = text,
                chapter = chapter,
                createdAt = createdAt,
                tags = tags,
            )
        } else {
            Annotation.note(
                key = key,
                bookKey = "b1",
                cfiStart = start,
                cfiEnd = end,
                selectedText = text,
                noteText = note,
                chapter = chapter,
                createdAt = createdAt,
                tags = tags,
            )
        }

    private fun entry(a: Annotation, title: String = "Book", author: String = "Author") =
        AnnotationExport.Entry(a, title, author)

    // ── overlapping ranges are exported separately ────────────────────────

    @Test
    fun `two overlapping annotations produce two entries, never one`() {
        val first = hl("k1", runA, runAEnd, "same words", 100L)
        val second = hl("k2", runA, runAEnd, "same words", 200L, note = "my thought")
        val text = AnnotationExport.export(
            listOf(entry(first), entry(second)),
            AnnotationExport.Format.TEXT,
        )
        assertEquals(
            2,
            Regex("same words").findAll(text).count(),
            "each overlapping annotation must be written out on its own",
        )
        assertTrue(text.contains("my thought"), "the second annotation's note must survive")
    }

    @Test
    fun `overlapping annotations are adjacent in position order`() {
        val later = hl("k2", runB, runBEnd, "second run", 200L)
        val earlier = hl("k1", runA, runAEnd, "first run", 300L)
        val ordered = AnnotationExport.order(listOf(entry(later), entry(earlier)))
        assertEquals(listOf("k1", "k2"), ordered.map { it.annotation.key })
    }

    @Test
    fun `json keeps one object per overlapping annotation`() {
        val first = hl("k1", runA, runAEnd, "same words", 100L)
        val second = hl("k2", runA, runAEnd, "same words", 200L)
        val json = AnnotationExport.export(
            listOf(entry(first), entry(second)),
            AnnotationExport.Format.JSON,
        )
        assertEquals(2, Regex("\"key\"").findAll(json).count())
        assertTrue(json.contains("\"k1\""))
        assertTrue(json.contains("\"k2\""))
    }

    // ── ordering ──────────────────────────────────────────────────────────

    @Test
    fun `position order reads like the book`() {
        val a = hl("k1", runA, runAEnd, "a", 500L)
        val b = hl("k2", runB, runBEnd, "b", 100L)
        val ordered = AnnotationExport.order(listOf(entry(b), entry(a)))
        assertEquals(listOf("k1", "k2"), ordered.map { it.annotation.key })
    }

    @Test
    fun `created order is chronological`() {
        val a = hl("k1", runA, runAEnd, "a", 500L)
        val b = hl("k2", runB, runBEnd, "b", 100L)
        val ordered = AnnotationExport.order(
            listOf(entry(a), entry(b)),
            AnnotationExport.Order.CREATED,
        )
        assertEquals(listOf("k2", "k1"), ordered.map { it.annotation.key })
    }

    @Test
    fun `order is deterministic for annotations created in the same millisecond`() {
        val a = hl("k-b", runA, runAEnd, "a", 100L)
        val b = hl("k-a", runA, runAEnd, "b", 100L)
        val first = AnnotationExport.order(listOf(entry(a), entry(b))).map { it.annotation.key }
        val second = AnnotationExport.order(listOf(entry(b), entry(a))).map { it.annotation.key }
        assertEquals(first, second)
    }

    @Test
    fun `ordering never drops an entry`() {
        val entries = listOf(
            entry(hl("k1", runA, runAEnd, "a", 100L)),
            entry(hl("k2", runA, runAEnd, "b", 100L)),
            entry(hl("k3", runB, runBEnd, "c", 200L)),
        )
        assertEquals(3, AnnotationExport.order(entries).size)
    }

    // ── text ──────────────────────────────────────────────────────────────

    @Test
    fun `text export groups by chapter`() {
        val a = hl("k1", runA, runAEnd, "first", 100L, chapter = "Chapter 1")
        val b = hl("k2", runB, runBEnd, "second", 200L, chapter = "Chapter 2")
        val text = AnnotationExport.export(
            listOf(entry(a), entry(b)),
            AnnotationExport.Format.TEXT,
        )
        assertTrue(text.contains("== Chapter 1 =="))
        assertTrue(text.contains("== Chapter 2 =="))
        assertTrue(text.indexOf("Chapter 1") < text.indexOf("Chapter 2"))
    }

    @Test
    fun `text export of nothing is empty, not an exception`() {
        val text = AnnotationExport.export(emptyList(), AnnotationExport.Format.TEXT)
        assertTrue(text.isBlank())
    }

    // ── markdown ──────────────────────────────────────────────────────────

    @Test
    fun `markdown blockquotes the excerpt and bolds the note`() {
        val a = hl("k1", runA, runAEnd, "quoted words", 100L, note = "my thought")
        val md = AnnotationExport.export(listOf(entry(a)), AnnotationExport.Format.MARKDOWN)
        assertTrue(md.contains("> quoted words"))
        assertTrue(md.contains("**Note:** my thought"))
        assertTrue(md.contains("## Book"))
        assertTrue(md.contains("*Author*"))
    }

    @Test
    fun `markdown groups by book`() {
        val a = hl("k1", runA, runAEnd, "a", 100L)
        val b = hl("k2", runB, runBEnd, "b", 200L)
        val md = AnnotationExport.export(
            listOf(entry(a, "Book One"), entry(b, "Book Two")),
            AnnotationExport.Format.MARKDOWN,
        )
        assertTrue(md.contains("## Book One"))
        assertTrue(md.contains("## Book Two"))
    }

    @Test
    fun `markdown escapes nothing away from the excerpt`() {
        // A multi-line excerpt must stay a blockquote on every line.
        val a = hl("k1", runA, runAEnd, "line one\nline two", 100L)
        val md = AnnotationExport.export(listOf(entry(a)), AnnotationExport.Format.MARKDOWN)
        assertTrue(md.contains("> line one"))
        assertTrue(md.contains("> line two"))
    }

    // ── json ──────────────────────────────────────────────────────────────

    @Test
    fun `json carries every model field`() {
        val a = Annotation.highlight(
            key = "k1",
            bookKey = "b1",
            cfiStart = runA,
            cfiEnd = runAEnd,
            selectedText = "text",
            chapter = "Chapter 1",
            chapterIndex = 4,
            percentage = "0.5",
            color = HighlightColor.GREEN,
            tags = listOf("t1", "t2"),
            createdAt = 100L,
            chapterHref = "OEBPS/chapter/01.xhtml",
            startOffset = 10,
            endOffset = 20,
            style = LineStyle.DASHED,
            updatedAt = 150L,
        )
        val json = AnnotationExport.export(listOf(entry(a)), AnnotationExport.Format.JSON)
        assertTrue(json.contains("\"chapterHref\":\"OEBPS/chapter/01.xhtml\""))
        assertTrue(json.contains("\"style\":\"dashed\""))
        assertTrue(json.contains("\"startOffset\":10"))
        assertTrue(json.contains("\"endOffset\":20"))
        assertTrue(json.contains("\"updatedAt\":150"))
        assertTrue(json.contains("\"chapterIndex\":4"))
        assertTrue(json.contains("\"t1\""))
        assertTrue(json.contains("\"t2\""))
    }

    @Test
    fun `json null offsets stay null`() {
        // "" would be indistinguishable from offset 0 for a consumer.
        val a = hl("k1", runA, runAEnd, "text", 100L)
        val json = AnnotationExport.export(listOf(entry(a)), AnnotationExport.Format.JSON)
        assertTrue(json.contains("\"startOffset\":null"))
        assertTrue(json.contains("\"endOffset\":null"))
    }

    @Test
    fun `json of nothing is an empty array`() {
        assertEquals("[]", AnnotationExport.export(emptyList(), AnnotationExport.Format.JSON))
    }

    @Test
    fun `json escapes quotes and newlines`() {
        val a = hl("k1", runA, runAEnd, "he said \"hi\"\nthen left", 100L)
        val json = AnnotationExport.export(listOf(entry(a)), AnnotationExport.Format.JSON)
        assertFalse(json.contains("\n"), "a raw newline would break the JSON")
        assertTrue(json.contains("\\\"hi\\\""))
        assertTrue(json.contains("\\n"))
    }

    @Test
    fun `json survives a parse round-trip`() {
        val a = hl("k1", runA, runAEnd, "text with \"quotes\"", 100L, note = "note")
        val json = AnnotationExport.export(listOf(entry(a)), AnnotationExport.Format.JSON)
        val parsed = parseJson(json)
        assertTrue(parsed is JsonValue.JsonArray)
        val first = (parsed as JsonValue.JsonArray).items.first()
        assertTrue(first is JsonValue.JsonObject)
        assertEquals("text with \"quotes\"", (first as JsonValue.JsonObject)["selectedText"].asString())
    }

    // ── clipboard ─────────────────────────────────────────────────────────

    @Test
    fun `clipboard is one line per annotation with no headings`() {
        val a = hl("k1", runA, runAEnd, "quote", 100L, note = "thought")
        val b = hl("k2", runB, runBEnd, "other", 200L)
        val text = AnnotationExport.export(
            listOf(entry(a), entry(b)),
            AnnotationExport.Format.CLIPBOARD,
        )
        assertEquals(2, text.lines().size)
        assertTrue(text.contains("\"quote\" — thought"))
        assertTrue(text.contains("\"other\""))
        assertFalse(text.contains("Chapter"), "a paste must carry no scaffolding")
        assertFalse(text.contains("##"), "a paste must carry no markdown headings")
    }

    @Test
    fun `clipboard flattens newlines so one annotation stays one line`() {
        val a = hl("k1", runA, runAEnd, "line one\nline two", 100L)
        val text = AnnotationExport.export(listOf(entry(a)), AnnotationExport.Format.CLIPBOARD)
        assertEquals(1, text.lines().size)
        assertTrue(text.contains("line one line two"))
    }

    @Test
    fun `clipboard of nothing is empty`() {
        assertTrue(AnnotationExport.export(emptyList(), AnnotationExport.Format.CLIPBOARD).isEmpty())
    }

    // ── share card ────────────────────────────────────────────────────────

    @Test
    fun `card spec carries the layout and the content`() {
        val a = Annotation.highlight(
            key = "k1",
            bookKey = "b1",
            cfiStart = runA,
            cfiEnd = runAEnd,
            selectedText = "quoted",
            chapter = "Chapter 1",
            color = HighlightColor.GREEN,
            createdAt = 100L,
        )
        val spec = AnnotationExport.cardFor(entry(a, "Book", "Author"))!!
        assertEquals("Book", spec.title)
        assertEquals("Author", spec.author)
        assertEquals("Chapter 1", spec.chapter)
        assertEquals("quoted", spec.excerpt)
        assertEquals(HighlightPalette.argb(HighlightColor.GREEN), spec.accentArgb)
        assertEquals("1970-01-01", spec.dateLabel)
    }

    @Test
    fun `card spec dimensions are all positive and finite`() {
        val a = hl("k1", runA, runAEnd, "quoted", 100L, note = "n")
        val spec = AnnotationExport.cardFor(entry(a))!!
        listOf(
            spec.widthDp, spec.paddingDp, spec.excerptFontSp,
            spec.noteFontSp, spec.metaFontSp, spec.cornerRadiusDp,
        ).forEach { assertTrue(it > 0, "card dimension must be positive, got $it") }
    }

    @Test
    fun `card spec is null for an annotation with nothing to show`() {
        val empty = Annotation.bookmark(key = "bm", bookKey = "b1", cfi = runA, createdAt = 100L)
        assertNull(AnnotationExport.cardFor(entry(empty)))
    }

    @Test
    fun `card text export renders every entry`() {
        val a = hl("k1", runA, runAEnd, "quoted", 100L)
        val b = hl("k2", runB, runBEnd, "other", 200L)
        val text = AnnotationExport.export(
            listOf(entry(a), entry(b)),
            AnnotationExport.Format.CARD,
        )
        assertTrue(text.contains("quoted"))
        assertTrue(text.contains("other"))
    }

    // ── every format handles the empty set ────────────────────────────────

    @Test
    fun `no format throws on an empty export`() {
        AnnotationExport.Format.entries.forEach { format ->
            AnnotationExport.export(emptyList(), format)
        }
    }
}
