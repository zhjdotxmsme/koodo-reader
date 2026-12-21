package com.koodoreader.reader.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** AI 平台预设：端点唯一、必含自定义项、按已存端点能反推回平台。 */
class AiProviderPresetsTest {

    @Test
    fun `presets have unique ids and endpoints`() {
        val ids = AiProviderPresets.all.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        val endpoints = AiProviderPresets.all.map { it.endpoint }.filter { it.isNotEmpty() }
        assertEquals(endpoints.size, endpoints.toSet().size)
    }

    @Test
    fun `every preset except custom carries an endpoint`() {
        AiProviderPresets.all.forEach { preset ->
            if (preset.id == AiProviderPresets.CUSTOM_ID) {
                assertTrue(preset.endpoint.isEmpty())
            } else {
                assertTrue("${preset.id} needs an endpoint", preset.endpoint.startsWith("https://"))
            }
        }
    }

    @Test
    fun `byEndpoint round-trips a stored endpoint and falls back to custom`() {
        val deepseek = AiProviderPresets.all.first { it.id == "deepseek" }
        assertEquals(deepseek, AiProviderPresets.byEndpoint(deepseek.endpoint + "/"))
        assertEquals(AiProviderPresets.CUSTOM_ID, AiProviderPresets.byEndpoint("").id)
        assertEquals(
            AiProviderPresets.CUSTOM_ID,
            AiProviderPresets.byEndpoint("https://my-proxy.example/v1").id,
        )
    }

    @Test
    fun `most presets prefill a model so only the api key is needed`() {
        val withModel = AiProviderPresets.all.count { it.defaultModel.isNotEmpty() }
        // 只有方舟（推理接入点 ID）与自定义例外。
        assertEquals(AiProviderPresets.all.size - 2, withModel)
    }
}
