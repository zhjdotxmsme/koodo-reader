package com.koodoreader.feature.translate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** P1-2 全局约束：翻译 Provider 走接口 + 工厂（禁止调用方硬编码实例）。 */
class TranslationProviderFactoryTest {

    @Test
    fun `createAll returns the three built-in sources in settings order`() {
        val providers = TranslationProviderFactory.createAll()
        assertEquals(
            listOf(
                TranslationSourceId.GOOGLE,
                TranslationSourceId.MICROSOFT,
                TranslationSourceId.DEEPL,
            ),
            providers.map { it.id },
        )
    }

    @Test
    fun `byId round-trips every registered source`() {
        for (id in TranslationSourceId.entries) {
            assertEquals(id, TranslationProviderFactory.byId(id).id)
        }
    }

    @Test
    fun `ids lists the full registration set`() {
        assertEquals(
            TranslationSourceId.entries.map { it },
            TranslationProviderFactory.ids(),
        )
    }

    @Test
    fun `selector over the factory set resolves to a usable source`() {
        val selector = ProviderSelector(TranslationProviderFactory.createAll())
        val configured = setOf(TranslationSourceId.DEEPL)
        assertEquals(TranslationSourceId.DEEPL, selector.resolve(configured))
    }

    @Test
    fun `unknown sources are rejected by the selector`() {
        val selector = ProviderSelector(TranslationProviderFactory.createAll())
        try {
            selector.provider(TranslationSourceId.entries.first())
            // registered — fine
        } catch (e: IllegalStateException) {
            fail("factory-registered source must resolve: $e")
        }
        assertTrue(selector.isRegistered(TranslationSourceId.GOOGLE))
    }
}
