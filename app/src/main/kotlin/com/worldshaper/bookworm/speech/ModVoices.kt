package com.worldshaper.bookworm.speech

import com.worldshaper.bookworm.mods.ModAudio
import com.worldshaper.bookworm.mods.ModFailure
import com.worldshaper.bookworm.mods.ModVoiceProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The voices a mod adds (see the `:mods` module): the mod makes the sound, and this does the rest as for any voice:
 * its parts decoded ([decode] for MP3 and the like) and joined, the words placed in the sound, and the speech made as
 * fast as asked when the mod's voice can't go that fast itself ([Stretch], which keeps the pitch). The engine is
 * named after the mod, so a voice chosen for a language stays chosen when the mod is updated.
 */
class ModVoices(
    private val provider: ModVoiceProvider,
    private val decode: (ByteArray) -> Pair<ShortArray, Int> = Mp3::decode,
) : SpeechEngine {
    override val id: String = provider.id
    override val online: Boolean = provider.online

    /** Its voices; none when the mod can't list them now. */
    override suspend fun voices(): List<Voice> = try {
        provider.voices().map { Voice(id, it.id, it.name, it.language, online, it.female, it.quality, it.multilingual) }
    } catch (e: ModFailure) {
        emptyList()
    }

    override suspend fun say(text: String, voice: Voice, speed: Float, pitch: Float): Sound {
        val speech = try {
            provider.speak(text, voice.id, speed, pitch)
        } catch (e: ModFailure) {
            throw SpeechUnavailable(e.message ?: "${provider.name} couldn't speak", e, engineDown = e.down)
        }
        return withContext(Dispatchers.Default) {
            var rate = 0
            val parts = ArrayList<ShortArray>()
            val words = ArrayList<WordAt>()
            var frames = 0
            for (part in speech.parts) {
                val (pcm, r) = samples(part)
                if (rate == 0) rate = r
                val fitted = if (r == rate) pcm else Narrator.resample(pcm, r, rate)
                for (w in part.words) {
                    words += WordAt(w.start, w.end, frames + (w.ms * rate / 1000).toInt().coerceIn(0, fitted.size))
                }
                parts += fitted
                frames += fitted.size
            }
            val pcm = ShortArray(frames)
            var at = 0
            for (p in parts) { p.copyInto(pcm, at); at += p.size }
            val sound = Sound(pcm, rate, words.sortedBy { it.frame })
            // what the mod's voice couldn't do itself
            val stretch = (speed / speech.speed).coerceIn(1f, 4f)
            if (stretch > 1.005f) Stretch.faster(sound, stretch) else sound
        }
    }

    private fun samples(part: ModAudio): Pair<ShortArray, Int> {
        if (part.format == "pcm16") {
            val b = ByteBuffer.wrap(part.data).order(ByteOrder.LITTLE_ENDIAN)
            return ShortArray(part.data.size / 2) { b.getShort() } to part.rate
        }
        return try {
            decode(part.data)
        } catch (e: SpeechUnavailable) {
            throw e
        } catch (e: Exception) {
            throw SpeechUnavailable("${provider.name}'s sound couldn't be played", e)
        }
    }
}
