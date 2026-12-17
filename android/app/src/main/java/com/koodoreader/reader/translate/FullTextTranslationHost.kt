package com.koodoreader.reader.translate

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.koodoreader.feature.translate.CredentialsStore
import com.koodoreader.feature.translate.EncryptedSecretStore
import com.koodoreader.feature.translate.FullTextTranslationEngine
import com.koodoreader.feature.translate.ProviderSelector
import com.koodoreader.feature.translate.TranslationHistoryDatabase

/**
 * Production binding of the P1-2 full-text translation engine (same seam
 * pattern as [rememberTranslationPopupController]: the feature module is
 * Android-free; :app supplies the transport + logs + Room database).
 *
 * Remembered per composition (reader screen) so the credential store and the
 * segment-cache database survive recompositions. The engine's paragraph split
 * reuses [com.koodoreader.engine.feature.ParagraphMode] — the reader's own
 * paragraph segmentation — so 对照译文分段与段落模式一致.
 */
@Composable
fun rememberFullTextTranslationEngine(context: Context): FullTextTranslationEngine {
    val appContext = context.applicationContext
    return remember(appContext) {
        val credentials: CredentialsStore = EncryptedSecretStore
            .credentialsStore(appContext, AppLogLogger())
        // credentials.logger redacts every stored token from log lines.
        val logger = credentials.logger
        FullTextTranslationEngine(
            selector = ProviderSelector(TRANSLATION_PROVIDERS),
            credentialsStore = credentials,
            // The engine never touches the network itself: providers execute
            // through this transport (AppHttpTransport → Dispatchers.IO).
            transport = AppHttpTransport(),
            logger = logger,
            cacheDao = TranslationHistoryDatabase.get(appContext).segmentCacheDao(),
        )
    }
}
