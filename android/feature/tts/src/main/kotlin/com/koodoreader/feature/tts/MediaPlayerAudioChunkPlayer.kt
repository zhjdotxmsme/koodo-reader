package com.koodoreader.feature.tts

import android.media.MediaPlayer
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * [AudioChunkPlayer] backed by [MediaPlayer].
 *
 * The synthesized chunk is written to a cache file first: MediaPlayer plays
 * from a data source (file/URI), not from a byte array, and the file is deleted
 * as soon as playback ends. The extension is irrelevant to MediaPlayer, which
 * sniffs the container; `.mp3` is what the cloud providers return.
 */
class MediaPlayerAudioChunkPlayer(
    private val cacheDir: File,
) : AudioChunkPlayer {

    private var player: MediaPlayer? = null
    private var currentFile: File? = null

    override suspend fun play(audio: ByteArray) {
        if (!cacheDir.isDirectory && !cacheDir.mkdirs()) {
            throw IllegalStateException("cannot create the TTS cache directory")
        }
        val target = File(cacheDir, "chunk-${System.nanoTime()}.mp3")
        target.writeBytes(audio)
        try {
            suspendCancellableCoroutine { continuation ->
                val media = MediaPlayer()
                player = media
                currentFile = target
                media.setOnCompletionListener {
                    it.release()
                    if (player === it) player = null
                    target.delete()
                    if (continuation.isActive) continuation.resume(Unit)
                }
                media.setOnErrorListener { failed, what, extra ->
                    failed.release()
                    if (player === failed) player = null
                    target.delete()
                    if (continuation.isActive) {
                        continuation.resumeWithException(
                            IllegalStateException("audio playback failed ($what/$extra)"),
                        )
                    }
                    true
                }
                continuation.invokeOnCancellation {
                    runCatching { media.stop() }
                    runCatching { media.release() }
                    target.delete()
                }
                try {
                    media.setDataSource(target.absolutePath)
                    media.prepare()
                    media.start()
                } catch (e: Exception) {
                    runCatching { media.release() }
                    target.delete()
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
            }
        } finally {
            currentFile = null
        }
    }

    override fun stop() {
        player?.let { media ->
            runCatching { media.stop() }
            runCatching { media.release() }
        }
        player = null
        currentFile?.delete()
        currentFile = null
    }

    override fun release() = stop()
}
