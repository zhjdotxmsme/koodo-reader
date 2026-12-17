package com.koodoreader.engine.annotate

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * P0-6 item 2: overlapping annotations must be layered, never merged, and a
 * tap must return every covering annotation so none becomes unreachable.
 */
class AnnotationOverlapTest {

    // Three runs inside spine item 4: [0..10] [20..30] [40..50].
    private val aStart = "epubcfi(/6/4!/4/2/1:0)"
    private val aEnd = "epubcfi(/6/4!/4/2/1:10)"
    private val bStart = "epubcfi(/6/4!/4/2/1:20)"
    private val bEnd = "epubcfi(/6/4!/4/2/1:30)"
    private val cStart = "epubcfi(/6/4!/4/2/1:40)"
    private val cEnd = "epubcfi(/6/4!/4/2/1:50)"

    private fun hl(
        key: String,
        start: String,
        end: String,
        createdAt: Long,
        note: String = "",
    ): Annotation =
        if (note.isBlank()) {
            Annotation.highlight(
                key = key,
                bookKey = "b",
                cfiStart = start,
                cfiEnd = end,
                selectedText = "t",
                createdAt = createdAt,
            )
        } else {
            Annotation.note(
                key = key,
                bookKey = "b",
                cfiStart = start,
                cfiEnd = end,
                selectedText = "t",
                noteText = note,
                createdAt = createdAt,
            )
        }

    // ── covering: a tap must reach every overlapping annotation ───────────

    @Test
    fun `two annotations on the same range are both returned`() {
        val older = hl("k1", aStart, aEnd, 100L)
        val newer = hl("k2", aStart, aEnd, 200L, note = "second thought")
        val hits = AnnotationOverlap.covering(listOf(older, newer), aStart, aEnd)
        assertEquals(2, hits.size, "both annotations must stay reachable")
        assertEquals(listOf("k1", "k2"), hits.map { it.key })
    }

    @Test
    fun `partially overlapping ranges both cover the shared part`() {
        val first = hl("k1", aStart, bEnd, 100L)
        val second = hl("k2", bStart, cEnd, 200L)
        // Query only the shared middle run.
        val hits = AnnotationOverlap.covering(listOf(first, second), bStart, bEnd)
        assertEquals(2, hits.size)
    }

    @Test
    fun `disjoint ranges do not cover each other`() {
        val first = hl("k1", aStart, aEnd, 100L)
        val second = hl("k2", bStart, bEnd, 200L)
        assertEquals(listOf("k1"), AnnotationOverlap.covering(listOf(first, second), aStart, aEnd).map { it.key })
        assertEquals(listOf("k2"), AnnotationOverlap.covering(listOf(first, second), bStart, bEnd).map { it.key })
    }

    @Test
    fun `touching endpoints count as overlapping`() {
        // A zero-length selection exactly on a boundary is shared by both, so
        // treating it as disjoint would make one annotation un-tappable.
        val first = hl("k1", aStart, aEnd, 100L)
        val second = hl("k2", aEnd, bEnd, 200L)
        val hits = AnnotationOverlap.covering(listOf(first, second), aEnd, aEnd)
        assertEquals(2, hits.size, "a point on a shared boundary must reach both")
    }

    @Test
    fun `bookmarks are never returned by a range query`() {
        val mark = Annotation.bookmark(
            key = "bm",
            bookKey = "b",
            cfi = aStart,
            createdAt = 100L,
        )
        val highlight = hl("k1", aStart, aEnd, 200L)
        val hits = AnnotationOverlap.covering(listOf(mark, highlight), aStart, aEnd)
        assertEquals(listOf("k1"), hits.map { it.key })
    }

    @Test
    fun `a blank query returns nothing rather than everything`() {
        val a = hl("k1", aStart, aEnd, 100L)
        assertTrue(AnnotationOverlap.covering(listOf(a), "", aEnd).isEmpty())
        assertTrue(AnnotationOverlap.covering(listOf(a), aStart, "").isEmpty())
    }

    @Test
    fun `an unparseable cfi degrades to a miss instead of throwing`() {
        val a = hl("k1", aStart, aEnd, 100L)
        val hits = AnnotationOverlap.covering(listOf(a), "not-a-cfi", "also-not-a-cfi")
        assertTrue(hits.isEmpty())
    }

    // ── coveringPoint ─────────────────────────────────────────────────────

    @Test
    fun `a plain tap inside a range reaches it`() {
        val a = hl("k1", aStart, aEnd, 100L)
        val inside = "epubcfi(/6/4!/4/2/1:5)"
        assertEquals(listOf("k1"), AnnotationOverlap.coveringPoint(listOf(a), inside).map { it.key })
    }

    @Test
    fun `a tap in overlapping ranges reaches both`() {
        val first = hl("k1", aStart, bEnd, 100L)
        val second = hl("k2", bStart, cEnd, 200L)
        val shared = "epubcfi(/6/4!/4/2/1:25)"
        assertEquals(2, AnnotationOverlap.coveringPoint(listOf(first, second), shared).size)
    }

