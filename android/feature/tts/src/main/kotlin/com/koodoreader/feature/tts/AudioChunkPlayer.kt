package com.koodoreader.feature.tts

/**
 * Plays one synthesized audio chunk (the bytes an engine's `synthesize` Flow
 * emits).
 *
 * Kept as an interface with no Android import so [CloudTtsSpeaker] can be
 * unit-tested on the JVM with a fake; the real implementation
 * (`MediaPlayerAudioChunkPlayer`) lives in the Android layer.
 */
interface AudioChunkPlayer {

    /** Play [audio]; suspends until it finished (or throws on playback error). */
    suspend fun play(audio: ByteArray)

    /** Stop whatever is playing now (called on pause/stop). */
    fun stop()

    /** Release platform resources; the player is unusable afterwards. */
    fun release()
}
