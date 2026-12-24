package com.koodoreader.reader.shell

import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Pure formatting logic for the reader's bottom chrome stats strip (Reeden style:
 * bold value on top, small secondary label underneath).
 */
data class ReaderChromeStatLabels(
    val hourUnit: String,                 // 小时
    val minuteUnit: String,               // 分钟
    val secondUnit: String,               // 秒
    val speedTemplate: String,            // "{n} 字/分钟" / "{n} chars/min"
    val remainingHourMinTemplate: String, // "剩余 {h} 小时 {m} 分钟"
    val remainingHourOnlyTemplate: String,// "剩余 {h} 小时"
    val remainingMinTemplate: String,     // "剩余 {m} 分钟"
    val remainingSoonLabel: String,       // 即将读完
    val unavailableLabel: String,         // —
    val progressLabel: String = "",          // fallback label
)

data class ReaderBottomStatsValues(
    val durationValue: String,
    val progressValue: String,
    val progressSubLabel: String,
    val speedValue: String,
    val notesValue: String,
)

object ReaderChromeStatsFormatter {

    fun formatDuration(totalSeconds: Long, labels: ReaderChromeStatLabels): String {
        val s = totalSeconds.coerceAtLeast(0L)
        val h = s / 3600L
        val m = (s % 3600L) / 60L
        val sec = s % 60L
        return when {
            h > 0L && m > 0L -> "$h ${labels.hourUnit} $m ${labels.minuteUnit}"
            h > 0L -> "$h ${labels.hourUnit}"
            m > 0L -> "$m ${labels.minuteUnit}"
            else -> "$sec ${labels.secondUnit}"
        }
    }

    /** Compact duration for narrow stat columns: H:MM above 1h, else "X 分钟" / "X 秒". */
    fun formatDurationCompact(totalSeconds: Long, labels: ReaderChromeStatLabels): String {
        val s = totalSeconds.coerceAtLeast(0L)
        if (s >= 3600L) {
            val h = s / 3600L
            val m = (s % 3600L) / 60L
            return "$h:" + m.toString().padStart(2, '0')
        }
        return formatDuration(s, labels)
    }

    /** Compact remaining estimate for stat value: "H:MM" or "X 分钟" (never a long sentence). */
    fun formatRemainingCompact(minutes: Int?, labels: ReaderChromeStatLabels): String {
        if (minutes == null) return labels.unavailableLabel
        if (minutes <= 0) return labels.remainingSoonLabel
        val h = minutes / 60
        return if (h > 0) {
            "$h:" + (minutes % 60).toString().padStart(2, '0')
        } else {
            "$minutes ${labels.minuteUnit}"
        }
    }

    fun estimateRemainingMinutes(fraction: Double, totalChars: Long?, charsPerMinute: Int): Int? {
        val total = totalChars?.takeIf { it > 0L } ?: return null
        val cpm = charsPerMinute.takeIf { it > 0 } ?: return null
        val f = fraction.coerceIn(0.0, 1.0)
        val remainChars = total.toDouble() * (1.0 - f)
        return ceil(remainChars / cpm.toDouble()).toInt().coerceAtLeast(0)
    }

    fun formatRemaining(minutes: Int?, labels: ReaderChromeStatLabels): String {
        if (minutes == null) return labels.unavailableLabel
        if (minutes <= 0) return labels.remainingSoonLabel
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h > 0 && m > 0 -> labels.remainingHourMinTemplate.replace("{h}", h.toString()).replace("{m}", m.toString())
            h > 0 -> labels.remainingHourOnlyTemplate.replace("{h}", h.toString())
            else -> labels.remainingMinTemplate.replace("{m}", m.toString())
        }
    }

    fun build(
        elapsedSeconds: Long,
        fraction: Double,
        totalChars: Long?,
        charsPerMinute: Int,
        notesCount: Int,
        labels: ReaderChromeStatLabels,
    ): ReaderBottomStatsValues {
        val pct = (fraction.coerceIn(0.0, 1.0) * 100.0)
        val progressText = "${pct.roundToInt()}%"
        val remainMin = estimateRemainingMinutes(fraction, totalChars, charsPerMinute)
        val speed = if (charsPerMinute > 0) {
            labels.speedTemplate.replace("{n}", charsPerMinute.toString())
        } else {
            labels.unavailableLabel
        }
        val subLabel = if (remainMin != null) {
            formatRemaining(minutes = remainMin, labels = labels)
        } else {
            labels.progressLabel.ifBlank { labels.unavailableLabel }
        }
        return ReaderBottomStatsValues(
            durationValue = formatDuration(elapsedSeconds, labels),
            progressValue = progressText,
            progressSubLabel = subLabel,
            speedValue = speed,
            notesValue = notesCount.coerceAtLeast(0).toString(),
        )
    }
}
