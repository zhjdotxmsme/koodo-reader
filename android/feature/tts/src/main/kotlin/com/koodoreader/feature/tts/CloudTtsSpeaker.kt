package com.koodoreader.feature.tts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * [TtsSpeaker] that speaks through a cloud [TtsEngine] instead of the platform
 * synthesizer.
 *
 * The engine comes from [TtsEngineFactory] (the only sanctioned construction
 * path), the voice from the utterance's role assignment, and the audio is
 * played by an injected [AudioChunkPlayer]. Long sentences are split with
 * [TtsChunking] so one HTTP request never carries an unbounded text.
 *
 * Everything is injected (scope, dispatcher, player, callbacks), so the whole
 * flow is unit-testable on the JVM with fakes.
 */
class CloudTtsSpeaker(
    /** Resolved lazily: the host installs the factory at app start. */
    private val engineFactory: () -> TtsEngineFactory?,
    private val engineId: () -> TtsSynthesisEngineId,
    /** Voice for an utterance id (`bookKey:index`) — the service maps the role. */
    private val voiceForUtteranceId: (String) -> TtsVoice,
    private val player: AudioChunkPlayer,
    private val scope: CoroutineScope,
    private val onUtteranceDone: (String) -> Unit,
    private val onUtteranceError: (String, String) -> Unit,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : TtsSpeaker {

    private var job: Job? = null

    override fun speak(text: String, utteranceId: String, rate: Float, pitch: Float, volume: Float) {
        job?.cancel()
        job = scope.launch(dispatcher) {
            try {
                val engine = engineFactory()?.create(engineId())
                    ?: throw IllegalStateException(
                        "no cloud TTS engine for \"${engineId().wireValue}\"",
                    )
                val voice = voiceForUtteranceId(utteranceId)
                for (batch in TtsChunking.split(text)) {
                    engine.synthesize(batch.text, voice, rate).collect { audio ->
                        player.play(audio)
                    }
                }
                onUtteranceDone(utteranceId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onUtteranceError(utteranceId, e.message ?: "synthesis failed")
            }
        }
    }

    override fun stop() {
        job?.cancel()
        job = null
        player.stop()
    }

    override fun isSpeaking(): Boolean = job?.isActive == true
}
