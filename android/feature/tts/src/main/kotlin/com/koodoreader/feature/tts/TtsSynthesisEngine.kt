package com.koodoreader.feature.tts

import kotlinx.coroutines.flow.Flow

/**
 * Synthesis engines the reader can stream audio from (P1-3).
 *
 * [wireValue] is persisted verbatim so a settings export/import stays stable,
 * mirroring the desktop `voiceEngine` key. The system engine produces audio
 * through the platform synthesizer; the four cloud engines produce it over
 * HTTP with credentials the reader supplies.
 */
enum class TtsSynthesisEngineId(val wireValue: String, val displayName: String) {
    SYSTEM("system", "System (offline)"),
    AZURE("azure", "Azure Speech"),
    VOLCENGINE("volcengine", "Volcengine"),
    POLLY("polly", "AWS Polly"),
    CUSTOM_HTTP("custom-http", "Custom HTTP"),
    ;

    companion object {
        fun fromWire(value: String?): TtsSynthesisEngineId =
            entries.firstOrNull { it.wireValue.equals(value?.trim(), ignoreCase = true) } ?: SYSTEM
    }
}

/** One selectable voice role. [role] is the dialogue/character a cloud engine maps to a voice id. */
data class TtsVoice(
    val id: String,
    val name: String,
    val locale: String,
    val gender: String = "",
    val role: String = "",
)

/** Reader-supplied credentials — persisted only through a [TtsCredentialStore]. */
data class TtsCredentials(
    val apiKey: String = "",
    val endpoint: String = "",
    val region: String = "",
    /** Provider-specific extras (e.g. Polly `accessKeyId`/`secretKey`, custom headers). */
    val extra: Map<String, String> = emptyMap(),
) {
    fun hasApiKey(): Boolean = apiKey.isNotBlank()
}

/**
 * The synthesis contract required by the card: `synthesize(text, voice, rate): Flow<ByteArray>`.
 *
 * One emission is one playable audio chunk; the flow is cold, so a retry
 * re-issues the request. No Android imports — the platform adapter lives in
 * the host module.
 */
interface TtsEngine {
    val id: TtsSynthesisEngineId

    fun synthesize(text: String, voice: TtsVoice, rate: Float): Flow<ByteArray>
}

/**
 * Credential seam. The host wraps `EncryptedSecretStore` (AES-256-GCM values,
 * master key in Android Keystore); tests use [InMemoryTtsCredentialStore].
 */
interface TtsCredentialStore {
    fun get(key: String): String?
    fun put(key: String, value: String)
    fun remove(key: String)
}

class InMemoryTtsCredentialStore(initial: Map<String, String> = emptyMap()) : TtsCredentialStore {
    private val values = LinkedHashMap<String, String>(initial)
    override fun get(key: String): String? = values[key]
    override fun put(key: String, value: String) { values[key] = value }
    override fun remove(key: String) { values.remove(key) }
}

/** Key namespace, kept separate from translation credentials. */
object TtsCredentialKeys {
    fun apiKey(id: TtsSynthesisEngineId): String = "p3.tts.cred.${id.wireValue}.apiKey"
    fun endpoint(id: TtsSynthesisEngineId): String = "p3.tts.cred.${id.wireValue}.endpoint"
    fun region(id: TtsSynthesisEngineId): String = "p3.tts.cred.${id.wireValue}.region"

    /** Provider-specific extra (e.g. Polly `secretKey`, Volcengine `appId`). */
    fun extra(id: TtsSynthesisEngineId, name: String): String =
        "p3.tts.cred.${id.wireValue}.extra.$name"

    fun loadExtra(store: TtsCredentialStore, id: TtsSynthesisEngineId, name: String): String? =
        store.get(extra(id, name))

    fun saveExtra(store: TtsCredentialStore, id: TtsSynthesisEngineId, name: String, value: String) {
        if (value.isBlank()) store.remove(extra(id, name)) else store.put(extra(id, name), value)
    }

    /** Extras persisted by [save] when the caller provides them. */
    private val EXTRA_NAMES = listOf("appId", "secretKey", "cluster")

    fun load(store: TtsCredentialStore, id: TtsSynthesisEngineId): TtsCredentials = TtsCredentials(
        apiKey = store.get(apiKey(id)).orEmpty(),
        endpoint = store.get(endpoint(id)).orEmpty(),
        region = store.get(region(id)).orEmpty(),
        extra = EXTRA_NAMES.mapNotNull { name ->
            store.get(extra(id, name))?.let { name to it }
        }.toMap(),
    )

    fun save(store: TtsCredentialStore, id: TtsSynthesisEngineId, credentials: TtsCredentials) {
        store.put(apiKey(id), credentials.apiKey)
        store.put(endpoint(id), credentials.endpoint)
        store.put(region(id), credentials.region)
        for ((name, value) in credentials.extra) saveExtra(store, id, name, value)
    }
}
