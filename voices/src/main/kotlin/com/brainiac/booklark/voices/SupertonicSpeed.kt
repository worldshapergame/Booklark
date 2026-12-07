package com.brainiac.booklark.voices

import java.util.Random

/**
 * How fast Supertonic speaks on this device: seconds of speech made in a second, with 8 denoising steps
 * ([withEight]) and with 4 ([withFour]). The voice reads ahead of the listener only while it makes speech faster than
 * the speech lasts, with room to spare, since the phone is doing other things too: at [speed] times the normal pace
 * the speech is that much shorter, so it has to be made that much faster.
 */
data class SupertonicSpeed(val withEight: Double, val withFour: Double) {
    /** It keeps ahead at the normal pace, at least with 4 steps. */
    val usable: Boolean get() = withFour >= ENOUGH

    /** The steps to take at [speed] times the normal pace: 8 when it keeps ahead with them, else 4. */
    fun steps(speed: Float): Int = if (withEight >= ENOUGH * speed.coerceAtLeast(1f)) 8 else 4

    companion object {
        /** Ahead of the listener with a quarter to spare. */
        const val ENOUGH = 1.25

        /** What it says to be timed: a sentence of an ordinary book's length. */
        const val SENTENCE = "The lark sang above the open book, and the reader turned another page to see what happened next."

        /**
         * Times [tts] saying [SENTENCE] with 8 steps and with 4, after a short word to wake it up (the first speech
         * after loading is slower). [clock] gives nanoseconds.
         */
        fun measure(tts: Supertonic, clock: () -> Long = System::nanoTime): SupertonicSpeed {
            tts.speak("Ready.", "en", "F1", speed = 1f, steps = 2, random = Random(1))
            fun rate(steps: Int): Double {
                val start = clock()
                val s = tts.speak(SENTENCE, "en", "F1", speed = 1f, steps = steps, random = Random(1))
                val took = (clock() - start).coerceAtLeast(1) / 1e9
                return s.samples.size.toDouble() / s.rate / took
            }
            return SupertonicSpeed(rate(8), rate(4))
        }
    }
}
