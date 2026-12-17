package com.koodoreader.reader.shell

import android.content.Context
import com.koodoreader.feature.translate.EncryptedSecretStore
import com.koodoreader.feature.tts.AzureTtsProvider
import com.koodoreader.feature.tts.CustomHttpTtsProvider
import com.koodoreader.feature.tts.DefaultTtsEngineFactory
import com.koodoreader.feature.tts.PollyTtsProvider
import com.koodoreader.feature.tts.TtsCredentialKeys
import com.koodoreader.feature.tts.TtsCredentialStore
import com.koodoreader.feature.tts.TtsEngineFactory
import com.koodoreader.feature.tts.TtsHostRuntime
import com.koodoreader.feature.tts.TtsHttpException
import com.koodoreader.feature.tts.TtsHttpRequest
import com.koodoreader.feature.tts.TtsHttpResponse
import com.koodoreader.feature.tts.TtsHttpTransport
import com.koodoreader.feature.tts.TtsSynthesisEngineId
import com.koodoreader.feature.tts.VolcengineTtsProvider
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Installs the cloud-TTS runtime the foreground service reads from
 * [TtsHostRuntime]: credential storage, HTTP transport and the engine factory.
 *
 * Called once from `KoodoReaderApp.onCreate`; the service itself is created by
 * the system and cannot receive these through an Intent.
 */
fun installTtsCloudRuntime(context: Context) {
    val credentials = EncryptedTtsCredentialStore(context)
    val factory = DefaultTtsEngineFactory(
        providers = listOf(
            AzureTtsProvider(),
            VolcengineTtsProvider(),
            PollyTtsProvider(),
            CustomHttpTtsProvider(),
        ),
        transport = AppTtsHttpTransport(credentials),
        credentialStore = credentials,
    )
    TtsHostRuntime.install(factory, credentials)
}

/**
 * [TtsCredentialStore] over [EncryptedSecretStore] (AES-256-GCM values, master
 * key in the Android Keystore) — the same storage the translation credentials use.
 */
class EncryptedTtsCredentialStore(context: Context) : TtsCredentialStore {

    private val appContext = context.applicationContext

    // Keystore access is deferred to the first TTS use, not app startup.
    private val store by lazy { EncryptedSecretStore.open(appContext) }

    override fun get(key: String): String? = store.getString(key)

    override fun put(key: String, value: String) = store.putString(key, value)

    override fun remove(key: String) = store.remove(key)
}

/**
 * [TtsHttpTransport] over [HttpURLConnection].
 *
 * AWS Polly requests are signed here: [PollyTtsProvider] only knows the access
 * key id and region (the request it builds is pure), so the transport reads the
 * secret key from the credential store and performs SigV4.
 */
class AppTtsHttpTransport(
    private val credentials: TtsCredentialStore? = null,
) : TtsHttpTransport {

    override fun execute(request: TtsHttpRequest): TtsHttpResponse {
        val outgoing = signIfAws(request)
        val connection = URL(outgoing.url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = outgoing.method
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            for ((name, value) in outgoing.headers) {
                connection.setRequestProperty(name, value)
            }
            if (outgoing.body.isNotEmpty()) {
                connection.doOutput = true
                connection.outputStream.use { it.write(outgoing.body) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.use { it.readBytes() } ?: ByteArray(0)
            return TtsHttpResponse(statusCode = status, body = body)
        } finally {
            connection.disconnect()
        }
    }

    private fun signIfAws(request: TtsHttpRequest): TtsHttpRequest {
        val accessKey = request.headers["X-Amz-Credential"] ?: return request
        val region = request.headers["X-Amz-Region"] ?: "us-east-1"
        val secret = credentials
            ?.let { TtsCredentialKeys.loadExtra(it, TtsSynthesisEngineId.POLLY, "secretKey") }
            .orEmpty()
        if (secret.isBlank()) {
            throw TtsHttpException("Polly secret key is not configured")
        }
        return AwsSigV4.sign(request, accessKey, secret, region, service = "polly")
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 60_000
    }
}

/**
 * Minimal AWS Signature Version 4 signer (single-chunk payload).
 *
 * Only the pieces Polly needs: canonical request over host, content-type,
 * x-amz-date (and an optional session token), HMAC-SHA256 key derivation and
 * the Authorization header. The payload is hashed, not streamed.
 */
internal object AwsSigV4 {

    private const val ALGORITHM = "AWS4-HMAC-SHA256"

    fun sign(
        request: TtsHttpRequest,
        accessKey: String,
        secretKey: String,
        region: String,
        service: String,
        sessionToken: String? = null,
        now: String = utcTimestamp(),
    ): TtsHttpRequest {
        val uri = URI(request.url)
        val host = uri.host ?: throw TtsHttpException("AWS request has no host")
        val path = uri.rawPath?.ifEmpty { "/" } ?: "/"
        val query = uri.rawQuery.orEmpty()

        // Headers that go on the wire (Host is set by the HTTP client itself,
        // but it still participates in the signature).
        val headers = request.headers
            .filterKeys {
                !it.equals("X-Amz-Credential", ignoreCase = true) &&
                    !it.equals("X-Amz-Region", ignoreCase = true)
            }
            .toMutableMap()
        headers["x-amz-date"] = now
        if (!sessionToken.isNullOrBlank()) headers["x-amz-security-token"] = sessionToken

        val canonical = headers.mapKeys { it.key.lowercase() } + ("host" to host)
        val signedNames = canonical.keys.sorted()
        val canonicalHeaders = signedNames.joinToString("") { name ->
            "$name:${canonical.getValue(name).trim()}\n"
        }
        val signedHeaders = signedNames.joinToString(";")
        val payloadHash = sha256Hex(request.body)
        val canonicalRequest = listOf(
            request.method,
            path,
            query,
            canonicalHeaders,
            signedHeaders,
            payloadHash,
        ).joinToString("\n")

        val dateStamp = now.substring(0, 8)
        val scope = "$dateStamp/$region/$service/aws4_request"
        val stringToSign = listOf(ALGORITHM, now, scope, sha256Hex(canonicalRequest.toByteArray()))
            .joinToString("\n")

        var key = hmac(("AWS4$secretKey").toByteArray(), dateStamp)
        key = hmac(key, region)
        key = hmac(key, service)
        key = hmac(key, "aws4_request")
        val signature = hmac(key, stringToSign).joinToString("") { "%02x".format(it) }

        headers["Authorization"] =
            "$ALGORITHM Credential=$accessKey/$scope, " +
            "SignedHeaders=$signedHeaders, Signature=$signature"
        return request.copy(headers = headers)
    }

    private fun utcTimestamp(): String =
        SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date())

    private fun hmac(key: ByteArray, data: String): ByteArray =
        Mac.getInstance("HmacSHA256")
            .apply { init(SecretKeySpec(key, "HmacSHA256")) }
            .doFinal(data.toByteArray())

    private fun sha256Hex(data: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(data)
            .joinToString("") { "%02x".format(it) }
}
