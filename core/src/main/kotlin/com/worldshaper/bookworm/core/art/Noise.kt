package com.worldshaper.bookworm.core.art

import kotlin.math.floor
import kotlin.math.sqrt

/** Seeded 2-D gradient noise (Perlin style), fractal sums of it, and cellular (Worley) noise. */
class Noise(seed: Int) {
    private val perm = IntArray(512)
    private val gx = FloatArray(256)
    private val gy = FloatArray(256)

    init {
        var s = seed.toLong() * 6364136223846793005L + 1442695040888963407L
        fun next(): Int { s = s * 6364136223846793005L + 1442695040888963407L; return (s ushr 33).toInt() }
        val p = IntArray(256) { it }
        for (i in 255 downTo 1) { val j = (next() and 0x7fffffff) % (i + 1); val t = p[i]; p[i] = p[j]; p[j] = t }
        for (i in 0 until 512) perm[i] = p[i and 255]
        for (i in 0 until 256) {
            val a = (next() and 0xffff) / 65536f * (2 * Math.PI).toFloat()
            gx[i] = kotlin.math.cos(a); gy[i] = kotlin.math.sin(a)
        }
    }

    private fun fade(t: Float) = t * t * t * (t * (t * 6 - 15) + 10)
    private fun grad(h: Int, x: Float, y: Float) = gx[h] * x + gy[h] * y

    /** Gradient noise in about −0.7..0.7. */
    fun noise(x: Float, y: Float): Float {
        val xi = floor(x).toInt(); val yi = floor(y).toInt()
        val xf = x - xi; val yf = y - yi
        val X = xi and 255; val Y = yi and 255
        val aa = perm[perm[X] + Y]; val ab = perm[perm[X] + Y + 1]
        val ba = perm[perm[X + 1] + Y]; val bb = perm[perm[X + 1] + Y + 1]
        val u = fade(xf); val v = fade(yf)
        val x1 = lerp(grad(aa, xf, yf), grad(ba, xf - 1, yf), u)
        val x2 = lerp(grad(ab, xf, yf - 1), grad(bb, xf - 1, yf - 1), u)
        return lerp(x1, x2, v)
    }

    /** Fractal sum of [octaves] layers of noise, roughly −1..1. */
    fun fbm(x: Float, y: Float, octaves: Int = 4, gain: Float = 0.5f): Float {
        var sum = 0f; var amp = 1f; var f = 1f; var norm = 0f
        for (i in 0 until octaves) {
            sum += noise(x * f + i * 17.3f, y * f - i * 9.1f) * amp
            norm += amp; amp *= gain; f *= 2f
        }
        return sum / norm * 1.4f
    }

    /** Distance to the nearest of a jittered grid of points (cell size 1), 0 at a point and about 0.7 at most. */
    fun cellular(x: Float, y: Float): Float {
        val xi = floor(x).toInt(); val yi = floor(y).toInt()
        var best = 9f
        for (dy in -1..1) for (dx in -1..1) {
            val cx = xi + dx; val cy = yi + dy
            val h = perm[(perm[cx and 255] + (cy and 255)) and 511]
            val px = cx + (h and 15) / 15f; val py = cy + ((h shr 4) and 15) / 15f
            val d = (px - x) * (px - x) + (py - y) * (py - y)
            if (d < best) best = d
        }
        return sqrt(best)
    }

    companion object {
        fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
    }
}

/** Colour arithmetic on 0xAARRGGBB ints. */
object Rgb {
    fun r(c: Int) = (c shr 16) and 255
    fun g(c: Int) = (c shr 8) and 255
    fun b(c: Int) = c and 255
    fun of(r: Float, g: Float, b: Float): Int =
        (0xff shl 24) or (r.toInt().coerceIn(0, 255) shl 16) or (g.toInt().coerceIn(0, 255) shl 8) or b.toInt().coerceIn(0, 255)
    fun mix(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        return of(r(a) + (r(b) - r(a)) * k, g(a) + (g(b) - g(a)) * k, b(a) + (b(b) - b(a)) * k)
    }
    /** Brightness scaled by [f] (1 = unchanged). */
    fun shade(c: Int, f: Float) = of(r(c) * f, g(c) * f, b(c) * f)
    fun luma(c: Int) = (0.299f * r(c) + 0.587f * g(c) + 0.114f * b(c)) / 255f
}
