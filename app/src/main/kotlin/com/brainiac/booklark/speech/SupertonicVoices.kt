package com.brainiac.booklark.speech

import android.os.SystemClock
import com.brainiac.booklark.Trimmable
import com.brainiac.booklark.voices.ModelPack
import com.brainiac.booklark.voices.Packs
import com.brainiac.booklark.voices.Supertonic
import com.brainiac.booklark.voices.SupertonicSpeed
import com.brainiac.booklark.voices.SupertonicText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Random
import java.util.concurrent.Executors

/**
 * Supertone's Supertonic 3 voices, on this phone once downloaded (see [VoiceModels]): ten voices, each in 31
 * languages. The model is loaded when first needed, on a thread of its own, and let go after a few minutes unused,
 * since it takes a lot of memory. Its voices are offered only where it was found to keep up with the listener;
 * it takes fewer steps when reading fast, and goes beyond its own top speed with [Stretch].
 */
class SupertonicVoices(private val models: VoiceModels, private val pack: ModelPack = Packs.SUPERTONIC_3) : SpeechEngine, Trimmable {
    override val id: String = ID

    private val thread = Executors.newSingleThreadExecutor { r -> Thread(r, "booklark-supertonic") }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + thread)

    // only touched on [thread]
    private var tts: Supertonic? = null
    private var unload: Job? = null
    private var used = 0L

    /** Whether it is downloaded, and fast enough here (or not timed yet). */
    fun usable(): Boolean = models.installed(pack) && models.speed(pack)?.usable != false

    override suspend fun voices(): List<Voice> = if (usable()) VOICES else emptyList()

    override suspend fun say(text: String, voice: Voice, speed: Float, pitch: Float): Sound {
        if (!models.installed(pack)) throw SpeechUnavailable("${pack.name} isn't downloaded", engineDown = true)
        val language = SupertonicText.language(voice.language) ?: throw SpeechUnavailable("${pack.name} doesn't speak ${voice.language}")
        val style = voice.id.substringAfter('/')
        val pace = speed.coerceIn(Supertonic.MIN_SPEED, Supertonic.MAX_SPEED)
        val steps = models.speed(pack)?.steps(speed) ?: 8
        val sound = onThread {
            // the same sentence is said the same way each time
            val seed = text.hashCode().toLong() * 31 + style.hashCode()
            soundOf(text, it.speak(text, language, style, pace, steps, Random(seed)))
        }
        // faster than the voice goes by itself
        return if (speed > pace * 1.005f) Stretch.faster(sound, speed / pace) else sound
    }

    /**
     * Measures how fast it speaks here, and keeps the result. When it can't run here at all (not enough memory), that
     * is kept as no speed, so it isn't offered.
     */
    suspend fun time(): SupertonicSpeed = models.timing(pack) {
        val s = try {
            onThread { SupertonicSpeed.measure(it) }
        } catch (e: SpeechUnavailable) {
            SupertonicSpeed(0.0, 0.0)
        }
        models.saveSpeed(pack, s)
        s
    }

    private suspend fun <T> onThread(block: (Supertonic) -> T): T = withContext(thread) {
        unload?.cancel()
        try {
            val t = tts ?: try {
                Supertonic(models.dir(pack)).also { tts = it }
            } catch (e: OutOfMemoryError) {
                throw SpeechUnavailable("There isn't enough memory for ${pack.name}", e, engineDown = true)
            } catch (e: Exception) {
                throw SpeechUnavailable("${pack.name} couldn't be loaded: ${e.message}", e, engineDown = true)
            }
            try {
                block(t)
            } catch (e: OutOfMemoryError) {
                release()
                throw SpeechUnavailable("There isn't enough memory for ${pack.name}", e, engineDown = true)
            } catch (e: ai.onnxruntime.OrtException) {
                throw SpeechUnavailable("${pack.name} failed: ${e.message}", e)
            }
        } finally {
            used = SystemClock.elapsedRealtime()
            unload = scope.launch { delay(IDLE_MS); release() }
        }
    }

    private fun release() {
        tts?.close()
        tts = null
    }

    override fun credit(voice: Voice): String =
        "Voice: Supertonic 3 by Supertone Inc., under the OpenRAIL-M licence. The speech is machine-made."

    override fun trim() {
        scope.launch { if (tts != null && Trimmable.rested(used)) { unload?.cancel(); release() } }
    }

    /** Lets go of the model now (it was deleted, or the app is short of memory). */
    override fun close() {
        scope.launch { unload?.cancel(); release() }
    }

    companion object {
        const val ID = "supertonic"

        /** How long it stays loaded unused. */
        private const val IDLE_MS = 3 * 60_000L

        /** "Female 1 (Supertonic)"… "Male 5 (Supertonic)", in each of its languages: told apart from the phone's own. */
        val VOICES: List<Voice> = SupertonicText.LANGUAGES.flatMap { lang ->
            Supertonic.VOICES.map { v ->
                val female = v.startsWith("F")
                Voice(ID, "$lang/$v", "${if (female) "Female" else "Male"} ${v.drop(1)} (Supertonic)", lang, female = female, quality = 500, persona = v)
            }
        }
    }
}
