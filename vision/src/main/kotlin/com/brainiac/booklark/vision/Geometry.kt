package com.brainiac.booklark.vision

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** A place on a picture, in pixels from its top left corner. */
data class Point(val x: Float, val y: Float) {
    operator fun plus(o: Point) = Point(x + o.x, y + o.y)
    operator fun minus(o: Point) = Point(x - o.x, y - o.y)
    operator fun times(k: Float) = Point(x * k, y * k)
    fun distance(o: Point): Float = hypot(x - o.x, y - o.y)

    /** The point [f] of the way from here to [o]. */
    fun towards(o: Point, f: Float) = Point(x + (o.x - x) * f, y + (o.y - y) * f)
}

/** An upright rectangle, [left] and [top] inclusive. */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centre: Point get() = Point((left + right) / 2, (top + bottom) / 2)
}

/**
 * Four corners: of a page photographed at an angle, or of a line of text. For text, [tl] is where reading starts and
 * the edge from [tl] to [tr] runs along the tops of the letters, whichever way the line lies on the page.
 */
data class Quad(val tl: Point, val tr: Point, val br: Point, val bl: Point) {
    val corners: List<Point> get() = listOf(tl, tr, br, bl)

    /** The longer of the edges along the line, and of those across it. */
    val width: Float get() = max(tl.distance(tr), bl.distance(br))
    val height: Float get() = max(tl.distance(bl), tr.distance(br))

    fun bounds() = Box(
        min(min(tl.x, tr.x), min(br.x, bl.x)), min(min(tl.y, tr.y), min(br.y, bl.y)),
        max(max(tl.x, tr.x), max(br.x, bl.x)), max(max(tl.y, tr.y), max(br.y, bl.y)),
    )

    /** The place [along] of the way along the line and [down] of the way down it. */
    fun at(along: Float, down: Float): Point = tl.towards(tr, along).towards(bl.towards(br, along), down)

    /** The part of this quad from [from] to [to] of the way along it (a word of a line). */
    fun part(from: Float, to: Float) = Quad(at(from, 0f), at(to, 0f), at(to, 1f), at(from, 1f))

    /** The same four corners with reading starting at the next corner clockwise, [quarters] times. */
    fun startingLater(quarters: Int): Quad {
        val c = corners
        val k = Math.floorMod(quarters, 4)
        return Quad(c[k], c[(k + 1) % 4], c[(k + 2) % 4], c[(k + 3) % 4])
    }

    fun map(f: (Point) -> Point) = Quad(f(tl), f(tr), f(br), f(bl))

    fun scaled(sx: Float, sy: Float) = map { Point(it.x * sx, it.y * sy) }

    /** Whether ([x], [y]) is inside, for a quad whose sides don't cross. */
    fun contains(x: Float, y: Float): Boolean {
        val c = corners
        var sign = 0
        for (i in 0 until 4) {
            val a = c[i]
            val b = c[(i + 1) % 4]
            val cross = (b.x - a.x) * (y - a.y) - (b.y - a.y) * (x - a.x)
            val s = if (cross > 0) 1 else if (cross < 0) -1 else 0
            if (s != 0) {
                if (sign == 0) sign = s else if (s != sign) return false
            }
        }
        return true
    }

    companion object {
        fun of(box: Box) = Quad(
            Point(box.left, box.top), Point(box.right, box.top), Point(box.right, box.bottom), Point(box.left, box.bottom),
        )

        /**
         * Four corners in any order made into a quad: the two most to the left are its left corners, the higher of
         * them the top one, and likewise on the right (as PaddleOCR orders the boxes it finds).
         */
        fun ordered(points: List<Point>): Quad {
            require(points.size == 4)
            val p = points.sortedBy { it.x }
            val (tl, bl) = if (p[1].y > p[0].y) p[0] to p[1] else p[1] to p[0]
            val (tr, br) = if (p[3].y > p[2].y) p[2] to p[3] else p[3] to p[2]
            return Quad(tl, tr, br, bl)
        }
    }
}

/** A perspective mapping of the plane, as from a page's four corners in a photo to the corners of a flat page. */
class Homography private constructor(private val m: DoubleArray) {
    fun map(x: Float, y: Float): Point {
        val w = m[6] * x + m[7] * y + 1.0
        return Point(((m[0] * x + m[1] * y + m[2]) / w).toFloat(), ((m[3] * x + m[4] * y + m[5]) / w).toFloat())
    }

