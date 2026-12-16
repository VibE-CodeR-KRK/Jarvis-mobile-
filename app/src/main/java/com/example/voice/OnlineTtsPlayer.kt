package com.example.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Plays synthesized audio bytes returned by the opt-in Online TTS API via [MediaPlayer]
 * using a short-lived cache file that is deleted immediately upon completion, error, or stop.
 */
class OnlineTtsPlayer(context: Context) {
    private val appContext = context.applicationContext
    private val lock = Any()
    private var mediaPlayer: MediaPlayer? = null
    private var tempFile: File? = null

    suspend fun playBytes(
        audioBytes: ByteArray,
        extension: String = "mp3",
        onComplete: () -> Unit = {},
        onError: (String) -> Unit = {},
    ): Boolean = withContext(Dispatchers.IO) {
        stop()
        if (audioBytes.isEmpty()) {
            onError("Audio response was empty.")
            return@withContext false
        }
        val safeExt = extension.lowercase().filter { it.isLetterOrDigit() }.ifBlank { "mp3" }
        val file = runCatching {
            File.createTempFile("palm_tts_", ".$safeExt", appContext.cacheDir).apply {
                writeBytes(audioBytes)
            }
        }.getOrElse { err ->
            onError("Could not buffer online speech audio: ${err.message ?: "storage error"}")
            return@withContext false
        }

        withContext(Dispatchers.Main) {
            try {
                val player = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    setDataSource(file.absolutePath)
                    setOnCompletionListener {
                        stop()
                        onComplete()
                    }
                    setOnErrorListener { _, what, extra ->
                        stop()
                        onError("Could not play online speech audio (error $what/$extra).")
                        true
                    }
                    prepare()
                    start()
                }
                synchronized(lock) {
                    mediaPlayer = player
                    tempFile = file
                }
                true
            } catch (e: Exception) {
                runCatching { file.delete() }
                onError("Could not start audio playback: ${e.message ?: "unknown error"}")
                false
            }
        }
    }

    fun stop() {
        val playerToRelease: MediaPlayer?
        val fileToDelete: File?
        synchronized(lock) {
            playerToRelease = mediaPlayer
            fileToDelete = tempFile
            mediaPlayer = null
            tempFile = null
        }
        runCatching {
            playerToRelease?.apply {
                if (isPlaying) stop()
                release()
            }
        }
        runCatching { fileToDelete?.delete() }
    }
}
