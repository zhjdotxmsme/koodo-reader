package com.koodoreader.reader.shell

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ReaderChromeStatsFormatterTest {

    private val labels = ReaderChromeStatLabels(
        hourUnit = "小时",
        minuteUnit = "分钟",
        secondUnit = "秒",
        speedTemplate = "{n} 字/分钟",
        remainingHourMinTemplate = "剩余 {h} 小时 {m} 分钟",
        remainingHourOnlyTemplate = "剩余 {h} 小时",
        remainingMinTemplate = "剩余 {m} 分钟",
        remainingSoonLabel = "即将读完",
        unavailableLabel = "—",
    )

    @Test
    fun duration_formats_like_reeden() {
        assertEquals("40 秒", ReaderChromeStatsFormatter.formatDuration(40, labels))
        assertEquals("4 分钟", ReaderChromeStatsFormatter.formatDuration(245, labels))
        assertEquals("1 小时 22 分钟", ReaderChromeStatsFormatter.formatDuration(82 * 60, labels))
        assertEquals("2 小时", ReaderChromeStatsFormatter.formatDuration(2 * 3600, labels))
    }

    @Test
    fun remaining_minutes_estimation_and_labels() {
        // 20,000 chars total, 75% read -> 5,000 left at 500 cpm -> 10 min.
        assertEquals(10, ReaderChromeStatsFormatter.estimateRemainingMinutes(0.75, 20_000L, 500))
        assertEquals("剩余 10 分钟", ReaderChromeStatsFormatter.formatRemaining(10, labels))
        assertEquals("剩余 3 小时 22 分钟", ReaderChromeStatsFormatter.formatRemaining(202, labels))
        assertEquals("剩余 3 小时", ReaderChromeStatsFormatter.formatRemaining(180, labels))
        assertEquals("即将读完", ReaderChromeStatsFormatter.formatRemaining(0, labels))
        assertEquals("—", ReaderChromeStatsFormatter.formatRemaining(null, labels))
        assertEquals(null, ReaderChromeStatsFormatter.estimateRemainingMinutes(0.5, null, 500))
    }

    @Test
    fun build_returns_all_five_fields() {
        val s = ReaderChromeStatsFormatter.build(
            elapsedSeconds = 59L,
            fraction = 0.0315,
            totalChars = 173_000L,
            charsPerMinute = 828,
            notesCount = 0,
            labels = labels,
        )
        assertEquals("59 秒", s.durationValue)
        assertEquals("3%", s.progressValue)
        assertEquals("828 字/分钟", s.speedValue)
        assertEquals("0", s.notesValue)
    }

    @Test
    fun fallback_progress_label_and_unavailable_speed_never_show_bare_dash() {
        val l2 = labels.copy(progressLabel = "阅读进度")
        val s = ReaderChromeStatsFormatter.build(
            elapsedSeconds = 10L,
            fraction = 0.06,
            totalChars = null,
            charsPerMinute = 0,
            notesCount = 2,
            labels = l2,
        )
        assertEquals("6%", s.progressValue)
        assertEquals("阅读进度", s.progressSubLabel)
        assertEquals("—", s.speedValue)
        val s2 = ReaderChromeStatsFormatter.build(
            elapsedSeconds = 10L,
            fraction = 0.5,
            totalChars = 10_000L,
            charsPerMinute = 400,
            notesCount = 0,
            labels = l2,
        )
        assertEquals("剩余 13 分钟", s2.progressSubLabel)
    }

    @Test
    fun compact_duration_and_remaining_fit_narrow_columns() {
        assertEquals("1:05", ReaderChromeStatsFormatter.formatDurationCompact(3900L, labels))
        assertEquals("45 秒", ReaderChromeStatsFormatter.formatDurationCompact(45L, labels))
        assertEquals("3 分钟", ReaderChromeStatsFormatter.formatDurationCompact(180L, labels))
        assertEquals("1:23", ReaderChromeStatsFormatter.formatRemainingCompact(83, labels))
        assertEquals("12 分钟", ReaderChromeStatsFormatter.formatRemainingCompact(12, labels))
        assertEquals("即将读完", ReaderChromeStatsFormatter.formatRemainingCompact(0, labels))
        assertEquals("—", ReaderChromeStatsFormatter.formatRemainingCompact(null, labels))
    }
}
