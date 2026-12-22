package com.koodoreader.reader.shell

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Pure formatting & band-placement rules for the always-on reading page header
 * and footer (chapter + battery/time on top, time + page count on bottom).
 */
object ReaderPageInfoPolicy {

    const val PREFERRED_BAR_HEIGHT_DP = 18f
    const val HORIZONTAL_PADDING_DP = 16f

    /** Clamp bar height to its reserved band, and centre it inside the band. */
    fun barHeightPx(bandPx: Int, preferredPx: Int): Int =
        minOf(preferredPx, bandPx.coerceAtLeast(0))

    fun centredTopPaddingInBandPx(bandPx: Int, barPx: Int): Int =
        ((bandPx - barPx) / 2).coerceAtLeast(0)

    /** Format like `8 / 10` (Reeden screenshot), falling back to pageLabel or percent. */
    fun rightProgressLabel(
        currentPage: Int?,
        totalPages: Int?,
        fraction: Float,
        pageLabel: String = "",
    ): String {
        if (currentPage != null && totalPages != null && totalPages > 0 && currentPage > 0) {
            return "$currentPage / $totalPages"
        }
        val m = PAGED_LABEL.find(pageLabel.trim())
        if (m != null) return "${m.groupValues[1]} / ${m.groupValues[2]}"
        val pct = (fraction.coerceIn(0f, 1f) * 100f).roundToInt()
        return "$pct%"
    }

    private val PAGED_LABEL = Regex("""^p\s*(\d+)\s*/\s*(\d+)$""", RegexOption.IGNORE_CASE)

    fun formatClock(epochMillis: Long, use24Hour: Boolean = true): String =
        SimpleDateFormat(if (use24Hour) "HH:mm" else "h:mm a", Locale.getDefault()).format(Date(epochMillis))
}
