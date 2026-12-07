package com.brainiac.booklark.vision

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Finds the lines of text on a page with PP-OCRv6's detector: the model marks how likely each pixel is to be text,
 * and the marked areas become boxes the way PaddleOCR's DB post-processing makes them, here without OpenCV.
 */
internal class TextDetector(private val model: Model, private val maxSide: Int = MAX_SIDE) : AutoCloseable {

    /** The lines on [page], each as a quad in the page's pixels, [Quad.ordered]. */
    fun detect(page: Raster): List<Quad> {
        val ratio = min(1.0, maxSide.toDouble() / max(page.width, page.height))
        val w = max(32, (page.width * ratio / 32).roundToInt() * 32)
        val h = max(32, (page.height * ratio / 32).roundToInt() * 32)
        val input = planes(listOf(page.scaled(w, h)), w, h, "BGR", IMAGENET_MEAN, IMAGENET_STD)
        val (prob, shape) = model.run(input, longArrayOf(1, 3, h.toLong(), w.toLong()))
        check(shape.last() == w.toLong() && shape[shape.size - 2] == h.toLong()) { "The detector gave ${shape.toList()}" }
        return boxes(prob, w, h, page.width, page.height)
    }

    override fun close() = model.close()

    companion object {
        /** How long the longer side of a page may be when it is looked at; bigger pages are made smaller first. */
        const val MAX_SIDE = 1920

        private const val THRESH = 0.2f
        private const val BOX_THRESH = 0.45f
        private const val MAX_CANDIDATES = 3000
        private const val UNCLIP_RATIO = 1.4f
        private const val MIN_SIZE = 3f

        /**
         * The boxes of text in [prob], a [w]×[h] map of how likely each pixel is to be text, in a picture of
         * [destW]×[destH]: each patch of likely pixels, its smallest rectangle grown back out by as much as the model
         * was taught to shrink text by.
         */
        fun boxes(prob: FloatArray, w: Int, h: Int, destW: Int, destH: Int): List<Quad> {
            val out = ArrayList<Quad>()
            var found = 0
            for (patch in Patches.of(prob, w, h, THRESH)) {
                if (++found > MAX_CANDIDATES) break
                val (rect, side) = Shapes.smallestRectangle(Shapes.hull(patch))
                if (side < MIN_SIZE) continue
                if (score(prob, w, h, rect) < BOX_THRESH) continue
                val (grown, grownSide) = unclip(rect)
                if (grownSide < MIN_SIZE + 2) continue
                val sx = destW.toFloat() / w
                val sy = destH.toFloat() / h
                val q = grown.map { p ->
                    Point(
                        (p.x * sx).roundToInt().coerceIn(0, destW - 1).toFloat(),
                        (p.y * sy).roundToInt().coerceIn(0, destH - 1).toFloat(),
                    )
                }
                if (q.tl.distance(q.tr).toInt() <= 3 || q.tl.distance(q.bl).toInt() <= 3) continue
                out += q
            }
            return out
        }

        /** How likely the pixels inside [q] are, on average, to be text. */
        private fun score(prob: FloatArray, w: Int, h: Int, q: Quad): Float {
            val b = q.bounds()
            val x0 = floor(b.left).toInt().coerceIn(0, w - 1)
            val x1 = ceil(b.right).toInt().coerceIn(0, w - 1)
            val y0 = floor(b.top).toInt().coerceIn(0, h - 1)
            val y1 = ceil(b.bottom).toInt().coerceIn(0, h - 1)
            var sum = 0.0
            var n = 0
            for (y in y0..y1) for (x in x0..x1) {
                if (q.contains(x.toFloat(), y.toFloat())) { sum += prob[y * w + x]; n++ }
            }
            return if (n == 0) 0f else (sum / n).toFloat()
        }

        /**
         * [rect] grown on every side by its area × [UNCLIP_RATIO] / its perimeter (what PaddleOCR's polygon offset
         * comes to for a rectangle), and the shorter side of the result.
         */
        private fun unclip(rect: Quad): Pair<Quad, Float> {
            val w = rect.tl.distance(rect.tr)
            val h = rect.tl.distance(rect.bl)
            val d = w * h * UNCLIP_RATIO / (2 * (w + h))
            val c = Point((rect.tl.x + rect.tr.x + rect.br.x + rect.bl.x) / 4, (rect.tl.y + rect.tr.y + rect.br.y + rect.bl.y) / 4)
            val u = (rect.tr - rect.tl) * (1 / w)
            val v = (rect.bl - rect.tl) * (1 / h)
            val hu = w / 2 + d
            val hv = h / 2 + d
            val corners = listOf(c - u * hu - v * hv, c + u * hu - v * hv, c + u * hu + v * hv, c - u * hu + v * hv)
            return Quad.ordered(corners) to min(w, h) + 2 * d
        }
    }
}

/** The patches of a map where it is above a threshold, pixels touching at a side or a corner counting as one. */
internal object Patches {
    /**
     * Each patch as the points around its outside: the first and last pixel of each of its rows, which have the same
     * convex hull as the whole patch.
     */
    fun of(map: FloatArray, w: Int, h: Int, threshold: Float): Sequence<List<Point>> = sequence {
        val seen = BooleanArray(w * h)
        val stack = IntArray(w * h)
        val members = IntArray(w * h)
        for (start in 0 until w * h) {
            if (seen[start] || map[start] <= threshold) continue
            var top = 0
            var count = 0
            stack[top++] = start
            seen[start] = true
            var minY = h; var maxY = -1
            while (top > 0) {
                val i = stack[--top]
                members[count++] = i
                val x = i % w; val y = i / w
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny < 0 || ny >= h) continue
                    for (dx in -1..1) {
                        val nx = x + dx
                        if (nx < 0 || nx >= w || (dx == 0 && dy == 0)) continue
                        val j = ny * w + nx
                        if (!seen[j] && map[j] > threshold) { seen[j] = true; stack[top++] = j }
                    }
                }
            }
            val rows = maxY - minY + 1
            val left = IntArray(rows) { Int.MAX_VALUE }
            val right = IntArray(rows) { -1 }
            for (k in 0 until count) {
                val i = members[k]
                val r = i / w - minY
                val x = i % w
                if (x < left[r]) left[r] = x
                if (x > right[r]) right[r] = x
            }
            val points = ArrayList<Point>(rows * 2)
            for (r in 0 until rows) {
                if (right[r] < 0) continue
                val y = (r + minY).toFloat()
                points += Point(left[r].toFloat(), y)
                if (right[r] != left[r]) points += Point(right[r].toFloat(), y)
            }
            yield(points)
        }
    }
}
