package com.koodoreader.core.ui.component

/**
 * How much information a library grid tile can carry (P1-14).
 *
 * The grid picks its column count from the window width, so on a phone the
 * same tile is ~104dp wide while on a tablet it can be 200dp+. Drawing both
 * identically wastes the tablet and crowds the phone: a 104dp tile with a
 * progress badge is a badge with a thumbnail behind it.
 */
enum class BookCardTier {
    /** Narrow tile: smaller title, no progress badge (it would cover the art). */
    COMPACT,

    /** Roomy tile: the full treatment. */
    REGULAR,
    ;

    companion object {
        /**
         * Below this width a tile drops the progress badge.
         *
         * The library grid asks for columns of at least 104dp (see
         * `LibraryScreen`), so a phone tile lands just under this threshold
         * and a tablet tile well above it. 104dp is the width at which a
         * two-line title plus the author line still fit without the text
         * being squeezed to a single truncated word.
         */
        const val REGULAR_MIN_WIDTH_DP = 100f

        fun forWidthDp(widthDp: Float): BookCardTier =
            if (widthDp.isFinite() && widthDp >= REGULAR_MIN_WIDTH_DP) REGULAR else COMPACT
    }
}
