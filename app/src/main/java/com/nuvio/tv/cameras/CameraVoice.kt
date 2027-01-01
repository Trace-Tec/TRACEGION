package com.nuvio.tv.cameras

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Words as sound for a camera's speaker, read out by the TV's own voice. A remote's microphone is open to apps only as
 * the words Android understood, never as sound, so it can't be your voice itself that goes to the camera.
 */
internal object CameraVoice {
    private const val MOST_WORDS = 240
    private const val READY_MS = 8_000L
    private const val SPOKEN_MS = 20_000L

    /** The line that has a camera say [words] ([ReolinkHelper.tell]), or null when this TV has no voice. */
    suspend fun line(context: Context, words: String): String? {
        val sound = speak(context.applicationContext, words.take(MOST_WORDS)) ?: return null
        return withContext(Dispatchers.Default) { "say ${sound.rate} ${Base64.encodeToString(sound.samples, Base64.NO_WRAP)}" }
    }

    private suspend fun speak(context: Context, words: String): SpokenSound? {
        val ready = CompletableDeferred<Boolean>()
        val voice = TextToSpeech(context) { ready.complete(it == TextToSpeech.SUCCESS) }
        val file = File(context.cacheDir, "camera-voice-${UUID.randomUUID()}.wav")
        try {
            if (withTimeoutOrNull(READY_MS) { ready.await() } != true) return null
            val spoken = CompletableDeferred<Boolean>()
            voice.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onDone(id: String?) { spoken.complete(true) }
                @Deprecated("Android still calls it", ReplaceWith("onError(id, code)"))
                override fun onError(id: String?) { spoken.complete(false) }
                override fun onError(id: String?, code: Int) { spoken.complete(false) }
            })
            // A voice that lacks the TV's language keeps the one it has.
            runCatching { voice.setLanguage(Locale.getDefault()) }
            if (voice.synthesizeToFile(words, Bundle(), file, "camera") != TextToSpeech.SUCCESS) return null
            if (withTimeoutOrNull(SPOKEN_MS) { spoken.await() } != true) return null
            return withContext(Dispatchers.IO) { spokenSound(file.readBytes()) }
        } catch (_: java.io.IOException) {
            return null
        } finally {
            voice.shutdown()
            file.delete()
        }
    }
}

/** One channel of 16-bit samples, lowest byte first. */
internal class SpokenSound(val rate: Int, val samples: ByteArray)

/** The sound in a WAV file, or null when it isn't plain 16-bit sound. Voices leave the lengths in its head wrong. */
internal fun spokenSound(wav: ByteArray): SpokenSound? {
    val file = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
    fun name(at: Int) = String(wav, at, 4, Charsets.US_ASCII)
    if (wav.size < 12 || name(0) != "RIFF" || name(8) != "WAVE") return null
    var at = 12
    var channels = 0
    var rate = 0
    while (at + 8 <= wav.size) {
        val part = name(at)
        val said = file.getInt(at + 4)
        val start = at + 8
        val size = if (said < 0 || said > wav.size - start) wav.size - start else said
        if (part == "fmt " && size >= 16) {
            channels = file.getShort(start + 2).toInt()
            rate = file.getInt(start + 4)
            if (file.getShort(start + 14).toInt() != 16) return null
        }
        if (part == "data") {
            if (channels !in 1..2 || rate !in 8_000..48_000) return null
            val sound = wav.copyOfRange(start, start + (if (said == 0) wav.size - start else size) / (2 * channels) * (2 * channels))
            if (sound.isEmpty()) return null
            if (channels == 1) return SpokenSound(rate, sound)
            return SpokenSound(rate, ByteArray(sound.size / 2) { sound[it / 2 * 4 + it % 2] }) // the left one
        }
        at = start + size + size % 2
    }
    return null
}
