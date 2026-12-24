package com.koodoreader.reader.shell.home

/**
 * Pure decision for the left-side progress label on the 「正在读」 card.
 * Never fabricates numbers when total character count is unknown ([remainingMinutes] == null):
 * falls back to the plain reading percentage instead.
 */
internal object HomeRemainingEstimate {

    sealed interface Label {
        data class HoursMinutes(val hours: Int, val minutes: Int) : Label
        data class MinutesOnly(val minutes: Int) : Label
        data object Finished : Label
        data object AlmostDone : Label
        data object ReadPercentFallback : Label
    }

    fun from(progress: Double, remainingMinutes: Int?): Label {
        val p = progress.coerceIn(0.0, 1.0)
        if (p >= 0.99) return Label.Finished
        if (remainingMinutes != null) {
            return when {
                remainingMinutes <= 0 -> Label.AlmostDone
                remainingMinutes >= 60 -> Label.HoursMinutes(
                    hours = remainingMinutes / 60,
                    minutes = remainingMinutes % 60,
                )
                else -> Label.MinutesOnly(remainingMinutes)
            }
        }
        return Label.ReadPercentFallback
    }
}
