package com.koodoreader.feature.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DoD [1] — the 15 desktop voice labels + Android engine resolution and native
 * voice pick.
 *
 * The count assertion is the acceptance criterion ("15 个 voice 标签"); the
 * resolution assertions pin the desktop fallback behaviour
 * (`textToSpeech/component.tsx`: an unresolvable voice falls back to `system`).
 */
class TtsVoiceCatalogTest {

    @Test
    fun `catalog carries exactly the fifteen desktop voice plugins`() {
        assertEquals(15, TtsVoiceCatalog.labels.size)
        assertEquals(15, TtsVoiceCatalog.labels.map { it.key }.toSet().size)
        assertTrue(TtsVoiceCatalog.labels.all { it.key.endsWith("-voice-plugin") })
        assertTrue(TtsVoiceCatalog.labels.all { it.displayName.isNotBlank() })
        // The desktop catalog order is preserved (grep `type: "voice"` in catalog.ts).
        assertEquals("azure-tts-voice-plugin", TtsVoiceCatalog.labels.first().key)
        assertEquals("coquitts-voice-plugin", TtsVoiceCatalog.labels.last().key)
        assertEquals("豆包 TTS", TtsVoiceCatalog.byKey("volcengine-tts-voice-plugin")?.displayName)
        assertEquals(5, TtsVoiceCatalog.labels.count { it.selfHosted })
    }

    @Test
    fun `label lookup covers system, plugins, legacy and unknown engines`() {
        assertEquals(TtsVoiceCatalog.SYSTEM_LABEL, TtsVoiceCatalog.labelFor(ENGINE_SYSTEM))
        assertEquals(TtsVoiceCatalog.SYSTEM_LABEL, TtsVoiceCatalog.labelFor(""))
        assertEquals("Azure TTS", TtsVoiceCatalog.labelFor("azure-tts-voice-plugin"))
        assertTrue(TtsVoiceCatalog.labelFor(TtsVoiceCatalog.LEGACY_OFFICIAL_AI_PLUGIN).contains("removed"))
        // Unknown keys render verbatim, like an unmatched desktop voice name.
        assertEquals("some-engine", TtsVoiceCatalog.labelFor("some-engine"))
        assertNull(TtsVoiceCatalog.byKey("not-a-plugin"))
    }

    @Test
    fun `resolve reports system, android engine and desktop-only selections`() {
        val system = TtsVoiceCatalog.resolve(TtsConfig())
        assertTrue(system is TtsSelection.Ok)
        assertEquals(TtsEngineKind.SYSTEM, (system as TtsSelection.Ok).engineKind)

        val android = TtsVoiceCatalog.resolve(
            TtsConfig(enginePackage = TtsEngineRanker.GOOGLE_TTS),
        )
        assertEquals(TtsEngineKind.ANDROID_ENGINE, (android as TtsSelection.Ok).engineKind)

        val desktop = TtsVoiceCatalog.resolve(TtsConfig(voiceEngine = "openai-tts-voice-plugin"))
        assertTrue(desktop is TtsSelection.DesktopOnly)
        assertEquals("OpenAI TTS", (desktop as TtsSelection.DesktopOnly).displayName)

        val unknown = TtsVoiceCatalog.resolve(TtsConfig(voiceEngine = "mystery-engine"))
        assertTrue(unknown is TtsSelection.UnknownEngine)
        assertEquals("mystery-engine", (unknown as TtsSelection.UnknownEngine).engine)
    }

    @Test
    fun `blank engine is inferred as system like the desktop container does`() {
        assertEquals(ENGINE_SYSTEM, TtsVoiceCatalog.inferEngine(""))
        assertEquals(ENGINE_SYSTEM, TtsVoiceCatalog.inferEngine("   "))
        assertEquals("azure-tts-voice-plugin", TtsVoiceCatalog.inferEngine(" azure-tts-voice-plugin "))
        assertTrue(TtsVoiceCatalog.isDesktopPlugin("multitts-voice-plugin"))
        assertFalse(TtsVoiceCatalog.isDesktopPlugin(ENGINE_SYSTEM))
    }

