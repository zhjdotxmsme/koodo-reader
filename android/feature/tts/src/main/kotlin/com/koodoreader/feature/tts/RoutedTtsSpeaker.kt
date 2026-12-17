package com.koodoreader.feature.tts

/**
 * [TtsSpeaker] that sends each utterance to the platform synthesizer or to the
 * cloud one, depending on the selected [TtsSynthesisEngineId].
 *
 * The session holds this single speaker for its whole life; switching engines
 * is just [route] = … (the service does it when the config changes), so the
 * queue, index and resume anchor survive an engine switch.
 */
class RoutedTtsSpeaker(
    private val system: TtsSpeaker,
    private val cloud: TtsSpeaker,
) : TtsSpeaker {

    @Volatile
    var route: TtsSynthesisEngineId = TtsSynthesisEngineId.SYSTEM

    private fun active(): TtsSpeaker =
        if (route == TtsSynthesisEngineId.SYSTEM) system else cloud

    override fun speak(text: String, utteranceId: String, rate: Float, pitch: Float, volume: Float) =
        active().speak(text, utteranceId, rate, pitch, volume)

    override fun stop() {
        // Stop both: a route change mid-utterance must silence the old engine.
        system.stop()
        cloud.stop()
    }

    override fun isSpeaking(): Boolean = active().isSpeaking()
}