    fun map(p: Point) = map(p.x, p.y)

    companion object {
        /** The mapping that takes each of [from]'s four points to the one of [to] in the same place. */
        fun between(from: List<Point>, to: List<Point>): Homography {
            require(from.size == 4 && to.size == 4)
            // eight unknowns, two equations a point: x' (g x + h y + 1) = a x + b y + c, and the same for y'
            val a = Array(8) { DoubleArray(9) }
            for (i in 0 until 4) {
                val x = from[i].x.toDouble(); val y = from[i].y.toDouble()
                val u = to[i].x.toDouble(); val v = to[i].y.toDouble()
                a[2 * i] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u)
                a[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v)
            }
            for (col in 0 until 8) {
                val pivot = (col until 8).maxBy { abs(a[it][col]) }
                require(abs(a[pivot][col]) > 1e-12) { "Three of the corners are in a line" }
                val t = a[col]; a[col] = a[pivot]; a[pivot] = t
                for (r in 0 until 8) if (r != col) {
                    val f = a[r][col] / a[col][col]
                    if (f != 0.0) for (c in col until 9) a[r][c] -= f * a[col][c]
                }
            }
            return Homography(DoubleArray(8) { a[it][8] / a[it][it] })
        }
    }
}

object Shapes {
    /** The corners of the smallest convex shape around [points], clockwise on the screen (y down). */
    fun hull(points: List<Point>): List<Point> {
        val p = points.distinct().sortedWith(compareBy<Point> { it.x }.thenBy { it.y })
        if (p.size < 3) return p
        fun cross(o: Point, a: Point, b: Point) = (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)
        val out = ArrayList<Point>(p.size + 1)
        for (pt in p) {
            while (out.size >= 2 && cross(out[out.size - 2], out[out.size - 1], pt) <= 0) out.removeAt(out.size - 1)
            out += pt
        }
        val lower = out.size + 1
        for (i in p.size - 2 downTo 0) {
            val pt = p[i]
            while (out.size >= lower && cross(out[out.size - 2], out[out.size - 1], pt) <= 0) out.removeAt(out.size - 1)
            out += pt
        }
        out.removeAt(out.size - 1)
        return out
    }

    /**
     * The smallest rectangle, at any angle, around the convex [hull], as a [Quad] ordered by [Quad.ordered], and the
     * length of its shorter side.
     */
    fun smallestRectangle(hull: List<Point>): Pair<Quad, Float> {
        if (hull.isEmpty()) return Quad(Point(0f, 0f), Point(0f, 0f), Point(0f, 0f), Point(0f, 0f)) to 0f
        if (hull.size < 3) {
            val a = hull.first(); val b = hull.last()
            return Quad.ordered(listOf(a, b, b, a)) to 0f
        }
        var best = Float.MAX_VALUE
        var corners: List<Point> = emptyList()
        var side = 0f
        for (i in hull.indices) {
            val a = hull[i]
            val b = hull[(i + 1) % hull.size]
            val len = a.distance(b)
            if (len == 0f) continue
            val ux = (b.x - a.x) / len; val uy = (b.y - a.y) / len
            var minU = Float.MAX_VALUE; var maxU = -Float.MAX_VALUE; var minV = Float.MAX_VALUE; var maxV = -Float.MAX_VALUE
            for (p in hull) {
                val dx = p.x - a.x; val dy = p.y - a.y
                val u = dx * ux + dy * uy
                val v = -dx * uy + dy * ux
                minU = min(minU, u); maxU = max(maxU, u); minV = min(minV, v); maxV = max(maxV, v)
            }
            val area = (maxU - minU) * (maxV - minV)
            if (area < best) {
                best = area
                side = min(maxU - minU, maxV - minV)
                fun pt(u: Float, v: Float) = Point(a.x + u * ux - v * uy, a.y + u * uy + v * ux)
                corners = listOf(pt(minU, minV), pt(maxU, minV), pt(maxU, maxV), pt(minU, maxV))
            }
        }
        return Quad.ordered(corners) to side
    }
}