    @Test
    fun `picker lists system first, installed engines next and plugins last`() {
        val installed = TtsEngineRanker.fromPackages(
            listOf("com.samsung.android.tts", TtsEngineRanker.GOOGLE_TTS),
        )
        val entries = TtsVoiceCatalog.pickerEntries(installed)
        assertEquals(1 + installed.size + 15, entries.size)

        assertEquals(ENGINE_SYSTEM, entries.first().engine)
        assertTrue(entries.first().available)

        // Installed engines keep the ranked order: Google before Samsung.
        assertEquals(TtsEngineRanker.GOOGLE_TTS, entries[1].engine)
        assertEquals(TtsEngineKind.ANDROID_ENGINE, entries[1].kind)
        assertEquals(TtsEngineRanker.GOOGLE_TTS, entries[1].packageName)
        assertEquals("com.samsung.android.tts", entries[2].engine)

        // Desktop-only plugins stay visible but unavailable (config compatibility).
        val plugins = entries.filter { it.kind == TtsEngineKind.DESKTOP_VOICE_PLUGIN }
        assertEquals(15, plugins.size)
        assertTrue(plugins.none { it.available })
    }

    @Test
    fun `voice pick follows desktop name-then-locale-then-first order`() {
        val voices = listOf(
            TtsVoiceOption("en-us-x-tpf-local", "en-US", TtsEngineRanker.GOOGLE_TTS),
            TtsVoiceOption("zh-cn-x-aaa-local", "zh-CN", TtsEngineRanker.GOOGLE_TTS),
            TtsVoiceOption("zh-cn-x-bbb-local", "zh-CN", TtsEngineRanker.GOOGLE_TTS),
        )
        // 1. exact name wins (desktop `item.name === voiceName`).
        assertEquals(
            "zh-cn-x-bbb-local",
            pickVoice(voices, TtsConfig(voiceName = "zh-cn-x-bbb-local"))?.name,
        )
        // 1b. a package-qualified engine name may carry a suffix.
        assertEquals(
            "zh-cn-x-aaa-local",
            pickVoice(voices, TtsConfig(voiceName = "x-aaa-local"))?.name,
        )
        // 2. full locale tag, then language prefix.
        assertEquals("en-us-x-tpf-local", pickVoice(voices, TtsConfig(voiceLocale = "en-US"))?.name)
        assertEquals("zh-cn-x-aaa-local", pickVoice(voices, TtsConfig(voiceLocale = "zh"))?.name)
        // 3. fall back to the first voice the engine lists (desktop `nativeVoices[0]`).
        assertEquals("en-us-x-tpf-local", pickVoice(voices, TtsConfig())?.name)
        assertNull(pickVoice(emptyList(), TtsConfig()))
    }

    @Test
    fun `blank voice prefs prefer default locale voice over arbitrary first voice`() {
        val voices = listOf(
            TtsVoiceOption("en-english-male", "en-US", "com.oplus.tts"),
            TtsVoiceOption("zh-female-soft", "zh-CN", "com.oplus.tts"),
        )
        assertEquals(
            "zh-female-soft",
            pickVoice(voices, TtsConfig(), defaultLocaleTag = "zh-CN")?.name,
        )
        assertEquals(
            "en-english-male",
            pickVoice(voices, TtsConfig(voiceName = "en-english-male"), defaultLocaleTag = "zh-CN")?.name,
        )
        val withUnd = listOf(TtsVoiceOption("broken", "", "e"), TtsVoiceOption("zh-female-soft", "zh-CN", "e"))
        assertEquals("zh-female-soft", pickVoice(withUnd, TtsConfig())?.name)
    }

