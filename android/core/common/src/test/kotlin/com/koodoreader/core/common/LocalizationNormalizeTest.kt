package com.koodoreader.core.common

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LocalizationNormalizeTest {

    @Test
    fun `normalize applies BCP-47 case rules for script and region subtags`() {
        assertEquals("zh-CN", Localization.normalize("zh_cn"))
        assertEquals("zh-Hant", Localization.normalize("zh-hant"))
        assertEquals("zh-Hant-TW", Localization.normalize("ZH_hant_tw"))
        assertEquals("zh-Hans-CN", Localization.normalize("zh_HANS_cn"))
        assertEquals("sr-Latn-RS", Localization.normalize("sr_latn_rs"))
        assertEquals("en-US", Localization.normalize("en-us"))
        assertEquals("fr", Localization.normalize("FR"))
        assertEquals("en", Localization.normalize(""))
        assertEquals("en", Localization.normalize("   "))
    }

    @Test
    fun `t falls back to base language pack before english and key`() {
        val catalogs = mapOf(
            "en" to mapOf("Books" to "Books", "OnlyEn" to "Only in English"),
            "fr" to mapOf("Books" to "Livres"),
            "zh-CN" to mapOf("Books" to "图书"),
        )
        val l = Localization(catalogs, "fr-FR")
        assertEquals("fr-FR", l.language)
        assertEquals("Livres", l.t("Books")) // fr-FR -> fr hit
        assertEquals("Only in English", l.t("OnlyEn")) // fr-FR -> fr miss -> en
        assertEquals("Missing key", l.t("Missing key"))

        // Switching language via setter also benefits from base-language lookup.
        l.language = "zh-CN"
        assertEquals("图书", l.t("Books"))
        l.language = "de-AT"
        assertEquals("Books", l.t("Books")) // no de pack -> en
    }
}
