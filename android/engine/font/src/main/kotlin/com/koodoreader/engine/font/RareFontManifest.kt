package com.koodoreader.engine.font

import org.json.JSONArray
import org.json.JSONObject

/** One downloadable pre-subset slice inside a rare-character font pack. */
data class RareFontSlice(
    val id: String,
    val path: String,
    val bytes: Long,
    val sha256: String,
    val format: String = "ttf",
    val sourceFontId: String = "",
    val unicodeRange: String = "",
    val ranges: List<IntRange> = emptyList(),
    val uvsCount: Int = 0,
) {
    val fileExtension: String get() = if (format.equals("otf", ignoreCase = true)) "otf" else "ttf"
    val cssFormat: String get() = if (format.equals("otf", ignoreCase = true)) "opentype" else "truetype"

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("path", path)
        put("bytes", bytes)
        put("sha256", sha256)
        put("format", format)
        if (sourceFontId.isNotEmpty()) put("sourceFontId", sourceFontId)
        put("unicodeRange", unicodeRange)
        put("ranges", JSONArray().apply {
            for (r in ranges) put(JSONArray().put(r.first).put(r.last))
        })
        put("uvsCount", uvsCount)
    }

    companion object {
        fun fromJson(obj: JSONObject): RareFontSlice {
            val id = obj.getString("id").trim()
            val path = obj.getString("path").trim()
            val bytes = obj.getLong("bytes")
            val sha256 = obj.getString("sha256").trim().lowercase()
            require(id.isNotEmpty() && id.all { it.isLetterOrDigit() || it == '_' || it == '-' }) { "bad slice id" }
            require(path.startsWith("slices/") && !path.contains("..") && !path.startsWith("/")) { "bad slice path: $path" }
            require(bytes > 0) { "slice bytes must be > 0: $id" }
            require(Regex("^[0-9a-f]{64}$").matches(sha256)) { "bad slice sha256: $id" }
            val rangesArr = obj.optJSONArray("ranges") ?: JSONArray()
            val ranges = ArrayList<IntRange>(rangesArr.length())
            for (i in 0 until rangesArr.length()) {
                val pair = rangesArr.getJSONArray(i)
                val lo = pair.getInt(0)
                val hi = pair.getInt(1)
                require(lo in 0..0x10ffff && hi in lo..0x10ffff) { "invalid range in $id" }
                ranges.add(IntRange(lo, hi))
            }
            return RareFontSlice(
                id = id,
                path = path,
                bytes = bytes,
                sha256 = sha256,
                format = obj.optString("format", "ttf").ifBlank { "ttf" },
                sourceFontId = obj.optString("sourceFontId", ""),
                unicodeRange = obj.optString("unicodeRange", ""),
                ranges = ranges,
                uvsCount = obj.optInt("uvsCount", 0),
            )
        }
    }
}

/** Manifest describing a versioned set of pre-sliced rare-CJK glyph packs. */
data class RareFontManifest(
    val packId: String,
    val packVersion: String,
    val unicodeVersion: String,
    val styleRole: String = "serif",
    val sourceName: String = "",
    val slices: List<RareFontSlice>,
    val schemaVersion: Int = 1,
) {
    fun toJsonString(): String {
        val root = JSONObject().apply {
            put("schemaVersion", schemaVersion)
            put("packId", packId)
            put("packVersion", packVersion)
            put("unicodeBase", unicodeVersion)
            put("styleRole", styleRole)
            put("sourceName", sourceName)
            put("sliceCount", slices.size)
            put("slices", JSONArray().apply { for (s in slices) put(s.toJson()) })
        }
        return root.toString(2)
    }

    companion object {
        /** Strict parse + cross-slice non-overlap validation. Throws [IllegalArgumentException] on invalid input. */
        fun fromJsonString(json: String): RareFontManifest {
            val root = try {
                JSONObject(json)
            } catch (e: Exception) {
                throw IllegalArgumentException("manifest is not valid JSON", e)
            }
            val schema = root.optInt("schemaVersion", 0)
            require(schema == 1) { "unsupported schemaVersion $schema" }
            val packId = root.optString("packId", "").trim()
            require(packId.isNotEmpty()) { "missing packId" }
            val arr = root.getJSONArray("slices")
            val list = ArrayList<RareFontSlice>(arr.length())
            val seenIds = HashSet<String>()
            for (i in 0 until arr.length()) {
                val s = RareFontSlice.fromJson(arr.getJSONObject(i))
                require(seenIds.add(s.id)) { "duplicate slice id ${s.id}" }
                list.add(s)
            }
            // Validate slices' interval lists are sorted non-overlapping and mutually disjoint across slices.
            val allIntervals = ArrayList<Triple<Int, Int, String>>(list.sumOf { it.ranges.size })
            for (s in list) {
                var prevEnd = -1
                for (r in s.ranges) {
                    require(r.first > prevEnd) { "slice ${s.id} ranges unsorted/overlapping" }
                    prevEnd = r.last
                    allIntervals.add(Triple(r.first, r.last, s.id))
                }
            }
            allIntervals.sortBy { it.first }
            for (i in 1 until allIntervals.size) {
                require(allIntervals[i - 1].second < allIntervals[i].first) {
                    "slices overlap at U+${allIntervals[i].first.toString(16)}"
                }
            }
            return RareFontManifest(
                packId = packId,
                packVersion = root.optString("packVersion", "1"),
                unicodeVersion = root.optString("unicodeBase", ""),
                styleRole = root.optString("styleRole", "serif"),
                sourceName = root.optString("sourceName", ""),
                slices = list,
                schemaVersion = schema,
            )
        }
    }
}

