package com.brainiac.booklark.speech

import com.brainiac.booklark.voices.Speech
import com.brainiac.booklark.voices.WordTimes
import kotlin.math.abs
import kotlin.math.roundToInt

/** Speech made on the phone (Supertonic's, Piper's) as 16-bit sound, with each word placed where it is likely heard. */
internal fun soundOf(text: String, speech: Speech): Sound {
    val f = speech.samples
    val pcm = ShortArray(f.size) { (f[it].coerceIn(-1f, 1f) * 32767f).roundToInt().toShort() }
    val words = speech.parts.flatMap { p ->
        WordTimes.estimate(text, p.range, p.first, p.frames, lead(f, p.first, p.frames, speech.rate))
            .map { WordAt(it.start, it.end, it.frame) }
    }
    return Sound(pcm, speech.rate, words)
}

/** The quiet at the start of a stretch of speech, in samples: up to the first sound louder than a breath. */
internal fun lead(samples: FloatArray, first: Int, frames: Int, rate: Int): Int {
    val most = minOf(frames / 3, rate * 2 / 5)
    for (i in 0 until most) if (abs(samples[first + i]) > 0.02f) return i
    return most
}
