package com.koodoreader.feature.tts

/**
 * Process-wide dependencies the host installs for the TTS foreground service.
 *
 * A service is created by the system, not by the caller, so its cloud engine
 * factory / credential store cannot be passed through an Intent. The app
 * installs them once at startup ([install]); tests leave them unset and the
 * service falls back to the platform synthesizer.
 */
object TtsHostRuntime {

    @Volatile
    var engineFactory: TtsEngineFactory? = null
        private set

    @Volatile
    var credentialStore: TtsCredentialStore? = null
        private set

    fun install(factory: TtsEngineFactory?, store: TtsCredentialStore?) {
        engineFactory = factory
        credentialStore = store
    }

    fun clear() = install(null, null)
}