/**
 * Immutable lookup index over a [RareFontManifest] mapping a Unicode code point
 * to the single slice containing it (O(log intervals)), plus text-level slice
 * planning that skips variation selectors and non-Han code points.
 */
class RarePackIndex(val manifest: RareFontManifest) {

    private val starts: IntArray
    private val ends: IntArray
    private val sliceOrdinals: IntArray

    init {
        val all = ArrayList<IntArray>()
        for ((ordinal, s) in manifest.slices.withIndex()) {
            for (r in s.ranges) all.add(intArrayOf(r.first, r.last, ordinal))
        }
        all.sortBy { it[0] }
        starts = IntArray(all.size)
        ends = IntArray(all.size)
        sliceOrdinals = IntArray(all.size)
        for (i in all.indices) {
            starts[i] = all[i][0]
            ends[i] = all[i][1]
            sliceOrdinals[i] = all[i][2]
        }
    }

    private fun intervalSliceOrdinal(cp: Int): Int {
        var lo = 0
        var hi = starts.size - 1
        var candidate = -1
        while (lo <= hi) {
            val m = (lo + hi) ushr 1
            if (starts[m] <= cp) {
                candidate = m
                lo = m + 1
            } else hi = m - 1
        }
        if (candidate >= 0 && cp <= ends[candidate]) return sliceOrdinals[candidate]
        return -1
    }

    /** Slice containing [cp], or null when outside pack coverage. */
    fun sliceForCodePoint(cp: Int): RareFontSlice? {
        val o = intervalSliceOrdinal(cp)
        return if (o >= 0) manifest.slices[o] else null
    }

    fun sliceIdsForCodePoints(
        codePoints: Collection<Int>,
        installedIds: Set<String> = emptySet(),
        neededFilter: (Int) -> Boolean = { true },
    ): List<String> {
        val selected = BooleanArray(manifest.slices.size)
        for (cp in codePoints) {
            if (!neededFilter(cp)) continue
            val o = intervalSliceOrdinal(cp)
            if (o >= 0) selected[o] = true
        }
        val out = ArrayList<String>()
        for ((i, s) in manifest.slices.withIndex()) {
            if (selected[i] && s.id !in installedIds) out.add(s.id)
        }
        return out
    }

    /** Slice IDs covering rare CJK code points in [text] that are not yet in [installedIds]. */
    fun missingSlicesForText(
        text: CharSequence,
        installedIds: Set<String> = emptySet(),
        neededFilter: (Int) -> Boolean = { true },
    ): List<String> = sliceIdsForCodePoints(extractRareHanCodePoints(text), installedIds, neededFilter)

    companion object {
        /** True for CJK ideographs and compatibility ideographs in supplementary/basic rare ranges. */
        fun isRareHanCandidate(cp: Int): Boolean =
            (cp in 0x3400..0x9fff) ||
                (cp in 0xf900..0xfaff) ||
                (cp in 0x20000..0x3347f) ||
                (cp in 0x2f800..0x2fa1f)

        /** Extract unique rare-Han code points stepping by UTF-16 code points (never splitting pairs or VS). */
        fun extractRareHanCodePoints(text: CharSequence): Set<Int> {
            if (text.isEmpty()) return emptySet()
            val out = LinkedHashSet<Int>()
            var i = 0
            while (i < text.length) {
                val cp = Character.codePointAt(text, i)
                if (isRareHanCandidate(cp)) out.add(cp)
                i += Character.charCount(cp)
            }
            return out
        }
    }
}
