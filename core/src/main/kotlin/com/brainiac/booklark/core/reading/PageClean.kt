package com.brainiac.booklark.core.reading

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pages of a scan (or any page drawn) cleaned up as they are drawn, instantly: the paper's tone made white (its
 * yellowing and the scanner's grey taken out, colour by colour), the type made darker, and the letters' edges made
 * crisper. Photographs on the page are left as they were (the caller puts them back).
 */
object PageClean {
    /** The tones of a page: the paper's colour (red, green, blue) and the type's darkness, from its brightness. */
    class Tones(val paperR: Int, val paperG: Int, val paperB: Int, val paper: Int, val ink: Int) {
        /** There is type on the page, darker enough than the paper to be told from it. */
        val hasInk get() = paper - ink >= 40
    }

    /**
     * The paper's colour (the commonest of the bright ones) and how dark the type is (the darkest one in two hundred
     * pixels), from [argb], looked at every few pixels.
     */
    fun tones(argb: IntArray): Tones {
        val step = maxOf(1, argb.size / 250_000)
        val hist = IntArray(256)
        var n = 0
        for (i in argb.indices step step) { hist[luma(argb[i])]++; n++ }
        if (n == 0) return Tones(255, 255, 255, 255, 0)
        // the paper: the commonest tone of the brighter half
        var median = 0
        var seen = 0
        while (median < 255 && seen + hist[median] < n / 2) { seen += hist[median]; median++ }
        var paper = median
        for (v in median..255) if (hist[v] > hist[paper]) paper = v
        // the type: the darkest half percent
        var ink = 0
        seen = 0
        while (ink < 255 && seen + hist[ink] < n / 200) { seen += hist[ink]; ink++ }
        // the paper's own colour: the average of the pixels of about its tone
        var r = 0L; var g = 0L; var b = 0L; var k = 0
        for (i in argb.indices step step) {
            val c = argb[i]
            if (abs(luma(c) - paper) <= 3) { r += c shr 16 and 0xFF; g += c shr 8 and 0xFF; b += c and 0xFF; k++ }
        }
        return if (k == 0) Tones(paper, paper, paper, paper, ink)
        else Tones((r / k).toInt(), (g / k).toInt(), (b / k).toInt(), paper, ink)
    }

    /**
     * [argb], a [width]×[height] page, cleaned in place: each colour stretched so the paper's becomes white and the
     * type's comes near black, then sharpened (what a slight blur takes away is added back, to the brightness only,
     * so no colour fringes). A page without type to speak of (a blank leaf, a photograph filling it) is left alone.
     */
    fun apply(argb: IntArray, width: Int, height: Int, tones: Tones = tones(argb)) {
        if (!tones.hasInk || argb.size != width * height) return
        // the black point a little above the type's darkest, the white point a little below the paper's
        val span = tones.paper - tones.ink
        val black = tones.ink + span * 0.12f
        fun lut(paper: Int): IntArray {
            val white = (paper - span * 0.10f).coerceAtLeast(black + 1f)
            return IntArray(256) { v ->
                val t = ((v - black) / (white - black)).coerceIn(0f, 1f)
                // a slight curve: the strokes of the type darker, the paper left white
                (255f * t * t * (1.6f - 0.6f * t)).roundToInt().coerceIn(0, 255)
            }
        }
        val lr = lut(tones.paperR)
        val lg = lut(tones.paperG)
        val lb = lut(tones.paperB)
        val lum = IntArray(argb.size)
        for (i in argb.indices) {
            val c = argb[i]
            val r = lr[c shr 16 and 0xFF]
            val g = lg[c shr 8 and 0xFF]
            val b = lb[c and 0xFF]
            argb[i] = (c and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
            lum[i] = (r * 299 + g * 587 + b * 114) / 1000
        }
        sharpen(argb, lum, width, height)
    }

    /** Adds back to [argb] what a 3×3 blur of its brightness [lum] takes away, by [AMOUNT]. */
    private fun sharpen(argb: IntArray, lum: IntArray, width: Int, height: Int) {
        if (width < 3 || height < 3) return
        // rows summed in threes, then columns
        val rows = IntArray(lum.size)
        for (y in 0 until height) {
            val o = y * width
            rows[o] = lum[o] * 2 + lum[o + 1]
            for (x in 1 until width - 1) rows[o + x] = lum[o + x - 1] + lum[o + x] + lum[o + x + 1]
            rows[o + width - 1] = lum[o + width - 2] + lum[o + width - 1] * 2
        }
        for (y in 0 until height) {
            val up = (if (y == 0) y else y - 1) * width
            val o = y * width
            val down = (if (y == height - 1) y else y + 1) * width
            for (x in 0 until width) {
                val blur = (rows[up + x] + rows[o + x] + rows[down + x]) / 9
                val d = ((lum[o + x] - blur) * AMOUNT).toInt()
                if (d == 0) continue
                val c = argb[o + x]
                val r = ((c shr 16 and 0xFF) + d).coerceIn(0, 255)
                val g = ((c shr 8 and 0xFF) + d).coerceIn(0, 255)
                val b = ((c and 0xFF) + d).coerceIn(0, 255)
                argb[o + x] = (c and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
            }
        }
    }

    private const val AMOUNT = 0.9f

    private fun luma(c: Int) = ((c shr 16 and 0xFF) * 299 + (c shr 8 and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
}
