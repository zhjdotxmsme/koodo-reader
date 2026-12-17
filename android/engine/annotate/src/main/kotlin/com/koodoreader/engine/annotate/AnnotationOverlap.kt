package com.koodoreader.engine.annotate

/**
 * Overlapping annotations (P0-6 item 2).
 *
 * ## Why this exists
 *
 * The reader historically assumed **one highlight per text range**: the
 * selection sheet asks [AnnotationStore.isHighlighted] and, if true, offers
 * "Delete" instead of the colour chips. That made a second annotation on the
 * same words impossible — which is wrong, because two notes about the same
 * sentence are a normal thing to want.
 *
 * So overlapping is allowed, and the consequences are handled here:
 *
 * 1. **Layering, never merging.** Two annotations covering the same run are
 *    both kept and both drawn. Collapsing them into one would destroy the
 *    user's data; drawing them as one blended band would hide the fact that
 *    there are two. [layerOrder] gives a stable paint order instead.
 * 2. **A tap must return every covering annotation.** A single-hit lookup
 *    would make the "other" note unreachable, so [covering] returns all of
 *    them and the caller shows a chooser when there is more than one.
 *
 * ## Position discipline
 *
 * Every comparison goes through [CfiAnchor] — never a local CFI parse
 * (ADR-002). [CfiAnchor.overlaps] uses closed intervals, so two ranges that
 * merely touch at an endpoint still count as overlapping: a zero-length point
 * sitting exactly on a boundary is shared by both, and treating it as
 * disjoint would make one of them un-tappable.
 */
object AnnotationOverlap {

    /**
     * Paint order for a set of annotations covering the same text.
     *
     * Oldest first, so a newer highlight paints ON TOP of an older one — the
     * thing the user just did is the thing they see. Ties on [Annotation.createdAt]
     * (a batch import writes many rows in the same millisecond) fall back to
     * [Annotation.key], and then to the start CFI, so the order is total and
     * stable: without the tiebreaks two annotations created in the same
     * millisecond could swap places between recompositions and flicker.
     */
    fun layerOrder(annotations: List<Annotation>): List<Annotation> =
        annotations.sortedWith(
            compareBy<Annotation> { it.createdAt }
                .thenBy { it.key }
                .thenBy { it.cfiStart },
        )

    /**
     * Every range annotation whose interval covers [start]..[end].
     *
     * Returns ALL of them, in [layerOrder], so a tap on overlapping
     * highlights can offer a chooser. Bookmarks are excluded: they are points,
     * not ranges, and a point "covering" a selection is not meaningful.
     *
     * Point annotations (a selection with no end) are supported by treating
     * them as a zero-length interval at [start].
     */
    fun covering(annotations: List<Annotation>, start: String, end: String): List<Annotation> {
        if (start.isBlank() || end.isBlank()) return emptyList()
        val hits = annotations.filter { ann ->
            if (ann.kind == AnnotationKind.BOOKMARK) return@filter false
            val annEnd = ann.cfiEnd ?: ann.cfiStart
            runCatching { CfiAnchor.overlaps(ann.cfiStart, annEnd, start, end) }.getOrDefault(false)
        }
        return layerOrder(hits)
    }

    /**
     * Every annotation containing the single point [point].
     *
     * Used for a plain tap (no drag): a point is a zero-length range, so the
     * test is "does this annotation's interval include the point".
     */
    fun coveringPoint(annotations: List<Annotation>, point: String): List<Annotation> =
        covering(annotations, point, point)

    /**
     * Whether [candidate] overlaps any annotation in [existing].
     *
     * The UI uses this to warn before creating a second highlight on the same
     * words — not to forbid it.
     */
    fun overlapsAny(existing: List<Annotation>, candidate: Annotation): Boolean {
        val end = candidate.cfiEnd ?: candidate.cfiStart
        return existing.any { ann ->
            if (ann.key == candidate.key) return@any false
            if (ann.kind == AnnotationKind.BOOKMARK) return@any false
            val annEnd = ann.cfiEnd ?: ann.cfiStart
            runCatching { CfiAnchor.overlaps(ann.cfiStart, annEnd, candidate.cfiStart, end) }
                .getOrDefault(false)
        }
    }

    /**
     * Group annotations into clusters that overlap transitively.
     *
     * Each cluster is returned in [layerOrder], and clusters are ordered by
     * their first member. A cluster is what the renderer treats as one
     * stack: the bands of its members are layered on the same run.
     *
     * Two annotations are in the same cluster when they overlap directly or
     * through a chain (A overlaps B, B overlaps C → {A, B, C}), because
     * splitting C away from A would draw them as unrelated even though they
     * share the middle of the text.
     */
    fun clusters(annotations: List<Annotation>): List<List<Annotation>> {
        val ranges = annotations.filter { it.kind != AnnotationKind.BOOKMARK && it.isRange }
        if (ranges.isEmpty()) return emptyList()
        val ordered = layerOrder(ranges)
        val remaining = ordered.toMutableList()
        val result = mutableListOf<List<Annotation>>()
        while (remaining.isNotEmpty()) {
            val seed = remaining.removeAt(0)
            val cluster = mutableListOf(seed)
            var grew = true
            while (grew) {
                grew = false
                val iterator = remaining.iterator()
                while (iterator.hasNext()) {
                    val next = iterator.next()
                    if (cluster.any { overlapsPair(it, next) }) {
                        cluster += next
                        iterator.remove()
                        grew = true
                    }
                }
            }
            result += layerOrder(cluster)
        }
        return result
    }

    /** Interval overlap between two range annotations; false on any parse problem. */
    private fun overlapsPair(a: Annotation, b: Annotation): Boolean {
        val aEnd = a.cfiEnd ?: return false
        val bEnd = b.cfiEnd ?: return false
        return runCatching { CfiAnchor.overlaps(a.cfiStart, aEnd, b.cfiStart, bEnd) }
            .getOrDefault(false)
    }
}
