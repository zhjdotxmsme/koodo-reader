package com.koodoreader.feature.tts

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Host-integration tests for the P1-3 cloud TTS wiring: the speaker contract,
 * engine routing and the new config fields. Pure JVM with fakes.
 */
class TtsCloudIntegrationTest {

    private class FakeEngine(
        private val audio: ByteArray = byteArrayOf(1, 2, 3),
    ) : TtsEngine {
        val requests = mutableListOf<String>()
        override val id = TtsSynthesisEngineId.AZURE

        override fun synthesize(text: String, voice: TtsVoice, rate: Float): Flow<ByteArray> = flow {
            requests += text
            emit(audio)
        }
    }

    private class FakeFactory(private val engine: TtsEngine) : TtsEngineFactory {
        override fun create(id: TtsSynthesisEngineId): TtsEngine? = engine
        override fun available(): List<TtsSynthesisEngineId> = listOf(engine.id)
    }

    private class FakePlayer : AudioChunkPlayer {
        val played = mutableListOf<ByteArray>()
        var stopped = false
        override suspend fun play(audio: ByteArray) {
            played += audio
        }

        override fun stop() {
            stopped = true
        }

        override fun release() = Unit
    }

    private class RecordingSpeaker : TtsSpeaker {
        val spoken = mutableListOf<String>()
        override fun speak(text: String, utteranceId: String, rate: Float, pitch: Float, volume: Float) {
            spoken += text
        }

        override fun stop() = Unit
        override fun isSpeaking(): Boolean = false
    }

    @Test
    fun `cloud speaker synthesizes, plays and reports completion`() = runBlocking {
        val engine = FakeEngine()
        val player = FakePlayer()
        val done = mutableListOf<String>()
        val errors = mutableListOf<String>()
        val speaker = CloudTtsSpeaker(
            engineFactory = { FakeFactory(engine) },
            engineId = { TtsSynthesisEngineId.AZURE },
            voiceForUtteranceId = { TtsVoice("v1", "Voice", "en-US") },
            player = player,
            scope = CoroutineScope(coroutineContext),
            onUtteranceDone = { done += it },
            onUtteranceError = { _, message -> errors += message },
            dispatcher = Dispatchers.Unconfined,
        )

        speaker.speak("Hello world.", "book:0", 1f, 1f, 1f)

        assertEquals(listOf("book:0"), done)
        assertEquals(1, player.played.size)
        assertTrue(errors.isEmpty())
    }

    @Test
    fun `cloud speaker reports a synthesis error instead of completing`() = runBlocking {
        val failing = object : TtsEngine {
            override val id = TtsSynthesisEngineId.AZURE
            override fun synthesize(text: String, voice: TtsVoice, rate: Float): Flow<ByteArray> =
                flow { throw TtsHttpException("boom") }
        }
        val done = mutableListOf<String>()
        val errors = mutableListOf<String>()
        val speaker = CloudTtsSpeaker(
            engineFactory = { FakeFactory(failing) },
            engineId = { TtsSynthesisEngineId.AZURE },
            voiceForUtteranceId = { TtsVoice("v1", "Voice", "en-US") },
            player = FakePlayer(),
            scope = CoroutineScope(coroutineContext),
            onUtteranceDone = { done += it },
            onUtteranceError = { _, message -> errors += message },
            dispatcher = Dispatchers.Unconfined,
        )

        speaker.speak("Hello.", "book:0", 1f, 1f, 1f)

        assertTrue(done.isEmpty())
        assertEquals(listOf("boom"), errors)
    }

    @Test
    fun `routed speaker follows the selected engine`() {
        val system = RecordingSpeaker()
        val cloud = RecordingSpeaker()
        val router = RoutedTtsSpeaker(system, cloud)

        router.route = TtsSynthesisEngineId.SYSTEM
        router.speak("one", "b:0", 1f, 1f, 1f)
        router.route = TtsSynthesisEngineId.AZURE
        router.speak("two", "b:1", 1f, 1f, 1f)

        assertEquals(listOf("one"), system.spoken)
        assertEquals(listOf("two"), cloud.spoken)
    }

    @Test
    fun `config codec round-trips the cloud fields`() {
        val config = TtsConfig(
            synthesisEngine = TtsSynthesisEngineId.AZURE.wireValue,
            multiRole = true,
            voicePool = listOf("voice-a", "voice-b"),
        )

        val decoded = TtsConfigCodec.decode(TtsConfigCodec.encode(config))

        assertEquals(TtsSynthesisEngineId.AZURE.wireValue, decoded.synthesisEngine)
        assertTrue(decoded.multiRole)
        assertEquals(listOf("voice-a", "voice-b"), decoded.voicePool)
    }

    @Test
    fun `legacy config without cloud keys decodes to the system engine`() {
        val decoded = TtsConfigCodec.decode(mapOf("voiceSpeed" to "1.5"))

        assertEquals(TtsSynthesisEngineId.SYSTEM.wireValue, decoded.synthesisEngine)
        assertEquals(false, decoded.multiRole)
        assertTrue(decoded.voicePool.isEmpty())
    }

    @Test
    fun `utterance carries a voice index`() {
        val utterance = TtsUtterance(0, "x", 0, 1, voiceIndex = 2)
        assertEquals(2, utterance.voiceIndex)
    }
}
