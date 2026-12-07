package com.worldshaper.bookworm.speech

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Speech made faster without raising its pitch, by WSOLA: the sound is cut into overlapping 30 ms pieces taken from
 * further apart than they are laid down, each one shifted by up to 8 ms to where it best continues the one before,
 * so the voice's waves join without clicks or warble.
 */
internal object Stretch {
    /** [sound] [factor] times as fast (1..4), with its words where they now are. */
    fun faster(sound: Sound, factor: Float): Sound {
        val pcm = faster(sound.pcm, sound.rate, factor)
        val scale = pcm.size.toDouble() / sound.pcm.size.coerceAtLeast(1)
        return Sound(pcm, sound.rate, sound.words.map { it.copy(frame = (it.frame * scale).toInt()) })
    }

    fun faster(pcm: ShortArray, rate: Int, factor: Float): ShortArray {
        val f = factor.coerceIn(1f, 4f)
        val outLen = (pcm.size / f).toInt()
        val n = ((rate * 0.03).toInt() / 2) * 2
        if (f <= 1.001f || n < 8 || pcm.size < n * 2) return if (f <= 1.001f) pcm else decimate(pcm, f)
        val hop = n / 2
        val analysis = hop * f.toDouble()
        val tolerance = (rate * 0.008).toInt()
        // a periodic Hann window: two of them half a window apart add up to one
        val window = FloatArray(n) { (0.5 - 0.5 * cos(2 * PI * it / n)).toFloat() }
        val out = FloatArray(outLen + n)
        var previous = 0
        var k = 0
        while (k * hop < outLen) {
            val nominal = (k * analysis).roundToInt()
            if (nominal + n > pcm.size) break
            var best = nominal
            val natural = previous + hop
            if (k > 0 && natural + n <= pcm.size) {
                var bestScore = Double.NEGATIVE_INFINITY
                var d = -tolerance
                while (d <= tolerance) {
                    val at = nominal + d
                    if (at >= 0 && at + n <= pcm.size) {
                        var dot = 0.0
                        var energy = 1.0
                        var j = 0
                        while (j < n) {
                            val a = pcm[at + j].toDouble()
                            dot += a * pcm[natural + j]
                            energy += a * a
                            j += 4
                        }
                        val score = dot / sqrt(energy)
                        if (score > bestScore) { bestScore = score; best = at }
                    }
                    d += 2
                }
            }
            val o = k * hop
            for (j in 0 until n) {
                // the very start has no piece before it to fade in from
                val w = if (k == 0 && j < hop) 1f else window[j]
                out[o + j] += pcm[best + j] * w
            }
            previous = best
            k++
        }
        return ShortArray(outLen) { out[it].roundToInt().coerceIn(-32768, 32767).toShort() }
    }

    /** Too short to stretch: just every [f]th sample. */
    private fun decimate(pcm: ShortArray, f: Float): ShortArray = ShortArray((pcm.size / f).toInt()) { pcm[(it * f).toInt().coerceAtMost(pcm.size - 1)] }
}
