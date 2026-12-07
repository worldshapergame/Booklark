package com.brainiac.booklark.vision

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A picture as 0xAARRGGBB pixels, row after row: what the phone's camera, a page drawn by MuPDF or a picture from the
 * gallery becomes before anything is read in it. Nothing here needs Android, so it is all tested on the JVM.
 */
class Raster(val width: Int, val height: Int, val pixels: IntArray = IntArray(width * height)) {
    init {
        require(width > 0 && height > 0) { "An empty picture ($width×$height)" }
        require(pixels.size == width * height) { "${pixels.size} pixels for $width×$height" }
    }

    operator fun get(x: Int, y: Int): Int = pixels[y * width + x]
    operator fun set(x: Int, y: Int, argb: Int) { pixels[y * width + x] = argb }

    /** How light each pixel is, 0 to 255 (Rec. 601 weights, as cameras' and OpenCV's grey). */
    fun luminance(): IntArray = IntArray(pixels.size) { i ->
        val p = pixels[i]
        ((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114 + 500) / 1000
    }

    /**
     * This picture at [w]×[h]: each new pixel the average of the old ones it covers when it shrinks (so thin strokes
     * don't break up), and in between its neighbours when it grows.
     */
    fun scaled(w: Int, h: Int): Raster {
        if (w == width && h == height) return Raster(w, h, pixels.copyOf())
        val across = Taps.of(width, w)
        val down = Taps.of(height, h)
        // across first, into floats per channel, then down
        val mid = FloatArray(w * height * 3)
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until w) {
                var r = 0f; var g = 0f; var b = 0f
                for (k in across.from[x] until across.from[x + 1]) {
                    val p = pixels[row + across.index[k]]
                    val wt = across.weight[k]
                    r += (p shr 16 and 0xFF) * wt; g += (p shr 8 and 0xFF) * wt; b += (p and 0xFF) * wt
                }
                val o = (y * w + x) * 3
                mid[o] = r; mid[o + 1] = g; mid[o + 2] = b
            }
        }
        val out = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                var r = 0f; var g = 0f; var b = 0f
                for (k in down.from[y] until down.from[y + 1]) {
                    val o = (down.index[k] * w + x) * 3
                    val wt = down.weight[k]
                    r += mid[o] * wt; g += mid[o + 1] * wt; b += mid[o + 2] * wt
                }
                out[y * w + x] = argb(r, g, b)
            }
        }
        return Raster(w, h, out)
    }

    /** This picture scaled to fit inside [maxW]×[maxH] (never made bigger), keeping its shape. */
    fun fitted(maxW: Int, maxH: Int): Raster {
        val s = min(1.0, min(maxW.toDouble() / width, maxH.toDouble() / height))
        if (s >= 1.0) return this
        return scaled(max(1, (width * s).roundToInt()), max(1, (height * s).roundToInt()))
    }

    /** This picture turned clockwise by [quarters] quarter turns (any whole number; negative turns go the other way). */
    fun turned(quarters: Int): Raster {
        return when (Math.floorMod(quarters, 4)) {
            0 -> Raster(width, height, pixels.copyOf())
            1 -> Raster(height, width).also { o -> for (y in 0 until height) for (x in 0 until width) o[height - 1 - y, x] = this[x, y] }
            2 -> Raster(width, height).also { o -> for (y in 0 until height) for (x in 0 until width) o[width - 1 - x, height - 1 - y] = this[x, y] }
            else -> Raster(height, width).also { o -> for (y in 0 until height) for (x in 0 until width) o[y, width - 1 - x] = this[x, y] }
        }
    }

    /** The part of this picture from ([x], [y]), [w]×[h], kept inside the picture. */
    fun cropped(x: Int, y: Int, w: Int, h: Int): Raster {
        val x0 = x.coerceIn(0, width - 1)
        val y0 = y.coerceIn(0, height - 1)
        val cw = w.coerceIn(1, width - x0)
        val ch = h.coerceIn(1, height - y0)
        val out = IntArray(cw * ch)
        for (r in 0 until ch) System.arraycopy(pixels, (y0 + r) * width + x0, out, r * cw, cw)
        return Raster(cw, ch, out)
    }

    /**
     * The four-sided part [quad] of this picture straightened out into a [w]×[h] rectangle: a page photographed at an
     * angle made flat, or a slanting line of text made level. Beyond its edges the picture's edge pixels carry on.
     */
    fun warped(quad: Quad, w: Int, h: Int): Raster {
        val m = Homography.between(
            listOf(Point(0f, 0f), Point(w.toFloat(), 0f), Point(w.toFloat(), h.toFloat()), Point(0f, h.toFloat())),
            quad.corners,
        )
        val out = IntArray(w * h)
        // where each pixel's middle comes from; when the part is much bigger than the result, several samples are
        // averaged so that small print doesn't break up
        val step = max(quad.width / w, quad.height / h)
        val n = ceil(step).toInt().coerceIn(1, 4)
        for (y in 0 until h) for (x in 0 until w) {
            var r = 0f; var g = 0f; var b = 0f
            for (sy in 0 until n) for (sx in 0 until n) {
                val u = x + (sx + 0.5f) / n
                val v = y + (sy + 0.5f) / n
                val p = m.map(u, v)
                val c = sample(p.x - 0.5f, p.y - 0.5f)
                r += (c shr 16 and 0xFF); g += (c shr 8 and 0xFF); b += (c and 0xFF)
            }
            val k = 1f / (n * n)
            out[y * w + x] = argb(r * k, g * k, b * k)
        }
        return Raster(w, h, out)
    }

    /** The colour at ([x], [y]) in pixel-centre coordinates, between the four pixels around it. */
    fun sample(x: Float, y: Float): Int {
        val x0 = floor(x).toInt()
        val y0 = floor(y).toInt()
        val fx = x - x0
        val fy = y - y0
        val a = at(x0, y0); val b = at(x0 + 1, y0); val c = at(x0, y0 + 1); val d = at(x0 + 1, y0 + 1)
        fun mix(shift: Int): Float {
            val top = (a shr shift and 0xFF) * (1 - fx) + (b shr shift and 0xFF) * fx
            val bottom = (c shr shift and 0xFF) * (1 - fx) + (d shr shift and 0xFF) * fx
            return top * (1 - fy) + bottom * fy
        }
        return argb(mix(16), mix(8), mix(0))
    }

    private fun at(x: Int, y: Int): Int = pixels[y.coerceIn(0, height - 1) * width + x.coerceIn(0, width - 1)]

    companion object {
        const val WHITE = 0xFFFFFFFF.toInt()

        fun argb(r: Float, g: Float, b: Float): Int =
            (0xFF shl 24) or (clamp(r) shl 16) or (clamp(g) shl 8) or clamp(b)

        private fun clamp(v: Float): Int = (v + 0.5f).toInt().coerceIn(0, 255)

        /** A picture of [w]×[h] all in [argb]. */
        fun filled(w: Int, h: Int, argb: Int) = Raster(w, h, IntArray(w * h) { argb })
    }
}

