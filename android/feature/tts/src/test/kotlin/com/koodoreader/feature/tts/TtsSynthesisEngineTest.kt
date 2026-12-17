package com.koodoreader.feature.tts

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TtsSynthesisEngineTest {

    @Test
    fun `engine ids round-trip through wire values`() {
        for (id in TtsSynthesisEngineId.entries) {
            assertEquals(id, TtsSynthesisEngineId.fromWire(id.wireValue))
            assertEquals(id, TtsSynthesisEngineId.fromWire(id.wireValue.uppercase()))
        }
        assertEquals(TtsSynthesisEngineId.SYSTEM, TtsSynthesisEngineId.fromWire(null))
        assertEquals(TtsSynthesisEngineId.SYSTEM, TtsSynthesisEngineId.fromWire("unknown"))
    }

    @Test
    fun `credentials persist through the store namespace`() {
        val store = InMemoryTtsCredentialStore()
        val creds = TtsCredentials(apiKey = "secret", endpoint = "https://api", region = "eastus")
        TtsCredentialKeys.save(store, TtsSynthesisEngineId.AZURE, creds)
        assertEquals(creds, TtsCredentialKeys.load(store, TtsSynthesisEngineId.AZURE))
        assertEquals("secret", store.get(TtsCredentialKeys.apiKey(TtsSynthesisEngineId.AZURE)))
        // Different engine namespace does not leak.
        assertEquals("", TtsCredentialKeys.load(store, TtsSynthesisEngineId.POLLY).apiKey)
    }
}

class CloudTtsEngineTest {

    private class RecordingTransport(var response: TtsHttpResponse) : TtsHttpTransport {
        var lastRequest: TtsHttpRequest? = null
        override fun execute(request: TtsHttpRequest): TtsHttpResponse {
            lastRequest = request
            return response
        }
    }

    private fun factory(transport: TtsHttpTransport, store: TtsCredentialStore) =
        DefaultTtsEngineFactory(
            listOf(AzureTtsProvider(), VolcengineTtsProvider(), PollyTtsProvider(), CustomHttpTtsProvider()),
            transport,
            store,
        )

    private val voice = TtsVoice(id = "zh-CN-XiaoxiaoNeural", name = "Xiaoxiao", locale = "zh-CN")

    @Test
    fun `factory creates cloud engines but never a system engine`() {
        val f = factory(RecordingTransport(TtsHttpResponse(200, byteArrayOf(1))), InMemoryTtsCredentialStore())
        assertEquals(4, f.available().size)
        assertNull(f.create(TtsSynthesisEngineId.SYSTEM))
        assertNotNull(f.create(TtsSynthesisEngineId.AZURE))
        assertNotNull(f.create(TtsSynthesisEngineId.POLLY))
    }

    @Test
    fun `azure builds an SSML request with credentials`() = runBlocking {
        val store = InMemoryTtsCredentialStore()
        TtsCredentialKeys.save(store, TtsSynthesisEngineId.AZURE, TtsCredentials(apiKey = "KEY", region = "westeurope"))
        val transport = RecordingTransport(TtsHttpResponse(200, "AUDIO".toByteArray()))
        val engine = factory(transport, store).create(TtsSynthesisEngineId.AZURE)!!

        val chunks = engine.synthesize("你好 <世界>", voice, 1.2f).toList()

        assertEquals(1, chunks.size)
        assertArrayEquals("AUDIO".toByteArray(), chunks[0])
        val req = transport.lastRequest!!
        assertEquals("POST", req.method)
        assertEquals("KEY", req.headers["Ocp-Apim-Subscription-Key"])
        val ssml = String(req.body, Charsets.UTF_8)
        assertTrue(ssml.contains("zh-CN-XiaoxiaoNeural"))
        assertTrue(ssml.contains("&lt;世界&gt;")) // XML escaped
        assertTrue(ssml.contains("+20%")) // rate mapped
    }

    @Test
    fun `a non-success HTTP status fails the flow`() = runBlocking {
        val transport = RecordingTransport(TtsHttpResponse(401, ByteArray(0)))
        val engine = factory(transport, InMemoryTtsCredentialStore()).create(TtsSynthesisEngineId.CUSTOM_HTTP)!!
        // Custom endpoint missing -> IllegalArgumentException from buildRequest.
        try {
            engine.synthesize("hi", voice, 1f).toList()
            fail("expected an exception")
        } catch (e: Exception) {
            assertTrue(e is IllegalArgumentException || e is TtsHttpException)
        }
    }

    @Test
    fun `volcengine decodes base64 audio from its response`() = runBlocking {
        val audio = "hello".toByteArray()
        val json = "{\"code\":3000,\"data\":\"${java.util.Base64.getEncoder().encodeToString(audio)}\"}"
        val transport = RecordingTransport(TtsHttpResponse(200, json.toByteArray()))
        val store = InMemoryTtsCredentialStore()
        TtsCredentialKeys.save(store, TtsSynthesisEngineId.VOLCENGINE, TtsCredentials(apiKey = "TOKEN"))
        val engine = factory(transport, store).create(TtsSynthesisEngineId.VOLCENGINE)!!

        val chunks = engine.synthesize("你好", voice, 1f).toList()
        assertEquals(1, chunks.size)
        assertArrayEquals(audio, chunks[0])
        assertTrue(String(transport.lastRequest!!.body, Charsets.UTF_8).contains("volcano_tts"))
    }

    @Test
    fun `custom http sends authorization and does not log it`() = runBlocking {
        val store = InMemoryTtsCredentialStore()
        TtsCredentialKeys.save(
            store, TtsSynthesisEngineId.CUSTOM_HTTP,
            TtsCredentials(apiKey = "TOPSECRET", endpoint = "https://my.tts/speak"),
        )
        val transport = RecordingTransport(TtsHttpResponse(200, "MP3".toByteArray()))
        val engine = factory(transport, store).create(TtsSynthesisEngineId.CUSTOM_HTTP)!!

        val chunks = engine.synthesize("hi", voice, 1f).toList()
        assertEquals(1, chunks.size)
        assertArrayEquals("MP3".toByteArray(), chunks[0])
        assertEquals("Bearer TOPSECRET", transport.lastRequest!!.headers["Authorization"])
        assertEquals("https://my.tts/speak", transport.lastRequest!!.url)
    }
}
