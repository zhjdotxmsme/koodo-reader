package com.koodoreader.feature.translate

/**
 * The single owner of the built-in provider set (P1-2 全局约束：翻译 Provider
 * 必须走接口 + 工厂，禁止调用方各自硬编码实例）。
 *
 * Production wiring (TranslateHost / TranslateSettingsRoute) and the full-text
 * engine both build from [createAll]; adding a provider is a change in exactly
 * one place. The [ProviderSelector] still owns *which* source is active — this
 * factory only decides *what exists*.
 */
object TranslationProviderFactory {

    /** Registration order (settings form order, "next source" cycle order). */
    fun createAll(): List<TranslationProvider> = listOf(
        GoogleTranslateProvider(),
        MicrosoftTranslateProvider(),
        DeepLTranslateProvider(),
    )

    fun byId(id: TranslationSourceId): TranslationProvider =
        createAll().first { it.id == id }

    /** Ids in registration order. */
    fun ids(): List<TranslationSourceId> = createAll().map { it.id }
}
