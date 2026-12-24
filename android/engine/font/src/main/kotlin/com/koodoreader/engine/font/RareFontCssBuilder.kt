package com.koodoreader.engine.font

/** CSS output for a set of active rare-font slices and their family names in fallback order. */
data class RareFontCssResult(
    val css: String,
    val familyNames: List<String>,
)

/**
 * Builds WebView `@font-face` CSS rules for installed slices using loopback HTTP URLs.
 * Each slice gets its own isolated `font-family` name and its exact `unicode-range`
 * (computed at pack build time from the slice's real cmap), so the browser fetches
 * a slice font file lazily only when a glyph inside its `unicode-range` is painted.
 */
object RareFontCssBuilder {

    fun cssFamilyName(slice: RareFontSlice): String = "KFRare_" + slice.id

    fun build(installedSlices: List<RareFontSlice>, urlBySliceId: Map<String, String>): RareFontCssResult {
        val css = StringBuilder()
        val families = ArrayList<String>()
        for (slice in installedSlices) {
            val url = urlBySliceId[slice.id] ?: continue
            if (slice.ranges.isEmpty() && slice.unicodeRange.isBlank()) continue
            val safeUrl = url.replace("'", "")
            val family = cssFamilyName(slice)
            families.add(family)
            css.append("@font-face{font-family:'").append(family)
                .append("';src:url('").append(safeUrl).append("') format('")
                .append(slice.cssFormat).append("');")
                .append("font-weight:normal;font-style:normal;font-display:block;")
                .append("unicode-range:").append(slice.unicodeRange.ifBlank {
                    CoverageTable.fromRanges(slice.ranges).toCssUnicodeRange()
                })
                .append(";}\n")
        }
        return RareFontCssResult(css.toString(), families)
    }

    /**
     * Inline CSS font-family stack value for native or non-readest-style WebView
     * hosts: primary family names followed by slice families before generic.
     */
    fun fallbackFontFamilyValue(primaryFamilyValue: String, familyNames: List<String>, generic: String = "serif"): String {
        val tail = generic.trim().ifEmpty { "serif" }
        val parts = LinkedHashSet<String>()
        if (primaryFamilyValue.isNotBlank()) {
            for (p in primaryFamilyValue.split(',')) {
                val t = p.trim()
                if (t.isNotEmpty() && !t.equals("serif", true) && !t.equals("sans-serif", true) && !t.equals("monospace", true)) parts.add(t)
            }
        }
        for (f in familyNames) parts.add("'$f'")
        parts.add(tail)
        return parts.joinToString(", ")
    }
}
