package com.worldshaper.bookworm.speech

import android.content.Context
import android.media.AudioFormat
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import android.speech.tts.Voice as AndroidVoice

/**
 * The phone's own text-to-speech engine (Google's, Samsung's, or whichever is set), which works without a
 * connection. Speech is made into sound ahead of time (to a file, caught as it is made) rather than played by the
 * engine, so it plays without gaps and the word being said can be followed.
 */
class SystemVoices(context: Context) : SpeechEngine {
    override val id = "system"
    private val app = context.applicationContext
    private val ready = CompletableDeferred<TextToSpeech?>()
    private var tts: TextToSpeech? = null
    private val busy = Mutex()
    private val running = ConcurrentHashMap<String, Collector>()

    private suspend fun engine(): TextToSpeech {
        if (tts == null) withContext(Dispatchers.Main) {
            if (tts == null) {
                var made: TextToSpeech? = null
                made = TextToSpeech(app) { status -> ready.complete(if (status == TextToSpeech.SUCCESS) made else null) }
                made.setOnUtteranceProgressListener(listener)
                tts = made
            }
        }
        return withTimeoutOrNull(10_000) { ready.await() } ?: throw SpeechUnavailable("The phone's text-to-speech engine isn't working")
    }

    override suspend fun voices(): List<Voice> {
        val t = runCatching { engine() }.getOrNull() ?: return emptyList()
        val all = runCatching { t.voices.orEmpty() }.getOrDefault(emptySet())
        return all.filter { v -> TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in v.features.orEmpty() }
            .map { v ->
                Voice(
                    id, v.name, nameOf(v), v.locale.toLanguageTag(), online = v.isNetworkConnectionRequired,
                    female = null, quality = v.quality - if (v.isNetworkConnectionRequired) 50 else 0,
                )
            }
            .sortedWith(compareBy({ it.language }, { -it.quality }))
    }

    /** A voice's name as people would say it: "en-us-x-iol-local" is "Voice IOL". */
    private fun nameOf(v: AndroidVoice): String {
        val parts = v.name.split('-', '_', '#')
        val tag = parts.firstOrNull { it.length == 3 && it.all(Char::isLetter) && it != "x" && it.lowercase() != v.locale.language }
        return when {
            tag != null -> "Voice ${tag.uppercase()}"
            else -> v.name.substringAfterLast('#').ifEmpty { v.name }
        }
    }

    override suspend fun say(text: String, voice: Voice, speed: Float, pitch: Float): Sound = busy.withLock {
        val t = engine()
        val chosen = runCatching { t.voices.orEmpty().firstOrNull { it.name == voice.id } }.getOrNull()
        val ok = if (chosen != null) t.setVoice(chosen) else t.setLanguage(Locale.forLanguageTag(voice.language))
        if (ok != TextToSpeech.SUCCESS && ok != TextToSpeech.LANG_AVAILABLE && ok != TextToSpeech.LANG_COUNTRY_AVAILABLE &&
            ok != TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE) throw SpeechUnavailable("No voice for ${voice.language}")
        t.setSpeechRate(speed)
        t.setPitch(pitch)
        val id = UUID.randomUUID().toString()
        val file = File(app.cacheDir, "speech-$id.wav")
        val c = Collector()
        running[id] = c
        try {
            val r = t.synthesizeToFile(text, Bundle(), file, id)
            if (r != TextToSpeech.SUCCESS) throw SpeechUnavailable("The phone's voice couldn't say this")
            withTimeoutOrNull(60_000) { c.done.await() } ?: throw SpeechUnavailable("The phone's voice took too long")
            c.error?.let { throw SpeechUnavailable("The phone's voice couldn't say this (error $it)") }
            c.sound(file) ?: throw SpeechUnavailable("The phone's voice made no sound")
        } finally {
            running.remove(id)
            file.delete()
        }
    }

    override fun close() {
        tts?.shutdown()
        tts = null
    }

