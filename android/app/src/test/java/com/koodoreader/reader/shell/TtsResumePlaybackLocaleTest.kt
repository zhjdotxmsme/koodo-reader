package com.koodoreader.reader.shell

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Regression 2026-12-25 (device): the TTS panel reuses `primaryLabelKey` from
 * [TtsControlUiState]; while paused it shows the "Resume playback" key. The shared
 * "Resume" key carries the reading-timer's zh value (「继续计时」), which read wrong
 * on the TTS panel, so the panel now has a dedicated key that must stay present and
 * playback-phrased in BOTH bundled locales (android assets mirror src/assets).
 */
class TtsResumePlaybackLocaleTest {

    private fun localeJson(variant: String): String =
        File("src/main/assets/locales/$variant.json").readText()

    @Test
    fun `resume playback key exists in both locales with playback phrasing`() {
        val en = regexValue(localeJson("en"), "Resume playback")
        val zh = regexValue(localeJson("zh-CN"), "Resume playback")
        assertEquals("Resume", en)
        assertEquals("继续播放", zh)
    }

    @Test
    fun `timer resume keeps its timing phrasing in zh`() {
        // "Resume" remains dedicated to the reading-timer button (HomeReviewWidgets).
        assertEquals("继续计时", regexValue(localeJson("zh-CN"), "Resume"))
    }

    private fun regexValue(json: String, key: String): String {
        val escaped = Regex.escape("\"$key\"")
        val m = Regex("$escaped\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(json)
        assertTrue(m != null, "missing locale key: $key")
        return m!!.groupValues[1]
    }
}