    @Test
    fun `a tap outside every range reaches none`() {
        val a = hl("k1", aStart, aEnd, 100L)
        assertTrue(AnnotationOverlap.coveringPoint(listOf(a), bStart).isEmpty())
    }

    // ── layerOrder: stable, newest on top ─────────────────────────────────

    @Test
    fun `layer order is oldest first so the newest paints on top`() {
        val newer = hl("k2", aStart, aEnd, 200L)
        val older = hl("k1", aStart, aEnd, 100L)
        assertEquals(
            listOf("k1", "k2"),
            AnnotationOverlap.layerOrder(listOf(newer, older)).map { it.key },
        )
    }

    @Test
    fun `layer order is total for annotations created in the same millisecond`() {
        // A batch import writes many rows with the same timestamp; without a
        // tiebreak the order could change between recompositions and flicker.
        val a = hl("k-b", aStart, aEnd, 100L)
        val b = hl("k-a", aStart, aEnd, 100L)
        val first = AnnotationOverlap.layerOrder(listOf(a, b)).map { it.key }
        val second = AnnotationOverlap.layerOrder(listOf(b, a)).map { it.key }
        assertEquals(first, second, "order must not depend on input order")
        assertEquals(listOf("k-a", "k-b"), first)
    }

    // ── overlapsAny ───────────────────────────────────────────────────────

    @Test
    fun `overlapsAny detects an existing annotation on the same words`() {
        val existing = hl("k1", aStart, aEnd, 100L)
        val candidate = hl("k2", aStart, aEnd, 200L)
        assertTrue(AnnotationOverlap.overlapsAny(listOf(existing), candidate))
    }

    @Test
    fun `overlapsAny ignores the annotation itself`() {
        val only = hl("k1", aStart, aEnd, 100L)
        assertFalse(
            AnnotationOverlap.overlapsAny(listOf(only), only),
            "re-saving an annotation must not report it as overlapping itself",
        )
    }

    @Test
    fun `overlapsAny is false for a disjoint candidate`() {
        val existing = hl("k1", aStart, aEnd, 100L)
        val candidate = hl("k2", bStart, bEnd, 200L)
        assertFalse(AnnotationOverlap.overlapsAny(listOf(existing), candidate))
    }

    // ── clusters ──────────────────────────────────────────────────────────

    @Test
    fun `a chain of overlaps forms one cluster`() {
        // A overlaps B, B overlaps C, A and C do not overlap directly.
        val a = hl("k1", aStart, bEnd, 100L)
        val b = hl("k2", bStart, cEnd, 200L)
        val c = hl("k3", cStart, "epubcfi(/6/4!/4/2/1:60)", 300L)
        val clusters = AnnotationOverlap.clusters(listOf(a, b, c))
        assertEquals(1, clusters.size, "transitive overlap must not split the stack")
        assertEquals(3, clusters[0].size)
    }

    @Test
    fun `disjoint annotations form separate clusters`() {
        val a = hl("k1", aStart, aEnd, 100L)
        val b = hl("k2", bStart, bEnd, 200L)
        val clusters = AnnotationOverlap.clusters(listOf(a, b))
        assertEquals(2, clusters.size)
        assertEquals(listOf("k1"), clusters[0].map { it.key })
        assertEquals(listOf("k2"), clusters[1].map { it.key })
    }

    @Test
    fun `two annotations on the identical range cluster together`() {
        val a = hl("k1", aStart, aEnd, 100L)
        val b = hl("k2", aStart, aEnd, 200L, note = "note")
        val clusters = AnnotationOverlap.clusters(listOf(a, b))
        assertEquals(1, clusters.size)
        assertEquals(2, clusters[0].size)
    }

    @Test
    fun `clusters exclude bookmarks and points`() {
        val mark = Annotation.bookmark(key = "bm", bookKey = "b", cfi = aStart, createdAt = 100L)
        val a = hl("k1", aStart, aEnd, 200L)
        val clusters = AnnotationOverlap.clusters(listOf(mark, a))
        assertEquals(1, clusters.size)
        assertEquals(listOf("k1"), clusters[0].map { it.key })
    }

    @Test
    fun `clusters never lose an annotation`() {
        // Whatever the overlap shape, every range annotation must land in
        // exactly one cluster — a dropped annotation is an unreachable note.
        val annotations = listOf(
            hl("k1", aStart, aEnd, 100L),
            hl("k2", aStart, bEnd, 200L),
            hl("k3", bStart, bEnd, 300L),
            hl("k4", cStart, cEnd, 400L),
            hl("k5", aStart, aEnd, 500L),
        )
        val clusters = AnnotationOverlap.clusters(annotations)
        val flattened = clusters.flatten().map { it.key }
        assertEquals(annotations.size, flattened.size)
        assertEquals(annotations.map { it.key }.toSet(), flattened.toSet())
        assertEquals(flattened.size, flattened.toSet().size, "no annotation may appear twice")
    }

    @Test
    fun `empty input yields no clusters`() {
        assertTrue(AnnotationOverlap.clusters(emptyList()).isEmpty())
    }
}