/**
 * For each pixel of a row (or column) resized from [from] to [to] pixels: which old pixels it takes from and how much
 * of each, the weights adding up to one.
 */
internal class Taps(val from: IntArray, val index: IntArray, val weight: FloatArray) {
    companion object {
        fun of(from: Int, to: Int): Taps {
            val starts = IntArray(to + 1)
            val idx = ArrayList<Int>()
            val wts = ArrayList<Float>()
            val scale = from.toDouble() / to
            for (o in 0 until to) {
                starts[o] = idx.size
                if (scale > 1.0) {
                    // shrinking: the old pixels under this one, the ones at the edges in part
                    val a = o * scale
                    val b = (o + 1) * scale
                    var i = floor(a).toInt()
                    while (i < b && i < from) {
                        val cover = (min(b, i + 1.0) - max(a, i.toDouble())).toFloat()
                        if (cover > 0f) { idx += i; wts += (cover / scale).toFloat() }
                        i++
                    }
                } else {
                    // growing: between the two nearest, pixel centres lined up
                    val c = ((o + 0.5) * scale - 0.5).coerceIn(0.0, (from - 1).toDouble())
                    val i = floor(c).toInt()
                    val f = (c - i).toFloat()
                    idx += i; wts += 1f - f
                    if (f > 0f && i + 1 < from) { idx += i + 1; wts += f }
                }
            }
            starts[to] = idx.size
            return Taps(starts, idx.toIntArray(), wts.toFloatArray())
        }
    }
}
