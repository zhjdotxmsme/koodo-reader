package com.koodoreader.feature.tts

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * The HTTP seam cloud engines synthesize through. Mirrors the translation
 * module's `HttpTransport`: pure so request building and response parsing are
 * JVM-testable, with the network hop injected by the host.
 */
interface TtsHttpTransport {
    fun execute(request: TtsHttpRequest): TtsHttpResponse
}

data class TtsHttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String>,
    val body: ByteArray,
)

data class TtsHttpResponse(
    val statusCode: Int,
    val body: ByteArray,
) {
    val isSuccess: Boolean get() = statusCode in 200..299
}

class TtsHttpException(message: String) : RuntimeException(message)

/** URL-form encoding (RFC 3986) — no dependency, deterministic on the JVM. */
internal object TtsUrlEncoding {
    private const val UNRESERVED = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_.~"
    fun encode(value: String): String = buildString {
        for (byte in value.toByteArray(Charsets.UTF_8)) {
            val ch = byte.toInt().toChar()
            if (ch in UNRESERVED) append(ch) else append('%').append("%02X".format(byte.toInt() and 0xFF))
        }
    }
    fun query(vararg params: Pair<String, String>): String =
        params.filter { it.second.isNotEmpty() }
            .joinToString("&") { "${encode(it.first)}=${encode(it.second)}" }
}

/**
 * One cloud TTS provider. Everything except the transport hop is a pure
 * function ([buildRequest], [parseResponse]) so it is unit-tested without
 * credentials or network.
 */
interface CloudTtsProvider {
    val id: TtsSynthesisEngineId
    val defaultEndpoint: String
    fun buildRequest(text: String, voice: TtsVoice, rate: Float, credentials: TtsCredentials): TtsHttpRequest
    fun parseResponse(response: TtsHttpResponse): ByteArray
}

/**
 * Provider registry + factory — the single sanctioned way to obtain an engine.
 * No engine class is hard-coded at a call site; callers go through [create].
 */
interface TtsEngineFactory {
    fun create(id: TtsSynthesisEngineId): TtsEngine?
    fun available(): List<TtsSynthesisEngineId>
}

class DefaultTtsEngineFactory(
    private val providers: List<CloudTtsProvider>,
    private val transport: TtsHttpTransport,
    /** Supplies persisted credentials per provider; injected (never read from a global). */
    private val credentialStore: TtsCredentialStore,
) : TtsEngineFactory {

    override fun available(): List<TtsSynthesisEngineId> = providers.map { it.id }

    override fun create(id: TtsSynthesisEngineId): TtsEngine? {
        if (id == TtsSynthesisEngineId.SYSTEM) return null // platform synthesizer, handled by the host
        val provider = providers.firstOrNull { it.id == id } ?: return null
        return HttpTtsEngine(provider, transport, credentialStore)
    }
}

/** Adapts a [CloudTtsProvider] to the [TtsEngine] Flow contract. */
private class HttpTtsEngine(
    private val provider: CloudTtsProvider,
    private val transport: TtsHttpTransport,
    private val credentials: TtsCredentialStore,
) : TtsEngine {
    override val id: TtsSynthesisEngineId = provider.id

    override fun synthesize(text: String, voice: TtsVoice, rate: Float): Flow<ByteArray> = flow {
        if (text.isBlank()) return@flow
        val request = provider.buildRequest(text, voice, rate, TtsCredentialKeys.load(credentials, id))
        val response = transport.execute(request)
        if (!response.isSuccess) {
            throw TtsHttpException("${id.displayName} returned HTTP ${response.statusCode}")
        }
        val audio = provider.parseResponse(response)
        if (audio.isNotEmpty()) emit(audio)
    }
}

/** Azure Speech: SSML POST to the `cognitiveservices` endpoint, `Ocp-Apim-Subscription-Key` auth. */
class AzureTtsProvider : CloudTtsProvider {
    override val id = TtsSynthesisEngineId.AZURE
    override val defaultEndpoint = "https://${'$'}{region}.tts.speech.microsoft.com/cognitiveservices/v1"

    override fun buildRequest(text: String, voice: TtsVoice, rate: Float, credentials: TtsCredentials): TtsHttpRequest {
        val ratePct = ((rate - 1f) * 100f).toInt()
        val rateAttr = if (ratePct == 0) "" else " rate=\"${if (ratePct > 0) "+" else ""}$ratePct%\""
        val ssml = "<speak version=\"1.0\" xmlns=\"http://www.w3.org/2001/10/Synthesis\" " +
            "xml:lang=\"${voice.locale}\"><voice name=\"${voice.id}\">" +
            "<prosody$rateAttr>${escapeXml(text)}</prosody></voice></speak>"
        val region = credentials.region.ifBlank { "eastus" }
        val endpoint = credentials.endpoint.ifBlank { defaultEndpoint.replace("\${region}", region) }
        return TtsHttpRequest(
            method = "POST",
            url = endpoint,
            headers = mapOf(
                "Ocp-Apim-Subscription-Key" to credentials.apiKey,
                "Content-Type" to "application/ssml+xml",
                "X-Microsoft-OutputFormat" to "audio-24khz-48kbitrate-mono-mp3",
            ),
            body = ssml.toByteArray(Charsets.UTF_8),
        )
    }