    /** What an engine says about one piece of speech as it makes it. */
    private class Collector {
        val done = CompletableDeferred<Unit>()
        var error: Int? = null
        var rate = 0
        var format = AudioFormat.ENCODING_PCM_16BIT
        var channels = 1
        val bytes = ByteArrayOutputStream()
        val words = ArrayList<WordAt>()

        /** The sound caught as it was made, or else read back from the file it went to. */
        fun sound(file: File): Sound? {
            val pcm = if (bytes.size() > 0 && rate > 0) toPcm(bytes.toByteArray(), format, channels) else null
            if (pcm != null) return Sound(pcm, rate, words)
            return Wav.read(file)?.let { (samples, r) -> Sound(samples, r, words) }
        }
    }

    private val listener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String) {}
        override fun onDone(utteranceId: String) { running[utteranceId]?.done?.complete(Unit) }
        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String) { running[utteranceId]?.let { it.error = -1; it.done.complete(Unit) } }
        override fun onError(utteranceId: String, errorCode: Int) { running[utteranceId]?.let { it.error = errorCode; it.done.complete(Unit) } }
        override fun onStop(utteranceId: String, interrupted: Boolean) { running[utteranceId]?.let { it.error = -2; it.done.complete(Unit) } }
        override fun onBeginSynthesis(utteranceId: String, sampleRateInHz: Int, audioFormat: Int, channelCount: Int) {
            running[utteranceId]?.let { it.rate = sampleRateInHz; it.format = audioFormat; it.channels = channelCount.coerceAtLeast(1) }
        }
        override fun onAudioAvailable(utteranceId: String, audio: ByteArray) { running[utteranceId]?.bytes?.write(audio) }
        override fun onRangeStart(utteranceId: String, start: Int, end: Int, frame: Int) {
            running[utteranceId]?.words?.add(WordAt(start, end, frame))
        }
    }

    companion object {
        /** Raw samples of [format] and [channels] as 16-bit mono. */
        internal fun toPcm(b: ByteArray, format: Int, channels: Int): ShortArray {
            val mono: ShortArray = when (format) {
                AudioFormat.ENCODING_PCM_8BIT -> ShortArray(b.size) { ((b[it].toInt() and 0xFF) - 128 shl 8).toShort() }
                AudioFormat.ENCODING_PCM_FLOAT -> {
                    val f = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                    ShortArray(f.remaining()) { (f.get(it).coerceIn(-1f, 1f) * 32767).toInt().toShort() }
                }
                else -> {
                    val s = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                    ShortArray(s.remaining()).also { s.get(it) }
                }
            }
            if (channels <= 1) return mono
            return ShortArray(mono.size / channels) { i -> (0 until channels).sumOf { mono[i * channels + it].toInt() }.div(channels).toShort() }
        }
    }
}

/** Reading the WAV files engines write. */
internal object Wav {
    /** The samples of a PCM WAV file as 16-bit mono, and their rate; null when it isn't one. */
    fun read(file: File): Pair<ShortArray, Int>? {
        if (!file.isFile || file.length() < 44) return null
        val b = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        if (String(b.array(), 0, 4) != "RIFF" || String(b.array(), 8, 4) != "WAVE") return null
        var pos = 12
        var rate = 0
        var channels = 1
        var bits = 16
        var float = false
        while (pos + 8 <= b.limit()) {
            val id = String(b.array(), pos, 4)
            val size = b.getInt(pos + 4)
            val body = pos + 8
            if (id == "fmt ") {
                float = b.getShort(body).toInt() == 3
                channels = b.getShort(body + 2).toInt()
                rate = b.getInt(body + 4)
                bits = b.getShort(body + 14).toInt()
            } else if (id == "data") {
                val n = minOf(size.coerceAtLeast(0), b.limit() - body)
                val data = b.array().copyOfRange(body, body + n)
                val format = when {
                    float -> AudioFormat.ENCODING_PCM_FLOAT
                    bits == 8 -> AudioFormat.ENCODING_PCM_8BIT
                    else -> AudioFormat.ENCODING_PCM_16BIT
                }
                return if (rate > 0) SystemVoices.toPcm(data, format, channels) to rate else null
            }
            pos = body + size + (size and 1)
        }
        return null
    }
}
