package com.koodoreader.reader.shell

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Pure-JVM tests for [I18nState.systemLanguageCode] — SYSTEM language mapping
 * to bundled `CHOICES` catalog codes.
 */
class SystemLanguageMappingTest {

    @Test
    fun `non Chinese locales map to primary language code matching CHOICES`() {
        assertEquals("fr", I18nState.systemLanguageCode("fr", "FR"))
        assertEquals("ja", I18nState.systemLanguageCode("ja", "JP"))
        assertEquals("pt", I18nState.systemLanguageCode("pt", "BR"))
        assertEquals("es", I18nState.systemLanguageCode("es", "419"))
        assertEquals("en", I18nState.systemLanguageCode("en", "US"))
        for (code in listOf("fr", "ja", "pt", "es", "en", "ko", "de", "ru", "it")) {
            val mapped = I18nState.systemLanguageCode(code, "XX")
            assertTrue(mapped in I18nState.CHOICES, "$code mapped to $mapped not in CHOICES")
        }
    }

    @Test
    fun `Chinese maps by script and region to zh-CN or zh-TW`() {
        assertEquals("zh-CN", I18nState.systemLanguageCode("zh", "CN", ""))
        assertEquals("zh-CN", I18nState.systemLanguageCode("zh", "SG", ""))
        assertEquals("zh-CN", I18nState.systemLanguageCode("zh", "", ""))
        assertEquals("zh-CN", I18nState.systemLanguageCode("zh", "CN", "Hans"))
        assertEquals("zh-TW", I18nState.systemLanguageCode("zh", "TW", ""))
        assertEquals("zh-TW", I18nState.systemLanguageCode("zh", "HK", "Hant"))
        assertEquals("zh-TW", I18nState.systemLanguageCode("zh", "MO", ""))
        assertEquals("zh-TW", I18nState.systemLanguageCode("zh", "", "Hant"))
        // Explicit Hans in TW (rare) still respects script.
        assertEquals("zh-CN", I18nState.systemLanguageCode("zh", "TW", "Hans"))
    }
}