    override fun parseResponse(response: TtsHttpResponse): ByteArray = response.body

    private fun escapeXml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;")
        .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")
}

/** Volcengine (豆包) TTS: JSON POST with app/access token credentials. */
class VolcengineTtsProvider : CloudTtsProvider {
    override val id = TtsSynthesisEngineId.VOLCENGINE
    override val defaultEndpoint = "https://openspeech.bytedance.com/api/v1/tts"

    override fun buildRequest(text: String, voice: TtsVoice, rate: Float, credentials: TtsCredentials): TtsHttpRequest {
        val app = credentials.extra["appId"].orEmpty()
        val cluster = credentials.extra["cluster"].orEmpty().ifBlank { "volcano_tts" }
        val payload = buildString {
            append("{")
            append("\"app\":{\"appid\":\"${jsonEscape(app)}\",\"token\":\"access_token\",\"cluster\":\"${jsonEscape(cluster)}\"},")
            append("\"user\":{\"uid\":\"koodo-reader\"},")
            append("\"audio\":{\"voice_type\":\"${jsonEscape(voice.id)}\",\"encoding\":\"mp3\",\"speed_ratio\":${rate}}, ")
            append("\"request\":{\"reqid\":\"koodo-${text.hashCode()}\",\"text\":\"${jsonEscape(text)}\",\"operation\":\"query\"}")
            append("}")
        }
        return TtsHttpRequest(
            method = "POST",
            url = credentials.endpoint.ifBlank { defaultEndpoint },
            headers = mapOf(
                "Authorization" to "Bearer;${credentials.apiKey}",
                "Content-Type" to "application/json",
            ),
            body = payload.toByteArray(Charsets.UTF_8),
        )
    }

    override fun parseResponse(response: TtsHttpResponse): ByteArray {
        val json = String(response.body, Charsets.UTF_8)
        // Minimal base64 decoder for the `data` field; avoids a JSON dependency.
        val match = Regex("\"data\"\\s*:\\s*\"([^\"]+)\"").find(json)
            ?: throw TtsHttpException("volcengine response has no audio data")
        return try {
            java.util.Base64.getDecoder().decode(match.groupValues[1])
        } catch (e: IllegalArgumentException) {
            throw TtsHttpException("volcengine audio data is not base64")
        }
    }

    private fun jsonEscape(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
        .replace("\n", "\\n").replace("\r", "\\r")
}

/** AWS Polly: SigV4-signed JSON POST is performed by the host transport; here we build the signed body. */
class PollyTtsProvider : CloudTtsProvider {
    override val id = TtsSynthesisEngineId.POLLY
    override val defaultEndpoint = "https://polly.${'$'}{region}.amazonaws.com/v1/speech"

    override fun buildRequest(text: String, voice: TtsVoice, rate: Float, credentials: TtsCredentials): TtsHttpRequest {
        val region = credentials.region.ifBlank { "us-east-1" }
        val endpoint = credentials.endpoint.ifBlank { defaultEndpoint.replace("\${region}", region) }
        val ssml = "<speak><prosody rate=\"${((rate - 1f) * 100f).toInt()}%\">${escapeXml(text)}</prosody></speak>"
        val payload = buildString {
            append("{")
            append("\"Text\":\"${jsonEscape(ssml)}\",\"TextType\":\"ssml\",")
            append("\"OutputFormat\":\"mp3\",\"VoiceId\":\"${jsonEscape(voice.id)}\"")
            append("}")
        }
        // The host transport signs the request with the caller's AWS credentials;
        // we pass the key id so it can locate the matching signing material.
        return TtsHttpRequest(
            method = "POST",
            url = endpoint,
            headers = mapOf(
                "Content-Type" to "application/json",
                "X-Amz-Credential" to credentials.apiKey,
                "X-Amz-Region" to region,
            ),
            body = payload.toByteArray(Charsets.UTF_8),
        )
    }

    override fun parseResponse(response: TtsHttpResponse): ByteArray = response.body

    private fun escapeXml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    private fun jsonEscape(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
}

/** Custom HTTP: POST text as JSON to a reader-configured endpoint; response body is audio. */
class CustomHttpTtsProvider : CloudTtsProvider {
    override val id = TtsSynthesisEngineId.CUSTOM_HTTP
    override val defaultEndpoint = ""

    override fun buildRequest(text: String, voice: TtsVoice, rate: Float, credentials: TtsCredentials): TtsHttpRequest {
        require(credentials.endpoint.isNotBlank()) { "custom TTS endpoint is not configured" }
        val payload = buildString {
            append("{")
            append("\"text\":\"${jsonEscape(text)}\",")
            append("\"voice\":\"${jsonEscape(voice.id)}\",")
            append("\"rate\":$rate")
            append("}")
        }
        return TtsHttpRequest(
            method = "POST",
            url = credentials.endpoint,
            headers = buildMap {
                if (credentials.apiKey.isNotBlank()) put("Authorization", "Bearer ${credentials.apiKey}")
                put("Content-Type", "application/json")
            },
            body = payload.toByteArray(Charsets.UTF_8),
        )
    }

    override fun parseResponse(response: TtsHttpResponse): ByteArray = response.body

    private fun jsonEscape(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
        .replace("\n", "\\n").replace("\r", "\\r")
}
