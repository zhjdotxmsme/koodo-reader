package com.koodoreader.reader.shell

/**
 * Splits promotional bracket blocks (`【三联出品！豆瓣9.6！…】`) out of raw EPUB
 * `dc:title` strings so detail pages, shelf headers and reader bars don't render
 * six-line marketing blurbs as the book's title.
 *
 * The stripped text is returned in [CleanedTitle.promo] so callers can still
 * surface it inside the description (or a subtitle) rather than losing it.
 */
object BookTitleCleaner {

    data class CleanedTitle(val main: String, val promo: String?)

    private val PROMO_HINTS = Regex("""豆瓣|三联|出品|必读|畅销|热销|榜单|评分|力荐|重磅|推荐|套装|电子书|Kindle|kindle|pdf|PDF|\d\.\d""")

    fun clean(raw: String?): CleanedTitle {
        val text = raw.orEmpty().trim().replace(Regex("\\s+"), " ")
        if (text.isEmpty()) return CleanedTitle("", null)

        val sb = StringBuilder(text.length)
        val promos = mutableListOf<String>()
        var i = 0
        while (i < text.length) {
            val open = text.indexOf('【', i)
            if (open < 0) {
                sb.append(text.substring(i))
                break
            }
            val close = text.indexOf('】', open + 1)
            val prefix = text.substring(i, open)
            val candidateEnd = if (close >= 0) close + 1 else text.length
            val inner = text.substring(open + 1, if (close >= 0) close else text.length)
            // Only strip a bracket group that trails an actual title and looks
            // promotional (or is long enough to be a blurb, never a 1-4 char tag).
            val precedingNonSpace = (sb.toString() + prefix).trim().length
            val isLongBlurb = inner.length >= 10
            val isPromo = PROMO_HINTS.containsMatchIn(inner)
            if (open > 0 && precedingNonSpace >= 2 && (isLongBlurb || isPromo)) {
                sb.append(prefix)
                promos.add(text.substring(open, candidateEnd))
                i = candidateEnd
            } else {
                sb.append(text.substring(i, candidateEnd))
                i = candidateEnd
            }
        }

        val main = sb.toString().trim().trimEnd('-', '—', ' ', '·').trim()
        if (main.length < 2) {
            return CleanedTitle(text, null)
        }
        val promo = if (promos.isEmpty()) null else promos.joinToString("\n")
        return CleanedTitle(main, promo)
    }

    fun shortTitle(raw: String?): String {
        val c = clean(raw)
        return c.main.ifBlank { raw.orEmpty().trim() }
    }
}