    @Test
    fun `simplified and traditional Chinese voices never mix when both exist`() {
        val voices = listOf(
            TtsVoiceOption("zh-tw-standard", "zh-TW"),
            TtsVoiceOption("zh-hk-standard", "zh-HK"),
            TtsVoiceOption("zh-cn-standard", "zh-CN"),
            TtsVoiceOption("zh-hans-script", "zh-Hans"),
            TtsVoiceOption("zh-hant-script", "zh-Hant"),
        )
        assertEquals("zh-cn-standard", pickVoice(voices, TtsConfig(voiceLocale = "zh-CN"))?.name)
        assertEquals("zh-hans-script", pickVoice(voices, TtsConfig(voiceLocale = "zh_Hans"))?.name)
        assertEquals("zh-hans-script", pickVoice(voices, TtsConfig(voiceLocale = "zh-hans"))?.name)
        assertEquals("zh-tw-standard", pickVoice(voices, TtsConfig(voiceLocale = "zh-TW"))?.name)
        assertEquals("zh-hk-standard", pickVoice(voices, TtsConfig(voiceLocale = "zh_HK"))?.name)
        assertEquals("zh-hant-script", pickVoice(voices, TtsConfig(voiceLocale = "zh-Hant"))?.name)
        assertEquals("zh-tw-standard", pickVoice(voices, TtsConfig(voiceLocale = "zh-Hant-TW"))?.name)
        // Bare zh defaults to a simplified match before traditional.
        assertEquals("zh-cn-standard", pickVoice(voices, TtsConfig(voiceLocale = "zh"))?.name)
    }

    @Test
    fun `simplified preference excludes traditional candidates even without exact match`() {
        val simplifiedOnly = listOf(
            TtsVoiceOption("zh-tw", "zh-TW"),
            TtsVoiceOption("zh-hk", "zh-HK"),
            TtsVoiceOption("zh-hant", "zh-Hant"),
            TtsVoiceOption("zh-hans-cn", "zh-Hans-CN"),
        )
        assertEquals("zh-hans-cn", pickVoice(simplifiedOnly, TtsConfig(voiceLocale = "zh-CN"))?.name)

        val traditionalOnly = listOf(
            TtsVoiceOption("zh-cn", "zh-CN"),
            TtsVoiceOption("zh-sg", "zh-SG"),
            TtsVoiceOption("zh-hant-hk", "zh-Hant-HK"),
        )
        assertEquals("zh-hant-hk", pickVoice(traditionalOnly, TtsConfig(voiceLocale = "zh-TW"))?.name)
        assertEquals("zh-hant-hk", pickVoice(traditionalOnly, TtsConfig(voiceLocale = "zh-Hant"))?.name)
    }

    @Test
    fun `network voices only win locale ties when no offline voice exists`() {
        val voices = listOf(
            TtsVoiceOption("en-us-net", "en-US", isNetworkRequired = true),
            TtsVoiceOption("en-us-local", "en-US", isNetworkRequired = false),
            TtsVoiceOption("zh-cn-net", "zh-CN", isNetworkRequired = true),
            TtsVoiceOption("zh-cn-local", "zh-CN", isNetworkRequired = false),
        )
        assertEquals("en-us-local", pickVoice(voices, TtsConfig(voiceLocale = "en-US"))?.name)
        assertEquals("zh-cn-local", pickVoice(voices, TtsConfig(voiceLocale = "zh-CN"))?.name)

        val onlyNetwork = listOf(
            TtsVoiceOption("en-us-net", "en-US", isNetworkRequired = true),
        )
        assertEquals("en-us-net", pickVoice(onlyNetwork, TtsConfig(voiceLocale = "en-US"))?.name)
        // Explicit name selection still wins over offline preference.
        assertEquals(
            "en-us-net",
            pickVoice(voices, TtsConfig(voiceName = "en-us-net", voiceLocale = "en-US"))?.name,
        )
        // TtsVoiceOption keeps source compatibility without isNetworkRequired.
        assertFalse(TtsVoiceOption("v", "en-US").isNetworkRequired)
    }
}
