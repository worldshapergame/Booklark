package com.brainiac.booklark.speech

import android.os.SystemClock
import com.brainiac.booklark.Trimmable
import com.brainiac.booklark.nativelib.Espeak
import com.brainiac.booklark.nativelib.EspeakData
import com.brainiac.booklark.voices.EspeakClause
import com.brainiac.booklark.voices.ModelPack
import com.brainiac.booklark.voices.Phonemizer
import com.brainiac.booklark.voices.Piper
import com.brainiac.booklark.voices.PiperCatalog
import com.brainiac.booklark.voices.PiperVoice
import com.brainiac.booklark.voices.SupertonicSpeed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

/**
 * Piper's voices, each downloaded on its own (see [VoiceModels]): many languages Supertonic doesn't speak, and more
 * voices in some it does. A voice's phonemes come from espeak-ng, as Piper's own do. Voices are loaded when first
 * needed, on a thread of their own, the last two used kept, and let go after a few minutes unused. A voice is offered
 * only where it was found to keep up with the listener; it goes beyond its own top speed with [Stretch].
 */
class PiperVoices(private val models: VoiceModels, private val phonemizer: Phonemizer) : SpeechEngine, Trimmable {
    override val id: String = ID

    private val catalog: PiperCatalog get() = models.piper

    private val thread = Executors.newSingleThreadExecutor { r -> Thread(r, "booklark-piper") }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + thread)

    // only touched on [thread]: the voices loaded, the one used last at the end
    private val loaded = LinkedHashMap<String, Piper>()
    private var unload: Job? = null
    private var used = 0L

    fun pack(voice: PiperVoice): ModelPack = models.pack(PiperCatalog.PACK_PREFIX + voice.key) ?: catalog.pack(voice)

    /** Whether [voice] is downloaded, and fast enough here (or not timed yet). */
    fun usable(voice: PiperVoice): Boolean {
        val p = pack(voice)
        return models.installed(p) && models.speed(p)?.usable != false
    }

    override suspend fun voices(): List<Voice> = catalog.voices.filter(::usable).flatMap { voicesOf(it, catalog) }

    override fun credit(voice: Voice): String? =
        catalog.voice(voice.id.substringBefore('/'))?.let { "Voice: " + catalog.credit(it) }

    override suspend fun say(text: String, voice: Voice, speed: Float, pitch: Float): Sound {
        val key = voice.id.substringBefore('/')
        val v = catalog.voice(key) ?: throw SpeechUnavailable("There is no Piper voice called $key")
        val pack = pack(v)
        if (!models.installed(pack)) throw SpeechUnavailable("${pack.name} isn't downloaded")
        val speaker = voice.id.substringAfter('/', "").toIntOrNull()
        val pace = speed.coerceIn(Piper.MIN_SPEED, Piper.MAX_SPEED)
        val sound = onThread(v) { soundOf(text, it.speak(text, pace, speaker)) }
        // faster than the voice goes by itself
        return if (speed > pace * 1.005f) Stretch.faster(sound, speed / pace) else sound
    }

    /** Measures how fast [pack]'s voice speaks here, and keeps it; one that can't run here is kept as no speed. */
    suspend fun time(pack: ModelPack): SupertonicSpeed? {
        val v = catalog.voice(pack.id.removePrefix(PiperCatalog.PACK_PREFIX)) ?: return null
        return models.timing(pack) {
            val s = try {
                onThread(v) { it.measure().let { r -> SupertonicSpeed(r, r) } }
            } catch (e: SpeechUnavailable) {
                SupertonicSpeed(0.0, 0.0)
            }
            models.saveSpeed(pack, s)
            s
        }
    }

    /** A voice model was added, deleted or timed: one that went, or is now too slow, is let go. */
    fun changed(packId: String) {
        val key = packId.removePrefix(PiperCatalog.PACK_PREFIX)
        val v = catalog.voice(key) ?: return
        if (!usable(v)) scope.launch { loaded.remove(key)?.close() }
    }

    private suspend fun <T> onThread(voice: PiperVoice, block: (Piper) -> T): T = withContext(thread) {
        unload?.cancel()
        val name = pack(voice).name
        try {
            val p = loaded.remove(voice.key) ?: try {
                val dir = models.dir(pack(voice))
                Piper(File(dir, voice.model), File(dir, voice.config), phonemizer)
            } catch (e: OutOfMemoryError) {
                release()
                throw SpeechUnavailable("There isn't enough memory for $name", e)
            } catch (e: Exception) {
                throw SpeechUnavailable("$name couldn't be loaded: ${e.message}", e)
            }
            loaded[voice.key] = p
            while (loaded.size > KEEP) loaded.remove(loaded.keys.first())?.close()
            try {
                block(p)
            } catch (e: OutOfMemoryError) {
                release()
                throw SpeechUnavailable("There isn't enough memory for $name", e)
            } catch (e: ai.onnxruntime.OrtException) {
                throw SpeechUnavailable("$name failed: ${e.message}", e)
            } catch (e: IOException) {
                // espeak-ng's data couldn't be copied out (no room) or read: no Piper voice can speak
                throw SpeechUnavailable("espeak-ng isn't ready: ${e.message}", e, engineDown = true)
            } catch (e: IllegalArgumentException) {
                throw SpeechUnavailable("$name can't speak this: ${e.message}", e)
            }
        } finally {
            used = SystemClock.elapsedRealtime()
            unload = scope.launch { delay(IDLE_MS); release() }
        }
    }

    private fun release() {
        for (p in loaded.values) p.close()
        loaded.clear()
    }

    override fun trim() {
        scope.launch { if (loaded.isNotEmpty() && Trimmable.rested(used)) { unload?.cancel(); release() } }
    }

    /** Lets go of every voice now (the app is short of memory). */
    override fun close() {
        scope.launch { unload?.cancel(); release() }
    }

    companion object {
        const val ID = "piper"

        /** How long voices stay loaded unused, and how many at most (a book in two languages needs two). */
        private const val IDLE_MS = 3 * 60_000L
        private const val KEEP = 2

        /** Its first ten speakers, for a voice of several. */
        const val SPEAKERS = 10

        /**
         * How good a voice is likely to sound, to choose among a language's: by the quality Piper gives it, a voice of
         * one speaker before one of many. All below Supertonic's.
         */
        fun quality(v: PiperVoice): Int =
            when (v.quality) { "high" -> 360; "medium" -> 340; "low" -> 320; else -> 300 } - if (v.speakers.isEmpty()) 0 else 10

        /** Piper's name for a voice's quality, in words. */
        fun qualityName(q: String) = when (q) {
            "x_low" -> "basic"
            else -> q.replace('_', ' ')
        }

        /**
         * "Paola (Piper)", or "Vctk 3 (Piper)" for the third speaker of a voice of several; "Serena, high (Piper)" when
         * [catalog] has another voice of that name for the language.
         */
        fun voicesOf(v: PiperVoice, catalog: PiperCatalog? = null): List<Voice> {
            val twin = catalog?.voices?.any { it !== v && it.language == v.language && it.name == v.name } == true
            val name = PiperCatalog.title(v.name) + if (twin) ", ${qualityName(v.quality)}" else ""
            if (v.speakers.isEmpty()) return listOf(Voice(ID, v.key, "$name (Piper)", v.tag, quality = quality(v)))
            return v.speakers.take(SPEAKERS).mapIndexed { k, s -> Voice(ID, "${v.key}/${s.id}", "$name ${k + 1} (Piper)", v.tag, quality = quality(v)) }
        }

        /** Each language's best voice: the one suggested for it. */
        fun recommended(catalog: PiperCatalog): Map<String, PiperVoice> =
            catalog.voices.groupBy { it.language }.mapValues { (_, vs) -> vs.maxWith(compareBy({ quality(it) }, { -it.size })) }
    }
}

/** espeak-ng on the phone, with its data copied out of the app when first needed. */
class EspeakPhonemizer(private val data: EspeakData) : Phonemizer {
    override fun clauses(voice: String, text: String): List<EspeakClause> =
        Espeak.clauses(data.ready(voice), voice, text).map { EspeakClause(it.phonemes, it.end, it.endsSentence) }
}
