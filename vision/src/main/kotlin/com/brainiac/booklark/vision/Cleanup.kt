package com.brainiac.booklark.vision

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * What a photographed page needs after it has been straightened (and flattened): the light evened out, so that
 * the paper is white all over, without the shadow of a hand, the phone or the spine; and a two-page spread found
 * and split into its pages.
 */
object Cleanup {
    /**
     * [page] with its light evened out: the paper's own brightness is worked out all over it (what is left when the
     * print, darker and thinner than the paper round it, is taken away), and each pixel is set against it, so that
     * the paper comes out white and the print as dark as it was against its own paper. A tint in the light goes too.
     */
    fun evenLight(page: Raster): Raster {
        val w = page.width
        val h = page.height
        // the paper's brightness changes slowly: it is worked out on a small copy
        val small = page.fitted(SMALL, SMALL)
        val sw = small.width
        val sh = small.height
        // wider than a letter's strokes, narrower than a shadow's edge
        val r = max(2, (max(sw, sh) * 0.02f).roundToInt())
        val paper = Array(3) { c ->
            val channel = IntArray(sw * sh) { small.pixels[it] shr (16 - 8 * c) and 0xFF }
            blur(spread(channel, sw, sh, r), sw, sh, r)
        }
        val out = IntArray(w * h)
        val fx = sw.toFloat() / w
        val fy = sh.toFloat() / h
        for (y in 0 until h) {
            val py = ((y + 0.5f) * fy - 0.5f).coerceIn(0f, sh - 1f)
            val y0 = py.toInt()
            val y1 = min(y0 + 1, sh - 1)
            val ty = py - y0
            for (x in 0 until w) {
                val px = ((x + 0.5f) * fx - 0.5f).coerceIn(0f, sw - 1f)
                val x0 = px.toInt()
                val x1 = min(x0 + 1, sw - 1)
                val tx = px - x0
                val argb = page.pixels[y * w + x]
                val v = FloatArray(3)
                for (c in 0 until 3) {
                    val p = paper[c]
                    val top = p[y0 * sw + x0] + (p[y0 * sw + x1] - p[y0 * sw + x0]) * tx
                    val bottom = p[y1 * sw + x0] + (p[y1 * sw + x1] - p[y1 * sw + x0]) * tx
                    val bright = max(24f, top + (bottom - top) * ty)
                    val value = argb shr (16 - 8 * c) and 0xFF
                    // a little brighter than the paper's level counts as white, so the paper is clean
                    v[c] = 255f * value / (bright * WHITE)
                }
                out[y * w + x] = Raster.argb(v[0], v[1], v[2])
            }
        }
        return Raster(w, h, out)
    }

    /**
     * Where [page] is two pages photographed together (a book open flat): the x of the fold between them, or null
     * when it is one page. A spread is wider than tall, has print on both sides of a clear gap near its middle, and
     * each half is shaped as a page is. (A single page set in two columns and turned on its side looks the same, and
     * is split too.)
     */
    fun gutter(page: Raster): Int? {
        val w = page.width
        val h = page.height
        if (w < h * 1.15f) return null
        val small = page.fitted(SMALL, SMALL)
        val sw = small.width
        val sh = small.height
        val lum = evenLight(small).luminance()
        // how much print each column holds, leaving out the top and bottom edges where the table may show
        val ink = FloatArray(sw)
        for (x in 0 until sw) {
            var n = 0
            for (y in sh / 20 until sh - sh / 20) if (lum[y * sw + x] < INK) n++
            ink[x] = n.toFloat()
        }
        val total = ink.sum()
        if (total <= 0f) return null
        val from = (sw * 0.35f).toInt()
        val to = (sw * 0.65f).toInt()
        val most = ink.maxOrNull() ?: return null
        // the widest run of columns near the middle with next to no print
        var best: IntRange? = null
        var start = -1
        for (x in from..to + 1) {
            val empty = x <= to && ink[x] <= most * 0.02f
            if (empty && start < 0) start = x
            if (!empty && start >= 0) {
                if (best == null || x - start > best.last - best.first + 1) best = start until x
                start = -1
            }
        }
        val gap = best ?: return null
        if (gap.last - gap.first + 1 < max(2, sw / 100)) return null
        val left = ink.sliceArray(0 until gap.first).sum()
        val right = ink.sliceArray(gap.last + 1 until sw).sum()
        if (left < total * 0.2f || right < total * 0.2f) return null
        val mid = (gap.first + gap.last) / 2f
        val halves = listOf(mid / sh, (sw - mid) / sh)
        if (halves.any { it < 0.45f || it > 1f }) return null
        // the fold: the darkest column of the gap, where the paper turns from the light, else its middle
        val paper = FloatArray(gap.last - gap.first + 1) { i ->
            var sum = 0f
            for (y in sh / 20 until sh - sh / 20) sum += small.luminanceAt(gap.first + i, y)
            sum
        }
        val darkest = paper.indices.minByOrNull { paper[it] }!!
        val fold = if (paper[darkest] < paper.average() * 0.97f) gap.first + darkest + 0.5f else mid + 0.5f
        return (fold * w / sw).roundToInt().coerceIn(1, w - 1)
    }

    /** [page] as its pages: two when it is a spread ([gutter]), else itself. */
    fun pages(page: Raster): List<Raster> {
        val x = gutter(page) ?: return listOf(page)
        return listOf(page.cropped(0, 0, x, page.height), page.cropped(x, 0, page.width - x, page.height))
    }

    /** The size the paper's brightness and a spread's fold are worked out at, on the longer side. */
    private const val SMALL = 400

    /** How much brighter than the paper's level is white. */
    private const val WHITE = 0.92f

    /** Darker than this, once the light is evened, is print. */
    private const val INK = 150

    private fun Raster.luminanceAt(x: Int, y: Int): Float {
        val c = pixels[y * width + x]
        return 0.299f * (c shr 16 and 0xFF) + 0.587f * (c shr 8 and 0xFF) + 0.114f * (c and 0xFF)
    }

    /** The brightest of each pixel's neighbours within [r]: the print, thinner than that, is taken away. */
    private fun spread(v: IntArray, w: Int, h: Int, r: Int): IntArray {
        val across = IntArray(v.size)
        for (y in 0 until h) for (x in 0 until w) {
            var m = 0
            for (i in max(0, x - r)..min(w - 1, x + r)) m = max(m, v[y * w + i])
            across[y * w + x] = m
        }
        val out = IntArray(v.size)
        for (y in 0 until h) for (x in 0 until w) {
            var m = 0
            for (j in max(0, y - r)..min(h - 1, y + r)) m = max(m, across[j * w + x])
            out[y * w + x] = m
        }
        return out
    }

    /** The mean over a square [r] either way, so the paper's level has no steps. */
    private fun blur(v: IntArray, w: Int, h: Int, r: Int): FloatArray {
        val across = FloatArray(v.size)
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0f
            var n = 0
            for (i in max(0, x - r)..min(w - 1, x + r)) { s += v[y * w + i]; n++ }
            across[y * w + x] = s / n
        }
        val out = FloatArray(v.size)
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0f
            var n = 0
            for (j in max(0, y - r)..min(h - 1, y + r)) { s += across[j * w + x]; n++ }
            out[y * w + x] = s / n
        }
        return out
    }
}
